package com.vaultspec.pass

import com.vaultspec.pass.crypto.VSP
import com.vaultspec.pass.crypto.VSPOrg
import com.vaultspec.pass.data.GrantStatus
import com.vaultspec.pass.data.KeyPin
import com.vaultspec.pass.data.Person
import com.vaultspec.pass.data.RemoteItem
import com.vaultspec.pass.data.RemoteVault
import com.vaultspec.pass.data.Sharing
import com.vaultspec.pass.data.UserKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.UUID

/** Sharing a vault (business plan B1): checking people's keys, grant signatures, and both item formats in sync. */
class SharingTest {
    private class Someone {
        val id = UUID.randomUUID().toString()
        val keys = VSP.PrivateKeys.generate()
        val pub = keys.publicKeys()
        fun found(keyVersion: Int = 1, signer: VSP.PrivateKeys = keys) =
            UserKeys(id, "bob@example.com", pub.toJson(), VSP.sign(signer, VSP.bundleMessage(pub)), keyVersion)
    }

    @Test fun peopleAreCheckedAndRemembered() {
        val alice = Someone(); val bob = Someone()
        val first = Sharing.person(bob.found(), emptyMap())
        assertEquals(Person.KeyStatus.NEW, first.keyStatus)
        assertEquals(bob.pub.fingerprint, first.fingerprint)
        assertEquals(Person.KeyStatus.SAME, Sharing.person(bob.found(), mapOf(bob.id to KeyPin(first.keyHash, ""))).keyStatus)
        assertEquals(Person.KeyStatus.CHANGED, Sharing.person(bob.found(), mapOf(bob.id to KeyPin("0".repeat(64), ""))).keyStatus)
        assertThrows(Exception::class.java) { Sharing.person(bob.found(signer = alice.keys), emptyMap()) }
    }

    @Test fun grantsVerifyAlsoAfterTheRecipientResetTheirKeys() {
        val alice = Someone(); val bob = Someone()
        val vault = UUID.randomUUID().toString(); val key = VSP.randomBytes(32)
        val signature = VSP.sign(alice.keys, Sharing.grantMessage(vault, 1, bob.id, 2, "editor", key, alice.id))
        fun check(sig: VSP.Signature?, signer: VSP.PublicKeys = alice.pub, k: ByteArray = key, role: String = "editor", version: Int = 2) =
            Sharing.checkGrant(sig, signer, k, vault, 1, bob.id, role, alice.id, version)
        assertEquals(GrantStatus.VERIFIED, check(signature))
        assertEquals(GrantStatus.VERIFIED, check(signature, version = 5))
        assertEquals(GrantStatus.FAILED, check(signature, version = 1))
        assertEquals(GrantStatus.FAILED, check(signature, role = "admin"))
        assertEquals(GrantStatus.FAILED, check(signature, k = VSP.randomBytes(32)))
        assertEquals(GrantStatus.FAILED, check(signature, signer = bob.pub))
        assertEquals(GrantStatus.UNVERIFIED, check(null))
        assertEquals(GrantStatus.OWNER, check(signature, role = "owner"))
    }

    @Test fun syncDecodesBothItemFormats() {
        val vault = UUID.randomUUID().toString(); val item = UUID.randomUUID().toString(); val key = VSP.randomBytes(32)
        val v1 = VSP.json.encodeToString(VSP.Envelope.serializer(), VSP.seal(key, """{"title":"one"}""".toByteArray(), VSP.AAD.item(vault, item)))
        val v2 = VSP.json.encodeToString(VSPOrg.SealedItem.serializer(), VSPOrg.sealItem("""{"title":"two"}""".toByteArray(), key, 1, vault, item))
        for ((data, title) in listOf(v1 to "one", v2 to "two")) {
            val remote = VSP.json.decodeFromString(RemoteItem.serializer(),
                """{"id":"$item","vault_id":"$vault","version":1,"revision":1,"deleted":false,"data":$data}""")
            // What the local cache writes and reads back
            val cached = VSP.json.decodeFromString(RemoteItem.serializer(), VSP.json.encodeToString(RemoteItem.serializer(), remote))
            assertEquals("""{"title":"$title"}""", VSPOrg.openItem(cached.data!!, key, 1, vault, item).decodeToString())
        }
        val older = VSP.json.decodeFromString(RemoteVault.serializer(), """{"id":"$vault","role":"viewer","revision":1,"deleted":false}""")
        assertNull(older.key_epoch)
    }
}
