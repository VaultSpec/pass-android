package com.vaultspec.pass.credentials

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.CancellationSignal
import android.os.OutcomeReceiver
import androidx.annotation.RequiresApi
import androidx.credentials.exceptions.ClearCredentialException
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.exceptions.CreateCredentialNoCreateOptionException
import androidx.credentials.exceptions.CreateCredentialUnknownException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.provider.AuthenticationAction
import androidx.credentials.provider.BeginCreateCredentialRequest
import androidx.credentials.provider.BeginCreateCredentialResponse
import androidx.credentials.provider.BeginCreatePasswordCredentialRequest
import androidx.credentials.provider.BeginCreatePublicKeyCredentialRequest
import androidx.credentials.provider.BeginGetCredentialRequest
import androidx.credentials.provider.BeginGetCredentialResponse
import androidx.credentials.provider.BeginGetPasswordOption
import androidx.credentials.provider.BeginGetPublicKeyCredentialOption
import androidx.credentials.provider.CreateEntry
import androidx.credentials.provider.CredentialEntry
import androidx.credentials.provider.CredentialProviderService
import androidx.credentials.provider.PasswordCredentialEntry
import androidx.credentials.provider.ProviderClearCredentialStateRequest
import androidx.credentials.provider.PublicKeyCredentialEntry
import com.vaultspec.pass.PassApplication
import com.vaultspec.pass.crypto.WebAuthn
import com.vaultspec.pass.data.ItemType
import com.vaultspec.pass.data.PassStore
import com.vaultspec.pass.data.itemsForApp
import com.vaultspec.pass.data.itemsMatching
import com.vaultspec.pass.data.passkeys
import java.util.concurrent.atomic.AtomicInteger

/**
 * VaultSpec Pass as a Credential Manager provider (Android 14+): passkeys and passwords.
 *
 * The vault has to be open to list anything, so a locked vault answers with one "Unlock" action; the activity unlocks
 * and then lists. Choosing an entry always goes through [CredentialActivity], which checks it's the user before signing.
 */
@RequiresApi(34)
class PassCredentialService : CredentialProviderService() {
    private val store get() = (application as PassApplication).store

    override fun onBeginGetCredentialRequest(request: BeginGetCredentialRequest, cancellationSignal: CancellationSignal,
                                             callback: OutcomeReceiver<BeginGetCredentialResponse, GetCredentialException>) {
        when (store.phase.value) {
            PassStore.Phase.Unlocked -> callback.onResult(entries(this, store, request))
            PassStore.Phase.Locked -> callback.onResult(BeginGetCredentialResponse.Builder()
                .addAuthenticationAction(AuthenticationAction("Unlock VaultSpec Pass", intent(this, CredentialActivity.UNLOCK)))
                .build())
            else -> callback.onResult(BeginGetCredentialResponse())
        }
    }

    override fun onBeginCreateCredentialRequest(request: BeginCreateCredentialRequest, cancellationSignal: CancellationSignal,
                                                callback: OutcomeReceiver<BeginCreateCredentialResponse, CreateCredentialException>) {
        if (request !is BeginCreatePublicKeyCredentialRequest && request !is BeginCreatePasswordCredentialRequest) {
            return callback.onError(CreateCredentialUnknownException())
        }
        if (request is BeginCreatePublicKeyCredentialRequest &&
            runCatching { WebAuthn.parseCreation(request.requestJson).supportsEs256 }.getOrDefault(false).not()) {
            return callback.onError(CreateCredentialNoCreateOptionException())
        }
        val builder = BeginCreateCredentialResponse.Builder()
        when (store.phase.value) {
            PassStore.Phase.Unlocked -> {
                val vaults = store.vaults.value.filter { it.canEdit }
                if (vaults.isEmpty()) return callback.onError(CreateCredentialNoCreateOptionException())
                for (vault in vaults) {
                    builder.addCreateEntry(CreateEntry.Builder(vault.name, intent(this, CredentialActivity.CREATE, vaultId = vault.id))
                        .setDescription("Saves to ${vault.name} in VaultSpec Pass").build())
                }
            }
            PassStore.Phase.Locked -> builder.addCreateEntry(
                CreateEntry.Builder(store.email.ifBlank { "VaultSpec Pass" }, intent(this, CredentialActivity.CREATE))
                    .setDescription("Unlock VaultSpec Pass to save").build())
            else -> return callback.onError(CreateCredentialNoCreateOptionException())
        }
        callback.onResult(builder.build())
    }

    override fun onClearCredentialStateRequest(request: ProviderClearCredentialStateRequest, cancellationSignal: CancellationSignal,
                                               callback: OutcomeReceiver<Void?, ClearCredentialException>) {
        callback.onResult(null)
    }

    companion object {
        private val requestCodes = AtomicInteger(1)

        /** Each entry needs its own PendingIntent: a unique request code, mutable so the system can add the request. */
        fun intent(context: Context, mode: String, itemId: String? = null, passkeyId: String? = null, vaultId: String? = null): PendingIntent {
            val intent = Intent(context, CredentialActivity::class.java).setPackage(context.packageName)
                .putExtra(CredentialActivity.MODE, mode)
                .putExtra(CredentialActivity.ITEM, itemId)
                .putExtra(CredentialActivity.PASSKEY, passkeyId)
                .putExtra(CredentialActivity.VAULT, vaultId)
            return PendingIntent.getActivity(context, requestCodes.getAndIncrement(), intent,
                                             PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }

        /** What an open vault offers for [request]: passkeys for the site, and logins for the site or app. */
        fun entries(context: Context, store: PassStore, request: BeginGetCredentialRequest): BeginGetCredentialResponse {
            val caller = request.callingAppInfo?.let { Caller.of(context, it) }
            val out = mutableListOf<CredentialEntry>()
            for (option in request.beginGetCredentialOptions) {
                when (option) {
                    is BeginGetPublicKeyCredentialOption -> {
                        val options = runCatching { WebAuthn.parseRequest(option.requestJson) }.getOrNull() ?: continue
                        if (caller != null && !caller.mayUse(options.rpId)) continue
                        for ((item, key) in store.passkeys(options.rpId, options.allowed)) {
                            out += PublicKeyCredentialEntry.Builder(
                                context, key.userName.ifBlank { item.payload.username }.ifBlank { "Passkey" },
                                intent(context, CredentialActivity.PASSKEY, itemId = item.id, passkeyId = key.id), option,
                            ).setDisplayName(key.userDisplayName.ifBlank { item.payload.displayTitle }).build()
                        }
                    }
                    is BeginGetPasswordOption -> {
                        val logins = when (caller) {
                            is Caller.Browser -> store.itemsMatching(caller.host)
                            is Caller.App -> store.itemsForApp(caller.packageName)
                            else -> emptyList()
                        }.filter { it.payload.type == ItemType.LOGIN && it.payload.password.isNotEmpty() }
                        for (item in logins) {
                            out += PasswordCredentialEntry.Builder(context, item.payload.username.ifBlank { item.payload.displayTitle },
                                                                   intent(context, CredentialActivity.PASSWORD, itemId = item.id), option)
                                .setDisplayName(item.payload.displayTitle).build()
                        }
                    }
                }
            }
            return BeginGetCredentialResponse.Builder().setCredentialEntries(out).build()
        }
    }
}
