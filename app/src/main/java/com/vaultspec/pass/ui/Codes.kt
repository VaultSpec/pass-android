package com.vaultspec.pass.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Timer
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vaultspec.pass.data.Item
import com.vaultspec.pass.data.OneTimeCode
import com.vaultspec.pass.data.PassStore
import com.vaultspec.pass.data.Reported
import kotlinx.coroutines.delay

/** Every one-time code in the open vaults, live, tap to copy. */
@Composable
fun CodesScreen(store: PassStore, onOpen: (Item) -> Unit, onAdd: () -> Unit) {
    val items by store.items.collectAsState()
    val selectedVault by store.selectedVault.collectAsState()
    val codes = items.filter { selectedVault == null || it.vaultId == selectedVault }
        .flatMap { item -> item.payload.oneTimeCodes.map { (id, label, code) -> Triple(item, if (item.payload.oneTimeCodes.size > 1) label else null, code) to id } }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var toast by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
    LaunchedEffect(toast) { if (toast != null) { delay(1600); toast = null } }
    val list = rememberLazyListState()
    val clearance = LocalNavClearance.current

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            TopBar("One-Time Codes", eyebrow = "Two-factor sign-in", divider = list.canScrollBackward) {
                RoundAction(Icons.Rounded.QrCodeScanner, "Add a one-time code", onAdd, bordered = true)
            }
            if (codes.isEmpty()) {
                EmptyState(Icons.Rounded.Timer, "No one-time codes yet",
                           "Scan the QR code a site shows when you turn on two-factor sign-in, or add a setup key to a login.",
                           Modifier.padding(top = 80.dp))
            } else LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(start = Space.lg, end = Space.lg, bottom = clearance + Space.xxl),
                              horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                items(codes, key = { (entry, id) -> entry.first.id + "/" + id }) { (entry, _) ->
                    val (item, label, code) = entry
                    CodeRow(item, label, code, now, onOpen = { onOpen(item) }) {
                        copySensitive(context, scope, "Code", code.code(System.currentTimeMillis())); toast = "Code copied"
                        store.report(Reported.COPIED, item)
                    }
                }
            }
        }
        PassSnackbar(toast, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = clearance + Space.lg))
    }
}

@Composable
private fun CodeRow(item: Item, label: String?, code: OneTimeCode, now: Long, onOpen: () -> Unit, onCopy: () -> Unit) {
    val p = Palette
    val remaining = code.secondsRemaining(now)
    Row(Modifier.widthIn(max = 680.dp).fillMaxWidth().card().clickable(onClick = onCopy).padding(Space.md),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
        Box(Modifier.clickable(onClick = onOpen)) { ItemIcon(item.payload, 44.dp) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(listOfNotNull(item.payload.displayTitle, label).joinToString(" · "), style = MaterialTheme.typography.titleMedium, maxLines = 1)
            item.payload.subtitle.takeIf { it.isNotBlank() && it != item.payload.displayTitle }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = p.muted, maxLines = 1)
            }
            Text(OneTimeCode.formatted(code.code(now)), style = MonoStyle.copy(fontSize = 24.sp, letterSpacing = 2.sp, fontWeight = FontWeight.Medium),
                 color = if (remaining <= 5) Danger else p.text)
        }
        CountdownRing(remaining, code.period, 26.dp)
    }
}
