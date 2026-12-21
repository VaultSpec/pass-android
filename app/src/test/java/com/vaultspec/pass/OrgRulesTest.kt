package com.vaultspec.pass

import com.vaultspec.pass.data.OrgInfo
import com.vaultspec.pass.data.OrgRules
import com.vaultspec.pass.data.Policies
import com.vaultspec.pass.data.RemoteOrg
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OrgRulesTest {
    private fun org(policies: Policies?, status: String = "active", withheld: List<String> = emptyList()) =
        RemoteOrg("a", "Acme", null, emptyList(), "member", status, 1, "", 1, null, false, emptyList(), policies, withheld)

    @Test fun `the strictest of every organisation`() {
        assertEquals(OrgRules(5, 30, 16), OrgRules.of(listOf(org(Policies(auto_lock = 15)),
            org(Policies(second_password = true, second_password_length = 16, auto_lock = 5, clear_clipboard = 30)),
            org(Policies(auto_lock = 1), status = "suspended"), org(null))))
        assertEquals(OrgRules(null, null, 10), OrgRules.of(emptyList()))
    }

    @Test fun `never longer than the policy`() =
        assertEquals(listOf(0, 300, 60, 3600), listOf(OrgRules.within(0, 300), OrgRules.within(3600, 300), OrgRules.within(60, 300), OrgRules.within(3600, null)))

    @Test fun `vaults held back`() {
        val held = OrgInfo(org(Policies(create_vaults = "everyone"), withheld = listOf("two_step", "app")))
        assertFalse(held.canCreateVaults)
        assertEquals("turn on two-step sign-in and update VaultSpec Pass", OrgRules.fix(held.withheld))
        assertTrue(OrgInfo(org(Policies(create_vaults = "everyone"))).canCreateVaults)
        assertFalse(OrgInfo(org(Policies())).canCreateVaults)
    }
}
