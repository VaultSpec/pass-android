package com.vaultspec.pass.credentials

import android.content.Context
import androidx.credentials.provider.CallingAppInfo
import com.vaultspec.pass.R
import com.vaultspec.pass.crypto.VSP
import com.vaultspec.pass.data.ItemPayload
import com.vaultspec.pass.data.hostIsWithin
import java.security.MessageDigest

/** Who is asking for a credential, and the origin a passkey response has to name. */
sealed interface Caller {
    /** A browser on the privileged allowlist: it sends its own clientDataHash and names the web origin. */
    data class Browser(val origin: String, val packageName: String) : Caller {
        val host get() = ItemPayload.host(origin).orEmpty()
    }

    /** An app: the origin is its signing certificate, and VaultSpec Pass writes clientDataJSON itself. */
    data class App(val origin: String, val packageName: String) : Caller

    /** Claims to speak for a website but isn't on the allowlist. Never answered. */
    data class Untrusted(val packageName: String) : Caller

    companion object {
        @Volatile private var allowlist: String? = null

        /** Google's list of browsers allowed to pass a web origin, bundled (res/raw/privileged_browsers.json). */
        private fun allowlist(context: Context): String = allowlist ?: context.resources.openRawResource(R.raw.privileged_browsers)
            .bufferedReader().use { it.readText() }.also { allowlist = it }

        fun of(context: Context, info: CallingAppInfo): Caller {
            if (info.isOriginPopulated()) {
                val origin = runCatching { info.getOrigin(allowlist(context)) }.getOrNull()
                return if (origin.isNullOrBlank()) Untrusted(info.packageName) else Browser(origin.trimEnd('/'), info.packageName)
            }
            val signing = info.signingInfo
            val cert = if (signing.hasMultipleSigners()) signing.apkContentsSigners.firstOrNull()
                else signing.signingCertificateHistory.firstOrNull()
            val hash = cert?.let { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()) } ?: return Untrusted(info.packageName)
            return App("android:apk-key-hash:${VSP.b64(hash)}", info.packageName)
        }
    }
}

/** Whether a browser [caller] may use passkeys for [rpId]: its page has to be on that site. Apps are checked by the site. */
fun Caller.mayUse(rpId: String): Boolean = when (this) {
    is Caller.Browser -> hostIsWithin(host, rpId)
    is Caller.App -> rpId.isNotBlank()
    is Caller.Untrusted -> false
}
