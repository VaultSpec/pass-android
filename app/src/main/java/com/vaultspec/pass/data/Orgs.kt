package com.vaultspec.pass.data

import com.vaultspec.pass.crypto.VSP
import com.vaultspec.pass.crypto.VSPOrg
import com.vaultspec.pass.net.ApiClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.net.URI
import java.util.UUID

/*
 * Organisations (business plan B2; api.md "Organisations", protocol.md §8). The same as the web app's lib/orgs.ts and
 * PassCore's PassStore+Orgs.swift. The app accepts invitations, keeps the private work vault and shares work vaults;
 * people are managed in the admin panel on the web.
 */

/** [problem]: why its signed record can't be relied on; null when it checks out, or hasn't been checked since unlocking. */
data class OrgInfo(val remote: RemoteOrg, val problem: String? = null) {
    val id get() = remote.id
    val name get() = remote.name
    val isActive get() = remote.status == "active"
    /** Why its vaults are held back from this device; empty when they aren't. */
    val withheld get() = if (isActive) remote.withheld else emptyList()
    /** Its plan isn't paid for, so its vaults can be opened and copied from but not changed (api.md "Billing"). */
    val isReadOnly get() = isActive && remote.read_only_at?.let { at ->
        runCatching { java.time.OffsetDateTime.parse(at).toInstant() <= java.time.Instant.now() }.getOrDefault(false)
    } == true
    /** Said when someone tries to change them. */
    /** Says nothing about paying: Google Play doesn't allow apps to send people elsewhere to pay. */
    val readOnlyReason get() = "$name's vaults are read-only right now. " +
        if (remote.role in setOf("owner", "billing")) "See the email we sent you." else "Contact its owner."
    /** Said while it waits to be deleted (api.md "Organisations"); null otherwise. */
    val deletionNotice get() = remote.delete_at?.takeIf { isActive }?.let { at ->
        runCatching { java.time.OffsetDateTime.parse(at).atZoneSameInstant(java.time.ZoneId.systemDefault()).toLocalDate() }.getOrNull()
    }?.let { day ->
        val date = day.format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.LONG))
        "$name will be deleted on $date, with all its work vaults. Copy anything you need before then."
    }
    /** Owners and admins make shared work vaults, and everyone if its policies say so. */
    val canCreateVaults get() = isActive && !remote.frozen && problem == null && withheld.isEmpty() && !isReadOnly &&
        (remote.role in Orgs.MANAGERS || remote.policies?.create_vaults == "everyone")
    /** Said wherever its vaults are listed. */
    val access get() = "$name's owners can open these vaults"
}

/** Vaults as the app lists them: personal ones first ([org] null), then each organisation's. */
data class VaultGroup(val org: OrgInfo?, val vaults: List<VaultInfo>) {
    val title get() = org?.name ?: "Personal"
    val access get() = org?.access ?: "Only you, and people you share with"
}

/** What this device remembers about an organisation: entry 1's hash from the invitation, and the last checked state. */
@Serializable
data class OrgPin(val first: String? = null, val state: VSPOrg.State? = null)

object Orgs {
    val MANAGERS = setOf("owner", "admin")

    /** The record is wrong, not merely unreachable. */
    class LogProblem(message: String) : Exception(message)

    fun roleName(role: String) = when (role) {
        "owner" -> "Owner"; "admin" -> "Admin"; "billing" -> "Billing"; "auditor" -> "Auditor"; else -> "Member"
    }

    fun groups(vaults: List<VaultInfo>, orgs: List<OrgInfo>): List<VaultGroup> {
        val known = orgs.map { it.id }.toSet()
        return listOf(VaultGroup(null, vaults.filter { it.orgId !in known })) +
            orgs.map { org -> VaultGroup(org, vaults.filter { it.orgId == org.id }) }.filter { it.vaults.isNotEmpty() }
    }

    /**
     * Brings a trusted state up to the server's log. With none, the whole log is replayed and pinned to the
     * invitation's first hash. Throws rather than skip anything.
     */
    fun advance(known: VSPOrg.State?, log: OrgLog, org: String, firstHash: String?): VSPOrg.State {
        val keys = log.keys.values.map { it.keys() }
        val state = if (known == null) VSPOrg.verify(log.entries, keys, firstHash?.let { VSPOrg.Pin(1, it) })
        else keys.associateBy(VSPOrg::keyHash).let { byHash -> log.entries.fold(known) { s, entry -> VSPOrg.apply(s, entry, byHash) } }
        if (state.org != org) throw LogProblem("This log belongs to another organisation.")
        return state
    }

    /** The server says where its log ends; it must never be behind, or differ from, what this device already checked. */
    fun checkHead(state: VSPOrg.State, org: RemoteOrg) {
        if (org.log_seq < state.seq || (org.log_seq == state.seq && org.log_head != state.head)) {
            throw LogProblem("The organisation's record is older than the one this device already checked.")
        }
    }

    fun vaultBinding(vault: String, epoch: Int, user: String, keyVersion: Int) =
        VSPOrg.Binding(VSPOrg.KeyType.VAULT, vault, epoch, VSPOrg.RecipientKind.USER, user, keyVersion)

    /** The organisation's recovery key, if it's the one its signed record names. */
    fun recoveryKey(org: RemoteOrg, state: VSPOrg.State): VaultKeys.Recovery {
        val xwing = org.recovery_public?.let(VSP::unb64)
        val logged = state.recovery
        if (xwing == null || logged == null || logged.epoch != org.recovery_epoch || VSPOrg.xwingKeyHash(xwing) != logged.key_hash) {
            throw LogProblem("The organisation's recovery key doesn't match its signed record.")
        }
        return VaultKeys.Recovery(xwing, logged.epoch)
    }

    /**
     * A new organisation vault: its key wrapped for its maker and for the recovery key (checked against the log),
     * both grants signed.
     */
    fun vaultKeys(org: RemoteOrg, state: VSPOrg.State, vault: String, key: ByteArray, kind: String, me: String, keyVersion: Int,
                  keys: VSP.PrivateKeys): Pair<VSP.WrappedKey, OrgVaultFields> {
        val recovery = recoveryKey(org, state)
        val mine = vaultBinding(vault, 1, me, keyVersion)
        return VSPOrg.wrap(key, keys.publicKeys().xwing, mine) to OrgVaultFields(
            org.id, kind, VSP.sign(keys, VSPOrg.grantMessage(org.id, mine, "admin", key, me)),
            VaultKeys.recoveryGrant(org.id, recovery, vault, 1, key, me, keys))
    }

    private fun host(url: String): String? = url.trim().takeIf { it.isNotEmpty() }?.let { text ->
        runCatching { URI(if ("://" in text) text else "https://$text").host?.lowercase() }.getOrNull()
    }

    /** The organisation a login belongs to: one of its domains (or a subdomain) is the site, or the username's domain. */
    fun workSite(orgs: List<OrgInfo>, urls: List<String>, username: String): OrgInfo? {
        val hosts = urls.mapNotNull(::host) +
            listOfNotNull(username.lastIndexOf('@').takeIf { it > 0 }?.let { username.substring(it + 1).trim().lowercase() })
        return orgs.firstOrNull { org -> org.remote.domains.any { d -> hosts.any { it == d || it.endsWith(".$d") } } }
    }

    /** The work vault to suggest for a new login: your private one first. null when it isn't for a work site. */
    fun workVault(orgs: List<OrgInfo>, vaults: List<VaultInfo>, urls: List<String>, username: String): Pair<OrgInfo, VaultInfo>? {
        val org = workSite(orgs.filter { it.isActive }, urls, username) ?: return null
        val editable = vaults.filter { it.canEdit && it.orgId == org.id }
        return (editable.firstOrNull { it.isPrivateWork } ?: editable.firstOrNull())?.let { org to it }
    }
}

// ─── PassStore: the signed record ────────────────────────────────────────────

private const val ORGS_INFO = "vsp:android:orgs"
private val orgPinsSerializer = MapSerializer(String.serializer(), OrgPin.serializer())

/** Sealed with the account key, so the record can't be swapped quietly on disk. */
private fun PassStore.loadOrgPins(): MutableMap<String, OrgPin> {
    orgPins?.let { return it }
    val pins = runCatching {
        val envelope = VSP.json.decodeFromString(VSP.Envelope.serializer(), prefs.getString("orgs.${account!!.user_id}", null)!!)
        VSP.json.decodeFromString(orgPinsSerializer, VSP.open(VSP.hkdf(accountKey!!, ORGS_INFO), envelope, ORGS_INFO).decodeToString())
    }.getOrNull()?.toMutableMap() ?: mutableMapOf()
    orgPins = pins
    return pins
}

private fun PassStore.pinOrg(id: String, change: (OrgPin) -> OrgPin) {
    val key = accountKey ?: return
    val user = account?.user_id ?: return
    val pins = loadOrgPins()
    pins[id] = change(pins[id] ?: OrgPin())
    val sealed = VSP.seal(VSP.hkdf(key, ORGS_INFO), VSP.json.encodeToString(orgPinsSerializer, pins).toByteArray(), ORGS_INFO)
    prefs.edit().putString("orgs.$user", VSP.json.encodeToString(VSP.Envelope.serializer(), sealed)).apply()
}

/** Checks each organisation's record up to where the server says it ends. Never throws: problems are shown. */
internal suspend fun PassStore.checkOrgs(orgs: List<RemoteOrg>) {
    for (org in orgs.filter { it.status == "active" }) {
        val problem = try {
            advance(org)
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiClient.ApiException) {
            // Offline or a server error isn't evidence of anything; a record that fails its checks is
            "Its signed record couldn't be checked. Sync to try again."
        } catch (e: Exception) {
            if (e is VSPOrg.LogException && e.code == "unsupported") "Update VaultSpec Pass to use this organisation."
            else "Its signed record doesn't check out. Don't use it until you've asked an owner and VaultSpec support."
        }
        if (problem == null) orgProblems.remove(org.id) else orgProblems[org.id] = problem
    }
}

private suspend fun PassStore.advance(org: RemoteOrg) {
    val pin = loadOrgPins()[org.id] ?: OrgPin()
    pin.state?.let { Orgs.checkHead(it, org); if (it.seq == org.log_seq) return }
    val log = api.orgLog(org.id, pin.state?.seq ?: 0)
    val keys = privateKeys ?: return   // locked meanwhile
    val me = account?.user_id ?: return
    val state = withContext(Dispatchers.Default) {
        val next = Orgs.advance(pin.state, log, org.id, pin.first)
        if (next.members[me]?.let { it.key_hash != VSPOrg.keyHash(keys.publicKeys()) } == true) throw Orgs.LogProblem("It names other keys as yours.")
        next
    }
    // It may have grown since the sync answered, but never be shorter than that answer said
    if (state.seq < org.log_seq || (state.seq == org.log_seq && state.head != org.log_head)) throw Orgs.LogProblem("Part of it is missing.")
    pinOrg(org.id) { it.copy(state = state) }
}

internal fun PassStore.checked(id: String): Pair<OrgInfo, VSPOrg.State> {
    val org = orgs.value.firstOrNull { it.id == id && it.isActive } ?: throw PassStore.UserException("You don't have access to this organisation.")
    val state = loadOrgPins()[id]?.state
    if (org.problem != null || state == null) {
        throw PassStore.UserException(org.problem ?: "Its signed record hasn't been checked yet. Sync and try again.")
    }
    return org to state
}

/** Inside an organisation, its signed record says which keys are someone's. */
internal fun PassStore.checkInLog(person: Person, org: String) {
    val entry = checked(org).second.members[person.id] ?: throw PassStore.UserException("${person.email} isn't confirmed in the organisation yet.")
    if (entry.key_hash != person.keyHash) {
        throw PassStore.UserException("${person.email}'s key isn't the one the organisation confirmed. Don't share with them until an admin has checked.")
    }
}

// ─── PassStore: work vaults ──────────────────────────────────────────────────

/** A vault that belongs to the organisation. It isn't in the vault list until the next sync. Returns its id. */
internal suspend fun PassStore.postOrgVault(org: String, kind: String, name: String, icon: String): String {
    val keys = privateKeys ?: throw PassStore.UserException("Unlock first.")
    val me = account ?: throw PassStore.UserException("Unlock first.")
    val (info, state) = checked(org)
    val id = UUID.randomUUID().toString()
    val key = VSP.randomBytes(32)
    val (wrapped, fields) = withContext(Dispatchers.Default) {
        Orgs.vaultKeys(info.remote, state, id, key, kind, me.user_id, me.key_version, keys)
    }
    api.createVault(id, vaultMetadata(key, id, name, icon), wrapped, fields)
    return id
}

/**
 * Every active member has a private work vault; whichever of their devices syncs first makes it. [existing]: the
 * organisations that already have one. Returns whether one was made, so it needs another sync.
 */
internal suspend fun PassStore.makePrivateVaults(existing: Set<String>): Boolean {
    var made = false
    for (org in orgs.value) {
        if (!org.isActive || org.remote.frozen || org.problem != null || org.id in existing) continue
        try {
            postOrgVault(org.id, "private", "Private", "work")
            made = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Another device may have made it a moment ago: the server refuses a second, and the next sync brings the first
        }
    }
    return made
}

// ─── PassStore: invitations and colleagues ───────────────────────────────────

/** The invitation names the organisation's first log entry; from then on only that organisation's record is accepted. */
suspend fun PassStore.accept(invite: OrgInvite) {
    pinOrg(invite.org_id) { it.copy(first = invite.log_hash) }
    api.answerOrgInvite(invite.id, accept = true)
    dropOrgInvite(invite.id)
    sync()
}

suspend fun PassStore.decline(invite: OrgInvite) {
    api.answerOrgInvite(invite.id, accept = false)
    dropOrgInvite(invite.id)
}

/** Colleagues a work vault can be shared with. */
suspend fun PassStore.colleagues(vault: VaultInfo): List<OrgPerson> {
    val org = vault.orgId ?: return emptyList()
    val present = api.members(vault.id).members.map { it.user_id }.toSet()
    return api.orgPeople(org).filter { it.status == "active" && it.user_id !in present }
}

/** Their keys are fetched fresh; [share] checks them against the signed record. */
suspend fun PassStore.shareWithColleague(vault: VaultInfo, userId: String, role: String) {
    fetchedKeys.remove(userId)
    share(vault, keysOf(userId), role)
}
