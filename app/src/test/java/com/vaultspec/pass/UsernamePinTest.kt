package com.vaultspec.pass

import com.vaultspec.pass.ui.PinGenerator
import com.vaultspec.pass.ui.UsernameGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UsernamePinTest {
    @Test fun weakPins() {
        for (pin in listOf("0000", "1111", "1234", "4321", "9012", "8765", "1212", "4545", "2580", "1999", "2024", "123456", "654321",
                           "112233", "123123", "000000", "121212", "11112222", "abcd", "")) {
            assertTrue("$pin should be weak", PinGenerator.isWeak(pin))
        }
        for (pin in listOf("3816", "7294", "5071", "830462", "4719", "295841", "60183927")) {
            assertFalse("$pin should be fine", PinGenerator.isWeak(pin))
        }
    }

    @Test fun pinsHaveTheLengthAndAreNeverWeak() {
        for (length in listOf(4, 6, 9, 16)) repeat(200) {
            val pin = PinGenerator.generate(length)
            assertEquals(length, pin.length)
            assertTrue(pin.all { it in '0'..'9' })
            assertFalse(pin, PinGenerator.isWeak(pin))
        }
        assertEquals(3, PinGenerator.generate(1).length)
        assertEquals(16, PinGenerator.generate(40).length)
    }

    @Test fun usernameShapes() {
        val adj = UsernameGenerator.ADJECTIVES.joinToString("|")
        val noun = UsernameGenerator.NOUNS.joinToString("|")
        val capAdj = UsernameGenerator.ADJECTIVES.joinToString("|") { w -> w.replaceFirstChar { it.uppercaseChar() } }
        val capNoun = UsernameGenerator.NOUNS.joinToString("|") { w -> w.replaceFirstChar { it.uppercaseChar() } }
        fun check(g: UsernameGenerator, pattern: String) {
            val regex = Regex(pattern)
            repeat(200) { val name = g.generate(); assertTrue("$name doesn't match $pattern", regex.matches(name)) }
        }
        check(UsernameGenerator(), "(?:$capAdj)(?:$capNoun)[1-9][0-9]{2}")
        check(UsernameGenerator(3, "_", capitalize = false, digits = false), "(?:$adj)_(?:$adj)_(?:$noun)")
        check(UsernameGenerator(2, ".", capitalize = false, digits = true), "(?:$adj)\\.(?:$noun)\\.[1-9][0-9]{2}")
        check(UsernameGenerator(3, "-", capitalize = true, digits = true), "(?:$capAdj)-(?:$capAdj)-(?:$capNoun)[1-9][0-9]")
    }

    @Test fun usernameWordsDontRepeat() {
        val g = UsernameGenerator(3, "-", capitalize = false, digits = false)
        repeat(300) { val parts = g.generate().split("-"); assertEquals(parts.size, parts.toSet().size) }
    }
}
