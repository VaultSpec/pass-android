package com.vaultspec.pass.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import java.net.URI
import java.nio.ByteBuffer

// Environment items, .env files and secret references (spec/protocol.md §6, Environments).
// Mirrors Model/Environment.swift; checked against spec/env-vectors.json.

/** One `KEY=value` pair of an Environment item. Properties this version doesn't know are kept in [extra]. */
data class EnvVariable(val key: String, val value: String, val secret: Boolean, val extra: Map<String, JsonElement> = emptyMap()) {
    val json: JsonObject
        get() = JsonObject(extra + mapOf("key" to JsonPrimitive(key), "value" to JsonPrimitive(value), "secret" to JsonPrimitive(secret)))

    companion object {
        private val KEY = Regex("^[A-Za-z_][A-Za-z0-9_.-]*$")
        fun isValidKey(key: String) = KEY.matches(key)

        /** A new variable; whether it's hidden is guessed from its name and value unless given. */
        fun of(key: String, value: String, secret: Boolean? = null) = EnvVariable(key, value, secret ?: DotEnv.looksSecret(key, value))

        fun parse(o: JsonObject): EnvVariable? {
            val key = (o["key"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
            val value = (o["value"] as? JsonPrimitive)?.contentOrNull ?: ""
            val secret = (o["secret"] as? JsonPrimitive)?.booleanOrNull ?: true
            return EnvVariable(key, value, secret, o - setOf("key", "value", "secret"))
        }

        /** What's wrong with keys being edited, if anything: an invalid name or the same name twice. */
        fun keysProblem(keys: List<String>): String? {
            val named = keys.filter { it.isNotEmpty() }
            named.firstOrNull { !isValidKey(it) }?.let { return "“$it” isn't a valid name: letters, digits, _ . - and not starting with a digit." }
            val seen = mutableSetOf<String>()
            return named.firstOrNull { !seen.add(it) }?.let { "$it is there twice." }
        }
    }
}

/** An Environment item's variables, in order; later duplicates of a key are ignored. */
val ItemPayload.variables: List<EnvVariable>
    get() {
        val seen = mutableSetOf<String>()
        return (fields["variables"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonObject)?.let(EnvVariable::parse) }
            .filter { it.key.isNotEmpty() && seen.add(it.key) }
    }

/** A copy with these variables; empty keys and later duplicates are dropped. */
fun ItemPayload.withVariables(list: List<EnvVariable>): ItemPayload {
    val seen = mutableSetOf<String>()
    val clean = list.filter { it.key.isNotEmpty() && seen.add(it.key) }
    return ItemPayload(JsonObject(if (clean.isEmpty()) fields - "variables" else fields + ("variables" to JsonArray(clean.map { it.json }))))
}

// ─── .env files ──────────────────────────────────────────────────────────────

object DotEnv {
    data class Parsed(val variables: List<Pair<String, String>>, val invalidLines: List<Int>)

    private fun Char.blank() = this == ' ' || this == '\t'

    /** Reads a .env file (protocol §6, `.env` files). */
    fun parse(text: String): Parsed {
        val lines = text.split("\n").map { it.removeSuffix("\r") }
        val variables = mutableListOf<Pair<String, String>>()
        val invalid = mutableListOf<Int>()
        fun put(k: String, v: String) {
            val at = variables.indexOfFirst { it.first == k }
            if (at >= 0) variables[at] = k to v else variables += k to v
        }
        var index = 0
        while (index < lines.size) {
            val number = index + 1
            var line = lines[index].trimStart(' ', '\t')
            index++
            if (line.isEmpty() || line.startsWith("#")) continue
            if (line.startsWith("export ")) line = line.drop(7).trimStart(' ', '\t')
            val eq = line.indexOf('=')
            if (eq < 0) { invalid += number; continue }
            val key = line.substring(0, eq).trim(' ', '\t')
            if (!EnvVariable.isValidKey(key)) { invalid += number; continue }
            var rest = line.substring(eq + 1).trimStart(' ', '\t')
            val quote = rest.firstOrNull()
            if (quote != '"' && quote != '\'') { put(key, unquoted(rest)); continue }

            // A quoted value, which may continue on the following lines.
            rest = rest.drop(1)
            val value = StringBuilder()
            var closed = false
            var after = ""
            scan@ while (true) {
                var i = 0
                while (i < rest.length) {
                    val c = rest[i]
                    if (c == quote) { closed = true; after = rest.substring(i + 1); break@scan }
                    if (quote == '"' && c == '\\') {
                        if (i + 1 >= rest.length) { value.append('\\'); i++; continue }
                        when (val next = rest[i + 1]) {
                            'n' -> value.append('\n'); 'r' -> value.append('\r'); 't' -> value.append('\t')
                            '"' -> value.append('"'); '\\' -> value.append('\\'); '$' -> value.append('$')
                            else -> value.append('\\').append(next)
                        }
                        i += 2
                    } else {
                        value.append(c); i++
                    }
                }
                if (index >= lines.size) break
                value.append('\n')
                rest = lines[index]
                index++
            }
            val tail = after.trimStart(' ', '\t')
            if (closed && (tail.isEmpty() || tail.startsWith("#"))) {
                put(key, value.toString())
            } else {
                invalid += number
                if (!closed) break
            }
        }
        return Parsed(variables, invalid)
    }

    private fun unquoted(rest: String): String {
        var end = rest.length
        for (i in 1 until rest.length) if (rest[i] == '#' && rest[i - 1].blank()) { end = i; break }
        return rest.substring(0, end).trimEnd(' ', '\t')
    }

    private val PLAIN = Regex("^[A-Za-z0-9_./:@%+,=-]*$")

    fun quoted(value: String): String {
        if (PLAIN.matches(value)) return value
        val out = StringBuilder("\"")
        for (c in value) when (c) {
            '\\' -> out.append("\\\\"); '"' -> out.append("\\\""); '\n' -> out.append("\\n"); '\r' -> out.append("\\r")
            '$' -> out.append("\\$"); else -> out.append(c)
        }
        return out.append('"').toString()
    }

    /** Writes variables as a .env file that [parse] reads back unchanged. */
    fun write(variables: List<Pair<String, String>>, header: List<String> = emptyList()) =
        header.joinToString("") { "# $it\n" } + variables.joinToString("") { (k, v) -> "$k=${quoted(v)}\n" }

    /** Whether an imported variable should be hidden until revealed. */
    fun looksSecret(key: String, value: String): Boolean {
        val upper = key.uppercase()
        if (listOf("SECRET", "TOKEN", "PASSWORD", "PASS", "KEY", "PRIVATE", "CREDENTIAL", "AUTH", "DSN").any { it in upper }) return true
        if (upper.endsWith("_URL") || upper.endsWith("URI")) {
            val info = runCatching { URI(value).rawUserInfo }.getOrNull()
            if (info != null && info.substringAfter(':', "").isNotEmpty()) return true
        }
        return false
    }
}

// ─── Secret references ──────────────────────────────────────────────────────

/** `vs://<vault>/<item>/<field>` (protocol §6, Secret references). */
data class SecretReference(val vault: String, val item: String, val field: String) {
    enum class ParseError(val code: String) { NOT_A_REFERENCE("not_a_reference"), WRONG_SHAPE("wrong_shape"), BAD_ENCODING("bad_encoding") }
    class Invalid(val error: ParseError) : Exception(error.code)

    override fun toString() = SCHEME + listOf(vault, item, field).joinToString("/") { encode(it) }

    data class Vault(val id: String, val name: String)
    data class Entry(val id: String, val vaultId: String, val payload: ItemPayload)
    data class Resolved(val vaultId: String, val itemId: String, val fieldName: String, val value: String, val secret: Boolean)

    sealed class ResolveError(val code: String, message: String) : Exception(message) {
        class VaultNotFound(name: String) : ResolveError("vault_not_found", "No vault named “$name”.")
        class ItemNotFound(name: String) : ResolveError("item_not_found", "No item named “$name” in that vault.")
        class FieldNotFound(name: String) : ResolveError("field_not_found", "The item has no field “$name”.")
        class Ambiguous(what: String, name: String, val ids: List<String>) :
            ResolveError("ambiguous", "More than one $what is named “$name”. Use an ID instead: ${ids.joinToString(", ")}.")
    }

    /** Finds the value: IDs before names, names ignoring case; more than one match at a stage is an error. */
    fun resolve(vaults: List<Vault>, items: List<Entry>): Resolved {
        val v = pick(listOf(vaults.filter { it.id == vault }, vaults.filter { it.name.equals(vault, true) }), { it.id }, "vault", vault) {
            ResolveError.VaultNotFound(vault)
        }
        val inVault = items.filter { it.vaultId == v.id }
        val entry = pick(listOf(inVault.filter { it.id == item }, inVault.filter { it.payload.title.equals(item, true) }), { it.id }, "item", item) {
            ResolveError.ItemNotFound(item)
        }
        val p = entry.payload
        data class Candidate(val id: String, val name: String, val value: String, val secret: Boolean)
        val vars = p.variables.map { Candidate(it.key, it.key, it.value, it.secret) }
        val specs = p.type.fields + FieldSpec("notes", "Notes", FieldKind.TEXT)
        val builtIns = specs.mapNotNull { s -> p.text(s.key).takeIf { it.isNotEmpty() }?.let { s to Candidate(s.key, s.key, it, s.kind.secret) } }
        val custom = p.customFields.map { it to Candidate(it.id, it.label, it.value, it.kind.secret) }
        val found = pick(listOf(
            vars.filter { it.name == field },
            vars.filter { it.name.equals(field, true) },
            builtIns.filter { it.first.key == field }.map { it.second },
            builtIns.filter { it.first.label.equals(field, true) }.map { it.second },
            custom.filter { it.first.id == field }.map { it.second },
            custom.filter { it.first.label.equals(field, true) }.map { it.second },
        ), { it.id }, "field", field) { ResolveError.FieldNotFound(field) }
        return Resolved(v.id, entry.id, found.name, found.value, found.secret)
    }

    companion object {
        const val SCHEME = "vs://"

        fun isReference(text: String) = text.trim().lowercase().startsWith(SCHEME)

        /** Parses a reference; throws [Invalid] with the reason. */
        fun parse(text: String): SecretReference {
            val trimmed = text.trim()
            if (!trimmed.lowercase().startsWith(SCHEME)) throw Invalid(ParseError.NOT_A_REFERENCE)
            val parts = trimmed.substring(SCHEME.length).split("/")
            if (parts.size != 3 || parts.any { it.isEmpty() }) throw Invalid(ParseError.WRONG_SHAPE)
            val decoded = parts.map { part ->
                val value = decode(part)
                if (value.isNullOrEmpty()) throw Invalid(ParseError.BAD_ENCODING)
                value
            }
            return SecretReference(decoded[0], decoded[1], decoded[2])
        }

        // Percent-decodes strictly: null for a broken escape or bytes that aren't UTF-8 (URLDecoder would replace them).
        private fun decode(part: String): String? {
            val bytes = part.toByteArray(Charsets.UTF_8)
            val out = ByteBuffer.allocate(bytes.size)
            var i = 0
            while (i < bytes.size) {
                if (bytes[i] != '%'.code.toByte()) { out.put(bytes[i++]); continue }
                if (i + 2 >= bytes.size) return null
                val high = hex(bytes[i + 1]) ?: return null
                val low = hex(bytes[i + 2]) ?: return null
                out.put((high * 16 + low).toByte())
                i += 3
            }
            out.flip()
            return runCatching { Charsets.UTF_8.newDecoder().decode(out).toString() }.getOrNull()
        }

        private fun hex(b: Byte): Int? = when (val c = b.toInt().toChar()) {
            in '0'..'9' -> c - '0'
            in 'a'..'f' -> c - 'a' + 10
            in 'A'..'F' -> c - 'A' + 10
            else -> null
        }

        // Kept as typed: URL path characters and spaces; `%`, `/`, `?` and `#` (and anything else) are encoded.
        private const val KEEP = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789!$&'()*+,-.:;=@_~ "

        private fun encode(part: String) = buildString {
            var i = 0
            while (i < part.length) {
                val cp = part.codePointAt(i)
                val s = String(Character.toChars(cp))
                if (cp < 128 && s[0] in KEEP) append(s) else s.toByteArray(Charsets.UTF_8).forEach { append("%%%02X".format(it.toInt() and 0xFF)) }
                i += Character.charCount(cp)
            }
        }

        private fun <T> pick(stages: List<List<T>>, id: (T) -> String, what: String, name: String, missing: () -> ResolveError): T {
            for (stage in stages) {
                if (stage.isEmpty()) continue
                if (stage.size > 1) throw ResolveError.Ambiguous(what, name, stage.map(id))
                return stage[0]
            }
            throw missing()
        }
    }
}
