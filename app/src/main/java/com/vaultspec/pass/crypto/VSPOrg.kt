package com.vaultspec.pass.crypto

import com.vaultspec.pass.crypto.VSP.core
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import me.vaultspec.pass.core.ProtocolException
import me.vaultspec.pass.core.VspBinding
import me.vaultspec.pass.core.orgApplyEntry
import me.vaultspec.pass.core.orgEntryHash
import me.vaultspec.pass.core.orgGrantMessage
import me.vaultspec.pass.core.orgKeyCommitment
import me.vaultspec.pass.core.orgKeyHash
import me.vaultspec.pass.core.orgNewEntry
import me.vaultspec.pass.core.orgOpenItem
import me.vaultspec.pass.core.orgOpenRecoveryKit
import me.vaultspec.pass.core.orgRewrapItem
import me.vaultspec.pass.core.orgSealItem
import me.vaultspec.pass.core.orgSealRecoveryKit
import me.vaultspec.pass.core.orgUnwrap
import me.vaultspec.pass.core.orgVerifyLog
import me.vaultspec.pass.core.orgWrap
import me.vaultspec.pass.core.orgXwingKeyHash

/**
 * Sharing and organisations (spec/protocol.md §8). The cryptography and the organisation log's rules are pass-core's;
 * this object keeps the app's own types around them. OrgVectorTest checks every value in spec/org-vectors.json.
 */
object VSPOrg {
    // ─── Field formats ───────────────────────────────────────────────────────
    // Signed messages and AADs join fields with ":", so a field may never contain one.

    private val UUID = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    private val NUMBER = Regex("[1-9][0-9]{0,8}")
    private val HASH = Regex("[0-9a-f]{64}")

    private fun uuid(value: String) = value.also { require(UUID.matches(it)) { "not a lowercase UUID" } }
    private fun number(value: Int) = value.toString().also { require(NUMBER.matches(it)) { "not a positive number" } }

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

        internal fun core(): VspBinding {
            aad()
            return VspBinding(what.id, keyId, epoch.toULong(), kind.id, recipientId, recipientEpoch.toULong())
        }
    }

    /**
     * [recipientXwing] is a person's, a team's or the recovery key's public key. Team and recovery private keys
     * are 32-byte X-Wing seeds, wrapped like vault keys.
     */
    fun wrap(key: ByteArray, recipientXwing: ByteArray, binding: Binding): VSP.WrappedKey {
        require(key.size == 32) { "keys are 32 bytes" }
        return VSP.wrapped(core { orgWrap(key, recipientXwing, binding.core()) })
    }

    fun unwrap(wrapped: VSP.WrappedKey, xwingSeed: ByteArray, binding: Binding): ByteArray {
        val b = binding.core()
        return try {
            core { orgUnwrap(with(VSP) { wrapped.core() }, xwingSeed, b) }
        } catch (e: IllegalArgumentException) {
            throw VSP.DecryptionException()
        }
    }

    /** The printed kit holds [kitKey] (as text, like a personal recovery key), never the recovery key itself. */
    fun sealRecoveryKit(kitKey: ByteArray, recoverySeed: ByteArray, org: String, epoch: Int, nonce: ByteArray? = null): VSP.Envelope =
        VSP.envelope(core { orgSealRecoveryKit(kitKey, recoverySeed, uuid(org), number(epoch).toULong(), nonce) })

    fun openRecoveryKit(kitKey: ByteArray, envelope: VSP.Envelope, org: String, epoch: Int): ByteArray =
        core { orgOpenRecoveryKit(kitKey, with(VSP) { envelope.core() }, uuid(org), number(epoch).toULong()) }

    // ─── Items (§8.2) ────────────────────────────────────────────────────────

    @Serializable
    data class ItemKey(val n: String, val c: String)

    /**
     * A stored item in either format: version 1 is sealed with the vault key; version 2 has its own key [k],
     * sealed with the vault key of epoch [e].
     */
    @Serializable
    data class SealedItem(val v: Int, val e: Int? = null, val k: ItemKey? = null, val n: String, val c: String)

    private fun itemJson(data: SealedItem) = VSP.json.encodeToString(SealedItem.serializer(), data)
    private fun sealed(json: String) = VSP.json.decodeFromString(SealedItem.serializer(), json)

    /** The item key is new on every save. Keys and nonces are parameters for test vectors only. */
    fun sealItem(plaintext: ByteArray, vaultKey: ByteArray, epoch: Int, vault: String, item: String,
                 itemKey: ByteArray? = null, keyNonce: ByteArray? = null, nonce: ByteArray? = null): SealedItem =
        sealed(core { orgSealItem(plaintext, vaultKey, epoch.toULong(), uuid(vault), uuid(item), itemKey, keyNonce, nonce) })

    /** Opens both formats. Version 1 items exist only at epoch 1. */
    fun openItem(data: SealedItem, vaultKey: ByteArray, epoch: Int, vault: String, item: String): ByteArray {
        if (data.v != 1 && (data.v != 2 || data.e != epoch || data.k == null)) throw VSP.DecryptionException()
        return core { orgOpenItem(itemJson(data), vaultKey, epoch.toULong(), vault, item) }
    }

    /** The item under the vault's next key. Version 2 re-wraps the item key; version 1 is sealed again as 2. */
    fun rewrapItem(data: SealedItem, oldKey: ByteArray, epoch: Int, newKey: ByteArray, vault: String, item: String,
                   keyNonce: ByteArray? = null): SealedItem =
        sealed(core { orgRewrapItem(itemJson(data), oldKey, epoch.toULong(), newKey, vault, item, keyNonce) })

    // ─── Grants (§8.3) ───────────────────────────────────────────────────────

    private val VAULT_ROLES = setOf("viewer", "editor", "admin")

    /** Reveals nothing about a random 32-byte key, but lets a recipient check they got the signed one. */
    fun keyCommitment(key: ByteArray): String = orgKeyCommitment(key)

    /** [org] is null for a vault that belongs to a person. [binding] is the wrapped vault key this grant goes with. */
    fun grantMessage(org: String?, binding: Binding, role: String, vaultKey: ByteArray, signer: String): ByteArray {
        require(binding.what == KeyType.VAULT &&
            if (binding.kind == RecipientKind.RECOVERY) role == "recovery" else role in VAULT_ROLES) { "bad recipient or role" }
        return core { orgGrantMessage(org?.let(::uuid), binding.core(), role, vaultKey, uuid(signer)) }
    }

    // ─── Organisation log (§8.4) ─────────────────────────────────────────────

    val GENESIS = "0".repeat(64)

    /** [code] is unsupported, invalid, chain, signature, forbidden or rollback. Apps must stop, never skip the entry. */
    class LogException(val code: String, message: String) : Exception(message)

    @Serializable
    data class Entry(val v: Int, val org: String, val seq: Int, val prev: String, val signer: String, val type: String,
                     val args: List<String>, val sig: VSP.Signature? = null) {
        /** Leaves the signature out: ML-DSA signatures of one message differ each time. */
        val hash: String get() = log { orgEntryHash(toJson()) }

        internal fun toJson() = VSP.json.encodeToString(serializer(), this)
    }

    @Serializable
    data class Member(val role: String, val key_version: Int, val key_hash: String)

    /** [stale]: someone left since this key was made, so the team needs a new one. */
    @Serializable
    data class Team(val epoch: Int, val key_hash: String, val stale: Boolean, val members: Map<String, String>)

    @Serializable
    data class Recovery(val epoch: Int, val key_hash: String, val stale: Boolean)

    @Serializable
    data class State(val org: String, val seq: Int, val head: String, val members: Map<String, Member>,
                     val teams: Map<String, Team>, val removed_teams: List<String>, val recovery: Recovery?)

    fun keyHash(keys: VSP.PublicKeys): String = core { orgKeyHash(keys.core()) }
    /** The same for a team's or the recovery key, which have only an X-Wing key. */
    fun xwingKeyHash(xwing: ByteArray): String = orgXwingKeyHash(xwing)

    private inline fun <T> log(block: () -> T): T = try {
        block()
    } catch (e: ProtocolException.Log) {
        throw LogException(e.code, e.reason)
    } catch (e: ProtocolException.Invalid) {
        throw LogException("invalid", e.reason)
    }

    private fun stateJson(state: State?) = state?.let { VSP.json.encodeToString(State.serializer(), it) }
    private fun state(json: String) = VSP.json.decodeFromString(State.serializer(), json)

    /** The next signed entry after [state] (null to create the organisation). */
    fun newEntry(keys: VSP.PrivateKeys, org: String, state: State?, signer: String, type: String, args: List<String>): Entry =
        VSP.json.decodeFromString(Entry.serializer(), log { orgNewEntry(keys.core(), org, stateJson(state), signer, type, args) })

    /**
     * Checks one entry against the state before it and returns the state after it. [keys] maps [keyHash] to the
     * public keys the server supplied; they're trusted only because their hash is in the log.
     */
    fun apply(before: State?, entry: Entry, keys: Map<String, VSP.PublicKeys>): State =
        state(log { orgApplyEntry(stateJson(before), entry.toJson(), keys.values.map { it.core() }) })

    /** An entry this device already trusts: the last one it saw, or entry 1 from the invite. */
    data class Pin(val seq: Int, val hash: String)

    /** Replays the whole log. A log that is shorter than [pin], or differs there, is a rollback or a fork. */
    fun verify(entries: List<Entry>, keys: List<VSP.PublicKeys>, pin: Pin? = null): State {
        if (entries.isEmpty()) throw LogException("chain", "the log is empty")
        val json = VSP.json.encodeToString(ListSerializer(Entry.serializer()), entries)
        return state(log { orgVerifyLog(json, keys.map { it.core() }, pin?.seq?.toULong(), pin?.hash) })
    }
}
