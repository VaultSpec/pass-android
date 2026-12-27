package com.vaultspec.pass.data

import me.vaultspec.pass.core.GrantCheck
import me.vaultspec.pass.core.PersonKey
import me.vaultspec.pass.core.VaultRole

/*
 * Sharing a vault (business plan B1; api.md "Sharing", protocol.md §8.3), done by pass-core: it checks people's keys
 * (against what this device remembers, or the organisation's signed record), wraps vault keys and signs grants. These
 * are the screens' words for it.
 */

/**
 * Someone to share with, or a member, with their key checked, and how it compares with what this device remembered.
 * NEW: never shared with from this device · SAME: the key seen before · CHANGED: a different key, normal after they
 * reset their account but also what an attack looks like, so it needs a fingerprint check.
 */
data class Person(val id: String, val email: String, val fingerprint: String, val keyStatus: KeyStatus) {
    enum class KeyStatus { NEW, SAME, CHANGED }
}

/** Whether whoever added a member signed this role for this vault key. The owner has no grant. */
enum class GrantStatus { OWNER, VERIFIED, UNVERIFIED, FAILED }

data class MemberView(val userId: String, val email: String, val role: String, val isMe: Boolean, val addedByEmail: String?,
                      /** null while their keys couldn't be fetched. */ val person: Person?, val grant: GrantStatus)

/** An invitation to a vault for someone without Pass; [user_id] once they've set it up. */
data class RemoteInvite(val id: String, val email: String, val role: String, val invited_by: String, val expires_at: String, val user_id: String?)

data class VaultMembers(val members: List<MemberView>, val invites: List<RemoteInvite>, val teams: List<VaultTeamView> = emptyList())

/** A team a vault is shared with. */
data class VaultTeamView(val id: String, val name: String, val role: String, val addedByEmail: String?, val grant: GrantStatus)

/** A team a work vault can be shared with. */
data class TeamChoice(val id: String, val name: String, val members: Int)

object Sharing {
    val roles = listOf("viewer", "editor", "admin")

    fun roleName(role: String) = when (role) {
        "owner" -> "Owner"
        "admin" -> "Admin"
        "editor" -> "Can edit"
        else -> "Can view"
    }

    fun roleHint(role: String) = when (role) {
        "admin" -> "Also shares the vault and manages people"
        "editor" -> "Also adds, changes and deletes items"
        else -> "Sees and copies items"
    }
}

internal fun role(name: String) = when (name) { "owner" -> VaultRole.OWNER; "admin" -> VaultRole.ADMIN; "editor" -> VaultRole.EDITOR; else -> VaultRole.VIEWER }

internal val GrantCheck.status get() = when (this) {
    GrantCheck.OWNER -> GrantStatus.OWNER; GrantCheck.VERIFIED -> GrantStatus.VERIFIED
    GrantCheck.UNVERIFIED -> GrantStatus.UNVERIFIED; GrantCheck.FAILED -> GrantStatus.FAILED
}

private val PersonKey.status get() = when (this) {
    PersonKey.NEW -> Person.KeyStatus.NEW; PersonKey.SAME -> Person.KeyStatus.SAME; PersonKey.CHANGED -> Person.KeyStatus.CHANGED
}

// ─── PassStore ───────────────────────────────────────────────────────────────

/** Remembers this key for them, after comparing fingerprints. */
suspend fun PassStore.trust(person: Person) = core { app.confirmPerson(person.id, person.fingerprint) }

/** Your own fingerprint, to read out when someone compares. */
val PassStore.myFingerprint: String get() = fingerprint

/** Finds someone to share [vault] with. null: no Pass account uses that email, so offer an invitation. */
suspend fun PassStore.findPerson(email: String, vault: VaultInfo): Person? =
    core { app.findPerson(vault.id, email.trim()) }?.let { Person(it.userId, it.email, it.fingerprint, it.key.status) }

suspend fun PassStore.membersOf(vault: VaultInfo): VaultMembers {
    val s = core { app.vaultSharing(vault.id) }
    return VaultMembers(
        s.members.map { m ->
            MemberView(m.userId, m.email, m.role.wire, m.isMe, m.addedBy,
                       m.fingerprint?.let { Person(m.userId, m.email, it, m.key?.status ?: Person.KeyStatus.NEW) }, m.grant.status)
        },
        s.invites.map { RemoteInvite(it.id, it.email, it.role.wire, it.invitedBy, it.expiresAt, if (it.hasPass) it.id else null) },
        s.teams.map { VaultTeamView(it.teamId, it.name, it.role.wire, it.addedBy, it.grant.status) })
}

/** Shares the vault. A key that changed since this device last saw it needs [keyChecked] (they compared fingerprints) first. */
suspend fun PassStore.share(vault: VaultInfo, person: Person, role: String, keyChecked: Boolean = false) {
    if (!vault.canShare) throw PassStore.UserException("Only the vault's owner and admins can share it.")
    val pending = pendingInvite[person.id]
    core {
        if (pending != null) app.shareWithInvited(vault.id, pending, person.fingerprint.takeIf { keyChecked })
        else app.shareVault(vault.id, person.email, role(role), person.fingerprint.takeIf { keyChecked })
    }
    pendingInvite.remove(person.id)
    sync()
}

/** Someone invited earlier: the invitation that [share] then ends, by the person found for it. */
private val pendingInvite = mutableMapOf<String, String>()

suspend fun PassStore.changeRole(vault: VaultInfo, member: MemberView, role: String) {
    core { app.changeMemberRole(vault.id, member.userId, role(role)) }
    sync()
}

/** The server stops sending them the vault; their apps delete it on the next sync. */
suspend fun PassStore.remove(member: MemberView, vault: VaultInfo) {
    core { app.removeMember(vault.id, member.userId) }
    sync()
}

/** Leaves a vault someone shared with you. It's deleted from this device straight away. */
suspend fun PassStore.leave(vault: VaultInfo) {
    if (vault.isPrivateWork) throw PassStore.UserException("Your private work vault stays with you while you're in the organisation.")
    if (vault.isOwner) throw PassStore.UserException("You own this vault. Delete it instead.")
    core { app.leaveVault(vault.id) }
    if (selectedVault.value == vault.id) selectVault(null)
    rebuild()
    sync()
}

suspend fun PassStore.invite(email: String, vault: VaultInfo, role: String) = core { app.inviteToVault(vault.id, email.trim(), role(role)) }

suspend fun PassStore.cancel(invite: RemoteInvite, vault: VaultInfo) = core { app.cancelVaultInvite(vault.id, invite.id) }

/** Someone you invited set up Pass: their key, checked, so you can compare fingerprints and share. */
suspend fun PassStore.invitedPerson(invite: RemoteInvite, vault: VaultInfo): Person {
    if (invite.user_id == null) throw PassStore.UserException("They haven't set up VaultSpec Pass yet.")
    val found = findPerson(invite.email, vault) ?: throw PassStore.UserException("They haven't set up VaultSpec Pass yet.")
    pendingInvite[found.id] = invite.id
    return found
}

/** Checks the grant that gave you a shared vault: who signed it (when they're still a member), for this key and your role. */
suspend fun PassStore.myGrant(vault: VaultInfo): Pair<Person?, GrantStatus> {
    if (vault.isOwner) return null to GrantStatus.OWNER
    val s = core { app.vaultSharing(vault.id) }
    val by = s.members.firstOrNull { it.userId == vault.addedBy }
    return by?.fingerprint?.let { Person(by.userId, by.email, it, by.key?.status ?: Person.KeyStatus.NEW) } to s.myGrant.status
}

// ─── Teams ───────────────────────────────────────────────────────────────────

/** Teams a work vault can be shared with; only those whose key is the one the signed record names. */
suspend fun PassStore.teamsFor(vault: VaultInfo): List<TeamChoice> =
    if (vault.orgId == null) emptyList() else core { app.teamsFor(vault.id) }.map { TeamChoice(it.teamId, it.name, it.members.toInt()) }

/** Shares a work vault with a team, or changes the team's role. */
suspend fun PassStore.shareWithTeam(vault: VaultInfo, teamId: String, role: String) {
    if (vault.orgId == null || !vault.canShare) throw PassStore.UserException("Only a work vault's admins can share it with a team.")
    core { app.shareWithTeam(vault.id, teamId, role(role)) }
    sync()
}

suspend fun PassStore.removeTeam(teamId: String, vault: VaultInfo) {
    core { app.removeTeam(vault.id, teamId) }
    sync()
}
