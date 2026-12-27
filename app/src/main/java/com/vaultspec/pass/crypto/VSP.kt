package com.vaultspec.pass.crypto

import java.security.SecureRandom
import java.util.Base64
import kotlinx.serialization.json.Json

/**
 * Encoding helpers the app shares. The protocol itself (keys, sealing, wrapping, signatures) is pass-core's, behind
 * PassApp; this app has no cryptography of its own besides passkeys and SSH key generation.
 */
object VSP {
    private val random = SecureRandom()
    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun randomBytes(count: Int) = ByteArray(count).also { random.nextBytes(it) }

    /** Base64url without padding, as the protocol writes bytes. */
    fun b64(data: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(data)
    fun unb64(text: String): ByteArray = Base64.getUrlDecoder().decode(text)
    fun hex(data: ByteArray) = data.joinToString("") { "%02x".format(it) }
    fun unhex(text: String) = ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    /** Files can be up to 25 MB before encryption. */
    const val ATTACHMENT_MAX_BYTES = 25L * 1024 * 1024
}
