package com.vaultspec.pass.credentials

import android.app.Activity
import android.app.KeyguardManager
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.RequiresApi
import androidx.biometric.BiometricManager.Authenticators
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.credentials.CreatePasswordRequest
import androidx.credentials.CreatePasswordResponse
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.CreatePublicKeyCredentialResponse
import androidx.credentials.GetCredentialResponse
import androidx.credentials.GetPublicKeyCredentialOption
import androidx.credentials.PasswordCredential
import androidx.credentials.PublicKeyCredential
import androidx.credentials.exceptions.CreateCredentialUnknownException
import androidx.credentials.exceptions.GetCredentialUnknownException
import androidx.credentials.exceptions.domerrors.InvalidStateError
import androidx.credentials.exceptions.publickeycredential.CreatePublicKeyCredentialDomException
import androidx.credentials.provider.PendingIntentHandler
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.vaultspec.pass.PassApplication
import com.vaultspec.pass.crypto.VSP
import com.vaultspec.pass.crypto.WebAuthn
import com.vaultspec.pass.data.ItemPayload
import com.vaultspec.pass.data.ItemType
import com.vaultspec.pass.data.PassStore
import com.vaultspec.pass.data.Reported
import com.vaultspec.pass.data.createPasskey
import com.vaultspec.pass.data.hostIsWithin
import com.vaultspec.pass.data.passkeys
import com.vaultspec.pass.ui.ErrorText
import com.vaultspec.pass.ui.FormPage
import com.vaultspec.pass.ui.LockScreen
import com.vaultspec.pass.ui.LogoCircle
import com.vaultspec.pass.ui.Palette
import com.vaultspec.pass.ui.PassTheme
import com.vaultspec.pass.ui.SecondaryButton
import com.vaultspec.pass.ui.Space
import kotlinx.coroutines.launch

/**
 * Where a Credential Manager choice is carried out: unlocks the vault if needed, checks it's the user, then
 * signs in with a passkey, fills a password, or saves a new passkey or password.
 */
@RequiresApi(34)
class CredentialActivity : FragmentActivity() {
    companion object {
        const val MODE = "mode"
        const val ITEM = "item"
        const val PASSKEY = "passkey"
        const val VAULT = "vault"

        const val UNLOCK = "unlock"
        const val PASSWORD = "password"
        const val CREATE = "create"
    }

    private val store get() = (application as PassApplication).store
    private val mode get() = intent.getStringExtra(MODE).orEmpty()
    private val error = mutableStateOf<String?>(null)
    /** Unlocking here counts as checking it's the user; an already open vault asks for the screen lock. */
    private var unlockedHere = false
    private var started = false

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        unlockedHere = store.phase.value != PassStore.Phase.Unlocked
        setContent {
            PassTheme {
                val phase by store.phase.collectAsState()
                when (phase) {
                    PassStore.Phase.Locked -> LockScreen(store)
                    PassStore.Phase.Unlocked -> {
                        Working(error.value)
                        LaunchedEffect(Unit) { if (!started) { started = true; begin() } }
                    }
                    else -> Message("Open VaultSpec Pass and sign in first.")
                }
            }
        }
    }

    private fun begin() {
        if (mode == UNLOCK || unlockedHere) return run()
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (keyguard?.isDeviceSecure != true) return run()
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = run()
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = cancel()
        })
        val title = if (mode == CREATE) "Save to VaultSpec Pass" else "Sign in with VaultSpec Pass"
        prompt.authenticate(BiometricPrompt.PromptInfo.Builder().setTitle(title)
            .setAllowedAuthenticators(Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL).build())
    }

    private fun run() {
        lifecycleScope.launch {
            runCatching {
                when (mode) {
                    UNLOCK -> unlockAndList()
                    PASSKEY -> signIn()
                    PASSWORD -> fillPassword()
                    CREATE -> create()
                    else -> cancel()
                }
            }.onFailure { e ->
                if (e is PassStore.UserException || e.message != null) error.value = e.message ?: "Something went wrong."
                fail(e.message ?: "Something went wrong.")
            }
        }
    }

    private fun finishWith(result: Intent) { setResult(Activity.RESULT_OK, result); finish() }

    private fun cancel() { setResult(Activity.RESULT_CANCELED); finish() }

    private fun fail(message: String) {
        val result = Intent()
        if (mode == CREATE) PendingIntentHandler.setCreateCredentialException(result, CreateCredentialUnknownException(message))
        else PendingIntentHandler.setGetCredentialException(result, GetCredentialUnknownException(message))
        finishWith(result)
    }

    private fun unlockAndList() {
        val request = PendingIntentHandler.retrieveBeginGetCredentialRequest(intent) ?: return cancel()
        val result = Intent()
        PendingIntentHandler.setBeginGetCredentialResponse(result, PassCredentialService.entries(this, store, request))
        finishWith(result)
    }

    private fun signIn() {
        val request = PendingIntentHandler.retrieveProviderGetCredentialRequest(intent) ?: return cancel()
        val option = request.credentialOptions.filterIsInstance<GetPublicKeyCredentialOption>().firstOrNull() ?: return cancel()
        val options = WebAuthn.parseRequest(option.requestJson)
        val caller = Caller.of(this, request.callingAppInfo)
        if (!caller.mayUse(options.rpId)) return fail("This app can't use passkeys for ${options.rpId}.")
        val itemId = intent.getStringExtra(ITEM)
        val passkeyId = intent.getStringExtra(PASSKEY)
        val (item, key) = store.passkeys(options.rpId, options.allowed).firstOrNull { (item, key) -> item.id == itemId && key.id == passkeyId }
            ?: return fail("That passkey isn't in your vault any more.")
        val (clientDataJson, clientDataHash) = clientData(caller, "webauthn.get", options.challenge, option.clientDataHash)
            ?: return fail("The browser didn't send what's needed to sign in.")
        val json = WebAuthn.assertionResponse(VSP.unb64(key.credentialId), VSP.unb64(key.userHandle), VSP.unb64(key.key),
                                              key.rpId, clientDataJson, clientDataHash)
        val result = Intent()
        PendingIntentHandler.setGetCredentialResponse(result, GetCredentialResponse(PublicKeyCredential(json)))
        store.report(Reported.USED, item)
        finishWith(result)
    }

    /** A browser hashes its own clientDataJSON; for an app VaultSpec Pass writes it, naming the app's certificate. */
    private fun clientData(caller: Caller, type: String, challenge: String, browserHash: ByteArray?): Pair<ByteArray, ByteArray>? =
        when (caller) {
            is Caller.Browser -> browserHash?.let { "{}".toByteArray() to it }
            is Caller.App -> WebAuthn.clientDataJson(type, challenge, caller.origin, caller.packageName).let { it to WebAuthn.sha256(it) }
            is Caller.Untrusted -> null
        }

    private fun fillPassword() {
        val request = PendingIntentHandler.retrieveProviderGetCredentialRequest(intent) ?: return cancel()
        val item = store.items.value.firstOrNull { it.id == intent.getStringExtra(ITEM) } ?: return fail("That login isn't in your vault any more.")
        val caller = Caller.of(this, request.callingAppInfo)
        if (caller is Caller.Untrusted) return fail("This app can't use your passwords.")
        val result = Intent()
        PendingIntentHandler.setGetCredentialResponse(result, GetCredentialResponse(PasswordCredential(item.payload.username, item.payload.password)))
        store.report(Reported.USED, item)
        finishWith(result)
    }

    /** The vault chosen in the system sheet, else the one open in the app, else the first one that can be edited. */
    private fun targetVault(): String? {
        val editable = store.vaults.value.filter { it.canEdit }
        val chosen = intent.getStringExtra(VAULT)
        return editable.firstOrNull { it.id == chosen }?.id
            ?: editable.firstOrNull { it.id == store.selectedVault.value }?.id
            ?: editable.firstOrNull { it.isOwner }?.id ?: editable.firstOrNull()?.id
    }

    private suspend fun create() {
        val request = PendingIntentHandler.retrieveProviderCreateCredentialRequest(intent) ?: return cancel()
        val vaultId = targetVault() ?: return fail("You don't have a vault you can save to.")
        val caller = Caller.of(this, request.callingAppInfo)
        when (val call = request.callingRequest) {
            is CreatePublicKeyCredentialRequest -> {
                val options = WebAuthn.parseCreation(call.requestJson)
                if (!options.supportsEs256) return fail("This site doesn't accept the kind of passkey VaultSpec Pass makes.")
                if (!caller.mayUse(options.rpId)) return fail("This app can't make passkeys for ${options.rpId}.")
                if (options.excluded.isNotEmpty() && store.passkeys(options.rpId, options.excluded).isNotEmpty()) {
                    val result = Intent()
                    PendingIntentHandler.setCreateCredentialException(result,
                        CreatePublicKeyCredentialDomException(InvalidStateError(), "You already have a passkey for this account."))
                    return finishWith(result)
                }
                val (clientDataJson, _) = clientData(caller, "webauthn.create", options.challenge, call.clientDataHash)
                    ?: return fail("The browser didn't send what's needed to make a passkey.")
                val made = store.createPasskey(options.rpId, options.rpName, options.userName, options.userDisplayName, options.userId, vaultId)
                val json = WebAuthn.registrationResponse(made.credentialId, clientDataJson, made.privateKey, options.rpId)
                val result = Intent()
                PendingIntentHandler.setCreateCredentialResponse(result, CreatePublicKeyCredentialResponse(json))
                finishWith(result)
            }
            is CreatePasswordRequest -> {
                val site = when (caller) {
                    is Caller.Browser -> "https://${caller.host}"
                    is Caller.App -> "androidapp://${caller.packageName}"
                    is Caller.Untrusted -> return fail("This app can't save passwords.")
                }
                val host = ItemPayload.host(site).orEmpty()
                val existing = store.items.value.firstOrNull { item ->
                    item.vaultId == vaultId && item.payload.type == ItemType.LOGIN && item.payload.username.equals(call.id, ignoreCase = true) &&
                        item.payload.urls.any { it == site || (host.isNotEmpty() && ItemPayload.host(it)?.let { h -> hostIsWithin(h, host) } == true) }
                }
                val base = existing?.payload ?: ItemPayload.new(ItemType.LOGIN)
                val title = base.title.ifBlank { if (caller is Caller.Browser) caller.host else appLabel(caller) }
                val payload = base.edited(title, mapOf("username" to call.id, "password" to call.password),
                                          (base.urls + site).distinct(), base.notes, base.favorite, base.customFields)
                store.save(payload, existing, existing?.vaultId ?: vaultId)
                val result = Intent()
                PendingIntentHandler.setCreateCredentialResponse(result, CreatePasswordResponse())
                finishWith(result)
            }
            else -> cancel()
        }
    }

    private fun appLabel(caller: Caller): String {
        val pkg = (caller as? Caller.App)?.packageName ?: return ""
        return runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
    }
}

@androidx.compose.runtime.Composable
private fun Working(error: String?) = FormPage {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
        LogoCircle(40.dp)
        Text("VaultSpec Pass", style = MaterialTheme.typography.titleLarge)
    }
    if (error == null) Text("One moment…", color = Palette.muted) else ErrorText(error)
}

@androidx.compose.runtime.Composable
private fun Message(text: String) = FormPage {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
        LogoCircle(40.dp)
        Text("VaultSpec Pass", style = MaterialTheme.typography.titleLarge)
    }
    Text(text, color = Palette.muted)
    val activity = androidx.compose.ui.platform.LocalContext.current as? Activity
    SecondaryButton("Close", { activity?.finish() })
}
