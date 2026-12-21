package com.vaultspec.pass.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GppMaybe
import androidx.compose.material.icons.rounded.GroupAdd
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vaultspec.pass.data.GrantStatus
import com.vaultspec.pass.data.MemberView
import com.vaultspec.pass.data.OrgPerson
import com.vaultspec.pass.data.PassStore
import com.vaultspec.pass.data.Person
import com.vaultspec.pass.data.RemoteInvite
import com.vaultspec.pass.data.RemoteTeam
import com.vaultspec.pass.data.Sharing
import com.vaultspec.pass.data.VaultInfo
import com.vaultspec.pass.data.VaultMembers
import com.vaultspec.pass.data.VaultTeamView
import com.vaultspec.pass.data.cancel
import com.vaultspec.pass.data.changeRole
import com.vaultspec.pass.data.colleagues
import com.vaultspec.pass.data.findPerson
import com.vaultspec.pass.data.invite
import com.vaultspec.pass.data.invitedPerson
import com.vaultspec.pass.data.leave
import com.vaultspec.pass.data.membersOf
import com.vaultspec.pass.data.myFingerprint
import com.vaultspec.pass.data.myGrant
import com.vaultspec.pass.data.remove
import com.vaultspec.pass.data.removeTeam
import com.vaultspec.pass.data.share
import com.vaultspec.pass.data.shareWithColleague
import com.vaultspec.pass.data.shareWithTeam
import com.vaultspec.pass.data.teamsFor
import kotlinx.coroutines.launch

/*
 * A vault's sharing sheet (business plan B1): members, roles, invitations, fingerprints, leaving.
 * The crypto and calls are in data/Sharing.kt.
 */

private sealed interface Step {
    data object List : Step
    data object Add : Step
    data object AddTeam : Step
    data class Confirm(val person: Person, val role: String) : Step
}

@Composable
fun SharingSheet(store: PassStore, opened: VaultInfo, onDismiss: () -> Unit) {
    var step by remember { mutableStateOf<Step>(Step.List) }
    val vaults by store.vaults.collectAsState()
    // Its key can change while this is open, so always the current one
    val vault = vaults.firstOrNull { it.id == opened.id } ?: opened
    // Removed from the vault meanwhile (another device, or an admin)
    LaunchedEffect(vaults) { if (vaults.none { it.id == vault.id }) onDismiss() }
    when (val s = step) {
        Step.List -> MembersSheet(store, vault, onDismiss, onAdd = { step = Step.Add }, onAddTeam = { step = Step.AddTeam }, onConfirm = { p, r -> step = Step.Confirm(p, r) })
        Step.Add -> if (vault.orgId != null) AddColleagueSheet(store, vault, onBack = { step = Step.List })
                    else AddPersonSheet(store, vault, onBack = { step = Step.List }, onFound = { p, r -> step = Step.Confirm(p, r) })
        Step.AddTeam -> AddTeamSheet(store, vault, onBack = { step = Step.List })
        is Step.Confirm -> ConfirmPersonSheet(store, vault, s.person, s.role, onBack = { step = Step.List })
    }
}

@Composable
private fun Notice(text: String, icon: ImageVector = Icons.Outlined.Info, tint: Color = Palette.muted) {
    Row(Modifier.fillMaxWidth().card().padding(Space.lg), horizontalArrangement = Arrangement.spacedBy(Space.md)) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RoleChoice(role: String, onChange: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        Text("Role", style = MaterialTheme.typography.labelMedium, color = Palette.muted, modifier = Modifier.padding(start = Space.lg))
        SegmentedControl(Sharing.roles.map { it to Sharing.roleName(it) }, role, onChange)
        Text(Sharing.roleHint(role), style = MaterialTheme.typography.bodySmall, color = Palette.muted, modifier = Modifier.padding(start = Space.lg))
    }
}

@Composable
private fun MembersSheet(store: PassStore, vault: VaultInfo, onDismiss: () -> Unit, onAdd: () -> Unit, onAddTeam: () -> Unit,
                         onConfirm: (Person, String) -> Unit) {
    val orgs by store.orgs.collectAsState()
    var data by remember { mutableStateOf<VaultMembers?>(null) }
    var mine by remember { mutableStateOf<Pair<Person?, GrantStatus>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<MemberView?>(null) }
    var removingTeam by remember { mutableStateOf<VaultTeamView?>(null) }
    var removed by remember { mutableStateOf<String?>(null) }
    var leaving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val p = Palette

    suspend fun load() { runCatching { store.membersOf(vault) }.onSuccess { data = it; error = null }.onFailure { error = it.message } }
    fun run(id: String, action: suspend () -> Unit) {
        busy = id
        scope.launch { runCatching { action() }.onFailure { error = it.message }; busy = null }
    }
    LaunchedEffect(vault.id, vault.epoch) { load() }
    LaunchedEffect(vault.id, vault.epoch) { if (!vault.isOwner) mine = store.myGrant(vault) }

    PassSheet(onDismiss, "Sharing", "${vault.name} · ${if (vault.isOwner) "you're the owner" else "you're “${Sharing.roleName(vault.role)}”"}") {
        Column(Modifier.padding(horizontal = Space.xl, vertical = Space.md), verticalArrangement = Arrangement.spacedBy(Space.lg)) {
            orgs.firstOrNull { it.id == vault.orgId }?.let {
                Text("Belongs to ${it.name}. Its owners can open it.", style = MaterialTheme.typography.bodyMedium, color = p.muted)
            }
            if (!vault.isDirect) Text("Through ${vault.through.joinToString(" and ")}.", style = MaterialTheme.typography.bodyMedium, color = p.muted)
            if (vault.role == "viewer") Text("You can view and copy, not change anything.", style = MaterialTheme.typography.bodyMedium, color = p.muted)
            mine?.let { (by, status) ->
                if (by != null && by.fingerprint != store.myFingerprint) {
                    if (status == GrantStatus.FAILED) Notice("The signature on your access doesn't match. Don't trust what's in this vault until you've checked with ${by.email}.",
                                                             Icons.Rounded.GppMaybe, Danger)
                    else Notice((if (status == GrantStatus.VERIFIED) "Shared with you by ${by.email}, signed with their key."
                                 else "Shared with you by ${by.email}. Their app didn't sign it, so it can't be checked yet.") +
                                "\nTheir fingerprint: ${by.fingerprint}")
                }
            }
            val problem = vault.keyProblem
            if (problem != null) Notice("This vault still needs a new key. $problem", Icons.Outlined.Key, Warning)
            else if (vault.needsNewKey) Notice("Someone lost access, so this vault is getting a new key. Keep Pass open for a moment.", Icons.Outlined.Key)
            removed?.let {
                Notice("$it no longer has access. Change the passwords in this vault that they knew, starting with the most important.",
                       Icons.Rounded.GppMaybe, Warning)
            }

            RowGroup(title = "People") {
                val members = data?.members
                if (members == null) {
                    if (error == null) Box(Modifier.fillMaxWidth().padding(Space.lg), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = p.muted)
                    }
                } else members.forEachIndexed { i, m ->
                    if (i > 0) RowDivider()
                    MemberRow(vault, m, busy == m.userId,
                              onRole = { role -> run(m.userId) { store.changeRole(vault, m, role); load() } },
                              onRemove = { removing = m })
                }
                if (vault.canShare) {
                    RowDivider(inset = 0.dp)
                    AddRow("Add a Person", Icons.Rounded.PersonAdd, onAdd)
                }
            }

            val teams = data?.teams.orEmpty()
            if (vault.orgId != null && (vault.canShare || teams.isNotEmpty())) RowGroup(title = "Teams") {
                teams.forEachIndexed { i, t ->
                    if (i > 0) RowDivider()
                    TeamRow(vault, t, busy == t.id,
                            onRole = { role -> run(t.id) { store.shareWithTeam(vault, t.id, role); load() } },
                            onRemove = { removingTeam = t })
                }
                if (vault.canShare) {
                    if (teams.isNotEmpty()) RowDivider(inset = 0.dp)
                    AddRow("Add a Team", Icons.Rounded.GroupAdd, onAddTeam)
                }
            }

            val invites = data?.invites.orEmpty()
            if (vault.canShare && invites.isNotEmpty()) {
                RowGroup(title = "Invitations") {
                    invites.forEachIndexed { i, invite ->
                        if (i > 0) RowDivider()
                        InviteRow(invite, busy == invite.id,
                                  onShare = { run(invite.id) { onConfirm(store.invitedPerson(invite), invite.role) } },
                                  onCancel = { run(invite.id) { store.cancel(invite, vault); load() } })
                    }
                }
            }
            ErrorText(error)
            if (vault.canLeave) SecondaryButton("Leave Vault", { leaving = true }, tint = Danger)
        }
    }

    removing?.let { m ->
        ConfirmDialog("Remove ${m.email}?",
                      "They lose access straight away, and their apps delete their copy of “${vault.name}” the next time they sync. " +
                          "They may have copied passwords they could see, so change the ones that matter.",
                      "Remove", onConfirm = { run(m.userId) { store.remove(m, vault); removed = m.email; load() } },
                      onDismiss = { removing = null })
    }
    removingTeam?.let { t ->
        ConfirmDialog("Remove ${t.name}?",
                      "Its people lose “${vault.name}” the next time they sync, unless it's shared with them another way. " +
                          "They may have copied passwords they could see, so change the ones that matter.",
                      "Remove", onConfirm = { run(t.id) { store.removeTeam(t.id, vault); removed = t.name; load() } },
                      onDismiss = { removingTeam = null })
    }
    if (leaving) {
        ConfirmDialog("Leave “${vault.name}”?",
                      "It's removed from all your devices. To get it back, someone who manages it has to share it with you again.",
                      "Leave Vault", onConfirm = { run("leave") { store.leave(vault); onDismiss() } }, onDismiss = { leaving = false })
    }
}

@Composable
private fun MemberRow(vault: VaultInfo, m: MemberView, busy: Boolean, onRole: (String) -> Unit, onRemove: () -> Unit) {
    val p = Palette
    val manageable = vault.canShare && !m.isMe && m.role != "owner"
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.lg, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.md)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(if (m.isMe) "${m.email} (you)" else m.email, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            GrantLine(m.grant, m.addedByEmail)
            if (m.person?.keyStatus == Person.KeyStatus.CHANGED) {
                Text("Key changed since you last shared with them", style = MaterialTheme.typography.bodySmall, color = Warning)
            }
            if (m.person != null && !m.isMe) SelectionContainer {
                Text(m.person.fingerprint, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), color = p.muted)
            }
        }
        RoleMenu(m.role, manageable, busy, onRole, onRemove)
    }
}

@Composable
private fun GrantLine(grant: GrantStatus, email: String?) {
    val p = Palette
    val by = email?.let { " by $it" }.orEmpty()
    when (grant) {
        GrantStatus.OWNER -> {}
        GrantStatus.VERIFIED -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(Icons.Rounded.Verified, null, tint = p.accent, modifier = Modifier.size(14.dp))
            Text("Added$by · signed", style = MaterialTheme.typography.bodySmall, color = p.muted)
        }
        GrantStatus.FAILED -> Text("Added$by · signature doesn't match", style = MaterialTheme.typography.bodySmall, color = Danger)
        GrantStatus.UNVERIFIED -> Text("Added$by · not signed", style = MaterialTheme.typography.bodySmall, color = p.muted)
    }
}

@Composable
private fun RoleMenu(role: String, manageable: Boolean, busy: Boolean, onRole: (String) -> Unit, onRemove: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Palette.muted)
    else if (manageable) Box {
        CompactButton(Sharing.roleName(role), { menu = true })
        DropdownMenu(menu, { menu = false }) {
            Sharing.roles.forEach { r -> DropdownMenuItem({ Text(Sharing.roleName(r)) }, onClick = { menu = false; if (r != role) onRole(r) }) }
            DropdownMenuItem({ Text("Remove…", color = Danger) }, onClick = { menu = false; onRemove() })
        }
    } else Tag(Sharing.roleName(role))
}

@Composable
private fun TeamRow(vault: VaultInfo, t: VaultTeamView, busy: Boolean, onRole: (String) -> Unit, onRemove: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.lg, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.md)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(t.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            GrantLine(t.grant, t.addedByEmail)
        }
        RoleMenu(t.role, vault.canShare, busy, onRole, onRemove)
    }
}

@Composable
private fun InviteRow(invite: RemoteInvite, busy: Boolean, onShare: () -> Unit, onCancel: () -> Unit) {
    val p = Palette
    Row(Modifier.fillMaxWidth().padding(start = Space.lg, end = Space.sm, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        Column(Modifier.weight(1f)) {
            Text(invite.email, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${Sharing.roleName(invite.role)} · ${if (invite.user_id != null) "Has set up Pass, ready to share" else "Waiting for them to set up Pass"}",
                 style = MaterialTheme.typography.bodySmall, color = p.muted)
        }
        if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = p.muted)
        else {
            if (invite.user_id != null) CompactButton("Share", onShare, primary = true)
            RoundAction(Icons.Rounded.Close, "Cancel invitation for ${invite.email}", onCancel)
        }
    }
}

/** Organisation vaults are shared only inside it, and its signed record already says whose key is whose. */
@Composable
private fun AddColleagueSheet(store: PassStore, vault: VaultInfo, onBack: () -> Unit) {
    val orgs by store.orgs.collectAsState()
    var people by remember { mutableStateOf<List<OrgPerson>?>(null) }
    var chosen by remember { mutableStateOf<String?>(null) }
    var role by remember { mutableStateOf("editor") }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val org = orgs.firstOrNull { it.id == vault.orgId }?.name ?: "your organisation"
    LaunchedEffect(vault.id) { runCatching { store.colleagues(vault) }.onSuccess { people = it }.onFailure { error = it.message } }

    PassSheet(onBack, "Add a person", "Share “${vault.name}” with someone at $org.") {
        Column(Modifier.padding(horizontal = Space.xl, vertical = Space.md), verticalArrangement = Arrangement.spacedBy(Space.lg)) {
            val found = people
            if (found == null) {
                if (error == null) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = Palette.muted)
            } else if (found.isEmpty()) Notice("Everyone at $org already has this vault. Invite more people in the admin panel on the web.")
            else RowGroup(title = "Person") {
                found.forEachIndexed { i, person ->
                    if (i > 0) RowDivider()
                    Row(Modifier.fillMaxWidth().selectable(chosen == person.user_id, role = Role.RadioButton) { chosen = person.user_id }
                            .padding(Space.lg), verticalAlignment = Alignment.CenterVertically) {
                        Text(person.email, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        if (chosen == person.user_id) Icon(Icons.Rounded.Check, null, tint = Palette.accent, modifier = Modifier.size(20.dp))
                    }
                }
            }
            RoleChoice(role) { role = it }
            ErrorText(error)
            PrimaryButton("Share", {
                val id = chosen ?: return@PrimaryButton
                working = true; error = null
                scope.launch {
                    runCatching { store.shareWithColleague(vault, id, role) }.onSuccess { onBack() }.onFailure { error = it.message }
                    working = false
                }
            }, working = working, enabled = chosen != null)
        }
    }
}

/** Everyone in the team, now and later, can open the vault. */
@Composable
private fun AddTeamSheet(store: PassStore, vault: VaultInfo, onBack: () -> Unit) {
    var teams by remember { mutableStateOf<List<RemoteTeam>?>(null) }
    var chosen by remember { mutableStateOf<String?>(null) }
    var role by remember { mutableStateOf("editor") }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(vault.id) { runCatching { store.teamsFor(vault) }.onSuccess { teams = it }.onFailure { error = it.message } }

    PassSheet(onBack, "Add a team", "Everyone in the team can open “${vault.name}”, and so can people who join it later.") {
        Column(Modifier.padding(horizontal = Space.xl, vertical = Space.md), verticalArrangement = Arrangement.spacedBy(Space.lg)) {
            val found = teams
            if (found == null) {
                if (error == null) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = Palette.muted)
            } else if (found.isEmpty()) Notice("There are no other teams to add. Owners and admins make them in the admin panel on the web.")
            else RowGroup(title = "Team") {
                found.forEachIndexed { i, team ->
                    if (i > 0) RowDivider()
                    Row(Modifier.fillMaxWidth().selectable(chosen == team.id, role = Role.RadioButton) { chosen = team.id }
                            .padding(Space.lg), verticalAlignment = Alignment.CenterVertically) {
                        Text(team.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        val on = chosen == team.id
                        Icon(if (on) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, null,
                             tint = if (on) Palette.accent else Palette.muted, modifier = Modifier.size(22.dp))
                    }
                }
            }
            RoleChoice(role) { role = it }
            ErrorText(error)
            PrimaryButton("Share", {
                val id = chosen ?: return@PrimaryButton
                working = true; error = null
                scope.launch {
                    runCatching { store.shareWithTeam(vault, id, role) }.onSuccess { onBack() }.onFailure { error = it.message }
                    working = false
                }
            }, working = working, enabled = chosen != null)
        }
    }
}

@Composable
private fun AddPersonSheet(store: PassStore, vault: VaultInfo, onBack: () -> Unit, onFound: (Person, String) -> Unit) {
    var email by remember { mutableStateOf("") }
    var role by remember { mutableStateOf("editor") }
    var noAccount by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var sent by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val valid = Regex("""\s*[^\s@]+@[^\s@]+\.[^\s@]+\s*""").matches(email)

    fun find() {
        working = true; error = null
        scope.launch {
            runCatching { store.findPerson(email) }
                .onSuccess { if (it != null) onFound(it, role) else noAccount = true }
                .onFailure { error = it.message }
            working = false
        }
    }

    PassSheet(onBack, "Add a person", "Share “${vault.name}” with someone.") {
        Column(Modifier.padding(horizontal = Space.xl, vertical = Space.md), verticalArrangement = Arrangement.spacedBy(Space.lg)) {
            PassField(email, { email = it; noAccount = false; error = null }, "Email", keyboard = KeyboardType.Email, imeAction = ImeAction.Done,
                      onDone = { if (valid && !noAccount) find() })
            RoleChoice(role) { role = it }
            if (sent) Notice("Invitation sent to ${email.trim()}.")
            else if (noAccount) Notice("${email.trim()} doesn't use VaultSpec Pass yet. We'll email them an invitation. Once they set up Pass, " +
                                       "this vault shows them here, ready for you to compare fingerprints and share.", Icons.Outlined.Info)
            ErrorText(error)
            when {
                sent -> PrimaryButton("Done", onBack)
                noAccount -> PrimaryButton("Send Invitation", {
                    working = true; error = null
                    scope.launch {
                        runCatching { store.invite(email, vault, role) }.onSuccess { sent = true }.onFailure { error = it.message }
                        working = false
                    }
                }, working = working)
                else -> PrimaryButton("Continue", ::find, working = working, enabled = valid)
            }
        }
    }
}

@Composable
private fun ConfirmPersonSheet(store: PassStore, vault: VaultInfo, person: Person, initialRole: String, onBack: () -> Unit) {
    var role by remember { mutableStateOf(initialRole) }
    var checked by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val changed = person.keyStatus == Person.KeyStatus.CHANGED
    val p = Palette

    PassSheet(onBack, "Share “${vault.name}”", "${person.email} · " + when (person.keyStatus) {
        Person.KeyStatus.SAME -> "same key as last time"
        Person.KeyStatus.NEW -> "first share from this device"
        Person.KeyStatus.CHANGED -> "their key has changed"
    }) {
        Column(Modifier.padding(horizontal = Space.xl, vertical = Space.md), verticalArrangement = Arrangement.spacedBy(Space.lg)) {
            if (changed) Notice("Their key is different from the one this device saw before. That happens when someone resets their account, " +
                                "but it's also what an attack would look like. Call them, or meet, and compare the fingerprint below before you share.",
                                Icons.Rounded.GppMaybe, Danger)
            else if (person.keyStatus == Person.KeyStatus.NEW) Notice("For vaults that matter, compare fingerprints with them on a call or in person. " +
                                "If they match, nobody in between, VaultSpec included, can read what you share.")
            RowGroup(title = "Fingerprints") {
                listOf("Theirs" to person.fingerprint, "Yours" to store.myFingerprint).forEachIndexed { i, (label, value) ->
                    if (i > 0) RowDivider()
                    Column(Modifier.fillMaxWidth().padding(horizontal = Space.lg, vertical = 12.dp)) {
                        Text(label, style = MaterialTheme.typography.labelMedium, color = p.muted)
                        SelectionContainer { Text(value, style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace)) }
                    }
                }
            }
            RoleChoice(role) { role = it }
            if (changed) Column(Modifier.card()) { Toggle("I compared fingerprints with them and they match", checked) { checked = it } }
            ErrorText(error)
            PrimaryButton("Share", {
                working = true; error = null
                scope.launch {
                    runCatching { store.share(vault, person, role, checked) }.onSuccess { onBack() }.onFailure { error = it.message }
                    working = false
                }
            }, working = working, enabled = !changed || checked, color = if (changed) Danger else null)
        }
    }
}
