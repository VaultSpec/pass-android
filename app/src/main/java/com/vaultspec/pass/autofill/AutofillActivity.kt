package com.vaultspec.pass.autofill

import android.app.PendingIntent
import android.app.assist.AssistStructure
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.view.autofill.AutofillManager
import android.view.inputmethod.InlineSuggestionsRequest
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import com.vaultspec.pass.PassApplication
import com.vaultspec.pass.data.Item
import com.vaultspec.pass.data.ItemType
import com.vaultspec.pass.data.PassStore
import com.vaultspec.pass.data.Reported
import com.vaultspec.pass.data.itemsForApp
import com.vaultspec.pass.data.itemsMatching
import com.vaultspec.pass.ui.EmptyState
import com.vaultspec.pass.ui.ItemIcon
import com.vaultspec.pass.ui.LockScreen
import com.vaultspec.pass.ui.Palette
import com.vaultspec.pass.ui.PassField
import com.vaultspec.pass.ui.PassTheme
import com.vaultspec.pass.ui.RoundAction
import com.vaultspec.pass.ui.Space
import com.vaultspec.pass.ui.spotlight
import kotlinx.coroutines.launch

/**
 * Opened from a VaultSpec Pass suggestion.
 * - "Unlock VaultSpec Pass" (locked vault): unlocks, then hands back the suggestions for the screen.
 * - The Pass logo: unlocks if needed, then lets the user pick any login; when it isn't saved for this website or app
 *   yet, asks whether to fill it once or remember the website (or app) on the login.
 */
class AutofillActivity : FragmentActivity() {
    private val store get() = (application as PassApplication).store

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        @Suppress("DEPRECATION")
        val structure = intent.getParcelableExtra<AssistStructure>(AutofillManager.EXTRA_ASSIST_STRUCTURE) ?: return finish()
        @Suppress("DEPRECATION")
        val inline = if (Build.VERSION.SDK_INT >= 30) intent.getParcelableExtra<InlineSuggestionsRequest>(AutofillManager.EXTRA_INLINE_SUGGESTIONS_REQUEST) else null
        val form = Form.parse(structure)
        val pick = intent.getBooleanExtra(EXTRA_PICK, false)
        setContent {
            PassTheme {
                val phase by store.phase.collectAsState()
                when {
                    phase == PassStore.Phase.Locked -> LockScreen(store)
                    phase == PassStore.Phase.Unlocked && pick -> PickLogin(store, form, onFill = ::fill, onClose = ::finish)
                }
                LaunchedEffect(phase) {
                    when (phase) {
                        PassStore.Phase.Unlocked -> if (!pick) {
                            val response = PassAutofillService.response(this@AutofillActivity, store, form, Suggestions(this@AutofillActivity, inline))
                            setResult(RESULT_OK, Intent().putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, response))
                            finish()
                        }
                        PassStore.Phase.Locked -> Unit
                        else -> finish()
                    }
                }
            }
        }
    }

    private fun fill(item: Item, form: Form) {
        val values = if (item.payload.type == ItemType.LOGIN || item.payload.oneTimeCodes.isNotEmpty() && form.isLogin)
            PassAutofillService.loginValues(item, form, codeToo = true) else FormFields.values(item, form)
        if (values.isEmpty()) {
            Toast.makeText(this, "${item.payload.displayTitle} has nothing to fill here.", Toast.LENGTH_SHORT).show()
            return
        }
        val dataset = Suggestions(this, null).dataset(values, item.payload.displayTitle, item.payload.username.ifBlank { null })
        setResult(RESULT_OK, Intent().putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, dataset))
        store.report(Reported.USED, item)
        finish()
    }

    companion object {
        private const val EXTRA_PICK = "com.vaultspec.pass.autofill.PICK"

        fun sender(context: Context, form: Form, pick: Boolean): IntentSender {
            val intent = Intent(context, AutofillActivity::class.java).setPackage(context.packageName).putExtra(EXTRA_PICK, pick)
            val code = form.hashCode() * 2 + if (pick) 1 else 0
            return PendingIntent.getActivity(context, code, intent, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT).intentSender
        }
    }
}

@Composable
private fun PickLogin(store: PassStore, form: Form, onFill: (Item, Form) -> Unit, onClose: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val items by store.items.collectAsState()
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var asking by remember { mutableStateOf<Item?>(null) }
    var saving by remember { mutableStateOf(false) }
    val target = remember(form) { form.targetLabel(context) }
    val matching = remember(items, form) {
        (form.webDomain?.let(store::itemsMatching) ?: store.itemsForApp(form.packageName)).map { it.id }.toSet()
    }
    val loginForm = form.username != null || form.password != null
    val shown = items
        .filter {
            when {
                loginForm -> it.payload.type == ItemType.LOGIN
                form.code != null && it.payload.oneTimeCodes.isNotEmpty() -> true
                else -> FormFields.values(it, form).isNotEmpty()
            }
        }
        .filter { query.isBlank() || it.payload.matches(query) }
        .sortedWith(compareByDescending<Item> { it.id in matching }.thenBy { it.payload.displayTitle.lowercase() })

    Column(Modifier.fillMaxSize().spotlight().safeDrawingPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = Space.lg, vertical = Space.md), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (loginForm) "Fill with VaultSpec Pass" else "Fill from VaultSpec Pass", style = MaterialTheme.typography.titleLarge)
                Text(target, style = MaterialTheme.typography.bodyMedium, color = Palette.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            RoundAction(Icons.Outlined.Close, "Close", onClose, bordered = true)
        }
        PassField(query, { query = it }, "Search", Modifier.padding(horizontal = Space.lg), icon = Icons.Outlined.Search)
        if (shown.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                EmptyState(Icons.Outlined.Search, if (query.isBlank()) "Nothing to fill" else "No results",
                           if (query.isBlank()) if (loginForm) "Save a login in VaultSpec Pass first." else "Save a card, identity, Aadhaar or PAN in VaultSpec Pass first." else "Try another name, user name or website.")
            }
        } else LazyColumn(contentPadding = PaddingValues(vertical = Space.md)) {
            items(shown, key = { it.id }) { item ->
                Row(Modifier.fillMaxWidth().clickable {
                    // Already saved for this website or app: just fill
                    if (!loginForm || item.id in matching || item.payload.urls.any { it.equals(form.rememberUrl, ignoreCase = true) }) onFill(item, form)
                    else asking = item
                }.padding(horizontal = Space.lg, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                    ItemIcon(item.payload, 44.dp)
                    Column(Modifier.weight(1f)) {
                        Text(item.payload.displayTitle, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        item.payload.username.takeIf { it.isNotBlank() }?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = Palette.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (item.id in matching) Text("Saved here", style = MaterialTheme.typography.labelSmall, color = Palette.accentText)
                }
            }
        }
    }

    asking?.let { item ->
        val vault = store.vaults.value.firstOrNull { it.id == item.vaultId }
        val canRemember = vault?.canEdit != false
        val what = if (form.webDomain != null) target else "the $target app"
        AlertDialog(
            onDismissRequest = { if (!saving) asking = null },
            title = { Text("Fill ${item.payload.displayTitle}?") },
            text = {
                Text(if (canRemember) "Remember $what on this login to see it first next time? It's added to the login's ${if (form.webDomain != null) "websites" else "linked apps"}."
                     else "You can't change items in ${vault?.name ?: "this vault"}, so it fills this time only.")
            },
            confirmButton = {
                if (canRemember) TextButton(enabled = !saving, onClick = {
                    saving = true
                    scope.launch {
                        runCatching { store.save(item.payload.withUrl(form.rememberUrl), item, item.vaultId) }
                            .onSuccess { saved -> onFill(saved, form) }
                            .onFailure {
                                Toast.makeText(context, "Couldn't remember $what: ${it.message}", Toast.LENGTH_LONG).show()
                                onFill(item, form)
                            }
                        saving = false
                    }
                }) { Text(if (saving) "Saving…" else "Fill & Remember") }
            },
            dismissButton = { TextButton(enabled = !saving, onClick = { onFill(item, form) }) { Text("Fill Once") } },
        )
    }
}
