package com.vaultspec.pass.ui

import android.content.Context
import java.security.SecureRandom

/** Memorable usernames like NeonFalcon42 or silent_quantum_otter, from the system CSPRNG. Same words and shape as the web app. */
data class UsernameGenerator(val words: Int = 2, val separator: String = "", val capitalize: Boolean = true, val digits: Boolean = true) {
    fun generate(): String {
        val random = SecureRandom()
        fun pick(list: List<String>) = list[random.nextInt(list.size)]
        while (true) {
            val picked = if (words == 3) listOf(pick(ADJECTIVES), pick(ADJECTIVES), pick(NOUNS)) else listOf(pick(ADJECTIVES), pick(NOUNS))
            if (picked.toSet().size != picked.size) continue
            val name = StringBuilder(picked.joinToString(separator) { w -> if (capitalize) w.replaceFirstChar { it.uppercaseChar() } else w })
            if (digits) {
                if (separator.isNotEmpty() && !capitalize) name.append(separator)
                name.append(if (words == 3) 10 + random.nextInt(90) else 100 + random.nextInt(900))
            }
            return name.toString()
        }
    }

    companion object {
        val separators = listOf("" to "None", "_" to "_", "." to ".", "-" to "-")

        val ADJECTIVES = listOf(
            "amber", "arctic", "astral", "atomic", "azure", "blazing", "bold", "brave", "brisk", "cobalt", "cosmic", "crimson", "crystal", "cyber",
            "dapper", "daring", "dusky", "electric", "ember", "epic", "feral", "fierce", "frosty", "fuzzy", "galactic", "gilded", "glitchy", "golden",
            "hidden", "hyper", "icy", "indigo", "iron", "jade", "jolly", "kinetic", "lucky", "lunar", "magnetic", "mellow", "midnight", "mighty",
            "mystic", "neon", "nimble", "noble", "nova", "obsidian", "orbital", "pixel", "plasma", "polar", "prism", "quantum", "quiet", "radiant",
            "rapid", "retro", "rogue", "royal", "rusty", "savage", "scarlet", "shadow", "silent", "silver", "sly", "solar", "sonic", "spicy",
            "stellar", "stormy", "swift", "teal", "thunder", "turbo", "twilight", "ultra", "velvet", "vivid", "wild", "wired", "witty", "zen", "zesty",
        )
        val NOUNS = listOf(
            "alpaca", "anchor", "arrow", "badger", "beacon", "bison", "blade", "bolt", "cactus", "cipher", "comet", "condor", "coyote", "cobra",
            "dragon", "drift", "echo", "falcon", "ferret", "fox", "galaxy", "gecko", "ghost", "glacier", "griffin", "harbor", "hawk", "heron",
            "jaguar", "jet", "koala", "kraken", "lynx", "mango", "meteor", "monk", "moose", "nebula", "ninja", "nomad", "octopus", "orbit", "otter",
            "owl", "panda", "panther", "parrot", "phoenix", "pilot", "pixel", "puma", "quasar", "raccoon", "ranger", "raven", "rocket", "ronin",
            "sage", "samurai", "shark", "sparrow", "specter", "sphinx", "squid", "storm", "tiger", "titan", "toucan", "vertex", "viper", "voyager",
            "walrus", "wizard", "wolf", "yeti", "zebra", "zephyr",
        )
    }
}

/** Random numeric PINs that skip the ones people guess first. */
object PinGenerator {
    val lengths = 3..16

    private val common = setOf(
        "1212", "1004", "2000", "6969", "1122", "1313", "2001", "1010", "2580", "0852", "1379", "9731", "5683",
        "121212", "112233", "123123", "159753", "147258", "258369", "102030", "696969", "131313", "252525", "520520", "789456", "000007",
    )

    /** True for repeats (0000), runs (1234, 9876, 8901), repeated halves (4545), common PINs and 4-digit years. */
    fun isWeak(pin: String): Boolean {
        if (pin.isEmpty() || !pin.all { it in '0'..'9' }) return true
        val d = pin.map { it - '0' }
        if (d.toSet().size <= maxOf(1, pin.length / 3)) return true
        val steps = d.zipWithNext { a, b -> (b - a + 10) % 10 }
        if (steps.all { it == 1 } || steps.all { it == 9 }) return true
        if (pin in common) return true
        if (pin.length % 2 == 0 && pin.substring(0, pin.length / 2) == pin.substring(pin.length / 2)) return true
        if (pin.length == 4 && (pin.startsWith("19") || pin.startsWith("20"))) return true
        return false
    }

    fun generate(length: Int): String {
        val n = length.coerceIn(lengths)
        val random = SecureRandom()
        while (true) {
            val pin = buildString { repeat(n) { append('0' + random.nextInt(10)) } }
            if (n < 4 || !isWeak(pin)) return pin
        }
    }
}

enum class GeneratorMode(val label: String) { PASSWORD("Password"), USERNAME("Username"), PIN("PIN") }

/** The generator's last mode and options, kept on this device and shared with the item editor's buttons. */
class GeneratorPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("vaultspec-pass-generator", Context.MODE_PRIVATE)

    var mode: GeneratorMode
        get() = runCatching { GeneratorMode.valueOf(prefs.getString("mode", null) ?: "") }.getOrDefault(GeneratorMode.PASSWORD)
        set(value) = prefs.edit().putString("mode", value.name).apply()

    var password: PasswordGenerator
        get() = PasswordGenerator(
            length = prefs.getInt("password.length", 20).coerceIn(PasswordGenerator.passwordLengths),
            uppercase = prefs.getBoolean("password.uppercase", true), digits = prefs.getBoolean("password.digits", true),
            symbols = prefs.getBoolean("password.symbols", true), avoidAmbiguous = prefs.getBoolean("password.avoidAmbiguous", true),
        )
        set(g) = prefs.edit().putInt("password.length", g.length).putBoolean("password.uppercase", g.uppercase)
            .putBoolean("password.digits", g.digits).putBoolean("password.symbols", g.symbols)
            .putBoolean("password.avoidAmbiguous", g.avoidAmbiguous).apply()

    var username: UsernameGenerator
        get() = UsernameGenerator(
            words = if (prefs.getInt("username.words", 2) == 3) 3 else 2,
            separator = prefs.getString("username.separator", "")?.takeIf { s -> UsernameGenerator.separators.any { it.first == s } } ?: "",
            capitalize = prefs.getBoolean("username.capitalize", true), digits = prefs.getBoolean("username.digits", true),
        )
        set(g) = prefs.edit().putInt("username.words", g.words).putString("username.separator", g.separator)
            .putBoolean("username.capitalize", g.capitalize).putBoolean("username.digits", g.digits).apply()

    var pinLength: Int
        get() = prefs.getInt("pin.length", 6).takeIf { it in PinGenerator.lengths } ?: 6
        set(value) = prefs.edit().putInt("pin.length", value.coerceIn(PinGenerator.lengths)).apply()
}
