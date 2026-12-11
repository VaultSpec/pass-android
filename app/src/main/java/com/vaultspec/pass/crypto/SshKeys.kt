package com.vaultspec.pass.crypto

import org.bouncycastle.asn1.ASN1OctetString
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.pkcs.PrivateKeyInfo
import org.bouncycastle.asn1.pkcs.RSAPrivateKey
import org.bouncycastle.asn1.sec.SECObjectIdentifiers
import org.bouncycastle.asn1.x9.X9ObjectIdentifiers
import org.bouncycastle.crypto.ec.CustomNamedCurves
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.RSAPrivateCrtKey
import java.security.spec.ECGenParameterSpec
import java.util.Base64

/**
 * SSH keys for `ssh_key` items (protocol §6; reference: BE/shared/vaultspec_shared/ssh.py).
 * Writes OpenSSH files exactly as `ssh-keygen` does, and reads OpenSSH, PKCS#1 and PKCS#8 keys.
 */
object SshKeys {
    enum class Algorithm(val label: String, val family: Family, val size: String) {
        ED25519("Ed25519", Family.ED25519, ""),
        ECDSA_P256("ECDSA P-256", Family.ECDSA, "P-256"),
        ECDSA_P384("ECDSA P-384", Family.ECDSA, "P-384"),
        ECDSA_P521("ECDSA P-521", Family.ECDSA, "P-521"),
        RSA_2048("RSA 2048", Family.RSA, "2048"),
        RSA_3072("RSA 3072", Family.RSA, "3072"),
        RSA_4096("RSA 4096", Family.RSA, "4096");

        /** The kinds a key picker offers first; each has one or more sizes. */
        enum class Family(val label: String) {
            ED25519("Ed25519"), ECDSA("ECDSA"), RSA("RSA");

            val sizes get() = Algorithm.entries.filter { it.family == this }
            /** The size picked when switching to this kind. */
            val preferred get() = when (this) { ED25519 -> Algorithm.ED25519; ECDSA -> ECDSA_P256; RSA -> RSA_4096 }
        }
    }

    /** SSH curve names and their standard names; OpenSSH supports these three. */
    private val CURVES = mapOf("nistp256" to "secp256r1", "nistp384" to "secp384r1", "nistp521" to "secp521r1")
    private val CURVE_OIDS = mapOf(
        SECObjectIdentifiers.secp256r1 to "nistp256", SECObjectIdentifiers.secp384r1 to "nistp384", SECObjectIdentifiers.secp521r1 to "nistp521",
    )

    /** A key pair ready to store: OpenSSH private key text and its authorized_keys line. */
    data class KeyPair(val privateKey: String, val publicKey: String, val fingerprint: String, val keyType: String)

    /** What a pasted private key is. [publicKey] is null when the file doesn't say (encrypted PEM). */
    data class Parsed(val keyType: String?, val bits: Int?, val encrypted: Boolean, val publicKey: String?)

    class InvalidKey(message: String) : Exception(message)

    private val MAGIC = "openssh-key-v1\u0000".toByteArray()
    private const val BEGIN = "-----BEGIN OPENSSH PRIVATE KEY-----"
    private const val END = "-----END OPENSSH PRIVATE KEY-----"
    private val ED25519_OID = ASN1ObjectIdentifier("1.3.101.112")

    // ── Generating ────────────────────────────────────────────────────────────

    /** A new random key. RSA takes a second or two, so call this off the main thread. */
    fun generate(algorithm: Algorithm, comment: String): KeyPair {
        val checkint = ByteBuffer.wrap(VSP.randomBytes(4)).int
        return when (algorithm) {
            Algorithm.ED25519 -> ed25519(VSP.randomBytes(32), comment, checkint)
            Algorithm.ECDSA_P256, Algorithm.ECDSA_P384, Algorithm.ECDSA_P521 -> {
                val curve = "nistp" + algorithm.size.removePrefix("P-")
                val key = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec(CURVES.getValue(curve))) }
                    .generateKeyPair().private as ECPrivateKey
                ecdsa(curve, key.s, comment, checkint)
            }
            Algorithm.RSA_2048, Algorithm.RSA_3072, Algorithm.RSA_4096 -> {
                val key = KeyPairGenerator.getInstance("RSA").apply { initialize(algorithm.size.toInt()) }.generateKeyPair().private as RSAPrivateCrtKey
                rsa(key.modulus, key.publicExponent, key.privateExponent, key.primeP, key.primeQ, key.crtCoefficient, comment, checkint)
            }
        }
    }

    fun ed25519(seed: ByteArray, comment: String, checkint: Int): KeyPair {
        val public = Ed25519PrivateKeyParameters(seed, 0).generatePublicKey().encoded
        val blob = string("ssh-ed25519") + string(public)
        val fields = blob + string(seed + public)
        return pair(blob, fields, comment, checkint)
    }

    /** A P-256 key from its private scalar, as `ssh-keygen -t ecdsa` writes it. */
    fun ecdsaP256(scalar: BigInteger, comment: String, checkint: Int): KeyPair = ecdsa("nistp256", scalar, comment, checkint)

    /** An ECDSA key ("nistp256", "nistp384" or "nistp521") from its private scalar, as `ssh-keygen -t ecdsa -b …` writes it. */
    fun ecdsa(curve: String, scalar: BigInteger, comment: String, checkint: Int): KeyPair {
        val blob = ecdsaBlob(curve, scalar)
        return pair(blob, blob + mpint(scalar), comment, checkint)
    }

    private fun ecdsaBlob(curve: String, scalar: BigInteger): ByteArray {
        val point = CustomNamedCurves.getByName(CURVES.getValue(curve)).g.multiply(scalar).normalize().getEncoded(false)
        return string("ecdsa-sha2-$curve") + string(curve) + string(point)
    }

    /** [iqmp] is q⁻¹ mod p (Java's CRT coefficient). */
    fun rsa(n: BigInteger, e: BigInteger, d: BigInteger, p: BigInteger, q: BigInteger, iqmp: BigInteger,
            comment: String, checkint: Int): KeyPair {
        val blob = string("ssh-rsa") + mpint(e) + mpint(n)
        val fields = string("ssh-rsa") + listOf(n, e, d, iqmp, p, q).fold(ByteArray(0)) { acc, x -> acc + mpint(x) }
        return pair(blob, fields, comment, checkint)
    }

    private fun pair(blob: ByteArray, fields: ByteArray, comment: String, checkint: Int): KeyPair {
        val out = ByteArrayOutputStream()
        out.write(uint32(checkint)); out.write(uint32(checkint)); out.write(fields); out.write(string(comment.toByteArray()))
        val pad = (8 - out.size() % 8) % 8
        for (i in 1..pad) out.write(i)
        val body = MAGIC + string("none") + string("none") + string(ByteArray(0)) + uint32(1) + string(blob) + string(out.toByteArray())
        val text = (listOf(BEGIN) + Base64.getEncoder().encodeToString(body).chunked(70) + END).joinToString("\n") + "\n"
        return KeyPair(text, publicLine(blob, comment), fingerprint(blob), typeOf(blob))
    }

    // ── Reading ───────────────────────────────────────────────────────────────

    /**
     * Restores the line breaks of a key pasted on one line (single-line fields turn them into spaces), so it reads
     * and exports like the original file: base64 wrapped at 70 characters for OpenSSH and 64 for PEM. Text that
     * already has line breaks, or isn't a key, is returned unchanged.
     */
    fun normalize(text: String): String {
        val stripped = text.trim()
        if ('\n' in stripped || !stripped.startsWith("-----BEGIN ") || stripped.split("-----").size != 5) return text
        val parts = stripped.split("-----")
        val beginLabel = parts[1]
        val endLabel = parts[3]
        var tokens = parts[2].split(Regex("\\s+")).filter { it.isNotEmpty() }
        val headers = mutableListOf<String>()
        while (tokens.size >= 2 && tokens[0].endsWith(":")) {
            headers += "${tokens[0]} ${tokens[1]}"
            tokens = tokens.drop(2)
        }
        val data = tokens.joinToString("")
        val width = if (beginLabel == "BEGIN OPENSSH PRIVATE KEY") 70 else 64
        val lines = listOf("-----$beginLabel-----") + headers + (if (headers.isEmpty()) emptyList() else listOf("")) +
            data.chunked(width) + "-----$endLabel-----"
        return lines.joinToString("\n") + "\n"
    }

    /** Reads a pasted private key; throws [InvalidKey] for anything that isn't a whole, readable key. */
    fun parse(text: String): Parsed {
        val trimmed = normalize(text).trim()
        if (BEGIN in trimmed) return parseOpenSsh(pemBody(trimmed, "OPENSSH PRIVATE KEY").first)
        for (label in listOf("RSA PRIVATE KEY", "EC PRIVATE KEY", "PRIVATE KEY", "ENCRYPTED PRIVATE KEY")) {
            if ("-----BEGIN $label-----" !in trimmed) continue
            val (der, headers) = pemBody(trimmed, label)
            if (label == "ENCRYPTED PRIVATE KEY" || headers.any { it.startsWith("Proc-Type:") && "ENCRYPTED" in it }) {
                return Parsed(if (label == "RSA PRIVATE KEY") "ssh-rsa" else null, null, true, null)
            }
            val blob = try {
                when (label) {
                    "RSA PRIVATE KEY" -> rsaBlob(RSAPrivateKey.getInstance(der))
                    "EC PRIVATE KEY" -> ecBlob(org.bouncycastle.asn1.sec.ECPrivateKey.getInstance(der), null)
                    else -> pkcs8Blob(PrivateKeyInfo.getInstance(der))
                }
            } catch (e: InvalidKey) {
                throw e
            } catch (_: Exception) {
                throw InvalidKey("This key is damaged or incomplete.")
            }
            return Parsed(typeOf(blob), bits(blob), false, publicLine(blob))
        }
        throw InvalidKey("That isn't a private key. Paste the whole file, including the BEGIN and END lines.")
    }

    /** Whether [publicKey] belongs to [parsed]; null when the private key doesn't name its public key. */
    fun matches(parsed: Parsed, publicKey: String): Boolean? {
        val own = parsed.publicKey ?: return null
        val a = publicBlob(own) ?: return null
        val b = publicBlob(publicKey) ?: return false
        return a.contentEquals(b)
    }

    /** "SHA256:…" as `ssh-keygen -l` prints it, for an authorized_keys line. */
    fun fingerprint(publicKey: String): String? = publicBlob(publicKey)?.let(::fingerprint)

    /** "Ed25519", "RSA 4096", "ECDSA P-256": for display. */
    fun describe(keyType: String?, bits: Int?): String? = when {
        keyType == null -> null
        keyType == "ssh-ed25519" -> "Ed25519"
        keyType == "ssh-rsa" -> if (bits != null) "RSA $bits" else "RSA"
        keyType.startsWith("ecdsa-sha2-nistp") -> "ECDSA P-${keyType.removePrefix("ecdsa-sha2-nistp")}"
        keyType.startsWith("sk-") -> "Security Key"
        else -> keyType
    }

    /** The SSH type name of an authorized_keys line ("ssh-ed25519"), or null. */
    fun keyType(publicKey: String): String? = publicBlob(publicKey)?.let(::typeOf)

    /** The type and size of an authorized_keys line, for display. */
    fun describe(publicKey: String): String? = publicBlob(publicKey)?.let { describe(typeOf(it), bits(it)) }

    private fun parseOpenSsh(data: ByteArray): Parsed {
        val damaged = { InvalidKey("This key is damaged or incomplete.") }
        try {
            val r = Reader(data)
            if (!r.take(MAGIC.size).contentEquals(MAGIC)) throw damaged()
            val cipher = String(r.string())
            r.string(); r.string()
            if (r.uint32() != 1) throw InvalidKey("Files with more than one key aren't supported.")
            val blob = r.string()
            val type = typeOf(blob)
            val private = r.string()
            if (cipher != "none") return Parsed(type, bits(blob), true, publicLine(blob))
            val p = Reader(private)
            if (p.uint32() != p.uint32()) throw damaged()
            if (String(p.string()) != type) throw damaged()
            when {
                type == "ssh-ed25519" -> {
                    val public = p.string()
                    val secret = p.string()
                    if (secret.size != 64 || !secret.copyOfRange(32, 64).contentEquals(public) ||
                        !(string("ssh-ed25519") + string(public)).contentEquals(blob) ||
                        !Ed25519PrivateKeyParameters(secret, 0).generatePublicKey().encoded.contentEquals(public)) throw damaged()
                }
                type == "ssh-rsa" -> {
                    val n = p.mpint()
                    val e = p.mpint()
                    repeat(4) { p.mpint() }
                    if (!(string("ssh-rsa") + mpint(e) + mpint(n)).contentEquals(blob)) throw damaged()
                }
                type.startsWith("ecdsa-sha2-") -> {
                    val curve = p.string()
                    val point = p.string()
                    p.mpint()
                    if (!(string(type) + string(curve) + string(point)).contentEquals(blob)) throw damaged()
                }
                else -> return Parsed(type, bits(blob), false, publicLine(blob))
            }
            return Parsed(type, bits(blob), false, publicLine(blob, String(p.string())))
        } catch (e: InvalidKey) {
            throw e
        } catch (_: Exception) {
            throw damaged()
        }
    }

    private fun rsaBlob(key: RSAPrivateKey) = string("ssh-rsa") + mpint(key.publicExponent) + mpint(key.modulus)

    private fun pkcs8Blob(info: PrivateKeyInfo): ByteArray = when (info.privateKeyAlgorithm.algorithm) {
        PKCSObjectIdentifiers.rsaEncryption -> rsaBlob(RSAPrivateKey.getInstance(info.parsePrivateKey()))
        ED25519_OID -> {
            val seed = ASN1OctetString.getInstance(info.parsePrivateKey()).octets
            string("ssh-ed25519") + string(Ed25519PrivateKeyParameters(seed, 0).generatePublicKey().encoded)
        }
        X9ObjectIdentifiers.id_ecPublicKey -> {
            val curve = (info.privateKeyAlgorithm.parameters as? ASN1ObjectIdentifier)?.let(CURVE_OIDS::get) ?: throw unsupported()
            ecBlob(org.bouncycastle.asn1.sec.ECPrivateKey.getInstance(info.parsePrivateKey()), curve)
        }
        else -> throw unsupported()
    }

    private fun unsupported() = InvalidKey("Only RSA, ECDSA (P-256, P-384, P-521) and Ed25519 keys can be read from this format.")

    /** SEC1 ECPrivateKey; [known] is the curve PKCS#8 names when the key itself leaves it out. */
    private fun ecBlob(key: org.bouncycastle.asn1.sec.ECPrivateKey, known: String?): ByteArray {
        val curve = when (val named = key.parametersObject) {
            null -> known ?: throw InvalidKey("This key is damaged or incomplete.")
            is ASN1ObjectIdentifier -> CURVE_OIDS[named] ?: throw unsupported()
            else -> throw unsupported()
        }
        return ecdsaBlob(curve, key.key)
    }

    private fun pemBody(text: String, label: String): Pair<ByteArray, List<String>> {
        val begin = "-----BEGIN $label-----"
        val start = text.indexOf(begin)
        val stop = text.indexOf("-----END $label-----")
        if (start < 0 || stop < start) throw InvalidKey("This key is damaged or incomplete.")
        val lines = text.substring(start + begin.length, stop).lines().map { it.trim() }
        val data = lines.filter { it.isNotEmpty() && ':' !in it }.joinToString("") { it.filterNot(Char::isWhitespace) }
        val bytes = runCatching { Base64.getDecoder().decode(data) }.getOrNull()
        if (bytes == null || bytes.isEmpty()) throw InvalidKey("This key is damaged or incomplete.")
        return bytes to lines.filter { ':' in it }
    }

    // ── Public keys ───────────────────────────────────────────────────────────

    fun publicBlob(line: String): ByteArray? {
        val parts = line.trim().split(Regex("\\s+"))
        if (parts.size < 2) return null
        val blob = runCatching { Base64.getDecoder().decode(parts[1]) }.getOrNull() ?: return null
        return blob.takeIf { runCatching { typeOf(it) }.getOrNull() == parts[0] }
    }

    private fun publicLine(blob: ByteArray, comment: String = "") =
        "${typeOf(blob)} ${Base64.getEncoder().encodeToString(blob)}" + if (comment.isNotEmpty()) " $comment" else ""

    private fun fingerprint(blob: ByteArray) =
        "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(blob))

    private fun typeOf(blob: ByteArray) = String(Reader(blob).string())

    private fun bits(blob: ByteArray): Int? {
        val r = Reader(blob)
        val type = String(r.string())
        return when {
            type == "ssh-ed25519" -> 256
            type == "ssh-rsa" -> { r.mpint(); r.mpint().bitLength() }
            type.endsWith("nistp256") -> 256
            type.endsWith("nistp384") -> 384
            type.endsWith("nistp521") -> 521
            else -> null
        }
    }

    // ── Wire encoding (RFC 4251) ──────────────────────────────────────────────

    private fun uint32(value: Int) = ByteBuffer.allocate(4).putInt(value).array()
    private fun string(data: ByteArray) = uint32(data.size) + data
    private fun string(text: String) = string(text.toByteArray())
    private fun mpint(value: BigInteger) = string(if (value.signum() == 0) ByteArray(0) else value.toByteArray())

    private class Reader(private val data: ByteArray) {
        private var pos = 0
        fun take(n: Int): ByteArray {
            if (n < 0 || pos + n > data.size) throw InvalidKey("This key is damaged or incomplete.")
            return data.copyOfRange(pos, pos + n).also { pos += n }
        }
        fun uint32() = ByteBuffer.wrap(take(4)).int
        fun string() = take(uint32())
        fun mpint() = BigInteger(1, string())
    }
}
