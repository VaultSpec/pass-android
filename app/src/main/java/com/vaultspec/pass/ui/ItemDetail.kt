package com.vaultspec.pass.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.vaultspec.pass.crypto.SshKeys
import com.vaultspec.pass.data.Attachment
import com.vaultspec.pass.data.CardNetwork
import com.vaultspec.pass.data.FieldKind
import com.vaultspec.pass.data.IndianBank
import com.vaultspec.pass.data.promotingLegacyCardType
import com.vaultspec.pass.data.Item
import com.vaultspec.pass.data.ItemPayload
import com.vaultspec.pass.data.ItemType
import com.vaultspec.pass.data.OneTimeCode
import com.vaultspec.pass.data.Passkey
import com.vaultspec.pass.data.PassStore
import com.vaultspec.pass.data.canShare
import com.vaultspec.pass.data.Reported
import com.vaultspec.pass.data.variables
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private const val APP_LINE = "app:"

/** One line on a detail card, whatever it came from: a built-in field, a website or a custom field. */
private data class DetailLine(val id: String, val label: String, val value: String, val kind: FieldKind, val cardNumber: Boolean = false)

/** The item's cards in order: built-in fields, websites, fields without a section, then each named section. */
private fun detailGroups(p: ItemPayload, appName: (String) -> String): List<Pair<String?, List<DetailLine>>> {
    val builtIn = p.filledFields.map { (spec, value) ->
        DetailLine(spec.key, spec.label, value, spec.kind, cardNumber = p.type == ItemType.CARD && spec.key == "number")
    }
    val websites = p.websites.mapIndexed { i, url -> DetailLine("url$i", if (p.websites.size == 1) "Website" else "Website ${i + 1}", url, FieldKind.URL) }
    // Android apps this login fills in, below its websites
    val apps = p.linkedApps.map { pkg -> DetailLine("$APP_LINE$pkg", appName(pkg), pkg, FieldKind.TEXT) }
    val sections = p.customSections.map { (name, fields) ->
        (name.ifEmpty { "Other Fields" } as String?) to fields.filter { it.value.isNotEmpty() }
            .map { DetailLine(it.id, it.label.ifBlank { it.kind.label }, it.value, it.kind) }
    }
    // An Environment's variables: hidden ones reveal like passwords.
    val variables = if (p.type == ItemType.ENVIRONMENT) p.variables.map {
        DetailLine("env:${it.key}", it.key, it.value, if (it.secret) FieldKind.CONCEALED else FieldKind.TEXT)
    } else emptyList()
    return (listOf(null to builtIn, "Variables" to variables, "Websites" to websites, "Linked Apps" to apps) + sections).filter { it.second.isNotEmpty() }
}

@Composable
fun ItemDetail(store: PassStore, item: Item, wide: Boolean, onBack: () -> Unit, onEdit: () -> Unit, onMoved: (Item) -> Unit = {}) {
    val p = item.payload
    val vaults by store.vaults.collectAsState()
    val vault = vaults.firstOrNull { it.id == item.vaultId }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var toast by remember { mutableStateOf<String?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
    LaunchedEffect(toast) { if (toast != null) { delay(1600); toast = null } }
    if (!wide) BackHandler(onBack = onBack)
    val copy = { label: String, value: String -> copySensitive(context, scope, label, value); toast = "$label copied" }
    // An imported "type: Visa" field shows as the Card Type (it moves there when the card is next edited)
    val groups = detailGroups(p.promotingLegacyCardType()) { pkg -> com.vaultspec.pass.autofill.Form.appName(context, pkg) }
    var confirmExport by remember { mutableStateOf(false) }
    val exportKey = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching { context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(p.text("private_key").toByteArray()) } }
            .onSuccess { toast = "Private key saved"; store.report(Reported.COPIED, item) }.onFailure { toast = "Couldn't save the key" }
    }
    val colors = Palette
    val scroll = rememberScrollState()
    var moving by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    var removingPasskey by remember { mutableStateOf<Passkey?>(null) }
    var openingId by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf<Attachment?>(null) }
    val canMove = vault?.canEdit == true && vaults.any { it.canEdit && it.id != item.vaultId }
    /** Downloads and decrypts the file, then hands it to [then]. */
    val withFile = { file: Attachment, then: (java.io.File) -> Unit ->
        if (openingId == null) {
            openingId = file.id
            scope.launch {
                runCatching { store.open(item, file) }.onSuccess(then).onFailure { toast = it.message }
                openingId = null
            }
        }
    }
    val saveFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val file = saving ?: return@rememberLauncherForActivityResult
        saving = null
        uri ?: return@rememberLauncherForActivityResult
        withFile(file) { opened ->
            runCatching { context.contentResolver.openOutputStream(uri, "wt")!!.use { out -> opened.inputStream().use { it.copyTo(out) } } }
                .onSuccess { toast = "Saved ${file.name}" }.onFailure { toast = "Couldn't save the file" }
        }
    }

    if (sharing) ShareItemSheet(store, item, onDismiss = { sharing = false })
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            TopBar(if (scroll.value > 220) p.displayTitle else "", centered = true, divider = scroll.value > 0,
                   navigation = if (wide) null else { { RoundAction(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onBack, bordered = true) } }) {
                if (store.canShare(item)) RoundAction(Icons.Rounded.IosShare, "Share", { sharing = true }, bordered = true)
                if (canMove) RoundAction(Icons.AutoMirrored.Rounded.DriveFileMove, "Move to another vault", { moving = true }, bordered = true)
                if (vault?.canEdit == true) {
                    RoundAction(if (p.favorite) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                                if (p.favorite) "Remove from favorites" else "Add to favorites", {
                        scope.launch { runCatching { store.save(p.withFavorite(!p.favorite), item, item.vaultId) }.onFailure { toast = it.message } }
                    }, tint = if (p.favorite) Favorite else colors.text, bordered = true)
                    CompactButton("Edit", onEdit, icon = Icons.Rounded.Edit, primary = true)
                }
            }
            Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = Space.lg), horizontalAlignment = Alignment.CenterHorizontally) {
                Column(Modifier.widthIn(max = 680.dp).fillMaxWidth().padding(bottom = LocalNavClearance.current + Space.xxl),
                       verticalArrangement = Arrangement.spacedBy(Space.xl)) {
                    Column(Modifier.padding(top = Space.sm), verticalArrangement = Arrangement.spacedBy(Space.lg)) {
                        ItemIcon(p, 72.dp)
                        Text(p.displayTitle, style = MaterialTheme.typography.displaySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                            Tag(p.type.label, icon = p.type.icon, tint = p.type.tint)
                            vault?.let { Tag(it.name, icon = vaultIcon(it.icon)) }
                        }
                    }
                    groups.forEach { (title, lines) ->
                        RowGroup(title = title) {
                            lines.forEachIndexed { i, line ->
                                if (i > 0) RowDivider()
                                DetailRow(line, now, copy) { store.report(it, item) }
                            }
                        }
                    }
                    if (p.passkeys.isNotEmpty()) {
                        RowGroup(title = "Passkeys") {
                            p.passkeys.forEachIndexed { i, key ->
                                if (i > 0) RowDivider()
                                PasskeyRow(key, canEdit = vault?.canEdit == true, onRemove = { removingPasskey = key })
                            }
                        }
                    }
                    if (p.attachments.isNotEmpty()) {
                        RowGroup(title = "Files") {
                            p.attachments.forEachIndexed { i, file ->
                                if (i > 0) RowDivider()
                                FileRow(file, busy = openingId == file.id, onClick = {
                                    withFile(file) { if (!openFile(context, it, file.mime)) toast = "No app here can open ${file.name}" }
                                }) {
                                    RoundAction(Icons.Rounded.SaveAlt, "Save ${file.name}", { saving = file; saveFile.launch(file.name) })
                                    RoundAction(Icons.Rounded.IosShare, "Share ${file.name}", { withFile(file) { shareFile(context, it, file.mime) } })
                                }
                            }
                        }
                    }
                    if (p.notes.isNotBlank()) {
                        RowGroup(title = "Notes") {
                            Text(p.notes, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.fillMaxWidth().padding(Space.lg))
                        }
                    }
                    if (p.type == ItemType.SSH_KEY) {
                        val publicKey = p.text("public_key")
                        val fingerprint = SshKeys.fingerprint(publicKey)
                        val info = SshKeys.describe(publicKey)
                        if (info != null || fingerprint != null) RowGroup(title = "Key") {
                            info?.let { DetailRow(DetailLine("ssh-type", "Type", it, FieldKind.TEXT), now, copy) }
                            if (info != null && fingerprint != null) RowDivider()
                            fingerprint?.let { DetailRow(DetailLine("ssh-fingerprint", "Fingerprint", it, FieldKind.TEXT), now, copy) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                            if (publicKey.isNotBlank()) SecondaryButton("Share Public Key", {
                                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, publicKey.trim())
                                context.startActivity(Intent.createChooser(send, "Share public key"))
                            }, Modifier.weight(1f), icon = Icons.Rounded.IosShare)
                            if (p.text("private_key").isNotBlank()) SecondaryButton("Save Private Key", { confirmExport = true },
                                                                                       Modifier.weight(1f), icon = Icons.Rounded.SaveAlt)
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Lock, null, tint = colors.faint, modifier = Modifier.padding(end = 6.dp).size(12.dp))
                        Text("End-to-end encrypted · version ${item.version}", style = MaterialTheme.typography.bodySmall, color = colors.faint)
                    }
                }
            }
        }
        if (confirmExport) {
            ConfirmDialog("Save the private key to a file?",
                          "Anyone who gets the file can use this key. It's saved without the vault's encryption" +
                              (if (p.text("passphrase").isNotBlank()) " (the key's own passphrase still protects it)." else ".") +
                              " Delete it when you're done.",
                          "Save", onConfirm = { confirmExport = false; exportKey.launch(sshKeyFileName(p.text("public_key"))) },
                          onDismiss = { confirmExport = false })
        }
        removingPasskey?.let { key ->
            ConfirmDialog("Remove this passkey?", "You won't be able to sign in to ${key.rpId} with it. Make sure the account has another way in.",
                          "Remove", onConfirm = {
                              removingPasskey = null
                              scope.launch {
                                  runCatching { store.save(p.withPasskeys(p.passkeys.filter { it.id != key.id }), item, item.vaultId) }
                                      .onSuccess { toast = "Passkey removed" }.onFailure { toast = it.message }
                              }
                          }, onDismiss = { removingPasskey = null })
        }
        if (moving) MoveItemSheet(store, item, onDismiss = { moving = false }, onMoved = { moving = false; onMoved(it) })
        PassSnackbar(toast, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = LocalNavClearance.current + Space.lg))
    }
}

@Composable
private fun PasskeyRow(key: Passkey, canEdit: Boolean, onRemove: () -> Unit) {
    val colors = Palette
    Row(Modifier.fillMaxWidth().padding(start = Space.lg, end = Space.sm, top = 14.dp, bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
        Icon(Icons.Rounded.Key, null, tint = colors.muted, modifier = Modifier.size(20.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            Text(key.rpName.ifBlank { key.rpId }, style = MaterialTheme.typography.bodyLarge)
            val created = runCatching { java.time.Instant.parse(key.created).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
                .format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)) }.getOrNull()
            Text(listOfNotNull(key.userName.ifBlank { null }, created?.let { "Created $it" }).joinToString(" · ").ifBlank { key.rpId },
                 style = MaterialTheme.typography.bodySmall, color = colors.muted)
        }
        if (canEdit) RoundAction(Icons.Rounded.RemoveCircleOutline, "Remove passkey", onRemove)
    }
}

@Composable
private fun DetailRow(line: DetailLine, now: Long, copy: (String, String) -> Unit, report: (Reported) -> Unit = {}) {
    val colors = Palette
    val context = LocalContext.current
    var revealed by remember(line.id) { mutableStateOf(false) }
    val code = if (line.kind == FieldKind.TOTP) remember(line.value) { OneTimeCode.parse(line.value) } else null
    val copyValue = code?.code(now) ?: line.value
    val copyLine = { copy(line.label, copyValue); if (line.kind.secret || line.kind == FieldKind.TOTP) report(Reported.COPIED) }
    val open: (() -> Unit)? = when (line.kind) {
        FieldKind.URL -> { { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(if ("://" in line.value) line.value else "https://${line.value}"))) } } }
        FieldKind.EMAIL -> { { runCatching { context.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:${line.value}"))) } } }
        FieldKind.PHONE -> { { runCatching { context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:${line.value}"))) } } }
        else -> if (line.id.startsWith(APP_LINE)) context.packageManager.getLaunchIntentForPackage(line.value)?.let { launch ->
            { runCatching { context.startActivity(launch) }; Unit }
        } else null
    }

    Row(Modifier.fillMaxWidth().clickable(onClick = copyLine).padding(start = Space.lg, end = Space.sm, top = 14.dp, bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        // The network's or bank's logo beside a Card Type or Bank it names
        val network = if (line.id == "card_type") CardNetwork.named(line.value) else null
        val bank = if (line.id == "bank_name") IndianBank.named(line.value) else null
        if (network != null || bank != null) Box(Modifier.padding(end = Space.md)) {
            network?.let { NetworkLogo(it, 34.dp) } ?: bank?.let { BankLogo(it, 34.dp) }
        }
        Column(Modifier.weight(1f).padding(end = 6.dp), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            Text(line.label, style = MaterialTheme.typography.labelMedium, color = colors.muted)
            when {
                line.kind == FieldKind.TOTP && code != null -> TotpBar(code, now, Modifier.padding(top = 2.dp))
                line.kind == FieldKind.TOTP -> Text("Not a valid setup key", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                line.kind.secret && !revealed -> Text("••••••••••••", style = MonoStyle, color = colors.text)
                line.kind.secret -> Text(
                    if (line.cardNumber) AnnotatedString(ItemPayload.groupCardNumber(line.value)) else passwordAnnotated(line.value),
                    style = MonoStyle, color = colors.text)
                line.kind == FieldKind.DATE -> Text(formatDate(line.value), style = MaterialTheme.typography.bodyLarge)
                line.kind == FieldKind.MONTH_YEAR -> Text(formatMonthYear(line.value), style = MaterialTheme.typography.bodyLarge)
                line.kind == FieldKind.URL || line.kind == FieldKind.EMAIL -> Text(line.value, style = MaterialTheme.typography.bodyLarge, color = Color(0xFF6EA8FF))
                else -> Text(line.value, style = MaterialTheme.typography.bodyLarge,
                             fontFamily = if (line.kind == FieldKind.MULTILINE && line.value.length > 80) FontFamily.Monospace else null)
            }
        }
        if (line.kind.secret) RoundAction(if (revealed) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                          if (revealed) "Hide ${line.label}" else "Show ${line.label}", { if (!revealed) report(Reported.VIEWED); revealed = !revealed })
        open?.let {
            RoundAction(when (line.kind) { FieldKind.EMAIL -> Icons.Rounded.Email; FieldKind.PHONE -> Icons.Rounded.Call; else -> Icons.Rounded.OpenInNew },
                        "Open ${line.label}", it)
        }
        RoundAction(Icons.Outlined.ContentCopy, "Copy ${line.label}", copyLine, tint = colors.text)
    }
}

/** ISO dates ("2027-03-14") in the reader's locale; anything else as typed. */
fun formatDate(value: String): String =
    runCatching { LocalDate.parse(value).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)) }.getOrDefault(value)

/** "2029-08" as "Aug 2029"; anything else as typed. */
fun formatMonthYear(value: String): String =
    runCatching { YearMonth.parse(value).format(DateTimeFormatter.ofPattern("MMM yyyy")) }.getOrDefault(value)
