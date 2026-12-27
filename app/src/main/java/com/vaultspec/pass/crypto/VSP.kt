package com.vaultspec.pass.crypto

import java.security.SecureRandom
import java.text.Normalizer
import java.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import me.vaultspec.pass.core.ProtocolException
import me.vaultspec.pass.core.VspEnvelope
import me.vaultspec.pass.core.VspPrivateKeys
import me.vaultspec.pass.core.VspPublicKeys
import me.vaultspec.pass.core.VspSignature
import me.vaultspec.pass.core.VspWrappedKey
import me.vaultspec.pass.core.vspDecryptAttachment
import me.vaultspec.pass.core.vspEncryptAttachment
import me.vaultspec.pass.core.vspFingerprint
import me.vaultspec.pass.core.vspHkdf
import me.vaultspec.pass.core.vspMasterKey
import me.vaultspec.pass.core.vspOpen
import me.vaultspec.pass.core.vspPublicKeys
import me.vaultspec.pass.core.vspRecoveryKeyFromText
import me.vaultspec.pass.core.vspRecoveryKeyText
import me.vaultspec.pass.core.vspSeal
import me.vaultspec.pass.core.vspSign
import me.vaultspec.pass.core.vspUnwrapVaultKey
import me.vaultspec.pass.core.vspVerify
import me.vaultspec.pass.core.vspWrapVaultKey
import me.vaultspec.pass.core.vspXwingDecapsulate
import me.vaultspec.pass.core.vspXwingEncapsulate
import me.vaultspec.pass.core.vspXwingPublicKey

/**
 * VaultSpec Pass protocol v1, as specified in FE/spec/protocol.md.
 *
 * The cryptography is pass-core's (the Rust library every native Pass app shares), so this app and the others stay
 * byte-compatible; this object keeps the app's own types around it. The unit tests check every value in
 * spec/test-vectors.json and the official X-Wing vectors.
 */
object VSP {
    const val VERSION = 1
    const val SALT_BYTES = 16

    class DecryptionException(message: String = "This data couldn't be decrypted.") : Exception(message)
    class UnsupportedException : Exception("This data was made by a newer version of VaultSpec Pass.")
    class InvalidRecoveryKeyException : Exception("That recovery key isn't valid. Check each group of four characters.")

    private val random = SecureRandom()
    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun randomBytes(count: Int) = ByteArray(count).also { random.nextBytes(it) }

    /** The core's errors as this app's own. */
    internal inline fun <T> core(block: () -> T): T = try {
        block()
    } catch (e: ProtocolException.Decrypt) {
        throw DecryptionException()
    } catch (e: ProtocolException.Unsupported) {
        throw UnsupportedException()
    } catch (e: ProtocolException.InvalidRecoveryKey) {
        throw InvalidRecoveryKeyException()
    } catch (e: ProtocolException.Invalid) {
        throw IllegalArgumentException(e.reason)
    }

    // ─── Encoding ────────────────────────────────────────────────────────────

    fun b64(data: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(data)
    fun unb64(text: String): ByteArray = Base64.getUrlDecoder().decode(text)
    fun hex(data: ByteArray) = data.joinToString("") { "%02x".format(it) }
    fun unhex(text: String) = ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    // ─── Password → keys ─────────────────────────────────────────────────────

    @Serializable
    data class KdfParams(val alg: String = "argon2id", val m: Int, val t: Int, val p: Int) {
        companion object { val DEFAULT = KdfParams(m = 65536, t = 3, p = 4) }
    }

    /** Unicode NFC, then UTF-8, so a password gives the same bytes on every platform. */
    fun normalize(password: String): ByteArray =
        Normalizer.normalize(password, Normalizer.Form.NFC).toByteArray(Charsets.UTF_8)

    /** Argon2id. Slow and memory-hard on purpose: call off the main thread. */
    fun masterKey(password: String, salt: ByteArray, params: KdfParams): ByteArray {
        if (params.alg != "argon2id") throw UnsupportedException()
        return core { vspMasterKey(password, salt, params.m.toUInt(), params.t.toUInt(), params.p.toUInt()) }
    }

    /** HKDF-SHA256 with an empty salt (RFC 5869 then uses 32 zero bytes). */
    fun hkdf(ikm: ByteArray, info: String): ByteArray = vspHkdf(ikm, info)

    fun authKey(masterKey: ByteArray) = hkdf(masterKey, "vsp:v1:auth")
    fun encKey(masterKey: ByteArray) = hkdf(masterKey, "vsp:v1:enc")
    fun recoveryAuthKey(recoveryKey: ByteArray) = hkdf(recoveryKey, "vsp:v1:recovery-auth")

    // ─── Envelopes (AES-256-GCM) ─────────────────────────────────────────────

    @Serializable
    data class Envelope(val v: Int, val n: String, val c: String)

    /** [nonce] is for test vectors only. */
    fun seal(key: ByteArray, plaintext: ByteArray, aad: String, nonce: ByteArray? = null): Envelope =
        core { vspSeal(key, plaintext, aad, nonce) }.let { Envelope(it.v.toInt(), it.n, it.c) }

    fun open(key: ByteArray, envelope: Envelope, aad: String): ByteArray {
        if (envelope.v != VERSION) throw UnsupportedException()
        return try {
            core { vspOpen(key, VspEnvelope(envelope.v.toUInt(), envelope.n, envelope.c), aad) }
        } catch (e: IllegalArgumentException) {
            throw DecryptionException()
        }
    }

    // ─── Attachments (protocol §6): 0x01 ‖ nonce ‖ AES-256-GCM(fileKey, bytes, "vsp:v1:attachment:<id>") ─

    const val ATTACHMENT_OVERHEAD = 1 + 12 + 16
    const val ATTACHMENT_MAX_BYTES = 25L * 1024 * 1024

    fun encryptAttachment(fileKey: ByteArray, data: ByteArray, id: String, nonce: ByteArray? = null): ByteArray =
        core { vspEncryptAttachment(fileKey, data, id, nonce) }

    fun decryptAttachment(fileKey: ByteArray, blob: ByteArray, id: String): ByteArray {
        if (blob.size < ATTACHMENT_OVERHEAD || blob[0] != 1.toByte()) throw UnsupportedException()
        return core { vspDecryptAttachment(fileKey, blob, id) }
    }

    fun encryptJson(key: ByteArray, value: JsonObject, aad: String) =
        seal(key, json.encodeToString(JsonObject.serializer(), value).toByteArray(), aad)

    fun decryptJson(key: ByteArray, envelope: Envelope, aad: String): JsonObject =
        json.decodeFromString(JsonObject.serializer(), open(key, envelope, aad).decodeToString())

    object AAD {
        const val ACCOUNT_KEY_PASSWORD = "vsp:v1:account-key:password"
        const val ACCOUNT_KEY_RECOVERY = "vsp:v1:account-key:recovery"
        const val PRIVATE_KEYS = "vsp:v1:private-keys"
        fun vaultKey(vault: String, user: String) = "vsp:v1:vault-key:$vault:$user"
        fun vault(id: String) = "vsp:v1:vault:$id"
        fun item(vault: String, item: String) = "vsp:v1:item:$vault:$item"
        fun attachment(id: String) = "vsp:v1:attachment:$id"
    }

    // ─── X-Wing (draft-connolly-cfrg-xwing-kem-11): ML-KEM-768 and X25519 ──

    const val XWING_PK_BYTES = 1216
    const val XWING_CT_BYTES = 1120

    /** The 32-byte seed is the private key; the public key is ML-KEM-768 pk ‖ X25519 pk. */
    fun xwingPublicKey(seed: ByteArray): ByteArray = core { vspXwingPublicKey(seed) }

    /** Returns (shared secret, ciphertext). */
    fun xwingEncapsulate(publicKey: ByteArray): Pair<ByteArray, ByteArray> {
        require(publicKey.size == XWING_PK_BYTES) { "bad X-Wing public key" }
        return core { vspXwingEncapsulate(publicKey) }.let { it.secret to it.ciphertext }
    }

    fun xwingDecapsulate(seed: ByteArray, ciphertext: ByteArray): ByteArray {
        if (ciphertext.size != XWING_CT_BYTES) throw DecryptionException()
        return core { vspXwingDecapsulate(seed, ciphertext) }
    }

    // ─── User keys and hybrid signatures ─────────────────────────────────────

    /** Every private key is a 32-byte seed. */
    data class PrivateKeys(val xwing: ByteArray, val ed25519: ByteArray, val mldsa65: ByteArray) {
        fun toJson() = Serialized(VERSION, b64(xwing), b64(ed25519), b64(mldsa65))

        fun publicKeys() = core { vspPublicKeys(core()) }.let { PublicKeys(it.xwing, it.ed25519, it.mldsa65) }

        internal fun core() = VspPrivateKeys(xwing, ed25519, mldsa65)

        override fun equals(other: Any?) = other is PrivateKeys &&
            xwing.contentEquals(other.xwing) && ed25519.contentEquals(other.ed25519) && mldsa65.contentEquals(other.mldsa65)
        override fun hashCode() = xwing.contentHashCode()

        @Serializable
        data class Serialized(val v: Int, val xwing: String, val ed25519: String, val mldsa65: String) {
            fun keys(): PrivateKeys {
                if (v != VERSION) throw UnsupportedException()
                return PrivateKeys(unb64(xwing), unb64(ed25519), unb64(mldsa65))
            }
        }

        companion object {
            fun generate() = PrivateKeys(randomBytes(32), randomBytes(32), randomBytes(32))
        }
    }

    data class PublicKeys(val xwing: ByteArray, val ed25519: ByteArray, val mldsa65: ByteArray) {
        /** Fixed-length concatenation used inside signed messages. */
        val encoded: ByteArray get() = xwing + ed25519 + mldsa65

        /** First 16 bytes of SHA-256, as 32 hex characters in groups of 4. */
        val fingerprint: String get() = core { vspFingerprint(core()) }

        internal fun core() = VspPublicKeys(xwing, ed25519, mldsa65)

        fun toJson() = Serialized(VERSION, b64(xwing), b64(ed25519), b64(mldsa65))

        override fun equals(other: Any?) = other is PublicKeys && encoded.contentEquals(other.encoded)
        override fun hashCode() = encoded.contentHashCode()

        @Serializable
        data class Serialized(val v: Int, val xwing: String, val ed25519: String, val mldsa65: String) {
            fun keys(): PublicKeys {
                if (v != VERSION) throw UnsupportedException()
                val keys = PublicKeys(unb64(xwing), unb64(ed25519), unb64(mldsa65))
                require(keys.xwing.size == 1216 && keys.ed25519.size == 32 && keys.mldsa65.size == 1952) { "bad key sizes" }
                return keys
            }
        }
    }

    fun bundleMessage(keys: PublicKeys) = "vsp:v1:public-keys:".toByteArray() + keys.encoded

    fun rotationMessage(userId: String, newKeys: PublicKeys) = "vsp:v1:rotate:$userId:".toByteArray() + newKeys.encoded

    /** Signed to replace a forgotten second password from a device where the vault is open (protocol §5). */
    fun resetUnlockMessage(userId: String, salt: ByteArray, authKey: ByteArray) =
        "vsp:v1:reset-unlock:$userId:".toByteArray() + salt + authKey

    @Serializable
    data class Signature(val v: Int, val ed25519: String, val mldsa65: String)

    /** Hybrid signature: Ed25519 and ML-DSA-65 (empty context) over the same message. */
    fun sign(keys: PrivateKeys, message: ByteArray): Signature =
        core { vspSign(keys.core(), message) }.let { Signature(it.v.toInt(), it.ed25519, it.mldsa65) }

    /** True only when BOTH signatures are valid. */
    fun verify(keys: PublicKeys, message: ByteArray, signature: Signature): Boolean =
        signature.v == VERSION && vspVerify(keys.core(), message, VspSignature(signature.v.toUInt(), signature.ed25519, signature.mldsa65))

    // ─── Vault keys ──────────────────────────────────────────────────────────

    @Serializable
    data class WrappedKey(val v: Int, val kem: String, val n: String, val c: String)

    /** X-Wing to the recipient, then AES-GCM under HKDF(shared secret), bound to vault and user. */
    fun wrapVaultKey(vaultKey: ByteArray, recipient: PublicKeys, vault: String, user: String): WrappedKey =
        core { vspWrapVaultKey(recipient.xwing, vaultKey, vault, user) }.let(::wrapped)

    fun unwrapVaultKey(wrapped: WrappedKey, keys: PrivateKeys, vault: String, user: String): ByteArray {
        if (wrapped.v != VERSION) throw UnsupportedException()
        return try {
            core { vspUnwrapVaultKey(keys.core(), wrapped.core(), vault, user) }
        } catch (e: IllegalArgumentException) {
            throw DecryptionException()
        }
    }

    internal fun wrapped(w: VspWrappedKey) = WrappedKey(w.v.toInt(), w.kem, w.n, w.c)
    internal fun WrappedKey.core() = VspWrappedKey(v.toUInt(), kem, n, c)
    internal fun Envelope.core() = VspEnvelope(v.toUInt(), n, c)
    internal fun envelope(e: VspEnvelope) = Envelope(e.v.toInt(), e.n, e.c)

    // ─── Recovery key ────────────────────────────────────────────────────────

    /** 32 bytes → 52 base32 characters in groups of 4, e.g. "ABCD-EFGH-…". */
    fun recoveryKeyText(key: ByteArray): String {
        require(key.size == 32)
        return core { vspRecoveryKeyText(key) }
    }

    /** Accepts any case, spaces or dashes; rejects anything that isn't exactly 52 base32 characters. */
    fun recoveryKeyFromText(text: String): ByteArray = core { vspRecoveryKeyFromText(text) }

    // ─── Accounts ────────────────────────────────────────────────────────────

    @Serializable
    data class Registration(
        val email: String,
        val kdf: KdfParams,
        val salt: String,
        val auth_key: String,
        val recovery_auth_key: String,
        val public_keys: PublicKeys.Serialized,
        val public_keys_signature: Signature,
        val account_key_password: Envelope,
        val account_key_recovery: Envelope,
        val private_keys: Envelope,
    )

    class NewAccount(val accountKey: ByteArray, val recoveryKey: ByteArray, val privateKeys: PrivateKeys,
                     val registration: Registration)

    /** Everything a new account needs. Slow (Argon2id): call off the main thread. */
    fun createAccount(email: String, password: String, params: KdfParams = KdfParams.DEFAULT): NewAccount {
        val salt = randomBytes(SALT_BYTES)
        val master = masterKey(password, salt, params)
        val accountKey = randomBytes(32)
        val recoveryKey = randomBytes(32)
        val privateKeys = PrivateKeys.generate()
        val publicKeys = privateKeys.publicKeys()
        val privateJson = json.encodeToString(PrivateKeys.Serialized.serializer(), privateKeys.toJson()).toByteArray()
        return NewAccount(
            accountKey, recoveryKey, privateKeys,
            Registration(
                email = email, kdf = params, salt = b64(salt),
                auth_key = b64(authKey(master)), recovery_auth_key = b64(recoveryAuthKey(recoveryKey)),
                public_keys = publicKeys.toJson(), public_keys_signature = sign(privateKeys, bundleMessage(publicKeys)),
                account_key_password = seal(encKey(master), accountKey, AAD.ACCOUNT_KEY_PASSWORD),
                account_key_recovery = seal(recoveryKey, accountKey, AAD.ACCOUNT_KEY_RECOVERY),
                private_keys = seal(accountKey, privateJson, AAD.PRIVATE_KEYS),
            )
        )
    }

    /** The password slot for a new password around the same accountKey (password change, recovery). */
    @Serializable
    data class NewCredentials(val kdf: KdfParams, val salt: String, val auth_key: String, val account_key_password: Envelope)

    fun credentials(password: String, accountKey: ByteArray, params: KdfParams = KdfParams.DEFAULT): NewCredentials {
        val salt = randomBytes(SALT_BYTES)
        val master = masterKey(password, salt, params)
        return NewCredentials(params, b64(salt), b64(authKey(master)), seal(encKey(master), accountKey, AAD.ACCOUNT_KEY_PASSWORD))
    }

    fun decryptPrivateKeys(accountKey: ByteArray, envelope: Envelope): PrivateKeys =
        json.decodeFromString(PrivateKeys.Serialized.serializer(), open(accountKey, envelope, AAD.PRIVATE_KEYS).decodeToString()).keys()

    /** After login: password → accountKey → private keys. */
    fun unlock(masterKey: ByteArray, accountKeyPassword: Envelope, privateKeys: Envelope): Pair<ByteArray, PrivateKeys> {
        val accountKey = open(encKey(masterKey), accountKeyPassword, AAD.ACCOUNT_KEY_PASSWORD)
        return accountKey to decryptPrivateKeys(accountKey, privateKeys)
    }
}
