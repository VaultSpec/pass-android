package com.vaultspec.pass

import com.vaultspec.pass.crypto.VSP
import com.vaultspec.pass.crypto.VSPOrg
import com.vaultspec.pass.data.GrantStatus
import com.vaultspec.pass.data.ItemPayload
import com.vaultspec.pass.data.LocalStore
import com.vaultspec.pass.data.Orgs
import com.vaultspec.pass.data.RemoteItem
import com.vaultspec.pass.data.Sharing
import com.vaultspec.pass.data.VaultInfo
import com.vaultspec.pass.data.VaultKeys
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** Changing a vault's key, and vaults opened through a team (business plan B3). */
class VaultKeysTest {
    private class Someone {
        val id = UUID.randomUUID().toString()
        val keys = VSP.PrivateKeys(VSP.randomBytes(32), VSP.randomBytes(32), VSP.randomBytes(32))
        val pub = keys.publicKeys()
    }
    private val vault = UUID.randomUUID().toString()
    private val org = UUID.randomUUID().toString()
    private val old = VSP.randomBytes(32)
    private val metadata = VSP.seal(old, "{}".toByteArray(), VSP.AAD.vault(vault))

    private fun item(title: String, v2: Boolean): RemoteItem {
        val id = UUID.randomUUID().toString()
        val data = VaultKeys.sealItem(ItemPayload(JsonObject(mapOf("title" to JsonPrimitive(title)))),
                                      VaultInfo(vault, "", "admin", old, orgId = if (v2) org else null), id, personalV2 = false)
        assertEquals(if (v2) 2 else 1, data.v)
        assertEquals(if (v2) 1 else null, data.e)
        return RemoteItem(id, vault, data, 4, 1, false)
    }

    @Test fun everythingOpensWithTheNewKeyAndNothingIsLost() {
        val me = Someone(); val ann = Someone()
        val recovery = VSP.randomBytes(32); val seed = VSP.randomBytes(32); val team = UUID.randomUUID().toString()
        val items = listOf(item("one", false), item("two", true))
        val body = VaultKeys.change(vault, org, old, 1, metadata, items,
            listOf(VaultKeys.Recipient(me.id, 1, me.pub.xwing, "owner"), VaultKeys.Recipient(ann.id, 2, ann.pub.xwing, "viewer")),
            listOf(VaultKeys.Team(team, 3, VSP.xwingPublicKey(seed), "editor")), VaultKeys.Recovery(VSP.xwingPublicKey(recovery), 1), me.id, me.keys)

        val mine = body.members.getValue(ann.id)
        val key = VSPOrg.unwrap(mine.wrapped_key, ann.keys.xwing, Orgs.vaultBinding(vault, 2, ann.id, 2))
        assertFalse(key.contentEquals(old))
        assertEquals(GrantStatus.VERIFIED, Sharing.checkGrant(mine.grant_signature, me.pub, key, vault, 2, ann.id, "viewer", me.id, 2, org))
        // The owner of a vault signs "admin" for themselves
        assertEquals(GrantStatus.VERIFIED, Sharing.checkGrant(body.members.getValue(me.id).grant_signature, me.pub, key, vault, 2, me.id, "admin", me.id, 1, org))
        val shared = body.teams.getValue(team)
        assertArrayEquals(key, VSPOrg.unwrap(shared.wrapped_key, seed, VaultKeys.teamBinding(vault, 2, team, 3)))
        fun grant(role: String, k: ByteArray) = VaultKeys.checkTeamGrant(shared.grant_signature, me.pub, me.id, team, 3, role, vault, org, k, 2)
        assertEquals(listOf(GrantStatus.VERIFIED, GrantStatus.FAILED, GrantStatus.FAILED),
                     listOf(grant("editor", key), grant("admin", key), grant("editor", VSP.randomBytes(32))))
        assertArrayEquals(key, VSPOrg.unwrap(body.recovery_key!!.wrapped, recovery,
            VSPOrg.Binding(VSPOrg.KeyType.VAULT, vault, 2, VSPOrg.RecipientKind.RECOVERY, org, 1)))

        // Version 1 is sealed again; version 2 sends only its re-wrapped key
        val one = body.items.getValue(items[0].id); val two = body.items.getValue(items[1].id)
        assertNull(one.k); assertNull(two.data); assertEquals(4, one.version)
        for ((data, id, title) in listOf(Triple(one.data!!, items[0].id, "one"), Triple(items[1].data!!.copy(e = 2, k = two.k), items[1].id, "two"))) {
            assertTrue(title in VSPOrg.openItem(data, key, 2, vault, id).decodeToString())
        }
    }

    @Test fun anItemThatDoesNotOpenStopsTheChange() {
        val me = Someone()
        val broken = item("x", true).copy(id = UUID.randomUUID().toString())
        assertThrows(Exception::class.java) { VaultKeys.change(vault, null, old, 1, metadata, listOf(broken), emptyList(), emptyList(), null, me.id, me.keys) }
    }

    @Test fun theHighestRoleWinsAndOlderCachesOpen() {
        assertEquals("admin", VaultKeys.highest(listOf("viewer", "admin", "editor")))
        val team = VaultInfo(vault, "", "editor", old, orgId = org, through = listOf("Ops"), isDirect = false)
        assertTrue(team.canEdit && !team.canLeave && !team.canShare)
        val cache = VSP.json.decodeFromString(LocalStore.Cache.serializer(),
            """{"revision":4,"vaults":{"a":{"id":"a","role":"editor","revision":1,"deleted":false}},"items":{}}""")
        assertTrue(cache.vaults.getValue("a").teams.isEmpty() && !cache.personal_key_changes)
    }
}
