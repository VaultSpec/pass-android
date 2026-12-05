package com.vaultspec.pass.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.net.URI
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID

/** How a value is entered, shown and copied. Custom fields store [wire] as their "kind". */
enum class FieldKind(val wire: String, val label: String) {
    TEXT("text", "Text"),
    CONCEALED("concealed", "Password"),
    TOTP("totp", "One-Time Password"),
    URL("url", "Website"),
    EMAIL("email", "Email"),
    PHONE("phone", "Phone"),
    DATE("date", "Date"),
    /** Stored as "YYYY-MM". */
    MONTH_YEAR("month_year", "Month & Year"),
    MULTILINE("multiline", "Multi-line Text"),
    // Built-in fields only
    NUMBER("number", "Number"),
    CONCEALED_MULTILINE("concealed_multiline", "Secret Text");

    val secret get() = this == CONCEALED || this == CONCEALED_MULTILINE

    companion object {
        /** What "Add Field" offers. */
        val custom = listOf(TEXT, CONCEALED, TOTP, URL, EMAIL, PHONE, DATE, MONTH_YEAR, MULTILINE)
        fun of(wire: String) = entries.firstOrNull { it.wire == wire } ?: TEXT
    }
}

/** A built-in field of an item type, stored as a top-level string key of the item (protocol §6). */
data class FieldSpec(val key: String, val label: String, val kind: FieldKind)

/** Item types (protocol §6). Logins also have a list of websites; every type has a title, notes and custom fields. */
enum class ItemType(val wire: String, val label: String, val fields: List<FieldSpec>) {
    LOGIN("login", "Login", listOf(
        FieldSpec("username", "Username", FieldKind.TEXT), FieldSpec("password", "Password", FieldKind.CONCEALED),
        FieldSpec("totp", "One-Time Password", FieldKind.TOTP),
    )),
    PASSWORD("password", "Password", listOf(FieldSpec("password", "Password", FieldKind.CONCEALED))),
    NOTE("note", "Secure Note", emptyList()),
    API_CREDENTIAL("api_credential", "API Credential", listOf(
        FieldSpec("username", "Username", FieldKind.TEXT), FieldSpec("credential", "Credential", FieldKind.CONCEALED),
        FieldSpec("key_type", "Type", FieldKind.TEXT), FieldSpec("hostname", "Hostname", FieldKind.URL),
        FieldSpec("expires", "Expires", FieldKind.DATE),
    )),
    CARD("card", "Credit Card", listOf(
        FieldSpec("cardholder", "Cardholder Name", FieldKind.TEXT), FieldSpec("number", "Card Number", FieldKind.CONCEALED),
        FieldSpec("expiry", "Expiry (MM/YY)", FieldKind.TEXT), FieldSpec("cvv", "Security Code", FieldKind.CONCEALED),
        FieldSpec("pin", "PIN", FieldKind.CONCEALED),
    )),
    IDENTITY("identity", "Identity", listOf(
        FieldSpec("full_name", "Full Name", FieldKind.TEXT), FieldSpec("email", "Email", FieldKind.EMAIL),
        FieldSpec("phone", "Phone", FieldKind.PHONE), FieldSpec("company", "Company", FieldKind.TEXT),
        FieldSpec("address", "Address", FieldKind.MULTILINE), FieldSpec("birthday", "Birthday", FieldKind.DATE),
    )),
    BANK_ACCOUNT("bank_account", "Bank Account", listOf(
        FieldSpec("bank_name", "Bank", FieldKind.TEXT), FieldSpec("account_holder", "Account Holder", FieldKind.TEXT),
        FieldSpec("account_number", "Account Number", FieldKind.CONCEALED),
        FieldSpec("routing_code", "IFSC / Routing Number", FieldKind.TEXT), FieldSpec("swift", "SWIFT / BIC", FieldKind.TEXT),
        FieldSpec("pin", "PIN", FieldKind.CONCEALED),
    )),
    WIFI("wifi", "Wi-Fi", listOf(
        FieldSpec("ssid", "Network Name", FieldKind.TEXT), FieldSpec("password", "Password", FieldKind.CONCEALED),
        FieldSpec("security", "Security", FieldKind.TEXT),
    )),
    SSH_KEY("ssh_key", "SSH Key", listOf(
        FieldSpec("private_key", "Private Key", FieldKind.CONCEALED_MULTILINE), FieldSpec("public_key", "Public Key", FieldKind.MULTILINE),
        FieldSpec("passphrase", "Passphrase", FieldKind.CONCEALED),
    )),
    DATABASE("database", "Database", listOf(
        FieldSpec("db_type", "Type", FieldKind.TEXT), FieldSpec("hostname", "Server", FieldKind.TEXT),
        FieldSpec("port", "Port", FieldKind.NUMBER), FieldSpec("database", "Database", FieldKind.TEXT),
        FieldSpec("username", "Username", FieldKind.TEXT), FieldSpec("password", "Password", FieldKind.CONCEALED),
    )),
    SERVER("server", "Server", listOf(
        FieldSpec("url", "URL", FieldKind.URL), FieldSpec("username", "Username", FieldKind.TEXT),
        FieldSpec("password", "Password", FieldKind.CONCEALED),
    )),
    SOFTWARE_LICENSE("software_license", "Software License", listOf(
        FieldSpec("license_key", "License Key", FieldKind.CONCEALED_MULTILINE), FieldSpec("version", "Version", FieldKind.TEXT),
        FieldSpec("licensed_to", "Licensed To", FieldKind.TEXT), FieldSpec("registered_email", "Registered Email", FieldKind.EMAIL),
        FieldSpec("expires", "Expires", FieldKind.DATE),
    )),
    CRYPTO_WALLET("crypto_wallet", "Crypto Wallet", listOf(
        FieldSpec("network", "Network", FieldKind.TEXT), FieldSpec("address", "Wallet Address", FieldKind.TEXT),
        FieldSpec("recovery_phrase", "Recovery Phrase", FieldKind.CONCEALED_MULTILINE), FieldSpec("password", "Password", FieldKind.CONCEALED),
    )),
    EMAIL_ACCOUNT("email_account", "Email Account", listOf(
        FieldSpec("email", "Email", FieldKind.EMAIL), FieldSpec("password", "Password", FieldKind.CONCEALED),
        FieldSpec("imap_server", "IMAP Server", FieldKind.TEXT), FieldSpec("smtp_server", "SMTP Server", FieldKind.TEXT),
    )),
    PASSPORT("passport", "Passport", listOf(
        FieldSpec("full_name", "Full Name", FieldKind.TEXT), FieldSpec("passport_number", "Passport Number", FieldKind.TEXT),
        FieldSpec("nationality", "Nationality", FieldKind.TEXT), FieldSpec("issued", "Issued", FieldKind.DATE),
        FieldSpec("expires", "Expires", FieldKind.DATE),
    )),
    DRIVER_LICENSE("driver_license", "Driver License", listOf(
        FieldSpec("full_name", "Full Name", FieldKind.TEXT), FieldSpec("license_number", "License Number", FieldKind.TEXT),
        FieldSpec("license_class", "Class", FieldKind.TEXT), FieldSpec("authority", "Issuing Authority", FieldKind.TEXT),
        FieldSpec("expires", "Expires", FieldKind.DATE),
    )),
    AADHAAR("aadhaar", "Aadhaar", listOf(
        FieldSpec("full_name", "Full Name", FieldKind.TEXT), FieldSpec("aadhaar_number", "Aadhaar Number", FieldKind.CONCEALED),
        FieldSpec("vid", "Virtual ID (VID)", FieldKind.CONCEALED), FieldSpec("birthday", "Date of Birth", FieldKind.DATE),
        FieldSpec("address", "Address", FieldKind.MULTILINE),
    )),
    PAN("pan", "PAN Card", listOf(
        FieldSpec("full_name", "Full Name", FieldKind.TEXT), FieldSpec("pan_number", "PAN", FieldKind.TEXT),
        FieldSpec("father_name", "Father's Name", FieldKind.TEXT), FieldSpec("birthday", "Date of Birth", FieldKind.DATE),
    )),
    MEMBERSHIP("membership", "Membership", listOf(
        FieldSpec("organization", "Organization", FieldKind.TEXT), FieldSpec("member_name", "Member Name", FieldKind.TEXT),
        FieldSpec("member_id", "Member ID", FieldKind.TEXT), FieldSpec("pin", "PIN", FieldKind.CONCEALED),
        FieldSpec("expires", "Expires", FieldKind.DATE),
    )),
    ONE_TIME_CODE("one_time_code", "One-Time Code", listOf(
        FieldSpec("issuer", "Issuer", FieldKind.TEXT), FieldSpec("username", "Account", FieldKind.TEXT),
        FieldSpec("totp", "One-Time Password", FieldKind.TOTP),
    )),
    ENVIRONMENT("environment", "Environment", listOf(
        FieldSpec("project", "Project", FieldKind.TEXT), FieldSpec("stage", "Stage", FieldKind.TEXT),
    )),
    /** A type from a newer app. Shown with its notes and custom fields; its "type" is kept as it was. */
    OTHER("", "Item", emptyList());

    companion object {
        val creatable = entries.filter { it != OTHER }
        fun of(wire: String) = entries.firstOrNull { it.wire == wire && it != OTHER } ?: OTHER
    }
}

/** A field the user added to an item. Keys this version doesn't know are kept in [raw]. */
data class CustomField(val raw: JsonObject) {
    private fun text(key: String) = raw[key].string()
    val id get() = text("id")
    val label get() = text("label")
    val kind get() = FieldKind.of(text("kind"))
    val value get() = text("value")
    /** The named group the field is shown in; blank for none. */
    val section get() = text("section")

    fun with(label: String = this.label, value: String = this.value, section: String = this.section): CustomField {
        val map = raw + mapOf("label" to JsonPrimitive(label), "value" to JsonPrimitive(value))
        return CustomField(JsonObject(if (section.isBlank()) map - "section" else map + ("section" to JsonPrimitive(section.trim()))))
    }

    companion object {
        fun new(kind: FieldKind, section: String = "") = CustomField(JsonObject(mapOf(
            "id" to JsonPrimitive(UUID.randomUUID().toString()), "label" to JsonPrimitive(kind.label),
            "kind" to JsonPrimitive(kind.wire), "value" to JsonPrimitive(""),
        ))).with(section = section)
    }
}

private fun JsonElement?.string() = this?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() } ?: ""

/** The decrypted contents of an item (protocol §6). Fields this version doesn't know are kept. */
data class ItemPayload(val fields: JsonObject) {
    fun text(key: String) = fields[key].string()

    val type: ItemType get() = ItemType.of(text("type"))
    val title get() = text("title")
    val notes get() = text("notes")
    val username get() = text("username")
    val password get() = text("password")
    val totp get() = text("totp")
    val favorite get() = fields["favorite"]?.let { runCatching { it.jsonPrimitive.booleanOrNull }.getOrNull() } ?: false
    val urls: List<String>
        get() = (fields["urls"] as? JsonArray)?.map { it.string() }?.filter { it.isNotEmpty() } ?: emptyList()
    /** Websites: [urls] without the Android apps linked to the item. */
    val websites: List<String> get() = urls.filterNot { it.startsWith(APP_SCHEME, ignoreCase = true) }
    /** Package names of the Android apps the item fills in (saved in [urls] as `androidapp://<package>`, like 1Password). */
    val linkedApps: List<String> get() = urls.filter { it.startsWith(APP_SCHEME, ignoreCase = true) }.map { it.substring(APP_SCHEME.length).trim() }.filter { it.isNotEmpty() }
    /** A copy that also fills on [url] (a website, or `androidapp://<package>`); unchanged if it's already there. */
    fun withUrl(url: String): ItemPayload =
        if (urls.any { it.equals(url, ignoreCase = true) }) this
        else ItemPayload(JsonObject(fields + ("urls" to JsonArray((urls + url).map(::JsonPrimitive)))))
    val customFields: List<CustomField>
        get() = (fields["fields"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.let(::CustomField) } ?: emptyList()
    val attachments: List<Attachment>
        get() = (fields["attachments"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.let(Attachment::parse) } ?: emptyList()

    /** Built-in fields with a value, in template order. */
    val filledFields get() = type.fields.mapNotNull { spec -> text(spec.key).takeIf { it.isNotEmpty() }?.let { spec to it } }

    /** Custom fields grouped by section in order of first appearance; fields without a section come first, under "". */
    val customSections: List<Pair<String, List<CustomField>>>
        get() {
            val groups = customFields.groupBy { it.section }
            return (listOf("") + groups.keys.filter { it.isNotEmpty() }).mapNotNull { name -> groups[name]?.let { name to it } }
        }

    /** The first secret with a value, for the list's quick copy: a password, key, card number… */
    val primarySecret: Pair<FieldSpec, String>? get() = filledFields.firstOrNull { (spec, _) -> spec.kind.secret }

    /** The one-time password setup, from the built-in field or the first custom one. */
    val oneTimeSetup: String?
        get() = text("totp").ifBlank { customFields.firstOrNull { it.kind == FieldKind.TOTP && it.value.isNotBlank() }?.value.orEmpty() }
            .takeIf { it.isNotBlank() }

    val displayTitle: String
        get() = title.ifBlank {
            text("issuer").takeIf { type == ItemType.ONE_TIME_CODE && it.isNotBlank() }
                ?: urls.firstOrNull()?.let { host(it) } ?: type.label
        }

    /** Passkeys on a login (protocol §6, Passkeys). */
    val passkeys: List<Passkey>
        get() = (fields["passkeys"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.let(Passkey::parse) } ?: emptyList()

    fun withPasskeys(keys: List<Passkey>) =
        ItemPayload(JsonObject(if (keys.isEmpty()) fields - "passkeys" else fields + ("passkeys" to JsonArray(keys.map { it.raw }))))

    /** Every working one-time code: the built-in one (types that have it), then custom fields. */
    val oneTimeCodes: List<Triple<String, String, OneTimeCode>>
        get() {
            val out = mutableListOf<Triple<String, String, OneTimeCode>>()
            if (type.fields.any { it.key == "totp" }) OneTimeCode.parse(totp)?.let { out += Triple("totp", "One-Time Password", it) }
            customFields.filter { it.kind == FieldKind.TOTP }.forEach { f ->
                OneTimeCode.parse(f.value)?.let { out += Triple(f.id, f.label.ifBlank { "One-Time Password" }, it) }
            }
            return out
        }

    val subtitle: String
        get() = when (type) {
            ItemType.LOGIN -> username.ifBlank { urls.firstOrNull()?.let { host(it) } ?: "" }
            ItemType.PASSWORD -> if (password.isEmpty()) "" else "••••••••"
            ItemType.API_CREDENTIAL -> text("username").ifBlank { text("hostname").let { host(it) ?: it } }
            ItemType.CARD -> listOfNotNull(cardBrand(text("number")), last4(text("number"))).joinToString(" ")
            ItemType.IDENTITY -> text("full_name").ifBlank { text("email") }
            ItemType.BANK_ACCOUNT -> listOf(text("bank_name"), last4(text("account_number")) ?: "").filter { it.isNotEmpty() }.joinToString(" ")
            ItemType.WIFI -> text("ssid")
            ItemType.SSH_KEY -> sshFingerprint(text("public_key")) ?: text("public_key").substringBefore(' ')
            ItemType.DATABASE -> listOf(text("db_type"), text("hostname")).filter { it.isNotEmpty() }.joinToString(" · ")
            ItemType.SERVER -> host(text("url")) ?: text("url")
            ItemType.SOFTWARE_LICENSE -> listOf(text("licensed_to"), text("version")).filter { it.isNotEmpty() }.joinToString(" · ")
            ItemType.CRYPTO_WALLET -> listOf(text("network"), shortAddress(text("address"))).filter { it.isNotEmpty() }.joinToString(" · ")
            ItemType.EMAIL_ACCOUNT -> text("email")
            ItemType.PASSPORT -> listOf(text("full_name"), text("nationality")).filter { it.isNotEmpty() }.joinToString(" · ")
            ItemType.DRIVER_LICENSE -> listOf(text("full_name"), text("license_class")).filter { it.isNotEmpty() }.joinToString(" · ")
            ItemType.AADHAAR -> listOf(text("full_name"), last4(text("aadhaar_number")) ?: "").filter { it.isNotEmpty() }.joinToString(" · ")
            ItemType.PAN -> listOf(text("full_name"), text("pan_number")).filter { it.isNotEmpty() }.joinToString(" · ")
            ItemType.MEMBERSHIP -> listOf(text("organization"), text("member_id")).filter { it.isNotEmpty() }.joinToString(" · ")
            ItemType.ONE_TIME_CODE -> username.ifBlank { text("issuer") }
            ItemType.ENVIRONMENT -> variables.size.let { n ->
                listOf(text("stage"), if (n == 0) "" else "$n variable${if (n == 1) "" else "s"}").filter { it.isNotEmpty() }.joinToString(" · ")
            }
            ItemType.NOTE, ItemType.OTHER -> ""
        }.ifEmpty { notes.take(60).replace('\n', ' ') }

    /** Whether [query] appears in the title or any value that isn't secret. */
    fun matches(query: String): Boolean {
        if (query.isBlank()) return true
        val visible = listOf(title, notes, type.label) + urls + attachments.map { it.name } +
            type.fields.filter { !it.kind.secret }.map { text(it.key) } +
            customFields.filter { !it.kind.secret && it.kind != FieldKind.TOTP }.flatMap { listOf(it.label, it.value) } +
            customFields.map { it.section }
        return visible.any { it.contains(query.trim(), ignoreCase = true) }
    }

    /** A copy with these changes; blank optional values are removed so items stay small. */
    fun edited(title: String, values: Map<String, String>, urls: List<String>, notes: String, favorite: Boolean,
               customFields: List<CustomField>): ItemPayload {
        val map = fields.toMutableMap()
        fun put(key: String, value: String) { if (value.isBlank()) map.remove(key) else map[key] = JsonPrimitive(value) }
        map["title"] = JsonPrimitive(title.trim())
        values.forEach { (key, value) -> put(key, value) }
        put("notes", notes)
        map["favorite"] = JsonPrimitive(favorite)
        val cleanUrls = urls.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleanUrls.isEmpty()) map.remove("urls") else map["urls"] = JsonArray(cleanUrls.map(::JsonPrimitive))
        val cleanFields = customFields.filter { it.value.isNotBlank() || it.label.isNotBlank() }
        if (cleanFields.isEmpty()) map.remove("fields") else map["fields"] = JsonArray(cleanFields.map { it.raw })
        return ItemPayload(JsonObject(map))
    }

    fun withFavorite(favorite: Boolean) = ItemPayload(JsonObject(fields + ("favorite" to JsonPrimitive(favorite))))

    fun withAttachments(files: List<Attachment>) =
        ItemPayload(JsonObject(if (files.isEmpty()) fields - "attachments" else fields + ("attachments" to JsonArray(files.map { it.json() }))))

    companion object {
        const val APP_SCHEME = "androidapp://"

        fun new(type: ItemType) = ItemPayload(JsonObject(mapOf(
            "type" to JsonPrimitive(type.wire), "title" to JsonPrimitive(""), "favorite" to JsonPrimitive(false),
        )))

        fun host(url: String): String? = url.takeIf { it.isNotBlank() }?.let {
            runCatching { URI(if ("://" in it) it else "https://$it").host?.removePrefix("www.") }.getOrNull()
        }

        fun last4(number: String) = number.filter(Char::isDigit).takeIf { it.length >= 4 }?.let { "•••• ${it.takeLast(4)}" }

        /** "0x12ab…9f3c" for a long wallet address; short ones as they are. */
        fun shortAddress(address: String) = address.trim().let { if (it.length > 16) "${it.take(6)}…${it.takeLast(4)}" else it }

        fun cardBrand(number: String): String? {
            val d = number.filter(Char::isDigit)
            if (d.isEmpty()) return null
            return when {
                d.startsWith("4") -> "Visa"
                (d.take(2).toIntOrNull() ?: 0) in 51..55 || (d.take(4).toIntOrNull() ?: 0) in 2221..2720 -> "Mastercard"
                d.startsWith("34") || d.startsWith("37") -> "Amex"
                d.startsWith("60") || d.startsWith("65") || d.startsWith("81") || d.startsWith("82") || d.startsWith("508") -> "RuPay"
                d.startsWith("35") -> "JCB"
                d.startsWith("36") || d.startsWith("38") -> "Diners"
                else -> null
            }
        }

        /** Groups a card number in fours for display. */
        fun groupCardNumber(number: String) = number.filter(Char::isDigit).chunked(4).joinToString(" ")

        /** "SHA256:…" for an OpenSSH public key line, as `ssh-keygen -l` prints it. */
        fun sshFingerprint(publicKey: String): String? {
            val blob = publicKey.trim().split(Regex("\\s+")).getOrNull(1) ?: return null
            val bytes = runCatching { Base64.getDecoder().decode(blob) }.getOrNull() ?: return null
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            return "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(digest)
        }
    }
}
