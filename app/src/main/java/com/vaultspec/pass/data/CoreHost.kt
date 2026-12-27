package com.vaultspec.pass.data

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.vaultspec.pass.BuildConfig
import com.vaultspec.pass.crypto.VSP
import me.vaultspec.pass.core.AppConfig
import me.vaultspec.pass.core.Keyring
import me.vaultspec.pass.core.PassApp
import me.vaultspec.pass.core.PassException
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/*
 * pass-core on Android: its keyring, its folder, and bringing over what an earlier version of the app kept.
 *
 * The core keeps the vault sealed in its folder (no backup) and its few secrets (the session's refresh token, the
 * VaultSpec session, PIN seals) in a keyring: here, private preferences encrypted with an Android Keystore key that
 * never leaves the device's secure hardware. Biometric unlock stays in [LocalStore]: the key from
 * PassApp.deviceUnlockKey sealed with a Keystore key that needs a fingerprint or face.
 */

/** The core's keyring: each value AES-GCM encrypted with a Keystore key that needs no authentication. */
class KeystoreKeyring(context: Context, private val alias: String = KEY_ALIAS, prefsName: String = PREFS) : Keyring {
    private val prefs: SharedPreferences = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    override fun get(name: String): String? = runCatching {
        val sealed = VSP.unb64(prefs.getString(name, null) ?: return null)
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, sealed, 0, 12))
        cipher.updateAAD(name.toByteArray())
        cipher.doFinal(sealed, 12, sealed.size - 12).decodeToString()
    }.getOrNull()

    override fun set(name: String, value: String) {
        try {
            val cipher = Cipher.getInstance(AES_GCM).apply { init(Cipher.ENCRYPT_MODE, key()) }
            cipher.updateAAD(name.toByteArray())
            val sealed = cipher.iv + cipher.doFinal(value.toByteArray())
            if (!prefs.edit().putString(name, VSP.b64(sealed)).commit()) throw IllegalStateException("not saved")
        } catch (e: Exception) {
            throw PassException.Failed("This device couldn't keep a secret safely: ${e.message}")
        }
    }

    override fun delete(name: String) {
        prefs.edit().remove(name).commit()
    }

    /** Everything, and the key itself: signing out of the last account. */
    fun eraseAll() {
        prefs.edit().clear().commit()
        runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias) }
    }

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(alias, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply { init(spec) }.generateKey()
    }

    companion object {
        const val PREFS = "vaultspec-pass-core-keyring"
        const val KEY_ALIAS = "vsp.core-keyring"
        private const val AES_GCM = "AES/GCM/NoPadding"
    }
}

object CoreHost {
    /** The keyring names pass-core uses (ffi/src/lib.rs). */
    internal const val REFRESH_SECRET = "pass-refresh"
    internal const val CLOUD_SECRET = "pass-cloud"

    /** The same folder [LocalStore] used: the account file is the same, so a signed-in device stays signed in. */
    fun dataDir(context: Context) = File(context.noBackupFilesDir, "vaultspec-pass")

    /**
     * Opens pass-core for this device. The first time after an update from the app's own storage, the session's
     * tokens move into the core's keyring and the old unsealed cache goes (the core syncs again into its own).
     */
    fun open(
        context: Context,
        keyring: KeystoreKeyring = KeystoreKeyring(context),
        local: LocalStore = LocalStore(context),
        dir: File = dataDir(context),
        passApi: String = BuildConfig.API_BASE_URL.trimEnd('/'),
        cloudApi: String = BuildConfig.CLOUD_BASE_URL.trimEnd('/'),
    ): PassApp {
        bringOver(keyring, local, dir)
        val config = AppConfig(cloudApi = cloudApi, passApi = passApi, deviceName = "Android", dataDir = dir.absolutePath, breachApi = "")
        return PassApp.newOn(config, keyring, "android")
    }

    /** Idempotent: only what's still in the old places moves, and only where the core has nothing yet. */
    internal fun bringOver(keyring: Keyring, local: LocalStore, dir: File) {
        local.loadRefreshToken()?.let { token ->
            if (keyring.get(REFRESH_SECRET) == null) keyring.set(REFRESH_SECRET, token)
            local.saveRefreshToken(null)
        }
        local.loadCloudRefreshToken()?.let { token ->
            if (keyring.get(CLOUD_SECRET) == null) {
                keyring.set(CLOUD_SECRET, buildJsonObject { put("refresh", JsonPrimitive(token)); put("v2", JsonPrimitive(local.accountV2)) }.toString())
            }
            local.saveCloudRefreshToken(null)
        }
        File(dir, "cache.json").delete()
        File(dir, "cache.json.tmp").delete()
    }
}

/**
 * Runs a pass-core call off the main thread. The server's refusals arrive as [com.vaultspec.pass.net.ApiClient.ApiException]
 * (with their codes, which the app branches on), everything else as a [PassStore.UserException] ready to show.
 */
internal suspend fun <T> core(call: () -> T): T = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    try { call() } catch (e: PassException) { throw e.forApp() }
}

internal fun PassException.forApp(): Exception = when (this) {
    is PassException.Server -> com.vaultspec.pass.net.ApiClient.ApiException(status.toInt(), code, text)
    is PassException.Offline -> com.vaultspec.pass.net.ApiClient.ApiException.offline
    is PassException.SignedOut -> com.vaultspec.pass.net.ApiClient.ApiException.signedOut
    is PassException.WrongPassword -> PassStore.wrongPassword
    is PassException.Locked -> PassStore.UserException("Unlock first.")
    is PassException.NotFound -> PassStore.UserException(if (what == "vault") "You no longer have access to this vault." else "This $what isn't here any more. Sync and try again.")
    is PassException.Forbidden -> PassStore.readOnly
    is PassException.Failed -> PassStore.UserException(reason.replaceFirstChar { it.uppercase() })
}
