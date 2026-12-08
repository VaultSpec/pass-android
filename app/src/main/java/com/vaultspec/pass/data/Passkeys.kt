package com.vaultspec.pass.data

import com.vaultspec.pass.crypto.VSP
import com.vaultspec.pass.crypto.WebAuthn

/** Passkeys and site matching for the Credential Manager provider and autofill (protocol §6, Passkeys). */

/** Whether [host] is [domain] or one of its subdomains. */
fun hostIsWithin(host: String, domain: String): Boolean {
    val h = host.lowercase(); val d = domain.lowercase()
    return d.isNotEmpty() && (h == d || h.endsWith(".$d"))
}

/** "accounts.example.co.uk" → "example.co.uk". Covers the usual two-part endings; anything else keeps the last two labels. */
fun registrableDomain(host: String): String {
    val labels = host.lowercase().split('.').filter { it.isNotEmpty() }
    if (labels.size <= 2) return labels.joinToString(".")
    val lastTwo = labels.takeLast(2).joinToString(".")
    val second = labels[labels.size - 2]
    val three = lastTwo in twoPartSuffixes || (second in genericSecondLevel && labels.last().length == 2)
    return labels.takeLast(if (three) 3 else 2).joinToString(".")
}

private val genericSecondLevel = setOf("co", "com", "net", "org", "gov", "edu", "ac", "or", "ne", "go", "gen", "ind", "nic", "res", "firm")
private val twoPartSuffixes = setOf("github.io", "gitlab.io", "pages.dev", "vercel.app", "netlify.app", "herokuapp.com", "blogspot.com",
                                    "appspot.com", "azurewebsites.net", "cloudfront.net", "web.app", "firebaseapp.com")

/**
 * Logins and one-time codes for [host]: any address on the same site, so an item for accounts.example.com is offered on
 * example.com and login.example.com too.
 */
fun PassStore.itemsMatching(host: String): List<Item> {
    val h = host.lowercase().removePrefix("www.")
    if (h.isEmpty()) return emptyList()
    val site = registrableDomain(h)
    return items.value.filter { item ->
        item.payload.urls.mapNotNull(ItemPayload::host).any { saved ->
            hostIsWithin(h, saved) || hostIsWithin(saved, h) || registrableDomain(saved) == site
        }
    }
}

/**
 * Items for an Android app: ones saved with `androidapp://<package>`, else ones whose site is the package name
 * reversed (com.github.android → github.com).
 */
fun PassStore.itemsForApp(packageName: String): List<Item> {
    val pkg = packageName.lowercase()
    val direct = items.value.filter { item -> item.payload.urls.any { it.trim().lowercase() == "androidapp://$pkg" } }
    if (direct.isNotEmpty()) return direct
    val parts = pkg.split(".")
    if (parts.size < 2) return emptyList()
    val guess = "${parts[1]}.${parts[0]}"
    return itemsMatching(guess)
}

/** Every passkey for [rpId]; with [allowed] (base64url credential ids), only those. */
fun PassStore.passkeys(rpId: String, allowed: List<String> = emptyList()): List<Pair<Item, Passkey>> {
    val ids = allowed.map { VSP.b64(VSP.unb64(it)) }.toSet()
    return items.value.flatMap { item ->
        item.payload.passkeys.filter { it.rpId == rpId && (ids.isEmpty() || it.credentialId in ids) }.map { item to it }
    }
}

class NewPasskey(val credentialId: ByteArray, val privateKey: ByteArray, val item: Item)

/**
 * Makes a passkey and saves it to a login in [vaultId]: the login for this site and user name, else one for this
 * site without a user name, else a new login. A passkey with the same site and user handle is replaced.
 */
suspend fun PassStore.createPasskey(rpId: String, rpName: String, userName: String, userDisplayName: String,
                                    userHandle: ByteArray, vaultId: String): NewPasskey {
    val key = WebAuthn.newPrivateKey()
    val credentialId = WebAuthn.newCredentialId()
    val handle = VSP.b64(userHandle)
    val passkey = Passkey.new(VSP.b64(credentialId), rpId, rpName, handle, userName, userDisplayName, VSP.b64(key))
    val forSite = items.value.filter { it.vaultId == vaultId && it.payload.type == ItemType.LOGIN }
        .filter { item -> item.payload.urls.mapNotNull(ItemPayload::host).any { hostIsWithin(it, rpId) } }
    val existing = forSite.firstOrNull { userName.isNotEmpty() && it.payload.username.equals(userName, ignoreCase = true) }
        ?: forSite.firstOrNull { it.payload.username.isEmpty() && it.payload.passkeys.isEmpty() }
    var payload = existing?.payload
        ?: ItemPayload.new(ItemType.LOGIN).edited(rpId, mapOf("username" to userName), listOf("https://$rpId"), "", false, emptyList())
    if (payload.username.isEmpty() && userName.isNotEmpty()) {
        payload = payload.edited(payload.title, mapOf("username" to userName), payload.urls, payload.notes, payload.favorite, payload.customFields)
    }
    fun same(p: Passkey) = p.rpId == rpId && p.userHandle == handle
    payload = payload.withPasskeys(payload.passkeys.filterNot(::same) + passkey)
    // The same user handle on another login is the same account: drop the old passkey there too
    for (other in items.value) {
        if (other.id == existing?.id || other.payload.passkeys.none(::same)) continue
        runCatching { save(other.payload.withPasskeys(other.payload.passkeys.filterNot(::same)), other, other.vaultId) }
    }
    val saved = save(payload, existing, vaultId)
    return NewPasskey(credentialId, key, saved)
}
