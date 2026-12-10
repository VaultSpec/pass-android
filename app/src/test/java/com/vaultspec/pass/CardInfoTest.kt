package com.vaultspec.pass

import com.vaultspec.pass.data.CardNetwork
import com.vaultspec.pass.data.IndianBank
import com.vaultspec.pass.data.ItemPayload
import com.vaultspec.pass.data.VaultSpecDomain
import com.vaultspec.pass.data.cardNetwork
import com.vaultspec.pass.data.indianBank
import com.vaultspec.pass.data.isVaultSpecItem
import com.vaultspec.pass.data.legacyCardTypeField
import com.vaultspec.pass.data.promotingLegacyCardType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Same cases as CardInfoTests.swift and the web app's cards.test.ts. */
class CardInfoTest {
    private fun parse(json: String) = ItemPayload(Json.parseToJsonElement(json).jsonObject)

    @Test fun networksFromPublishedTestNumbers() {
        val cases = listOf(
            "4111 1111 1111 1111" to CardNetwork.VISA, "4012888888881881" to CardNetwork.VISA,
            "5555555555554444" to CardNetwork.MASTERCARD, "5105105105105100" to CardNetwork.MASTERCARD,
            "2223003122003222" to CardNetwork.MASTERCARD, "2720999999999999" to CardNetwork.MASTERCARD,
            "6070-8100-0000-0006" to CardNetwork.RUPAY, "6521 5300 0000 0006" to CardNetwork.RUPAY,
            "8171 0000 0000 0004" to CardNetwork.RUPAY, "5085 0000 0000 0000" to CardNetwork.RUPAY,
            "378282246310005" to CardNetwork.AMEX, "371449635398431" to CardNetwork.AMEX,
            "6011111111111117" to CardNetwork.DISCOVER, "6445644564456445" to CardNetwork.DISCOVER,
            "6500000000000002" to CardNetwork.DISCOVER, "6221260000000000" to CardNetwork.DISCOVER,
            "30569309025904" to CardNetwork.DINERS, "38520000023237" to CardNetwork.DINERS, "36227206271667" to CardNetwork.DINERS,
            "3530111333300000" to CardNetwork.JCB, "3566002020360505" to CardNetwork.JCB,
        )
        cases.forEach { (number, network) -> assertEquals(number, network, CardNetwork.detect(number)) }
    }

    @Test fun unknownOrTooShortNumbersHaveNoNetwork() {
        assertNull(CardNetwork.detect(""))
        assertNull(CardNetwork.detect("abcd"))
        assertNull(CardNetwork.detect("9999 0000 0000 0000"))
        assertNull(CardNetwork.detect("1234"))
        assertEquals(CardNetwork.VISA, CardNetwork.detect("4"))
        assertNull(CardNetwork.detect("5"))
    }

    @Test fun namesMatchStoredCardTypes() {
        assertEquals(CardNetwork.VISA, CardNetwork.named("Visa"))
        assertEquals(CardNetwork.VISA, CardNetwork.named("  VISA  "))
        assertEquals(CardNetwork.MASTERCARD, CardNetwork.named("MasterCard"))
        assertEquals(CardNetwork.RUPAY, CardNetwork.named("Rupay"))
        assertEquals(CardNetwork.AMEX, CardNetwork.named("American Express"))
        assertEquals(CardNetwork.AMEX, CardNetwork.named("amex"))
        assertEquals(CardNetwork.DINERS, CardNetwork.named("Diners Club"))
        assertEquals(CardNetwork.DISCOVER, CardNetwork.named("Discover"))
        assertEquals(CardNetwork.JCB, CardNetwork.named("JCB"))
        assertNull(CardNetwork.named("Debit"))
        assertNull(CardNetwork.named(""))
    }

    @Test fun storedCardTypeOverridesTheNumber() {
        val card = parse("""{"type":"card","title":"Co-branded","number":"6070810000000006","card_type":"Visa"}""")
        assertEquals(CardNetwork.VISA, card.cardNetwork)
        assertEquals("Visa •••• 0006", card.subtitle)
        assertEquals(CardNetwork.RUPAY, parse("""{"type":"card","title":"Detected","number":"6070810000000006"}""").cardNetwork)
        assertEquals(CardNetwork.VISA, parse("""{"type":"card","title":"Other","number":"4111111111111111","card_type":"Maestro"}""").cardNetwork)
    }

    @Test fun importedTypeFieldBecomesTheCardType() {
        val card = parse("""{"type":"card","title":"Debit Card","number":"5555555555554444",
            "fields":[{"id":"t","label":"type","kind":"text","value":"Visa"},{"id":"z","label":"ZIP","kind":"text","value":"560001"}]}""")
        assertEquals("t", card.legacyCardTypeField?.id)
        assertEquals(CardNetwork.VISA, card.cardNetwork)
        val shown = card.promotingLegacyCardType()
        assertEquals("Visa", shown.text("card_type"))
        assertEquals(listOf("z"), shown.customFields.map { it.id })
        assertEquals(2, card.customFields.size)
    }

    @Test fun aTypeFieldThatIsNotANetworkStays() {
        val card = parse("""{"type":"card","title":"Card","fields":[{"id":"t","label":"Type","kind":"text","value":"Debit"}]}""")
        assertNull(card.legacyCardTypeField)
        assertSame(card, card.promotingLegacyCardType())
        val brand = parse("""{"type":"card","title":"Card","fields":[{"id":"b","label":"Brand","kind":"text","value":"Maestro"}]}""")
        val promoted = brand.promotingLegacyCardType()
        assertEquals("Maestro", promoted.text("card_type"))
        assertFalse(promoted.fields.containsKey("fields"))
        val login = parse("""{"type":"login","title":"Site","fields":[{"id":"t","label":"type","kind":"text","value":"Visa"}]}""")
        assertNull(login.legacyCardTypeField)
    }

    @Test fun bankNamesAndAliases() {
        assertEquals(IndianBank.SBI, IndianBank.named("State Bank of India"))
        assertEquals(IndianBank.SBI, IndianBank.named("SBI"))
        assertEquals(IndianBank.HDFC, IndianBank.named("hdfc bank"))
        assertEquals(IndianBank.ICICI, IndianBank.named("ICICI"))
        assertEquals(IndianBank.KOTAK, IndianBank.named("Kotak Mahindra Bank"))
        assertEquals(IndianBank.IDFC_FIRST, IndianBank.named("IDFC FIRST Bank"))
        assertEquals(IndianBank.BANK_OF_BARODA, IndianBank.named("Bank of Baroda"))
        assertEquals(IndianBank.YES, IndianBank.named("Yes Bank"))
        assertNull(IndianBank.named("Chase"))
    }

    @Test fun titlesMentioningABank() {
        assertEquals(IndianBank.HDFC, IndianBank.mentioned("HDFC Millennia"))
        assertEquals(IndianBank.SBI, IndianBank.mentioned("SBI SimplyCLICK"))
        assertEquals(IndianBank.AXIS, IndianBank.mentioned("Axis Ace"))
        assertEquals(IndianBank.YES, IndianBank.mentioned("Yes Bank"))
        assertNull(IndianBank.mentioned("Yes, the travel card"))
        assertNull(IndianBank.mentioned("Union Square rewards"))
        assertNull(IndianBank.mentioned("Debit Card"))
    }

    @Test fun bankNameBeatsTheTitle() {
        assertEquals(IndianBank.AXIS, parse("""{"type":"card","title":"HDFC Millennia","bank_name":"Axis Bank"}""").indianBank)
        assertEquals(IndianBank.UNION, parse("""{"type":"bank_account","title":"Salary account","bank_name":"Union Bank of India"}""").indianBank)
        assertNull(parse("""{"type":"login","title":"HDFC NetBanking"}""").indianBank)
    }

    @Test fun vaultSpecSites() {
        listOf("vaultspec.me", "https://vaultspec.me", "https://pass.vaultspec.me/login", "vaultspec.in", "www.vaultspec.in",
               "https://accounts.vaultspec.me/", "VAULTSPEC.ME", "vaultspec.com", "app.vaultspec.co.in", "vaultspec.dev:8443")
            .forEach { assertTrue(it, VaultSpecDomain.matches(it)) }
    }

    @Test fun otherSites() {
        listOf("", "vaultspec", "notvaultspec.me", "vaultspec-phish.me", "vaultspec.me.evil.com", "vaultspec.evil.com",
               "https://evil.com/vaultspec.me", "https://evil.com?u=vaultspec.me", "vaultspec.m3", "vault-spec.me", "github.com")
            .forEach { assertFalse(it, VaultSpecDomain.matches(it)) }
    }

    @Test fun itemsWithAVaultSpecWebsite() {
        assertTrue(parse("""{"type":"login","title":"VaultSpec","urls":["https://github.com","https://pass.vaultspec.me"]}""").isVaultSpecItem)
        assertFalse(parse("""{"type":"login","title":"VaultSpec","urls":["https://github.com"]}""").isVaultSpecItem)
    }
}
