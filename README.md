<div align="center">

# 🔐 Tessel Pass

**Your passwords, 2FA codes, and private documents — completely offline on Android.**

[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-11%2B-3DDC84?logo=android&logoColor=white)](https://developer.android.com)
[![Network Permission](https://img.shields.io/badge/Internet%20Permission-None-brightgreen.svg)](#-offline-by-design)
[![Format](https://img.shields.io/badge/Format-KeePass%20KDBX%204.1-informational.svg)](#-security-you-actually-own)

<a href="https://play.google.com/store/apps/details?id=com.liliumapps.tesselpass"><img src="https://play.google.com/intl/en_us/badges/static/images/badges/en_badge_web_generic.png" alt="Get it on Google Play" height="65" align="middle"></a>
<a href="https://github.com/liliumapps/TesselPass/releases/latest"><img src="docs/badges/github-releases.svg" alt="Download the APK from GitHub Releases" height="44" align="middle"></a>
<a href="https://buymeacoffee.com/liliumapps"><img src="https://cdn.buymeacoffee.com/buttons/v2/default-yellow.png" alt="Buy us a coffee" height="44" align="middle"></a>

[Website](https://tesselpass.liliumapps.com) · [Privacy Policy](https://tesselpass.liliumapps.com/privacy) · [Releases](https://github.com/liliumapps/TesselPass/releases) · [Report an Issue](https://github.com/liliumapps/TesselPass/issues)

<br/>

<img src="app/src/main/play/listings/en-US/graphics/feature-graphic/feature-graphic.png" alt="Tessel Pass — Open-source, offline & KeePass-compatible" width="760" />

</div>

---

## 👋 What is Tessel Pass?

Tessel Pass is a modern, open-source password and secret manager for Android that puts **privacy, ownership, and calm design** first.

No accounts. No subscriptions. No cloud lock-in. Your vault is a standard **KeePass (`.kdbx`)** file stored right where you want it — in private app storage or any folder on your phone (so you can sync it with Syncthing, Nextcloud, Drive, or KeePassXC on your computer).

Most importantly: **Tessel Pass has zero internet permission.** It literally cannot phone home, send analytics, or leak your secrets over the network.

## 📸 Screenshots

<p align="center">
  <img src="app/src/main/play/listings/en-US/graphics/phone-screenshots/1.png" alt="Offline vault" width="23%" />
  <img src="app/src/main/play/listings/en-US/graphics/phone-screenshots/2.png" alt="Notebook side folder tabs" width="23%" />
  <img src="app/src/main/play/listings/en-US/graphics/phone-screenshots/4.png" alt="Two-factor authenticator codes" width="23%" />
  <img src="app/src/main/play/listings/en-US/graphics/phone-screenshots/5.png" alt="Security health check" width="23%" />
</p>

---

## ✨ Features

### 🛡️ Security you actually own
- **Standard KeePass KDBX 4.1 vaults** — Encrypted with AES-256 and Argon2id, fully compatible with KeePassXC and other KeePass apps.
- **Multiple vaults** — Keep Personal, Work, or shared vaults completely separate, each with its own key and settings.
- **Hardware key protection** — Challenge-response (HMAC-SHA1) over **USB-C / OTG and NFC** with **YubiKey**, **Nitrokey**, and **OnlyKey**, compatible with KeePassXC. *(100% free!)*
- **Key files, Biometrics & Quick Unlock** — Combine your master password with a KeePass key file, unlock with hardware-backed biometrics, or use optional memory-only PIN / last-characters Quick Unlock while your session is active.
- **KDBX database controls & Read-Only mode** — Inspect and tune KDBX cipher (AES-256 / ChaCha20), Argon2id / Argon2d / AES-KDF parameters, recycle bin, and history limits; enable per-vault read-only mode and manually reload externally synced SAF vaults.
- **Brute-force protection** — Escalating unlock cooldowns that persist across restarts, plus an optional self-destruct kill-switch after N failed attempts.
- **Screen capture protection & Quick Lock** — `FLAG_SECURE` enabled on release builds, auto-lock on background/timeout, a Quick Settings Lock tile, and automatic clipboard clearing.

### 🗂️ Built for more than just logins
- **10 tailored item types** — Logins (with extra URLs and KeePass `{REF:...}` field references), Payment Cards, Identities, Bank Accounts, Wi-Fi Networks (with shareable Wi-Fi QR codes), Crypto Wallets, Servers / SSH Keys, Databases, API Keys, and Secure Notes.
- **Built-in 2FA Authenticator** — RFC 6238 **TOTP**, RFC 4226 **HOTP** counter codes, and **Steam Guard** with a live countdown ring, an aggregated **Codes** tab, scannable 2FA QR codes, and automatic TOTP copy on autofill.
- **Easy offline migration** — Import and merge `.kdbx` databases (KDBX 3.1 / 4.x); import offline from **Bitwarden** (plain & encrypted JSON), **1Password** (`.1pux` with attachments), **Proton Pass**, **KeePass XML**, and **CSV** (with interactive column mapping & deduplication); transfer credentials & passkeys via **FIDO CXF** (on-device or file); and import 2FA tokens from **Google Authenticator**, **Aegis**, **2FAS**, **Ente Auth**, **FreeOTP+**, **Authenticator Pro / Stratum**, or **QR screenshots** (auto-attaching codes to matching logins).
- **Android Autofill, Passkeys & Credential Manager** — Fill saved logins, payment cards, and passkeys across apps and browsers (including unlocking on demand), with Android 14+ Credential Manager, WebAuthn Signal API support, and a temporary **Quick-Copy notification** fallback for apps that restrict autofill.
- **Security Health Dashboard & Emergency Recovery** — Spot weak, reused, short, expired, or duplicate passwords with an A–E vault health score, and export a printable offline **HTML Emergency Recovery Sheet**.
- **Password & Passphrase Generator** — Generate strong random passwords (with excluded characters & custom symbols), memorable EFF-wordlist passphrases, or custom pattern passwords with session history and offline `zxcvbn` strength estimation.

### 🎨 Designed to feel good every day
- Material 3 dark-first design with AMOLED mode, nested folders with breadcrumbs, tags, favorites, full-field search with query operators (`tag:`, `folder:`, `type:`, `has:totp`, `has:passkey`, `-exclude`), item duplication, full KDBX entry version history with non-destructive restore, offline app icons, launcher shortcuts, and a KeePass-compatible recycle bin (trash).
- Available in **12 languages**: English, Deutsch, Español, Français, Bahasa Indonesia, Italiano, Polski, Português (Brasil), Русский, Türkçe, Українська, and Tiếng Việt.

---

## 💎 Free vs. Tessel Pass Pro

We believe **security should never be paywalled.** Encryption, YubiKey hardware protection, biometrics, TOTP authenticator, auto-copy TOTP, autofill, security audits, and full KeePass import/export are **100% free for everyone**.

**Tessel Pass Pro** is an optional one-time purchase that unlocks convenience extras and supports ongoing development:

| Feature | Free | Tessel Pass Pro |
|---|:---:|:---:|
| Unlimited items, logins, cards & 2FA codes | ✅ | ✅ |
| KeePass (`.kdbx`) vaults & full import/export | Up to 2 vaults | Unlimited |
| YubiKey (USB & NFC), Key Files & Biometric unlock | ✅ | ✅ |
| Android Autofill & Auto-copy TOTP on autofill | ✅ | ✅ |
| Security Health Dashboard & Password Generator | ✅ | ✅ |
| Folders | Up to 20 | Unlimited |
| Tags | Up to 25 | Unlimited |
| File attachments | Up to 5 per item (5 MB each) | Unlimited (20 MB each / 64 MB per item) |
| **Scan to fill** (on-device camera OCR for cards, IDs & routers) | — | ✅ |
| **Automatic rotating backups** to a folder you choose | — | ✅ |
| **Custom item templates** | — | ✅ |
| **Custom item icons** | — | ✅ |
| **Extra themes, color-coded vaults & side folder tabs** | — | ✅ |

> **Never locked out:** If you open a KeePass database made elsewhere that already has more than 20 folders or larger attachments, Tessel Pass keeps everything intact and readable. Opening, unlocking, and exporting your vaults always stays free.

---

## 🔒 Offline by Design

Tessel Pass has **no internet permission by design** — the app itself never opens a network socket, contacts any server, or sends telemetry.

- **Optional Android encrypted backup:** Tessel Pass delegates optional backup to Android's system backup (`allowBackup="true"` with `data_extraction_rules.xml`), scoped strictly to your encrypted `.kdbx` files in `vaults/` when end-to-end backup encryption is available (`disableIfNoEncryptionCapabilities="true"`). Pre-unlock device keys and preferences are excluded, and you can also back up manually, use automatic rotating backups in Pro, or keep vaults in a folder you sync yourself. Note that wiping a vault locally (including self-destruct after failed attempts) does not delete copies already saved to Android Backup or an external AutoBackup folder.
- **Offline Pro unlocker:** Tessel Pass Pro is shipped as a separate lightweight unlocker app (`com.liliumapps.tesselpass.pro`) with no permissions.
- **On-device OCR:** *Scan to fill* runs locally on your phone; camera frames stay in memory and are not saved.

---

## 📲 Download & Installation

- **GitHub Releases / Obtainium:** Download signed APKs directly from the [Releases](https://github.com/liliumapps/TesselPass/releases) page (each release includes `SHA256SUMS.txt` so you can verify your download).
- **Google Play:** [Tessel Pass](https://play.google.com/store/apps/details?id=com.liliumapps.tesselpass) (free) and [Tessel Pass Pro](https://play.google.com/store/apps/details?id=com.liliumapps.tesselpass.pro) (offline unlocker).

GitHub releases are [immutable](https://docs.github.com/en/code-security/supply-chain-security/understanding-your-software-supply-chain/immutable-releases): once published, their APKs and tags can't be changed. To check a download:

```bash
gh release verify <tag> -R liliumapps/TesselPass                    # release is immutable and attested
gh release verify-asset <tag> <apk-file> -R liliumapps/TesselPass   # your APK is the one published in it
```

You can also compare the APK's signing certificate with the fingerprint in [SECURITY.md](SECURITY.md#verifying-a-build).

---

## 🛠️ For Developers

<details>
<summary><strong>Architecture & Project Structure</strong></summary>

Single-activity Jetpack Compose app (`:app`) plus a zero-dependency offline unlocker module (`:pro`):

```text
app/src/main/java/com/liliumapps/tesselpass/
├── security/     VaultCrypto (KDBX session, atomic saves), VaultKeyStore (biometric wrap + lockout),
│                 PasscodeQuickUnlock, BiometricKeystore/Auth, Totp (TOTP/HOTP/Steam),
│                 PasswordGenerator, PasswordStrength, AppLockManager, YubiKey/Nitrokey/OnlyKey USB+NFC
├── domain/       Pure models — ItemType schema, VaultItem, Folder, SearchQuery, FieldReferences,
│                 AppSettings, SecurityAnalyzer, Pro
├── data/kdbx/    KDBX codec + KDF/cipher settings (Kdbx, KdbxKdf, DatabaseSettings),
│                 entry/group mapping & history (KdbxMapper), VaultDocument, KdbxMerge
├── data/backup/  Automatic rotating backups (AutoBackup, BackupStore, BackupRules), EmergencySheet
├── data/         VaultRepository, SettingsRepository, ProAccess, ProUnlocker
├── di/           Hilt dependency injection modules
├── ui/           Material 3 theme, design system, screens (auth, vault, item, generator,
│                 authenticator, security, settings, folders, trash, backup, about), navigation
├── autofill/     Android Autofill Framework service, parser, matcher, KeePassDX-compatible app links
├── credentials/  Android 14+ Credential Manager service, Passkeys/WebAuthn, Signal API events service
├── system/       Launcher shortcuts, Quick Settings Lock tile
└── transfer/     FIDO CXF credential/passkey transfer, offline importers (Bitwarden, 1Password,
                  Proton Pass, KeePass XML, CSV) & 2FA imports (Google, Aegis, 2FAS, Ente, FreeOTP+, Stratum)

pro/              Zero-permission, zero-dependency offline Pro unlocker app
```

</details>

<details>
<summary><strong>Vault Format & Cryptography Details</strong></summary>

| Element | Detail |
|---|---|
| **File format** | KDBX 4.1, AES-256-CBC outer cipher, GZip, ChaCha20 inner stream, HMAC-SHA256 blocks |
| **KDF** | Argon2id, 2 lanes, ~1 s calibrated on device (floor: 64 MiB × 3 iterations; 128 MiB when heap ≥ 512 MiB) |
| **Composite key** | `SHA-256(SHA-256(UTF-8(password)))`; with key file and/or YubiKey: `SHA-256(passwordKey ‖ keyFileKey ‖ SHA-256(response))` matching KeePassXC |
| **Atomic saves** | Every change re-encrypts with fresh seeds/IV/inner stream key (temp file + `fsync` + atomic rename). User-chosen SAF files are merged before saving. |
| **YubiKey** | USB OTP HID & NFC ISO-DEP HMAC-SHA1 challenge-response (Slots 1 & 2). KDBX 4 databases are fully compatible both ways with KeePassXC and KeePassDX. |
| **Biometric unlock** | 32-byte key wrapped with a hardware-backed Android Keystore key released only by `BiometricPrompt`. YubiKey vaults never store responses on disk (memory-only quick unlock session). |

</details>

<details>
<summary><strong>Building from Source</strong></summary>

Requires **JDK 17** and the **Android SDK** (`compileSdk 36`, `minSdk 30` / Android 11).

```bash
./gradlew :app:assembleDebug          # Build Tessel Pass (debug APK)
./gradlew :pro:assembleDebug          # Build Tessel Pass Pro unlocker (debug APK)
./gradlew :app:installDebug           # Install on a connected device or emulator
./gradlew check                       # Run unit tests + zero-network-permission verification
```

> Debug builds disable `FLAG_SECURE` for QA screenshots; release builds enforce it.

</details>

---

## 🤝 Contributing

Bug reports, translations, security reviews, and pull requests are welcome!
- Found a bug or have a feature idea? [Open an issue](https://github.com/liliumapps/TesselPass/issues).
- Found a security vulnerability? Please report it privately as described in [SECURITY.md](SECURITY.md).

---

## ☕ Support Tessel Pass

If Tessel Pass is useful to you, you can buy us a coffee, once or monthly. It helps fund development.

<a href="https://buymeacoffee.com/liliumapps"><img src="https://cdn.buymeacoffee.com/buttons/v2/default-yellow.png" alt="Buy us a coffee" height="50"></a>

---

## 🌱 More from Lilium Apps

- **[Lumen](https://lumen.liliumapps.com)** ([Google Play](https://play.google.com/store/apps/details?id=com.liliumapps.lumenfiles)) — A privacy-first file manager for Android with a polished interface, fast search, and storage insights.
- **[VLC Stream and Remote](https://vlc.liliumapps.com)** ([Google Play](https://play.google.com/store/apps/details?id=tuple.me.vlcremote)) — Control VLC on your computer from your phone over its HTTP interface.
- **[Commando](https://commando.liliumapps.com)** ([GitHub](https://github.com/liliumapps/commando)) — A free, open-source context-aware command launcher for your terminal.

See all apps at [liliumapps.com](https://liliumapps.com) or on [Google Play](https://play.google.com/store/apps/dev?id=6497481824038903914).

---

## 📄 License

Tessel Pass is free and open-source software licensed under the **GNU General Public License v3.0** — see [LICENSE](LICENSE) for details.

A GPL-3.0 Section 7 additional permission for linking with Google ML Kit's on-device text recognition library is documented in [LICENSE-EXCEPTION](LICENSE-EXCEPTION).

Forks are welcome. The Tessel Pass name and logo stay with the official app, so please give your fork its own name, icon, and app ID ([ADDITIONAL-TERMS](ADDITIONAL-TERMS), [TRADEMARKS.md](TRADEMARKS.md)).

Google Play and the Google Play logo are trademarks of Google LLC.

Made with care by [Lilium Apps](https://liliumapps.com).
