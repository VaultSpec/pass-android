package com.vaultspec.pass.net

import com.vaultspec.pass.BuildConfig
import com.vaultspec.pass.crypto.VSP
import com.vaultspec.pass.crypto.VSPOrg
import com.vaultspec.pass.data.AttachmentDownload
import com.vaultspec.pass.data.AttachmentUpload
import com.vaultspec.pass.data.CloudSignIn
import com.vaultspec.pass.data.CloudTokens
import com.vaultspec.pass.data.LinkChange
import com.vaultspec.pass.data.Members
import com.vaultspec.pass.data.NewLink
import com.vaultspec.pass.data.OrgInvite
import com.vaultspec.pass.data.OrgLog
import com.vaultspec.pass.data.OrgPerson
import com.vaultspec.pass.data.OrgRecoveryKey
import com.vaultspec.pass.data.OrgVaultFields
import com.vaultspec.pass.data.RemoteInvite
import com.vaultspec.pass.data.RemoteItem
import com.vaultspec.pass.data.RemoteLink
import com.vaultspec.pass.data.SessionResponse
import com.vaultspec.pass.data.SharedList
import com.vaultspec.pass.data.StorageUsage
import com.vaultspec.pass.data.SyncResult
import com.vaultspec.pass.data.Tokens
import com.vaultspec.pass.data.UserKeys
import com.vaultspec.pass.data.TeamVaultKey
import com.vaultspec.pass.data.RemoteTeam
import com.vaultspec.pass.data.ReportedEvent
import com.vaultspec.pass.data.TeamKeyChange
import com.vaultspec.pass.data.VaultKeyChange
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.serializer
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Client for the VaultSpec Pass API (FE/spec/api.md), plus the few VaultSpec Cloud calls Pass needs
 * (accounts live there). Refreshes the Pass access token once on 401.
 */
class ApiClient(
    private val baseUrl: String = BuildConfig.API_BASE_URL.trimEnd('/'),
    private val cloudBaseUrl: String = BuildConfig.CLOUD_BASE_URL.trimEnd('/'),
    private val onRefreshTokenChange: (String?) -> Unit,
) {
    class ApiException(val status: Int, val code: String, message: String, val currentVersion: Int? = null) : Exception(message) {
        companion object {
            val offline = ApiException(0, "offline", "Can't reach VaultSpec Pass. Check your connection and try again.")
            val signedOut = ApiException(401, "unauthorized", "Your session has ended. Sign in again.")
        }
    }

    @Serializable private data class ErrorBody(val error: String, val message: String)

    private val http = OkHttpClient.Builder().callTimeout(30, TimeUnit.SECONDS).build()
    /** Files go straight to and from the storage bucket, which can take a while on a phone connection. */
    private val files = http.newBuilder().callTimeout(5, TimeUnit.MINUTES).readTimeout(60, TimeUnit.SECONDS).build()
    /** Fields without a value are left out: servers refuse ones they don't know. */
    private val json = Json(VSP.json) { explicitNulls = false }
    private val refreshLock = Mutex()
    private var accessToken: String? = null
    @Volatile var refreshToken: String? = null
        private set

    fun restore(refreshToken: String?) { this.refreshToken = refreshToken }

    fun adopt(session: SessionResponse) {
        accessToken = session.access_token
        setRefresh(session.refresh_token)
    }

    fun clear() {
        accessToken = null
        setRefresh(null)
    }

    private fun setRefresh(token: String?) {
        refreshToken = token
        onRefreshTokenChange(token)
    }

    // ─── VaultSpec Cloud (accounts) ──────────────────────────────────────────

    suspend fun cloudRegister(email: String, password: String) {
        send("POST", "/v1/auth/register", obj { put("email", email); put("password", password) }, null, cloudBaseUrl)
    }

    /** What Cloud wants after the account password. */
    sealed interface CloudLogin {
        /** A code was emailed. */
        data object CodeSent : CloudLogin
        /** Two-step sign-in is on: the code is the authenticator app's, or a recovery code. Nothing was emailed. */
        data object TotpRequired : CloudLogin
        /** The user's phone (VaultSpec Authenticator) was asked to approve; it shows [number] among others. */
        data class ApprovalPending(val requestId: String, val number: Int, val pollToken: String, val expiresAt: String) : CloudLogin
    }

    /**
     * Checks the account password. With [approval], Cloud asks the user's phone to approve first when they
     * have one set up; otherwise (or without one) it emails a code, or asks for the authenticator app's
     * when two-step sign-in is on.
     */
    suspend fun cloudLogin(email: String, password: String, approval: Boolean = false): CloudLogin {
        val reply = send("POST", "/v1/auth/login", obj {
            put("email", email); put("password", password); put("app", "pass")
            if (approval) { put("approval", true); put("device", "android") }
        }, null, cloudBaseUrl)
        val body = runCatching { Json.parseToJsonElement(reply) as? JsonObject }.getOrNull()
        fun str(key: String) = body?.get(key)?.jsonPrimitive?.contentOrNull
        return when (str("status")) {
            "approval_pending" -> CloudLogin.ApprovalPending(
                requestId = str("requestId") ?: throw badResponse(),
                number = str("number")?.toIntOrNull() ?: throw badResponse(),
                pollToken = str("pollToken") ?: throw badResponse(),
                expiresAt = str("expiresAt") ?: throw badResponse(),
            )
            "totp_required" -> CloudLogin.TotpRequired
            else -> CloudLogin.CodeSent
        }
    }

    /**
     * Whether the phone has answered a sign-in approval: null while waiting, the tokens once approved.
     * Throws "approval_denied" (401) or "approval_expired" (410).
     */
    suspend fun cloudApproval(id: String, pollToken: String): CloudTokens? {
        val reply = send("POST", "/v1/auth/approval", obj { put("id", id); put("pollToken", pollToken) }, null, cloudBaseUrl)
        val body = runCatching { Json.parseToJsonElement(reply) as? JsonObject }.getOrNull() ?: throw badResponse()
        fun str(key: String) = body[key]?.jsonPrimitive?.contentOrNull
        if (str("status") != "approved") return null
        return CloudTokens(str("accessToken") ?: throw badResponse(), str("refreshToken") ?: throw badResponse(), str("email"))
    }

    private fun badResponse() = ApiException(200, "bad_response", "VaultSpec Cloud sent a response this version can't read.")

    suspend fun cloudVerify(email: String, password: String, code: String): CloudTokens = decode(serializer(),
        send("POST", "/v1/auth/login/verify", obj { put("email", email); put("password", password); put("code", code); put("device", "android") }, null, cloudBaseUrl))

    suspend fun cloudRefresh(refreshToken: String): CloudTokens = decode(serializer(),
        send("POST", "/v1/auth/refresh", obj { put("refreshToken", refreshToken) }, null, cloudBaseUrl))

    suspend fun cloudLogout(refreshToken: String) {
        send("POST", "/v1/auth/logout", obj { put("refreshToken", refreshToken) }, null, cloudBaseUrl)
    }

    suspend fun cloudVerifyPassword(accessToken: String, password: String) {
        send("POST", "/v1/account/verify-password", obj { put("password", password) }, accessToken, cloudBaseUrl)
    }

    suspend fun cloudChangePassword(accessToken: String, current: String, new: String): CloudTokens = decode(serializer(),
        send("POST", "/v1/account/password", obj { put("currentPassword", current); put("newPassword", new) }, accessToken, cloudBaseUrl))

    // ─── Pass accounts ───────────────────────────────────────────────────────

    /** Exchanges a Cloud access token for a Pass session (or "setup_required"). */
    suspend fun signIn(cloudToken: String, device: String): CloudSignIn =
        call("POST", "/auth/cloud", buildJsonObject { put("cloud_token", cloudToken); put("device_name", device) })

    @Serializable
    private data class Setup(
        val cloud_token: String, val device_name: String, val kdf: VSP.KdfParams, val salt: String, val auth_key: String,
        val recovery_auth_key: String, val public_keys: VSP.PublicKeys.Serialized, val public_keys_signature: VSP.Signature,
        val account_key_password: VSP.Envelope, val account_key_recovery: VSP.Envelope, val private_keys: VSP.Envelope,
    )

    /** First use of Pass by a Cloud account: uploads the keys made on this device. */
    suspend fun setup(cloudToken: String, device: String, r: VSP.Registration): SessionResponse = decode(serializer(), send("POST", "/auth/setup",
        json.encodeToString(Setup.serializer(), Setup(cloudToken, device, r.kdf, r.salt, r.auth_key, r.recovery_auth_key, r.public_keys,
            r.public_keys_signature, r.account_key_password, r.account_key_recovery, r.private_keys)), null))

    /** Whether the account has two-step sign-in on now: it may have been turned on after this device signed in. */
    suspend fun checkTwoStep(cloudToken: String): Boolean = json.parseToJsonElement(authorized("POST", "/auth/two-step",
        json.encodeToString(JsonObject.serializer(), buildJsonObject { put("cloud_token", cloudToken) })))
        .jsonObject["two_step"]?.jsonPrimitive?.booleanOrNull == true

    suspend fun logout() {
        runCatching { authorized("POST", "/auth/logout", null) }
        clear()
    }

    @Serializable private data class ChangePassword(val current_auth_key: String, val new: VSP.NewCredentials, val unlock_mode: String)

    /** Re-seals the account key under a new unlock password; [unlockMode] says which password that is. */
    suspend fun changePassword(currentAuthKey: ByteArray, new: VSP.NewCredentials, unlockMode: String) {
        authorized("POST", "/auth/password", json.encodeToString(ChangePassword.serializer(), ChangePassword(VSP.b64(currentAuthKey), new, unlockMode)))
    }

    @Serializable private data class ResetSecondPassword(
        val cloud_token: String, val account_password: String? = null, val account_reauth_token: String? = null,
        val new: VSP.NewCredentials, val unlock_mode: String, val signature: VSP.Signature,
    )

    /** How Pass checks the VaultSpec account password: the password (version 1 accounts) or a reauth token (version 2). */
    sealed interface AccountProof {
        data class Password(val password: String) : AccountProof
        data class ReauthToken(val token: String) : AccountProof
    }

    /**
     * Forgot the second password: replaces it from this device, where the vault is open. With [unlockMode] "account",
     * re-seals the vault under an account password changed elsewhere (version 2: Pass's key came from the account key).
     */
    suspend fun resetSecondPassword(cloudToken: String, proof: AccountProof, new: VSP.NewCredentials, signature: VSP.Signature,
                                    unlockMode: String = "second_password") {
        val body = when (proof) {
            is AccountProof.Password -> ResetSecondPassword(cloudToken, account_password = proof.password, new = new, unlock_mode = unlockMode, signature = signature)
            is AccountProof.ReauthToken -> ResetSecondPassword(cloudToken, account_reauth_token = proof.token, new = new, unlock_mode = unlockMode, signature = signature)
        }
        authorized("POST", "/auth/second-password/reset", json.encodeToString(ResetSecondPassword.serializer(), body))
    }

    suspend fun deleteAccount(authKey: ByteArray) {
        authorized("DELETE", "/auth/account", json.encodeToString(JsonObject.serializer(), buildJsonObject { put("auth_key", VSP.b64(authKey)) }))
        clear()
    }

    // ─── Vaults ──────────────────────────────────────────────────────────────

    /** Everything since [since], a page at a time: a large vault never has to fit in one answer. app=4: follows policies. */
    suspend fun sync(since: Long): SyncResult {
        val path = "/sync?since=$since&page=1000&app=4"
        val first: SyncResult = decode(serializer(), authorized("GET", path, null))
        val items = first.items.toMutableList()
        var next = first.next
        while (next != null) {
            val more: SyncResult = decode(serializer(), authorized("GET", "$path&cursor=${java.net.URLEncoder.encode(next, "UTF-8")}", null))
            items += more.items
            next = more.next
        }
        return first.copy(items = items, next = null)
    }

    @Serializable private data class CreateVault(
        val id: String, val metadata: VSP.Envelope, val wrapped_key: VSP.WrappedKey, val org_id: String? = null, val kind: String? = null,
        val grant_signature: VSP.Signature? = null, val recovery_key: OrgRecoveryKey? = null,
    )

    /** [org]: for a vault that belongs to an organisation. */
    suspend fun createVault(id: String, metadata: VSP.Envelope, wrappedKey: VSP.WrappedKey, org: OrgVaultFields? = null) {
        authorized("POST", "/vaults", json.encodeToString(CreateVault.serializer(),
            CreateVault(id, metadata, wrappedKey, org?.org_id, org?.kind, org?.grant_signature, org?.recovery_key)))
    }

    @Serializable private data class PutItem(val data: VSPOrg.SealedItem, val expected_version: Int, val key_epoch: Int)

    suspend fun putItem(vault: String, item: String, data: VSPOrg.SealedItem, expectedVersion: Int, keyEpoch: Int = 1): RemoteItem =
        decode(serializer(), authorized("PUT", "/vaults/$vault/items/$item",
            json.encodeToString(PutItem.serializer(), PutItem(data, expectedVersion, keyEpoch))))

    suspend fun deleteItem(vault: String, item: String, expectedVersion: Int) {
        authorized("DELETE", "/vaults/$vault/items/$item?expected_version=$expectedVersion", null)
    }

    @Serializable private data class UpdateVault(val metadata: VSP.Envelope, val key_epoch: Int? = null)

    /** Servers from before key changes don't know key_epoch, so it's sent only once a key has changed. */
    private fun sent(epoch: Int) = epoch.takeIf { it > 1 }

    suspend fun updateVault(id: String, metadata: VSP.Envelope, keyEpoch: Int = 1) {
        authorized("PATCH", "/vaults/$id", json.encodeToString(UpdateVault.serializer(), UpdateVault(metadata, sent(keyEpoch))))
    }

    suspend fun changeVaultKey(vault: String, body: VaultKeyChange) {
        authorized("POST", "/vaults/$vault/rotate-key", json.encodeToString(VaultKeyChange.serializer(), body))
    }

    suspend fun deleteVault(id: String) {
        authorized("DELETE", "/vaults/$id", null)
    }

    @Serializable private data class MoveItem(
        val expected_version: Int, val to_vault_id: String, val to_item_id: String, val data: VSPOrg.SealedItem, val to_key_epoch: Int,
    )

    /** Moves an item to another vault: deleted here, created there as [toItem] (sealed for that vault). */
    suspend fun moveItem(vault: String, item: String, expectedVersion: Int, toVault: String, toItem: String, data: VSPOrg.SealedItem,
                         toKeyEpoch: Int = 1): RemoteItem =
        decode(serializer(), authorized("POST", "/vaults/$vault/items/$item/move",
            json.encodeToString(MoveItem.serializer(), MoveItem(expectedVersion, toVault, toItem, data, toKeyEpoch))))

    // ─── Sharing (api.md "Sharing") ──────────────────────────────────────────

    @Serializable private data class Lookup(val email: String)
    @Serializable private data class AddMember(val user_id: String, val role: String, val wrapped_key: VSP.WrappedKey, val grant_signature: VSP.Signature,
                                                val key_epoch: Int? = null)
    @Serializable private data class UpdateMember(val role: String, val grant_signature: VSP.Signature, val key_epoch: Int? = null)
    @Serializable private data class Invite(val email: String, val role: String)

    suspend fun lookup(email: String): UserKeys =
        decode(serializer(), authorized("POST", "/users/lookup", json.encodeToString(Lookup.serializer(), Lookup(email))))

    suspend fun userKeys(userId: String): UserKeys = decode(serializer(), authorized("GET", "/auth/keys/$userId", null))

    suspend fun members(vault: String): Members = decode(serializer(), authorized("GET", "/vaults/$vault/members", null))

    suspend fun addMember(vault: String, user: String, role: String, wrappedKey: VSP.WrappedKey, grantSignature: VSP.Signature, keyEpoch: Int = 1) {
        authorized("POST", "/vaults/$vault/members", json.encodeToString(AddMember.serializer(), AddMember(user, role, wrappedKey, grantSignature, sent(keyEpoch))))
    }

    suspend fun updateMember(vault: String, user: String, role: String, grantSignature: VSP.Signature, keyEpoch: Int = 1) {
        authorized("PATCH", "/vaults/$vault/members/$user", json.encodeToString(UpdateMember.serializer(), UpdateMember(role, grantSignature, sent(keyEpoch))))
    }

    suspend fun removeMember(vault: String, user: String) {
        authorized("DELETE", "/vaults/$vault/members/$user", null)
    }

    suspend fun invite(vault: String, email: String, role: String): RemoteInvite =
        decode(serializer(), authorized("POST", "/vaults/$vault/invites", json.encodeToString(Invite.serializer(), Invite(email, role))))

    suspend fun cancelInvite(vault: String, id: String) {
        authorized("DELETE", "/vaults/$vault/invites/$id", null)
    }

    // ─── Links to one item ───────────────────────────────────────────────────

    suspend fun shared(): SharedList = decode(serializer(), authorized("GET", "/shared", null))

    suspend fun createLink(link: NewLink): RemoteLink =
        decode(serializer(), authorized("POST", "/item-links", json.encodeToString(NewLink.serializer(), link)))

    suspend fun updateLink(id: String, change: LinkChange): RemoteLink =
        decode(serializer(), authorized("PATCH", "/item-links/$id", json.encodeToString(LinkChange.serializer(), change)))

    suspend fun revokeLink(id: String) {
        authorized("DELETE", "/item-links/$id", null)
    }

    /** Have I Been Pwned's list of leaked password hashes that start with [prefix] (five characters), padded so its size says nothing. */
    suspend fun pwnedRange(prefix: String): String = withContext(Dispatchers.IO) {
        val request = Request.Builder().url("https://api.pwnedpasswords.com/range/$prefix").header("Add-Padding", "true").build()
        try {
            http.newCall(request).execute().use { if (it.isSuccessful) it.body?.string().orEmpty() else throw IOException() }
        } catch (e: IOException) {
            throw ApiException(0, "breach_check", "Have I Been Pwned couldn't be reached. Try again later.")
        }
    }

    // ─── Organisations (api.md "Organisations") ──────────────────────────────

    suspend fun orgInvites(): List<OrgInvite> = decode(ListSerializer(OrgInvite.serializer()), authorized("GET", "/org-invites", null))

    suspend fun answerOrgInvite(id: String, accept: Boolean) {
        authorized("POST", "/org-invites/$id/${if (accept) "accept" else "decline"}", null)
    }

    suspend fun report(org: String, events: List<ReportedEvent>) {
        authorized("POST", "/orgs/$org/events", json.encodeToString(JsonObject.serializer(), buildJsonObject {
            put("events", json.encodeToJsonElement(ListSerializer(ReportedEvent.serializer()), events))
        }))
    }

    suspend fun orgLog(org: String, after: Int): OrgLog = decode(serializer(), authorized("GET", "/orgs/$org/log?after=$after", null))

    suspend fun orgPeople(org: String): List<OrgPerson> = decode(ListSerializer(OrgPerson.serializer()), authorized("GET", "/orgs/$org/people", null))

    // ─── Teams (api.md "Teams") ──────────────────────────────────────────────

    @Serializable private data class ShareWithTeam(val role: String, val wrapped_key: VSP.WrappedKey, val team_epoch: Int,
                                                   val grant_signature: VSP.Signature, val key_epoch: Int)

    suspend fun orgTeams(org: String): List<RemoteTeam> = decode(ListSerializer(RemoteTeam.serializer()), authorized("GET", "/orgs/$org/teams", null))

    suspend fun changeTeamKey(org: String, team: String, body: TeamKeyChange) {
        authorized("POST", "/orgs/$org/teams/$team/rotate-key", json.encodeToString(TeamKeyChange.serializer(), body))
    }

    suspend fun shareWithTeam(vault: String, team: String, role: String, key: TeamVaultKey, keyEpoch: Int) {
        authorized("PUT", "/vaults/$vault/teams/$team", json.encodeToString(ShareWithTeam.serializer(),
            ShareWithTeam(role, key.wrapped_key, key.team_epoch, key.grant_signature, keyEpoch)))
    }

    suspend fun unshareWithTeam(vault: String, team: String) {
        authorized("DELETE", "/vaults/$vault/teams/$team", null)
    }

    // ─── Attachments ─────────────────────────────────────────────────────────

    suspend fun newAttachment(vault: String, item: String, id: String, size: Int): AttachmentUpload =
        decode(serializer(), authorized("POST", "/vaults/$vault/items/$item/attachments", obj { put("id", id); put("size", size) }))

    suspend fun completeAttachment(vault: String, id: String) {
        authorized("POST", "/vaults/$vault/attachments/$id/complete", null)
    }

    suspend fun attachmentDownload(vault: String, id: String): AttachmentDownload =
        decode(serializer(), authorized("GET", "/vaults/$vault/attachments/$id", null))

    suspend fun deleteAttachment(vault: String, id: String) {
        authorized("DELETE", "/vaults/$vault/attachments/$id", null)
    }

    suspend fun storageUsage(): StorageUsage = decode(serializer(), authorized("GET", "/attachments/usage", null))

    /** PUTs encrypted bytes to a presigned bucket URL, with exactly the headers the API gave. No Authorization. */
    suspend fun upload(url: String, headers: Map<String, String>, blob: ByteArray) = withContext(Dispatchers.IO) {
        val type = headers.entries.firstOrNull { it.key.equals("Content-Type", true) }?.value ?: "application/octet-stream"
        val request = Request.Builder().url(url).put(blob.toRequestBody(type.toMediaType()))
            .apply { headers.forEach { (k, v) -> if (!k.equals("Content-Type", true)) header(k, v) } }.build()
        val response = try { files.newCall(request).execute() } catch (e: IOException) { throw ApiException.offline }
        response.use { if (!it.isSuccessful) throw ApiException(it.code, "upload_failed", "The file couldn't be uploaded (${it.code}). Try again.") }
    }

    suspend fun download(url: String): ByteArray = withContext(Dispatchers.IO) {
        val response = try { files.newCall(Request.Builder().url(url).build()).execute() } catch (e: IOException) { throw ApiException.offline }
        response.use {
            if (!it.isSuccessful) throw ApiException(it.code, "download_failed", "The file couldn't be downloaded (${it.code}). Try again.")
            it.body?.bytes() ?: ByteArray(0)
        }
    }

    // ─── Transport ───────────────────────────────────────────────────────────

    private fun obj(build: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): String =
        json.encodeToString(JsonObject.serializer(), buildJsonObject(build))

    private suspend inline fun <reified T> call(method: String, path: String, body: JsonObject): T =
        decode(serializer(), send(method, path, json.encodeToString(JsonObject.serializer(), body), null))

    private fun <T> decode(serializer: KSerializer<T>, text: String): T = try {
        json.decodeFromString(serializer, text)
    } catch (e: Exception) {
        throw ApiException(200, "bad_response", "VaultSpec Pass sent a response this version can't read.")
    }

    private suspend fun authorized(method: String, path: String, body: String?): String {
        if (accessToken == null) refresh(null)
        return try {
            send(method, path, body, accessToken)
        } catch (e: ApiException) {
            if (e.code != "unauthorized") throw e
            refresh(accessToken)
            send(method, path, body, accessToken)
        }
    }

    private suspend fun refresh(stale: String?) = refreshLock.withLock {
        if (accessToken != null && accessToken != stale) return@withLock  // another call already refreshed
        val token = refreshToken ?: throw ApiException.signedOut
        try {
            val tokens: Tokens = decode(serializer(), send("POST", "/auth/refresh",
                json.encodeToString(JsonObject.serializer(), buildJsonObject { put("refresh_token", token) }), null))
            accessToken = tokens.access_token
            setRefresh(tokens.refresh_token)
        } catch (e: ApiException) {
            if (e.status == 401) { clear(); throw ApiException.signedOut }
            throw e
        }
    }

    private suspend fun send(method: String, path: String, body: String?, token: String?, base: String = baseUrl): String = withContext(Dispatchers.IO) {
        val requestBody = body?.toRequestBody("application/json".toMediaType())
        val request = Request.Builder().url(base + path)
            .method(method, requestBody ?: if (method in setOf("POST", "PUT", "PATCH")) "".toRequestBody() else null)
            .header("Accept", "application/json")
            .apply { token?.let { header("Authorization", "Bearer $it") } }
            .build()
        val response = try { http.newCall(request).execute() } catch (e: IOException) { throw ApiException.offline }
        response.use {
            val text = it.body?.string().orEmpty()
            if (!it.isSuccessful) {
                val parsed = runCatching { json.decodeFromString(ErrorBody.serializer(), text) }.getOrNull()
                throw ApiException(it.code, parsed?.error ?: "http_${it.code}",
                    parsed?.message ?: "Something went wrong (${it.code}). Try again.",
                    it.header("X-Current-Version")?.toIntOrNull())
            }
            text
        }
    }
}
