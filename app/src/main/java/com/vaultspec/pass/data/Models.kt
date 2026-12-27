package com.vaultspec.pass.data

import com.vaultspec.pass.crypto.VSP
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import java.net.URI
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.pow

// ─── What the server describes (FE/spec/api.md) ──────────────────────────────

/** A VaultSpec Cloud sign-in (email + account password + emailed code). */
@Serializable
data class CloudTokens(val accessToken: String, val refreshToken: String, val email: String? = null)

/** A team you're in. [keys]: each version of its key still in use, wrapped for you. */
@Serializable
data class MyTeam(val id: String, val name: String, val role: String, val epoch: Int, val keys: Map<String, kotlinx.serialization.json.JsonElement> = emptyMap())

@Serializable
data class StorageUsage(val used: Long, val limit: Long, val max_file_size: Long)


/** [role]: owner, admin, billing, auditor or member. [status]: waiting, active, suspended or removed. */
@Serializable
data class RemoteOrg(
    val id: String, val name: String, val logo: String? = null, val domains: List<String> = emptyList(), val role: String, val status: String,
    val log_seq: Int = 0, val log_head: String = "", val recovery_epoch: Int = 0, val recovery_public: String? = null, val frozen: Boolean = false,
    /** The teams you're in. */
    val teams: List<MyTeam> = emptyList(),
    /** Null from servers without policies. */
    val policies: Policies? = null,
    /** Why this device gets none of its vaults: "two_step", "second_password" or "app". */
    val withheld: List<String> = emptyList(),
    /** When its vaults become (or became) read-only, because the plan isn't paid for; null while it is. */
    val read_only_at: String? = null,
    /** When it's deleted for good, because an owner asked. */
    val delete_at: String? = null,
)

/** Something only this app sees, for the activity log (api.md "Activity"). */
@Serializable
data class ReportedEvent(val type: String, val vault_id: String, val item_id: String? = null)

/** The policies apps follow themselves; the server enforces the rest (api.md "Policies"). */
@Serializable
data class Policies(val second_password: Boolean = false, val create_vaults: String = "admins", val second_password_length: Int = 0,
                    val auto_lock: Int? = null, val clear_clipboard: Int? = null,
                    /** Who may take items out of work vaults: "everyone" or "admins". */
                    val move_out: String? = null)

/** An invitation to you. [log_hash]: the hash of the organisation's first log entry. */
@Serializable
data class OrgInvite(val id: String, val org_id: String, val org_name: String, val logo: String? = null, val role: String,
                     val invited_by: String, val expires_at: String, val log_hash: String)

@Serializable
data class OrgPerson(val user_id: String, val email: String, val role: String, val status: String)

data class Item(val id: String, val vaultId: String, val version: Int, val payload: ItemPayload)

data class VaultInfo(
    val id: String, val name: String, val role: String, val key: ByteArray, val icon: String = "",
    /** The vault key's version (protocol §8.1). */
    val epoch: Int = 1,
    /** Who gave you access; null for your own vaults. */
    val addedBy: String? = null,
    /** Invited people who now have Pass and are waiting for you to share the key (admins only). */
    val invitesReady: Int = 0,
    /** The organisation it belongs to; null for personal vaults. */
    val orgId: String? = null,
    /** Your private work vault: never shared, but the organisation's owners can open it with the recovery key. */
    val isPrivateWork: Boolean = false,
    /** Personal vaults: the owner. Work vaults: its admins who are also the organisation's owners or admins. */
    val canDelete: Boolean = false,
    /** Names of the teams you can open it through. */
    val through: List<String> = emptyList(),
    /** Shared with you yourself, not only through a team. */
    val isDirect: Boolean = true,
    /** Someone lost access, so this app changes its key after the next sync; [keyProblem] says why it couldn't. */
    val needsNewKey: Boolean = false,
    val keyProblem: String? = null,
    /** Its organisation's plan isn't paid for, so nobody can change it. */
    val isReadOnly: Boolean = false,
) {
    /** Whether your role lets you change items, paid for or not: those people's apps check and change its key. */
    internal val writes get() = role in setOf("editor", "admin", "owner")
    private val manages get() = role in setOf("admin", "owner")
    val canEdit get() = writes && !isReadOnly
    val canRename get() = manages && !isReadOnly
    /** Admins and the owner add, change and remove members. Taking access away works in a read-only vault too. */
    val canShare get() = manages && !isPrivateWork
    val isOwner get() = role == "owner"
    val canLeave get() = !isOwner && !isPrivateWork && isDirect && through.isEmpty()
    /** Your role, as the vault lists say it. */
    val roleLabel get() = if (isPrivateWork) "Private to you at work" else when (role) {
        "owner" -> "Yours"; "admin" -> "Shared · admin"; "editor" -> "Shared · can edit"; else -> "Shared · view only"
    }
    override fun equals(other: Any?) = other is VaultInfo && id == other.id && name == other.name && role == other.role &&
        icon == other.icon && epoch == other.epoch && invitesReady == other.invitesReady &&
        orgId == other.orgId && isPrivateWork == other.isPrivateWork && canDelete == other.canDelete &&
        through == other.through && isDirect == other.isDirect && needsNewKey == other.needsNewKey && keyProblem == other.keyProblem &&
        isReadOnly == other.isReadOnly
    override fun hashCode() = id.hashCode()
}

/** A file in an item (protocol §6): its own key, so it moves with the item. [size] is before encryption. */
data class Attachment(val id: String, val name: String, val mime: String, val size: Long, val key: String) {
    fun json() = kotlinx.serialization.json.buildJsonObject {
        put("id", kotlinx.serialization.json.JsonPrimitive(id)); put("name", kotlinx.serialization.json.JsonPrimitive(name))
        put("mime", kotlinx.serialization.json.JsonPrimitive(mime)); put("size", kotlinx.serialization.json.JsonPrimitive(size))
        put("key", kotlinx.serialization.json.JsonPrimitive(key))
    }

    companion object {
        fun parse(raw: JsonObject): Attachment? {
            fun text(k: String) = (raw[k] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
            val id = text("id") ?: return null
            val key = text("key") ?: return null
            val size = (raw["size"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toLongOrNull() ?: 0
            return Attachment(id, text("name") ?: "File", text("mime") ?: "application/octet-stream", size, key)
        }
    }
}

/** "1.2 MB" */
fun formatBytes(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "%.0f KB".format(bytes / 1024.0)
    bytes < 1024L * 1024 * 1024 -> "%.1f MB".format(bytes / 1024.0 / 1024.0)
    else -> "%.2f GB".format(bytes / 1024.0 / 1024.0 / 1024.0)
}

/** Time-based codes for the item's "totp" field, which holds an otpauth:// link or a bare secret. */
class OneTimeCode private constructor(private val secret: ByteArray, val digits: Int, val period: Int, private val algorithm: String) {
    fun code(now: Long = System.currentTimeMillis()): String {
        val counter = now / 1000 / period
        val mac = Mac.getInstance(algorithm).apply { init(SecretKeySpec(secret, algorithm)) }
            .doFinal(java.nio.ByteBuffer.allocate(8).putLong(counter).array())
        val offset = mac.last().toInt() and 0x0F
        val binary = ((mac[offset].toInt() and 0x7F) shl 24) or ((mac[offset + 1].toInt() and 0xFF) shl 16) or
            ((mac[offset + 2].toInt() and 0xFF) shl 8) or (mac[offset + 3].toInt() and 0xFF)
        return (binary % 10.0.pow(digits).toInt()).toString().padStart(digits, '0')
    }

    fun secondsRemaining(now: Long = System.currentTimeMillis()) = period - ((now / 1000) % period).toInt()

    companion object {
        fun parse(text: String): OneTimeCode? {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return null
            return if (trimmed.startsWith("otpauth://", ignoreCase = true)) {
                if (!trimmed.startsWith("otpauth://totp", ignoreCase = true)) return null
                val query = runCatching { URI(trimmed).rawQuery }.getOrNull() ?: return null
                val params = query.split("&").mapNotNull { part ->
                    part.split("=", limit = 2).takeIf { it.size == 2 }?.let { it[0].lowercase() to java.net.URLDecoder.decode(it[1], "UTF-8") }
                }.toMap()
                val secret = params["secret"]?.let(Base32::decode) ?: return null
                val digits = params["digits"]?.toIntOrNull()?.takeIf { it in 6..8 } ?: 6
                val period = params["period"]?.toIntOrNull()?.takeIf { it > 0 } ?: 30
                val algorithm = when (params["algorithm"]?.uppercase()) { "SHA256" -> "HmacSHA256"; "SHA512" -> "HmacSHA512"; else -> "HmacSHA1" }
                OneTimeCode(secret, digits, period, algorithm)
            } else {
                Base32.decode(trimmed)?.takeIf { it.isNotEmpty() }?.let { OneTimeCode(it, 6, 30, "HmacSHA1") }
            }
        }

        /** Why [text] can't be used, or null when it can (or is blank). */
        fun problem(text: String): String? {
            val t = text.trim().lowercase()
            return when {
                t.isEmpty() -> null
                t.startsWith("otpauth-migration://") -> "This is a Google Authenticator export. Export the accounts one at a time instead."
                t.startsWith("otpauth://hotp") -> "Counter-based (HOTP) codes aren't supported. Only time-based codes are."
                parse(text) == null -> "This isn't a setup key or otpauth:// link."
                else -> null
            }
        }

        /** Issuer and account name from an otpauth:// link. */
        fun label(link: String): Pair<String, String> {
            val uri = runCatching { URI(link.trim()) }.getOrNull() ?: return "" to ""
            val path = (uri.path ?: "").trimStart('/')
            val issuerParam = (uri.rawQuery ?: "").split("&").firstNotNullOfOrNull { part ->
                part.split("=", limit = 2).takeIf { it.size == 2 && it[0].equals("issuer", true) }
                    ?.let { java.net.URLDecoder.decode(it[1], "UTF-8") }
            }
            val colon = path.indexOf(':')
            return if (colon >= 0) (issuerParam ?: path.substring(0, colon)).trim() to path.substring(colon + 1).trim()
            else (issuerParam ?: "").trim() to path.trim()
        }

        fun formatted(code: String) = if (code.length >= 6) code.substring(0, code.length / 2) + " " + code.substring(code.length / 2) else code
    }
}

object Base32 {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    fun decode(text: String): ByteArray? {
        val clean = text.uppercase().filter { it !in " -=\n\t" }
        if (clean.any { it !in ALPHABET }) return null
        var buffer = 0
        var bits = 0
        val out = java.io.ByteArrayOutputStream()
        for (c in clean) {
            buffer = (buffer shl 5) or ALPHABET.indexOf(c)
            bits += 5
            if (bits >= 8) { out.write((buffer shr (bits - 8)) and 0xFF); bits -= 8 }
        }
        return out.toByteArray()
    }
}

/** A passkey on a login (protocol §6, Passkeys). Keys this version doesn't know are kept in [raw]. */
data class Passkey(val raw: JsonObject) {
    private fun text(k: String) = (raw[k] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content ?: ""
    val id get() = text("id").ifEmpty { credentialId }
    val credentialId get() = text("credential_id")
    val rpId get() = text("rp_id")
    val rpName get() = text("rp_name")
    val userHandle get() = text("user_handle")
    val userName get() = text("user_name")
    val userDisplayName get() = text("user_display_name")
    /** base64url PKCS#8 DER of the P-256 private key. */
    val key get() = text("key")
    val created get() = text("created")

    companion object {
        fun parse(raw: JsonObject) = Passkey(raw).takeIf { it.credentialId.isNotEmpty() && it.rpId.isNotEmpty() && it.key.isNotEmpty() }

        fun new(credentialId: String, rpId: String, rpName: String, userHandle: String, userName: String,
                userDisplayName: String, key: String): Passkey {
            val map = mutableMapOf<String, kotlinx.serialization.json.JsonElement>(
                "id" to kotlinx.serialization.json.JsonPrimitive(java.util.UUID.randomUUID().toString()),
                "credential_id" to kotlinx.serialization.json.JsonPrimitive(credentialId),
                "rp_id" to kotlinx.serialization.json.JsonPrimitive(rpId),
                "user_handle" to kotlinx.serialization.json.JsonPrimitive(userHandle),
                "user_name" to kotlinx.serialization.json.JsonPrimitive(userName),
                "key" to kotlinx.serialization.json.JsonPrimitive(key),
                "created" to kotlinx.serialization.json.JsonPrimitive(java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString()),
            )
            if (rpName.isNotBlank()) map["rp_name"] = kotlinx.serialization.json.JsonPrimitive(rpName)
            if (userDisplayName.isNotBlank()) map["user_display_name"] = kotlinx.serialization.json.JsonPrimitive(userDisplayName)
            return Passkey(JsonObject(map))
        }
    }
}
