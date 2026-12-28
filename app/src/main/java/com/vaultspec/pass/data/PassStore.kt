package com.vaultspec.pass.data

import android.content.Context
import android.os.Build
import com.vaultspec.pass.BuildConfig
import com.vaultspec.pass.crypto.VSP
import com.vaultspec.pass.net.ApiClient
import me.vaultspec.pass.core.AppState
import me.vaultspec.pass.core.CloudSignedIn
import me.vaultspec.pass.core.ItemUse
import me.vaultspec.pass.core.PassApp
import me.vaultspec.pass.core.PassStep
import me.vaultspec.pass.core.VaultRole
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.vaultspec.account.AccountClient
import me.vaultspec.account.AccountException
import me.vaultspec.account.AccountOfflineException
import me.vaultspec.account.AccountServerException
import me.vaultspec.account.AccountSession
import me.vaultspec.account.NameStatus
import me.vaultspec.account.SignInResult
import me.vaultspec.account.SignedIn
import java.io.File
import java.util.UUID
import javax.crypto.Cipher

/**
 * The app's state: who is signed in, whether the vault is unlocked, and the decrypted items, as the screens see it.
 * pass-core ([PassApp]) does the work: the session, keys (in memory only while unlocked), the sealed cache, sharing,
 * organisations and links. This class keeps the screens' view of it, and the VaultSpec account sign-in that comes
 * before Pass's own.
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
    private val keyring = KeystoreKeyring(context)
    /** pass-core: everything about Pass itself. */
    val app: PassApp = CoreHost.open(context, keyring, local)
    /** The older VaultSpec sign-in (email codes, the phone's approval) and Have I Been Pwned's ranges; no Pass session. */
    val api = ApiClient(onRefreshTokenChange = {})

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
    /** Email and account password between the password step and the emailed code. */
    private var pendingCredentials: Pair<String, String>? = null
    /** VaultSpec accounts, version 2 (OPAQUE sign-in, keys made on the device): the Rust core through vaultspec-account. */
    private val accounts = AccountClient(BuildConfig.CLOUD_BASE_URL, app = "pass", device = "android")
    private var v2Check: Deferred<Boolean>? = null
    private var pendingTwoFactor: SignInResult.TwoFactorRequired? = null
    /** The phone approved and the account is signed in: what's left, kept so it can be tried again if the connection drops. */
    private var finishApproved: (suspend () -> Unit)? = null
    /** What Continue on the recovery kit does when it isn't Pass's own sign-up (the account's kit, after sign-up or the upgrade). */
    private var afterKit: (suspend () -> Unit)? = null
    /** pass-core is in the middle of a sign-in (a second password, the previous one, or Pass's recovery kit). */
    private var coreSignIn = false
    private val syncLock = Mutex()
    /** Outlives any screen: the sign-in screen disappears as soon as the vault unlocks. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _phase = MutableStateFlow(restingPhase())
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

    /** The account as its owner sees it: its main VaultSpec address once it has a username. Compose state: it can change after a sync. */
    var email: String by mutableStateOf((app.state() as? AppState.Locked)?.email ?: "")
        private set
    var pendingRecoveryKey: String? = null
        private set
    /** Whose recovery key the kit shows: the VaultSpec account's (true) or, for older accounts, Pass's own. */
    var pendingKitIsAccount = false
        private set
    /** Null until checked: whether Cloud has version 2 accounts on (sign-up then takes a username). */
    private val _accountsV2 = MutableStateFlow<Boolean?>(null)
    val accountsV2: StateFlow<Boolean?> = _accountsV2.asStateFlow()
    /** Your own key's fingerprint, for comparing with what others see; empty while locked. */
    var fingerprint: String = ""
        private set
    val usesSecondPassword get() = (app.state() as? AppState.Locked)?.secondPassword ?: secondPassword
    private var secondPassword = false
    val biometricsEnabled get() = local.biometricsEnabled
    var autoLockSeconds: Int
        get() = local.autoLockSeconds
        set(value) { local.autoLockSeconds = value }

    private fun restingPhase(): Phase = if (app.state() is AppState.SignedOut) Phase.Welcome else Phase.Locked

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
                    // The phone first, when one is set up for it; a code if not, or if it can't be asked
                    val asked = try { api.cloudAskPhone(r.loginId) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
                    if (asked != null) startSignIn(asked, name, password) else startCode(name, password, totp = true)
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
        local.accountV2 = true
        // Pass's key as the account keeps it: opens the vault after the password was changed elsewhere
        val passKey = runCatching { accounts.productKey(signedIn, "pass") }.getOrNull()
        finishSignIn(CloudTokens(signedIn.session.accessToken, signedIn.session.refreshToken), password,
                     me.vaultspec.pass.core.AccountKeys(signedIn.account.id, signedIn.accountKey, passKey))
    }

    private fun startSignIn(login: ApiClient.CloudLogin, email: String, password: String) {
        when (login) {
            is ApiClient.CloudLogin.ApprovalPending -> {
                finishApproved = null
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
        pendingTwoFactor?.let { pending ->
            val asked = api.cloudAskPhone(pending.loginId)
            return if (asked != null) startSignIn(asked, email, password) else startCode(email, password, totp = true)
        }
        startSignIn(api.cloudLogin(email, password, approval = true), email, password)
    }

    /** From the approval screen: an emailed or authenticator code instead. */
    suspend fun useCodeInstead() {
        val (email, password) = pendingCredentials ?: return cancelSignUp()
        if (pendingTwoFactor != null) return startCode(email, password, totp = true)
        startSignIn(api.cloudLogin(email, password), email, password)
    }

    /**
     * Asks whether the phone has answered. True once signed in; throws if it was denied or expired. False means ask
     * again: no answer yet, or VaultSpec couldn't be reached. That happens whenever the phone that approves is this
     * one, because Android takes the network from an app soon after another one opens.
     */
    suspend fun checkApproval(): Boolean = try {
        (finishApproved ?: takeApproval())?.let { it(); true } ?: false
    } catch (e: Exception) {
        if (passing(e)) false else throw e
    }

    /** What finishes the sign-in once the phone approved it; null while it waits, or if the screen has moved on. */
    private suspend fun takeApproval(): (suspend () -> Unit)? {
        val approval = _phase.value as? Phase.ApproveSignIn ?: return null
        val (_, password) = pendingCredentials ?: return null
        fun movedOn() = (_phase.value as? Phase.ApproveSignIn)?.requestId != approval.requestId
        val finish: suspend () -> Unit
        val pending = pendingTwoFactor
        if (pending != null) {
            if (!api.cloudPhoneApproved(pending.loginId, approval.requestId, approval.pollToken) || movedOn()) return null
            val signedIn = accounts.completeTwoFactor(pending, approval.pollToken)
            finish = { finishSignInV2(signedIn, password) }
        } else {
            val cloud = api.cloudApproval(approval.requestId, approval.pollToken) ?: return null
            finish = { afterOldSignIn(cloud, password) }
        }
        if (movedOn()) return null
        finishApproved = finish
        return finish
    }

    /** A dropped connection or a busy server: worth trying again, unlike a refusal. */
    private fun passing(e: Exception): Boolean {
        val status = when (e) {
            is AccountOfflineException -> return true
            is AccountServerException -> e.status
            is ApiClient.ApiException -> if (e.code == "offline") return true else e.status
            else -> return false
        }
        return status == 429 || status >= 500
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
        if (!checkAccounts()) return finishSignIn(cloud, password, null)
        val session = AccountSession(cloud.accessToken, cloud.refreshToken)
        val up = accounts.upgrade(session, password)
        local.accountV2 = true
        showAccountKit(up.recoveryKey) { finishSignIn(cloud, password, me.vaultspec.pass.core.AccountKeys(up.account.id, up.accountKey, null)) }
    }

    /** After the VaultSpec sign-in: pass-core does Pass's part, and says what it needs next. */
    private suspend fun finishSignIn(cloud: CloudTokens, password: String, keys: me.vaultspec.pass.core.AccountKeys?) {
        val step = core { app.signInCloud(CloudSignedIn(cloud.accessToken, cloud.refreshToken, keys), password) }
        coreSignIn = true
        when (step) {
            is PassStep.Done -> afterUnlock()
            is PassStep.SecondPassword -> _phase.value = Phase.UnlockPassword(previous = false)
            is PassStep.PreviousPassword -> _phase.value = Phase.UnlockPassword(previous = true)
            is PassStep.RecoveryKit -> {
                // First use of Pass by an older account: Pass's own recovery key, before anything is made
                pendingRecoveryKey = step.recoveryKey
                pendingKitIsAccount = false
                _phase.value = Phase.RecoveryKit
            }
        }
    }

    /** After the recovery kit: creates the Pass account and opens it. */
    suspend fun finishSignUp() {
        // Kept until it works, so Continue can be pressed again after a failure
        afterKit?.let { then ->
            afterKit = null
            try { then() } catch (e: Exception) { if (afterKit == null) afterKit = then; throw e }
            return
        }
        core { app.finishSetup() }
        pendingRecoveryKey = null
        afterUnlock()
    }

    /**
     * Unlocks a fresh sign-in with the second password, or with the previous account password after a reset (and then
     * re-seals the vault with the current account password).
     */
    suspend fun unlockSignedIn(password: String) {
        val previous = (_phase.value as? Phase.UnlockPassword)?.previous == true
        core { if (previous) app.unlockPrevious(password) else app.unlock(password) }
        afterUnlock()
    }

    fun cancelSignUp() {
        afterKit = null
        finishApproved = null
        pendingTwoFactor = null
        pendingRecoveryKey = null
        pendingCredentials = null
        if (coreSignIn) {
            coreSignIn = false
            runCatching { app.cancelSignIn() }
        }
        _phase.value = restingPhase()
    }

    // ─── Lock, unlock ────────────────────────────────────────────────────────

    /** Works offline: the password opens the account key saved on this device. */
    suspend fun unlock(password: String) {
        if (app.state() is AppState.SignedOut) { _phase.value = Phase.Welcome; return }
        core { app.unlock(password) }
        afterUnlock()
    }

    fun biometricUnlockCipher(): javax.crypto.Cipher? = if (local.biometricsEnabled) local.biometricDecryptCipher() else null

    suspend fun unlockWithBiometrics(cipher: javax.crypto.Cipher) {
        val key = local.readBiometricKey(cipher)
        try {
            core { app.unlockWithDeviceKey(key) }
        } catch (e: UserException) {
            // The account was reset since: the key kept behind biometrics opens nothing now
            if (e.message != wrongPassword.message) throw e
            local.disableBiometrics()
            throw UserException("Unlock with your password. Then turn on biometric unlock again in Settings.")
        }
        afterUnlock()
    }

    fun biometricEnrolCipher(): javax.crypto.Cipher = local.biometricEncryptCipher()

    fun enableBiometrics(cipher: javax.crypto.Cipher) {
        runCatching { app.deviceUnlockKey() }.getOrNull()?.let { local.storeBiometricKey(cipher, it) }
    }

    fun disableBiometrics() = local.disableBiometrics()

    /** The vault is open: what the screens show, then a sync. */
    private suspend fun afterUnlock() {
        coreSignIn = false
        pendingCredentials = null
        finishApproved = null
        pendingTwoFactor = null
        runCatching { core { app.accountInfo() } }.getOrNull()?.let {
            email = it.email
            fingerprint = it.fingerprint
            secondPassword = it.secondPassword
        }
        rebuild()
        _phase.value = Phase.Unlocked
        syncAndPrepare()
    }

    fun lock() {
        askedTwoStep = false
        if (_phase.value != Phase.Unlocked || isDemo) return
        app.lock()
        clearShown()
        _phase.value = Phase.Locked
    }

    private fun clearShown() {
        fingerprint = ""
        _orgs.value = emptyList()
        _orgInvites.value = emptyList()
        setShared(emptyList(), emptyList())
        breachCheck.value = null
        _vaults.value = emptyList()
        _items.value = emptyList()
        openedFiles.deleteRecursively()
    }

    suspend fun signOut() {
        coreSignIn = false
        val cloud = keyring.get(CoreHost.CLOUD_SECRET)?.let { runCatching { VSP.json.parseToJsonElement(it).jsonObject["refresh"]?.jsonPrimitive?.contentOrNull }.getOrNull() }
        cloud?.let { runCatching { api.cloudLogout(it) } }
        runCatching { core { app.signOut() } }
        local.eraseAll()
        keyring.eraseAll()
        _selectedVault.value = null
        clearShown()
        email = ""
        _phase.value = Phase.Welcome
    }

    // ─── Sync ────────────────────────────────────────────────────────────────

    private fun syncAndPrepare() {
        scope.launch {
            sync()
            if (_syncError.value == null && _phase.value == Phase.Unlocked && _vaults.value.none { it.orgId == null }) {
                runCatching { createVault("Personal") }
            }
        }
    }

    suspend fun sync() {
        if (_phase.value != Phase.Unlocked || isDemo) return
        syncLock.withLock {
            _syncing.value = true
            try {
                core { app.sync() }
                _syncError.value = null
                // The first sync since an account moved finds its VaultSpec address, shown in place of the old email
                runCatching { core { app.accountInfo() } }.getOrNull()?.let { email = it.email }
                rebuild()
                if (twoStepIsOn()) { core { app.sync() }; rebuild() }
                try {
                    val invites = core { app.orgInvites() }.map { OrgInvite(it.id, it.orgId, it.orgName, null, it.role, it.invitedBy, it.expiresAt, "") }
                    if (_phase.value == Phase.Unlocked) _orgInvites.value = invites
                } catch (e: CancellationException) { throw e } catch (e: Exception) { /* kept as they were */ }
                // Neither may hold up or fail the vault itself
                scope.launch { runCatching { if (core { app.changeKeys() } > 0u) rebuild() else rebuild() } }
                scope.launch { runCatching { loadShared() } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiClient.ApiException) {
                if (e.code == "unauthorized" && e.status == 401) return@withLock signedOutElsewhere()
                _syncError.value = e.message
            } catch (e: Exception) {
                _syncError.value = e.message
            } finally {
                _syncing.value = false
            }
        }
    }

    /** The session ended on the server (signed out from another device, or the account was reset). */
    private suspend fun signedOutElsewhere() {
        _syncing.value = false
        signOut()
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
        return try { core { app.checkTwoStep() } } catch (e: CancellationException) { throw e } catch (e: Exception) { false }
    }

    private val orgsJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; explicitNulls = false }

    /** What pass-core has open, as the screens show it. Anything that didn't open isn't there. */
    internal suspend fun rebuild() {
        if (isDemo) return
        val opened = try {
            core { Triple(app.vaults(), app.openedItems(), app.orgRecordsJson() to app.organisations()) }
        } catch (e: Exception) { return }
        val (vaults, items, orgParts) = opened
        val problems = orgParts.second.associate { it.id to it.problem }
        val remoteOrgs = runCatching { orgsJson.decodeFromString(kotlinx.serialization.builtins.ListSerializer(RemoteOrg.serializer()), orgParts.first) }.getOrDefault(emptyList())
        val orgs = remoteOrgs.filter { it.status != "removed" }.map { OrgInfo(it, problems[it.id]) }.sortedBy { it.name.lowercase() }
        _orgs.value = orgs
        val shown = vaults.map { v ->
            val role = v.role.wire
            val manager = role == "owner" || role == "admin"
            val org = orgs.firstOrNull { it.id == v.orgId }
            val readOnly = org?.isReadOnly == true
            VaultInfo(v.id, v.name, role, ByteArray(0), v.icon, epoch = v.keyEpoch.toInt(),
                addedBy = if (v.isOwner) null else v.addedBy,
                invitesReady = if (manager) v.invitesReady.toInt() else 0, orgId = v.orgId, isPrivateWork = v.kind == "private",
                canDelete = if (v.orgId == null) v.isOwner else manager && !readOnly && v.kind != "private" && org?.remote?.role in Orgs.MANAGERS,
                through = v.teamIds.map { id -> org?.remote?.teams?.firstOrNull { it.id == id }?.name ?: "A team" },
                isDirect = v.ownRole != null, needsNewKey = v.needsNewKey, keyProblem = v.keyProblem, isReadOnly = readOnly)
            // Personal vaults first, yours before others'; then each organisation's, your private work vault first
        }.sortedWith(compareBy({ v -> if (v.orgId == null) -1 else orgs.indexOfFirst { it.id == v.orgId } },
                               { if (if (it.orgId == null) it.isOwner else it.isPrivateWork) 0 else 1 }, { it.name.lowercase() }))
        _vaults.value = shown
        if (_selectedVault.value != null && shown.none { it.id == _selectedVault.value }) selectVault(null)
        _items.value = items.mapNotNull { i ->
            val payload = runCatching { VSP.json.parseToJsonElement(i.payloadJson) as JsonObject }.getOrNull() ?: return@mapNotNull null
            Item(i.id, i.vaultId, i.version.toInt(), ItemPayload(payload))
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
                ItemLink("link-$title", it.id, title, it.payload.type, "https://pass.vaultspec.me/l/demo#demo", emails, once, views,
                         java.time.Instant.now().plus(days, java.time.temporal.ChronoUnit.DAYS), status)
            }
        setShared(listOfNotNull(link("Home Wi-Fi", emptyList(), false, 3, 14), link("Netflix", listOf("maya@example.com"), false, 0, 7),
                                link("GitHub", emptyList(), true, 1, 30, "opened")),
                  listOf(SharedVault("v-family", 2), SharedVault("v-work", 1, 1)))
        _phase.value = Phase.Unlocked
    }

    // ─── Vaults ──────────────────────────────────────────────────────────────

    fun selectVault(id: String?) {
        _selectedVault.value = id
        local.selectedVault = id
    }

    /** A new vault, owned by this account or, with [org], by that organisation. Returns its id. */
    suspend fun createVault(name: String, icon: String = "", org: OrgInfo? = null): String {
        if (name.isBlank()) throw UserException("Give the vault a name.")
        val id = core { if (org != null) app.createSharedVault(org.id, name.trim()) else app.createVault(name.trim()) }
        if (icon.isNotBlank()) runCatching { core { app.setVaultIcon(id, icon) } }
        rebuild()
        sync()
        return id
    }

    suspend fun updateVault(vault: VaultInfo, name: String, icon: String) {
        if (name.isBlank()) throw UserException("Give the vault a name.")
        core {
            if (name.trim() != vault.name) app.renameVault(vault.id, name.trim())
            if (icon != vault.icon) app.setVaultIcon(vault.id, icon)
        }
        rebuild()
    }

    /** Deletes the vault and everything in it, for everyone it's shared with. Owner only. */
    suspend fun deleteVault(vault: VaultInfo) {
        if (_vaults.value.count { it.isOwner } <= 1 && vault.isOwner) throw UserException("You need at least one vault of your own.")
        core { app.deleteVault(vault.id) }
        if (_selectedVault.value == vault.id) selectVault(null)
        rebuild()
        sync()
    }

    /** Moves [item] to another vault, with its files. It gets a new id there. */
    suspend fun move(item: Item, toVaultId: String): Item {
        if (_vaults.value.none { it.id == toVaultId && it.canEdit }) throw UserException("Choose a vault you can edit.")
        if (_vaults.value.firstOrNull { it.id == item.vaultId }?.canEdit != true) throw cannotEdit(item.vaultId)
        val newId = written(item.vaultId) { core { app.moveItem(item.id, toVaultId) } }
        rebuild()
        return _items.value.firstOrNull { it.id == newId } ?: Item(newId, toVaultId, 1, item.payload)
    }

    /** A write the server refused: a stale copy syncs and says so; lost access or an unpaid plan syncs first too. */
    private suspend fun <T> written(vaultId: String, write: suspend () -> T): T = try {
        write()
    } catch (e: ApiClient.ApiException) {
        when (e.code) {
            "version_conflict" -> { sync(); throw conflict }
            "forbidden", "not_found" -> { sync(); throw readOnly }
            "key_changed" -> { sync(); throw keyChanged }
            "read_only" -> { if (_vaults.value.firstOrNull { it.id == vaultId }?.canEdit == true) sync(); throw e }
            else -> throw e
        }
    }

    /** Why a vault can't be changed: its organisation's plan, or your own role. */
    private fun cannotEdit(vaultId: String): UserException {
        val vault = _vaults.value.firstOrNull { it.id == vaultId }?.takeIf { it.isReadOnly } ?: return readOnly
        return _orgs.value.firstOrNull { it.id == vault.orgId }?.let { UserException(it.readOnlyReason) } ?: readOnly
    }

    // ─── Activity ────────────────────────────────────────────────────────────

    /** Tells a work vault's organisation that a secret of [item] was shown, copied or used. Nothing for personal vaults. */
    fun report(what: Reported, item: Item) {
        if (isDemo || _vaults.value.firstOrNull { it.id == item.vaultId }?.orgId == null) return
        val how = when (what) { Reported.VIEWED -> ItemUse.VIEWED; Reported.COPIED -> ItemUse.COPIED; Reported.USED -> ItemUse.FILLED }
        scope.launch(Dispatchers.IO) { app.reportItemUse(item.id, how) }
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
        val id = existing?.id ?: UUID.randomUUID().toString()
        val uploaded = mutableListOf<Attachment>()
        try {
            for (file in newFiles) uploaded += upload(vaultId, id, file)
        } catch (e: Exception) {
            discard(vaultId, uploaded)
            throw e
        }
        val final = if (newFiles.isEmpty() && removed.isEmpty()) payload
            else payload.withAttachments(payload.attachments.filter { kept -> removed.none { it.id == kept.id } } + uploaded)
        try {
            written(vaultId) {
                core { if (existing == null) app.saveNewItem(vaultId, id, final.fields.toString()) else { app.saveItem(vaultId, id, final.fields.toString()); Unit } }
            }
        } catch (e: Exception) {
            discard(vaultId, uploaded)
            throw e
        }
        rebuild()
        discard(vaultId, removed)
        return _items.value.firstOrNull { it.id == id } ?: Item(id, vaultId, (existing?.version ?: 0) + 1, final)
    }

    private suspend fun discard(vaultId: String, files: List<Attachment>) {
        files.forEach { runCatching { core { app.deleteFile(vaultId, it.id) } } }
    }

    /** Encrypted with a new key of its own by pass-core, and uploaded straight to storage. */
    private suspend fun upload(vaultId: String, itemId: String, file: NewFile): Attachment {
        if (file.bytes.size > 25 * 1024 * 1024) throw UserException("“${file.name}” is over 25 MB.")
        val staged = withContext(Dispatchers.IO) { File.createTempFile("upload", null, openedFiles.apply { mkdirs() }).apply { writeBytes(file.bytes) } }
        try {
            val json = written(vaultId) { core { app.uploadFile(vaultId, itemId, staged.absolutePath, file.name, file.mime) } }
            return Attachment.parse(VSP.json.parseToJsonElement(json).jsonObject) ?: throw UserException("“${file.name}” couldn't be uploaded.")
        } finally {
            withContext(Dispatchers.IO) { staged.delete() }
        }
    }

    /** Downloads and decrypts a file to this app's cache, so it can be opened or shared. Deleted on lock. */
    suspend fun open(item: Item, file: Attachment): File {
        val dir = File(openedFiles, file.id)
        val name = file.name.replace(Regex("[/\\\u0000]"), "_").take(120).ifBlank { "file" }
        val target = File(dir, name)
        if (target.exists() && target.length() == file.size) return target
        withContext(Dispatchers.IO) { dir.mkdirs() }
        try {
            core { app.saveFile(item.id, file.id, target.absolutePath) }
        } catch (e: UserException) {
            throw UserException("“${file.name}” couldn't be decrypted.")
        }
        return target
    }

    suspend fun storageUsage(): StorageUsage = core { app.storageUsage() }.let { StorageUsage(it.used.toLong(), it.limit.toLong(), it.maxFileSize.toLong()) }

    suspend fun delete(item: Item) {
        if (_vaults.value.firstOrNull { it.id == item.vaultId }?.canEdit != true) throw cannotEdit(item.vaultId)
        written(item.vaultId) { core { app.deleteItem(item.id) } }
        rebuild()
    }

    // ─── Account ─────────────────────────────────────────────────────────────

    private fun checkNew(new: String, confirmation: String, least: Int = MIN_PASSWORD) {
        if (new.length < least) throw UserException("Use at least $least characters.")
        if (new != confirmation) throw UserException("The passwords don't match.")
    }

    private fun checkNewSecond(new: String, confirmation: String) = checkNew(new, confirmation, maxOf(MIN_PASSWORD, rules.secondPasswordLength))

    private suspend fun refreshAccount() {
        runCatching { core { app.accountInfo() } }.getOrNull()?.let { secondPassword = it.secondPassword }
    }

    /** The VaultSpec account password (also the authenticator's). Re-seals the vault too when it unlocks it. */
    suspend fun changeAccountPassword(current: String, new: String, confirmation: String) {
        if (new != confirmation) throw UserException("The passwords don't match.")
        core { app.changeAccountPassword(current, new) }
    }

    /** Extra security: from now on a second password, not the account password, unlocks the vault. */
    suspend fun addSecondPassword(accountPassword: String, new: String, confirmation: String) {
        checkNewSecond(new, confirmation)
        if (new == accountPassword) throw UserException("Use a different password from your account password.")
        core { app.addSecondPassword(accountPassword, new) }
        refreshAccount()
        scope.launch { sync() }                 // an organisation may have been waiting for this
    }

    suspend fun changeSecondPassword(current: String, new: String, confirmation: String) {
        checkNewSecond(new, confirmation)
        core { app.changeSecondPassword(current, new) }
    }

    /**
     * Forgot the second password: sets a new one from here, where the vault is open, with the account password.
     * Signed with the account's keys, so only a device with the open vault can do it. There's no email reset.
     */
    suspend fun resetSecondPassword(accountPassword: String, new: String, confirmation: String) {
        checkNewSecond(new, confirmation)
        if (new == accountPassword) throw UserException("Use a different password from your account password.")
        core { app.resetSecondPassword(accountPassword, new) }
    }

    /** Back to unlocking with the account password, which VaultSpec confirms first. */
    suspend fun removeSecondPassword(secondPassword: String, accountPassword: String) {
        core { app.removeSecondPassword(secondPassword, accountPassword) }
        refreshAccount()
    }

    suspend fun deleteAccount(password: String) {
        core { app.deletePassData(password) }
        signOut()
    }
}

/** The wire name of a role: owner, admin, editor or viewer. */
internal val VaultRole.wire get() = name.lowercase()
