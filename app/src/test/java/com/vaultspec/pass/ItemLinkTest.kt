package com.vaultspec.pass

import com.vaultspec.pass.crypto.VSP
import com.vaultspec.pass.data.Item
import com.vaultspec.pass.data.ItemLinks
import com.vaultspec.pass.data.ItemPayload
import com.vaultspec.pass.data.ItemType
import com.vaultspec.pass.data.LinkPeriod
import com.vaultspec.pass.data.RemoteLink
import com.vaultspec.pass.data.VaultHealth
import com.vaultspec.pass.data.asksAboutCodes
import com.vaultspec.pass.data.sharedCopy
import com.vaultspec.pass.ui.Strength
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Links to one item and password health, against the vectors every app shares (spec/, protocol §9 and §10). */
class ItemLinkTest {
    private val spec = File(System.getProperty("user.dir")).resolve("../spec").canonicalFile
    private fun load(name: String) = VSP.json.parseToJsonElement(spec.resolve(name).readText())
    private fun JsonObject.str(key: String) = getValue(key).jsonPrimitive.content
    private fun envelope(o: JsonObject) = VSP.json.decodeFromJsonElement(VSP.Envelope.serializer(), o)

    @Test fun matchesTheReference() {
        val v = load("item-link-vectors.json").jsonObject
        val id = v.str("link_id")
        val secret = VSP.unb64(v.str("secret"))
        val account = VSP.unb64(v.str("account_key"))
        assertEquals(v.str("access"), VSP.b64(ItemLinks.access(secret)))
        assertEquals(v.str("access_hash"), VSP.b64(ItemLinks.accessHash(secret)))
        assertEquals(v.getValue("payload"), VSP.decryptJson(ItemLinks.key(secret), envelope(v.getValue("data").jsonObject), ItemLinks.aad(id)))
        val remote = RemoteLink(id, "item", envelope(v.getValue("owner_box").jsonObject), once = false, views = 0, expires_at = "2027-01-01T00:00:00+00:00", status = "active")
        val mine = ItemLinks.read(remote, account)
        assertEquals(v.str("url"), mine.url)
        assertEquals(v.getValue("owner").jsonObject.str("title"), mine.title)
        assertNull("another account key can't read it", ItemLinks.read(remote, ByteArray(32)).url)
        assertThrows(Exception::class.java) { VSP.open(ItemLinks.key(secret), envelope(v.getValue("data").jsonObject), ItemLinks.aad("other")) }
    }

    @Test fun leavesOutPasskeysFilesAndCodes() {
        val p = ItemPayload(VSP.json.parseToJsonElement("""{"type":"login","title":"X","password":"p","favorite":true,
            "totp":"otpauth://totp/x?secret=JBSWY3DPEHPK3PXP","passkeys":[{"rp_id":"x"}],"attachments":[{"id":"a"}],
            "fields":[{"id":"1","label":"Backup","kind":"totp","value":"JBSWY3DPEHPK3PXP"},{"id":"2","label":"Hint","kind":"text","value":"h"}]}""").jsonObject)
        val plain = p.sharedCopy(false)
        val full = p.sharedCopy(true)
        assertEquals(setOf("type", "title", "password", "fields"), plain.fields.keys)
        assertEquals(1, plain.fields.getValue("fields").jsonArray.size)
        assertEquals(p.totp, full.totp)
        assertEquals(2, full.fields.getValue("fields").jsonArray.size)
        assertFalse("passkeys" in full.fields || "attachments" in full.fields)
        assertTrue(p.asksAboutCodes)
        val code = ItemPayload(JsonObject(mapOf("type" to JsonPrimitive("one_time_code"), "title" to JsonPrimitive(""), "totp" to JsonPrimitive("JBSWY3DPEHPK3PXP"))))
        assertFalse(code.asksAboutCodes)
        assertEquals(code.totp, code.sharedCopy(false).totp)
    }

    @Test fun periodsAndAddresses() {
        val zone = ZoneId.of("Asia/Kolkata")
        val today = LocalDate.of(2026, 12, 21)
        val now = today.atTime(10, 0).atZone(zone).toInstant()
        assertEquals(now.plus(30, ChronoUnit.DAYS), LinkPeriod.ONCE.end(today, now, zone))
        assertEquals(now.plus(14, ChronoUnit.DAYS), LinkPeriod.TWO_WEEKS.end(today, now, zone))
        assertEquals(LocalDate.of(2026, 12, 25).atTime(23, 59, 59).atZone(zone).toInstant(), LinkPeriod.CUSTOM.end(LocalDate.of(2026, 12, 25), now, zone))
        assertEquals(now.plus(90, ChronoUnit.DAYS), LinkPeriod.CUSTOM.end(today.plusDays(400), now, zone))
        fun left(seconds: Long) = LinkPeriod.left(now.plusSeconds(seconds), now, zone)
        assertEquals(listOf("in 7 days", "in 1 hour", "in less than an hour", "ended"), listOf(left(7 * 86_400), left(5400), left(60), left(0)))
        assertEquals(listOf("a@x.com", "b@y.com"), ItemLinks.emails("A@x.com, b@y.com\na@x.com"))
        assertNull(ItemLinks.emails("sam"))
        assertEquals(emptyList<String>(), ItemLinks.emails(" "))
    }

    @Test fun scoresPasswordsLikeTheOtherApps() {
        load("strength-vectors.json").jsonArray.map { it.jsonObject }.forEach {
            assertEquals(it.str("password"), it.str("length").toInt(), VaultHealth.guessLength(it.str("password")))
            assertEquals(it.str("password"), it.str("strength"), Strength.of(it.str("password")).label.lowercase())
        }
    }

    private fun item(id: String, type: ItemType, vararg values: Pair<String, String>) =
        Item(id, "v", 1, ItemPayload(JsonObject((values.toList() + ("type" to type.wire) + ("title" to id)).associate { it.first to JsonPrimitive(it.second) })))

    @Test fun findsWhatToChangeWorstFirst() {
        fun login(id: String, password: String) = item(id, ItemType.LOGIN, "password" to password)
        val today = LocalDate.of(2026, 12, 1)
        val health = VaultHealth(listOf(login("weak", "hunter2"), login("a", "kX9\$mQ2vLpzz!"), login("b", "kX9\$mQ2vLpzz!"), login("ok", "vN8!rQe4#Lw2Yp6T"),
            login("seen", "Tr0ub4dor&3xy"), item("soon", ItemType.API_CREDENTIAL, "expires" to "2026-12-31"),
            item("later", ItemType.API_CREDENTIAL, "expires" to "2027-01-01"), item("odd", ItemType.API_CREDENTIAL, "expires" to "12/2026")), today)
        val problems = health.problems(mapOf("seen" to 12, "gone" to 3))
        assertEquals(listOf("seen", "a", "b", "weak"), problems.map { it.id })
        assertEquals(listOf("b"), problems[1].reusedWith)
        assertEquals(5, health.checked)
        assertEquals(20, health.score(problems))
        assertNull(VaultHealth(emptyList()).score(emptyList()))
        assertEquals(listOf("soon"), health.expiring.map { it.first.id })
    }

    /** Only five characters of a hash ever leave. */
    @Test fun theBreachCheckSendsOnlyAPrefix() = runBlocking {
        fun sha1(text: String) = MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02X".format(it) }
        val asked = java.util.Collections.synchronizedList(mutableListOf<String>())
        val found = VaultHealth.breaches(listOf(item("hit", ItemType.LOGIN, "password" to "correct horse"), item("miss", ItemType.LOGIN, "password" to "padding!"),
            item("key", ItemType.API_CREDENTIAL, "credential" to "correct horse")), { prefix ->
            asked += prefix
            "0018A45C4D1DEF81644B54AB7F969B88D65:1\r\n${sha1("correct horse").drop(5)}:42\r\n${sha1("padding!").drop(5)}:0\r\n"
        })
        assertEquals("a padding line isn't a breach", mapOf("hit" to 42), found)
        assertEquals(setOf(sha1("correct horse").take(5), sha1("padding!").take(5)), asked.toSet())
    }
}
