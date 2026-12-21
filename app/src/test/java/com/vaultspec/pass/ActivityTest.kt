package com.vaultspec.pass

import com.vaultspec.pass.data.ActivityReporter
import com.vaultspec.pass.data.OrgInfo
import com.vaultspec.pass.data.RemoteOrg
import com.vaultspec.pass.data.ReportedEvent
import com.vaultspec.pass.data.VaultInfo
import com.vaultspec.pass.net.ApiClient.ApiException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the app reports to organisations, and read-only vaults (business plan B5). */
class ActivityTest {
    private fun copied(item: String) = ReportedEvent("item.copied", "v", item)

    @Test fun theSameThingCountsOnceInFiveMinutes() = runBlocking {
        var now = 0L
        val sent = mutableListOf<ReportedEvent>()
        val reporter = ActivityReporter(this, { now }) { _, events -> sent += events }
        reporter.add("o", copied("a")); reporter.add("o", copied("a")); reporter.add("o", copied("b"))
        reporter.flush()
        assertEquals(listOf(copied("a"), copied("b")), sent)
        now = 4 * 60_000; reporter.add("o", copied("a"))
        now = 6 * 60_000; reporter.add("o", copied("a"))
        reporter.flush()
        assertEquals(3, sent.size)
    }

    @Test fun whatCouldntBeSentWaitsAndWhatWasRefusedDoesnt() = runBlocking {
        var failure: ApiException? = ApiException.offline
        val arrived = mutableListOf<String?>()
        val reporter = ActivityReporter(this) { _, events -> failure?.let { throw it }; arrived += events.map { it.item_id } }
        reporter.add("o", copied("a")); reporter.flush()
        assertTrue(arrived.isEmpty())
        failure = null
        reporter.add("o", copied("b")); reporter.flush()
        assertEquals(listOf("a", "b"), arrived)
        failure = ApiException(404, "not_found", "")
        reporter.add("o", copied("c")); reporter.flush()
        failure = null
        reporter.flush()
        assertEquals(listOf("a", "b"), arrived)
    }

    private fun org(at: String?) = OrgInfo(RemoteOrg("o", "Acme", role = "owner", status = "active", log_seq = 1, log_head = "", recovery_epoch = 1, read_only_at = at))

    @Test fun readOnlyStartsAtTheServersTime() {
        assertTrue(org("2020-01-01T00:00:00.123456+00:00").isReadOnly)
        assertTrue(org("2020-01-01T00:00:00+00:00").isReadOnly)
        assertFalse(org("2999-01-01T00:00:00.123456+00:00").isReadOnly)
        assertFalse(org(null).isReadOnly)
        assertTrue(org(null).canCreateVaults)
        assertFalse(org("2020-01-01T00:00:00+00:00").canCreateVaults)
    }

    @Test fun peopleAreToldWhenTheirOrganisationWillBeDeleted() {
        fun notice(at: String?, status: String = "active") = OrgInfo(RemoteOrg("o", "Acme", role = "member", status = status, log_seq = 1,
            log_head = "", recovery_epoch = 1, delete_at = at)).deletionNotice
        assertTrue(notice("2027-03-15T12:00:00.123456+00:00")!!.let { "Acme will be deleted on" in it && "2027" in it })
        assertEquals(null, notice(null))
        assertEquals(null, notice("2027-03-15T12:00:00+00:00", "suspended"))
    }

    @Test fun aReadOnlyVaultStillLetsPeopleBeRemoved() {
        val vault = VaultInfo("v", "Servers", "admin", ByteArray(0))
        assertTrue(vault.canEdit && vault.canRename && vault.canShare)
        val locked = vault.copy(isReadOnly = true)
        assertFalse(locked.canEdit || locked.canRename)
        assertTrue(locked.canShare)
        assertFalse(vault == locked)
    }
}
