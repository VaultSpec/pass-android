package com.vaultspec.pass

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vaultspec.pass.data.CoreHost
import com.vaultspec.pass.data.KeystoreKeyring
import com.vaultspec.pass.data.LocalStore
import me.vaultspec.pass.core.AppState
import me.vaultspec.pass.core.PassException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** pass-core's home on the device: the Keystore keyring, its folder, and what an earlier version left behind. */
@RunWith(AndroidJUnit4::class)
class CoreHostTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val keyring = KeystoreKeyring(context, alias = "vsp.test-keyring", prefsName = "vaultspec-pass-test-keyring")
    private val dir = File(context.cacheDir, "core-host-test").apply { deleteRecursively() }

    @After fun clean() {
        keyring.eraseAll()
        dir.deleteRecursively()
        LocalStore(context).apply { saveRefreshToken(null); saveCloudRefreshToken(null) }
    }

    @Test fun keyringKeepsSecretsEncrypted() {
        assertNull(keyring.get("pass-refresh"))
        keyring.set("pass-refresh", "a-refresh-token-0123456789")
        assertEquals("a-refresh-token-0123456789", keyring.get("pass-refresh"))
        val stored = context.getSharedPreferences("vaultspec-pass-test-keyring", 0).getString("pass-refresh", null)!!
        assertTrue("never in the clear", !stored.contains("refresh-token"))
        // Bound to its name: moved under another, it doesn't open
        context.getSharedPreferences("vaultspec-pass-test-keyring", 0).edit().putString("other", stored).commit()
        assertNull(keyring.get("other"))
        keyring.delete("pass-refresh")
        assertNull(keyring.get("pass-refresh"))
    }

    @Test fun anEarlierVersionsSessionMovesIntoTheCore() {
        val local = LocalStore(context)
        local.saveRefreshToken("old-pass-refresh-0123456789")
        local.saveCloudRefreshToken("old-cloud-refresh-0123456789")
        local.accountV2 = true
        dir.mkdirs()
        File(dir, "cache.json").writeText("{}")
        CoreHost.bringOver(keyring, local, dir)
        assertEquals("old-pass-refresh-0123456789", keyring.get("pass-refresh"))
        assertEquals("""{"refresh":"old-cloud-refresh-0123456789","v2":true}""", keyring.get("pass-cloud"))
        assertNull(local.loadRefreshToken())
        assertNull(local.loadCloudRefreshToken())
        assertTrue(!File(dir, "cache.json").exists())
        // Again: nothing left to move, and what moved stays
        CoreHost.bringOver(keyring, local, dir)
        assertEquals("old-pass-refresh-0123456789", keyring.get("pass-refresh"))
    }

    @Test fun theCoreOpensInItsFolder() {
        val app = CoreHost.open(context, keyring = keyring, dir = dir, passApi = "http://127.0.0.1:9", cloudApi = "http://127.0.0.1:9")
        assertEquals(AppState.SignedOut, app.state())
        assertTrue(dir.isDirectory)
        try {
            app.deviceUnlockKey()
            throw AssertionError("needs an open vault")
        } catch (e: PassException.Locked) {
        }
    }
}
