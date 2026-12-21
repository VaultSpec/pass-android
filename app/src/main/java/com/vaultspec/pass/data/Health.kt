package com.vaultspec.pass.data

import com.vaultspec.pass.ui.Strength
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.security.MessageDigest
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/** What needs attention in the vault, worked out on this device (protocol §10). */
class VaultHealth(items: List<Item>, today: LocalDate = LocalDate.now()) {
    /** Something to change, and why. [breached]: how often its password was seen in breaches. */
    data class Problem(val id: String, val breached: Int = 0, val reusedWith: List<String> = emptyList(), val weak: Boolean = false) {
        internal val rank get() = when { breached > 0 -> 0; reusedWith.isNotEmpty() -> 1; else -> 2 }
    }

    private val passwords = items.mapNotNull { item -> password(item)?.let { item.id to it } }
    /** Items with a password. */
    val checked get() = passwords.size
    private val weak = passwords.filter { Strength.of(it.second) == Strength.WEAK }.map { it.first }.toSet()
    private val reused = passwords.groupBy({ it.second }, { it.first }).values.filter { it.size > 1 }

    /** Credentials that expired or do within 30 days, soonest first. */
    val expiring: List<Pair<Item, LocalDate>> = items.filter { it.payload.type == ItemType.API_CREDENTIAL || it.payload.type == ItemType.SOFTWARE_LICENSE }
        .mapNotNull { item -> runCatching { LocalDate.parse(item.payload.text("expires")) }.getOrNull()?.let { item to it } }
        .filter { it.second <= today.plusDays(30) }.sortedBy { it.second }

    /** Items to change, worst first: found in a breach, then reused, then weak. */
    fun problems(breached: Map<String, Int> = emptyMap()): List<Problem> = passwords.map { (id, _) ->
        Problem(id, breached[id] ?: 0, reused.firstOrNull { id in it }.orEmpty() - id, id in weak)
    }.filter { it.breached > 0 || it.reusedWith.isNotEmpty() || it.weak }.sortedBy { it.rank }

    /** Share of passwords that need nothing, 0–100; null with none to check. */
    fun score(problems: List<Problem>): Int? = if (checked == 0) null else (checked - problems.size) * 100 / checked

    companion object {
        private val TYPES = setOf(ItemType.LOGIN, ItemType.PASSWORD, ItemType.EMAIL_ACCOUNT, ItemType.WIFI, ItemType.DATABASE, ItemType.SERVER)
        private val COMMON = listOf("password", "passw0rd", "p@ssword", "p@ssw0rd", "iloveyou", "football", "sunshine", "princess", "letmein", "welcome",
                                    "qwerty", "asdfgh", "zxcvbn", "monkey", "dragon", "master", "secret", "admin", "login")

        fun password(item: Item): String? = item.payload.password.takeIf { it.isNotEmpty() && item.payload.type in TYPES }

        fun word(score: Int) = when { score == 100 -> "Excellent"; score >= 80 -> "Good"; score >= 50 -> "Needs work"; else -> "At risk" }

        /** Length for guessing: a common word, or a run like "aaa", "abc" or "321", counts as one character. */
        fun guessLength(password: String): Int {
            val c = COMMON.fold(password.lowercase()) { text, word -> text.replace(word, "\u0000") }.codePoints().toArray()
            var i = 0
            var length = 0
            while (i < c.size) {
                var j = i + 1
                if (j < c.size && abs(c[j] - c[i]) <= 1) {
                    val step = c[j] - c[i]
                    while (j < c.size && c[j] - c[j - 1] == step) j++
                }
                i = if (j - i >= 3) j else i + 1
                length++
            }
            return length
        }

        /**
         * Item ID → how often its password was seen in breaches. [range] asks Have I Been Pwned for the hashes that start
         * with five characters; nothing else about a password leaves the device.
         */
        suspend fun breaches(items: List<Item>, range: suspend (String) -> String, onProgress: (Float) -> Unit = {}): Map<String, Int> = coroutineScope {
            val byHash = items.mapNotNull { item -> password(item)?.let { sha1(it) to item.id } }.groupBy({ it.first }, { it.second })
            val prefixes = byHash.keys.groupBy { it.take(5) }
            val done = AtomicInteger()
            val gate = Semaphore(4)
            prefixes.map { (prefix, hashes) ->
                async {
                    val lines = gate.withPermit { range(prefix) }.lineSequence().map { it.trim().split(':') }
                        .filter { it.size == 2 }.associate { it[0] to (it[1].toIntOrNull() ?: 0) }
                    onProgress(done.incrementAndGet().toFloat() / prefixes.size)
                    // Padding lines have a count of 0
                    hashes.flatMap { hash -> (lines[hash.drop(5)] ?: 0).let { n -> if (n > 0) byHash.getValue(hash).map { it to n } else emptyList() } }
                }
            }.awaitAll().flatten().toMap()
        }

        private fun sha1(text: String) = MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02X".format(it) }
    }
}

/** The last breach check: how often each item's password was seen, and the item versions it looked at. */
data class BreachCheck(val found: Map<String, Int>, val versions: Map<String, Int>) {
    /** A password changed since then isn't the one found. */
    fun current(items: List<Item>): Map<String, Int> = items.filter { versions[it.id] == it.version }.mapNotNull { i -> found[i.id]?.let { i.id to it } }.toMap()
}

suspend fun PassStore.checkBreaches(onProgress: (Float) -> Unit) {
    val checking = items.value
    val found = VaultHealth.breaches(checking, api::pwnedRange, onProgress)
    if (phase.value == PassStore.Phase.Unlocked) breachCheck.value = BreachCheck(found, checking.associate { it.id to it.version })
}
