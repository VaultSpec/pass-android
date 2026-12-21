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

/*
 * Changing a vault's key, and teams (business plan B3; api.md "Changing a vault's key" and "Teams", protocol.md §8).
 * The same as the web app's lib/vaultKeys.ts and lib/teams.ts, and PassCore's PassStore+Keys.swift.
 */

/** What this device accepted as a vault's key: a server can't bring back an older one. */
@Serializable
data class VaultPin(val epoch: Int, val key: String)

/** A team a vault is shared with. */
data class VaultTeamView(val id: String, val name: String, val role: String, val addedByEmail: String?, val grant: GrantStatus)

object VaultKeys {
    class Recipient(val userId: String, val keyVersion: Int, val xwing: ByteArray, val role: String)
    class Team(val id: String, val epoch: Int, val xwing: ByteArray, val role: String)
    class Recovery(val xwing: ByteArray, val epoch: Int)

    private val ranks = listOf("viewer", "editor", "admin", "owner")
    /** Several routes to a vault: the highest role counts. */
    fun highest(roles: List<String>) = roles.maxByOrNull(ranks::indexOf) ?: "viewer"

    /** The role a grant names: a personal vault's owner signs "admin" for themselves from epoch 2 on (§8.3). */
    fun grantRole(role: String) = if (role == "owner") "admin" else role

    fun teamBinding(vault: String, epoch: Int, team: String, teamEpoch: Int) =
        VSPOrg.Binding(VSPOrg.KeyType.VAULT, vault, epoch, VSPOrg.RecipientKind.TEAM, team, teamEpoch)
    fun seedBinding(team: String, epoch: Int, kind: VSPOrg.RecipientKind, id: String, recipientEpoch: Int) =
        VSPOrg.Binding(VSPOrg.KeyType.TEAM, team, epoch, kind, id, recipientEpoch)

    /** The team's current public key, if it's the one the signed record names; null means don't use it. */
    fun checkedPublic(team: RemoteTeam, state: VSPOrg.State): ByteArray? {
        val known = state.teams[team.id]?.takeIf { it.epoch == team.epoch } ?: return null
        val xwing = team.public[team.epoch.toString()]?.let { runCatching { VSP.unb64(it) }.getOrNull() } ?: return null
        return xwing.takeIf { VSPOrg.xwingKeyHash(it) == known.key_hash }
    }

    /** A vault's key for a team, with the signed grant. */
    fun forTeam(team: Team, vault: String, org: String?, key: ByteArray, epoch: Int, signer: String, keys: VSP.PrivateKeys): TeamVaultKey {
        val binding = teamBinding(vault, epoch, team.id, team.epoch)
        return TeamVaultKey(VSPOrg.wrap(key, team.xwing, binding), team.epoch, VSP.sign(keys, VSPOrg.grantMessage(org, binding, team.role, key, signer)))
    }

    fun checkTeamGrant(signature: VSP.Signature?, signer: VSP.PublicKeys, signerId: String, team: String, teamEpoch: Int, role: String,
                       vault: String, org: String?, key: ByteArray, epoch: Int): GrantStatus {
        if (signature == null || role !in Sharing.roles) return GrantStatus.UNVERIFIED
        val message = runCatching { VSPOrg.grantMessage(org, teamBinding(vault, epoch, team, teamEpoch), role, key, signerId) }.getOrNull()
        return if (message != null && VSP.verify(signer, message, signature)) GrantStatus.VERIFIED else GrantStatus.FAILED
    }

    fun recoveryGrant(org: String, recovery: Recovery, vault: String, epoch: Int, key: ByteArray, signer: String, keys: VSP.PrivateKeys): OrgRecoveryKey {
        val to = VSPOrg.Binding(VSPOrg.KeyType.VAULT, vault, epoch, VSPOrg.RecipientKind.RECOVERY, org, recovery.epoch)
        return OrgRecoveryKey(VSPOrg.wrap(key, recovery.xwing, to), recovery.epoch, VSP.sign(keys, VSPOrg.grantMessage(org, to, "recovery", key, signer)))
    }

    /** Version 2, except in personal vaults until everyone's apps can read it (the server says when). */
    fun sealItem(payload: ItemPayload, vault: VaultInfo, id: String, personalV2: Boolean): VSPOrg.SealedItem {
        if (vault.epoch == 1 && vault.orgId == null && !personalV2) {
            return VSP.encryptJson(vault.key, payload.fields, VSP.AAD.item(vault.id, id)).let { VSPOrg.SealedItem(it.v, n = it.n, c = it.c) }
        }
        return VSPOrg.sealItem(payload.fields.toString().toByteArray(), vault.key, vault.epoch, vault.id, id)
    }

    /**
     * Everything that used the vault's key, under a new one. Recipients' keys are already checked. Throws if any item
     * doesn't open, rather than leave something behind that nobody can read again.
     */
    fun change(vault: String, org: String?, old: ByteArray, from: Int, metadata: VSP.Envelope, items: List<RemoteItem>, members: List<Recipient>,
               teams: List<Team>, recovery: Recovery?, signer: String, keys: VSP.PrivateKeys): VaultKeyChange {
        val key = VSP.randomBytes(32)
        val epoch = from + 1
        val aad = VSP.AAD.vault(vault)
        return VaultKeyChange(
            from_epoch = from,
            metadata = VSP.seal(key, VSP.open(old, metadata, aad), aad),
            members = members.associate { m ->
                val message = Sharing.grantMessage(vault, epoch, m.userId, m.keyVersion, grantRole(m.role), key, signer, org)
                m.userId to VaultKeyChange.Member(VSPOrg.wrap(key, m.xwing, Orgs.vaultBinding(vault, epoch, m.userId, m.keyVersion)),
                                                  m.keyVersion, VSP.sign(keys, message))
            },
            teams = teams.associate { it.id to forTeam(it, vault, org, key, epoch, signer, keys) },
            recovery_key = if (org != null && recovery != null) recoveryGrant(org, recovery, vault, epoch, key, signer, keys) else null,
            items = items.filter { it.data != null }.associate { item ->
                val next = VSPOrg.rewrapItem(item.data!!, old, from, key, vault, item.id)
                // A version 2 item's contents don't change, so only its key is sent
                item.id to if (item.data.v == 2) VaultKeyChange.Item(item.version, k = next.k) else VaultKeyChange.Item(item.version, data = next)
            })
    }
}

// ─── PassStore: opening ──────────────────────────────────────────────────────

/** A version of a team's key that was wrapped for you. */
private fun PassStore.teamSeed(team: MyTeam, epoch: Int): ByteArray? {
    val keys = privateKeys ?: return null
    val me = account ?: return null
    val wrapped = team.keys[epoch.toString()] ?: return null
    val id = "${team.id}:$epoch:${wrapped.kem}"
    return teamSeeds[id] ?: runCatching {
        VSPOrg.unwrap(wrapped, keys.xwing, VaultKeys.seedBinding(team.id, epoch, VSPOrg.RecipientKind.USER, me.user_id, me.key_version))
    }.getOrNull()?.also { teamSeeds[id] = it }
}

/** The vault's key, from your own copy or through any of your teams. */
internal fun PassStore.openKey(vault: RemoteVault, orgs: List<RemoteOrg>): ByteArray? {
    val keys = privateKeys ?: return null
    val me = account ?: return null
    val epoch = vault.key_epoch ?: 1
    vault.wrapped_key?.let { wrapped ->
        return runCatching {
            // Organisation vaults, and personal ones whose key changed, use the §8.1 wrap, never §6
            if (vault.org_id == null && epoch == 1) VSP.unwrapVaultKey(wrapped, keys, vault.id, me.user_id)
            else VSPOrg.unwrap(wrapped, keys.xwing, Orgs.vaultBinding(vault.id, epoch, me.user_id, me.key_version))
        }.getOrNull()
    }
    val mine = orgs.firstOrNull { it.id == vault.org_id }?.teams.orEmpty()
    return vault.teams.firstNotNullOfOrNull { route ->
        val seed = mine.firstOrNull { it.id == route.team_id }?.let { teamSeed(it, route.team_epoch) }
        seed?.let { runCatching { VSPOrg.unwrap(route.wrapped_key, it, VaultKeys.teamBinding(vault.id, epoch, route.team_id, route.team_epoch)) }.getOrNull() }
    }
}

// ─── PassStore: checking before writing ──────────────────────────────────────

private const val VAULT_PINS_INFO = "vsp:android:vault-keys"
private val vaultPinsSerializer = MapSerializer(String.serializer(), VaultPin.serializer())
private const val KEY_UNCHECKED = "This vault's new key couldn't be checked, so nothing was saved. Sync and try again, or ask whoever manages the vault."

private fun PassStore.loadVaultPins(): MutableMap<String, VaultPin> = vaultPins ?: (runCatching {
    val envelope = VSP.json.decodeFromString(VSP.Envelope.serializer(), prefs.getString("vaultKeys.${account!!.user_id}", null)!!)
    VSP.json.decodeFromString(vaultPinsSerializer, VSP.open(VSP.hkdf(accountKey!!, VAULT_PINS_INFO), envelope, VAULT_PINS_INFO).decodeToString())
}.getOrNull()?.toMutableMap() ?: mutableMapOf()).also { vaultPins = it }

/** Sealed with the account key, so they can't be swapped quietly on disk. */
private fun PassStore.saveVaultPins(found: Map<String, VaultPin>) {
    val key = accountKey ?: return
    val user = account?.user_id ?: return
    if (found.isEmpty()) return
    val pins = loadVaultPins().apply { putAll(found) }
    val sealed = VSP.seal(VSP.hkdf(key, VAULT_PINS_INFO), VSP.json.encodeToString(vaultPinsSerializer, pins).toByteArray(), VAULT_PINS_INFO)
    prefs.edit().putString("vaultKeys.$user", VSP.json.encodeToString(VSP.Envelope.serializer(), sealed)).apply()
}

/**
 * Before writing with a key: someone entitled to give it must have signed it, and it can't be older than one this
 * device already checked. Without this, the server could have us seal things with a key it knows.
 */
internal suspend fun PassStore.checkKey(vault: VaultInfo) { newPin(vault)?.let { saveVaultPins(mapOf(vault.id to it)) } }

/** null when there's nothing new to remember. */
private suspend fun PassStore.newPin(vault: VaultInfo): VaultPin? {
    val pin = loadVaultPins()[vault.id]
    if (vault.epoch < (pin?.epoch ?: 1)) throw PassStore.UserException(KEY_UNCHECKED)
    // Before its first change, a personal vault's key may come from an app that didn't sign grants yet
    if (vault.epoch == 1 && vault.orgId == null) return null
    val commitment = VSPOrg.keyCommitment(vault.key)
    if (pin?.epoch == vault.epoch && pin.key == commitment) return null
    val remote = remoteVault(vault.id) ?: throw PassStore.UserException(KEY_UNCHECKED)
    val me = account ?: throw PassStore.UserException("Unlock first.")
    var problem = KEY_UNCHECKED
    val routes = listOfNotNull(remote.added_by?.takeIf { remote.wrapped_key != null }?.let { it to null }) + remote.teams.map { it.added_by to it }
    for ((by, team) in routes) {                                   // any one good grant for this key is enough
        val giver = if (by == me.user_id) null else keysOrNull(by) ?: continue
        val signer = giver?.keys ?: me.public_keys.keys()
        val status = withContext(Dispatchers.Default) {
            if (team != null) teamGrant(vault, team, signer)
            else Sharing.checkGrant(remote.grant_signature, signer, vault.key, vault.id, vault.epoch, me.user_id, VaultKeys.grantRole(remote.role),
                                    by, me.key_version, vault.orgId)
        }
        if (status != GrantStatus.VERIFIED) continue
        if (giver != null) {
            if (vault.orgId != null) {
                if (runCatching { checkInLog(giver, vault.orgId) }.isFailure) continue
            } else if (giver.keyStatus == Person.KeyStatus.CHANGED) {
                problem = "${giver.email}'s key changed. Compare fingerprints before saving to this vault."
                continue
            }
        }
        return VaultPin(vault.epoch, commitment)
    }
    throw PassStore.UserException(problem)
}

private suspend fun PassStore.keysOrNull(user: String): Person? =
    try { keysOf(user) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }

internal fun teamGrant(vault: VaultInfo, g: TeamRoute, signer: VSP.PublicKeys) =
    VaultKeys.checkTeamGrant(g.grant_signature, signer, g.added_by, g.team_id, g.team_epoch, g.role, vault.id, vault.orgId, vault.key, vault.epoch)

/**
 * Does something with a vault's current key, whatever copy of the vault a screen is holding. If the key changed since
 * this device last synced, it fetches the new one and tries once more; nothing was saved under the old one.
 */
internal suspend fun <T> PassStore.withKey(vaultId: String, run: suspend (VaultInfo) -> T): T {
    suspend fun once(): T {
        val current = vaults.value.firstOrNull { it.id == vaultId } ?: throw PassStore.UserException("You no longer have access to this vault.")
        checkKey(current)
        return run(current)
    }
    try { return once() } catch (e: ApiClient.ApiException) { if (e.code != "key_changed") throw e }
    sync()
    try { return once() } catch (e: ApiClient.ApiException) { throw if (e.code == "key_changed") PassStore.keyChanged else e }
}

// ─── PassStore: changing keys ────────────────────────────────────────────────

/**
 * Changes every key that needs it and that this app can change: teams' first, because a vault's new key is wrapped for
 * them. Runs after each sync, one at a time.
 */
internal suspend fun PassStore.changeStaleKeys() {
    if (changingKeys || phase.value != PassStore.Phase.Unlocked) return
    changingKeys = true
    try {
        // Checked ahead of time, so saving and autofill don't wait for it. Problems are said when someone saves
        val found = mutableMapOf<String, VaultPin>()
        for (v in vaults.value.filter { it.canEdit }) {
            try { newPin(v)?.let { found[v.id] = it } } catch (e: PassStore.UserException) { /* said when saving */ }
        }
        saveVaultPins(found)

        for (org in orgs.value.filter { it.isActive && it.problem == null && !it.remote.frozen }) {
            val state = try { checked(org.id).second } catch (e: PassStore.UserException) { continue }
            for ((id, team) in state.teams) {
                if (phase.value != PassStore.Phase.Unlocked) return
                if (!team.stale || (org.remote.role !in Orgs.MANAGERS && team.members[account?.user_id] != "manager")) continue
                try { changeTeamKey(org.id, id) } catch (e: CancellationException) { throw e }
                catch (e: Exception) { /* the next sync tries again; its vaults say what they wait for */ }
            }
        }
        val before = keyProblems.toMap()
        var again = false
        for (vault in vaults.value.filter { it.needsNewKey }) {
            if (phase.value != PassStore.Phase.Unlocked) return
            try {
                changeKey(vault.id)
                keyProblems.remove(vault.id)
                again = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is ApiClient.ApiException && e.code == "offline") return
                keyProblems[vault.id] = e.message ?: "Sync to try again."
            }
        }
        if (again) sync() else if (keyProblems != before) rebuild()
    } finally {
        changingKeys = false
    }
}

/** One request, all or nothing: closing the app halfway changes nothing, and the next sync starts again. */
private suspend fun PassStore.changeKey(vaultId: String, tries: Int = 3) {
    val vault = vaults.value.firstOrNull { it.id == vaultId && it.needsNewKey } ?: return   // another device was first
    val metadata = remoteVault(vaultId)?.metadata ?: return
    val me = account ?: return
    val keys = privateKeys ?: return
    val organisation = vault.orgId?.let { checked(it) }
    val current = api.members(vaultId)
    val all = if (current.teams.isEmpty()) emptyList() else api.orgTeams(vault.orgId!!)
    val teams = current.teams.map { g ->
        val team = all.firstOrNull { it.id == g.team_id }
        val xwing = team?.let { VaultKeys.checkedPublic(it, organisation!!.second) }
            ?: throw PassStore.UserException("The key of ${g.name} doesn't match the signed record. Sync and try again.")
        if (organisation!!.second.teams[team.id]?.stale != false) {
            throw PassStore.UserException("Waiting for a new key for ${g.name}. One of its managers, or an owner or admin, makes it by opening Pass.")
        }
        VaultKeys.Team(team.id, team.epoch, xwing, g.role)
    }
    val members = current.members.map { m ->
        if (m.user_id == me.user_id) return@map VaultKeys.Recipient(me.user_id, me.key_version, me.public_keys.keys().xwing, m.role)
        fetchedKeys.remove(m.user_id)
        val person = keysOf(m.user_id)
        if (vault.orgId != null) checkInLog(person, vault.orgId)
        else if (person.keyStatus == Person.KeyStatus.CHANGED) {
            throw PassStore.UserException("${person.email}'s key changed. Compare fingerprints with them, or remove them, to finish changing this vault's key.")
        }
        VaultKeys.Recipient(person.id, person.keyVersion, person.keys.xwing, m.role)
    }
    val recovery = organisation?.let { (org, state) -> Orgs.recoveryKey(org.remote, state) }
    val items = remoteItems(vaultId)
    val body = withContext(Dispatchers.Default) {
        try { VaultKeys.change(vaultId, vault.orgId, vault.key, vault.epoch, metadata, items, members, teams, recovery, me.user_id, keys) }
        catch (e: Exception) { throw PassStore.UserException("An item in this vault can't be opened, so its key wasn't changed. Contact VaultSpec support.") }
    }
    try { api.changeVaultKey(vaultId, body) } catch (e: ApiClient.ApiException) {
        if (e.status != 409 || tries <= 1) throw e
        sync()                                                     // something changed meanwhile
        changeKey(vaultId, tries - 1)
    }
}

/** After someone left a team: a new key for it, for everyone still in it. */
private suspend fun PassStore.changeTeamKey(orgId: String, teamId: String, tries: Int = 2) {
    val me = account ?: return
    val keys = privateKeys ?: return
    val (org, state) = checked(orgId)
    val known = state.teams[teamId]?.takeIf { it.stale } ?: return
    val team = api.orgTeams(orgId).firstOrNull { it.id == teamId } ?: return
    val people = team.members.map { m ->
        if (m.user_id !in known.members) throw PassStore.UserException("${m.email} isn't in ${team.name} in the signed record.")
        if (m.user_id == me.user_id) return@map VaultKeys.Recipient(me.user_id, me.key_version, me.public_keys.keys().xwing, m.role)
        fetchedKeys.remove(m.user_id)
        val person = keysOf(m.user_id)
        checkInLog(person, orgId)
        VaultKeys.Recipient(person.id, person.keyVersion, person.keys.xwing, m.role)
    }
    val recovery = Orgs.recoveryKey(org.remote, state)
    val body = withContext(Dispatchers.Default) {
        val seed = VSP.randomBytes(32)
        val xwing = VSP.xwingPublicKey(seed)
        val epoch = known.epoch + 1
        TeamKeyChange(
            VSPOrg.newEntry(keys, orgId, state, me.user_id, "team", listOf(teamId, epoch.toString(), VSPOrg.xwingKeyHash(xwing))), VSP.b64(xwing),
            TeamKeyChange.Recovery(VSPOrg.wrap(seed, recovery.xwing, VaultKeys.seedBinding(
                teamId, epoch, VSPOrg.RecipientKind.RECOVERY, orgId, recovery.epoch)), recovery.epoch),
            people.associate { it.userId to TeamKeyChange.Member(VSPOrg.wrap(seed, it.xwing, VaultKeys.seedBinding(
                teamId, epoch, VSPOrg.RecipientKind.USER, it.userId, it.keyVersion)), it.keyVersion) })
    }
    try { api.changeTeamKey(orgId, teamId, body) } catch (e: ApiClient.ApiException) {
        if (e.status != 409 || tries <= 1) throw e
        sync()
        return changeTeamKey(orgId, teamId, tries - 1)
    }
    sync()
}

// ─── PassStore: sharing with teams ───────────────────────────────────────────

/** Teams a work vault can be shared with; only those whose key is the one the signed record names. */
suspend fun PassStore.teamsFor(vault: VaultInfo): List<RemoteTeam> {
    val org = vault.orgId ?: return emptyList()
    val state = checked(org).second
    val present = api.members(vault.id).teams.map { it.team_id }.toSet()
    return api.orgTeams(org).filter { it.id !in present && VaultKeys.checkedPublic(it, state) != null }
}

/** Shares a work vault with a team, or changes the team's role. */
suspend fun PassStore.shareWithTeam(vault: VaultInfo, teamId: String, role: String) {
    val org = vault.orgId?.takeIf { vault.canShare } ?: throw PassStore.UserException("Only a work vault's admins can share it with a team.")
    suspend fun send() = withKey(vault.id) { v ->
        val me = account ?: throw PassStore.UserException("Unlock first.")
        val keys = privateKeys ?: throw PassStore.UserException("Unlock first.")
        val team = api.orgTeams(org).firstOrNull { it.id == teamId } ?: throw PassStore.UserException("That team was removed.")
        val xwing = VaultKeys.checkedPublic(team, checked(org).second)
            ?: throw PassStore.UserException("This team's key doesn't match the signed record. Sync and try again.")
        val sealed = withContext(Dispatchers.Default) {
            VaultKeys.forTeam(VaultKeys.Team(teamId, team.epoch, xwing, role), v.id, org, v.key, v.epoch, me.user_id, keys)
        }
        api.shareWithTeam(v.id, teamId, role, sealed, v.epoch)
    }
    try { send() } catch (e: ApiClient.ApiException) {
        if (e.code != "team_key_changed") throw e
        sync()
        send()
    }
    sync()
}

suspend fun PassStore.removeTeam(teamId: String, vault: VaultInfo) {
    api.unshareWithTeam(vault.id, teamId)
    sync()
}
