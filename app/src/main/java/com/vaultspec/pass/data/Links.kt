package com.vaultspec.pass.data

import kotlinx.serialization.Serializable
import me.vaultspec.pass.core.ItemLinkInfo
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/*
 * Links to one item (protocol §9; api.md "Links to one item"), made by pass-core: the secret after "#" makes the key
 * and the proof, and the server gets neither. This is how the screens show them.
 */

object ItemLinks {
    /** "a@x.com, b@y.com" as addresses; null if one of them isn't an address. */
    fun emails(text: String): List<String>? = me.vaultspec.pass.core.parseLinkEmails(text)

    internal fun of(l: ItemLinkInfo) = ItemLink(l.id, l.itemId, l.title, l.itemType?.let(ItemType::of), l.url, l.emails, l.once, l.views.toInt(),
        runCatching { Instant.parse(l.expiresAt) }.getOrDefault(Instant.EPOCH),
        if (l.active) "active" else if (l.summary.startsWith("Opened once")) "opened" else "ended")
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

/** A vault you can open that other people can too, or are invited to. */
@Serializable
data class SharedVault(val id: String, val people: Int = 0, val invites: Int = 0)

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

/** Whole days from now until [end], as links count them (1 to 90). */
private fun days(end: Instant, now: Instant = Instant.now()): UInt =
    ((ChronoUnit.HOURS.between(now, end) + 23) / 24).coerceIn(1, LinkPeriod.MAX_DAYS).toUInt()

/** Servers without links have nothing shared. */
suspend fun PassStore.loadShared() {
    if (phase.value != PassStore.Phase.Unlocked || isDemo) return
    val links = core { app.itemLinks(null) }.map(ItemLinks::of)
    val vaults = core { app.sharedVaults() }.map { SharedVault(it.vaultId, it.people.toInt(), it.invites.toInt()) }
    setShared(links, vaults)
}

/** Editors can share an item with a link, unless its organisation keeps items in. */
fun PassStore.canShare(item: Item): Boolean {
    val vault = vaults.value.firstOrNull { it.id == item.vaultId } ?: return false
    if (!vault.canEdit) return false
    val org = orgs.value.firstOrNull { it.id == vault.orgId } ?: return true
    return org.remote.policies?.move_out != "admins" || org.remote.role in Orgs.MANAGERS
}

suspend fun PassStore.share(item: Item, once: Boolean, end: Instant, emails: List<String>, codes: Boolean): ItemLink {
    val link = ItemLinks.of(core { app.createItemLink(item.id, codes, once, days(end), emails.joinToString(", ")) })
    setShared(listOf(link) + links.value)
    return link
}

suspend fun PassStore.change(link: ItemLink, once: Boolean, end: Instant) {
    core { app.updateItemLink(link.id, once, days(end)) }
    runCatching { loadShared() }
}

/** Ends a link, or clears one that has ended. */
suspend fun PassStore.revoke(link: ItemLink) {
    if (!isDemo) core { app.revokeItemLink(link.id) }
    setShared(links.value.filter { it.id != link.id })
}
