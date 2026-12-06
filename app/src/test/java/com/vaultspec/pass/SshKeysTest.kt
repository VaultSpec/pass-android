package com.vaultspec.pass

import com.vaultspec.pass.crypto.SshKeys
import com.vaultspec.pass.crypto.VSP
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.math.BigInteger

/** Checks SshKeys against spec/ssh-vectors.json (from the backend's reference, cross-checked with ssh-keygen). */
class SshKeysTest {
    private val spec = File(System.getProperty("user.dir")).resolve("../spec").canonicalFile
    private val vectors by lazy { Json.parseToJsonElement(spec.resolve("ssh-vectors.json").readText()).jsonObject }

    private fun JsonObject.str(key: String) = getValue(key).jsonPrimitive.content
    private fun JsonObject.strOrNull(key: String) = get(key)?.jsonPrimitive?.contentOrNull
    private fun JsonObject.checkint() = getValue("checkint").jsonPrimitive.long.toInt()
    private fun JsonObject.big(key: String) = BigInteger(str(key), 16)

    @Test fun writesEd25519LikeTheReference() {
        val v = vectors.getValue("generate").jsonArray[0].jsonObject
        val pair = SshKeys.ed25519(VSP.unhex(v.str("seed")), v.str("comment"), v.checkint())
        assertEquals(v.str("private_key"), pair.privateKey)
        assertEquals(v.str("public_key"), pair.publicKey)
        assertEquals(v.str("fingerprint"), pair.fingerprint)
        assertEquals("ssh-ed25519", pair.keyType)
    }

    @Test fun writesRsaLikeTheReference() {
        val v = vectors.getValue("generate").jsonArray[1].jsonObject
        val pair = SshKeys.rsa(v.big("n"), v.big("e"), v.big("d"), v.big("p"), v.big("q"), v.big("iqmp"), v.str("comment"), v.checkint())
        assertEquals(v.str("private_key"), pair.privateKey)
        assertEquals(v.str("public_key"), pair.publicKey)
        assertEquals(v.str("fingerprint"), pair.fingerprint)
    }

    @Test fun writesEcdsaLikeTheReference() {
        val v = vectors.getValue("generate").jsonArray.map { it.jsonObject }.first { it.str("key_type") == "ecdsa-sha2-nistp256" }
        val pair = SshKeys.ecdsaP256(v.big("scalar"), v.str("comment"), v.checkint())
        assertEquals(v.str("private_key"), pair.privateKey)
        assertEquals(v.str("public_key"), pair.publicKey)
        assertEquals(v.str("fingerprint"), pair.fingerprint)
        assertEquals("ecdsa-sha2-nistp256", pair.keyType)
    }

    @Test fun readsEveryFormat() {
        for (v in vectors.getValue("parse").jsonArray.map { it.jsonObject }) {
            val name = v.str("name")
            val parsed = SshKeys.parse(v.str("private_key"))
            assertEquals(name, v.strOrNull("key_type"), parsed.keyType)
            assertEquals(name, v.getValue("bits").jsonPrimitive.intOrNull, parsed.bits)
            assertEquals(name, v.getValue("encrypted").jsonPrimitive.booleanOrNull, parsed.encrypted)
            assertEquals(name, v.strOrNull("public_key"), parsed.publicKey)
            v.strOrNull("public_key")?.let {
                assertEquals(name, true, SshKeys.matches(parsed, it))
                assertEquals(name, v.strOrNull("fingerprint"), SshKeys.fingerprint(it))
            }
        }
    }

    @Test fun rejectsDamagedKeys() {
        for (text in vectors.getValue("invalid").jsonArray.map { it.jsonPrimitive.content }) {
            assertThrows(text.take(40), SshKeys.InvalidKey::class.java) { SshKeys.parse(text) }
        }
    }

    @Test fun spotsAPublicKeyFromAnotherKey() {
        val m = vectors.getValue("mismatch").jsonObject
        assertEquals(false, SshKeys.matches(SshKeys.parse(m.str("private_key")), m.str("public_key")))
    }

    @Test fun restoresLineBreaksOfFlattenedKeys() {
        val cases = vectors.getValue("normalize").jsonArray.map { it.jsonObject }
        assertEquals(3, cases.size)
        for (v in cases) {
            assertEquals(v.str("output"), SshKeys.normalize(v.str("input")))
            assertEquals(v.str("output"), SshKeys.normalize(v.str("output")))
            assertEquals(SshKeys.parse(v.str("output")), SshKeys.parse(v.str("input")))
        }
    }

    @Test fun generatedKeysReadBack() {
        for (algorithm in SshKeys.Algorithm.entries) {
            val pair = SshKeys.generate(algorithm, "test@vaultspec")
            val parsed = SshKeys.parse(pair.privateKey)
            assertFalse(parsed.encrypted)
            assertEquals(pair.publicKey, parsed.publicKey)
            assertTrue(SshKeys.matches(parsed, pair.publicKey) == true)
            assertEquals(algorithm.label, SshKeys.describe(pair.publicKey))
        }
        assertNull(SshKeys.fingerprint("not a key"))
    }
}
