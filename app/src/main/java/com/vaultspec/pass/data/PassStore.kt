package com.vaultspec.pass.data

import android.content.Context
import android.os.Build
import com.vaultspec.pass.BuildConfig
import com.vaultspec.pass.crypto.VSP
import com.vaultspec.pass.crypto.VSPOrg
import com.vaultspec.pass.net.ApiClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import me.vaultspec.account.AccountClient
import me.vaultspec.account.AccountException
import me.vaultspec.account.AccountServerException
import me.vaultspec.account.AccountSession
import me.vaultspec.account.NameStatus
import me.vaultspec.account.SignInResult
import me.vaultspec.account.SignedIn
import java.io.File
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
        /** [totp]: the account has two-step sign-in on, so the code is its authenticator app's, or a recovery code. */
        data class VerifyEmail(val email: String, val totp: Boolean = false) : Phase
        /** Sign-in waiting for the user's phone (VaultSpec Authenticator) to approve it; the phone shows [number] among others. */
        data class ApproveSignIn(val email: String, val number: Int, val requestId: String, val pollToken: String, val expiresAt: Long) : Phase
        /** First use of Pass by this account: keys are made, the recovery key is shown. */
        data object RecoveryKit : Phase
        /** Signed in, but the account password doesn't open the vault: [previous] = it was reset; else a second password is on. */
        data class UnlockPassword(val previous: Boolean) : Phase
        data object Locked : Phase
        data object Unlocked : Phase
    }

    class UserException(message: String) : Exception(message)

    /** A file picked to attach, not yet encrypted or uploaded. */
    class NewFile(val name: String, val mime: String, val bytes: ByteArray)

    companion object {
        const val MIN_PASSWORD = 10
        val wrongPassword get() = UserException("Incorrect password.")
        val conflict get() = UserException("This item was changed on another device. Your copy has been updated; make your edit again.")
        val readOnly get() = UserException("You can view this vault but not change it.")
        val keyChanged get() = UserException("This vault's key is being changed. Try again in a moment.")
        /** Answers that mean you lost access to a vault. */
        private val lostAccess = setOf("forbidden", "not_found")

        /** What to do about a forgotten unlock password. It never reaches VaultSpec, so it can't be reset by email. */
        fun forgotUnlockHelp(previous: Boolean): String = if (previous)
            "Use your recovery key at pass.vaultspec.me. Without it, your vault can't be opened with your new password, and no one at VaultSpec can open it for you. You can start again there with new keys: personal vaults are erased, and vaults at work come back once an admin confirms you."
        else
            "We can't reset a second password: it never reaches VaultSpec. If your vault is open on another device, or opens there with Face ID, Touch ID or your fingerprint, set a new one there in Settings ▸ Extra Security ▸ Forgot It (you'll need your account password). Otherwise use your recovery key at pass.vaultspec.me. Without either, your vault can't be opened, and no one at VaultSpec can open it for you. You can start again there with new keys: personal vaults are erased, and vaults at work come back once an admin confirms you."
    }

    private val local = LocalStore(context)
    /** Decrypted copies of attachments, so other apps can open them. Emptied whenever the vault locks. */
    private val openedFiles = File(context.cacheDir, "attachments").also { it.deleteRecursively() }
    val api = ApiClient(onRefreshTokenChange = { local.saveRefreshToken(it) })

    // Internal, not private: Sharing.kt uses them
    internal var account: AccountKeys? = local.loadAccount()
    private var cache = LocalStore.Cache()
    internal var accountKey: ByteArray? = null
    internal var privateKeys: VSP.PrivateKeys? = null
    /** Sharing: what this device remembers about people's keys, and keys fetched this session. */
    internal var keyPins: MutableMap<String, KeyPin>? = null
    internal val fetchedKeys = mutableMapOf<String, Person>()
    /** Organisations: what this device remembers of their signed records, and what's wrong with them. */
    internal var orgPins: MutableMap<String, OrgPin>? = null
    internal val orgProblems = mutableMapOf<String, String>()
    private val _orgs = MutableStateFlow<List<OrgInfo>>(emptyList())
    /** Organisations you're in (not those you were removed from). */
    val orgs: StateFlow<List<OrgInfo>> = _orgs
    private val _orgInvites = MutableStateFlow<List<OrgInvite>>(emptyList())
    /** Invitations to answer. */
    val orgInvites: StateFlow<List<OrgInvite>> = _orgInvites
    private val _links = MutableStateFlow<List<ItemLink>>(emptyList())
    /** Your links to single items, and vaults other people can open too (Links.kt). */
    val links: StateFlow<List<ItemLink>> = _links
    private val _sharedVaults = MutableStateFlow<List<SharedVault>>(emptyList())
    val sharedVaults: StateFlow<List<SharedVault>> = _sharedVaults
    internal fun setShared(links: List<ItemLink>, vaults: List<SharedVault> = _sharedVaults.value) { _links.value = links; _sharedVaults.value = vaults }
    /** The last breach check, for this session only (Health.kt). */
    val breachCheck = MutableStateFlow<BreachCheck?>(null)
    internal fun dropOrgInvite(id: String) { _orgInvites.value = _orgInvites.value.filter { it.id != id } }
    internal val prefs = context.getSharedPreferences("sharing", Context.MODE_PRIVATE)
    internal fun remoteVault(id: String) = cache.vaults[id]
    internal fun remoteItems(vaultId: String) = cache.items.values.filter { it.vault_id == vaultId }
    /** Vault keys this device checked, why one couldn't be changed, and your teams' keys (VaultKeys.kt). */
    internal var vaultPins: MutableMap<String, VaultPin>? = null
    internal val keyProblems = mutableMapOf<String, String>()
    internal val teamSeeds = mutableMapOf<String, ByteArray>()
    internal var changingKeys = false
    private var pendingSignUp: VSP.NewAccount? = null
    /** Email and account password between the password step and the emailed code. */
    private var pendingCredentials: Pair<String, String>? = null
    private var pendingCloudAccess: String? = null
    private var pendingSession: SessionResponse? = null
    /** VaultSpec accounts, version 2 (OPAQUE sign-in, keys made on the device): the Rust core through vaultspec-account. */
    private val accounts = AccountClient(BuildConfig.CLOUD_BASE_URL, app = "pass", device = "android")
    private var v2Check: Deferred<Boolean>? = null
    /** The version 2 sign-in of this session: its account key opens Pass's key when the vault was sealed with an older password. */
    private var v2: SignedIn? = null
    private var pendingTwoFactor: SignInResult.TwoFactorRequired? = null
    /** What Continue on the recovery kit does when it isn't Pass's own sign-up (the account's kit, after sign-up or the upgrade). */
    private var afterKit: (suspend () -> Unit)? = null
    private val syncLock = Mutex()
    /** Outlives any screen: the sign-in screen disappears as soon as the vault unlocks. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _phase = MutableStateFlow<Phase>(if (account == null) Phase.Welcome else Phase.Locked)
    val phase: StateFlow<Phase> = _phase.asStateFlow()
    private val _vaults = MutableStateFlow<List<VaultInfo>>(emptyList())
    val vaults: StateFlow<List<VaultInfo>> = _vaults.asStateFlow()
    private val _items = MutableStateFlow<List<Item>>(emptyList())
    val items: StateFlow<List<Item>> = _items.asStateFlow()
    private val _selectedVault = MutableStateFlow(local.selectedVault)
    /** The vault the list shows, or null for all vaults. */
    val selectedVault: StateFlow<String?> = _selectedVault.asStateFlow()
    private val _syncError = MutableStateFlow<String?>(null)
    val syncError: StateFlow<String?> = _syncError.asStateFlow()
    private val _syncing = MutableStateFlow(false)
    val syncing: StateFlow<Boolean> = _syncing.asStateFlow()
    /** An otpauth:// link opened from another app, waiting for the vault to be unlocked. */
    val pendingCodeSetup = MutableStateFlow<String?>(null)
    /** Debug builds only: a made-up vault from the debug assets; nothing syncs and it never locks. */
    var isDemo = false
        private set

    var email: String = account?.email ?: ""
        private set
    var pendingRecoveryKey: String? = null
        private set
    /** Whose recovery key the kit shows: the VaultSpec account's (true) or, for older accounts, Pass's own. */
    var pendingKitIsAccount = false
        private set
    /** Null until checked: whether Cloud has version 2 accounts on (sign-up then takes a username). */
    private val _accountsV2 = MutableStateFlow<Boolean?>(null)
    val accountsV2: StateFlow<Boolean?> = _accountsV2.asStateFlow()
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

    /** Checks once whether Cloud has version 2 accounts on. */
    suspend fun checkAccounts(): Boolean {
        val check = v2Check ?: scope.async { accounts.available().also { _accountsV2.value = it } }.also { v2Check = it }
        return check.await()
    }

    suspend fun checkName(name: String): NameStatus = accounts.checkName(name)

    /** A version 2 account: a username, and keys made on this device. Shows the account's recovery key next. */
    suspend fun createAccount(name: String, domain: String, password: String, confirmation: String) {
        if (password.length < MIN_PASSWORD) throw UserException("Use at least $MIN_PASSWORD characters.")
        if (password != confirmation) throw UserException("The passwords don't match.")
        val made = try {
            accounts.signUp(name.trim(), domain, password)
        } catch (e: AccountServerException) {
            throw UserException(e.message ?: "Couldn't create the account. Try again.")
        }
        email = made.signedIn.account.mainAddress ?: name
        showAccountKit(made.recoveryKey) { finishSignInV2(made.signedIn, password) }
    }

    private fun showAccountKit(recoveryKey: String, then: suspend () -> Unit) {
        afterKit = then
        pendingRecoveryKey = recoveryKey
        pendingKitIsAccount = true
        _phase.value = Phase.RecoveryKit
    }

    /**
     * A username, address or (older accounts) email, and the password. Version 2 accounts sign in with OPAQUE, so the
     * password never leaves the device; version 1 accounts sign in the old way, then move to version 2.
     */
    suspend fun signIn(email: String, password: String) {
        if (checkAccounts()) {
            val name = email.trim()
            when (val r = try { accounts.signIn(name, password) } catch (e: AccountServerException) { throw UserException(e.message ?: "Couldn't sign in.") }) {
                is SignInResult.Success -> return finishSignInV2(r.signedIn, password)
                is SignInResult.TwoFactorRequired -> {
                    pendingTwoFactor = r
                    this.email = name
                    pendingCredentials = name to password
                    _phase.value = Phase.VerifyEmail(name, totp = true)
                    return
                }
                is SignInResult.Failed -> if (!r.legacy) throw UserException("Wrong username or password.")
            }
        }
        signInV1(email, password)
    }

    /**
     * Password step of the old sign-in: Cloud checks it, then asks the user's phone to approve when they have one
     * set up, or emails a code, or asks for the authenticator app's.
     */
    private suspend fun signInV1(email: String, password: String) {
        val clean = email.trim().lowercase()
        startSignIn(api.cloudLogin(clean, password, approval = true), clean, password)
    }

    private suspend fun finishSignInV2(signedIn: SignedIn, password: String) {
        v2 = signedIn
        local.accountV2 = true
        finishSignIn(CloudTokens(signedIn.session.accessToken, signedIn.session.refreshToken), password)
    }

    private fun startSignIn(login: ApiClient.CloudLogin, email: String, password: String) {
        when (login) {
            is ApiClient.CloudLogin.ApprovalPending -> {
                this.email = email
                pendingCredentials = email to password
                val expires = runCatching { java.time.Instant.parse(login.expiresAt).toEpochMilli() }
                    .getOrDefault(System.currentTimeMillis() + 120_000)
                _phase.value = Phase.ApproveSignIn(email, login.number, login.requestId, login.pollToken, expires)
            }
            ApiClient.CloudLogin.TotpRequired -> startCode(email, password, totp = true)
            ApiClient.CloudLogin.CodeSent -> startCode(email, password)
        }
    }

    /** Sends a fresh request to the phone. */
    suspend fun requestApprovalAgain() {
        val (email, password) = pendingCredentials ?: return cancelSignUp()
        startSignIn(api.cloudLogin(email, password, approval = true), email, password)
    }

    /** From the approval screen: an emailed or authenticator code instead. */
    suspend fun useCodeInstead() {
        val (email, password) = pendingCredentials ?: return cancelSignUp()
        startSignIn(api.cloudLogin(email, password), email, password)
    }

    /** Asks whether the phone has answered. True once signed in; throws if it was denied or expired. */
    suspend fun checkApproval(): Boolean {
        val approval = _phase.value as? Phase.ApproveSignIn ?: return false
        val (_, password) = pendingCredentials ?: return false
        val cloud = api.cloudApproval(approval.requestId, approval.pollToken) ?: return false
        // The screen may have moved on while the answer was on its way
        if ((_phase.value as? Phase.ApproveSignIn)?.requestId != approval.requestId) return false
        afterOldSignIn(cloud, password)
        return true
    }

    private fun startCode(email: String, password: String, totp: Boolean = false) {
        this.email = email
        pendingCredentials = email to password
        _phase.value = Phase.VerifyEmail(email, totp)
    }

    suspend fun resendCode() {
        val (email, password) = pendingCredentials ?: return
        api.cloudLogin(email, password)
    }

    /** The emailed, authenticator or recovery code: signs in to Cloud, then to Pass; unlocks, or sets Pass up the first time. */
    suspend fun verify(code: String) {
        val (email, password) = pendingCredentials ?: return
        pendingTwoFactor?.let { pending ->
            val signedIn = try {
                accounts.completeTwoFactor(pending, code)
            } catch (e: AccountServerException) {
                throw UserException(e.message ?: "That code didn't work.")
            }
            pendingTwoFactor = null
            return finishSignInV2(signedIn, password)
        }
        afterOldSignIn(api.cloudVerify(email, password, code.trim()), password)
    }

    /** The old sign-in is done. With version 2 on, the account moves to it now, with the password just checked. */
    private suspend fun afterOldSignIn(cloud: CloudTokens, password: String) {
        if (!checkAccounts()) return finishSignIn(cloud, password)
        val session = AccountSession(cloud.accessToken, cloud.refreshToken)
        val up = accounts.upgrade(session, password)
        local.accountV2 = true
        v2 = SignedIn(session, up.account, up.accountKey)
        showAccountKit(up.recoveryKey) { finishSignIn(cloud, password) }
    }

    /** After the second step (a code or the phone's approval): a Pass session, then the vault. */
    private suspend fun finishSignIn(cloud: CloudTokens, password: String) {
        local.saveCloudRefreshToken(cloud.refreshToken)
        val result = api.signIn(cloud.accessToken, deviceName)
        this.email = result.email
        val session = result.session
        if (session == null) {
            // First time this account uses Pass: make the keys with the account password
            val created = withContext(Dispatchers.Default) { VSP.createAccount(result.email, password) }
            pendingSignUp = created
            pendingCloudAccess = cloud.accessToken
            // The account's recovery key reaches the vault (its key is sealed under the account key), so no second kit
            if (v2 != null) return finishSignUp()
            pendingRecoveryKey = VSP.recoveryKeyText(created.recoveryKey)
            pendingKitIsAccount = false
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
            // The account password changed (or was recovered) since the vault was last sealed with it
            if (runCatching { resealFromAccountKey(session.account, password) }.getOrDefault(false)) {
                pendingCredentials = null
                return syncAndPrepare()
            }
            pendingSession = session
            _phase.value = Phase.UnlockPassword(previous = true)
            return
        }
        pendingCredentials = null
        syncAndPrepare()
    }

    /**
     * Version 2: Pass's account key, sealed under the VaultSpec account key, so the account's recovery key (and a
     * password changed elsewhere) can still open the vault. Stored once per account key.
     */
    private suspend fun linkPassKey() {
        val signedIn = v2 ?: return
        val key = accountKey ?: return
        val stored = runCatching { accounts.productKey(signedIn, "pass") }.getOrNull()
        if (stored != null && stored.contentEquals(key)) return
        runCatching {
            accounts.setProductKey(signedIn, "pass", key)
            v2 = SignedIn(signedIn.session, accounts.account(signedIn.session), signedIn.accountKey)
        }                                       // else tried again at the next sign-in
    }

    /**
     * The vault was sealed with an earlier account password. With a version 2 sign-in, Pass's key comes from the
     * account key instead, and the vault is sealed again with the current password. False if that isn't possible.
     */
    private suspend fun resealFromAccountKey(keys: AccountKeys, password: String): Boolean {
        val signedIn = v2 ?: return false
        val key = accounts.productKey(signedIn, "pass") ?: return false
        val privates = VSP.decryptPrivateKeys(key, keys.private_keys)
        val credentials = withContext(Dispatchers.Default) { VSP.credentials(password, key) }
        val signature = VSP.sign(privates, VSP.resetUnlockMessage(keys.user_id, VSP.unb64(credentials.salt), VSP.unb64(credentials.auth_key)))
        val reauth = accounts.reauth(signedIn.session, password)
        api.resetSecondPassword(signedIn.session.accessToken, ApiClient.AccountProof.ReauthToken(reauth), credentials, signature, unlockMode = "account")
        open(keys.copy(kdf = credentials.kdf, salt = credentials.salt, account_key_password = credentials.account_key_password,
                       unlock_mode = "account"), key, privates)
        return true
    }

    /** After the recovery kit: creates the Pass account and opens it. */
    suspend fun finishSignUp() {
        // Kept until it works, so Continue can be pressed again after a failure
        afterKit?.let { then ->
            afterKit = null
            try { then() } catch (e: Exception) { if (afterKit == null) afterKit = then; throw e }
            return
        }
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
        afterKit = null
        pendingTwoFactor = null
        v2 = null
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
        askedTwoStep = false
        v2 = null
        if (_phase.value != Phase.Unlocked || isDemo) return
        accountKey = null
        privateKeys = null
        keyPins = null
        fetchedKeys.clear()
        orgPins = null
        orgProblems.clear()
        vaultPins = null
        keyProblems.clear()
        teamSeeds.clear()
        _orgs.value = emptyList()
        _orgInvites.value = emptyList()
        setShared(emptyList(), emptyList())
        breachCheck.value = null
        _vaults.value = emptyList()
        _items.value = emptyList()
        openedFiles.deleteRecursively()
        _phase.value = Phase.Locked
    }

    suspend fun signOut() {
        v2 = null
        reporter.clear()
        api.logout()
        local.loadCloudRefreshToken()?.let { runCatching { api.cloudLogout(it) } }
        local.eraseAll()
        openedFiles.deleteRecursively()
        _selectedVault.value = null
        account = null
        cache = LocalStore.Cache()
        accountKey = null
        privateKeys = null
        keyPins = null
        fetchedKeys.clear()
        orgPins = null
        orgProblems.clear()
        vaultPins = null
        keyProblems.clear()
        teamSeeds.clear()
        _orgs.value = emptyList()
        _orgInvites.value = emptyList()
        setShared(emptyList(), emptyList())
        breachCheck.value = null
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
            linkPassKey()
            sync()
            if (_syncError.value == null && _vaults.value.none { it.orgId == null }) runCatching { createVault("Personal") }
        }
    }

    suspend fun sync() {
        if (_phase.value != Phase.Unlocked || isDemo) return
        syncLock.withLock {
            _syncing.value = true
            try {
                fetchChanges()
                _syncError.value = null
                if (twoStepIsOn()) fetchChanges()
                // Neither may hold up or fail the vault itself
                checkOrgs(cache.orgs)
                rebuild()
                try {
                    val invites = api.orgInvites()
                    if (_phase.value == Phase.Unlocked) _orgInvites.value = invites
                } catch (e: ApiClient.ApiException) { /* kept as they were */ }
                if (makePrivateVaults(cache.vaults.values.filter { it.kind == "private" }.mapNotNull { it.org_id }.toSet())) fetchChanges()
                scope.launch { runCatching { changeStaleKeys() } }
                scope.launch { runCatching { loadShared() } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _syncError.value = e.message
            } finally {
                _syncing.value = false
            }
        }
    }

    /** What your organisations ask this app to do. */
    val rules get() = OrgRules.of(orgs.value.map { it.remote })
    private var askedTwoStep = false

    /**
     * An organisation holds its vaults back because this device signed in before two-step sign-in was on. Asks once per
     * unlock whether it is now; true means sync again, to get the vaults.
     */
    private suspend fun twoStepIsOn(): Boolean {
        if (askedTwoStep || orgs.value.none { "two_step" in it.withheld }) return false
        askedTwoStep = true
        return try { api.checkTwoStep(freshCloudAccess()) } catch (e: CancellationException) { throw e } catch (e: Exception) { false }
    }

    private suspend fun fetchChanges() {
        cache = cache.apply(api.sync(cache.revision))
        local.saveCache(cache)
        rebuild()
    }

    /** Decrypts the cache into vaults and items. Anything that doesn't open is skipped, not fatal. */
    internal fun rebuild() {
        if (privateKeys == null) return
        val orgs = cache.orgs.filter { it.status != "removed" }.map { OrgInfo(it, orgProblems[it.id]) }.sortedBy { it.name.lowercase() }
        _orgs.value = orgs
        val opened = cache.vaults.values.mapNotNull { vault ->
            val key = openKey(vault, cache.orgs) ?: return@mapNotNull null
            val meta = vault.metadata?.let { m -> runCatching { VSP.decryptJson(key, m, VSP.AAD.vault(vault.id)) }.getOrNull() }
            fun text(k: String) = meta?.get(k)?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
            val myTeams = orgs.firstOrNull { it.id == vault.org_id }?.remote?.teams.orEmpty()
            val role = VaultKeys.highest(listOf(vault.role) + vault.teams.map { it.role })
            val manager = role == "owner" || role == "admin"
            val readOnly = orgs.firstOrNull { it.id == vault.org_id }?.isReadOnly == true
            VaultInfo(vault.id, text("name") ?: "Vault", role, key, text("icon").orEmpty(), epoch = vault.key_epoch ?: 1,
                addedBy = if (vault.role == "owner") null else if (vault.wrapped_key == null) vault.teams.firstOrNull()?.added_by else vault.added_by,
                invitesReady = if (manager) vault.invites_ready ?: 0 else 0, orgId = vault.org_id, isPrivateWork = vault.kind == "private",
                canDelete = if (vault.org_id == null) vault.role == "owner" else manager && !readOnly && vault.kind != "private" &&
                    orgs.any { it.id == vault.org_id && it.remote.role in Orgs.MANAGERS },
                through = vault.teams.map { r -> myTeams.firstOrNull { it.id == r.team_id }?.name ?: "A team" },
                isDirect = vault.wrapped_key != null, needsNewKey = vault.needs_new_key,
                keyProblem = if (vault.needs_new_key) keyProblems[vault.id] else null, isReadOnly = readOnly)
            // Personal vaults first, yours before others'; then each organisation's, your private work vault first
        }.sortedWith(compareBy({ v -> if (v.orgId == null) -1 else orgs.indexOfFirst { it.id == v.orgId } },
                               { if (if (it.orgId == null) it.isOwner else it.isPrivateWork) 0 else 1 }, { it.name.lowercase() }))
        _vaults.value = opened
        if (_selectedVault.value != null && opened.none { it.id == _selectedVault.value }) selectVault(null)
        val byId = opened.associateBy { it.id }
        _items.value = cache.items.values.mapNotNull { remote ->
            val vault = byId[remote.vault_id] ?: return@mapNotNull null
            val data = remote.data ?: return@mapNotNull null
            // Both item formats (protocol §8.2); version 1 only while the vault is at epoch 1
            val payload = runCatching {
                VSP.json.parseToJsonElement(VSPOrg.openItem(data, vault.key, vault.epoch, vault.id, remote.id).decodeToString()) as JsonObject
            }.getOrNull() ?: return@mapNotNull null
            Item(remote.id, remote.vault_id, remote.version, ItemPayload(payload))
        }.sortedBy { it.payload.displayTitle.lowercase() }
    }

    /** Opens a made-up vault (debug assets/demo.json) without an account or a server, for screen recordings. */
    fun loadDemo(json: String) {
        val demo = kotlinx.serialization.json.Json.parseToJsonElement(json) as JsonObject
        fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull ?: ""
        isDemo = true
        email = demo.str("email")
        _vaults.value = (demo["vaults"] as kotlinx.serialization.json.JsonArray).map { v ->
            v as JsonObject
            VaultInfo(v.str("id"), v.str("name"), v.str("role"), ByteArray(32), v.str("icon"))
        }
        _items.value = (demo["items"] as kotlinx.serialization.json.JsonArray).mapIndexed { i, e ->
            e as JsonObject
            Item("demo-$i", e.str("vault"), 1, ItemPayload(e["payload"] as JsonObject))
        }.sortedBy { it.payload.displayTitle.lowercase() }
        selectVault(null)
        fun link(title: String, emails: List<String>, once: Boolean, views: Int, days: Long, status: String = "active") =
            _items.value.firstOrNull { it.payload.title == title }?.let {
                ItemLink("link-$title", it.id, title, it.payload.type, ItemLinks.url("demo", "demo"), emails, once, views,
                         java.time.Instant.now().plus(days, java.time.temporal.ChronoUnit.DAYS), status)
            }
        setShared(listOfNotNull(link("Home Wi-Fi", emptyList(), false, 3, 14), link("Netflix", listOf("maya@example.com"), false, 0, 7),
                                link("GitHub", emptyList(), true, 1, 30, "opened")),
                  listOf(SharedVault("v-family", 2), SharedVault("v-work", 1, 1)))
        _phase.value = Phase.Unlocked
    }

    // ─── Editing ─────────────────────────────────────────────────────────────

    // ─── Vaults ──────────────────────────────────────────────────────────────

    fun selectVault(id: String?) {
        _selectedVault.value = id
        local.selectedVault = id
    }

    internal fun vaultMetadata(key: ByteArray, id: String, name: String, icon: String): VSP.Envelope {
        val fields = mutableMapOf("name" to JsonPrimitive(name.trim()))
        if (icon.isNotBlank()) fields["icon"] = JsonPrimitive(icon)
        return VSP.encryptJson(key, JsonObject(fields), VSP.AAD.vault(id))
    }

    /** A new vault, owned by this account or, with [org], by that organisation. Returns its id. */
    suspend fun createVault(name: String, icon: String = "", org: OrgInfo? = null): String {
        if (name.isBlank()) throw UserException("Give the vault a name.")
        if (org != null) return postOrgVault(org.id, "shared", name, icon).also { sync() }
        val keys = privateKeys ?: throw UserException("Unlock first.")
        val saved = account ?: throw UserException("Unlock first.")
        val id = UUID.randomUUID().toString()
        val key = VSP.randomBytes(32)
        val wrapped = withContext(Dispatchers.Default) { VSP.wrapVaultKey(key, keys.publicKeys(), id, saved.user_id) }
        api.createVault(id, vaultMetadata(key, id, name, icon), wrapped)
        sync()
        return id
    }

    suspend fun updateVault(vault: VaultInfo, name: String, icon: String) {
        if (name.isBlank()) throw UserException("Give the vault a name.")
        withKey(vault.id) { api.updateVault(it.id, vaultMetadata(it.key, it.id, name, icon), it.epoch) }
        sync()
    }

    /** Deletes the vault and everything in it, for everyone it's shared with. Owner only. */
    suspend fun deleteVault(vault: VaultInfo) {
        if (_vaults.value.count { it.isOwner } <= 1 && vault.isOwner) throw UserException("You need at least one vault of your own.")
        api.deleteVault(vault.id)
        if (_selectedVault.value == vault.id) selectVault(null)
        sync()
    }

    /** Moves [item] to another vault, with its files. It gets a new id there. */
    suspend fun move(item: Item, toVaultId: String): Item {
        if (_vaults.value.none { it.id == toVaultId && it.canEdit }) throw UserException("Choose a vault you can edit.")
        if (_vaults.value.firstOrNull { it.id == item.vaultId }?.canEdit != true) throw cannotEdit(item.vaultId)
        val newId = UUID.randomUUID().toString()
        try {
            val remote = sealAndSend(item.payload, toVaultId, newId) { target, data ->
                api.moveItem(item.vaultId, item.id, item.version, toVaultId, newId, data, target.epoch)
            }
            cache = cache.copy(items = cache.items - item.id + (newId to remote))
            local.saveCache(cache)
            rebuild()
            return Item(newId, toVaultId, remote.version, item.payload)
        } catch (e: ApiClient.ApiException) {
            if (e.code == "version_conflict") { sync(); throw conflict }
            if (e.code in lostAccess) { sync(); throw readOnly }
            throw e
        }
    }

    /** Seals an item with its vault's current key and sends it. Every item write goes through here. */
    private suspend fun <T> sealAndSend(payload: ItemPayload, vaultId: String, id: String, send: suspend (VaultInfo, VSPOrg.SealedItem) -> T): T =
        withKey(vaultId) { vault ->
            if (!vault.canEdit) throw cannotEdit(vaultId)
            try {
                send(vault, VaultKeys.sealItem(payload, vault, id, cache.personal_key_changes))
            } catch (e: ApiClient.ApiException) {
                noticeReadOnly(e, vaultId)
                throw e
            }
        }

    /** The server refused a change because the plan ran out since the last sync: sync, so the vault looks read-only too. */
    private suspend fun noticeReadOnly(e: Exception, vaultId: String) {
        if (e is ApiClient.ApiException && e.code == "read_only" && _vaults.value.firstOrNull { it.id == vaultId }?.canEdit == true) sync()
    }

    /** Forgets a vault on this device at once (you left it); the next sync confirms. */
    internal fun dropVault(id: String) {
        cache = cache.copy(vaults = cache.vaults - id, items = cache.items.filterValues { it.vault_id != id })
        local.saveCache(cache)
        if (_selectedVault.value == id) selectVault(null)
        rebuild()
    }

    /** Why a vault can't be changed: its organisation's plan, or your own role. */
    private fun cannotEdit(vaultId: String): UserException {
        val vault = _vaults.value.firstOrNull { it.id == vaultId }?.takeIf { it.isReadOnly } ?: return readOnly
        return _orgs.value.firstOrNull { it.id == vault.orgId }?.let { UserException(it.readOnlyReason) } ?: readOnly
    }

    // ─── Activity ────────────────────────────────────────────────────────────

    private val reporter = ActivityReporter(scope) { org, events -> api.report(org, events) }

    /** Tells a work vault's organisation that a secret of [item] was shown, copied or used. Nothing for personal vaults. */
    fun report(what: Reported, item: Item) {
        val org = _vaults.value.firstOrNull { it.id == item.vaultId }?.orgId ?: return
        if (!isDemo) reporter.add(org, ReportedEvent(what.type, item.vaultId, item.id))
    }

    // ─── Items ───────────────────────────────────────────────────────────────

    /**
     * Creates or updates an item. [newFiles] are encrypted and uploaded first, then listed in the item;
     * [removed] files are deleted once the item no longer lists them. A stale version syncs and throws [conflict].
     */
    suspend fun save(payload: ItemPayload, existing: Item?, vaultId: String, newFiles: List<NewFile> = emptyList(),
                     removed: List<Attachment> = emptyList()): Item {
        val vault = _vaults.value.firstOrNull { it.id == vaultId } ?: throw UserException("Choose a vault.")
        // Every write comes through here (the app, AutoFill, passkeys): viewers can't change anything
        if (!vault.canEdit) throw cannotEdit(vaultId)
        checkKey(vault)   // before uploading any files
        val id = existing?.id ?: UUID.randomUUID().toString()
        val uploaded = mutableListOf<Attachment>()
        try {
            for (file in newFiles) uploaded += upload(vaultId, id, file)
        } catch (e: Exception) {
            discard(vaultId, uploaded)
            noticeReadOnly(e, vaultId)
            throw e
        }
        val final = if (newFiles.isEmpty() && removed.isEmpty()) payload
            else payload.withAttachments(payload.attachments.filter { kept -> removed.none { it.id == kept.id } } + uploaded)
        try {
            val remote = sealAndSend(final, vaultId, id) { v, data -> api.putItem(vaultId, id, data, existing?.version ?: 0, v.epoch) }
            cache = cache.copy(items = cache.items + (id to remote))
            local.saveCache(cache)
            rebuild()
            discard(vaultId, removed)
            return Item(id, vaultId, remote.version, final)
        } catch (e: Exception) {
            discard(vaultId, uploaded)
            if (e is ApiClient.ApiException && e.code == "version_conflict") { sync(); throw conflict }
            if (e is ApiClient.ApiException && e.code in lostAccess) { sync(); throw readOnly }
            throw e
        }
    }

    private suspend fun discard(vaultId: String, files: List<Attachment>) {
        files.forEach { runCatching { api.deleteAttachment(vaultId, it.id) } }
    }

    /** Encrypts [file] with a new key of its own and uploads it straight to storage. */
    private suspend fun upload(vaultId: String, itemId: String, file: NewFile): Attachment {
        if (file.bytes.size > VSP.ATTACHMENT_MAX_BYTES) throw UserException("“${file.name}” is over 25 MB.")
        val id = UUID.randomUUID().toString()
        val key = VSP.randomBytes(32)
        val blob = withContext(Dispatchers.Default) { VSP.encryptAttachment(key, file.bytes, id) }
        val slot = api.newAttachment(vaultId, itemId, id, blob.size)
        api.upload(slot.upload_url, slot.upload_headers, blob)
        try {
            api.completeAttachment(vaultId, id)
        } catch (e: ApiClient.ApiException) {
            if (e.code != "upload_missing") throw e
            delay(1500)
            api.completeAttachment(vaultId, id)
        }
        return Attachment(id, file.name, file.mime, file.bytes.size.toLong(), VSP.b64(key))
    }

    /** Downloads and decrypts a file to this app's cache, so it can be opened or shared. Deleted on lock. */
    suspend fun open(item: Item, file: Attachment): File {
        val dir = File(openedFiles, file.id)
        val name = file.name.replace(Regex("[/\\\u0000]"), "_").take(120).ifBlank { "file" }
        val target = File(dir, name)
        if (target.exists() && target.length() == file.size) return target
        val link = api.attachmentDownload(item.vaultId, file.id)
        val blob = api.download(link.download_url)
        val data = withContext(Dispatchers.Default) {
            try { VSP.decryptAttachment(VSP.unb64(file.key), blob, file.id) }
            catch (e: Exception) { throw UserException("“${file.name}” couldn't be decrypted.") }
        }
        withContext(Dispatchers.IO) { dir.mkdirs(); target.writeBytes(data) }
        return target
    }

    suspend fun storageUsage(): StorageUsage = api.storageUsage()

    suspend fun delete(item: Item) {
        if (_vaults.value.firstOrNull { it.id == item.vaultId }?.canEdit != true) throw cannotEdit(item.vaultId)
        try {
            api.deleteItem(item.vaultId, item.id, item.version)
            cache = cache.copy(items = cache.items - item.id)
            local.saveCache(cache)
            rebuild()
        } catch (e: ApiClient.ApiException) {
            if (e.code == "version_conflict") { sync(); throw conflict }
            noticeReadOnly(e, item.vaultId)
            throw e
        }
    }

    // ─── Account ─────────────────────────────────────────────────────────────

    private fun checkNew(new: String, confirmation: String) {
        if (new.length < MIN_PASSWORD) throw UserException("Use at least $MIN_PASSWORD characters.")
        if (new != confirmation) throw UserException("The passwords don't match.")
    }

    private fun checkNewSecond(new: String, confirmation: String) {
        val least = rules.secondPasswordLength
        if (new.length < least) throw UserException("Use at least $least characters.")
        checkNew(new, confirmation)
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

    /**
     * Checks the VaultSpec account password; throws if it's wrong. Version 1 accounts send it to Cloud; version 2
     * accounts prove it with OPAQUE (/v2/reauth), and the reauth token stands in for it at Pass.
     */
    private suspend fun accountPasswordProof(password: String, access: String): ApiClient.AccountProof {
        val incorrect = UserException("Incorrect account password.")
        if (local.accountV2) {
            return try {
                ApiClient.AccountProof.ReauthToken(accounts.reauth(AccountSession(access, ""), password))
            } catch (e: AccountException.WrongPassword) {
                throw incorrect
            }
        }
        try {
            api.cloudVerifyPassword(access, password)
        } catch (e: ApiClient.ApiException) {
            if (e.code == "invalid_credentials") throw incorrect
            throw e
        }
        return ApiClient.AccountProof.Password(password)
    }

    /** The VaultSpec account password (also the authenticator's). Re-seals the vault too when it unlocks it. */
    suspend fun changeAccountPassword(current: String, new: String, confirmation: String) {
        val saved = account ?: return
        val least = if (local.accountV2) MIN_PASSWORD else 8
        if (new.length < least) throw UserException("Use at least $least characters.")
        if (new != confirmation) throw UserException("The passwords don't match.")
        // Check before changing anything, so the vault never ends up sealed with a password it doesn't know
        val currentMaster = if (saved.usesSecondPassword) null
            else verifyUnlockPassword(saved, current, UserException("Incorrect account password."))
        if (local.accountV2) {
            val access = freshCloudAccess()
            val session = AccountSession(access, local.loadCloudRefreshToken() ?: "")
            val next = try {
                accounts.changePassword(session, accounts.account(session), current, new)
            } catch (e: AccountException.WrongPassword) {
                throw UserException("Incorrect account password.")
            }
            local.saveCloudRefreshToken(next.refreshToken)
        } else {
            val tokens = api.cloudChangePassword(freshCloudAccess(), current, new)
            local.saveCloudRefreshToken(tokens.refreshToken)
        }
        if (currentMaster != null) reseal(saved, currentMaster, new, "account")
    }

    /** Extra security: from now on a second password, not the account password, unlocks the vault. */
    suspend fun addSecondPassword(accountPassword: String, new: String, confirmation: String) {
        val saved = account ?: return
        if (saved.usesSecondPassword) return
        checkNewSecond(new, confirmation)
        val master = verifyUnlockPassword(saved, accountPassword, UserException("Incorrect account password."))
        if (new == accountPassword) throw UserException("Use a different password from your account password.")
        reseal(saved, master, new, "second_password")
        scope.launch { sync() }                 // an organisation may have been waiting for this
    }

    suspend fun changeSecondPassword(current: String, new: String, confirmation: String) {
        val saved = account ?: return
        checkNewSecond(new, confirmation)
        val master = verifyUnlockPassword(saved, current, UserException("Incorrect second password."))
        reseal(saved, master, new, "second_password")
    }

    /**
     * Forgot the second password: sets a new one from here, where the vault is open, with the account password.
     * Signed with the account's keys, so only a device with the open vault can do it. There's no email reset.
     */
    suspend fun resetSecondPassword(accountPassword: String, new: String, confirmation: String) {
        val saved = account
        val key = accountKey
        val keys = privateKeys
        if (saved == null || key == null || keys == null || !saved.usesSecondPassword) throw UserException("Unlock your vault first.")
        checkNewSecond(new, confirmation)
        if (new == accountPassword) throw UserException("Use a different password from your account password.")
        val credentials = withContext(Dispatchers.Default) { VSP.credentials(new, key) }
        val signature = VSP.sign(keys, VSP.resetUnlockMessage(saved.user_id, VSP.unb64(credentials.salt), VSP.unb64(credentials.auth_key)))
        val access = freshCloudAccess()
        val proof = accountPasswordProof(accountPassword, access)
        try {
            api.resetSecondPassword(access, proof, credentials, signature)
        } catch (e: ApiClient.ApiException) {
            if (e.code == "invalid_credentials") throw UserException("Incorrect account password.")
            throw e
        }
        val updated = saved.copy(kdf = credentials.kdf, salt = credentials.salt, account_key_password = credentials.account_key_password)
        local.saveAccount(updated)
        account = updated
    }

    /** Back to unlocking with the account password, which VaultSpec confirms first. */
    suspend fun removeSecondPassword(secondPassword: String, accountPassword: String) {
        val saved = account ?: return
        val master = verifyUnlockPassword(saved, secondPassword, UserException("Incorrect second password."))
        accountPasswordProof(accountPassword, freshCloudAccess())
        reseal(saved, master, accountPassword, "account")
    }

    suspend fun deleteAccount(password: String) {
        val saved = account ?: return
        val master = masterKey(password, saved.salt, saved.kdf)
        api.deleteAccount(VSP.authKey(master))
        signOut()
    }
}
