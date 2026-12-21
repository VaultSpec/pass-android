package com.vaultspec.pass.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.ShoppingBag
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.VideoFile
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.vaultspec.pass.crypto.VSP
import com.vaultspec.pass.data.Attachment
import com.vaultspec.pass.data.Item
import com.vaultspec.pass.data.OrgInfo
import com.vaultspec.pass.data.Orgs
import com.vaultspec.pass.data.PassStore
import com.vaultspec.pass.data.StorageUsage
import com.vaultspec.pass.data.VaultGroup
import com.vaultspec.pass.data.VaultInfo
import com.vaultspec.pass.data.formatBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// ─── Vault icons ─────────────────────────────────────────────────────────────

/** Icons a vault can have, stored by name in its encrypted metadata ("icon"). */
val vaultIcons: List<Pair<String, ImageVector>> = listOf(
    "vault" to Ph.Lock, "personal" to Ph.User, "home" to Ph.House, "family" to Ph.UsersThree, "work" to Ph.Briefcase,
    "finance" to Ph.Bank, "travel" to Ph.AirplaneTilt, "shopping" to Ph.ShoppingBag, "code" to Ph.Code, "shield" to Ph.Shield,
    "star" to Ph.Star, "folder" to Ph.Folder,
)

fun vaultIcon(name: String): ImageVector = vaultIcons.firstOrNull { it.first == name }?.second ?: Ph.Folder

@Composable
fun VaultBadge(vault: VaultInfo?, size: Dp = 44.dp, selected: Boolean = false) {
    val p = Palette
    Box(Modifier.size(size).clip(CircleShape).background(if (selected) p.accent else p.raised), contentAlignment = Alignment.Center) {
        Icon(vault?.let { vaultIcon(it.icon) } ?: Ph.SquaresFour, null, tint = if (selected) p.onAccent else p.text,
             modifier = Modifier.size(size * 0.5f))
    }
}

// ─── Switching vaults ────────────────────────────────────────────────────────

/** The pill at the top of the list: which vault is showing. */
@Composable
fun VaultSwitcher(store: PassStore, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val vaults by store.vaults.collectAsState()
    val selectedId by store.selectedVault.collectAsState()
    val selected = vaults.firstOrNull { it.id == selectedId }
    val p = Palette
    Row(modifier.height(44.dp).clip(Pill).clickable(onClick = onClick).padding(end = Space.sm),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        VaultBadge(selected, 36.dp)
        Column(Modifier.weight(1f, fill = false)) {
            Text(selected?.name ?: "All Vaults", style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "Switch vault", tint = p.muted,
             modifier = Modifier.size(20.dp).padding(top = 2.dp))
    }
}

@Composable
fun VaultPickerSheet(store: PassStore, items: List<Item>, onDismiss: () -> Unit, onManage: () -> Unit) {
    val vaults by store.vaults.collectAsState()
    val selected by store.selectedVault.collectAsState()
    val orgs by store.orgs.collectAsState()
    val p = Palette
    val check = @Composable { on: Boolean -> if (on) Icon(Icons.Rounded.Check, "Selected", tint = p.text) }
    PassSheet(onDismiss, "Vaults", "Show one vault, or everything you can see.") {
        SheetRow("All Vaults", "${items.size} item${if (items.size == 1) "" else "s"}", { store.selectVault(null); onDismiss() },
                 { check(selected == null) }) { VaultBadge(null) }
        val groups = Orgs.groups(vaults, orgs)
        groups.forEach { group ->
            if (groups.size > 1) VaultGroupHeader(group, Modifier.padding(start = Space.xl, end = Space.xl, top = Space.lg, bottom = Space.xs))
            group.vaults.forEach { v ->
                val count = items.count { it.vaultId == v.id }
                SheetRow(v.name, "${v.roleLabel} · $count item${if (count == 1) "" else "s"}", { store.selectVault(v.id); onDismiss() },
                         { check(selected == v.id) }) { VaultBadge(v) }
            }
        }
        SheetRow("Manage Vaults", "Create, rename or delete vaults", onManage) { IconDisc(Icons.Rounded.Settings, size = 44.dp) }
    }
}

// ─── Managing vaults ─────────────────────────────────────────────────────────

@Composable
fun VaultsScreen(store: PassStore, onBack: () -> Unit) {
    val vaults by store.vaults.collectAsState()
    val items by store.items.collectAsState()
    var editing by remember { mutableStateOf<VaultInfo?>(null) }
    var sharing by remember { mutableStateOf<VaultInfo?>(null) }
    var creating by remember { mutableStateOf<VaultGroup?>(null) }
    val orgs by store.orgs.collectAsState()
    var usage by remember { mutableStateOf<StorageUsage?>(null) }
    val scroll = rememberScrollState()
    val p = Palette
    BackHandler(onBack = onBack)
    LaunchedEffect(vaults) { usage = runCatching { store.storageUsage() }.getOrNull() }

    Column(Modifier.fillMaxSize().spotlight().safeDrawingPadding()) {
        TopBar("Vaults", centered = true, divider = scroll.value > 0,
               navigation = { RoundAction(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onBack, bordered = true) })
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = Space.lg), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = 680.dp).fillMaxWidth().padding(top = Space.sm, bottom = Space.xxl),
                   verticalArrangement = Arrangement.spacedBy(Space.xl)) {
                Text("Each vault has its own key. Items in one vault can't be read with another's.",
                     style = MaterialTheme.typography.bodyMedium, color = p.muted)
                val groups = Orgs.groups(vaults, orgs)
                groups.forEach { group ->
                    Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                        if (groups.size > 1) VaultGroupHeader(group, Modifier.padding(horizontal = 6.dp))
                        RowGroup(title = if (groups.size > 1) null else "Your vaults") {
                            group.vaults.forEachIndexed { i, v ->
                                if (i > 0) RowDivider()
                                val count = items.count { it.vaultId == v.id }
                                Row(Modifier.fillMaxWidth().clickable(enabled = v.canRename) { editing = v }.padding(horizontal = Space.lg, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                                    VaultBadge(v)
                                    Column(Modifier.weight(1f)) {
                                        Text(v.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${v.roleLabel} · $count item${if (count == 1) "" else "s"}", style = MaterialTheme.typography.bodySmall,
                                             color = p.muted)
                                    }
                                    if (!v.isPrivateWork) Box {
                                        RoundAction(Ph.UsersThree, if (v.canShare) "Share ${v.name}" else "People in ${v.name}", { sharing = v },
                                                    tint = if (v.invitesReady > 0) p.accent else p.muted)
                                        if (v.invitesReady > 0) Box(Modifier.align(Alignment.TopEnd).size(16.dp).clip(CircleShape).background(p.accent),
                                                                    contentAlignment = Alignment.Center) {
                                            Text("${v.invitesReady}", style = MaterialTheme.typography.labelSmall, color = p.onAccent)
                                        }
                                    }
                                    if (v.canRename) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = p.faint, modifier = Modifier.size(18.dp))
                                }
                            }
                            if (group.org?.canCreateVaults != false) {
                                RowDivider(inset = 0.dp)
                                AddRow(if (group.org == null) "New Vault" else "New Work Vault") { creating = group }
                            }
                        }
                    }
                }
                usage?.let { u ->
                    RowGroup(title = "File storage") {
                        Column(Modifier.padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("${formatBytes(u.used)} of ${formatBytes(u.limit)}", style = MaterialTheme.typography.bodyLarge,
                                     modifier = Modifier.weight(1f))
                                Text("Up to ${formatBytes(u.max_file_size)} a file", style = MaterialTheme.typography.bodySmall, color = p.muted)
                            }
                            LinearProgressIndicator(progress = { (u.used.toFloat() / u.limit.coerceAtLeast(1)).coerceIn(0f, 1f) },
                                                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(Pill), color = p.accent,
                                                    trackColor = p.raised, drawStopIndicator = {})
                            Text("Files in the vaults you own. They're encrypted on your device before upload.",
                                 style = MaterialTheme.typography.bodySmall, color = p.muted)
                        }
                    }
                }
            }
        }
    }

    creating?.let { group -> VaultEditSheet(store, null, onDismiss = { creating = null }, org = group.org) }
    editing?.let { v -> VaultEditSheet(store, v, onDismiss = { editing = null }) }
    sharing?.let { v -> SharingSheet(store, v, onDismiss = { sharing = null }) }
}

/** New vault ([vault] null; [org]: the organisation it belongs to), or rename / change icon / delete an existing one. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VaultEditSheet(store: PassStore, vault: VaultInfo?, onDismiss: () -> Unit, org: OrgInfo? = null, onCreated: (String) -> Unit = {}) {
    var name by remember { mutableStateOf(vault?.name ?: "") }
    var icon by remember { mutableStateOf(vault?.icon?.ifBlank { null } ?: if (vault == null) "vault" else "folder") }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    val items by store.items.collectAsState()
    val scope = rememberCoroutineScope()
    val p = Palette

    PassSheet(onDismiss, if (vault != null) "Edit vault" else org?.let { "New vault at ${it.name}" } ?: "New vault",
              if (vault != null) null
              else org?.let { "It belongs to ${it.name}: its owners can open it, and only people in the organisation can be added." }
                  ?: "A separate space with its own encryption key.") {
        Column(Modifier.padding(horizontal = Space.xl, vertical = Space.md), verticalArrangement = Arrangement.spacedBy(Space.lg)) {
            PassField(name, { name = it; error = null }, "Name")
            Text("Icon", style = MaterialTheme.typography.labelMedium, color = p.muted, modifier = Modifier.padding(start = Space.lg))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                vaultIcons.forEach { (key, image) ->
                    val on = key == icon
                    Box(Modifier.size(48.dp).clip(CircleShape).background(if (on) p.accent else p.raised)
                            .then(if (on) Modifier else Modifier.border(edgeLight(), CircleShape))
                            .clickable { icon = key }, contentAlignment = Alignment.Center) {
                        Icon(image, key, tint = if (on) p.onAccent else p.text, modifier = Modifier.size(22.dp))
                    }
                }
            }
            ErrorText(error)
            PrimaryButton(if (vault == null) "Create Vault" else "Save", {
                working = true; error = null
                scope.launch {
                    runCatching {
                        if (vault == null) onCreated(store.createVault(name, icon, org)) else store.updateVault(vault, name, icon)
                    }.onSuccess { onDismiss() }.onFailure { error = it.message }
                    working = false
                }
            }, working = working, enabled = name.isNotBlank())
            if (vault?.canDelete == true) {
                SecondaryButton("Delete Vault", { confirmDelete = true }, icon = Icons.Outlined.Delete, tint = Danger)
            }
        }
    }

    if (confirmDelete && vault != null) {
        val count = items.count { it.vaultId == vault.id }
        ConfirmDialog("Delete ${vault.name}?",
                      "Its $count item${if (count == 1) "" else "s"} and their files are deleted for everyone who can see this vault. This can't be undone.",
                      "Delete", onConfirm = {
                          confirmDelete = false
                          scope.launch { runCatching { store.deleteVault(vault) }.onSuccess { onDismiss() }.onFailure { error = it.message } }
                      }, onDismiss = { confirmDelete = false })
    }
}

/** Moves an item to another vault you can edit. */
@Composable
fun MoveItemSheet(store: PassStore, item: Item, onDismiss: () -> Unit, onMoved: (Item) -> Unit) {
    val vaults by store.vaults.collectAsState()
    val orgs by store.orgs.collectAsState()
    var working by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val p = Palette
    PassSheet({ if (working == null) onDismiss() }, "Move to vault", "It's re-encrypted with the other vault's key. Its files go with it.") {
        vaults.filter { it.canEdit && it.id != item.vaultId }.forEach { v ->
            SheetRow(v.name, orgs.firstOrNull { it.id == v.orgId }?.let { "${it.name} · ${v.roleLabel}" } ?: v.roleLabel, {
                if (working != null) return@SheetRow
                working = v.id; error = null
                scope.launch {
                    runCatching { store.move(item, v.id) }.onSuccess(onMoved).onFailure { error = it.message }
                    working = null
                }
            }, trailing = { if (working == v.id) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = p.text) }) {
                VaultBadge(v)
            }
        }
        error?.let { Box(Modifier.padding(horizontal = Space.xl, vertical = Space.sm)) { ErrorText(it) } }
    }
}

// ─── Files ───────────────────────────────────────────────────────────────────

fun fileIcon(mime: String, name: String = ""): ImageVector = when {
    mime.startsWith("image/") -> Icons.Rounded.Image
    mime == "application/pdf" || name.endsWith(".pdf", true) -> Icons.Rounded.PictureAsPdf
    mime.startsWith("video/") -> Icons.Rounded.VideoFile
    mime.startsWith("audio/") -> Icons.Rounded.AudioFile
    mime.startsWith("text/") || "document" in mime || "msword" in mime -> Icons.Rounded.Description
    "zip" in mime || "compressed" in mime || "tar" in mime -> Icons.Rounded.FolderZip
    else -> Icons.Rounded.InsertDriveFile
}

/** One attached file: icon, name, size, and trailing actions. */
@Composable
fun FileRow(file: Attachment, subtitle: String? = null, busy: Boolean = false, onClick: (() -> Unit)? = null,
            actions: @Composable () -> Unit = {}) {
    val p = Palette
    Row(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(start = Space.lg, end = Space.sm, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(p.raised), contentAlignment = Alignment.Center) {
            if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = p.text)
            else Icon(fileIcon(file.mime, file.name), null, tint = p.text, modifier = Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(file.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle ?: formatBytes(file.size), style = MaterialTheme.typography.bodySmall, color = p.muted)
        }
        actions()
    }
}

/** Reads a file picked with the system picker, refusing anything over the 25 MB limit before loading it. */
suspend fun readPickedFile(context: Context, uri: Uri): Result<PassStore.NewFile> = withContext(Dispatchers.IO) {
    runCatching {
        val resolver = context.contentResolver
        var name = "File"
        var size = -1L
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { c.getString(it) }?.let { name = it }
                c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !c.isNull(it) }?.let { size = c.getLong(it) }
            }
        }
        val limit = VSP.ATTACHMENT_MAX_BYTES
        require(size <= limit) { "“$name” is over 25 MB." }
        val bytes = resolver.openInputStream(uri)?.use { it.readNBytes((limit + 1).toInt()) } ?: error("Couldn't open “$name”.")
        require(bytes.size <= limit) { "“$name” is over 25 MB." }
        val mime = resolver.getType(uri)
            ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
            ?: "application/octet-stream"
        PassStore.NewFile(name, mime, bytes)
    }
}

private fun contentUri(context: Context, file: File): Uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)

/** Opens a decrypted file in another app; false if no app can open it. */
fun openFile(context: Context, file: File, mime: String): Boolean {
    val view = Intent(Intent.ACTION_VIEW).setDataAndType(contentUri(context, file), mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    return try { context.startActivity(Intent.createChooser(view, file.name)); true } catch (e: ActivityNotFoundException) { false }
}

fun shareFile(context: Context, file: File, mime: String) {
    val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, contentUri(context, file))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, "Share ${file.name}"))
}
