package com.vaultspec.pass.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MarkEmailUnread
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Support
import androidx.compose.material.icons.rounded.Api
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import kotlinx.coroutines.delay
import me.vaultspec.account.NameStatus
import me.vaultspec.account.accountDomains
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.vaultspec.pass.data.PassStore
import kotlinx.coroutines.launch
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import javax.crypto.Cipher
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.flow.first

/** A scrollable form with a readable maximum width, optionally with a back control above it. */
@Composable
fun FormPage(onBack: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize().spotlight().safeDrawingPadding().imePadding()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Space.xl, vertical = Space.lg),
               horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Column(Modifier.widthIn(max = 440.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.lg)) {
                onBack?.let { RoundAction(Icons.AutoMirrored.Rounded.ArrowBack, "Back", it, bordered = true) }
                content()
            }
        }
    }
}

@Composable
private fun Heading(title: String, subtitle: String? = null, icon: (@Composable () -> Unit)? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.sm), modifier = Modifier.padding(bottom = Space.sm)) {
        icon?.let { it(); Spacer(Modifier.height(Space.sm)) }
        Text(title, style = MaterialTheme.typography.displaySmall)
        subtitle?.let { Text(it, style = MaterialTheme.typography.bodyLarge, color = Palette.muted) }
    }
}

/** A lit disc around an icon, at the top of a form. */
@Composable
private fun HeadingIcon(icon: ImageVector) {
    Box(Modifier.size(64.dp).clip(CircleShape).background(litFace()).border(edgeLight(), CircleShape), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = Palette.text, modifier = Modifier.size(28.dp))
    }
}

/** One line of what Pass promises, under a hairline, on the welcome screen. */
@Composable
private fun Promise(title: String, detail: String) {
    Column(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.outline))
        Column(Modifier.padding(vertical = Space.md), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = Palette.muted)
        }
    }
}

/** The first screen: what Pass is in a sentence, three plain promises, and the way in. Same look as VaultSpec Mail's. */
@Composable
fun WelcomeScreen(onCreate: () -> Unit, onSignIn: () -> Unit) {
    val p = Palette
    Box(Modifier.fillMaxSize().background(p.background)) {
        // The security-envelope tint along the top, fading into the paper
        Box(Modifier.fillMaxWidth().height(140.dp).securityTint(p.dark)) {
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(p.background.copy(alpha = 0.25f), p.background))))
        }
        Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = Space.xl, vertical = Space.lg),
               horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = 460.dp).fillMaxWidth()) {
                Spacer(Modifier.height(56.dp))
                LogoBadge(64.dp)
                Spacer(Modifier.height(Space.xl))
                Text("VaultSpec Pass", style = MaterialTheme.typography.labelLarge, color = p.muted)
                Spacer(Modifier.height(Space.sm))
                Text("Every password. Only yours to read.", style = MaterialTheme.typography.headlineMedium,
                     modifier = Modifier.semantics { heading() })
                Spacer(Modifier.height(Space.md))
                Text("Passwords, passkeys, two-factor codes and SSH keys in one vault, encrypted on this phone and synced to your other devices.",
                     style = MaterialTheme.typography.bodyLarge, color = p.muted)
                Spacer(Modifier.height(Space.xl))
                Promise("Sealed here first", "Items are encrypted on this phone before they're synced. We store what we can't read.")
                Promise("Post-quantum keys", "Every vault's key is protected with X-Wing (ML-KEM-768 and X25519).")
                Promise("Open source", "Every line of the app is public on GitHub.")
                Box(Modifier.fillMaxWidth().height(1.dp).background(p.outline))
                Spacer(Modifier.height(40.dp))
                PrimaryButton("Create Account", onCreate)
                Spacer(Modifier.height(Space.md))
                SecondaryButton("Sign In", onSignIn)
                Spacer(Modifier.height(Space.lg))
                Text("One VaultSpec account signs you in to Pass, Mail and Authenticator.",
                     style = MaterialTheme.typography.bodySmall, color = p.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
fun SignUpScreen(store: PassStore, onBack: () -> Unit) {
    val v2 by store.accountsV2.collectAsState()
    LaunchedEffect(Unit) { runCatching { store.checkAccounts() } }
    if (v2 == true) CreateAccountScreen(store, onBack) else OldSignUpScreen(store, onBack)
}

private val nameProblemText = mapOf(
    "too_short" to "Use at least 3 characters.",
    "too_long" to "Use 40 characters or fewer.",
    "bad_character" to "Use letters, numbers, dots, dashes and underscores.",
    "bad_start" to "Start with a letter or number.",
    "bad_end" to "End with a letter or number.",
    "double_separator" to "Don't put two dots, dashes or underscores together.",
    "reserved" to "That name isn't available.",
)

/** Version 2: a username at vaultspecmail.com or vaultspec.me. Keys are made here; the password never leaves the device. */
@Composable
private fun CreateAccountScreen(store: PassStore, onBack: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var domain by rememberSaveable { mutableStateOf(accountDomains.first()) }
    var password by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<NameStatus?>(null) }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    BackHandler(onBack = onBack)
    LaunchedEffect(name) {
        status = null
        if (name.isBlank()) return@LaunchedEffect
        delay(400)
        status = runCatching { store.checkName(name) }.getOrNull()
    }
    val nameNote = when (val s = status) {
        is NameStatus.Available -> "${s.name}@$domain is yours to take."
        NameStatus.Taken -> "That name is taken."
        is NameStatus.Unavailable -> nameProblemText[s.problem] ?: "That name isn't available."
        null -> null
    }
    val ready = status is NameStatus.Available && password.isNotEmpty() && confirmation.isNotEmpty()
    val submit = {
        if (!working && ready) {
            working = true; error = null
            scope.launch {
                runCatching { store.createAccount(name, domain, password, confirmation) }.onFailure { error = it.message }
                working = false
            }
        }
    }
    FormPage(onBack) {
        Heading("Create your account", "One VaultSpec account for Pass, Authenticator and what comes next. Your keys are made on this device; your password never leaves it.")
        PassField(name, { name = it.trim() }, "Username", icon = Icons.Outlined.Person)
        SegmentedControl(accountDomains.map { it to "@$it" }, domain, { domain = it })
        if (nameNote != null) {
            Text(nameNote, style = MaterialTheme.typography.bodySmall,
                 color = if (status is NameStatus.Available) Palette.muted else MaterialTheme.colorScheme.error)
        }
        PassField(password, { password = it }, "Password", icon = Icons.Outlined.Key, secret = true)
        PassField(confirmation, { confirmation = it }, "Confirm password", icon = Icons.Outlined.Shield, secret = true,
                  imeAction = ImeAction.Go, onDone = { submit() })
        StrengthMeter(password)
        Text("At least ${PassStore.MIN_PASSWORD} characters. A few unrelated words make a strong, memorable password.",
             style = MaterialTheme.typography.bodySmall, color = Palette.muted)
        ErrorText(error)
        PrimaryButton("Continue", { submit() }, working = working, workingText = "Making your keys…", enabled = ready)
    }
}

@Composable
private fun OldSignUpScreen(store: PassStore, onBack: () -> Unit) {
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    BackHandler(onBack = onBack)
    val submit = {
        if (!working && email.isNotBlank() && password.isNotEmpty()) {
            working = true; error = null
            scope.launch {
                runCatching { store.signUp(email, password, confirmation) }.onFailure { error = it.message }
                working = false
            }
        }
    }
    FormPage(onBack) {
        Heading("Create your account", "One VaultSpec account for Pass and Authenticator. Its password also unlocks your vault, which is encrypted on this device.")
        PassField(email, { email = it }, "Email", icon = Icons.Outlined.Email, keyboard = KeyboardType.Email)
        PassField(password, { password = it }, "Password", icon = Icons.Outlined.Key, secret = true)
        PassField(confirmation, { confirmation = it }, "Confirm password", icon = Icons.Outlined.Shield, secret = true,
                  imeAction = ImeAction.Go, onDone = { submit() })
        StrengthMeter(password)
        Text("At least ${PassStore.MIN_PASSWORD} characters. A few unrelated words make a strong, memorable password.",
             style = MaterialTheme.typography.bodySmall, color = Palette.muted)
        ErrorText(error)
        PrimaryButton("Continue", { submit() }, working = working, workingText = "Creating your account…",
                      enabled = email.isNotBlank() && password.isNotEmpty())
    }
}

/** Shown once, before the account exists: the only way back in if the password is forgotten. */
@Composable
fun RecoveryKitScreen(store: PassStore) {
    val key = store.pendingRecoveryKey ?: ""
    var saved by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val p = Palette
    val forAccount = store.pendingKitIsAccount
    BackHandler { store.cancelSignUp() }
    FormPage {
        Heading("Save your recovery key",
                if (forAccount) "If you forget your password, this key is the only way back into your VaultSpec account and your vault. VaultSpec never sees it and can't recover your account for you."
                else "Your vault is encrypted with your password. If it's ever reset and you've forgotten the old one, this key is the only way back in. VaultSpec can't recover your vault for you.") {
            HeadingIcon(Icons.Outlined.Support)
        }
        Column(Modifier.fillMaxWidth().card(Radius.large).padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            Text("Recovery key", style = MaterialTheme.typography.labelMedium, color = p.muted)
            Text(key, fontFamily = PlexMono, style = MaterialTheme.typography.titleMedium.copy(lineHeight = 26.sp))
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                PillAction("Copy", Icons.Outlined.ContentCopy, Modifier.weight(1f)) { copySensitive(context, scope, "Recovery key", key) }
                PillAction("Save or Print", Icons.Rounded.IosShare, Modifier.weight(1f)) {
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, "${if (forAccount) "VaultSpec account" else "VaultSpec Pass"} recovery key for ${store.email}\n$key")
                    context.startActivity(Intent.createChooser(send, "Save recovery key"))
                }
            }
        }
        Column(Modifier.fillMaxWidth().card()) {
            Toggle("I've stored it somewhere safe, away from this device", saved) { saved = it }
        }
        ErrorText(error)
        PrimaryButton(if (forAccount) "Continue" else "Set Up Pass", {
            working = true; error = null
            scope.launch { runCatching { store.finishSignUp() }.onFailure { error = it.message }; working = false }
        }, working = working, enabled = saved)
        TextButton(onClick = { store.cancelSignUp() }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Cancel", color = p.muted) }
    }
}

@Composable
private fun PillAction(label: String, icon: ImageVector, modifier: Modifier, onClick: () -> Unit) {
    val p = Palette
    Row(modifier.height(ControlSize.medium).clip(Pill).background(p.raised).clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center) {
        Icon(icon, null, tint = p.text, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(Space.sm))
        Text(label, style = MaterialTheme.typography.labelLarge)
    }
}

/**
 * Waiting for the user's phone: VaultSpec Authenticator shows three numbers and they tap [approval]'s.
 * Polls every 2 seconds; offers a new request or a code instead once it's denied or expired.
 */
@Composable
fun ApproveSignInScreen(store: PassStore, approval: PassStore.Phase.ApproveSignIn) {
    var problem by remember(approval.requestId) { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var secondsLeft by remember(approval.requestId) { mutableStateOf(secondsUntil(approval.expiresAt)) }
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val p = Palette
    LaunchedEffect(approval.requestId) {
        while (secondsLeft > 0) { kotlinx.coroutines.delay(1000); secondsLeft = secondsUntil(approval.expiresAt) }
    }
    LaunchedEffect(approval.requestId) {
        kotlinx.coroutines.delay(1500)
        var late = 0
        while (true) {
            // They may be in VaultSpec Authenticator on this same phone: ask once they're back, when there's a network again
            lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.STARTED) }
            try {
                if (store.checkApproval()) return@LaunchedEffect
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // Denied, expired, or a problem after approval (e.g. unlocking): the wait is over
                problem = e.message ?: "The sign-in wasn't approved."
                return@LaunchedEffect
            }
            // It may have been approved just in time, so the server says when it's too late; a few tries if it can't be reached
            if (secondsUntil(approval.expiresAt) == 0L && ++late > 5) {
                problem = "The request expired before it was approved."
                return@LaunchedEffect
            }
            kotlinx.coroutines.delay(2000)
        }
    }
    fun act(work: suspend () -> Unit) {
        if (working) return
        working = true; error = null
        scope.launch { runCatching { work() }.onFailure { error = it.message }; working = false }
    }
    val ended = problem != null
    BackHandler { store.cancelSignUp() }
    FormPage {
        if (ended) {
            Heading("Not approved", problem.orEmpty()) { HeadingIcon(Icons.Outlined.Shield) }
            PrimaryButton("Send a new request", { act { store.requestApprovalAgain() } }, working = working)
        } else {
            Heading("Approve on your phone",
                "Open the notification from VaultSpec Authenticator and tap this number to sign in as ${approval.email}.") {
                HeadingIcon(Icons.Outlined.Shield)
            }
            Text("${approval.number}", style = MaterialTheme.typography.displayLarge.copy(fontSize = 72.sp, fontWeight = FontWeight.Bold),
                 color = p.text, textAlign = TextAlign.Center,
                 modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Number ${approval.number}" })
            Text("Waiting for your phone \u00b7 ${secondsLeft / 60}:${(secondsLeft % 60).toString().padStart(2, '0')}",
                 style = MaterialTheme.typography.bodySmall, color = p.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        }
        ErrorText(error)
        Row(Modifier.align(Alignment.CenterHorizontally)) {
            TextButton(onClick = { act { store.useCodeInstead() } }, enabled = !working) { Text("Use a code instead") }
            TextButton(onClick = { store.cancelSignUp() }) { Text("Cancel", color = p.muted) }
        }
    }
}

private fun secondsUntil(epochMillis: Long): Long = ((epochMillis - System.currentTimeMillis() + 999) / 1000).coerceAtLeast(0)

/** The code step of signing in: the emailed code, or with [totp] the authenticator app's code or a recovery code. */
@Composable
fun VerifyEmailScreen(store: PassStore, email: String, totp: Boolean = false) {
    var code by remember { mutableStateOf("") }
    var recovery by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    val p = Palette
    val usingRecovery = totp && recovery
    val ready = if (usingRecovery) code.isNotBlank() else code.length == 6
    fun submit(value: String) {
        if ((if (usingRecovery) value.isBlank() else value.length != 6) || working) return
        working = true; error = null
        scope.launch {
            runCatching { store.verify(value) }.onFailure { error = it.message; if (!usingRecovery) code = "" }
            working = false
        }
    }
    fun switchTo(useRecovery: Boolean) {
        recovery = useRecovery; code = ""; error = null
        runCatching { focus.requestFocus() }
    }
    BackHandler { if (usingRecovery) switchTo(false) else store.cancelSignUp() }
    FormPage {
        when {
            usingRecovery -> Heading("Use a recovery code",
                "Enter one of the recovery codes you saved when you set up your authenticator app. Each code works once.") {
                HeadingIcon(Icons.Outlined.Key)
            }
            totp -> Heading("Enter your authenticator code",
                "Open the authenticator app you set up for $email and enter its 6-digit code.") { HeadingIcon(Icons.Outlined.Shield) }
            else -> Heading("Check your email", "Enter the 6-digit code we sent to $email.") { HeadingIcon(Icons.Outlined.MarkEmailUnread) }
        }
        Box {
            if (usingRecovery) {
                PassField(code, { code = it.take(24) }, "Recovery code (xxxxx-xxxxx)", keyboard = KeyboardType.Ascii,
                          imeAction = ImeAction.Done, onDone = { submit(code) }, monospace = true, modifier = Modifier.focusRequester(focus))
            } else {
                PassField(code, { value ->
                    code = value.filter(Char::isDigit).take(6)
                    if (code.length == 6) submit(code)
                }, if (totp) "Authenticator code" else "Verification code", keyboard = KeyboardType.NumberPassword,
                          imeAction = ImeAction.Done, onDone = { submit(code) }, monospace = true, modifier = Modifier.focusRequester(focus))
            }
        }
        ErrorText(error)
        notice?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = p.muted) }
        PrimaryButton(if (usingRecovery) "Sign in" else "Verify", { submit(code) }, working = working, enabled = ready)
        Row(Modifier.align(Alignment.CenterHorizontally)) {
            when {
                usingRecovery -> TextButton(onClick = { switchTo(false) }) { Text("Use the authenticator app") }
                totp -> TextButton(onClick = { switchTo(true) }) { Text("Use a recovery code") }
                else -> TextButton(onClick = {
                    scope.launch { runCatching { store.resendCode() }.onSuccess { notice = "A new code is on its way." }.onFailure { error = it.message } }
                }) { Text("Send a new code") }
            }
            TextButton(onClick = { store.cancelSignUp() }) { Text("Cancel", color = p.muted) }
        }
        if (usingRecovery) {
            Text("Lost your app and your recovery codes? Your data is encrypted, so we can\u2019t restore access for you.",
                 style = MaterialTheme.typography.bodySmall, color = p.muted, textAlign = TextAlign.Center,
                 modifier = Modifier.fillMaxWidth())
        }
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
}

@Composable
fun SignInScreen(store: PassStore, onBack: () -> Unit) {
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    BackHandler(onBack = onBack)
    val submit = {
        if (!working && email.isNotBlank() && password.isNotEmpty()) {
            working = true; error = null
            scope.launch { runCatching { store.signIn(email, password) }.onFailure { error = it.message }; working = false }
        }
    }
    FormPage(onBack) {
        Heading("Sign in", "Use your VaultSpec account, the same one as VaultSpec Authenticator.")
        PassField(email, { email = it }, "Username or email", icon = Icons.Outlined.Email, keyboard = KeyboardType.Email)
        PassField(password, { password = it }, "Account password", icon = Icons.Outlined.Key, secret = true, imeAction = ImeAction.Go,
                  onDone = { submit() })
        ErrorText(error)
        PrimaryButton("Continue", { submit() }, working = working, workingText = "Checking…",
                      enabled = email.isNotBlank() && password.isNotEmpty())
    }
}

@Composable
fun LockScreen(store: PassStore) {
    var password by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmSignOut by remember { mutableStateOf(false) }
    var showingHelp by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val activity = LocalContext.current as FragmentActivity
    val p = Palette
    val unlock = {
        if (!working && password.isNotEmpty()) {
            working = true; error = null
            scope.launch {
                runCatching { store.unlock(password) }.onFailure { error = it.message; password = "" }
                working = false
            }
        }
    }
    val biometric = {
        store.biometricUnlockCipher()?.let { cipher ->
            authenticate(activity, cipher, "Unlock VaultSpec Pass") { ok -> scope.launch { runCatching { store.unlockWithBiometrics(ok) } } }
        }
    }
    FormPage {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
            LogoCircle(40.dp)
            Text("VaultSpec Pass", style = MaterialTheme.typography.titleLarge)
        }
        Column(Modifier.padding(vertical = Space.sm), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                Text("Welcome", style = MaterialTheme.typography.displayMedium)
                IconChip(Icons.Rounded.Lock, width = 56.dp, height = 42.dp)
            }
            Text("back", style = MaterialTheme.typography.displayMedium, color = p.muted)
            Tag(store.email, icon = Icons.Outlined.Lock)
        }
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            PassField(password, { password = it }, if (store.usesSecondPassword) "Second password" else "Account password",
                      icon = Icons.Outlined.Key, secret = true, imeAction = ImeAction.Go, onDone = { unlock() }, modifier = Modifier.weight(1f))
            if (store.biometricsEnabled) {
                Box(Modifier.size(ControlSize.large).cardShape(CircleShape).clickable { biometric() }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Fingerprint, "Unlock with fingerprint or face", tint = p.text, modifier = Modifier.size(24.dp))
                }
            }
        }
        ErrorText(error)
        PrimaryButton("Unlock", { unlock() }, working = working, workingText = "Unlocking…", enabled = password.isNotEmpty())
        if (store.usesSecondPassword) {
            TextButton(onClick = { showingHelp = true }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text("Forgot your second password?", color = p.muted, textAlign = TextAlign.Center)
            }
        }
        TextButton(onClick = { confirmSignOut = true }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text("Not you? Sign out", color = p.muted, textAlign = TextAlign.Center)
        }
    }
    if (showingHelp) {
        InfoDialog("Forgot your password?", PassStore.forgotUnlockHelp(previous = false), onDismiss = { showingHelp = false })
    }
    if (confirmSignOut) {
        ConfirmDialog("Sign out of VaultSpec Pass?", "Your vault stays in your account. You'll need your password to sign in again.",
                      "Sign Out", onConfirm = { scope.launch { store.signOut() } }, onDismiss = { confirmSignOut = false })
    }
    LaunchedEffect(Unit) { if (store.biometricsEnabled) biometric() }
}

/** After signing in: the second password, or the account password from before a reset. */
@Composable
fun UnlockPasswordScreen(store: PassStore, previous: Boolean) {
    var password by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var showingHelp by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    BackHandler { store.cancelSignUp() }
    val submit = {
        if (!working && password.isNotEmpty()) {
            working = true; error = null
            scope.launch { runCatching { store.unlockSignedIn(password) }.onFailure { error = it.message; password = "" }; working = false }
        }
    }
    FormPage {
        if (previous) {
            Heading("Enter your previous password",
                    "Your account password was changed by email, but your vault is still sealed with the old one. Enter it once and Pass will switch to your new password.") {
                HeadingIcon(Icons.Outlined.Key)
            }
        } else {
            Heading("Enter your second password", "Extra security is on: a second password, separate from your account password, unlocks your vault.") {
                HeadingIcon(Icons.Outlined.Shield)
            }
        }
        PassField(password, { password = it }, if (previous) "Previous account password" else "Second password", icon = Icons.Outlined.Key,
                  secret = true, imeAction = ImeAction.Go, onDone = { submit() })
        ErrorText(error)
        PrimaryButton("Unlock", { submit() }, working = working, workingText = "Unlocking…", enabled = password.isNotEmpty())
        TextButton(onClick = { showingHelp = true }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text(if (previous) "Forgot your previous password?" else "Forgot your second password?", color = Palette.muted)
        }
        TextButton(onClick = { store.cancelSignUp() }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Cancel", color = Palette.muted) }
    }
    if (showingHelp) {
        InfoDialog("Forgot your password?", PassStore.forgotUnlockHelp(previous), onDismiss = { showingHelp = false })
    }
}

fun canUseBiometrics(activity: FragmentActivity) =
    BiometricManager.from(activity).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS

/** Shows the system prompt; on success the Keystore-backed cipher is unlocked for one operation. */
fun authenticate(activity: FragmentActivity, cipher: Cipher, title: String, onSuccess: (Cipher) -> Unit) {
    val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
            result.cryptoObject?.cipher?.let(onSuccess)
        }
    })
    val info = BiometricPrompt.PromptInfo.Builder().setTitle(title).setNegativeButtonText("Use Password")
        .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG).build()
    prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher))
}
