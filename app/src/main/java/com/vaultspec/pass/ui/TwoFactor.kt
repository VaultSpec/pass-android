package com.vaultspec.pass.ui

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.vaultspec.pass.data.PassStore
import com.vaultspec.pass.data.TotpSetup
import com.vaultspec.pass.data.TwoFactorState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Settings row detail for two-step sign-in. */
fun TwoFactorState?.summary(): String = when {
    this == null -> ""
    totp -> "On"
    else -> "Off"
}

/**
 * Two-step sign-in on the VaultSpec account: an authenticator app instead of emailed codes.
 * VaultSpec Authenticator can also approve sign-ins with a tap once it scans the QR while signed in to the same account.
 */
@Composable
fun TwoFactorScreen(store: PassStore, initial: TwoFactorState?, onChange: (TwoFactorState) -> Unit, onBack: () -> Unit) {
    var state by remember { mutableStateOf(initial) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var codes by remember { mutableStateOf<List<String>?>(null) }
    var setup by remember { mutableStateOf<TotpSetup?>(null) }
    BackHandler(onBack = onBack)

    LaunchedEffect(Unit) {
        runCatching { store.twoFactor() }.onSuccess { state = it; onChange(it) }.onFailure { if (state == null) loadError = it.message }
    }
    fun changed(new: TwoFactorState) { state = new; onChange(new) }

    val shown = codes
    when {
        shown != null -> RecoveryCodesPage(shown, onBack)
        state == null -> FormPage(onBack) {
            Text("Two-step sign-in", style = MaterialTheme.typography.displaySmall)
            if (loadError != null) ErrorText(loadError)
            else Box(Modifier.fillMaxWidth().padding(Space.xl), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(24.dp), color = Palette.muted, strokeWidth = 2.dp)
            }
        }
        state!!.totp -> ManagePage(store, state!!, { changed(it) }, { codes = it }, onBack)
        setup == null -> ChooseMethodPage(store, { setup = it }, onBack)
        else -> ScanPage(store, setup!!, onEnabled = { result -> changed(result.state); codes = result.recoveryCodes }, onBack)
    }
}

@Composable
private fun ChooseMethodPage(store: PassStore, onSetup: (TotpSetup) -> Unit, onBack: () -> Unit) {
    var method by remember { mutableStateOf("vaultspec") }
    var password by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    fun next() {
        if (password.isEmpty() || working) return
        working = true; error = null
        scope.launch { runCatching { store.totpSetup(password, method) }.onSuccess(onSetup).onFailure { error = it.message }; working = false }
    }
    FormPage(onBack) {
        Text("Set up an authenticator app", style = MaterialTheme.typography.displaySmall)
        Text("Once this is on, signing in to VaultSpec Pass asks for your authenticator as well as your password, instead of a code sent to your email. VaultSpec Authenticator keeps signing in with emailed codes.",
             style = MaterialTheme.typography.bodyMedium, color = Palette.muted)
        Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            MethodOption(Icons.Outlined.VerifiedUser, "VaultSpec Authenticator",
                         "Approve sign-ins with a tap on your phone, or use its codes.", method == "vaultspec") { method = "vaultspec" }
            MethodOption(Icons.Outlined.Smartphone, "Another authenticator app",
                         "Google Authenticator, 1Password and others. You'll type a 6-digit code.", method == "other") { method = "other" }
        }
        PassField(password, { password = it }, "Account password", icon = Icons.Outlined.Lock, secret = true,
                  imeAction = ImeAction.Done, onDone = ::next)
        ErrorText(error)
        PrimaryButton("Continue", ::next, working = working, enabled = password.isNotEmpty())
    }
}

@Composable
private fun MethodOption(icon: ImageVector, title: String, detail: String, selected: Boolean, onClick: () -> Unit) {
    val p = Palette
    Row(Modifier.fillMaxWidth().card(Radius.medium, selected = selected).clickable(onClick = onClick).padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        IconDisc(icon, tint = if (selected) p.accentText else p.text, size = 40.dp)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = p.muted)
        }
        Box(Modifier.size(22.dp).clip(CircleShape)
                .then(if (selected) Modifier.background(BrandGradient) else Modifier.border(1.5.dp, p.faint, CircleShape)),
            contentAlignment = Alignment.Center) {
            if (selected) Icon(Icons.Rounded.Check, null, tint = Color.White, modifier = Modifier.size(14.dp))
        }
    }
}

@Composable
private fun ScanPage(store: PassStore, setup: TotpSetup, onEnabled: (com.vaultspec.pass.data.TwoFactorChange) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val vaultspec = setup.method == "vaultspec"
    var typeCode by remember { mutableStateOf(!vaultspec) }
    var scanned by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var enabling by remember { mutableStateOf(false) }

    // VaultSpec Authenticator: wait for the phone to scan the QR, then turn it on without a code
    if (vaultspec) LaunchedEffect(setup) {
        while (true) {
            delay(2000)
            if (enabling) continue
            val claimed = runCatching { store.totpSetupClaimed() }.getOrDefault(false)
            if (!claimed || enabling) continue
            enabling = true; scanned = true
            runCatching { store.totpEnable() }.onSuccess { onEnabled(it); return@LaunchedEffect }
                .onFailure { error = it.message; scanned = false }
            enabling = false
        }
    }

    fun enable() {
        if (code.filter(Char::isDigit).length != 6 || working) return
        working = true; enabling = true; error = null
        scope.launch {
            runCatching { store.totpEnable(code) }.onSuccess(onEnabled).onFailure { error = it.message }
            working = false; enabling = false
        }
    }

    FormPage(onBack) {
        Text(if (vaultspec) "Scan with VaultSpec Authenticator" else "Scan with your authenticator app", style = MaterialTheme.typography.displaySmall)
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { QrImage(setup.uri) }
        if (vaultspec) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Step(1, "Open VaultSpec Authenticator on another phone or tablet.")
                Step(2, "Tap +, then scan this code.")
                Step(3, "If you're signed in to VaultSpec there, it can approve your Pass sign-ins. If not, it adds the code only.")
            }
            Row(Modifier.fillMaxWidth().card(Radius.medium).padding(14.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                CircularProgressIndicator(Modifier.size(18.dp), color = Palette.accentText, strokeWidth = 2.dp)
                Text(if (scanned) "Scanned. Turning it on…" else "Waiting for your phone to scan…", style = MaterialTheme.typography.bodyMedium)
            }
        } else {
            Text("Can't scan? Enter this key in your app. Time-based, 6 digits, 30 seconds.", style = MaterialTheme.typography.bodySmall, color = Palette.muted)
            Row(Modifier.fillMaxWidth().card(Radius.medium).clickable { copySensitive(context, scope, "Setup key", setup.secret) }.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(setup.secret.chunked(4).joinToString(" "), fontFamily = FontFamily.Monospace,
                     style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Icon(Icons.Outlined.ContentCopy, "Copy key", tint = Palette.muted, modifier = Modifier.size(18.dp))
            }
        }
        SecondaryButton("Open in authenticator app on this phone", {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(setup.uri))) }
                .onFailure { error = "No app on this phone opens authenticator links. Scan the code from another device or enter the key." }
        }, icon = Icons.Outlined.OpenInNew)
        if (typeCode) {
            PassField(code, { new -> code = new.filter { it.isDigit() || it == ' ' }.take(7) }, "Code from the app", icon = Icons.Outlined.Key,
                      keyboard = KeyboardType.NumberPassword, imeAction = ImeAction.Done, onDone = ::enable, monospace = true)
            ErrorText(error)
            PrimaryButton("Turn On", ::enable, working = working, enabled = code.filter(Char::isDigit).length == 6)
        } else {
            ErrorText(error)
            TextButton(onClick = { typeCode = true }) { Text("Not signed in on the phone? Enter the code instead", color = Palette.accentText) }
        }
        if (!vaultspec) Text("Use an app on a device you'll always have. Don't keep it only in Pass: you'd need this code to sign in to Pass.",
                             style = MaterialTheme.typography.bodySmall, color = Palette.faint)
    }
}

@Composable
private fun Step(number: Int, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(Space.md)) {
        Box(Modifier.size(22.dp).clip(CircleShape).background(Palette.well), contentAlignment = Alignment.Center) {
            Text("$number", style = MaterialTheme.typography.labelSmall, color = Palette.muted)
        }
        Text(text, style = MaterialTheme.typography.bodyMedium, color = Palette.muted, modifier = Modifier.weight(1f))
    }
}

/** The otpauth:// link as a QR code, dark on white so every scanner reads it. */
@Composable
private fun QrImage(text: String) {
    val bitmap = remember(text) {
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0,
            mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M))
        val pixels = IntArray(matrix.width * matrix.height) { i ->
            if (matrix[i % matrix.width, i / matrix.width]) android.graphics.Color.BLACK else android.graphics.Color.WHITE
        }
        Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888).asImageBitmap()
    }
    Box(Modifier.clip(RoundedCornerShape(Radius.medium)).background(Color.White).padding(14.dp)) {
        Image(bitmap, "QR code for your authenticator app", filterQuality = FilterQuality.None, modifier = Modifier.size(200.dp))
    }
}

@Composable
private fun ManagePage(store: PassStore, state: TwoFactorState, onChange: (TwoFactorState) -> Unit, onCodes: (List<String>) -> Unit, onBack: () -> Unit) {
    var action by remember { mutableStateOf("codes") }
    var password by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    fun submit() {
        if (password.isEmpty() || code.isBlank() || working) return
        working = true; error = null
        scope.launch {
            runCatching {
                if (action == "off") { onChange(store.totpDisable(password, code)); onBack() }
                else store.newRecoveryCodes(password, code).let { onChange(it.state); onCodes(it.recoveryCodes) }
            }.onFailure { error = it.message }
            working = false
        }
    }
    val since = state.enabledAt?.let { runCatching {
        DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withZone(ZoneId.systemDefault()).format(Instant.parse(it))
    }.getOrNull() }
    FormPage(onBack) {
        Text("Two-step sign-in", style = MaterialTheme.typography.displaySmall)
        Row(Modifier.fillMaxWidth().card(Radius.medium).padding(14.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(36.dp).clip(CircleShape).background(Success.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Check, null, tint = Success, modifier = Modifier.size(20.dp))
            }
            Column(Modifier.weight(1f)) {
                Text("Authenticator app on" + (since?.let { " since $it" } ?: ""), style = MaterialTheme.typography.titleMedium)
                Text("${state.recoveryCodesLeft} of 10 recovery codes left" +
                         if (state.approvers > 0) " · approve sign-ins on ${if (state.approvers == 1) "your phone" else "${state.approvers} phones"}" else "",
                     style = MaterialTheme.typography.bodySmall, color = Palette.muted)
            }
        }
        SegmentedControl(listOf("codes" to "New Recovery Codes", "off" to "Turn Off"), action, { action = it; error = null })
        Text(if (action == "off") "Sign-in will go back to codes sent to your email."
             else "Your current recovery codes stop working and you get ten new ones.",
             style = MaterialTheme.typography.bodyMedium, color = Palette.muted)
        PassField(password, { password = it }, "Account password", icon = Icons.Outlined.Lock, secret = true)
        PassField(code, { code = it }, "Authenticator or recovery code", icon = Icons.Outlined.Key, imeAction = ImeAction.Done,
                  onDone = ::submit, monospace = true)
        ErrorText(error)
        PrimaryButton(if (action == "off") "Turn Off" else "Get New Codes", ::submit, working = working,
                      enabled = password.isNotEmpty() && code.isNotBlank(), color = if (action == "off") Danger else null)
    }
}

@Composable
private fun RecoveryCodesPage(codes: List<String>, onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var saved by remember { mutableStateOf(false) }
    FormPage {
        Text("Save your recovery codes", style = MaterialTheme.typography.displaySmall)
        Text("If you lose your authenticator, each code signs you in once. They're shown only now.",
             style = MaterialTheme.typography.bodyMedium, color = Palette.muted)
        Column(Modifier.fillMaxWidth().card(Radius.medium).padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            codes.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth()) {
                    pair.forEach { Text(it, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium,
                                        style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f)) }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            SecondaryButton("Copy", { copySensitive(context, scope, "Recovery codes", codes.joinToString("\n")) },
                            Modifier.weight(1f), icon = Icons.Outlined.ContentCopy)
            SecondaryButton("Share", {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, "VaultSpec recovery codes\n" + codes.joinToString("\n"))
                runCatching { context.startActivity(Intent.createChooser(send, "Save recovery codes")) }
            }, Modifier.weight(1f), icon = Icons.Outlined.OpenInNew)
        }
        Toggle("I've saved these codes somewhere safe", saved) { saved = it }
        PrimaryButton("Done", onDone, enabled = saved)
        Spacer(Modifier.width(1.dp))
    }
}
