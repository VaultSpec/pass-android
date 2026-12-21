package com.vaultspec.pass.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Casino
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.style.TextOverflow
import com.vaultspec.pass.data.ServiceDirectory
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.vaultspec.pass.crypto.SshKeys
import com.vaultspec.pass.data.Attachment
import com.vaultspec.pass.data.CustomField
import com.vaultspec.pass.data.EnvVariable
import com.vaultspec.pass.data.CardNetwork
import com.vaultspec.pass.data.FieldKind
import com.vaultspec.pass.data.IndianBank
import com.vaultspec.pass.data.VaultSpecDomain
import com.vaultspec.pass.data.promotingLegacyCardType
import com.vaultspec.pass.data.FieldSpec
import com.vaultspec.pass.data.Item
import com.vaultspec.pass.data.ItemPayload
import com.vaultspec.pass.data.ItemType
import com.vaultspec.pass.data.OneTimeCode
import com.vaultspec.pass.data.Orgs
import com.vaultspec.pass.data.PassStore
import com.vaultspec.pass.data.formatBytes
import com.vaultspec.pass.data.variables
import com.vaultspec.pass.data.withVariables
import java.time.Instant
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.format.TextStyle
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** An Environment variable being edited. */
private data class VariableDraft(val id: String, val variable: EnvVariable)

private fun keyboardFor(kind: FieldKind, key: String = "") = when {
    key in setOf("number", "port") || kind == FieldKind.NUMBER -> KeyboardType.Number
    key in setOf("cvv", "pin") -> KeyboardType.NumberPassword
    kind == FieldKind.EMAIL -> KeyboardType.Email
    kind == FieldKind.PHONE -> KeyboardType.Phone
    kind == FieldKind.URL -> KeyboardType.Uri
    else -> KeyboardType.Text
}

/**
 * Which secrets get a "generate" button: things people choose, not numbers they're given. An SSH key's passphrase
 * is the one its file was already encrypted with, so it isn't generated either (the key itself is, from the editor).
 */
private fun generatable(spec: FieldSpec) =
    spec.kind == FieldKind.CONCEALED && spec.key !in setOf("number", "cvv", "pin", "account_number", "passphrase")

private val placeholders = mapOf(
    "username" to "name@example.com", "totp" to "Setup key or otpauth:// link", "expiry" to "08/29", "key_type" to "Bearer, OAuth, Access Key…",
    "hostname" to "api.example.com", "db_type" to "PostgreSQL", "port" to "5432", "security" to "WPA3", "url" to "https://server.example.com",
    "private_key" to "-----BEGIN OPENSSH PRIVATE KEY-----", "passphrase" to "Only if the key file has one", "public_key" to "ssh-ed25519 AAAA…", "expires" to "YYYY-MM-DD", "birthday" to "YYYY-MM-DD", "issued" to "YYYY-MM-DD",
    "network" to "Ethereum", "address" to "0x…", "recovery_phrase" to "12 or 24 words", "imap_server" to "imap.example.com",
    "smtp_server" to "smtp.example.com", "email" to "name@example.com",
)

/** Card Type shows the network read from the number; Bank invites a pick. */
private fun cardPlaceholder(type: ItemType, key: String, values: Map<String, String>): String? = when {
    type == ItemType.CARD && key == "card_type" ->
        CardNetwork.detect(values["number"].orEmpty())?.let { "${it.label} (from the number)" } ?: "Choose or type"
    CardChoices.applies(key, type) && key == "bank_name" -> "Choose or type a bank"
    else -> null
}

/** A known service offered while naming a login: its icon, name and website. */
@Composable
private fun ServiceSuggestionRow(service: ServiceDirectory.Service, onPick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onPick).padding(horizontal = Space.lg, vertical = Space.md),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
        ServiceIcon(listOf(service.domain, service.name), 36.dp) { Monogram(service.name, 36.dp) }
        Text(service.name, style = MaterialTheme.typography.titleMedium, color = Palette.text, maxLines = 1,
             overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text(service.domain, style = MaterialTheme.typography.bodySmall, color = Color(0xFF22B566), maxLines = 1)
    }
}

private fun customPlaceholder(kind: FieldKind) = when (kind) {
    FieldKind.TOTP -> "Setup key or otpauth:// link"
    FieldKind.DATE -> "YYYY-MM-DD"
    FieldKind.MONTH_YEAR -> "YYYY-MM"
    FieldKind.URL -> "https://"
    else -> "Value"
}

/** Where a generated password or picked date goes: a built-in field key, or a custom field id. */
private sealed interface Target {
    data class BuiltIn(val key: String) : Target
    data class Custom(val id: String) : Target
}

/** A section while editing: an id that survives renames, and the name shown above its card. */
private data class SectionDraft(val id: String, val name: String)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ItemEditScreen(store: PassStore, item: Item?, type: ItemType, codeLink: String? = null, prefill: Map<String, String> = emptyMap(),
                   onDone: (Item?) -> Unit) {
    // An imported "type: Visa" field becomes the Card Type when the card is edited
    val base = item?.payload?.promotingLegacyCardType() ?: ItemPayload.new(type)
    val vaults by store.vaults.collectAsState()
    val orgs by store.orgs.collectAsState()
    var title by remember { mutableStateOf(base.title) }
    val values = remember {
        mutableStateMapOf<String, String>().apply {
            type.fields.forEach { put(it.key, base.text(it.key)) }
            if (item == null) prefill.forEach { (key, value) -> if (type.fields.any { it.key == key }) put(key, value) }
        }
    }
    val urls = remember { (base.websites.ifEmpty { if (type == ItemType.LOGIN) listOf("") else emptyList() }).toMutableStateList() }
    // Android apps the login fills in, kept with the websites when saved
    val apps = remember { base.linkedApps.toMutableStateList() }
    // Fields from other apps may lack an id; give them one so they can be edited individually
    val custom = remember {
        base.customFields.map { if (it.id.isBlank()) CustomField(JsonObject(it.raw + ("id" to JsonPrimitive(UUID.randomUUID().toString())))) else it }
            .toMutableStateList()
    }
    val sections = remember {
        custom.map { it.section }.filter { it.isNotEmpty() }.distinct().map { SectionDraft(UUID.randomUUID().toString(), it) }.toMutableStateList()
    }
    val fieldSection = remember {
        mutableStateMapOf<String, String>().apply {
            custom.forEach { field -> put(field.id, sections.firstOrNull { it.name == field.section }?.id ?: "") }
        }
    }
    var notes by remember { mutableStateOf(base.notes) }
    // An Environment's variables while edited; each row keeps an id while its name is typed.
    val variables = remember { base.variables.map { VariableDraft(UUID.randomUUID().toString(), it) }.toMutableStateList() }
    var favorite by remember { mutableStateOf(base.favorite) }
    var vaultId by remember {
        mutableStateOf(item?.vaultId ?: store.selectedVault.value?.takeIf { id -> vaults.any { it.id == id && it.canEdit } }
                       ?: vaults.firstOrNull { it.canEdit }?.id ?: "")
    }
    val keptFiles = remember { base.attachments.toMutableStateList() }
    val newFiles = remember { mutableStateListOf<PassStore.NewFile>() }
    var generateFor by remember { mutableStateOf<Target?>(null) }
    var pickDateFor by remember { mutableStateOf<Target?>(null) }
    var pickMonthFor by remember { mutableStateOf<Target?>(null) }
    var addFieldTo by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    // SSH keys: the public key filled in from the private key, so it can follow later edits until the user changes it
    var autoPublicKey by remember { mutableStateOf("") }
    var generatingKey by remember { mutableStateOf(false) }
    var confirmReplaceKey by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val newFieldIds = remember { mutableStateListOf<String>() }
    val newSectionIds = remember { mutableStateListOf<String>() }
    val scope = rememberCoroutineScope()
    val titleFocus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    // Known sites offered while naming a login, like the Apple apps: picking one fills the name and website
    var titleFocused by remember { mutableStateOf(false) }
    var pickedService by remember { mutableStateOf<String?>(null) }
    var directoryLoaded by remember { mutableStateOf(false) }
    LaunchedEffect(type) {
        if (type == ItemType.LOGIN) { withContext(Dispatchers.IO) { ServiceDirectory.load(context) }; directoryLoaded = true }
    }
    val suggestions = remember(title, directoryLoaded, pickedService, urls.toList()) {
        if (type != ItemType.LOGIN || !directoryLoaded || pickedService == title) emptyList()
        else ServiceDirectory.search(title).let { found ->
            // Nothing to suggest when the name already is the top match and its website is filled in
            val top = found.firstOrNull()
            if (top != null && top.name == title && urls.any { top.domain in it }) emptyList() else found
        }
    }
    val showNoMatchHint = type == ItemType.LOGIN && pickedService == null && directoryLoaded && suggestions.isEmpty() &&
        title.trim().length >= 3 && urls.all { it.isBlank() }
    fun pick(service: ServiceDirectory.Service) {
        pickedService = service.name
        title = service.name
        focusManager.clearFocus()
        val filled = urls.map { it.trim() }
        if (filled.none { it.contains(service.domain, ignoreCase = true) }) {
            val empty = filled.indexOfFirst { it.isEmpty() }
            if (empty >= 0) urls[empty] = service.website else urls.add(0, service.website)
        }
    }
    val scroll = rememberScrollState()
    val colors = Palette
    BackHandler { onDone(null) }
    LaunchedEffect(Unit) { if (item == null) runCatching { titleFocus.requestFocus() } }

    fun set(target: Target, value: String) = when (target) {
        is Target.BuiltIn -> values[target.key] = value
        is Target.Custom -> custom.indexOfFirst { it.id == target.id }.takeIf { it >= 0 }?.let { custom[it] = custom[it].with(value = value) }
    }

    /** A scanned or pasted setup: fills the field, then the item's blank name fields from the link's label. */
    fun applyCode(target: Target, link: String) {
        set(target, link)
        if (!link.trim().startsWith("otpauth://", ignoreCase = true)) return
        val (issuer, account) = OneTimeCode.label(link)
        if (type == ItemType.ONE_TIME_CODE) {
            if (values["issuer"].isNullOrBlank() && issuer.isNotBlank()) values["issuer"] = issuer
        } else if (title.isBlank() && issuer.isNotBlank()) title = issuer
        if (type.fields.any { it.key == "username" } && values["username"].isNullOrBlank() && account.isNotBlank()) values["username"] = account
    }
    remember { codeLink?.let { applyCode(Target.BuiltIn("totp"), it) }; true }
    var scanFor by remember { mutableStateOf<Target?>(null) }
    var scanSheet by remember { mutableStateOf(false) }
    val scanner = rememberCodeScanner(onResult = { link -> scanFor?.let { applyCode(it, link) }; scanFor = null },
                                      onError = { error = it; scanFor = null })

    /** Why the item's one-time code setups can't be saved, if one can't. */
    fun codeProblem(): String? = (type.fields.filter { it.kind == FieldKind.TOTP }.map { values[it.key].orEmpty() } +
                                  custom.filter { it.kind == FieldKind.TOTP }.map { it.value }).firstNotNullOfOrNull(OneTimeCode::problem)

    /** A new private key text: fill in the public key from it unless the user typed their own. */
    fun setPrivateKey(input: String) {
        val text = SshKeys.normalize(input)
        values["private_key"] = text
        val derived = runCatching { SshKeys.parse(text).publicKey }.getOrNull() ?: return
        val public = values["public_key"].orEmpty()
        if (public.isBlank() || public == autoPublicKey) { values["public_key"] = derived; autoPublicKey = derived }
    }

    val addFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        scope.launch {
            for (uri in uris) {
                if (keptFiles.size + newFiles.size >= 50) { error = "An item can have up to 50 files."; break }
                readPickedFile(context, uri).onSuccess { newFiles.add(it); error = null }.onFailure { error = it.message }
            }
        }
    }

    val importKey = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        readKeyFile(context, uri).onSuccess { setPrivateKey(it); error = null }.onFailure { error = it.message }
    }

    fun current(target: Target) = when (target) {
        is Target.BuiltIn -> values[target.key].orEmpty()
        is Target.Custom -> custom.firstOrNull { it.id == target.id }?.value.orEmpty()
    }

    generateFor?.let { target ->
        GeneratorScreen(onClose = { generateFor = null }, onUse = { set(target, it); generateFor = null })
        return
    }

    /** Custom fields with their section names applied, unsectioned first, then section by section. */
    fun finalFields(): List<CustomField> {
        val order = listOf("") + sections.map { it.id }
        val names = sections.associate { it.id to it.name.trim() }
        return custom.sortedBy { order.indexOf(fieldSection[it.id] ?: "").coerceAtLeast(0) }
            .map { it.with(section = names[fieldSection[it.id]].orEmpty()) }
    }

    val canSave = !working && (title.isNotBlank() || urls.any { it.isNotBlank() } ||
        (type == ItemType.ONE_TIME_CODE && (values["issuer"].orEmpty().isNotBlank() || values["totp"].orEmpty().isNotBlank())))
    val save = save@{
        codeProblem()?.let { error = it; return@save }
        if (type == ItemType.ENVIRONMENT) EnvVariable.keysProblem(variables.map { it.variable.key })?.let { error = it; return@save }
        working = true; error = null
        scope.launch {
            // An SSH key's type is kept for display, read from its public key
            val extra = if (type == ItemType.SSH_KEY) mapOf("key_type" to (SshKeys.keyType(values["public_key"].orEmpty()) ?: "")) else emptyMap()
            val removed = base.attachments.filter { old -> keptFiles.none { it.id == old.id } }
            runCatching {
                val edited = base.edited(title, values.toMap() + extra, urls.toList() + apps.map { ItemPayload.APP_SCHEME + it }, notes, favorite, finalFields())
                store.save(if (type == ItemType.ENVIRONMENT) edited.withVariables(variables.map { it.variable }) else edited, item, vaultId,
                           newFiles.toList(), removed)
            }
                .onSuccess { onDone(it) }.onFailure { error = it.message }
            working = false
        }
    }

    @Composable
    fun CustomFieldRows(sectionId: String) {
        val fields = custom.filter { (fieldSection[it.id] ?: "") == sectionId }
        fields.forEachIndexed { n, field -> key(field.id) {
            if (n > 0) RowDivider()
            val labelFocus = remember(field.id) { FocusRequester() }
            val update = { changed: CustomField -> custom.indexOfFirst { it.id == field.id }.takeIf { it >= 0 }?.let { custom[it] = changed } }
            FormRow(field.label, field.value, { update(field.with(value = it)) }, placeholder = customPlaceholder(field.kind),
                    secret = field.kind.secret, multiline = field.kind == FieldKind.MULTILINE,
                    monospace = field.kind == FieldKind.TOTP, keyboard = keyboardFor(field.kind),
                    labelEditor = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(field.kind.icon, null, tint = colors.faint, modifier = Modifier.size(13.dp))
                            BasicTextField(field.label, { update(field.with(label = it)) }, singleLine = true, cursorBrush = SolidColor(Accent),
                                           textStyle = MaterialTheme.typography.labelMedium.copy(color = colors.muted),
                                           modifier = Modifier.weight(1f).focusRequester(labelFocus))
                        }
                    }) {
                if (field.kind == FieldKind.CONCEALED) RoundAction(Icons.Rounded.Casino, "Generate", { generateFor = Target.Custom(field.id) })
                if (field.kind == FieldKind.TOTP) RoundAction(Icons.Rounded.QrCodeScanner, "Scan QR code", { scanFor = Target.Custom(field.id); scanSheet = true })
                if (field.kind == FieldKind.DATE) RoundAction(Icons.Rounded.Event, "Pick a date", { pickDateFor = Target.Custom(field.id) })
                if (field.kind == FieldKind.MONTH_YEAR) RoundAction(Icons.Rounded.CalendarMonth, "Pick a month", { pickMonthFor = Target.Custom(field.id) })
                RoundAction(Icons.Rounded.RemoveCircleOutline, "Remove field", {
                    custom.removeAll { it.id == field.id }; fieldSection.remove(field.id)
                })
            }
            if (field.kind == FieldKind.TOTP && OneTimeCode.problem(field.value) != null) {
                Box(Modifier.padding(start = 14.dp, bottom = 10.dp)) { ErrorText(OneTimeCode.problem(field.value)) }
            }
            LaunchedEffect(field.id) { if (field.id in newFieldIds) { runCatching { labelFocus.requestFocus() }; newFieldIds.remove(field.id) } }
        } }
        if (fields.isNotEmpty()) RowDivider(inset = 0.dp)
        AddRow("Add Field") { addFieldTo = sectionId }
    }

    Column(Modifier.fillMaxSize().spotlight().safeDrawingPadding().imePadding()) {
        TopBar(if (item == null) "New ${type.label}" else "Edit ${type.label}", centered = true, divider = scroll.value > 0,
               navigation = { RoundAction(Icons.Rounded.Close, "Cancel", { onDone(null) }, bordered = true) }) {
            CompactButton(if (working) (if (newFiles.isNotEmpty()) "Uploading…" else "Saving…") else "Save", { save() }, primary = true,
                          enabled = canSave)
        }
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = Space.lg), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = 680.dp).fillMaxWidth().padding(top = Space.sm, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(Space.xl)) {
                Column(verticalArrangement = Arrangement.spacedBy(Space.lg)) {
                    when {
                        type == ItemType.LOGIN && urls.any(VaultSpecDomain::matches) -> LogoCircle(72.dp)
                        type == ItemType.LOGIN -> ServiceIcon(urls.toList() + title, 72.dp) {
                            if (title.isNotBlank()) Monogram(title, 72.dp) else TypeTile(type, 72.dp)
                        }
                        type == ItemType.CARD -> CardIcon(CardNetwork.named(values["card_type"].orEmpty()) ?: CardNetwork.detect(values["number"].orEmpty()),
                                                          IndianBank.named(values["bank_name"].orEmpty()) ?: IndianBank.mentioned(title), 72.dp)
                        type == ItemType.BANK_ACCOUNT -> (IndianBank.named(values["bank_name"].orEmpty()) ?: IndianBank.mentioned(title))
                            ?.let { BankLogo(it, 72.dp) } ?: TypeTile(type, 72.dp)
                        else -> TypeTile(type, 72.dp)
                    }
                    Box(Modifier.fillMaxWidth()) {
                        if (title.isEmpty()) Text(if (type == ItemType.LOGIN) "Title (e.g. GitHub)" else "Title",
                                                  style = MaterialTheme.typography.displaySmall, color = colors.faint)
                        BasicTextField(title, { title = it; if (it != pickedService) pickedService = null }, singleLine = true,
                                       cursorBrush = SolidColor(Accent),
                                       textStyle = MaterialTheme.typography.displaySmall.copy(color = colors.text),
                                       keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                       keyboardActions = KeyboardActions(onDone = {
                                           suggestions.firstOrNull()?.let(::pick) ?: focusManager.clearFocus()
                                       }),
                                       modifier = Modifier.fillMaxWidth().focusRequester(titleFocus).onFocusChanged { titleFocused = it.isFocused })
                    }
                    if (type == ItemType.LOGIN && titleFocused && suggestions.isNotEmpty()) {
                        RowGroup {
                            suggestions.forEachIndexed { i, service ->
                                if (i > 0) RowDivider()
                                ServiceSuggestionRow(service) { pick(service) }
                            }
                        }
                    } else if (showNoMatchHint) {
                        Text("Not a known site. Add its address under Websites.", style = MaterialTheme.typography.bodyMedium,
                             color = colors.muted)
                    }
                }

                if (type == ItemType.SSH_KEY) {
                    val hasKey = values["private_key"].orEmpty().isNotBlank()
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                        SecondaryButton(if (hasKey) "New Key" else "Generate Key", {
                            if (hasKey) confirmReplaceKey = true else generatingKey = true
                        }, Modifier.weight(1f), icon = Icons.Rounded.Key)
                        SecondaryButton("Import File", { importKey.launch(arrayOf("*/*")) }, Modifier.weight(1f), icon = Icons.Rounded.FileOpen)
                    }
                }

                if (type.fields.isNotEmpty()) {
                    RowGroup(title = "Details") {
                        type.fields.forEachIndexed { i, spec ->
                            if (i > 0) RowDivider()
                            val value = values[spec.key].orEmpty()
                            val onChange = { text: String -> if (type == ItemType.SSH_KEY && spec.key == "private_key") setPrivateKey(text) else values[spec.key] = text }
                            FormRow(spec.label, value, onChange, placeholder = cardPlaceholder(type, spec.key, values) ?: placeholders[spec.key].orEmpty(),
                                    secret = spec.kind.secret, multiline = spec.kind == FieldKind.MULTILINE || spec.kind == FieldKind.CONCEALED_MULTILINE,
                                    monospace = spec.kind == FieldKind.TOTP || spec.kind == FieldKind.CONCEALED_MULTILINE || spec.key == "public_key",
                                    keyboard = keyboardFor(spec.kind, spec.key)) {
                                if (generatable(spec)) RoundAction(Icons.Rounded.Casino, "Generate ${spec.label}", { generateFor = Target.BuiltIn(spec.key) })
                                if (spec.key == "pin") RoundAction(Icons.Rounded.Casino, "Generate PIN", {
                                    values[spec.key] = PinGenerator.generate(GeneratorPrefs(context).pinLength)
                                })
                                if (spec.key == "username" && type != ItemType.ONE_TIME_CODE) RoundAction(Icons.Rounded.AutoAwesome, "Generate username", {
                                    values[spec.key] = GeneratorPrefs(context).username.generate()
                                })
                                if (spec.kind == FieldKind.DATE) RoundAction(Icons.Rounded.Event, "Pick a date", { pickDateFor = Target.BuiltIn(spec.key) })
                                if (CardChoices.applies(spec.key, type)) CardChoiceMenu(spec.key, value) { values[spec.key] = it }
                                if (spec.kind == FieldKind.TOTP) RoundAction(Icons.Rounded.QrCodeScanner, "Scan QR code", {
                                    scanFor = Target.BuiltIn(spec.key); scanSheet = true
                                })
                            }
                            if (type == ItemType.SSH_KEY && spec.key == "public_key") {
                                SshKeyStatusLine(sshKeyStatus(values["private_key"].orEmpty(), value))
                            }
                            if (spec.key == "password" && value.isNotEmpty()) StrengthMeter(value, Modifier.padding(start = Space.lg, end = Space.lg, bottom = Space.md))
                            if (spec.kind == FieldKind.TOTP && OneTimeCode.problem(value) != null) {
                                Box(Modifier.padding(start = 14.dp, bottom = 10.dp)) { ErrorText(OneTimeCode.problem(value)) }
                            }
                        }
                    }
                }

                if (type == ItemType.LOGIN) {
                    RowGroup(title = "Websites") {
                        urls.forEachIndexed { i, url ->
                            if (i > 0) RowDivider()
                            FormRow("Website", url, { urls[i] = it }, placeholder = "https://example.com", keyboard = KeyboardType.Uri) {
                                if (urls.size > 1 || url.isNotEmpty()) RoundAction(Icons.Rounded.RemoveCircleOutline, "Remove website",
                                                                                 { if (urls.size > 1) urls.removeAt(i) else urls[0] = "" })
                            }
                        }
                        RowDivider(inset = 0.dp)
                        AddRow("Add Website") { urls.add("") }
                    }
                    if (apps.isNotEmpty()) RowGroup(title = "Linked Apps") {
                        val context = LocalContext.current
                        apps.forEachIndexed { i, pkg ->
                            if (i > 0) RowDivider()
                            Row(Modifier.fillMaxWidth().padding(start = Space.lg, end = Space.sm, top = 10.dp, bottom = 10.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(com.vaultspec.pass.autofill.Form.appName(context, pkg), style = MaterialTheme.typography.bodyLarge)
                                    Text(pkg, style = MaterialTheme.typography.bodySmall, color = Palette.muted)
                                }
                                RoundAction(Icons.Rounded.RemoveCircleOutline, "Unlink app", { apps.removeAt(i) })
                            }
                        }
                    }
                }

                if (type == ItemType.ENVIRONMENT) {
                    RowGroup(title = "Variables") {
                        variables.forEachIndexed { n, draft -> key(draft.id) {
                            if (n > 0) RowDivider()
                            val v = draft.variable
                            val update = { changed: EnvVariable -> variables.indexOfFirst { it.id == draft.id }.takeIf { it >= 0 }?.let { variables[it] = draft.copy(variable = changed) } }
                            FormRow(v.key, v.value, { update(v.copy(value = it)) }, placeholder = "value", secret = v.secret, monospace = true,
                                    labelEditor = {
                                        BasicTextField(v.key, { update(v.copy(key = it.trim())) }, singleLine = true, cursorBrush = SolidColor(Accent),
                                                       textStyle = MaterialTheme.typography.labelMedium.copy(color = colors.muted, fontFamily = FontFamily.Monospace),
                                                       decorationBox = { inner -> if (v.key.isEmpty()) Text("NAME", style = MaterialTheme.typography.labelMedium, color = colors.faint); inner() },
                                                       modifier = Modifier.fillMaxWidth())
                                    }) {
                                RoundAction(if (v.secret) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                                            if (v.secret) "Hidden. Show it plainly" else "Shown plainly. Hide it", { update(v.copy(secret = !v.secret)) })
                                RoundAction(Icons.Rounded.RemoveCircleOutline, "Remove variable", { variables.removeAll { it.id == draft.id } })
                            }
                        } }
                        EnvVariable.keysProblem(variables.map { it.variable.key })?.let {
                            Box(Modifier.padding(start = 14.dp, bottom = 10.dp)) { ErrorText(it) }
                        }
                        if (variables.isNotEmpty()) RowDivider(inset = 0.dp)
                        AddRow("Add Variable") { variables.add(VariableDraft(UUID.randomUUID().toString(), EnvVariable("", "", true))) }
                    }
                }

                RowGroup(title = "Other Fields") { CustomFieldRows("") }

                sections.forEach { section -> key(section.id) {
                    val nameFocus = remember(section.id) { FocusRequester() }
                    Column {
                        Row(Modifier.fillMaxWidth().padding(start = 6.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f)) {
                                if (section.name.isEmpty()) Text("Section name", style = MaterialTheme.typography.titleSmall, color = colors.faint)
                                BasicTextField(section.name, { name ->
                                    sections.indexOfFirst { it.id == section.id }.takeIf { it >= 0 }?.let { sections[it] = section.copy(name = name) }
                                }, singleLine = true, cursorBrush = SolidColor(Accent),
                                               textStyle = MaterialTheme.typography.titleSmall.copy(color = colors.text),
                                               modifier = Modifier.fillMaxWidth().focusRequester(nameFocus))
                            }
                            RoundAction(Icons.Rounded.RemoveCircleOutline, "Remove section", {
                                fieldSection.keys.toList().forEach { id -> if (fieldSection[id] == section.id) fieldSection[id] = "" }
                                sections.removeAll { it.id == section.id }
                            })
                        }
                        Column(Modifier.fillMaxWidth().card()) { CustomFieldRows(section.id) }
                    }
                    LaunchedEffect(section.id) { if (section.id in newSectionIds) { runCatching { nameFocus.requestFocus() }; newSectionIds.remove(section.id) } }
                } }

                Column(Modifier.fillMaxWidth().card()) {
                    AddRow("Add Section", icon = Icons.Rounded.ViewAgenda) {
                        val draft = SectionDraft(UUID.randomUUID().toString(), "")
                        newSectionIds.add(draft.id); sections.add(draft)
                    }
                }

                RowGroup(title = "Files") {
                    keptFiles.toList().forEach { file ->
                        FileRow(file) { RoundAction(Icons.Rounded.RemoveCircleOutline, "Remove ${file.name}", { keptFiles.remove(file) }) }
                        RowDivider()
                    }
                    newFiles.toList().forEach { file ->
                        FileRow(Attachment("", file.name, file.mime, file.bytes.size.toLong(), ""),
                                subtitle = "${formatBytes(file.bytes.size.toLong())} · uploads when you save") {
                            RoundAction(Icons.Rounded.RemoveCircleOutline, "Remove ${file.name}", { newFiles.remove(file) })
                        }
                        RowDivider()
                    }
                    AddRow("Add Files", icon = Icons.Rounded.AttachFile) { addFiles.launch(arrayOf("*/*")) }
                }

                RowGroup(title = "Notes") {
                    FormRow("Notes", notes, { notes = it }, placeholder = if (type == ItemType.NOTE) "Write anything. It's encrypted." else "Add a note",
                            multiline = true)
                }

                RowGroup(title = "Options") {
                    Toggle("Favorite", favorite, icon = Icons.Rounded.Star) { favorite = it }
                    if (item == null && vaults.count { it.canEdit } > 1) {
                        RowDivider()
                        Column(Modifier.padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.md)) {
                            Text("Save in", style = MaterialTheme.typography.labelMedium, color = colors.muted)
                            val groups = Orgs.groups(vaults.filter { it.canEdit }, orgs).filter { it.vaults.isNotEmpty() }
                            groups.forEach { group ->
                                if (groups.size > 1) Text(group.org?.let { "${it.name} · its owners can open these" } ?: group.title,
                                                          style = MaterialTheme.typography.bodySmall, color = colors.muted)
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                                    items(group.vaults) { v ->
                                        val on = v.id == vaultId
                                        Text(v.name, style = MaterialTheme.typography.titleSmall, color = if (on) colors.onAccent else colors.text,
                                             modifier = Modifier.clip(Pill).background(if (on) colors.accent else colors.raised)
                                                 .clickable { vaultId = v.id }.padding(horizontal = Space.lg, vertical = 10.dp))
                                    }
                                }
                            }
                            // Suggested, never moved without asking
                            val work = if (type == ItemType.LOGIN) Orgs.workVault(orgs, vaults, urls.toList(), values["username"].orEmpty()) else null
                            if (work != null && vaults.firstOrNull { it.id == vaultId }?.orgId != work.first.id) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                                    Text("This looks like a work login for ${work.first.name}.", style = MaterialTheme.typography.bodyMedium,
                                         modifier = Modifier.weight(1f))
                                    CompactButton("Use “${work.second.name}”", { vaultId = work.second.id })
                                }
                            }
                        }
                    }
                }

                ErrorText(error)
                if (item != null) {
                    Row(Modifier.fillMaxWidth().cardShape(RoundedCornerShape(Radius.medium)).clickable { confirmDelete = true }.padding(Space.lg),
                        verticalAlignment = Alignment.CenterVertically) {
                        IconDisc(Icons.Outlined.Delete, tint = Danger)
                        Spacer(Modifier.width(Space.md))
                        Column(Modifier.weight(1f)) {
                            Text("Delete Item", color = Danger, style = MaterialTheme.typography.labelLarge)
                            Text("Removed from every device that can see this vault.", style = MaterialTheme.typography.bodySmall, color = colors.muted)
                        }
                    }
                }
            }
        }
    }

    addFieldTo?.let { sectionId ->
        PassSheet({ addFieldTo = null }, "Add field", "Choose what kind of value it holds.") {
            FieldKind.custom.forEach { kind ->
                SheetRow(kind.label, kind.blurb, {
                    addFieldTo = null
                    val field = CustomField.new(kind)
                    newFieldIds.add(field.id); custom.add(field); fieldSection[field.id] = sectionId
                }) { KindTile(kind) }
            }
        }
    }

    if (scanSheet) ScanCodeSheet(scanner, onDismiss = { scanSheet = false })
    pickDateFor?.let { target ->
        val initial = runCatching { LocalDate.parse(current(target)).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() }.getOrNull()
        val state = rememberDatePickerState(initialSelectedDateMillis = initial)
        DatePickerDialog(
            onDismissRequest = { pickDateFor = null },
            colors = DatePickerDefaults.colors(containerColor = colors.surface),
            shape = RoundedCornerShape(Radius.large), tonalElevation = 0.dp,
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { set(target, Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toString()) }
                    pickDateFor = null
                }) { Text("Done") }
            },
            dismissButton = { TextButton(onClick = { pickDateFor = null }) { Text("Cancel", color = colors.muted) } },
        ) {
            DatePicker(state, colors = DatePickerDefaults.colors(
                containerColor = colors.surface, selectedDayContainerColor = colors.accent, selectedDayContentColor = colors.onAccent,
                todayDateBorderColor = colors.accent, todayContentColor = colors.text,
                selectedYearContainerColor = colors.accent, selectedYearContentColor = colors.onAccent,
            ))
        }
    }

    pickMonthFor?.let { target ->
        MonthYearDialog(current(target), onPick = { set(target, it); pickMonthFor = null }, onDismiss = { pickMonthFor = null })
    }

    if (generatingKey) {
        GenerateSshKeySheet(title.trim(), onDismiss = { generatingKey = false }) { pair ->
            values["private_key"] = pair.privateKey
            values["public_key"] = pair.publicKey
            values["passphrase"] = ""
            autoPublicKey = pair.publicKey
            generatingKey = false
        }
    }

    if (confirmReplaceKey) {
        ConfirmDialog("Replace this key?", "The new key gets a new public key. Servers that trust the old one won't accept it until you add the new one.",
                      "Replace", onConfirm = { confirmReplaceKey = false; generatingKey = true }, onDismiss = { confirmReplaceKey = false })
    }

    if (confirmDelete && item != null) {
        ConfirmDialog("Delete ${base.displayTitle}?",
                      "It's removed from every device that can see this vault" + (if (base.attachments.isNotEmpty()) ", with its files." else "."), "Delete",
                      onConfirm = { scope.launch { runCatching { store.delete(item) }.onSuccess { onDone(null) }.onFailure { error = it.message } } },
                      onDismiss = { confirmDelete = false })
    }
}

/** Picks a month of a year, stored as "YYYY-MM". */
@Composable
private fun MonthYearDialog(initial: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val start = runCatching { YearMonth.parse(initial) }.getOrNull() ?: YearMonth.now()
    var year by remember { mutableIntStateOf(start.year) }
    var month by remember { mutableIntStateOf(start.monthValue) }
    val p = Palette
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = p.surface, tonalElevation = 0.dp, shape = RoundedCornerShape(Radius.large),
        modifier = Modifier.border(edgeLight(), RoundedCornerShape(Radius.large)),
        title = { Text("Month & Year", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    RoundAction(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "Previous year", { year-- }, bordered = true)
                    Text("$year", style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                    RoundAction(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "Next year", { year++ }, bordered = true)
                }
                (1..12).chunked(4).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { m ->
                            val on = m == month
                            Box(Modifier.weight(1f).height(40.dp).clip(Pill).background(if (on) p.accent else p.raised)
                                    .clickable { month = m }, contentAlignment = Alignment.Center) {
                                Text(Month.of(m).getDisplayName(TextStyle.SHORT, Locale.getDefault()), style = MaterialTheme.typography.labelLarge,
                                     color = if (on) p.onAccent else p.text)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onPick(YearMonth.of(year, month).toString()) }) { Text("Done") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = p.muted) } },
    )
}
