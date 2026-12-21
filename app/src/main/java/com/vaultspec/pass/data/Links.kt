package com.vaultspec.pass.data

import com.vaultspec.pass.crypto.VSP
import com.vaultspec.pass.net.ApiClient
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.UUID

/*
 * Links to one item (protocol §9; api.md "Links to one item"). The secret after "#" makes the key and the proof; the
 * server gets neither. The same as the web app's lib/links.ts and PassCore's PassStore+Links.swift.
 */

object ItemLinks {
    fun aad(id: String) = "vsp:v1:item-link:$id"
    fun ownerAad(id: String) = "vsp:v1:item-link-owner:$id"
    fun key(secret: ByteArray) = VSP.hkdf(secret, "vsp:v1:item-link:key")
    fun ownerKey(accountKey: ByteArray) = VSP.hkdf(accountKey, "vsp:v1:item-link:owner")
    /** Shown to the server to open a link. It keeps only the hash. */
    fun access(secret: ByteArray) = VSP.hkdf(secret, "vsp:v1:item-link:access")
    fun accessHash(secret: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(access(secret))
    fun url(id: String, secret: String) = "https://pass.vaultspec.me/s/$id#$secret"

    fun read(link: RemoteLink, accountKey: ByteArray): ItemLink {
        val owner = runCatching { VSP.decryptJson(ownerKey(accountKey), link.owner, ownerAad(link.id)) }.getOrNull()
        fun text(key: String) = (owner?.get(key) as? JsonPrimitive)?.contentOrNull
        return ItemLink(link.id, link.item_id, text("title"), text("type")?.let(ItemType::of), text("secret")?.let { url(link.id, it) },
                        link.emails, link.once, link.views, OffsetDateTime.parse(link.expires_at).toInstant(), link.status)
    }

    /** "a@x.com, b@y.com" as addresses; null if one of them isn't an address. */
    fun emails(text: String): List<String>? {
        val all = text.lowercase().split(Regex("[\\s,;]+")).filter { it.isNotEmpty() }.distinct()
        return all.takeIf { list -> list.all { Regex("[^@]+@[^@]+\\.[^@]+").matches(it) } }
    }
}

/** One of your links to an item. Without a title and url, it was made with an account key this one replaced. */
data class ItemLink(val id: String, val itemId: String, val title: String?, val type: ItemType?, val url: String?, val emails: List<String>,
                    val once: Boolean, val views: Int, val expires: Instant, val status: String) {
    val isActive get() = status == "active"

    /** "Ends in 6 days · Not opened yet" */
    fun summary(now: Instant = Instant.now()): String {
        if (status == "opened") return "Opened once, now ended"
        if (!isActive) return "Ended"
        val end = "${if (once) "View once, ends" else "Ends"} ${LinkPeriod.left(expires, now)}"
        if (once) return end
        return end + when (views) { 0 -> " · Not opened yet"; 1 -> " · Opened once"; else -> " · Opened $views times" }
    }

    val audience get() = if (emails.isEmpty()) "Anyone with the link" else "For ${emails.joinToString()}"
}

@Serializable
data class RemoteLink(val id: String, val item_id: String, val owner: VSP.Envelope, val emails: List<String> = emptyList(), val once: Boolean,
                      val views: Int, val expires_at: String, val status: String)

/** A vault you can open that other people can too, or are invited to. */
@Serializable
data class SharedVault(val id: String, val people: Int = 0, val invites: Int = 0)

@Serializable
data class SharedList(val links: List<RemoteLink> = emptyList(), val vaults: List<SharedVault> = emptyList())

@Serializable
data class NewLink(val id: String, val vault_id: String, val item_id: String, val access_hash: String, val data: VSP.Envelope,
                   val owner: VSP.Envelope, val once: Boolean, val expires_at: String, val emails: List<String>)

@Serializable
data class LinkChange(val once: Boolean, val expires_at: String)

/** How long a link lasts. */
enum class LinkPeriod(val label: String, private val days: Long) {
    ONCE("View once", 30), WEEK("7 days", 7), TWO_WEEKS("2 weeks", 14), THREE_WEEKS("3 weeks", 21), CUSTOM("Custom", 0);

    /** When a link made now ends. [last] is the last day of a custom period. */
    fun end(last: LocalDate, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): Instant {
        if (this != CUSTOM) return now.plus(days, ChronoUnit.DAYS)
        return minOf(last.plusDays(1).atStartOfDay(zone).toInstant().minusSeconds(1), now.plus(MAX_DAYS, ChronoUnit.DAYS))
    }

    companion object {
        const val MAX_DAYS = 90L
        /** A "view once" link nobody opens ends after this many days. */
        const val ONCE_DAYS = 30

        /** "in 6 days", "in 5 hours": how long a link has left. */
        fun left(end: Instant, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): String {
            if (end <= now) return "ended"
            val hours = ChronoUnit.HOURS.between(now, end)
            if (hours < 1) return "in less than an hour"
            if (hours < 24) return "in $hours hour${if (hours == 1L) "" else "s"}"
            val days = maxOf(1, ChronoUnit.DAYS.between(now.atZone(zone).toLocalDate(), end.atZone(zone).toLocalDate()))
            return "in $days day${if (days == 1L) "" else "s"}"
        }
    }
}

/** Holds a one-time code setup key someone sharing may want to leave out. A code item is nothing without its own. */
val ItemPayload.asksAboutCodes get() = type != ItemType.ONE_TIME_CODE && oneTimeCodes.isNotEmpty()

/** The copy that goes into a link: no passkeys, files or favorite, and one-time codes only if asked. */
fun ItemPayload.sharedCopy(codes: Boolean): ItemPayload {
    val raw = (fields - setOf("passkeys", "attachments", "favorite")).toMutableMap()
    if (!codes && type != ItemType.ONE_TIME_CODE) {
        raw -= "totp"
        (raw["fields"] as? JsonArray)?.let { list ->
            raw["fields"] = JsonArray(list.filter { ((it as? JsonObject)?.get("kind") as? JsonPrimitive)?.contentOrNull != "totp" })
        }
    }
    return ItemPayload(JsonObject(raw))
}

/** Servers without links answer 404: nothing is shared then. */
suspend fun PassStore.loadShared() {
    if (phase.value != PassStore.Phase.Unlocked || isDemo) return
    val found = try { api.shared() } catch (e: ApiClient.ApiException) { if (e.status == 404) SharedList() else throw e }
    val key = accountKey ?: return
    setShared(found.links.map { ItemLinks.read(it, key) }, found.vaults)
}

/** Editors can share an item with a link, unless its organisation keeps items in. */
fun PassStore.canShare(item: Item): Boolean {
    val vault = vaults.value.firstOrNull { it.id == item.vaultId } ?: return false
    if (!vault.canEdit) return false
    val org = orgs.value.firstOrNull { it.id == vault.orgId } ?: return true
    return org.remote.policies?.move_out != "admins" || org.remote.role in Orgs.MANAGERS
}

suspend fun PassStore.share(item: Item, once: Boolean, end: Instant, emails: List<String>, codes: Boolean): ItemLink {
    val accountKey = accountKey ?: throw PassStore.UserException("Unlock first.")
    val id = UUID.randomUUID().toString()
    val secret = VSP.randomBytes(32)
    val copy = item.payload.sharedCopy(codes)
    val owner = JsonObject(mapOf("secret" to VSP.b64(secret), "title" to copy.title, "type" to copy.text("type")).mapValues { JsonPrimitive(it.value) })
    val made = api.createLink(NewLink(id, item.vaultId, item.id, VSP.b64(ItemLinks.accessHash(secret)),
                                      VSP.encryptJson(ItemLinks.key(secret), copy.fields, ItemLinks.aad(id)),
                                      VSP.encryptJson(ItemLinks.ownerKey(accountKey), owner, ItemLinks.ownerAad(id)),
                                      once, end.truncatedTo(ChronoUnit.SECONDS).toString(), emails))
    val link = ItemLinks.read(made, accountKey)
    setShared(listOf(link) + links.value)
    return link
}

suspend fun PassStore.change(link: ItemLink, once: Boolean, end: Instant) {
    val now = api.updateLink(link.id, LinkChange(once, end.truncatedTo(ChronoUnit.SECONDS).toString()))
    val key = accountKey ?: return
    setShared(links.value.map { if (it.id == link.id) ItemLinks.read(now, key) else it })
}

/** Ends a link, or clears one that has ended. */
suspend fun PassStore.revoke(link: ItemLink) {
    if (!isDemo) try { api.revokeLink(link.id) } catch (e: ApiClient.ApiException) { if (e.status != 404) throw e }
    setShared(links.value.filter { it.id != link.id })
}
