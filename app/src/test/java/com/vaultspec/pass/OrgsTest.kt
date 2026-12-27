package com.vaultspec.pass

import com.vaultspec.pass.data.OrgInfo
import com.vaultspec.pass.data.Orgs
import com.vaultspec.pass.data.RemoteOrg
import com.vaultspec.pass.data.VaultInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Organisations on the screens (business plan B2): work sites and grouping. pass-core checks their signed records. */
class OrgsTest {
    private fun acme(domains: List<String> = emptyList()) = OrgInfo(RemoteOrg("o1", "Acme", null, domains, "member", "active"))

    @Test fun workSitesMatchDomainsSubdomainsAndUsernames() {
        val acme = acme(listOf("acme.com"))
        fun found(username: String, vararg urls: String) = Orgs.workSite(listOf(acme), urls.toList(), username) != null
        assertTrue(found("", "acme.com") && found("", "https://mail.acme.com/login") && found("priya@Acme.com", ""))
        assertFalse(found("", "notacme.com") || found("", "https://acme.com.evil.example") || found("@acme.com") || found(""))
    }

    @Test fun vaultsAreGroupedPersonalFirst() {
        val acme = acme()
        val mine = VaultInfo("1", "Personal", "owner", ByteArray(0), canDelete = true)
        val work = VaultInfo("2", "Private", "admin", ByteArray(0), orgId = acme.id, isPrivateWork = true)
        assertEquals(listOf("Personal", "Acme"), Orgs.groups(listOf(mine, work), listOf(acme)).map { it.title })
        assertEquals(1, Orgs.groups(listOf(mine), listOf(acme)).size)
        assertTrue(work.canEdit && work.canRename && !work.canShare && !work.canLeave && !work.canDelete)
    }
}
