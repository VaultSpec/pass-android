package com.vaultspec.pass.data

import android.content.Context
import android.os.Build
import com.vaultspec.pass.crypto.VSP
import com.vaultspec.pass.net.ApiClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.util.UUID
import javax.crypto.Cipher

/**
 * The app's state: who is signed in, whether the vault is unlocked, and the decrypted items.
 * Keys exist in memory only while unlocked; on disk there is only ciphertext (LocalStore).
 */
class PassStore(context: Context) {
    sealed interface Phase {
        data object Welcome : Phase
        /** The emailed code of a VaultSpec account sign-in or sign-up. */
        data class VerifyEmail(val email: String) : Phase
        /** First use of Pass by this account: keys are made, the recovery key is shown. */
        data object RecoveryKit : Phase
        /** Signed in, but the account password doesn't open the vault: [previous] = it was reset; else a second password is on. */
        data class UnlockPassword(val previous: Boolean) : Phase
        data object Locked : Phase
        data object Unlocked : Phase
    }

    class UserException(message: String) : Exception(message)

    companion object {
        const val MIN_PASSWORD = 10
        val wrongPassword get() = UserException("Incorrect password.")
        val conflict get() = UserException("This item was changed on another device. Your copy has been updated; make your edit again.")
    }

    private val local = LocalStore(context)
    val api = ApiClient(onRefreshTokenChange = { local.saveRefreshToken(it) })

    private var account: AccountKeys? = local.loadAccount()
    private var cache = LocalStore.Cache()
    private var accountKey: ByteArray? = null
    private var privateKeys: VSP.PrivateKeys? = null
    private var pendingSignUp: VSP.NewAccount? = null
    /** Email and account password between the password step and the emailed code. */
    private var pendingCredentials: Pair<String, String>? = null
    private var pendingCloudAccess: String? = null
    private var pendingSession: SessionResponse? = null
    private val syncLock = Mutex()
    /** Outlives any screen: the sign-in screen disappears as soon as the vault unlocks. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _phase = MutableStateFlow<Phase>(if (account == null) Phase.Welcome else Phase.Locked)
    val phase: StateFlow<Phase> = _phase.asStateFlow()
    private val _vaults = MutableStateFlow<List<VaultInfo>>(emptyList())
    val vaults: StateFlow<List<VaultInfo>> = _vaults.asStateFlow()
    private val _items = MutableStateFlow<List<Item>>(emptyList())
    val items: StateFlow<List<Item>> = _items.asStateFlow()
    private val _syncError = MutableStateFlow<String?>(null)
    val syncError: StateFlow<String?> = _syncError.asStateFlow()
    private val _syncing = MutableStateFlow(false)
    val syncing: StateFlow<Boolean> = _syncing.asStateFlow()

    var email: String = account?.email ?: ""
        private set
    var pendingRecoveryKey: String? = null
        private set
    val fingerprint get() = account?.public_keys?.keys()?.fingerprint ?: ""
    val usesSecondPassword get() = account?.usesSecondPassword == true
    val biometricsEnabled get() = local.biometricsEnabled
    var autoLockSeconds: Int
        get() = local.autoLockSeconds
        set(value) { local.autoLockSeconds = value }

    init { api.restore(local.loadRefreshToken()) }

    private val deviceName = "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}"

    // ─── VaultSpec account: email + account password + emailed code ──────────

    /** A new VaultSpec account (the same account the authenticator uses). Cloud emails a code. */
    suspend fun signUp(email: String, password: String, confirmation: String) {
        if (password.length < MIN_PASSWORD) throw UserException("Use at least $MIN_PASSWORD characters.")
        if (password != confirmation) throw UserException("The passwords don't match.")
        val clean = email.trim().lowercase()
        api.cloudRegister(clean, password)
        startCode(clean, password)
    }

    /** Password step of signing in: Cloud checks it and emails a code. */
    suspend fun signIn(email: String, password: String) {
        val clean = email.trim().lowercase()
        api.cloudLogin(clean, password)
        startCode(clean, password)
    }

    private fun startCode(email: String, password: String) {
        this.email = email
        pendingCredentials = email to password
        _phase.value = Phase.VerifyEmail(email)
    }

    suspend fun resendCode() {
        val (email, password) = pendingCredentials ?: return
        api.cloudLogin(email, password)
    }

    /** The emailed code: signs in to Cloud, then to Pass; unlocks, or sets Pass up the first time. */
    suspend fun verify(code: String) {
        val (email, password) = pendingCredentials ?: return
        val cloud = api.cloudVerify(email, password, code)
        local.saveCloudRefreshToken(cloud.refreshToken)
        val result = api.signIn(cloud.accessToken, deviceName)
        this.email = result.email
        val session = result.session
        if (session == null) {
            // First time this account uses Pass: make the keys with the account password
            val created = withContext(Dispatchers.Default) { VSP.createAccount(result.email, password) }
            pendingSignUp = created
            pendingCloudAccess = cloud.accessToken
            pendingRecoveryKey = VSP.recoveryKeyText(created.recoveryKey)
            _phase.value = Phase.RecoveryKit
            return
        }
        api.adopt(session)
        if (session.account.usesSecondPassword) {
            pendingSession = session
            _phase.value = Phase.UnlockPassword(previous = false)
            return
        }
        try {
            unlockWith(session.account, masterKey(password, session.account.salt, session.account.kdf))
        } catch (e: VSP.DecryptionException) {
            // The account password was reset by email since the vault was last sealed with it
            pendingSession = session
            _phase.value = Phase.UnlockPassword(previous = true)
            return
        }
        pendingCredentials = null
        syncAndPrepare()
    }

    /** After the recovery kit: creates the Pass account and opens it. */
    suspend fun finishSignUp() {
        val pending = pendingSignUp ?: return
        val access = freshCloudAccess(pendingCloudAccess)
        val session = api.setup(access, deviceName, pending.registration)
        api.adopt(session)
        open(session.account, pending.accountKey, pending.privateKeys)
        pendingSignUp = null; pendingRecoveryKey = null; pendingCloudAccess = null; pendingCredentials = null
        syncAndPrepare()
    }

    /**
     * Unlocks a fresh sign-in with the second password, or with the previous account password after
     * a reset (and then re-seals the vault with the current account password).
     */
    suspend fun unlockSignedIn(password: String) {
        val session = pendingSession ?: return
        val keys = session.account
        val master = masterKey(password, keys.salt, keys.kdf)
        val (key, _) = runCatching { VSP.unlock(master, keys.account_key_password, keys.private_keys) }.getOrElse { throw wrongPassword }
        var current = keys
        val accountPassword = pendingCredentials?.second
        if ((_phase.value as? Phase.UnlockPassword)?.previous == true && accountPassword != null) {
            val credentials = withContext(Dispatchers.Default) { VSP.credentials(accountPassword, key) }
            api.changePassword(VSP.authKey(master), credentials, "account")
            current = keys.copy(kdf = credentials.kdf, salt = credentials.salt, account_key_password = credentials.account_key_password)
            unlockWith(current, masterKey(accountPassword, current.salt, current.kdf))
        } else {
            unlockWith(current, master)
        }
        pendingSession = null; pendingCredentials = null
        syncAndPrepare()
    }

    fun cancelSignUp() {
        pendingSignUp = null
        pendingRecoveryKey = null
        pendingCredentials = null
        pendingCloudAccess = null
        if (pendingSession != null) { pendingSession = null; api.clear() }
        _phase.value = if (account == null) Phase.Welcome else Phase.Locked
    }

    /** A Cloud access token: [candidate] if given, else one from the saved Cloud refresh token. */
    private suspend fun freshCloudAccess(candidate: String? = null): String {
        val refresh = local.loadCloudRefreshToken() ?: return candidate ?: throw ApiClient.ApiException.signedOut
        return try {
            val tokens = api.cloudRefresh(refresh)
            local.saveCloudRefreshToken(tokens.refreshToken)
            tokens.accessToken
        } catch (e: ApiClient.ApiException) {
            if (e.status == 401) throw UserException("Your VaultSpec sign-in has expired. Sign out and sign in again to change it.")
            throw e
        }
    }

    // ─── Lock, unlock ────────────────────────────────────────────────────────

    /** Works offline: the password opens the account key saved on this device. */
    suspend fun unlock(password: String) {
        val saved = account ?: run { _phase.value = Phase.Welcome; return }
        val master = masterKey(password, saved.salt, saved.kdf)
        try { unlockWith(saved, master) } catch (e: VSP.DecryptionException) { throw wrongPassword }
        syncAndPrepare()
    }

    fun biometricUnlockCipher(): Cipher? = if (local.biometricsEnabled) local.biometricDecryptCipher() else null

    suspend fun unlockWithBiometrics(cipher: Cipher) {
        val saved = account ?: return
        val key = local.readBiometricKey(cipher)
        open(saved, key, VSP.decryptPrivateKeys(key, saved.private_keys))
        syncAndPrepare()
    }

    fun biometricEnrolCipher(): Cipher = local.biometricEncryptCipher()

    fun enableBiometrics(cipher: Cipher) { accountKey?.let { local.storeBiometricKey(cipher, it) } }

    fun disableBiometrics() = local.disableBiometrics()

    fun lock() {
        if (_phase.value != Phase.Unlocked) return
        accountKey = null
        privateKeys = null
        _vaults.value = emptyList()
        _items.value = emptyList()
        _phase.value = Phase.Locked
    }

    suspend fun signOut() {
        api.logout()
        local.loadCloudRefreshToken()?.let { runCatching { api.cloudLogout(it) } }
        local.eraseAll()
        account = null
        cache = LocalStore.Cache()
        accountKey = null
        privateKeys = null
        _vaults.value = emptyList()
        _items.value = emptyList()
        email = ""
        _phase.value = Phase.Welcome
    }

    private suspend fun masterKey(password: String, salt: String, kdf: VSP.KdfParams) =
        withContext(Dispatchers.Default) { VSP.masterKey(password, VSP.unb64(salt), kdf) }

    private fun unlockWith(keys: AccountKeys, master: ByteArray) {
        val (key, privates) = VSP.unlock(master, keys.account_key_password, keys.private_keys)
        open(keys, key, privates)
    }

    private fun open(keys: AccountKeys, key: ByteArray, privates: VSP.PrivateKeys) {
        local.saveAccount(keys)
        if (account?.user_id != keys.user_id) cache = LocalStore.Cache()
        account = keys
        email = keys.email
        accountKey = key
        privateKeys = privates
        if (cache.revision == 0L) cache = local.loadCache()
        rebuild()
        _phase.value = Phase.Unlocked
    }

    // ─── Sync ────────────────────────────────────────────────────────────────

    private fun syncAndPrepare() {
        scope.launch {
            sync()
            if (_syncError.value == null && _vaults.value.isEmpty()) runCatching { createVault("Personal") }
        }
    }

    suspend fun sync() {
        if (_phase.value != Phase.Unlocked) return
        syncLock.withLock {
            _syncing.value = true
            try {
                cache = cache.apply(api.sync(cache.revision))
                local.saveCache(cache)
                _syncError.value = null
                rebuild()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _syncError.value = e.message
            } finally {
                _syncing.value = false
            }
        }
    }

    /** Decrypts the cache into vaults and items. Anything that doesn't open is skipped, not fatal. */
    private fun rebuild() {
        val keys = privateKeys ?: return
        val userId = account?.user_id ?: return
        val opened = cache.vaults.values.mapNotNull { vault ->
            val wrapped = vault.wrapped_key ?: return@mapNotNull null
            val key = runCatching { VSP.unwrapVaultKey(wrapped, keys, vault.id, userId) }.getOrNull() ?: return@mapNotNull null
            val name = vault.metadata?.let { m ->
                runCatching { VSP.decryptJson(key, m, VSP.AAD.vault(vault.id))["name"]?.jsonPrimitive?.contentOrNull }.getOrNull()
            }
            VaultInfo(vault.id, name ?: "Vault", vault.role, key)
        }.sortedWith(compareBy({ if (it.role == "owner") 0 else 1 }, { it.name.lowercase() }))
        _vaults.value = opened
        val vaultKeys = opened.associate { it.id to it.key }
        _items.value = cache.items.values.mapNotNull { remote ->
            val key = vaultKeys[remote.vault_id] ?: return@mapNotNull null
            val data = remote.data ?: return@mapNotNull null
            val payload = runCatching { VSP.decryptJson(key, data, VSP.AAD.item(remote.vault_id, remote.id)) }.getOrNull()
                ?: return@mapNotNull null
            Item(remote.id, remote.vault_id, remote.version, ItemPayload(payload))
        }.sortedBy { it.payload.displayTitle.lowercase() }
    }

    // ─── Editing ─────────────────────────────────────────────────────────────

    suspend fun createVault(name: String) {
        val keys = privateKeys ?: return
        val saved = account ?: return
        val id = UUID.randomUUID().toString()
        val key = VSP.randomBytes(32)
        val wrapped = withContext(Dispatchers.Default) { VSP.wrapVaultKey(key, keys.publicKeys(), id, saved.user_id) }
        api.createVault(id, VSP.encryptJson(key, JsonObject(mapOf("name" to JsonPrimitive(name))), VSP.AAD.vault(id)), wrapped)
        sync()
    }

    /** Creates or updates an item. A stale version syncs and throws [conflict]. */
    suspend fun save(payload: ItemPayload, existing: Item?, vaultId: String): Item {
        val vault = _vaults.value.firstOrNull { it.id == vaultId } ?: throw UserException("Choose a vault.")
        val id = existing?.id ?: UUID.randomUUID().toString()
        val envelope = VSP.encryptJson(vault.key, payload.fields, VSP.AAD.item(vaultId, id))
        try {
            val remote = api.putItem(vaultId, id, envelope, existing?.version ?: 0)
            cache = cache.copy(items = cache.items + (id to remote))
            local.saveCache(cache)
            rebuild()
            return Item(id, vaultId, remote.version, payload)
        } catch (e: ApiClient.ApiException) {
            if (e.code == "version_conflict") { sync(); throw conflict }
            throw e
        }
    }

    suspend fun delete(item: Item) {
        try {
            api.deleteItem(item.vaultId, item.id, item.version)
            cache = cache.copy(items = cache.items - item.id)
            local.saveCache(cache)
            rebuild()
        } catch (e: ApiClient.ApiException) {
            if (e.code == "version_conflict") { sync(); throw conflict }
            throw e
        }
    }

    // ─── Account ─────────────────────────────────────────────────────────────

    private fun checkNew(new: String, confirmation: String) {
        if (new.length < MIN_PASSWORD) throw UserException("Use at least $MIN_PASSWORD characters.")
        if (new != confirmation) throw UserException("The passwords don't match.")
    }

    /** The master key of [password] if it opens the account key; else [wrongPassword]. */
    private suspend fun verifyUnlockPassword(saved: AccountKeys, password: String, error: UserException = wrongPassword): ByteArray {
        val master = masterKey(password, saved.salt, saved.kdf)
        runCatching { VSP.unlock(master, saved.account_key_password, saved.private_keys) }.getOrElse { throw error }
        return master
    }

    private suspend fun reseal(saved: AccountKeys, currentMaster: ByteArray, password: String, mode: String) {
        val key = accountKey ?: return
        val credentials = withContext(Dispatchers.Default) { VSP.credentials(password, key) }
        api.changePassword(VSP.authKey(currentMaster), credentials, mode)
        val updated = saved.copy(kdf = credentials.kdf, salt = credentials.salt, account_key_password = credentials.account_key_password,
                                 unlock_mode = mode)
        local.saveAccount(updated)
        account = updated
    }

    /** The VaultSpec account password (also the authenticator's). Re-seals the vault too when it unlocks it. */
    suspend fun changeAccountPassword(current: String, new: String, confirmation: String) {
        val saved = account ?: return
        if (new.length < 8) throw UserException("Use at least 8 characters.")
        if (new != confirmation) throw UserException("The passwords don't match.")
        // Check before changing anything, so the vault never ends up sealed with a password it doesn't know
        val currentMaster = if (saved.usesSecondPassword) null
            else verifyUnlockPassword(saved, current, UserException("Incorrect account password."))
        val tokens = api.cloudChangePassword(freshCloudAccess(), current, new)
        local.saveCloudRefreshToken(tokens.refreshToken)
        if (currentMaster != null) reseal(saved, currentMaster, new, "account")
    }

    /** Extra security: from now on a second password, not the account password, unlocks the vault. */
    suspend fun addSecondPassword(accountPassword: String, new: String, confirmation: String) {
        val saved = account ?: return
        if (saved.usesSecondPassword) return
        checkNew(new, confirmation)
        val master = verifyUnlockPassword(saved, accountPassword, UserException("Incorrect account password."))
        if (new == accountPassword) throw UserException("Use a different password from your account password.")
        reseal(saved, master, new, "second_password")
    }

    suspend fun changeSecondPassword(current: String, new: String, confirmation: String) {
        val saved = account ?: return
        checkNew(new, confirmation)
        val master = verifyUnlockPassword(saved, current, UserException("Incorrect second password."))
        reseal(saved, master, new, "second_password")
    }

    /** Back to unlocking with the account password, which VaultSpec confirms first. */
    suspend fun removeSecondPassword(secondPassword: String, accountPassword: String) {
        val saved = account ?: return
        val master = verifyUnlockPassword(saved, secondPassword, UserException("Incorrect second password."))
        try {
            api.cloudVerifyPassword(freshCloudAccess(), accountPassword)
        } catch (e: ApiClient.ApiException) {
            if (e.code == "invalid_credentials") throw UserException("Incorrect account password.")
            throw e
        }
        reseal(saved, master, accountPassword, "account")
    }

    suspend fun deleteAccount(password: String) {
        val saved = account ?: return
        val master = masterKey(password, saved.salt, saved.kdf)
        api.deleteAccount(VSP.authKey(master))
        signOut()
    }
}
