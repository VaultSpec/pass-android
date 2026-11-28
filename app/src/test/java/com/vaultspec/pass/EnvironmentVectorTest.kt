package com.vaultspec.pass

import com.vaultspec.pass.data.DotEnv
import com.vaultspec.pass.data.EnvVariable
import com.vaultspec.pass.data.ItemPayload
import com.vaultspec.pass.data.ItemType
import com.vaultspec.pass.data.SecretReference
import com.vaultspec.pass.data.variables
import com.vaultspec.pass.data.withVariables
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/** Environment items, .env files and references against spec/env-vectors.json (written from the spec). */
class EnvironmentVectorTest {
    private val vectors = Json.parseToJsonElement(
        File(System.getProperty("user.dir")).resolve("../spec/env-vectors.json").canonicalFile.readText()
    ).jsonObject

    private fun JsonElement.str() = jsonPrimitive.content
    private fun pairs(e: JsonElement?) = e!!.jsonArray.map { it.jsonArray[0].str() to it.jsonArray[1].str() }

    @Test fun parsesDotEnv() {
        for (v in vectors.getValue("dotenv_parse").jsonArray.map { it.jsonObject }) {
            val name = v.getValue("name").str()
            val parsed = DotEnv.parse(v.getValue("input").str())
            assertEquals(name, pairs(v["variables"]), parsed.variables)
            assertEquals(name, v.getValue("invalid_lines").jsonArray.map { it.jsonPrimitive.int }, parsed.invalidLines)
        }
    }

    @Test fun writesDotEnvThatReadsBack() {
        for (v in vectors.getValue("dotenv_write").jsonArray.map { it.jsonObject }) {
            val variables = pairs(v["variables"])
            val text = DotEnv.write(variables)
            assertEquals(v.getValue("output").str(), text)
            assertEquals(DotEnv.Parsed(variables, emptyList()), DotEnv.parse(text))
        }
    }

    @Test fun guessesWhichValuesAreSecret() {
        for (row in vectors.getValue("looks_secret").jsonArray.map { it.jsonArray }) {
            assertEquals(row[0].str(), row[2].jsonPrimitive.boolean, DotEnv.looksSecret(row[0].str(), row[1].str()))
        }
    }

    @Test fun parsesAndWritesReferences() {
        for (v in vectors.getValue("references").jsonArray.map { it.jsonObject }) {
            val text = v.getValue("ref").str()
            val error = v["error"]?.str()
            try {
                val ref = SecretReference.parse(text)
                if (error != null) fail("$text should fail with $error")
                assertEquals(text, SecretReference(v.getValue("vault").str(), v.getValue("item").str(), v.getValue("field").str()), ref)
            } catch (e: SecretReference.Invalid) {
                assertEquals(text, error, e.error.code)
            }
        }
        for (row in vectors.getValue("reference_writing").jsonArray.map { it.jsonArray }) {
            val parts = row[0].jsonArray.map { it.str() }
            val ref = SecretReference(parts[0], parts[1], parts[2])
            assertEquals(row[1].str(), ref.toString())
            assertEquals(ref, SecretReference.parse(ref.toString()))
        }
    }

    @Test fun resolvesReferences() {
        val r = vectors.getValue("resolve").jsonObject
        val vaults = r.getValue("vaults").jsonArray.map { it.jsonObject.let { o -> SecretReference.Vault(o.getValue("id").str(), o.getValue("name").str()) } }
        val items = r.getValue("items").jsonArray.map { it.jsonObject }.map { o ->
            SecretReference.Entry(o.getValue("id").str(), o.getValue("vault").str(), ItemPayload(o.getValue("payload").jsonObject))
        }
        for (c in r.getValue("cases").jsonArray.map { it.jsonObject }) {
            val text = c.getValue("ref").str()
            try {
                val found = SecretReference.parse(text).resolve(vaults, items)
                if (c["error"] != null) fail("$text should fail")
                assertEquals(text, c.getValue("value").str(), found.value)
                assertEquals(text, c.getValue("field").str(), found.fieldName)
                assertEquals(text, c.getValue("secret").jsonPrimitive.boolean, found.secret)
            } catch (e: SecretReference.ResolveError) {
                assertEquals("$text: ${e.message}", c["error"]?.str(), e.code)
                if (e is SecretReference.ResolveError.Ambiguous) assertEquals(text, c.getValue("ids").jsonArray.map { it.str() }, e.ids)
            }
        }
    }

    @Test fun variablesKeepOrderAndUnknownProperties() {
        val p = ItemPayload(JsonObject(mapOf(
            "type" to JsonPrimitive("environment"), "title" to JsonPrimitive("x"),
            "variables" to JsonArray(listOf(
                JsonObject(mapOf("key" to JsonPrimitive("A"), "value" to JsonPrimitive("1"), "note" to JsonPrimitive("from v2"))),
                JsonObject(mapOf("key" to JsonPrimitive("A"), "value" to JsonPrimitive("dup"))),
                JsonObject(mapOf("key" to JsonPrimitive("B"), "value" to JsonPrimitive("2"), "secret" to JsonPrimitive(false))),
            )),
        )))
        assertEquals(ItemType.ENVIRONMENT, p.type)
        assertEquals(listOf(Triple("A", "1", true), Triple("B", "2", false)), p.variables.map { Triple(it.key, it.value, it.secret) })
        assertEquals("2 variables", p.subtitle)
        val next = p.withVariables(p.variables.map { if (it.key == "A") it.copy(value = "9") else it })
        assertEquals("from v2", next.variables[0].extra["note"]?.jsonPrimitive?.content)
        assertNull(p.withVariables(emptyList()).fields["variables"])
        assertEquals("2 is there twice.".replace("2", "X"), EnvVariable.keysProblem(listOf("X", "X")))
        assertEquals(true, EnvVariable.keysProblem(listOf("1BAD"))?.contains("1BAD"))
    }
}
