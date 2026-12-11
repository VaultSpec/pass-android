package com.vaultspec.pass.ui

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.vaultspec.pass.crypto.SshKeys
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the editor says under an SSH key's fields. */
sealed interface SshKeyStatus {
    data class Ok(val description: String, val fingerprint: String?) : SshKeyStatus
    data class Warning(val message: String) : SshKeyStatus
    data class Problem(val message: String) : SshKeyStatus
}

/** Checks the private key and public key fields together. Null when both are empty. */
fun sshKeyStatus(privateKey: String, publicKey: String): SshKeyStatus? {
    if (privateKey.isBlank() && publicKey.isBlank()) return null
    if (privateKey.isBlank()) {
        return if (SshKeys.publicBlob(publicKey) == null) SshKeyStatus.Problem("That isn't a public key. It should start with ssh-ed25519, ssh-rsa or ecdsa-sha2-.")
        else SshKeyStatus.Ok(SshKeys.describe(publicKey) ?: "Public key", SshKeys.fingerprint(publicKey))
    }
    val parsed = try {
        SshKeys.parse(privateKey)
    } catch (e: SshKeys.InvalidKey) {
        return SshKeyStatus.Problem(e.message ?: "That isn't a private key.")
    }
    if (publicKey.isNotBlank()) {
        when (SshKeys.matches(parsed, publicKey)) {
            false -> return SshKeyStatus.Problem("This public key doesn't belong to the private key.")
            null -> if (SshKeys.publicBlob(publicKey) == null) return SshKeyStatus.Problem("That isn't a public key.")
            true -> Unit
        }
    }
    if (parsed.encrypted) {
        return SshKeyStatus.Warning(
            if (parsed.publicKey == null && publicKey.isBlank()) "This key is encrypted. Save its passphrase below, and paste its public key, which the file doesn't include."
            else "This key is encrypted. Save its passphrase below too."
        )
    }
    val line = publicKey.ifBlank { parsed.publicKey.orEmpty() }
    return SshKeyStatus.Ok(SshKeys.describe(parsed.keyType, parsed.bits) ?: "SSH key", SshKeys.fingerprint(line))
}

@Composable
fun SshKeyStatusLine(status: SshKeyStatus?, modifier: Modifier = Modifier) {
    status ?: return
    val p = Palette
    val (icon: ImageVector, tint: Color, text: String) = when (status) {
        is SshKeyStatus.Ok -> Triple(Icons.Rounded.CheckCircle, p.muted, listOfNotNull(status.description, status.fingerprint).joinToString(" · "))
        is SshKeyStatus.Warning -> Triple(Icons.Outlined.Info, p.text, status.message)
        is SshKeyStatus.Problem -> Triple(Icons.Outlined.ErrorOutline, Danger, status.message)
    }
    Row(modifier.fillMaxWidth().padding(start = Space.lg, end = Space.lg, bottom = Space.md),
        verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        Icon(icon, null, tint = tint, modifier = Modifier.padding(top = 2.dp).size(14.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = tint)
    }
}

/** Picks a key type and comment, then makes the key off the main thread (RSA takes a moment). */
@Composable
fun GenerateSshKeySheet(defaultComment: String, onDismiss: () -> Unit, onGenerated: (SshKeys.KeyPair) -> Unit) {
    var algorithm by remember { mutableStateOf(SshKeys.Algorithm.ED25519) }
    var comment by remember { mutableStateOf(defaultComment) }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    PassSheet({ if (!working) onDismiss() }, "Generate SSH Key", "Made on this device and stored only in your encrypted vault.") {
        Column(Modifier.padding(horizontal = Space.xl, vertical = Space.md), verticalArrangement = Arrangement.spacedBy(Space.lg)) {
            SegmentedControl(SshKeys.Algorithm.Family.entries.map { it to it.label }, algorithm.family, { algorithm = it.preferred })
            if (algorithm.family.sizes.size > 1) {
                SegmentedControl(algorithm.family.sizes.map { it to it.size }, algorithm, { algorithm = it })
            }
            Text(when (algorithm) {
                SshKeys.Algorithm.ED25519 -> "Recommended. Short, fast and supported by GitHub, GitLab and OpenSSH 6.5 or later."
                SshKeys.Algorithm.ECDSA_P256 -> "For servers and security policies that require NIST curves (FIPS). P-256 is the most widely supported."
                SshKeys.Algorithm.ECDSA_P384 -> "For policies that require a stronger NIST curve, such as CNSA. Supported by GitHub, GitLab and OpenSSH."
                SshKeys.Algorithm.ECDSA_P521 -> "The strongest NIST curve. Some services, including AWS, don't accept it."
                SshKeys.Algorithm.RSA_2048 -> "For old servers and devices only. Prefer 3072 or 4096 where you can."
                SshKeys.Algorithm.RSA_3072 -> "OpenSSH's default RSA size. For servers that don't accept Ed25519."
                SshKeys.Algorithm.RSA_4096 -> "For older servers and devices that don't accept Ed25519."
            }, style = MaterialTheme.typography.bodySmall, color = Palette.muted, modifier = Modifier.padding(horizontal = Space.sm))
            PassField(comment, { comment = it }, "Comment", imeAction = androidx.compose.ui.text.input.ImeAction.Done)
            ErrorText(error)
            PrimaryButton("Generate", {
                working = true; error = null
                scope.launch {
                    runCatching { withContext(Dispatchers.Default) { SshKeys.generate(algorithm, comment.trim()) } }
                        .onSuccess(onGenerated).onFailure { error = it.message ?: "Couldn't generate the key." }
                    working = false
                }
            }, working = working, workingText = "Generating…")
        }
    }
}

/** Reads a picked key file as text; null with a reason when it can't be a key file. */
fun readKeyFile(context: Context, uri: Uri): Result<String> = runCatching {
    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readNBytes(65_537) } ?: error("Couldn't open that file.")
    require(bytes.size <= 65_536) { "That file is too large to be an SSH key." }
    val text = bytes.toString(Charsets.UTF_8)
    require(!text.startsWith("PuTTY-User-Key-File")) { "PuTTY keys can't be read. Convert it first: puttygen key.ppk -O private-openssh -o key" }
    text.trim() + "\n"
}

/** The usual file name for a private key of this type: id_ed25519, id_rsa, id_ecdsa. */
fun sshKeyFileName(publicKey: String): String = when (SshKeys.publicBlob(publicKey)?.let { SshKeys.describe(publicKey) }?.substringBefore(' ')) {
    "RSA" -> "id_rsa"
    "ECDSA" -> "id_ecdsa"
    else -> "id_ed25519"
}
