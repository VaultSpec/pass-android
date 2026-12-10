package com.vaultspec.pass.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * A card's payment network. Stored in a card's `card_type` as [label] (protocol §6, Cards); detected from the number's
 * leading digits when not set. Same names, prefixes and matching as CardInfo.swift and the web app's cards.ts.
 */
enum class CardNetwork(val label: String, private val aliases: List<String>) {
    VISA("Visa", listOf("visa", "visa debit", "visa credit", "visa electron")),
    MASTERCARD("Mastercard", listOf("mastercard", "master card")),
    RUPAY("RuPay", listOf("rupay", "ru pay")),
    AMEX("American Express", listOf("american express", "americanexpress", "amex")),
    DISCOVER("Discover", listOf("discover", "discover card")),
    DINERS("Diners Club", listOf("diners club", "diners", "dinersclub", "diners club international")),
    JCB("JCB", listOf("jcb"));

    /** Shown before the last four digits in lists. */
    val shortName get() = if (this == AMEX) "Amex" else label

    companion object {
        /** The network a `card_type` value names, ignoring case, spacing and punctuation. */
        fun named(text: String): CardNetwork? {
            val key = text.lowercase().filter { it.isLetter() || it == ' ' }.split(' ').filter { it.isNotEmpty() }.joinToString(" ")
            if (key.isEmpty()) return null
            return entries.firstOrNull { key in it.aliases }
        }

        /** The network from a card number's prefix (IIN ranges). Reads only the first six digits; nothing is kept or logged. */
        fun detect(number: String): CardNetwork? {
            val d = StringBuilder(6)
            for (c in number) {
                if (c in '0'..'9') { d.append(c); if (d.length == 6) break }
            }
            if (d.isEmpty()) return null
            val digits = d.toString()
            fun prefix(n: Int): Int? = if (digits.length >= n) digits.take(n).toInt() else null
            fun starts(s: String) = digits.startsWith(s)
            return when {
                starts("4") -> VISA
                starts("34") || starts("37") -> AMEX
                prefix(2)?.let { it in 51..55 } == true -> MASTERCARD
                prefix(4)?.let { it in 2221..2720 } == true -> MASTERCARD
                prefix(4)?.let { it in 3528..3589 } == true -> JCB
                starts("36") || starts("38") || starts("39") -> DINERS
                prefix(3)?.let { it in 300..305 || it == 309 } == true -> DINERS
                starts("6011") -> DISCOVER
                prefix(6)?.let { it in 622126..622925 } == true -> DISCOVER
                prefix(3)?.let { it in 644..649 } == true -> DISCOVER
                // RuPay: 60, 6521-6522, 81, 82, 508 (after Discover's 6011).
                prefix(4)?.let { it == 6521 || it == 6522 } == true -> RUPAY
                starts("65") -> DISCOVER
                starts("60") || starts("81") || starts("82") || starts("508") -> RUPAY
                else -> null
            }
        }
    }
}

/**
 * Indian banks with a bundled logo or monogram, for a card's or bank account's `bank_name`. [names] are exact names
 * (lowercase letters and digits only); [titleWords] are distinctive words that name the bank inside a longer title.
 */
enum class IndianBank(val label: String, val monogram: String, private val names: List<String>, private val titleWords: List<String>) {
    SBI("State Bank of India", "SBI", listOf("sbi", "statebankofindia", "statebank", "sbicard", "sbicards"), listOf("sbi")),
    HDFC("HDFC Bank", "HDFC", listOf("hdfc", "hdfcbank"), listOf("hdfc")),
    ICICI("ICICI Bank", "ICICI", listOf("icici", "icicibank"), listOf("icici")),
    AXIS("Axis Bank", "AXIS", listOf("axis", "axisbank"), listOf("axis")),
    KOTAK("Kotak Mahindra Bank", "kotak", listOf("kotak", "kotakmahindra", "kotakmahindrabank", "kotakbank"), listOf("kotak")),
    PNB("Punjab National Bank", "PNB", listOf("pnb", "punjabnationalbank"), listOf("pnb")),
    BANK_OF_BARODA("Bank of Baroda", "BoB", listOf("bob", "bankofbaroda", "baroda", "bobcard", "bobfinancial"), listOf("baroda")),
    CANARA("Canara Bank", "CB", listOf("canara", "canarabank"), listOf("canara")),
    UNION("Union Bank of India", "UBI", listOf("union", "unionbank", "unionbankofindia", "ubi"), emptyList()),
    IDFC_FIRST("IDFC First Bank", "IDFC", listOf("idfc", "idfcfirst", "idfcfirstbank", "idfcbank"), listOf("idfc")),
    YES("Yes Bank", "YES", listOf("yes", "yesbank"), emptyList()),
    INDUSIND("IndusInd Bank", "IIB", listOf("indusind", "indusindbank", "indus"), listOf("indusind")),
    FEDERAL("Federal Bank", "FB", listOf("federal", "federalbank"), emptyList());

    companion object {
        private fun squash(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

        /** The bank a `bank_name` value names. */
        fun named(text: String): IndianBank? {
            val key = squash(text)
            if (key.isEmpty()) return null
            return entries.firstOrNull { key in it.names }
        }

        /** A bank named by an item's title: the whole title, or a distinctive word in it. */
        fun mentioned(title: String): IndianBank? {
            named(title)?.let { return it }
            val words = title.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }.toSet()
            return entries.firstOrNull { bank -> bank.titleWords.any { it in words } }
        }
    }
}

/** VaultSpec's own websites: vaultspec.me, pass.vaultspec.me, vaultspec.in and any `*.vaultspec.<tld>`. */
object VaultSpecDomain {
    /** Second-level labels under a country code (vaultspec.co.in). */
    private val secondLevel = setOf("co", "com", "org", "net", "ac", "gov", "edu")

    fun matches(urlOrHost: String): Boolean {
        val host = ItemPayload.host(urlOrHost.trim())?.lowercase() ?: return false
        val labels = host.split('.')
        if (labels.size < 2 || labels.any { it.isEmpty() }) return false
        val index = labels.lastIndexOf("vaultspec")
        if (index < 0) return false
        val suffix = labels.drop(index + 1)
        fun isTld(label: String) = label.length >= 2 && label.all { it in 'a'..'z' }
        return when (suffix.size) {
            1 -> isTld(suffix[0])
            2 -> suffix[0] in secondLevel && isTld(suffix[1])
            else -> false
        }
    }
}

private val cardTypeLabels = setOf("type", "card type", "cardtype", "brand", "card brand", "network", "card network", "scheme", "card scheme")

/** An imported custom field that only says the card's network ("type: Visa" from other password managers). */
val ItemPayload.legacyCardTypeField: CustomField?
    get() {
        if (type != ItemType.CARD || text("card_type").isNotEmpty()) return null
        return customFields.firstOrNull { field ->
            val label = field.label.lowercase().trim()
            if (label !in cardTypeLabels || field.kind.secret) return@firstOrNull false
            val value = field.value.trim()
            // A bare "type" must name a network; the other labels can't mean anything else.
            if (label == "type") CardNetwork.named(value) != null else value.isNotEmpty()
        }
    }

/** The item as the app shows and edits it: an imported "type: Visa" field becomes `card_type`. Unchanged otherwise. */
fun ItemPayload.promotingLegacyCardType(): ItemPayload {
    val legacy = legacyCardTypeField ?: return this
    val value = legacy.value.trim()
    val rest = customFields.filter { it.raw !== legacy.raw }
    val map = fields.toMutableMap()
    map["card_type"] = JsonPrimitive(CardNetwork.named(value)?.label ?: value)
    if (rest.isEmpty()) map.remove("fields") else map["fields"] = JsonArray(rest.map { it.raw })
    return ItemPayload(JsonObject(map))
}

/** The card's network: from `card_type` (or an imported type field), else from the number. */
val ItemPayload.cardNetwork: CardNetwork?
    get() {
        if (type != ItemType.CARD) return null
        val stated = text("card_type").ifEmpty { legacyCardTypeField?.value.orEmpty() }
        return CardNetwork.named(stated) ?: CardNetwork.detect(text("number"))
    }

/** The Indian bank of a card or bank account: from `bank_name`, else the item's title. */
val ItemPayload.indianBank: IndianBank?
    get() {
        if (type != ItemType.CARD && type != ItemType.BANK_ACCOUNT) return null
        return IndianBank.named(text("bank_name")) ?: IndianBank.mentioned(title)
    }

/** Whether one of the item's websites is VaultSpec's own. */
val ItemPayload.isVaultSpecItem: Boolean
    get() {
        val sites = when (type) {
            ItemType.SERVER -> listOf(text("url"))
            ItemType.API_CREDENTIAL -> listOf(text("hostname"))
            else -> websites
        }
        return sites.any(VaultSpecDomain::matches)
    }
