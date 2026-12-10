# VaultSpec Pass for Android

VaultSpec Pass is an end-to-end encrypted password manager for passwords, passkeys, two-factor codes and secure
notes. Everything is encrypted on your device before it's synced, so the server only ever stores ciphertext.

This is the Android app (Kotlin and Jetpack Compose). It's a Credential Manager provider for passkeys and passwords
on Android 14 and later, and an Autofill service. The Apple apps are in
[pass-ios](https://github.com/VaultSpec/pass-ios), and the web app and protocol specification are in
[pass-FE](https://github.com/VaultSpec/pass-FE).

## Building

Open the folder in Android Studio, or:

```bash
./gradlew :app:testDebugUnitTest      # protocol test vectors (spec/)
./gradlew :app:assembleDebug
```

## Layout

| Path | What |
|---|---|
| `app/src/main/java/com/vaultspec/pass/crypto/` | The protocol: Argon2id, HKDF, AES-GCM, X-Wing, Ed25519 + ML-DSA-65 |
| `.../net/`, `.../data/` | API client, sync and on-device storage |
| `.../credentials/`, `.../autofill/` | Credential Manager provider and Autofill service |
| `.../ui/` | Compose screens and theme |
| `spec/` | Protocol, API and test vectors, shared by every client |

## Security

Please report vulnerabilities privately to support@vaultspec.in or through a
[GitHub security advisory](https://github.com/VaultSpec/pass-android/security/advisories/new), not in a public issue.
How Pass keeps your data private: [vaultspec.me/privacy](https://vaultspec.me/privacy/).

## Licence

[GPL-3.0](LICENSE). Brand icons come from [Simple Icons](https://simpleicons.org) (CC0); brand names and logos remain
trademarks of their owners. Item icons are [Phosphor](https://phosphoricons.com) (MIT); see [ICONS.md](ICONS.md).
