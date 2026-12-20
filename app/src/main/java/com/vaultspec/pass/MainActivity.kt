package com.vaultspec.pass

import com.vaultspec.pass.ui.clipboardLimit
import androidx.compose.runtime.LaunchedEffect
import com.vaultspec.pass.data.OrgRules
import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.vaultspec.pass.data.PassStore
import com.vaultspec.pass.ui.LockScreen
import com.vaultspec.pass.ui.PassTheme
import com.vaultspec.pass.ui.RecoveryKitScreen
import com.vaultspec.pass.ui.SignInScreen
import com.vaultspec.pass.ui.SignUpScreen
import com.vaultspec.pass.ui.UnlockPasswordScreen
import com.vaultspec.pass.ui.VaultHome
import com.vaultspec.pass.ui.VerifyEmailScreen
import com.vaultspec.pass.ui.WelcomeScreen
import kotlinx.coroutines.launch

class PassApplication : Application() {
    val store by lazy { PassStore(this) }
}

class MainActivity : FragmentActivity() {
    private val store get() = (application as PassApplication).store
    private var backgroundedAt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // No screenshots, screen recording or recents thumbnail of the vault (debug builds can opt out for testing)
        // Debug builds only: `--ez demo true` opens a made-up vault for screen recordings
        val demo = BuildConfig.DEBUG && intent.getBooleanExtra("demo", false)
        if (demo && !store.isDemo) runCatching { assets.open("demo.json").bufferedReader().use { it.readText() } }.onSuccess(store::loadDemo)
        if (!(BuildConfig.DEBUG && (demo || intent.getBooleanExtra("debug_allow_screenshots", false)))) {
            window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        }

        takeCodeLink(intent)
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                backgroundedAt = SystemClock.elapsedRealtime()
                if (lockSeconds == 0) store.lock()
            }

            override fun onStart(owner: LifecycleOwner) {
                if (backgroundedAt > 0 && SystemClock.elapsedRealtime() - backgroundedAt >= lockSeconds * 1000L) store.lock()
                backgroundedAt = 0
                lifecycleScope.launch { store.sync() }
            }
        })

        setContent {
            PassTheme {
                val phase by store.phase.collectAsState()
                val orgs by store.orgs.collectAsState()
                LaunchedEffect(orgs) { clipboardLimit = store.rules.clearClipboard }
                var onboarding by rememberSaveable { mutableStateOf("welcome") }
                when (val p = phase) {
                    PassStore.Phase.Welcome -> when (onboarding) {
                        "signup" -> SignUpScreen(store) { onboarding = "welcome" }
                        "signin" -> SignInScreen(store) { onboarding = "welcome" }
                        else -> WelcomeScreen(onCreate = { onboarding = "signup" }, onSignIn = { onboarding = "signin" })
                    }
                    PassStore.Phase.RecoveryKit -> RecoveryKitScreen(store)
                    is PassStore.Phase.VerifyEmail -> VerifyEmailScreen(store, p.email, p.totp)
                    is PassStore.Phase.ApproveSignIn -> com.vaultspec.pass.ui.ApproveSignInScreen(store, p)
                    is PassStore.Phase.UnlockPassword -> UnlockPasswordScreen(store, p.previous)
                    PassStore.Phase.Locked -> { onboarding = "welcome"; LockScreen(store) }
                    PassStore.Phase.Unlocked -> VaultHome(store)
                }
            }
        }
    }

    /** Their choice, or sooner if an organisation asks. */
    private val lockSeconds get() = OrgRules.within(store.autoLockSeconds, store.rules.autoLock?.times(60))

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeCodeLink(intent)
    }

    /** An otpauth:// link from a browser or another app becomes a new One-Time Code once the vault is open. */
    private fun takeCodeLink(intent: Intent?) {
        val link = intent?.takeIf { it.action == Intent.ACTION_VIEW }?.dataString ?: return
        if (link.startsWith("otpauth", ignoreCase = true)) store.pendingCodeSetup.value = link
    }
}
