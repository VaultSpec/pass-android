package com.vaultspec.pass

import com.vaultspec.pass.crypto.VSP
import com.vaultspec.pass.crypto.WebAuthn
import com.vaultspec.pass.data.ItemPayload
import com.vaultspec.pass.data.ItemType
import com.vaultspec.pass.data.OneTimeCode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Passkey bytes against `passkeys` in spec/test-vectors.json. */
class WebAuthnTest {
    private val vectors = Json.parseToJsonElement(
        File(System.getProperty("user.dir")).resolve("../spec/test-vectors.json").canonicalFile.readText()
    ).jsonObject.getValue("passkeys").jsonObject

    private fun JsonObject.s(k: String) = getValue(k).jsonPrimitive.content

    @Test fun aaguid() = assertEquals(vectors.s("aaguid"), VSP.hex(WebAuthn.AAGUID))

    @Test fun cbor() {
        for (c in vectors.getValue("cbor").jsonArray.map { it.jsonObject }) {
            val value = toKotlin(c.getValue("value"))
            assertEquals(c.s("cbor"), VSP.hex(WebAuthn.cbor(value)))
        }
    }

    private fun toKotlin(e: kotlinx.serialization.json.JsonElement): Any = when (e) {
        is JsonPrimitive -> if (e.isString) e.content else e.content.toLong()
        is JsonObject -> e.mapValues { toKotlin(it.value) }
        else -> e.jsonArray.map { toKotlin(it) }
    }

    @Test fun passkeyVectors() {
        val list = vectors.getValue("vectors").jsonArray.map { it.jsonObject }
        assertEquals(2, list.size)
        for (v in list) {
            val key = VSP.unb64(v.s("private_key"))
            val cred = VSP.unb64(v.s("credential_id"))
            val rp = v.s("rp_id")
            val (x, y) = WebAuthn.publicXY(key)
            assertEquals(v.s("public_x"), VSP.hex(x))
            assertEquals(v.s("public_y"), VSP.hex(y))
            assertEquals(v.s("cose_public_key"), VSP.hex(WebAuthn.cosePublicKey(key)))
            assertEquals(v.s("spki_public_key"), VSP.hex(WebAuthn.spkiPublicKey(key)))
            val reg = WebAuthn.registrationAuthData(rp, cred, key)
            assertEquals(v.s("registration_auth_data"), VSP.hex(reg))
            assertEquals(v.s("attestation_object"), VSP.hex(WebAuthn.attestationObject(reg)))
            val assertion = WebAuthn.assertionAuthData(rp)
            assertEquals(v.s("assertion_auth_data"), VSP.hex(assertion))
            val cdh = VSP.unhex(v.s("client_data_hash"))
            assertTrue(WebAuthn.verify(x, y, assertion, cdh, VSP.unhex(v.s("signature"))))
            val mine = WebAuthn.sign(key, assertion, cdh)
            assertTrue(WebAuthn.verify(x, y, assertion, cdh, mine))
            assertFalse(WebAuthn.verify(x, y, assertion, ByteArray(32), mine))
        }
    }

    @Test fun newKeysWork() {
        val key = WebAuthn.newPrivateKey()
        val (x, y) = WebAuthn.publicXY(key)
        val data = WebAuthn.assertionAuthData("example.com")
        assertTrue(WebAuthn.verify(x, y, data, ByteArray(32), WebAuthn.sign(key, data, ByteArray(32))))
    }

    @Test fun requestJson() {
        val c = WebAuthn.parseCreation("""{"rp":{"id":"example.com","name":"Example"},"user":{"id":"dXNlcg","name":"alex","displayName":"Alex"},
            "challenge":"abc","pubKeyCredParams":[{"type":"public-key","alg":-8},{"type":"public-key","alg":-7}],
            "excludeCredentials":[{"type":"public-key","id":"AAEC"}]}""")
        assertEquals("example.com", c.rpId)
        assertEquals("user", String(c.userId))
        assertTrue(c.supportsEs256)
        assertEquals(listOf("AAEC"), c.excluded)
        assertFalse(WebAuthn.parseCreation("""{"rp":{"id":"x"},"user":{"id":"AA"},"challenge":"c","pubKeyCredParams":[{"alg":-257}]}""").supportsEs256)
        val r = WebAuthn.parseRequest("""{"rpId":"example.com","challenge":"xyz","allowCredentials":[{"type":"public-key","id":"AQID"}]}""")
        assertEquals(listOf("AQID"), r.allowed)
    }

    @Test fun oneTimeCodeHelpers() {
        assertNotNull(OneTimeCode.problem("otpauth://hotp/x?secret=JBSWY3DPEHPK3PXP"))
        assertNotNull(OneTimeCode.problem("otpauth-migration://offline?data=x"))
        assertNull(OneTimeCode.problem("JBSW Y3DP EHPK 3PXP"))
        assertEquals("ACME Co" to "alex@acme.com", OneTimeCode.label("otpauth://totp/ACME%20Co:alex@acme.com?secret=JBSWY3DPEHPK3PXP&issuer=ACME%20Co"))
        val p = ItemPayload.new(ItemType.ONE_TIME_CODE).edited("", mapOf("issuer" to "GitHub", "totp" to "JBSWY3DPEHPK3PXP"),
            emptyList(), "", false, emptyList())
        assertEquals("GitHub", p.displayTitle)
        assertEquals(1, p.oneTimeCodes.size)
    }
}
