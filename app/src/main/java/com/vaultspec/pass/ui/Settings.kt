package com.vaultspec.pass.ui

import com.vaultspec.pass.data.OrgRules
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.PersonRemove
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PrivacyTip
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import com.vaultspec.pass.BuildConfig
import com.vaultspec.pass.data.PassStore
import kotlinx.coroutines.launch

private val autoLockChoices = listOf(0 to "Now", 60 to "1m", 300 to "5m", 900 to "15m", 3600 to "1h")
/** The choices an organisation's policy leaves, and its own time. */
private fun lockChoices(most: Int?) = if (most == null) autoLockChoices
    else autoLockChoices.filter { it.first < most } + (most to (if (most == 3600) "1h" else "${most / 60}m"))

@Composable
fun SettingsScreen(store: PassStore, onTour: () -> Unit = {}) {
    var page by remember { mutableStateOf("main") }
    when (page) {
        "password" -> { ChangePasswordScreen(store) { page = "main" }; return }
        "extra" -> { ExtraSecurityScreen(store) { page = "main" }; return }
        "delete" -> { DeleteAccountScreen(store) { page = "main" }; return }
        "vaults" -> { VaultsScreen(store) { page = "main" }; return }
    }
    val activity = LocalContext.current as FragmentActivity
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val vaults by store.vaults.collectAsState()
    val items by store.items.collectAsState()
    var biometrics by remember { mutableStateOf(store.biometricsEnabled) }
    var autoLock by remember { mutableIntStateOf(store.autoLockSeconds) }
    var confirmSignOut by remember { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current
    val scroll = rememberScrollState()
    val colors = Palette

    Column(Modifier.fillMaxSize()) {
        TopBar("Settings", eyebrow = "Account and security", divider = scroll.value > 0) {
            RoundAction(Icons.Outlined.Lock, "Lock now", { store.lock() }, bordered = true)
        }
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = Space.lg), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = 680.dp).fillMaxWidth().padding(top = Space.xs, bottom = LocalNavClearance.current + Space.xxl),
                   verticalArrangement = Arrangement.spacedBy(Space.xl)) {
                Row(Modifier.fillMaxWidth().card(Radius.large).padding(Space.lg), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.lg)) {
                    Box(Modifier.size(56.dp).clip(CircleShape).background(Palette.ink), contentAlignment = Alignment.Center) {
                        Text(store.email.take(1).uppercase(), fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = Palette.onInk)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(store.email, style = MaterialTheme.typography.titleMedium)
                        Text("${vaults.size} vault${if (vaults.size == 1) "" else "s"} · ${items.size} item${if (items.size == 1) "" else "s"}",
                             style = MaterialTheme.typography.bodySmall, color = colors.muted)
                    }
                }
                RowGroup(title = "Appearance") {
                    Box(Modifier.padding(Space.lg)) {
                        SegmentedControl(Appearance.choices, Appearance.mode(context).value, { Appearance.set(context, it) })
                    }
                }
                RowGroup(title = "Getting around") {
                    Action("Show the Tour Again", Icons.Outlined.Explore) { onTour() }
                }
                RowGroup(title = "Vaults") {
                    Action("Vaults & File Storage", Icons.Outlined.Folder, detail = "${vaults.size}") { page = "vaults" }
                }
                RowGroup(title = "Security") {
                    if (canUseBiometrics(activity)) {
                        Toggle("Unlock with fingerprint or face", biometrics, icon = Icons.Outlined.Fingerprint) { on ->
                            if (on) {
                                authenticate(activity, store.biometricEnrolCipher(), "Turn on biometric unlock") { cipher ->
                                    store.enableBiometrics(cipher); biometrics = true
                                }
                            } else { store.disableBiometrics(); biometrics = false }
                        }
                        RowDivider()
                    }
                    Column(Modifier.padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.md)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconDisc(Icons.Outlined.Timer)
                            Spacer(Modifier.width(Space.md))
                            Text("Lock after leaving the app", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        }
                        val most = store.rules.autoLock?.times(60)
                        SegmentedControl(lockChoices(most), OrgRules.within(autoLock, most), { autoLock = it; store.autoLockSeconds = it })
                        if (most != null) Text("Your organisation asks for ${most / 60} minute${if (most == 60) "" else "s"} at most.",
                                               style = MaterialTheme.typography.bodySmall, color = colors.muted)
                    }
                    RowDivider()
                    Action("Account Password", Icons.Outlined.Key) { page = "password" }
                    RowDivider()
                    Action("Extra Security", Icons.Outlined.Shield, detail = if (store.usesSecondPassword) "On" else "Off") { page = "extra" }
                    RowDivider()
                    Action("Lock Now", Icons.Outlined.Lock) { store.lock() }
                }
                RowGroup(title = "AutoFill") {
                    // Whether Pass is the autofill service and a passkey provider, checked again on coming back from system settings
                    var autofillOn by remember { mutableStateOf(false) }
                    var providerOn by remember { mutableStateOf(false) }
                    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
                        autofillOn = runCatching {
                            context.getSystemService(android.view.autofill.AutofillManager::class.java)?.hasEnabledAutofillServices() == true
                        }.getOrDefault(false)
                        if (android.os.Build.VERSION.SDK_INT >= 34) providerOn = runCatching {
                            context.getSystemService(android.credentials.CredentialManager::class.java)?.isEnabledCredentialProviderService(
                                android.content.ComponentName(context, com.vaultspec.pass.credentials.PassCredentialService::class.java)) == true
                        }.getOrDefault(false)
                        onPauseOrDispose { }
                    }
                    if (android.os.Build.VERSION.SDK_INT >= 34) {
                        Action("Passkeys & Passwords", Icons.Outlined.Key, detail = if (providerOn) "On" else "Off") {
                            val intent = android.content.Intent("android.settings.CREDENTIAL_PROVIDER")
                                .setData(android.net.Uri.parse("package:${context.packageName}"))
                            runCatching { context.startActivity(intent) }
                        }
                        RowDivider()
                    }
                    Action("Fill Codes & Logins", Icons.Outlined.Timer,
                           detail = if (autofillOn) "On" else "Off") {
                        val intent = android.content.Intent(android.provider.Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE)
                            .setData(android.net.Uri.parse("package:${context.packageName}"))
                        runCatching { context.startActivity(intent) }
                    }
                    Text(if (android.os.Build.VERSION.SDK_INT >= 34)
                             "Turn on VaultSpec Pass for passkeys and passwords in other apps and browsers, and as the autofill service to fill one-time codes." +
                             " In Chrome, also choose Settings ▸ Autofill services ▸ Autofill using another service."
                         else "Make VaultSpec Pass the autofill service to fill logins and one-time codes in other apps." +
                         " In Chrome, also choose Settings ▸ Autofill services ▸ Autofill using another service.",
                         style = MaterialTheme.typography.bodySmall, color = colors.muted, modifier = Modifier.padding(Space.lg))
                }
                RowGroup(title = "Encryption") {
                    Column(Modifier.fillMaxWidth().clickable { copySensitive(context, scope, "Key fingerprint", store.fingerprint) }.padding(Space.lg),
                           verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Key fingerprint", style = MaterialTheme.typography.labelMedium, color = colors.muted)
                        Text(store.fingerprint, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
                    }
                    RowDivider()
                    Column(Modifier.padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.md)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                            Tag("AES-256-GCM"); Tag("X-Wing"); Tag("ML-DSA-65")
                        }
                        Text("Items are encrypted on this device. Vault keys are protected with X-Wing (ML-KEM-768 + X25519), so data stays safe against future quantum computers.",
                             style = MaterialTheme.typography.bodySmall, color = colors.muted)
                    }
                }
                RowGroup(title = "Account") {
                    Action("Sign Out", Icons.AutoMirrored.Outlined.Logout) { confirmSignOut = true }
                    RowDivider()
                    Action("Delete Pass Data", Icons.Outlined.DeleteForever, MaterialTheme.colorScheme.error) { page = "delete" }
                    RowDivider()
                    // The whole VaultSpec account (and Authenticator backups), on the web with an emailed link
                    Action("Delete Account", Icons.Outlined.PersonRemove, MaterialTheme.colorScheme.error) {
                        uriHandler.openUri("https://api.vaultspec.in/v1/account/delete")
                    }
                }
                RowGroup(title = "About") {
                    Action("Privacy Policy", Icons.Outlined.PrivacyTip) { uriHandler.openUri("https://vaultspec.me/privacy/") }
                }
                Text("VaultSpec Pass ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall, color = colors.faint,
                     textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            }
        }
    }
    if (confirmSignOut) {
        ConfirmDialog("Sign out of VaultSpec Pass?", "Everything is removed from this device. Your vault stays in your account.", "Sign Out",
                      onConfirm = { scope.launch { store.signOut() } }, onDismiss = { confirmSignOut = false })
    }
}

@Composable
private fun Action(label: String, icon: ImageVector, tint: Color? = null, detail: String? = null, onClick: () -> Unit) {
    val p = Palette
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = Space.lg, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        IconDisc(icon, tint = tint ?: p.text); Spacer(Modifier.width(Space.md))
        Text(label, color = tint ?: p.text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        detail?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = p.muted); Spacer(Modifier.width(Space.xs)) }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = p.faint, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun ChangePasswordScreen(store: PassStore, onBack: () -> Unit) {
    var current by remember { mutableStateOf("") }
    var new by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    BackHandler(onBack = onBack)
    FormPage(onBack) {
        Text("Account password", style = MaterialTheme.typography.displaySmall)
        Text(if (store.usesSecondPassword)
                 "The password of your VaultSpec account, also used by VaultSpec Authenticator. Your vault keeps unlocking with your second password. Other devices are signed out."
             else
                 "The password of your VaultSpec account, also used by VaultSpec Authenticator. It unlocks your vault too, so the vault is re-sealed with the new one (not re-encrypted). Other devices are signed out.",
             style = MaterialTheme.typography.bodyMedium, color = Palette.muted)
        PassField(current, { current = it }, "Current account password", icon = Icons.Outlined.Lock, secret = true)
        PassField(new, { new = it }, "New account password", icon = Icons.Outlined.Key, secret = true)
        PassField(confirmation, { confirmation = it }, "Confirm new password", icon = Icons.Outlined.Key, secret = true, imeAction = ImeAction.Done)
        StrengthMeter(new)
        ErrorText(error)
        PrimaryButton("Save", {
            working = true; error = null
            scope.launch { runCatching { store.changeAccountPassword(current, new, confirmation) }.onSuccess { onBack() }.onFailure { error = it.message }; working = false }
        }, working = working, enabled = current.isNotEmpty() && new.isNotEmpty())
    }
}

/** Extra security: a second password that alone unlocks the vault. */
@Composable
private fun ExtraSecurityScreen(store: PassStore, onBack: () -> Unit) {
    var mode by remember { mutableStateOf(if (store.usesSecondPassword) "change" else "add") }
    var first by remember { mutableStateOf("") }
    var new by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    BackHandler(onBack = onBack)
    fun run(action: suspend () -> Unit) {
        working = true; error = null
        scope.launch { runCatching { action() }.onSuccess { onBack() }.onFailure { error = it.message }; working = false }
    }
    FormPage(onBack) {
        Text("Extra security", style = MaterialTheme.typography.displaySmall)
        Text("With a second password, your account password signs you in but can't open your vault. Even someone with your account password, or VaultSpec's servers, can't read it. If you forget the second password, only your recovery key gets you back in.",
             style = MaterialTheme.typography.bodyMedium, color = Palette.muted)
        if (store.usesSecondPassword) {
            SegmentedControl(listOf("change" to "Change", "forgot" to "Forgot It", "remove" to "Turn Off"), mode, { mode = it; first = ""; new = ""; confirmation = ""; error = null })
        }
        when (mode) {
            "add" -> {
                PassField(first, { first = it }, "Account password", icon = Icons.Outlined.Lock, secret = true)
                PassField(new, { new = it }, "Second password", icon = Icons.Outlined.Key, secret = true)
                PassField(confirmation, { confirmation = it }, "Confirm second password", icon = Icons.Outlined.Key, secret = true, imeAction = ImeAction.Done)
                StrengthMeter(new)
                ErrorText(error)
                PrimaryButton("Turn On", { run { store.addSecondPassword(first, new, confirmation) } }, working = working,
                              enabled = first.isNotEmpty() && new.isNotEmpty())
            }
            "change" -> {
                PassField(first, { first = it }, "Current second password", icon = Icons.Outlined.Lock, secret = true)
                PassField(new, { new = it }, "New second password", icon = Icons.Outlined.Key, secret = true)
                PassField(confirmation, { confirmation = it }, "Confirm new second password", icon = Icons.Outlined.Key, secret = true, imeAction = ImeAction.Done)
                StrengthMeter(new)
                ErrorText(error)
                PrimaryButton("Save", { run { store.changeSecondPassword(first, new, confirmation) } }, working = working,
                              enabled = first.isNotEmpty() && new.isNotEmpty())
            }
            "forgot" -> {
                Text("Your vault is open here, so you can set a new second password with your account password. It takes the place of the one you forgot on every device.",
                     style = MaterialTheme.typography.bodyMedium, color = Palette.muted)
                PassField(first, { first = it }, "Account password", icon = Icons.Outlined.Lock, secret = true)
                PassField(new, { new = it }, "New second password", icon = Icons.Outlined.Key, secret = true)
                PassField(confirmation, { confirmation = it }, "Confirm new second password", icon = Icons.Outlined.Key, secret = true, imeAction = ImeAction.Done)
                StrengthMeter(new)
                ErrorText(error)
                PrimaryButton("Set New Password", { run { store.resetSecondPassword(first, new, confirmation) } }, working = working,
                              enabled = first.isNotEmpty() && new.isNotEmpty())
            }
            else -> {
                Text("Your account password will unlock your vault again.", style = MaterialTheme.typography.bodyMedium, color = Palette.muted)
                PassField(first, { first = it }, "Second password", icon = Icons.Outlined.Lock, secret = true)
                PassField(new, { new = it }, "Account password", icon = Icons.Outlined.Key, secret = true, imeAction = ImeAction.Done)
                ErrorText(error)
                PrimaryButton("Turn Off", { run { store.removeSecondPassword(first, new) } }, working = working,
                              enabled = first.isNotEmpty() && new.isNotEmpty(), color = Danger)
            }
        }
        Text("Other devices are signed out.", style = MaterialTheme.typography.bodySmall, color = Palette.faint)
    }
}

@Composable
private fun DeleteAccountScreen(store: PassStore, onBack: () -> Unit) {
    var password by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    BackHandler(onBack = onBack)
    FormPage(onBack) {
        Text("Delete Pass data", style = MaterialTheme.typography.displaySmall)
        Text("Deletes your Pass vaults and everything in them. People you shared with lose access. Your VaultSpec account and Authenticator backups stay. This can't be undone.",
             style = MaterialTheme.typography.bodyMedium, color = Palette.muted)
        PassField(password, { password = it }, if (store.usesSecondPassword) "Second password" else "Account password",
                  icon = Icons.Outlined.Lock, secret = true, imeAction = ImeAction.Done)
        ErrorText(error)
        PrimaryButton("Delete Account", {
            working = true; error = null
            scope.launch { runCatching { store.deleteAccount(password) }.onFailure { error = it.message }; working = false }
        }, working = working, enabled = password.isNotEmpty(), color = Danger)
        TextButton(onClick = onBack, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Cancel", color = Palette.muted) }
    }
}
