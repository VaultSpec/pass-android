package com.vaultspec.pass.crypto

import java.security.MessageDigest
import kotlinx.serialization.Serializable

/**
 * Sharing and organisations (FE/spec/protocol.md §8, draft).
 *
 * Mirrors the reference in BE/shared/vaultspec_shared/orgs.py step by step; OrgVectorTest checks every value in
 * spec/org-vectors.json.
 */
object VSPOrg {
    // ─── Field formats ───────────────────────────────────────────────────────
    // Signed messages and AADs join fields with ":", so a field may never contain one.

    private val UUID = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    private val NUMBER = Regex("[1-9][0-9]{0,8}")
    private val HASH = Regex("[0-9a-f]{64}")

    private fun uuid(value: String) = value.also { require(UUID.matches(it)) { "not a lowercase UUID" } }
    private fun number(value: Int) = value.toString().also { require(NUMBER.matches(it)) { "not a positive number" } }
    private fun sha256(data: ByteArray) = VSP.hex(MessageDigest.getInstance("SHA-256").digest(data))

    // ─── Wrapped keys (§8.1) ─────────────────────────────────────────────────

    enum class RecipientKind(val id: String) { USER("user"), TEAM("team"), RECOVERY("recovery") }

    enum class KeyType(val id: String, internal val recipients: Set<RecipientKind>) {
        VAULT("vault-key", setOf(RecipientKind.USER, RecipientKind.TEAM, RecipientKind.RECOVERY)),
        TEAM("team-key", setOf(RecipientKind.USER, RecipientKind.RECOVERY)),
        RECOVERY("org-recovery-key", setOf(RecipientKind.USER)),
    }

    /** What a wrapped key is, its version, and exactly which recipient key it was made for. */
    data class Binding(val what: KeyType, val keyId: String, val epoch: Int, val kind: RecipientKind,
                       val recipientId: String, val recipientEpoch: Int) {
        fun aad(): String {
            require(kind in what.recipients) { "${what.id} can't be wrapped for ${kind.id}" }
            return "vsp:v1:${what.id}:${uuid(keyId)}:${number(epoch)}:${kind.id}:${uuid(recipientId)}:${number(recipientEpoch)}"
        }
    }

    /**
     * [recipientXwing] is a person's, a team's or the recovery key's public key. Team and recovery private keys
     * are 32-byte X-Wing seeds, wrapped like vault keys.
     */
    fun wrap(key: ByteArray, recipientXwing: ByteArray, binding: Binding): VSP.WrappedKey {
        val aad = binding.aad()
        require(key.size == 32) { "keys are 32 bytes" }
        val (secret, kem) = VSP.xwingEncapsulate(recipientXwing)
        val sealed = VSP.seal(VSP.hkdf(secret, "vsp:v1:${binding.what.id}"), key, aad)
        return VSP.WrappedKey(VSP.VERSION, VSP.b64(kem), sealed.n, sealed.c)
    }

    fun unwrap(wrapped: VSP.WrappedKey, xwingSeed: ByteArray, binding: Binding): ByteArray {
        val aad = binding.aad()
        val secret = runCatching { VSP.xwingDecapsulate(xwingSeed, VSP.unb64(wrapped.kem)) }
            .getOrElse { throw VSP.DecryptionException() }
        val key = VSP.open(VSP.hkdf(secret, "vsp:v1:${binding.what.id}"), VSP.Envelope(wrapped.v, wrapped.n, wrapped.c), aad)
        if (key.size != 32) throw VSP.DecryptionException()
        return key
    }

    private fun kitAad(org: String, epoch: Int) = "vsp:v1:org-recovery-kit:${uuid(org)}:${number(epoch)}"

    /** The printed kit holds [kitKey] (as text, like a personal recovery key), never the recovery key itself. */
    fun sealRecoveryKit(kitKey: ByteArray, recoverySeed: ByteArray, org: String, epoch: Int,
                        nonce: ByteArray = VSP.randomBytes(12)) = VSP.seal(kitKey, recoverySeed, kitAad(org, epoch), nonce)

    fun openRecoveryKit(kitKey: ByteArray, envelope: VSP.Envelope, org: String, epoch: Int) =
        VSP.open(kitKey, envelope, kitAad(org, epoch))

    // ─── Items (§8.2) ────────────────────────────────────────────────────────

    @Serializable
    data class ItemKey(val n: String, val c: String)

    /**
     * A stored item in either format: version 1 is sealed with the vault key; version 2 has its own key [k],
     * sealed with the vault key of epoch [e].
     */
    @Serializable
    data class SealedItem(val v: Int, val e: Int? = null, val k: ItemKey? = null, val n: String, val c: String)

    private fun itemKeyAad(vault: String, item: String, epoch: Int) = "vsp:v2:item-key:${uuid(vault)}:${uuid(item)}:${number(epoch)}"
    private fun itemAad(vault: String, item: String) = "vsp:v2:item:${uuid(vault)}:${uuid(item)}"

    /** The item key is new on every save. Keys and nonces are parameters for test vectors only. */
    fun sealItem(plaintext: ByteArray, vaultKey: ByteArray, epoch: Int, vault: String, item: String,
                 itemKey: ByteArray = VSP.randomBytes(32), keyNonce: ByteArray = VSP.randomBytes(12),
                 nonce: ByteArray = VSP.randomBytes(12)): SealedItem {
        val k = VSP.seal(vaultKey, itemKey, itemKeyAad(vault, item, epoch), keyNonce)
        val body = VSP.seal(itemKey, plaintext, itemAad(vault, item), nonce)
        return SealedItem(2, epoch, ItemKey(k.n, k.c), body.n, body.c)
    }

    private fun openItemKey(data: SealedItem, vaultKey: ByteArray, epoch: Int, vault: String, item: String): ByteArray {
        if (data.v != 2 || data.e != epoch || data.k == null) throw VSP.DecryptionException()
        return VSP.open(vaultKey, VSP.Envelope(VSP.VERSION, data.k.n, data.k.c), itemKeyAad(vault, item, epoch))
    }

    /** Opens both formats. Version 1 items exist only at epoch 1. */
    fun openItem(data: SealedItem, vaultKey: ByteArray, epoch: Int, vault: String, item: String): ByteArray {
        if (data.v == 1) {
            if (epoch != 1) throw VSP.DecryptionException()
            return VSP.open(vaultKey, VSP.Envelope(1, data.n, data.c), VSP.AAD.item(vault, item))
        }
        val key = openItemKey(data, vaultKey, epoch, vault, item)
        return VSP.open(key, VSP.Envelope(VSP.VERSION, data.n, data.c), itemAad(vault, item))
    }

    /** The item under the vault's next key. Version 2 re-wraps the item key; version 1 is sealed again as 2. */
    fun rewrapItem(data: SealedItem, oldKey: ByteArray, epoch: Int, newKey: ByteArray, vault: String, item: String,
                   keyNonce: ByteArray = VSP.randomBytes(12)): SealedItem {
        if (data.v == 1) return sealItem(openItem(data, oldKey, epoch, vault, item), newKey, epoch + 1, vault, item)
        val key = openItemKey(data, oldKey, epoch, vault, item)
        val k = VSP.seal(newKey, key, itemKeyAad(vault, item, epoch + 1), keyNonce)
        return SealedItem(2, epoch + 1, ItemKey(k.n, k.c), data.n, data.c)
    }

    // ─── Grants (§8.3) ───────────────────────────────────────────────────────

    private val VAULT_ROLES = setOf("viewer", "editor", "admin")

    /** Reveals nothing about a random 32-byte key, but lets a recipient check they got the signed one. */
    fun keyCommitment(key: ByteArray) = VSP.hex(VSP.hkdf(key, "vsp:v1:key-commitment"))

    /** [org] is null for a vault that belongs to a person. [binding] is the wrapped vault key this grant goes with. */
    fun grantMessage(org: String?, binding: Binding, role: String, vaultKey: ByteArray, signer: String): ByteArray {
        require(binding.what == KeyType.VAULT &&
            if (binding.kind == RecipientKind.RECOVERY) role == "recovery" else role in VAULT_ROLES) { "bad recipient or role" }
        return listOf("vsp:v1:grant", org?.let(::uuid) ?: "personal", uuid(binding.keyId), number(binding.epoch),
            binding.kind.id, uuid(binding.recipientId), number(binding.recipientEpoch), role, keyCommitment(vaultKey), uuid(signer))
            .joinToString(":").toByteArray()
    }

    // ─── Organisation log (§8.4) ─────────────────────────────────────────────

    private val ORG_ROLES = setOf("owner", "admin", "billing", "auditor", "member")
    private val ADMIN_MANAGES = setOf("billing", "auditor", "member")
    private val TEAM_ROLES = setOf("member", "manager", "none")
    val GENESIS = "0".repeat(64)

    private enum class Field { UUID, NUMBER, HASH, ORG_ROLE, TEAM_ROLE }

    private val ENTRY_ARGS = mapOf(
        "create" to listOf(Field.NUMBER, Field.HASH),
        "member" to listOf(Field.UUID, Field.ORG_ROLE, Field.NUMBER, Field.HASH),
        "remove" to listOf(Field.UUID),
        "team" to listOf(Field.UUID, Field.NUMBER, Field.HASH),
        "team-member" to listOf(Field.UUID, Field.UUID, Field.TEAM_ROLE),
        "team-remove" to listOf(Field.UUID),
        "recovery" to listOf(Field.NUMBER, Field.HASH),
    )

    /** [code] is unsupported, invalid, chain, signature, forbidden or rollback. Apps must stop, never skip the entry. */
    class LogException(val code: String, message: String) : Exception(message)

    @Serializable
    data class Entry(val v: Int, val org: String, val seq: Int, val prev: String, val signer: String, val type: String,
                     val args: List<String>, val sig: VSP.Signature? = null) {
        internal val message get() =
            (listOf("vsp:v1:org-log", org, seq.toString(), prev, signer, type) + args).joinToString(":").toByteArray()

        /** Leaves the signature out: ML-DSA signatures of one message differ each time. */
        val hash get() = sha256(message)

        internal fun checkFormat() {
            val fields = ENTRY_ARGS[type]
            if (v != VSP.VERSION || fields == null) throw LogException("unsupported", "made by a newer version")
            if (args.size != fields.size || !UUID.matches(org) || !UUID.matches(signer) || !HASH.matches(prev) ||
                !NUMBER.matches(seq.toString())) throw LogException("invalid", "badly formed entry")
            for ((field, arg) in fields.zip(args)) {
                val valid = when (field) {
                    Field.UUID -> VSPOrg.UUID.matches(arg)
                    Field.NUMBER -> VSPOrg.NUMBER.matches(arg)
                    Field.HASH -> VSPOrg.HASH.matches(arg)
                    else -> true
                }
                if (!valid) throw LogException("invalid", "badly formed field")
            }
            for ((field, arg) in fields.zip(args)) {
                if ((field == Field.ORG_ROLE && arg !in ORG_ROLES) || (field == Field.TEAM_ROLE && arg !in TEAM_ROLES)) {
                    throw LogException("unsupported", "unknown role")
                }
            }
        }
    }

    @Serializable
    data class Member(val role: String, val key_version: Int, val key_hash: String)

    /** [stale]: someone left since this key was made, so the team needs a new one. */
    @Serializable
    data class Team(val epoch: Int, val key_hash: String, val stale: Boolean, val members: Map<String, String>) {
        internal fun without(user: String) = if (user in members) copy(members = members - user, stale = true) else this
    }

    @Serializable
    data class Recovery(val epoch: Int, val key_hash: String, val stale: Boolean)

    @Serializable
    data class State(val org: String, val seq: Int, val head: String, val members: Map<String, Member>,
                     val teams: Map<String, Team>, val removed_teams: List<String>, val recovery: Recovery?)

    fun keyHash(keys: VSP.PublicKeys) = sha256(keys.encoded)
    /** The same for a team's or the recovery key, which have only an X-Wing key. */
    fun xwingKeyHash(xwing: ByteArray) = sha256(xwing)

    /** The next signed entry after [state] (null to create the organisation). */
    fun newEntry(keys: VSP.PrivateKeys, org: String, state: State?, signer: String, type: String, args: List<String>): Entry {
        val entry = Entry(VSP.VERSION, org, (state?.seq ?: 0) + 1, state?.head ?: GENESIS, signer, type, args)
        entry.checkFormat()
        return entry.copy(sig = VSP.sign(keys, entry.message))
    }

    private fun forbid(condition: Boolean, message: String) { if (condition) throw LogException("forbidden", message) }
    private fun invalid(condition: Boolean, message: String) { if (condition) throw LogException("invalid", message) }

    /**
     * Checks one entry against the state before it and returns the state after it. [keys] maps [keyHash] to the
     * public keys the server supplied; they're trusted only because their hash is in the log. The order of checks
     * is part of the protocol: format, chain, signer, signature, then the rules for the entry's type.
     */
    fun apply(before: State?, entry: Entry, keys: Map<String, VSP.PublicKeys>): State {
        entry.checkFormat()
        val signerHash: String
        if (before == null) {
            if (entry.type != "create" || entry.seq != 1 || entry.prev != GENESIS) throw LogException("chain", "must start with create")
            signerHash = entry.args[1]
        } else {
            if (entry.org != before.org || entry.seq != before.seq + 1 || entry.prev != before.head) {
                throw LogException("chain", "doesn't follow the previous entry")
            }
            signerHash = before.members[entry.signer]?.key_hash
                ?: throw LogException("forbidden", "signed by someone who isn't a member")
        }
        val public = keys[signerHash]
        if (public == null || entry.sig == null || keyHash(public) != signerHash || !VSP.verify(public, entry.message, entry.sig)) {
            throw LogException("signature", "the signature doesn't verify")
        }
        val after = if (before == null) {
            State(entry.org, 1, "", mapOf(entry.signer to Member("owner", entry.args[0].toInt(), signerHash)), emptyMap(), emptyList(), null)
        } else {
            invalid(entry.type == "create", "already created")
            rules(before, entry.type, entry.args, entry.signer)
        }
        return after.copy(seq = entry.seq, head = entry.hash)
    }

    private fun rules(state: State, type: String, args: List<String>, signer: String): State {
        val signerRole = state.members.getValue(signer).role
        val isAdmin = signerRole == "owner" || signerRole == "admin"
        fun mayManage(role: String) = signerRole == "owner" || (signerRole == "admin" && role in ADMIN_MANAGES)
        /** An owner is leaving or stepping down: never the last one, and the recovery key they held must change. */
        fun losingOwner(): State {
            forbid(state.members.values.count { it.role == "owner" } == 1, "the last owner")
            return state.copy(recovery = state.recovery?.copy(stale = true))
        }

        return when (type) {
            "member" -> {
                val (user, role, versionText, hash) = args
                val version = versionText.toInt()
                val current = state.members[user]
                val sameKeys = current?.key_hash == hash
                val ownNewKeys = current != null && signer == user && role == current.role && !sameKeys
                if (!ownNewKeys) forbid(!mayManage(role) || (current != null && !mayManage(current.role)), "can't manage that role")
                var next = state
                if (current != null) {
                    invalid(sameKeys && (version != current.key_version || role == current.role), "changes nothing")
                    invalid(!sameKeys && version <= current.key_version, "the key version must go up")
                    if (current.role == "owner" && role != "owner") next = losingOwner()
                }
                next.copy(members = next.members + (user to Member(role, version, hash)))
            }
            "remove" -> {
                val user = args[0]
                val current = state.members[user] ?: throw LogException("invalid", "not a member")
                forbid(signer != user && !mayManage(current.role), "can't manage that role")
                val next = if (current.role == "owner") losingOwner() else state
                next.copy(members = next.members - user, teams = next.teams.mapValues { it.value.without(user) })
            }
            "team" -> {
                val (id, epochText, hash) = args
                val current = state.teams[id]
                forbid(!isAdmin && current?.members?.get(signer) != "manager", "can't change this team's key")
                invalid(id in state.removed_teams, "that team was removed")
                invalid(epochText.toInt() != (current?.epoch ?: 0) + 1, "the key version must go up by one")
                invalid(current?.key_hash == hash, "the key didn't change")
                state.copy(teams = state.teams + (id to Team(epochText.toInt(), hash, false, current?.members ?: emptyMap())))
            }
            "team-member" -> {
                val (id, user, role) = args
                val team = state.teams[id]
                if (team == null || user !in state.members) throw LogException("invalid", "no such team or member")
                val current = team.members[user] ?: "none"
                val manages = team.members[signer] == "manager" && current != "manager" && role != "manager"
                forbid(!isAdmin && !manages && !(signer == user && role == "none"), "can't change this team's members")
                invalid(role == current, "changes nothing")
                val changed = if (role == "none") team.without(user) else team.copy(members = team.members + (user to role))
                state.copy(teams = state.teams + (id to changed))
            }
            "team-remove" -> {
                forbid(!isAdmin, "can't remove teams")
                invalid(args[0] !in state.teams, "no such team")
                state.copy(teams = state.teams - args[0], removed_teams = (state.removed_teams + args[0]).sorted())
            }
            "recovery" -> {
                forbid(signerRole != "owner", "only owners set the recovery key")
                invalid(args[0].toInt() != (state.recovery?.epoch ?: 0) + 1, "the key version must go up by one")
                invalid(state.recovery?.key_hash == args[1], "the key didn't change")
                state.copy(recovery = Recovery(args[0].toInt(), args[1], false))
            }
            else -> throw LogException("unsupported", "made by a newer version")
        }
    }

    /** An entry this device already trusts: the last one it saw, or entry 1 from the invite. */
    data class Pin(val seq: Int, val hash: String)

    /** Replays the whole log. A log that is shorter than [pin], or differs there, is a rollback or a fork. */
    fun verify(entries: List<Entry>, keys: List<VSP.PublicKeys>, pin: Pin? = null): State {
        val byHash = keys.associateBy(::keyHash)
        var state: State? = null
        var pinned = pin == null
        for (entry in entries) {
            val next = apply(state, entry, byHash)
            if (pin != null && next.seq == pin.seq) {
                if (next.head != pin.hash) throw LogException("rollback", "not the log this device trusted")
                pinned = true
            }
            state = next
        }
        if (state == null) throw LogException("chain", "the log is empty")
        if (!pinned) throw LogException("rollback", "older than the log this device trusted")
        return state
    }
}
