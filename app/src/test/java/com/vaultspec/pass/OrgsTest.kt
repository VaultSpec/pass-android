package com.vaultspec.pass

import com.vaultspec.pass.crypto.VSP
import com.vaultspec.pass.crypto.VSPOrg
import com.vaultspec.pass.data.GrantStatus
import com.vaultspec.pass.data.LocalStore
import com.vaultspec.pass.data.OrgInfo
import com.vaultspec.pass.data.OrgLog
import com.vaultspec.pass.data.Orgs
import com.vaultspec.pass.data.RemoteOrg
import com.vaultspec.pass.data.Sharing
import com.vaultspec.pass.data.VaultInfo
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** Organisations in the app (business plan B2): following the signed record, work vault keys, work sites, grouping. */
class OrgsTest {
    private class Someone {
        val id = UUID.randomUUID().toString()
        val keys = VSP.PrivateKeys(VSP.randomBytes(32), VSP.randomBytes(32), VSP.randomBytes(32))
        val pub = keys.publicKeys()
        val hash = VSPOrg.keyHash(pub)
    }

    private class Company {
        val id = UUID.randomUUID().toString()
        val owner = Someone()
        val recovery = Someone()
        val entries = mutableListOf<VSPOrg.Entry>()
        val states = mutableListOf<VSPOrg.State>()

        init {
            add("create", "1", owner.hash)
            add("recovery", "1", VSPOrg.xwingKeyHash(recovery.pub.xwing))
        }

        fun add(type: String, vararg args: String) {
            val entry = VSPOrg.newEntry(owner.keys, id, states.lastOrNull(), owner.id, type, args.toList())
            states += VSPOrg.apply(states.lastOrNull(), entry, mapOf(owner.hash to owner.pub))
            entries += entry
        }

        fun log(after: Int = 0) = OrgLog(entries.drop(after), mapOf(owner.hash to owner.pub.toJson()))

        fun remote(seq: Int = states.size, head: String = states.last().head, xwing: ByteArray = recovery.pub.xwing, domains: List<String> = emptyList()) =
            RemoteOrg(id, "Acme", null, domains, "member", "active", seq, head, 1, VSP.b64(xwing), false)
    }

    @Test fun theRecordIsPinnedToTheInvitationAndOnlyMovesForward() {
        val acme = Company()
        val first = acme.entries[0].hash
        val state = Orgs.advance(null, acme.log(), acme.id, first)
        assertEquals("owner", state.members[acme.owner.id]?.role)
        // Another record, even a valid one, isn't the one we were invited to
        assertThrows(Exception::class.java) { Orgs.advance(null, acme.log(), acme.id, "a".repeat(64)) }
        assertThrows(Exception::class.java) { Orgs.advance(null, acme.log(), UUID.randomUUID().toString(), first) }

        val bob = Someone()
        acme.add("member", bob.id, "member", "1", bob.hash)
        val next = Orgs.advance(state, acme.log(2), acme.id, first)
        assertEquals(bob.hash, next.members[bob.id]?.key_hash)
        // A gap, then a server that goes back or tells another story
        assertThrows(VSPOrg.LogException::class.java) { Orgs.advance(null, acme.log(1), acme.id, null) }
        assertThrows(Orgs.LogProblem::class.java) { Orgs.checkHead(next, acme.remote(2, state.head)) }
        assertThrows(Orgs.LogProblem::class.java) { Orgs.checkHead(next, acme.remote(3, state.head)) }
        Orgs.checkHead(next, acme.remote())
        Orgs.checkHead(state, acme.remote())
    }

    @Test fun workVaultKeysOpenForTheirMakerAndTheRecoveryKeyOnly() {
        val acme = Company()
        val me = Someone()
        val vault = UUID.randomUUID().toString()
        val key = VSP.randomBytes(32)
        val (wrapped, fields) = Orgs.vaultKeys(acme.remote(), acme.states.last(), vault, key, "private", me.id, 3, me.keys)
        assertArrayEquals(key, VSPOrg.unwrap(wrapped, me.keys.xwing, Orgs.vaultBinding(vault, 1, me.id, 3)))
        assertThrows(Exception::class.java) { VSPOrg.unwrap(wrapped, me.keys.xwing, Orgs.vaultBinding(vault, 1, me.id, 2)) }
        val recovery = VSPOrg.Binding(VSPOrg.KeyType.VAULT, vault, 1, VSPOrg.RecipientKind.RECOVERY, acme.id, 1)
        assertArrayEquals(key, VSPOrg.unwrap(fields.recovery_key.wrapped, acme.recovery.keys.xwing, recovery))
        fun check(org: String?) = Sharing.checkGrant(fields.grant_signature, me.pub, key, vault, 1, me.id, "admin", me.id, 3, org)
        assertEquals(GrantStatus.VERIFIED, check(acme.id))
        assertEquals(GrantStatus.FAILED, check(null))   // the same grant outside the organisation isn't the one that was signed
        // A recovery key the record doesn't name, as a lying server would send
        assertThrows(Orgs.LogProblem::class.java) {
            Orgs.vaultKeys(acme.remote(xwing = Someone().pub.xwing), acme.states.last(), vault, key, "private", me.id, 3, me.keys)
        }
    }

    @Test fun workSitesMatchDomainsSubdomainsAndUsernames() {
        val acme = OrgInfo(Company().remote(domains = listOf("acme.com")))
        fun found(username: String, vararg urls: String) = Orgs.workSite(listOf(acme), urls.toList(), username) != null
        assertTrue(found("", "acme.com") && found("", "https://mail.acme.com/login") && found("priya@Acme.com", ""))
        assertFalse(found("", "notacme.com") || found("", "https://acme.com.evil.example") || found("@acme.com") || found(""))
    }

    @Test fun vaultsAreGroupedPersonalFirstAndOldCachesStillOpen() {
        val acme = OrgInfo(Company().remote())
        val mine = VaultInfo("1", "Personal", "owner", ByteArray(0), canDelete = true)
        val work = VaultInfo("2", "Private", "admin", ByteArray(0), orgId = acme.id, isPrivateWork = true)
        assertEquals(listOf("Personal", "Acme"), Orgs.groups(listOf(mine, work), listOf(acme)).map { it.title })
        assertEquals(1, Orgs.groups(listOf(mine), listOf(acme)).size)
        assertTrue(work.canEdit && work.canRename && !work.canShare && !work.canLeave && !work.canDelete)
        val old = VSP.json.decodeFromString(LocalStore.Cache.serializer(), """{"revision":4,"vaults":{},"items":{}}""")
        assertTrue(old.orgs.isEmpty() && old.revision == 4L)
    }
}
