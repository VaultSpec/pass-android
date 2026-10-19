package com.vaultspec.pass

import com.vaultspec.pass.data.CustomField
import com.vaultspec.pass.data.FieldKind
import com.vaultspec.pass.data.ItemPayload
import com.vaultspec.pass.data.ItemType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ItemPayloadTest {
    private fun parse(json: String) = ItemPayload(Json.parseToJsonElement(json).jsonObject)

    @Test fun unknownTypesAndFieldsSurviveAnEdit() {
        val item = parse("""{"type":"boarding_pass","title":"Flight","number":"X123","future":{"a":1},
            "fields":[{"id":"f1","label":"Issued","kind":"hologram","value":"2020","extra":true}]}""")
        assertEquals(ItemType.OTHER, item.type)
        val edited = item.edited("Flight", emptyMap(), emptyList(), "note", false, item.customFields)
        assertEquals("boarding_pass", edited.text("type"))
        assertEquals("X123", edited.text("number"))
        assertEquals(item.fields["future"], edited.fields["future"])
        val field = edited.fields["fields"]!!.jsonArray[0].jsonObject
        assertEquals("hologram", field["kind"]!!.jsonPrimitive.content)
        assertEquals("true", field["extra"]!!.jsonPrimitive.content)
    }

    @Test fun builtInAndCustomFieldsRoundTrip() {
        val new = ItemPayload.new(ItemType.API_CREDENTIAL)
        val token = CustomField.new(FieldKind.CONCEALED).with(label = "Refresh token", value = "r-123")
        val empty = CustomField.new(FieldKind.TEXT).with(label = "", value = "")
        val saved = new.edited("Stripe", mapOf("credential" to "sk_live_1", "hostname" to "api.stripe.com", "username" to ""),
                               emptyList(), "", true, listOf(token, empty))
        assertEquals("api_credential", saved.text("type"))
        assertEquals("sk_live_1", saved.text("credential"))
        assertFalse("blank values are dropped", "username" in saved.fields)
        assertFalse("notes" in saved.fields)
        assertEquals(listOf("Refresh token"), saved.customFields.map { it.label })
        assertEquals(FieldKind.CONCEALED, saved.customFields.single().kind)
        assertTrue(saved.favorite)
        assertEquals("api.stripe.com", saved.subtitle)
    }

    @Test fun searchSkipsSecrets() {
        val item = parse("""{"type":"login","title":"GitHub","username":"alex","password":"hunter2",
            "fields":[{"id":"1","label":"Recovery","kind":"concealed","value":"secret-code"},{"id":"2","label":"Team","kind":"text","value":"Platform"}]}""")
        assertTrue(item.matches("git"))
        assertTrue(item.matches("ALEX"))
        assertTrue(item.matches("platform"))
        assertFalse(item.matches("hunter2"))
        assertFalse(item.matches("secret-code"))
    }

    @Test fun cardsShowBrandAndLastFour() {
        val card = parse("""{"type":"card","title":"Travel","number":"4111 1111 1111 1234"}""")
        assertEquals("Visa •••• 1234", card.subtitle)
        assertEquals("Mastercard", ItemPayload.cardBrand("5500000000000004"))
        assertEquals("Amex", ItemPayload.cardBrand("378282246310005"))
        assertNull(ItemPayload.cardBrand(""))
        assertEquals("4111 1111 1111 1234", ItemPayload.groupCardNumber("4111111111111234"))
    }

    @Test fun sshFingerprintMatchesSshKeygen() {
        // ssh-keygen -l: SHA-256 of the decoded key blob, base64 without padding
        val key = "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIOMqqnkVzrm0SdG6UOoqKLsabgH5C9okWi0dh2l9GKJl alex@example"
        val blob = java.util.Base64.getDecoder().decode(key.split(" ")[1])
        val expected = "SHA256:" + java.util.Base64.getEncoder().withoutPadding()
            .encodeToString(java.security.MessageDigest.getInstance("SHA-256").digest(blob))
        assertEquals(expected, ItemPayload.sshFingerprint(key))
        assertNull(ItemPayload.sshFingerprint("not a key"))
    }

    @Test fun sectionsRoundTripInOrder() {
        val plain = CustomField.new(FieldKind.TEXT).with(label = "Team", value = "Platform")
        val renewal = CustomField.new(FieldKind.MONTH_YEAR, section = "Billing").with(label = "Renewal", value = "2027-03")
        val seat = CustomField.new(FieldKind.TEXT, section = "Billing").with(label = "Seats", value = "12")
        val admin = CustomField.new(FieldKind.EMAIL, section = " Admin ").with(label = "Owner", value = "ops@example.com")
        val saved = ItemPayload.new(ItemType.SOFTWARE_LICENSE).edited("Figma", emptyMap(), emptyList(), "", false, listOf(renewal, plain, admin, seat))
        val reread = ItemPayload(Json.parseToJsonElement(saved.fields.toString()).jsonObject)
        assertEquals(listOf("", "Billing", "Admin"), reread.customSections.map { it.first })
        assertEquals(listOf("Renewal", "Seats"), reread.customSections[1].second.map { it.label })
        assertEquals(FieldKind.MONTH_YEAR, reread.customFields.first().kind)
        assertEquals("2027-03", reread.customFields.first().value)
        assertTrue(reread.matches("billing"))
        val unsectioned = reread.customFields.first().with(section = "")
        assertFalse("section" in unsectioned.raw)
    }

    @Test fun itemsWithoutSectionsHaveOneGroup() {
        val item = parse("""{"type":"login","title":"GitHub","fields":[{"id":"1","label":"Team","kind":"text","value":"a"}]}""")
        assertEquals(listOf(""), item.customSections.map { it.first })
        assertTrue(parse("""{"type":"note","title":"x"}""").customSections.isEmpty())
    }

    @Test fun newTypesHaveSubtitlesAndQuickCopy() {
        val wallet = parse("""{"type":"crypto_wallet","title":"Cold","network":"Ethereum","address":"0x1234567890abcdef1234567890abcdef12345678","recovery_phrase":"abandon …"}""")
        assertEquals(ItemType.CRYPTO_WALLET, wallet.type)
        assertEquals("Ethereum · 0x1234…5678", wallet.subtitle)
        assertEquals("recovery_phrase", wallet.primarySecret?.first?.key)
        assertEquals("Ada Lovelace · British", parse("""{"type":"passport","full_name":"Ada Lovelace","nationality":"British"}""").subtitle)
        assertEquals("ada@example.com", parse("""{"type":"email_account","email":"ada@example.com"}""").subtitle)
        assertEquals("Gym · M-42", parse("""{"type":"membership","organization":"Gym","member_id":"M-42"}""").subtitle)
        val login = parse("""{"type":"login","title":"x","password":"p","fields":[{"id":"1","label":"2FA","kind":"totp","value":"JBSWY3DPEHPK3PXP"}]}""")
        assertEquals("JBSWY3DPEHPK3PXP", login.oneTimeSetup)
        assertEquals("password", login.primarySecret?.first?.key)
    }

    @Test fun legacyItemsStillRead() {
        val login = parse("""{"type":"login","title":"","urls":["https://www.example.com/login"],"favorite":false}""")
        assertEquals(ItemType.LOGIN, login.type)
        assertEquals("example.com", login.displayTitle)
        val note = parse("""{"type":"note","title":"Wi-Fi","notes":"door code 1234"}""")
        assertEquals("door code 1234", note.subtitle)
        assertEquals(JsonObject(emptyMap()), parse("{}").fields)
    }
}
