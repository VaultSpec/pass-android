package com.vaultspec.pass.data

import java.net.URI

/*
 * Organisations (business plan B2; api.md "Organisations", protocol.md §8). pass-core checks each one's signed record,
 * keeps the private work vault and shares work vaults; people are managed in the admin panel on the web. This is how
 * the screens show them.
 */

/** [problem]: why its signed record can't be relied on; null when it checks out, or hasn't been checked since unlocking. */
data class OrgInfo(val remote: RemoteOrg, val problem: String? = null) {
    val id get() = remote.id
    val name get() = remote.name
    val isActive get() = remote.status == "active"
    /** Why its vaults are held back from this device; empty when they aren't. */
    val withheld get() = if (isActive) remote.withheld else emptyList()
    /** Its plan isn't paid for, so its vaults can be opened and copied from but not changed (api.md "Billing"). */
    val isReadOnly get() = isActive && remote.read_only_at?.let { at ->
        runCatching { java.time.OffsetDateTime.parse(at).toInstant() <= java.time.Instant.now() }.getOrDefault(false)
    } == true
    /** Said when someone tries to change them. */
    /** Says nothing about paying: Google Play doesn't allow apps to send people elsewhere to pay. */
    val readOnlyReason get() = "$name's vaults are read-only right now. " +
        if (remote.role in setOf("owner", "billing")) "See the email we sent you." else "Contact its owner."
    /** Said while it waits to be deleted (api.md "Organisations"); null otherwise. */
    val deletionNotice get() = remote.delete_at?.takeIf { isActive }?.let { at ->
        runCatching { java.time.OffsetDateTime.parse(at).atZoneSameInstant(java.time.ZoneId.systemDefault()).toLocalDate() }.getOrNull()
    }?.let { day ->
        val date = day.format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.LONG))
        "$name will be deleted on $date, with all its work vaults. Copy anything you need before then."
    }
    /** Owners and admins make shared work vaults, and everyone if its policies say so. */
    val canCreateVaults get() = isActive && !remote.frozen && problem == null && withheld.isEmpty() && !isReadOnly &&
        (remote.role in Orgs.MANAGERS || remote.policies?.create_vaults == "everyone")
    /** Said wherever its vaults are listed. */
    val access get() = "$name's owners can open these vaults"
}

/** Vaults as the app lists them: personal ones first ([org] null), then each organisation's. */
data class VaultGroup(val org: OrgInfo?, val vaults: List<VaultInfo>) {
    val title get() = org?.name ?: "Personal"
    val access get() = org?.access ?: "Only you, and people you share with"
}

object Orgs {
    val MANAGERS = setOf("owner", "admin")

    fun roleName(role: String) = when (role) {
        "owner" -> "Owner"; "admin" -> "Admin"; "billing" -> "Billing"; "auditor" -> "Auditor"; else -> "Member"
    }

    fun groups(vaults: List<VaultInfo>, orgs: List<OrgInfo>): List<VaultGroup> {
        val known = orgs.map { it.id }.toSet()
        return listOf(VaultGroup(null, vaults.filter { it.orgId !in known })) +
            orgs.map { org -> VaultGroup(org, vaults.filter { it.orgId == org.id }) }.filter { it.vaults.isNotEmpty() }
    }

    private fun host(url: String): String? = url.trim().takeIf { it.isNotEmpty() }?.let { text ->
        runCatching { URI(if ("://" in text) text else "https://$text").host?.lowercase() }.getOrNull()
    }

    /** The organisation a login belongs to: one of its domains (or a subdomain) is the site, or the username's domain. */
    fun workSite(orgs: List<OrgInfo>, urls: List<String>, username: String): OrgInfo? {
        val hosts = urls.mapNotNull(::host) +
            listOfNotNull(username.lastIndexOf('@').takeIf { it > 0 }?.let { username.substring(it + 1).trim().lowercase() })
        return orgs.firstOrNull { org -> org.remote.domains.any { d -> hosts.any { it == d || it.endsWith(".$d") } } }
    }

    /** The work vault to suggest for a new login: your private one first. null when it isn't for a work site. */
    fun workVault(orgs: List<OrgInfo>, vaults: List<VaultInfo>, urls: List<String>, username: String): Pair<OrgInfo, VaultInfo>? {
        val org = workSite(orgs.filter { it.isActive }, urls, username) ?: return null
        val editable = vaults.filter { it.canEdit && it.orgId == org.id }
        return (editable.firstOrNull { it.isPrivateWork } ?: editable.firstOrNull())?.let { org to it }
    }
}

// ─── PassStore: invitations and colleagues ───────────────────────────────────

/** Joining: pass-core keeps the hash of the organisation's first entry, and checks its record starts there. */
suspend fun PassStore.accept(invite: OrgInvite) {
    core { app.acceptOrgInvite(invite.id) }
    dropOrgInvite(invite.id)
    sync()
}

suspend fun PassStore.decline(invite: OrgInvite) {
    core { app.declineOrgInvite(invite.id) }
    dropOrgInvite(invite.id)
}

/** Colleagues a work vault can be shared with. */
suspend fun PassStore.colleagues(vault: VaultInfo): List<OrgPerson> =
    if (vault.orgId == null) emptyList() else core { app.colleagues(vault.id) }.map { OrgPerson(it.userId, it.email, it.role, "active") }

/** Their key is checked against the organisation's signed record first. */
suspend fun PassStore.shareWithColleague(vault: VaultInfo, userId: String, role: String) {
    val email = colleagues(vault).firstOrNull { it.user_id == userId }?.email ?: throw PassStore.UserException("They're no longer in the organisation.")
    share(vault, Person(userId, email, "", Person.KeyStatus.SAME), role)
}
