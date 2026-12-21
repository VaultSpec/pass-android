package com.vaultspec.pass.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.MailOutline
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.People
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vaultspec.pass.data.Item
import com.vaultspec.pass.data.ItemLink
import com.vaultspec.pass.data.ItemLinks
import com.vaultspec.pass.data.ItemType
import com.vaultspec.pass.data.LinkPeriod
import com.vaultspec.pass.data.PassStore
import com.vaultspec.pass.data.SharedVault
import com.vaultspec.pass.data.VaultInfo
import com.vaultspec.pass.data.asksAboutCodes
import com.vaultspec.pass.data.change
import com.vaultspec.pass.data.loadShared
import com.vaultspec.pass.data.revoke
import com.vaultspec.pass.data.share
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/*
 * Links to single items, and the Shared tab: what other people can open, for how long, and ending it.
 * The crypto and calls are in data/Links.kt.
 */

private fun day(date: LocalDate) = date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG))
private fun day(at: Instant) = day(at.atZone(ZoneId.systemDefault()).toLocalDate())

private fun sendLink(context: Context, url: String) =
    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url), "Send link"))

/** An icon, a title and up to two lines under it, inside a [RowGroup]. */
@Composable
fun GroupRow(title: String, lines: List<String>, onClick: (() -> Unit)?, tint: Color = Palette.muted, trailing: @Composable () -> Unit = {},
             icon: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(start = 14.dp, end = Space.sm, top = Space.md, bottom = Space.md),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
        icon()
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            lines.forEachIndexed { i, line ->
                Text(line, style = MaterialTheme.typography.bodySmall, color = if (i == 0) tint else Palette.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        trailing()
    }
}

@Composable
fun SharedScreen(store: PassStore, onOpen: (Item) -> Unit) {
    val links by store.links.collectAsState()
    val shared by store.sharedVaults.collectAsState()
    val vaults by store.vaults.collectAsState()
    val items by store.items.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    val clearance = LocalNavClearance.current
    var options by remember { mutableStateOf<ItemLink?>(null) }
    var changing by remember { mutableStateOf<ItemLink?>(null) }
    var ending by remember { mutableStateOf<ItemLink?>(null) }
    var vault by remember { mutableStateOf<VaultInfo?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(toast) { if (toast != null) { delay(1600); toast = null } }
    // Again after its sharing sheet closes
    LaunchedEffect(vault) {
        if (vault == null) try { store.loadShared(); error = null } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e.message }
    }
    fun item(link: ItemLink) = items.firstOrNull { it.id == link.itemId }
    fun title(link: ItemLink) = item(link)?.payload?.displayTitle ?: link.title ?: "Shared item"
    fun revoke(link: ItemLink, done: String) {
        scope.launch { runCatching { store.revoke(link) }.onSuccess { toast = done }.onFailure { toast = it.message } }
    }

    val (active, ended) = links.partition { it.isActive }
    val people = shared.mapNotNull { s -> vaults.firstOrNull { it.id == s.id }?.let { it to s } }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            TopBar("Shared", eyebrow = "What other people can open", divider = scroll.value > 0)
            Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = Space.lg), horizontalAlignment = Alignment.CenterHorizontally) {
                Column(Modifier.widthIn(max = 680.dp).fillMaxWidth().padding(top = Space.sm, bottom = clearance + Space.xxl),
                       verticalArrangement = Arrangement.spacedBy(Space.xl)) {
                    ErrorText(error)
                    @Composable
                    fun group(title: String, list: List<ItemLink>) {
                        if (list.isNotEmpty()) RowGroup(title = title) {
                            list.forEachIndexed { i, link ->
                                if (i > 0) RowDivider(66.dp)
                                val item = item(link)
                                GroupRow(title(link), listOf(link.summary(), link.audience), item?.let { { onOpen(it) } }, trailing = {
                                    RoundAction(Icons.Rounded.MoreHoriz, "Options for ${title(link)}", { options = link }, tint = Palette.text)
                                }) { item?.let { ItemIcon(it.payload, 40.dp) } ?: TypeTile(link.type ?: ItemType.NOTE, 40.dp) }
                            }
                        }
                    }
                    group("Items", active)
                    if (people.isNotEmpty()) RowGroup(title = "Vaults") {
                        people.forEachIndexed { i, (v, s) ->
                            if (i > 0) RowDivider(66.dp)
                            GroupRow(v.name, listOf(with(v, s)), { vault = v }, trailing = {
                                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = Palette.muted, modifier = Modifier.padding(end = Space.sm))
                            }) { VaultBadge(v, 40.dp) }
                        }
                    }
                    group("Ended", ended)
                    if (links.isEmpty() && people.isEmpty()) EmptyState(Icons.Rounded.People, "Nothing shared",
                        "Open an item and choose Share to send someone a link to it.", Modifier.fillMaxWidth().padding(top = 60.dp))
                }
            }
        }
        PassSnackbar(toast, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = clearance + Space.lg))
    }

    options?.let { link ->
        val close = { options = null }
        PassSheet(close, title(link), link.summary()) {
            if (link.isActive) {
                link.url?.let { url ->
                    SheetRow("Copy link", null, { close(); copySensitive(context, scope, "Link", url); toast = "Link copied" }) { IconDisc(Icons.Rounded.ContentCopy) }
                    SheetRow("Send link", null, { close(); sendLink(context, url) }) { IconDisc(Icons.Rounded.IosShare) }
                }
                SheetRow("Change time", null, { close(); changing = link }) { IconDisc(Icons.Rounded.CalendarMonth) }
                SheetRow("Stop sharing", null, { close(); ending = link }) { IconDisc(Icons.Rounded.Close, Danger) }
            } else SheetRow("Clear from this list", null, { close(); revoke(link, "Cleared") }) { IconDisc(Icons.Rounded.Delete) }
        }
    }
    changing?.let { link -> LinkTimeSheet(store, link, title(link)) { saved -> changing = null; if (saved) toast = "Time changed" } }
    ending?.let { link ->
        ConfirmDialog("Stop sharing ${title(link)}?",
                      if (link.views == 0) "The link stops working right away. Nobody has opened it."
                      else "The link stops working right away. Someone has already opened it, so change the password too if they shouldn't have it.",
                      "Stop sharing", { revoke(link, "No longer shared") }, { ending = null })
    }
    vault?.let { v -> SharingSheet(store, v, onDismiss = { vault = null }) }
}

private fun with(vault: VaultInfo, s: SharedVault) = listOfNotNull(
    if (vault.canShare) null else if (vault.canEdit) "You can edit" else "You can view",
    if (s.people > 0) "With ${s.people} other ${if (s.people == 1) "person" else "people"}" else null,
    if (s.invites > 0) "${s.invites} invitation${if (s.invites == 1) "" else "s"}" else null,
).joinToString(" · ")

// ─── Sharing one item ────────────────────────────────────────────────────────

/** A row of pills to pick one from; wraps when they don't fit. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Choice(label: String, options: List<Pair<T, String>>, selected: T, note: String?, onSelect: (T) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = Palette.muted, modifier = Modifier.padding(start = Space.sm))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            options.forEach { (value, text) ->
                Tag(text, Modifier.clip(Pill).clickable(role = Role.RadioButton) { onSelect(value) }.semantics { this.selected = value == selected },
                    selected = value == selected)
            }
        }
        note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Palette.muted, modifier = Modifier.padding(start = Space.sm)) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PeriodChoice(period: LinkPeriod, date: LocalDate, allowsOnce: Boolean, onChange: (LinkPeriod, LocalDate) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    val p = Palette
    Choice("Link lasts", LinkPeriod.entries.filter { allowsOnce || it != LinkPeriod.ONCE }.map { it to it.label }, period,
           if (period == LinkPeriod.ONCE) "Stops working once it's opened, or after ${LinkPeriod.ONCE_DAYS} days." else "Works until ${day(period.end(date))}.") {
        onChange(it, date)
        picking = it == LinkPeriod.CUSTOM
    }
    if (picking) {
        val today = LocalDate.now()
        val last = today.plusDays(LinkPeriod.MAX_DAYS)
        val state = rememberDatePickerState(date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(), yearRange = today.year..last.year,
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = Instant.ofEpochMilli(utcTimeMillis).atZone(ZoneOffset.UTC).toLocalDate() in today..last
            })
        DatePickerDialog(onDismissRequest = { picking = false }, colors = DatePickerDefaults.colors(containerColor = p.surface),
            shape = RoundedCornerShape(Radius.large), tonalElevation = 0.dp,
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { onChange(period, Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
                    picking = false
                }) { Text("Done") }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text("Cancel", color = p.muted) } }) {
            DatePicker(state, title = { Text("Last day", color = p.muted, modifier = Modifier.padding(start = Space.xl, top = Space.lg)) }, colors = DatePickerDefaults.colors(containerColor = p.surface, selectedDayContainerColor = p.accent,
                selectedDayContentColor = p.onAccent, todayDateBorderColor = p.accent, todayContentColor = p.text,
                selectedYearContainerColor = p.accent, selectedYearContentColor = p.onAccent))
        }
    }
}

/** How long, who can open it, then the link itself. */
@Composable
fun ShareItemSheet(store: PassStore, item: Item, onDismiss: () -> Unit) {
    var period by remember { mutableStateOf(LinkPeriod.WEEK) }
    var date by remember { mutableStateOf(LocalDate.now().plusDays(30)) }
    var named by remember { mutableStateOf(false) }
    var people by remember { mutableStateOf("") }
    var codes by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var link by remember { mutableStateOf<ItemLink?>(null) }
    var copied by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val pl = item.payload

    link?.let { made ->
        PassSheet(onDismiss, "Link ready",
                  (if (made.emails.isEmpty()) "Anyone with this link can open it, so send it privately. "
                   else "Only ${made.emails.joinToString()} can open it, with a code we email them. ") +
                  (if (made.once) "It opens once. " else "It works until ${day(made.expires)}. ") + "You can change or end it under Shared.") {
            Column(Modifier.padding(horizontal = Space.xl, vertical = Space.md), verticalArrangement = Arrangement.spacedBy(Space.md)) {
                SelectionContainer(Modifier.fillMaxWidth().cardShape(RoundedCornerShape(Radius.small), color = Palette.well).padding(Space.lg)) {
                    Text(made.url.orEmpty(), style = MonoStyle.copy(fontSize = MaterialTheme.typography.bodySmall.fontSize), maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
                PrimaryButton(if (copied) "Copied" else "Copy Link", { copySensitive(context, scope, "Link", made.url.orEmpty()); copied = true })
                SecondaryButton("Send Link", { sendLink(context, made.url.orEmpty()) }, icon = Icons.Rounded.IosShare)
            }
        }
        return
    }

    val leftOut = listOfNotNull("passkeys".takeIf { pl.passkeys.isNotEmpty() }, "files".takeIf { pl.attachments.isNotEmpty() })
    PassSheet({ if (!working) onDismiss() }, "Share ${pl.displayTitle}",
              "They get a copy as it is now. Later changes aren't shared" + (if (leftOut.isEmpty()) "." else ", and ${leftOut.joinToString(" and ")} aren't included.")) {
        Column(Modifier.padding(horizontal = Space.xl, vertical = Space.md), verticalArrangement = Arrangement.spacedBy(Space.xl)) {
            PeriodChoice(period, date, allowsOnce = true) { p, d -> period = p; date = d }
            Choice("Who can open it", listOf(false to "Anyone with the link", true to "Only people I name"), named, null) { named = it }
            if (named) Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                PassField(people, { people = it; error = null }, "Email addresses", icon = Icons.Rounded.MailOutline, keyboard = KeyboardType.Email)
                Text("Separate them with commas. Each person confirms with a code we email them. They don't need Pass.",
                     style = MaterialTheme.typography.bodySmall, color = Palette.muted, modifier = Modifier.padding(horizontal = Space.sm))
            }
            if (pl.asksAboutCodes) Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                Toggle("Include one-time codes", codes, Modifier.cardShape(Pill)) { codes = it }
                if (codes) Text("They'll be able to make codes for this account from now on.", style = MaterialTheme.typography.bodySmall,
                                color = Palette.muted, modifier = Modifier.padding(horizontal = Space.sm))
            }
            ErrorText(error)
            PrimaryButton("Create Link", {
                val emails = if (named) ItemLinks.emails(people) else emptyList()
                if (emails == null) error = "One of those isn't an email address."
                else if (named && emails.isEmpty()) error = "Add at least one email address."
                else {
                    working = true; error = null
                    scope.launch {
                        runCatching { store.share(item, period == LinkPeriod.ONCE, period.end(date), emails, codes) }
                            .onSuccess { link = it }.onFailure { error = it.message }
                        working = false
                    }
                }
            }, working = working, workingText = "Creating…")
        }
    }
}

/** A new end for a link that's still active. */
@Composable
private fun LinkTimeSheet(store: PassStore, link: ItemLink, title: String, onDone: (Boolean) -> Unit) {
    var period by remember { mutableStateOf(if (link.once) LinkPeriod.ONCE else LinkPeriod.CUSTOM) }
    var date by remember { mutableStateOf(if (link.once) LocalDate.now().plusDays(30) else link.expires.atZone(ZoneId.systemDefault()).toLocalDate()) }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    PassSheet({ if (!working) onDone(false) }, title) {
        Column(Modifier.padding(horizontal = Space.xl, vertical = Space.md), verticalArrangement = Arrangement.spacedBy(Space.xl)) {
            PeriodChoice(period, date, allowsOnce = link.views == 0) { p, d -> period = p; date = d }
            ErrorText(error)
            PrimaryButton("Save", {
                working = true; error = null
                scope.launch {
                    runCatching { store.change(link, period == LinkPeriod.ONCE, period.end(date)) }.onSuccess { onDone(true) }.onFailure { error = it.message }
                    working = false
                }
            }, working = working, workingText = "Saving…")
        }
    }
}
