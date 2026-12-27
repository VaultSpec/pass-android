package com.vaultspec.pass.net

import com.vaultspec.pass.BuildConfig
import com.vaultspec.pass.crypto.VSP
import com.vaultspec.pass.data.CloudTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.serializer
import me.vaultspec.pass.core.ApiCallException
import me.vaultspec.pass.core.PassApi
import me.vaultspec.pass.core.SessionKeeper

/**
 * The older VaultSpec Cloud sign-in (an emailed code, or the phone's approval) for accounts made before version 2, and
 * Have I Been Pwned's ranges. Pass itself goes through pass-core's PassApp; the transport here is pass-core's too.
 */
class ApiClient(
    baseUrl: String = BuildConfig.API_BASE_URL.trimEnd('/'),
    cloudBaseUrl: String = BuildConfig.CLOUD_BASE_URL.trimEnd('/'),
    onRefreshTokenChange: (String?) -> Unit = {},
) {
    class ApiException(val status: Int, val code: String, message: String, val currentVersion: Int? = null) : Exception(message) {
        companion object {
            val offline = ApiException(0, "offline", "Can't reach VaultSpec Pass. Check your connection and try again.")
            val signedOut = ApiException(401, "unauthorized", "Your session has ended. Sign in again.")
        }
    }

    /** Fields without a value are left out: servers refuse ones they don't know. */
    private val json = Json(VSP.json) { explicitNulls = false }
    private val core = PassApi(baseUrl, cloudBaseUrl, "Android", null, object : SessionKeeper {
        override fun refreshTokenChanged(token: String?) = onRefreshTokenChange(token)
    })

    // ─── VaultSpec Cloud (accounts) ──────────────────────────────────────────

    suspend fun cloudRegister(email: String, password: String) {
        send("POST", "/v1/auth/register", obj { put("email", email); put("password", password) }, null, cloud = true)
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
        }, null, cloud = true)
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
        val reply = send("POST", "/v1/auth/approval", obj { put("id", id); put("pollToken", pollToken) }, null, cloud = true)
        val body = runCatching { Json.parseToJsonElement(reply) as? JsonObject }.getOrNull() ?: throw badResponse()
        fun str(key: String) = body[key]?.jsonPrimitive?.contentOrNull
        if (str("status") != "approved") return null
        return CloudTokens(str("accessToken") ?: throw badResponse(), str("refreshToken") ?: throw badResponse(), str("email"))
    }

    /**
     * A version 2 sign-in waiting for its second step ([loginId]): asks the user's phone to approve instead of a code.
     * Null when no phone is set up for it, or this Cloud doesn't offer it. Asking again sends a new request.
     */
    suspend fun cloudAskPhone(loginId: String): CloudLogin.ApprovalPending? {
        val reply = try {
            send("POST", "/v2/login/approval", obj { put("loginId", loginId) }, null, cloud = true)
        } catch (e: ApiException) {
            if (e.status == 404) return null else throw e
        }
        val body = runCatching { Json.parseToJsonElement(reply) as? JsonObject }.getOrNull() ?: throw badResponse()
        fun str(key: String) = body[key]?.jsonPrimitive?.contentOrNull
        if (str("status") != "approval_pending") return null
        // Counted from now, so a wrong clock here doesn't matter
        val expires = str("expiresIn")?.toLongOrNull()?.let { java.time.Instant.now().plusSeconds(it).toString() } ?: str("expiresAt")
        return CloudLogin.ApprovalPending(
            requestId = str("requestId") ?: throw badResponse(),
            number = str("number")?.toIntOrNull() ?: throw badResponse(),
            pollToken = str("pollToken") ?: throw badResponse(),
            expiresAt = expires ?: throw badResponse(),
        )
    }

    /** Whether the phone approved [cloudAskPhone]'s request; the poll token is then the code. Throws once denied or expired. */
    suspend fun cloudPhoneApproved(loginId: String, requestId: String, pollToken: String): Boolean {
        val reply = send("POST", "/v2/login/approval/check",
            obj { put("loginId", loginId); put("requestId", requestId); put("pollToken", pollToken) }, null, cloud = true)
        val body = runCatching { Json.parseToJsonElement(reply) as? JsonObject }.getOrNull() ?: throw badResponse()
        return body["status"]?.jsonPrimitive?.contentOrNull == "approved"
    }

    private fun badResponse() = ApiException(200, "bad_response", "VaultSpec Cloud sent a response this version can't read.")

    suspend fun cloudVerify(email: String, password: String, code: String): CloudTokens = decode(serializer(),
        send("POST", "/v1/auth/login/verify", obj { put("email", email); put("password", password); put("code", code); put("device", "android") }, null, cloud = true))

    suspend fun cloudRefresh(refreshToken: String): CloudTokens = decode(serializer(),
        send("POST", "/v1/auth/refresh", obj { put("refreshToken", refreshToken) }, null, cloud = true))

    suspend fun cloudLogout(refreshToken: String) {
        send("POST", "/v1/auth/logout", obj { put("refreshToken", refreshToken) }, null, cloud = true)
    }

    /** Have I Been Pwned's list of leaked password hashes that start with [prefix] (five characters), padded so its size says nothing. */
    suspend fun pwnedRange(prefix: String): String = withContext(Dispatchers.IO) {
        try {
            core.download("https://api.pwnedpasswords.com/range/$prefix", mapOf("Add-Padding" to "true"), 1uL shl 20).decodeToString()
        } catch (e: ApiCallException) {
            throw ApiException(0, "breach_check", "Have I Been Pwned couldn't be reached. Try again later.")
        }
    }

    // ─── Transport ───────────────────────────────────────────────────────────

    private fun obj(build: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): String =
        json.encodeToString(JsonObject.serializer(), buildJsonObject(build))

    private fun <T> decode(serializer: KSerializer<T>, text: String): T = try {
        json.decodeFromString(serializer, text)
    } catch (e: Exception) {
        throw ApiException(200, "bad_response", "VaultSpec Pass sent a response this version can't read.")
    }

    /** A Pass call without the session, or a VaultSpec Cloud call ([cloud]) with a Cloud token when it needs one. */
    private suspend fun send(method: String, path: String, body: String?, token: String?, cloud: Boolean = false): String = io {
        if (cloud) core.cloudCall(method, path, body, token) else core.openCall(method, path, body)
    }

    /** Off the main thread, with the core's errors as this app's. */
    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) {
        try {
            block()
        } catch (e: ApiCallException) {
            throw when (e) {
                is ApiCallException.Offline -> ApiException.offline
                is ApiCallException.SignedOut -> ApiException.signedOut
                is ApiCallException.Server -> ApiException(e.status.toInt(), e.code, e.reason, e.currentVersion?.toInt())
                is ApiCallException.BadResponse -> ApiException(200, "bad_response", "VaultSpec sent a response this version can't read.")
            }
        }
    }
}
