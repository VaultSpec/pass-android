package com.vaultspec.pass.ui

import com.vaultspec.pass.data.OrgRules
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.rounded.GppMaybe
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vaultspec.pass.data.OrgInvite
import com.vaultspec.pass.data.Orgs
import com.vaultspec.pass.data.PassStore
import com.vaultspec.pass.data.VaultGroup
import com.vaultspec.pass.data.accept
import com.vaultspec.pass.data.decline
import com.vaultspec.pass.data.myFingerprint
import kotlinx.coroutines.launch

/*
 * Organisations in the app (business plan B2): invitations, what you're waiting for, and vaults split into personal
 * and work. Creating an organisation and managing its people is in the admin panel on the web.
 */

/** The organisation's logo (a small data: URL, api.md "Organisations"), or its first letter. */
@Composable
fun OrgLogo(name: String, logo: String?, size: Dp = 32.dp) {
    val image = remember(logo) {
        logo?.let { runCatching { Base64.decode(it.substringAfter(','), Base64.DEFAULT).let { b -> BitmapFactory.decodeByteArray(b, 0, b.size) } }.getOrNull() }
    }
    Box(Modifier.size(size).clip(RoundedCornerShape(size * 0.26f)).background(Palette.raised), contentAlignment = Alignment.Center) {
        if (image != null) Image(image.asImageBitmap(), null, Modifier.size(size))
        else Text(name.take(1).uppercase(), style = MaterialTheme.typography.titleMedium)
    }
}

/** "Personal" or the organisation's name, and who can open the vaults under it. */
@Composable
fun VaultGroupHeader(group: VaultGroup, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().semantics(mergeDescendants = true) { heading() }) {
        Text(group.title, style = MaterialTheme.typography.titleSmall, color = Palette.muted)
        Text(group.access, style = MaterialTheme.typography.bodySmall, color = Palette.muted)
    }
}

/** An invitation to answer, or why an organisation's vaults aren't here. Nothing when there's neither. */
@Composable
fun OrgNotices(store: PassStore, onView: (OrgInvite) -> Unit) {
    val invites by store.orgInvites.collectAsState()
    val orgs by store.orgs.collectAsState()
    val held = orgs.filter { !it.isActive || it.problem != null || it.withheld.isNotEmpty() || it.isReadOnly || it.deletionNotice != null }
    if (invites.isEmpty() && held.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        invites.forEach { invite ->
            NoticeRow({ OrgLogo(invite.org_name, invite.logo) }, "${invite.org_name} invited you") { CompactButton("View", { onView(invite) }, primary = true) }
        }
        held.forEach { org ->
            val problem = org.problem
            NoticeRow({ Icon(if (problem != null) Icons.Rounded.GppMaybe else Icons.Outlined.Info, null, tint = if (problem != null) Warning else Palette.muted,
                             modifier = Modifier.size(20.dp)) },
                      when {
                          problem != null -> "${org.name}: $problem"
                          org.deletionNotice != null -> org.deletionNotice!!
                          org.withheld.isNotEmpty() -> "To open ${org.name}'s vaults, ${OrgRules.fix(org.withheld)}."
                          org.isReadOnly -> "${org.readOnlyReason} You can still open and copy everything."
                          org.remote.status == "waiting" -> "Waiting for ${org.name} to confirm you."
                          else -> "${org.name} suspended your access, so its vaults aren't shown."
                      })
        }
    }
}

@Composable
private fun NoticeRow(leading: @Composable () -> Unit, text: String, action: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().cardShape(RoundedCornerShape(Radius.medium)).padding(horizontal = Space.lg, vertical = Space.md),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
        leading()
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        action?.invoke()
    }
}

/** What joining means, then accept or decline; afterwards, the fingerprint to read out. */
@Composable
fun JoinOrgSheet(store: PassStore, invite: OrgInvite, onDismiss: () -> Unit) {
    var accepted by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var declining by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    fun run(action: suspend () -> Unit) {
        working = true; error = null
        scope.launch { runCatching { action() }.onFailure { error = it.message }; working = false }
    }

    PassSheet({ if (!working) onDismiss() }, if (accepted) "You've accepted" else "Join ${invite.org_name}?",
              if (accepted) null else "Invited by ${invite.invited_by} as ${Orgs.roleName(invite.role)}") {
        Column(Modifier.padding(horizontal = Space.xl, vertical = Space.md), verticalArrangement = Arrangement.spacedBy(Space.lg)) {
            if (accepted) {
                Text("Someone at ${invite.org_name} now confirms you. They may ask you to read out your fingerprint:", style = MaterialTheme.typography.bodyMedium)
                SelectionContainer { Text(store.myFingerprint, style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace)) }
                Text("Your work vaults appear here once they have. We'll email you too.", style = MaterialTheme.typography.bodyMedium, color = Palette.muted)
                PrimaryButton("Done", onDismiss)
            } else {
                RowGroup {
                    Meaning(Ph.Briefcase, "You get a private work vault. Colleagues can't see it, but ${invite.org_name}'s owners can open it with the recovery key, for example if you leave.")
                    RowDivider()
                    Meaning(Icons.Outlined.VisibilityOff, "Your personal vaults stay yours. ${invite.org_name} can't open or see them unless you share them.")
                    RowDivider()
                    Meaning(Icons.Rounded.Key, "Its admins can sign you out of VaultSpec Pass on all your devices, for example if one is lost.")
                    RowDivider()
                    Meaning(Icons.Rounded.History, "Its owners, admins and auditors can see when you sign in, and when you open, copy, use or export something from a work vault.")
                }
                ErrorText(error)
                PrimaryButton("Accept", { run { store.accept(invite); accepted = true } }, working = working)
                SecondaryButton("Decline", { if (!working) declining = true }, tint = Danger)
            }
        }
    }
    if (declining) ConfirmDialog("Decline ${invite.org_name}'s invitation?", "To join later, you'll need a new one.", "Decline",
                                 onConfirm = { run { store.decline(invite); onDismiss() } }, onDismiss = { declining = false })
}

@Composable
private fun Meaning(icon: ImageVector, text: String) {
    Row(Modifier.fillMaxWidth().padding(Space.lg), horizontalArrangement = Arrangement.spacedBy(Space.md)) {
        Icon(icon, null, tint = Palette.muted, modifier = Modifier.size(20.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}
