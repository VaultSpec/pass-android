package com.vaultspec.pass.crypto

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.bouncycastle.asn1.pkcs.PrivateKeyInfo
import org.bouncycastle.asn1.sec.ECPrivateKey as Sec1PrivateKey
import org.bouncycastle.asn1.x9.ECNamedCurveTable
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec

/**
 * Passkeys as VaultSpec Pass makes and uses them (protocol §6, Passkeys; vectors: `passkeys` in test-vectors.json).
 * ES256 only. Attestation is always "none" and the signature counter always 0, as for every synced passkey.
 */
object WebAuthn {
    val AAGUID: ByteArray = VSP.unhex("4ae848f4c6454695beb791d35893e63e")
    /** User present, user verified, backup eligible, backed up. */
    const val ASSERTION_FLAGS = 0x1D
    /** The same, plus attested credential data. */
    const val REGISTRATION_FLAGS = 0x5D
    const val ES256 = -7

    // ─── CBOR (the subset WebAuthn needs, CTAP2 canonical) ───────────────────

    private fun head(out: ByteArrayOutputStream, major: Int, n: Long) {
        val m = major shl 5
        when {
            n < 24 -> out.write(m or n.toInt())
            n < 0x100 -> { out.write(m or 24); out.write(n.toInt()) }
            n < 0x10000 -> { out.write(m or 25); out.write((n shr 8).toInt() and 0xFF); out.write(n.toInt() and 0xFF) }
            n < 0x1_0000_0000L -> { out.write(m or 26); for (s in 24 downTo 0 step 8) out.write((n shr s).toInt() and 0xFF) }
            else -> { out.write(m or 27); for (s in 56 downTo 0 step 8) out.write((n shr s).toInt() and 0xFF) }
        }
    }

    /** Encodes Int/Long, ByteArray, String, List and Map (keys sorted canonically). */
    fun cbor(value: Any): ByteArray {
        val out = ByteArrayOutputStream()
        when (value) {
            is Int -> cbor(value.toLong()).let(out::write)
            is Long -> if (value >= 0) head(out, 0, value) else head(out, 1, -1 - value)
            is ByteArray -> { head(out, 2, value.size.toLong()); out.write(value) }
            is String -> value.toByteArray().let { head(out, 3, it.size.toLong()); out.write(it) }
            is List<*> -> { head(out, 4, value.size.toLong()); value.forEach { out.write(cbor(it!!)) } }
            is Map<*, *> -> {
                val pairs = value.entries.map { cbor(it.key!!) to cbor(it.value!!) }
                    .sortedWith { a, b -> if (a.first.size != b.first.size) a.first.size - b.first.size else compareBytes(a.first, b.first) }
                head(out, 5, pairs.size.toLong())
                pairs.forEach { out.write(it.first); out.write(it.second) }
            }
            else -> error("can't encode ${value::class}")
        }
        return out.toByteArray()
    }

    private fun compareBytes(a: ByteArray, b: ByteArray): Int {
        for (i in a.indices) { val d = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF); if (d != 0) return d }
        return 0
    }

    // ─── Keys ────────────────────────────────────────────────────────────────

    /** A new passkey key as PKCS#8 DER (what the login stores). */
    fun newPrivateKey(): ByteArray =
        KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair().private.encoded

    fun newCredentialId(): ByteArray = VSP.randomBytes(16)

    /** The public point (x, y) of a PKCS#8 P-256 key. */
    fun publicXY(pkcs8: ByteArray): Pair<ByteArray, ByteArray> {
        val d = Sec1PrivateKey.getInstance(PrivateKeyInfo.getInstance(pkcs8).parsePrivateKey()).key
        val q = ECNamedCurveTable.getByName("secp256r1").g.multiply(d).normalize()
        return fixed(q.affineXCoord.toBigInteger()) to fixed(q.affineYCoord.toBigInteger())
    }

    private fun fixed(n: BigInteger): ByteArray {
        val raw = n.toByteArray().dropWhile { it == 0.toByte() }.toByteArray()
        return ByteArray(32 - raw.size) + raw
    }

    /** COSE_Key: {1: 2 (EC2), 3: -7 (ES256), -1: 1 (P-256), -2: x, -3: y}. */
    fun cosePublicKey(pkcs8: ByteArray): ByteArray {
        val (x, y) = publicXY(pkcs8)
        return cbor(mapOf(1 to 2, 3 to ES256, -1 to 1, -2 to x, -3 to y))
    }

    /** SubjectPublicKeyInfo DER, as the registration response's publicKey. */
    fun spkiPublicKey(pkcs8: ByteArray): ByteArray {
        val (x, y) = publicXY(pkcs8)
        val prefix = VSP.unhex("3059301306072a8648ce3d020106082a8648ce3d030107034200")
        return prefix + byteArrayOf(4) + x + y
    }

    // ─── Registration and assertion ──────────────────────────────────────────

    fun rpIdHash(rpId: String): ByteArray = MessageDigest.getInstance("SHA-256").digest(rpId.toByteArray())

    fun registrationAuthData(rpId: String, credentialId: ByteArray, pkcs8: ByteArray): ByteArray =
        rpIdHash(rpId) + byteArrayOf(REGISTRATION_FLAGS.toByte(), 0, 0, 0, 0) + AAGUID +
            byteArrayOf((credentialId.size shr 8).toByte(), (credentialId.size and 0xFF).toByte()) + credentialId + cosePublicKey(pkcs8)

    fun attestationObject(authData: ByteArray): ByteArray =
        cbor(mapOf("fmt" to "none", "attStmt" to emptyMap<String, Any>(), "authData" to authData))

    fun assertionAuthData(rpId: String): ByteArray = rpIdHash(rpId) + byteArrayOf(ASSERTION_FLAGS.toByte(), 0, 0, 0, 0)

    /** DER ECDSA signature over authData ‖ clientDataHash. */
    fun sign(pkcs8: ByteArray, authData: ByteArray, clientDataHash: ByteArray): ByteArray {
        val key = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(pkcs8))
        return Signature.getInstance("SHA256withECDSA").run { initSign(key); update(authData + clientDataHash); sign() }
    }

    fun verify(x: ByteArray, y: ByteArray, authData: ByteArray, clientDataHash: ByteArray, signature: ByteArray): Boolean = runCatching {
        val spki = VSP.unhex("3059301306072a8648ce3d020106082a8648ce3d030107034200") + byteArrayOf(4) + x + y
        val key = KeyFactory.getInstance("EC").generatePublic(java.security.spec.X509EncodedKeySpec(spki))
        Signature.getInstance("SHA256withECDSA").run { initVerify(key); update(authData + clientDataHash); verify(signature) }
    }.getOrDefault(false)

    // ─── The JSON Credential Manager speaks (WebAuthn Level 3 JSON) ──────────

    fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

    /** clientDataJSON for an app caller; browsers send their own hash instead. */
    fun clientDataJson(type: String, challenge: String, origin: String, packageName: String?): ByteArray =
        buildJsonObject {
            put("type", type)
            put("challenge", challenge)
            put("origin", origin)
            put("crossOrigin", false)
            if (packageName != null) put("androidPackageName", packageName)
        }.toString().toByteArray()

    /** What a site asks for when creating a passkey. */
    data class CreationOptions(
        val rpId: String, val rpName: String, val userId: ByteArray, val userName: String, val userDisplayName: String,
        val challenge: String, val supportsEs256: Boolean, val excluded: List<String>,
    )

    fun parseCreation(json: String): CreationOptions {
        val o = VSP.json.parseToJsonElement(json).jsonObject
        val rp = o["rp"]?.jsonObject
        val user = o["user"]?.jsonObject
        fun JsonObject?.s(k: String) = this?.get(k)?.jsonPrimitive?.contentOrNull ?: ""
        val algs = (o["pubKeyCredParams"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.get("alg")?.jsonPrimitive?.intOrNull }
        return CreationOptions(
            rpId = rp.s("id"), rpName = rp.s("name"), userId = VSP.unb64(user.s("id")), userName = user.s("name"),
            userDisplayName = user.s("displayName"), challenge = o.s("challenge"),
            supportsEs256 = algs.isNullOrEmpty() || ES256 in algs,
            excluded = (o["excludeCredentials"] as? JsonArray)?.mapNotNull { (it as? JsonObject).s("id").takeIf(String::isNotEmpty) } ?: emptyList(),
        )
    }

    /** What a site asks for when signing in. */
    data class RequestOptions(val rpId: String, val challenge: String, val allowed: List<String>)

    fun parseRequest(json: String): RequestOptions {
        val o = VSP.json.parseToJsonElement(json).jsonObject
        fun JsonObject?.s(k: String) = this?.get(k)?.jsonPrimitive?.contentOrNull ?: ""
        return RequestOptions(
            rpId = o.s("rpId"), challenge = o.s("challenge"),
            allowed = (o["allowCredentials"] as? JsonArray)?.mapNotNull { (it as? JsonObject).s("id").takeIf(String::isNotEmpty) } ?: emptyList(),
        )
    }

    /** RegistrationResponseJSON. [clientDataJson] is a placeholder when the browser supplied its own hash. */
    fun registrationResponse(credentialId: ByteArray, clientDataJson: ByteArray, pkcs8: ByteArray, rpId: String): String {
        val authData = registrationAuthData(rpId, credentialId, pkcs8)
        val id = VSP.b64(credentialId)
        return buildJsonObject {
            put("id", id)
            put("rawId", id)
            put("type", "public-key")
            put("authenticatorAttachment", "platform")
            put("response", buildJsonObject {
                put("clientDataJSON", VSP.b64(clientDataJson))
                put("attestationObject", VSP.b64(attestationObject(authData)))
                put("authenticatorData", VSP.b64(authData))
                put("publicKey", VSP.b64(spkiPublicKey(pkcs8)))
                put("publicKeyAlgorithm", ES256)
                put("transports", buildJsonArray { add(JsonPrimitive("internal")); add(JsonPrimitive("hybrid")) })
            })
            put("clientExtensionResults", buildJsonObject { put("credProps", buildJsonObject { put("rk", true) }) })
        }.toString()
    }

    /** AuthenticationResponseJSON. */
    fun assertionResponse(credentialId: ByteArray, userHandle: ByteArray, pkcs8: ByteArray, rpId: String,
                          clientDataJson: ByteArray, clientDataHash: ByteArray): String {
        val authData = assertionAuthData(rpId)
        val signature = sign(pkcs8, authData, clientDataHash)
        val id = VSP.b64(credentialId)
        return buildJsonObject {
            put("id", id)
            put("rawId", id)
            put("type", "public-key")
            put("authenticatorAttachment", "platform")
            put("response", buildJsonObject {
                put("clientDataJSON", VSP.b64(clientDataJson))
                put("authenticatorData", VSP.b64(authData))
                put("signature", VSP.b64(signature))
                put("userHandle", VSP.b64(userHandle))
            })
            put("clientExtensionResults", buildJsonObject {})
        }.toString()
    }
}
