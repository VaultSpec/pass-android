package com.vaultspec.pass

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vaultspec.pass.crypto.VSP
import com.vaultspec.pass.net.ApiClient
import kotlinx.coroutines.runBlocking
import me.vaultspec.pass.core.ProtocolException
import me.vaultspec.pass.core.VspPrivateKeys
import me.vaultspec.pass.core.vspDecryptAttachment
import me.vaultspec.pass.core.vspEncryptAttachment
import me.vaultspec.pass.core.vspMasterKey
import me.vaultspec.pass.core.vspOpen
import me.vaultspec.pass.core.vspPublicKeys
import me.vaultspec.pass.core.vspRecoveryKeyFromText
import me.vaultspec.pass.core.vspRecoveryKeyText
import me.vaultspec.pass.core.vspSeal
import me.vaultspec.pass.core.vspSign
import me.vaultspec.pass.core.vspUnwrapVaultKey
import me.vaultspec.pass.core.vspVerify
import me.vaultspec.pass.core.vspWrapVaultKey
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** pass-core loaded and run on the device itself: its own suite covers the protocol, this covers the library on Android. */
@RunWith(AndroidJUnit4::class)
class CoreOnDeviceTest {
    private val vault = "11111111-1111-4111-8111-111111111111"
    private val item = "22222222-2222-4222-8222-222222222222"
    private val user = "33333333-3333-4333-8333-333333333333"

    @Test fun keysAndSealing() {
        val master = vspMasterKey("correct horse", ByteArray(16) { it.toByte() }, 1024u, 1u, 1u)
        assertEquals(32, master.size)
        val sealed = vspSeal(master, "hello".toByteArray(), "vsp:v1:vault:$vault", null)
        assertEquals("hello", vspOpen(master, sealed, "vsp:v1:vault:$vault").decodeToString())
        assertThrows(ProtocolException::class.java) { vspOpen(master, sealed, "vsp:v1:vault:$item") }
        val blob = vspEncryptAttachment(master, ByteArray(1000) { 7 }, item, null)
        assertArrayEquals(ByteArray(1000) { 7 }, vspDecryptAttachment(master, blob, item))
        val recovery = VSP.randomBytes(32)
        assertArrayEquals(recovery, vspRecoveryKeyFromText(vspRecoveryKeyText(recovery).lowercase()))
    }

    @Test fun signaturesAndWrappedKeys() {
        fun keys() = VspPrivateKeys(VSP.randomBytes(32), VSP.randomBytes(32), VSP.randomBytes(32))
        val mine = keys()
        val public = vspPublicKeys(mine)
        val sig = vspSign(mine, "bundle".toByteArray())
        assertTrue(vspVerify(public, "bundle".toByteArray(), sig))
        assertFalse(vspVerify(public, "other".toByteArray(), sig))
        val key = VSP.randomBytes(32)
        val wrapped = vspWrapVaultKey(public.xwing, key, vault, user)
        assertArrayEquals(key, vspUnwrapVaultKey(mine, wrapped, vault, user))
        assertThrows(ProtocolException::class.java) { vspUnwrapVaultKey(keys(), wrapped, vault, user) }
    }

    /** The core's HTTPS (its own TLS and root certificates) on the device, against a real server. Needs the network. */
    @Test fun httpsOnTheDevice() = runBlocking {
        assertTrue(ApiClient {}.pwnedRange("21BD1").lines().any { it.contains(':') })
    }
}
