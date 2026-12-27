package com.vaultspec.pass

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vaultspec.pass.crypto.VSP
import com.vaultspec.pass.crypto.VSPOrg
import com.vaultspec.pass.net.ApiClient
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The protocol, run by pass-core on the device itself: the unit tests cover the vectors, this covers loading it. */
@RunWith(AndroidJUnit4::class)
class CoreOnDeviceTest {
    private val vault = "11111111-1111-4111-8111-111111111111"
    private val item = "22222222-2222-4222-8222-222222222222"
    private val user = "33333333-3333-4333-8333-333333333333"
    private val org = "44444444-4444-4444-8444-444444444444"

    @Test fun keysAndSealing() {
        val master = VSP.masterKey("correct horse", ByteArray(16) { it.toByte() }, VSP.KdfParams(m = 1024, t = 1, p = 1))
        assertEquals(32, master.size)
        val sealed = VSP.seal(VSP.encKey(master), "hello".toByteArray(), VSP.AAD.vault(vault))
        assertEquals("hello", VSP.open(VSP.encKey(master), sealed, VSP.AAD.vault(vault)).decodeToString())
        assertThrows(VSP.DecryptionException::class.java) { VSP.open(VSP.encKey(master), sealed, VSP.AAD.vault(item)) }
        val blob = VSP.encryptAttachment(master, ByteArray(1000) { 7 }, item)
        assertArrayEquals(ByteArray(1000) { 7 }, VSP.decryptAttachment(master, blob, item))
        val recovery = VSP.randomBytes(32)
        assertArrayEquals(recovery, VSP.recoveryKeyFromText(VSP.recoveryKeyText(recovery).lowercase()))
    }

    @Test fun signaturesAndWrappedKeys() {
        val mine = VSP.PrivateKeys.generate()
        val public = mine.publicKeys()
        val sig = VSP.sign(mine, VSP.bundleMessage(public))
        assertTrue(VSP.verify(public, VSP.bundleMessage(public), sig))
        assertFalse(VSP.verify(public, "other".toByteArray(), sig))
        val key = VSP.randomBytes(32)
        val wrapped = VSP.wrapVaultKey(key, public, vault, user)
        assertArrayEquals(key, VSP.unwrapVaultKey(wrapped, mine, vault, user))
        assertThrows(VSP.DecryptionException::class.java) { VSP.unwrapVaultKey(wrapped, VSP.PrivateKeys.generate(), vault, user) }
    }

    @Test fun itemsAndTheOrgLog() {
        val key = VSP.randomBytes(32)
        val next = VSP.randomBytes(32)
        val sealed = VSPOrg.sealItem("{}".toByteArray(), key, 1, vault, item)
        val moved = VSPOrg.rewrapItem(sealed, key, 1, next, vault, item)
        assertEquals("{}", VSPOrg.openItem(moved, next, 2, vault, item).decodeToString())

        val owner = VSP.PrivateKeys.generate()
        val public = owner.publicKeys()
        val create = VSPOrg.newEntry(owner, org, null, user, "create", listOf("1", VSPOrg.keyHash(public)))
        val state = VSPOrg.verify(listOf(create), listOf(public), VSPOrg.Pin(1, create.hash))
        assertEquals("owner", state.members.getValue(user).role)
        val forged = create.copy(args = listOf("2", VSPOrg.keyHash(public)))
        val failure = assertThrows(VSPOrg.LogException::class.java) { VSPOrg.verify(listOf(forged), listOf(public)) }
        assertEquals("signature", failure.code)
    }

    /** The core's HTTPS (its own TLS and root certificates) on the device, against real servers. Needs the network. */
    @Test fun httpsOnTheDevice() = runBlocking {
        val api = ApiClient(refreshToken = "not-a-real-refresh-token-0000000000") {}
        assertTrue(api.pwnedRange("21BD1").lines().any { it.contains(':') })
        val refused = assertThrows(ApiClient.ApiException::class.java) { runBlocking { api.storageUsage() } }
        assertEquals(ApiClient.ApiException.signedOut.message, refused.message)
        assertEquals(null, api.refreshToken)
    }
}
