package com.vaultspec.pass.data

import com.vaultspec.pass.crypto.VSP
import com.vaultspec.pass.crypto.VSPOrg
import com.vaultspec.pass.net.ApiClient
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

/*
 * Sharing a vault (business plan B1; api.md "Sharing", protocol.md §8.3). The same as the web app's
 * lib/sharing.ts and PassCore's PassStore+Sharing.swift.
 */

/**
 * Someone to share with, or a member: their keys, checked, and how they compare with what this device remembered.
 * NEW: never shared with from this device · SAME: the key seen before · CHANGED: a different key, normal after they
 * reset their account but also what an attack looks like, so it needs a fingerprint check.
 */
data class Person(val id: String, val email: String, val keys: VSP.PublicKeys, val keyVersion: Int, val keyHash: String,
                  val keyStatus: KeyStatus) {
    enum class KeyStatus { NEW, SAME, CHANGED }
    val fingerprint get() = keys.fingerprint
}

/** What this device remembers about someone's keys: the hash it saw first (protocol §8.4 key_hash). */
@Serializable
data class KeyPin(val hash: String, val email: String)

/** Whether whoever added a member signed this role for this vault key. The owner has no grant. */
enum class GrantStatus { OWNER, VERIFIED, UNVERIFIED, FAILED }

data class MemberView(val userId: String, val email: String, val role: String, val isMe: Boolean, val addedByEmail: String?,
                      /** null while their keys couldn't be fetched. */ val person: Person?, val grant: GrantStatus)

data class VaultMembers(val members: List<MemberView>, val invites: List<RemoteInvite>, val teams: List<VaultTeamView> = emptyList())

object Sharing {
    val roles = listOf("viewer", "editor", "admin")

    fun roleName(role: String) = when (role) {
        "owner" -> "Owner"
        "admin" -> "Admin"
        "editor" -> "Can edit"
        else -> "Can view"
    }

    fun roleHint(role: String) = when (role) {
        "admin" -> "Also shares the vault and manages people"
        "editor" -> "Also adds, changes and deletes items"
        else -> "Sees and copies items"
    }

    /** Checks the bundle signs itself (protocol §4), then compares it with what this device remembered. */
    fun person(found: UserKeys, pins: Map<String, KeyPin>): Person {
        val keys = found.public_keys.keys()
        if (!VSP.verify(keys, VSP.bundleMessage(keys), found.public_keys_signature)) {
            throw PassStore.UserException("Their keys aren't signed correctly. Don't share with this account, and contact VaultSpec support.")
        }
        val hash = VSPOrg.keyHash(keys)
        val status = pins[found.user_id]?.let { if (it.hash == hash) Person.KeyStatus.SAME else Person.KeyStatus.CHANGED } ?: Person.KeyStatus.NEW
        return Person(found.user_id, found.email, keys, found.key_version, hash, status)
    }

    fun grantMessage(vault: String, epoch: Int, recipient: String, recipientEpoch: Int, role: String, vaultKey: ByteArray, signer: String,
                     org: String? = null) =
        VSPOrg.grantMessage(org, VSPOrg.Binding(VSPOrg.KeyType.VAULT, vault, epoch, VSPOrg.RecipientKind.USER, recipient, recipientEpoch),
            role, vaultKey, signer)

    /**
     * The server doesn't keep the recipient's key version from when the grant was signed, and people reset their keys,
     * so every version up to the current one is tried, newest first. No signature is "unverified", never an error.
     */
    fun checkGrant(signature: VSP.Signature?, signer: VSP.PublicKeys, vaultKey: ByteArray, vault: String, epoch: Int,
                   recipient: String, role: String, signerId: String, recipientKeyVersion: Int, org: String? = null): GrantStatus {
        if (role == "owner") return GrantStatus.OWNER
        if (signature == null || role !in roles) return GrantStatus.UNVERIFIED
        for (version in maxOf(1, recipientKeyVersion) downTo 1) {
            val message = runCatching { grantMessage(vault, epoch, recipient, version, role, vaultKey, signerId, org) }.getOrNull() ?: continue
            if (VSP.verify(signer, message, signature)) return GrantStatus.VERIFIED
        }
        return GrantStatus.FAILED
    }
}

// ─── PassStore ───────────────────────────────────────────────────────────────

private const val PINS_INFO = "vsp:android:key-pins"
private val pinsSerializer = MapSerializer(String.serializer(), KeyPin.serializer())

/** Sealed with the account key, so they can't be swapped quietly on disk. */
private fun PassStore.loadPins(): MutableMap<String, KeyPin> {
    keyPins?.let { return it }
    val pins = runCatching {
        val key = accountKey!!
        val raw = prefs.getString("pins.${account!!.user_id}", null)!!
        val envelope = VSP.json.decodeFromString(VSP.Envelope.serializer(), raw)
        VSP.json.decodeFromString(pinsSerializer, VSP.open(VSP.hkdf(key, PINS_INFO), envelope, PINS_INFO).decodeToString())
    }.getOrNull()?.toMutableMap() ?: mutableMapOf()
    keyPins = pins
    return pins
}

/** Remembers this key for them: after sharing, or after comparing fingerprints. */
fun PassStore.trust(person: Person) {
    val pins = loadPins()
    pins[person.id] = KeyPin(person.keyHash, person.email)
    fetchedKeys.remove(person.id)
    val key = accountKey ?: return
    val user = account?.user_id ?: return
    val sealed = VSP.seal(VSP.hkdf(key, PINS_INFO), VSP.json.encodeToString(pinsSerializer, pins).toByteArray(), PINS_INFO)
    prefs.edit().putString("pins.$user", VSP.json.encodeToString(VSP.Envelope.serializer(), sealed)).apply()
}

internal suspend fun PassStore.keysOf(userId: String): Person =
    fetchedKeys[userId] ?: Sharing.person(api.userKeys(userId), loadPins()).also { fetchedKeys[userId] = it }

/** Your own fingerprint, to read out when someone compares. */
val PassStore.myFingerprint: String get() = runCatching { account!!.public_keys.keys().fingerprint }.getOrDefault("")

/** Finds someone to share with. null: no Pass account uses that email, so offer an invitation. */
suspend fun PassStore.findPerson(email: String): Person? = try {
    val found = Sharing.person(api.lookup(email.trim()), loadPins())
    if (found.id == account?.user_id) throw PassStore.UserException("That's you. Enter someone else's email.")
    found
} catch (e: ApiClient.ApiException) {
    if (e.code == "not_found") null else throw e
}

suspend fun PassStore.membersOf(vault: VaultInfo): VaultMembers {
    val result: Members = api.members(vault.id)
    val emails = result.members.associate { it.user_id to it.email }
    val members = result.members.map { m ->
        val person = runCatching { keysOf(m.user_id) }.getOrNull()
        val grant = if (m.role == "owner") GrantStatus.OWNER else {
            val signer = runCatching { keysOf(m.added_by) }.getOrNull()
            if (person == null || signer == null) GrantStatus.UNVERIFIED
            else Sharing.checkGrant(m.grant_signature, signer.keys, vault.key, vault.id, vault.epoch, m.user_id, m.role, m.added_by,
                person.keyVersion, vault.orgId)
        }
        MemberView(m.user_id, m.email, m.role, m.user_id == account?.user_id, if (m.role == "owner") null else emails[m.added_by], person, grant)
    }
    val teams = result.teams.map { t ->
        val signer = runCatching { keysOf(t.added_by) }.getOrNull()
        VaultTeamView(t.team_id, t.name, t.role, signer?.email, if (signer == null) GrantStatus.UNVERIFIED else VaultKeys.checkTeamGrant(
            t.grant_signature, signer.keys, t.added_by, t.team_id, t.team_epoch, t.role, vault.id, vault.orgId, vault.key, vault.epoch))
    }
    return VaultMembers(members, result.invites, teams)
}

/**
 * Wraps the vault key for their checked X-Wing key and signs the grant. A key that changed since this device last
 * saw it needs [keyChecked] (they compared fingerprints) first.
 */
suspend fun PassStore.share(vault: VaultInfo, person: Person, role: String, keyChecked: Boolean = false) {
    val keys = privateKeys ?: throw PassStore.UserException("Unlock first.")
    val me = account?.user_id ?: throw PassStore.UserException("Unlock first.")
    if (!vault.canShare) throw PassStore.UserException("Only the vault's owner and admins can share it.")
    // Inside an organisation the signed record says which keys are theirs; outside, this device's memory does
    if (vault.orgId != null) checkInLog(person, vault.orgId)
    else if (person.keyStatus == Person.KeyStatus.CHANGED && !keyChecked) {
        throw PassStore.UserException("Their key changed. Compare fingerprints before sharing.")
    }
    try {
        withKey(vault.id) { v ->
            val wrapped = if (v.orgId == null && v.epoch == 1) VSP.wrapVaultKey(v.key, person.keys, v.id, person.id)
                else VSPOrg.wrap(v.key, person.keys.xwing, Orgs.vaultBinding(v.id, v.epoch, person.id, person.keyVersion))
            val signature = VSP.sign(keys, Sharing.grantMessage(v.id, v.epoch, person.id, person.keyVersion, role, v.key, me, v.orgId))
            api.addMember(v.id, person.id, role, wrapped, signature, v.epoch)
        }
    } catch (e: ApiClient.ApiException) {
        if (e.code == "exists") throw PassStore.UserException("${person.email} already has access.")
        throw e
    }
    trust(person)
    sync()
}

suspend fun PassStore.changeRole(vault: VaultInfo, member: MemberView, role: String) {
    val keys = privateKeys ?: throw PassStore.UserException("Unlock first.")
    val me = account?.user_id ?: throw PassStore.UserException("Unlock first.")
    val person = member.person ?: keysOf(member.userId)
    withKey(vault.id) { v ->
        val message = Sharing.grantMessage(v.id, v.epoch, person.id, person.keyVersion, role, v.key, me, v.orgId)
        api.updateMember(v.id, member.userId, role, VSP.sign(keys, message), v.epoch)
    }
    sync()
}

/** The server stops sending them the vault; their apps delete it on the next sync. */
suspend fun PassStore.remove(member: MemberView, vault: VaultInfo) {
    api.removeMember(vault.id, member.userId)
    sync()
}

/** Leaves a vault someone shared with you. It's deleted from this device straight away. */
suspend fun PassStore.leave(vault: VaultInfo) {
    val me = account?.user_id
    if (vault.isPrivateWork) throw PassStore.UserException("Your private work vault stays with you while you're in the organisation.")
    if (vault.isOwner || me == null) throw PassStore.UserException("You own this vault. Delete it instead.")
    api.removeMember(vault.id, me)
    dropVault(vault.id)
    sync()
}

suspend fun PassStore.invite(email: String, vault: VaultInfo, role: String) {
    try {
        api.invite(vault.id, email.trim(), role)
    } catch (e: ApiClient.ApiException) {
        if (e.code == "exists") throw PassStore.UserException("They already use VaultSpec Pass. Share with them directly.")
        throw e
    }
}

suspend fun PassStore.cancel(invite: RemoteInvite, vault: VaultInfo) = api.cancelInvite(vault.id, invite.id)

/** Someone you invited set up Pass: fetch their keys so you can compare fingerprints and share. */
suspend fun PassStore.invitedPerson(invite: RemoteInvite): Person =
    keysOf(invite.user_id ?: throw PassStore.UserException("They haven't set up VaultSpec Pass yet."))

/** Checks the grant that gave you a shared vault: who signed it, for this key and your role. */
suspend fun PassStore.myGrant(vault: VaultInfo): Pair<Person?, GrantStatus> {
    if (vault.isOwner) return null to GrantStatus.OWNER
    val addedBy = vault.addedBy ?: return null to GrantStatus.UNVERIFIED
    val me = account?.user_id ?: return null to GrantStatus.UNVERIFIED
    val by = runCatching { keysOf(addedBy) }.getOrNull() ?: return null to GrantStatus.UNVERIFIED
    val remote = remoteVault(vault.id)
    if (remote?.wrapped_key == null) remote?.teams?.firstOrNull()?.let { return by to teamGrant(vault, it, by.keys) }
    return by to Sharing.checkGrant(remote?.grant_signature, by.keys, vault.key, vault.id, vault.epoch, me, remote?.role ?: vault.role, addedBy,
        account?.key_version ?: 1, vault.orgId)
}
