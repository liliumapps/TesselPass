# Changelog

All notable changes to Tessel Pass are documented in this file.

## [2.2.1] (versionCode 7) — 2026-12-30

### Added
- **Import preview:** Before importing, see how many entries are new, updated, already in the vault or have details left out, what the file holds, and every entry with its status. A summary follows the import. Imports from another app use the same preview and duplicate handling.
- A warning when a vault's key derivation settings are weaker than recommended.

### Security
- Exporting an unencrypted CXF file asks for the master password, key file or fingerprint first.
- Other apps can no longer trigger the launcher shortcuts, including the one that locks the vault.
- Plain fields that reach a secret through a KeePass field reference are hidden like the secret itself, and CSV columns that hold secrets are imported as hidden fields.

### Fixed
- **Imports:** Bitwarden and Proton Pass passkeys (all of them, not only the first), newer Proton Pass website addresses and item types, 1Password archived items, dates and field types, Bitwarden Authenticator exports, nested folders, and spaces in CSV passwords. Details that can't be imported or that differ from a duplicate are kept or reported instead of dropped.
- **Counter-based codes (HOTP):** The next code follows once one is copied or filled, without adding a history version, and a duplicated item no longer shares its counter.
- **Database settings:** Unchanged key derivation settings and unusual history limits are kept exactly, and unsupported values are rejected instead of adjusted.
- **Autofill:** Updating a login keeps its field references, and saving is no longer offered for read-only vaults.
- **History:** Restoring or deleting a version always acts on the version shown.
- Launcher shortcuts work from any screen, folder search settings survive a rename, changes that can't be saved show an error, running out of memory no longer closes the app, app icons load without slowing the list, the generator's pattern mode respects excluded characters, and the emergency sheet is fully translated.

## [2.2.0] (versionCode 6) — 2026-12-30

### Added
- **Offline password & passkey migration:** Added completely offline file importers for **Bitwarden** (plain & password-encrypted JSON, including passkeys), **1Password** (`.1pux` with attachments), **Proton Pass** (ZIP/JSON with passkeys), **KeePass XML 2.x** (with `otp`, `TOTP Seed`, `TimeOtp-*`, and `HmacOtp-*`), and **CSV** (Chrome, Firefox, Edge, Safari, Bitwarden, 1Password, KeePass, LastPass, Dashlane, Proton Pass, plus an interactive column mapper). Added smart deduplication (skip, update, or keep both) and a plaintext export cleanup reminder.
- **CXF passkey export & file-based CXF transfer:** Export passkeys (FIDO2 EC P-256 credentials) alongside logins via FIDO CXF, plus file-based `.cxf.json` import/export.
- **Enhanced 2FA authenticator import & HOTP:** Added RFC 4226 **HOTP** counter-based OTP generation, KDBX mapping (`HmacOtp-*`), manual counter advance, and import support; added **Ente Auth**, **FreeOTP+**, **Authenticator Pro / Stratum**, and **QR screenshot / photo** imports; added automatic matching to attach imported 2FA codes onto existing logins.
- **Nested folders & KeePass field references:** Full KDBX nested group hierarchy with breadcrumbs, subgroup creation, and per-group search overrides; live resolution of KeePass field references (`{REF:...}`) and placeholders (`{TITLE}`, `{USERNAME}`, `{TOTP}`, `{S:...}`) across item detail, copy, autofill, and Credential Manager.
- **Full KDBX entry version history & database settings:** Inspect every historical KDBX entry snapshot with non-destructive restore and deletion; configure KDBX cipher (AES-256 / ChaCha20), Argon2id / Argon2d / AES-KDF parameters, recycle bin, history limits, default username, and extra URLs directly in-app.
- **Per-vault read-only mode & manual SAF reload:** Toggle read-only mode per vault to safely inspect shared/synced vaults without accidental edits, and manually reload/merge external `.kdbx` updates on SAF-backed vaults.
- **Full-field search & query operators:** Search across all custom fields, URLs, notes, and attachments with operators (`tag:`, `folder:`, `type:`, `has:totp`, `has:passkey`, `has:attachment`, `is:favorite`, `is:expired`, and `-` exclusions).
- **Memory-only Quick Unlock & Quick-Copy notification:** Optional memory-only **PIN** or **last-N-characters** Quick Unlock for fast re-entry during an active session, and a temporary **Quick-Copy notification** bar for autofill fallback on apps that block Android Autofill.
- **Generator upgrades & vault conveniences:** Added excluded characters, custom symbol sets, pattern mode, and session generation history; added item duplication, scannable **Wi-Fi** & **2FA QR** sheets, offline installed-app icons, and an offline printable **HTML Emergency Recovery Sheet**.
- **System integrations & hardware keys:** Added Android launcher shortcuts (Search, New Item, Codes, Generator), a **Quick Settings Tile** for instant vault lock, and USB HID support for **Nitrokey** and **OnlyKey** challenge-response hardware keys.
- **Onboarding & offline guides:** Added an empty-vault **Get started** checklist, compact empty-vault header, and bulleted offline **Switch from another app** and **Sync your vault offline** guides across all 12 languages.

### Security
- **Argon2id import DoS protection:** Enforced strict memory, iteration, and parallelism bounds (validated via `KdbxKdf.checkSupported`) before deriving keys from password-encrypted Bitwarden JSON exports.
- **Read-only vault enforcement:** Blocked `VaultCrypto.rekeyAndWrite()` on read-only vaults so master password, key file, and YubiKey changes cannot overwrite read-only databases; gated read-only write actions across UI screens and ViewModels; ensured passkey authentication skips optional app-link writes on read-only vaults.
- **Quick Unlock brute-force parity:** Enforced `AppLockManager` lockout checks inside `unlockWithQuickPasscode()` as defense-in-depth.
- **Plaintext import memory hygiene:** Zeroed raw plaintext file import buffers immediately after parsing in `ImportExportViewModel`.

### Fixed
- Preserved RFC 4226 HOTP counters across CSV, Bitwarden, 1Password, Proton Pass, and KeePass XML imports, resolved `{TOTP}` placeholders using the HOTP counter in `FieldReferences`, and skipped HOTP entries during FIDO CXF 1.0 export (which lacks a counter field).
- Added Base64 / Base64URL cross-fallback for Bitwarden and Proton Pass passkey key decoding.
- Matched existing nested folders by full path first (then top-level leaf name) during import deduplication, and avoided full-file uppercase allocation during KeePass XML DTD checks.
- Prevented stale Quick-Copy notification dismiss intents from cancelling a newly pinned notification.
- Moved Emergency Sheet SAF display-name lookup and HTML rendering off the main thread onto `Dispatchers.IO`.
- Prevented unhandled `LocalizedException` crashes when attempting mutations from read-only vaults across Vault, Item Detail, Item Edit, Codes, Folders, Trash, Templates, Security Health, Import/Export, and Settings screens.

## [2.1.0] (versionCode 5) — 2026-12-25

### Added
- **Passkey Signal API & conditional passkey creation (Android 14/15+):** Added `CredentialProviderEventsService` (`EVENTS_SERVICE_ACTION`) backed by `providerevents-play-services` to hide deleted passkeys, sync accepted credential IDs, update passkey usernames, and silently upgrade recently used password logins to passkeys when the vault is unlocked.
- **KeePassDX-compatible app linking:** App IDs and signing certificate pins now write in KeePassDX's indexed `AndroidApp` / `AndroidApp_n` and colon-separated hex `AndroidApp Signature` / `AndroidApp Signature_n` format (including non-Login items), while reading and migrating legacy Tessel Pass `pkg=hex` lines and `androidapp://` URLs.
- **Bundled third-party notices:** Added `THIRD-PARTY-NOTICES.txt` (MIT, Apache-2.0, CC BY 3.0 US, MPL-2.0, SIL OFL) and expanded Credits attributions.

### Security
- **Vault storage & re-keying safety:** Tracked per-vault file hashes so relinking or switching SAF vaults never overwrites external changes; made master password, key file, and YubiKey changes atomic and non-cancellable before committing new credentials or profile metadata; guarded persistable URI permission revocation across shared vaults and automatic backups.
- **Autofill hardening:** Verified browser signing certificates from `privileged_browsers.json` (plus explicit default-browser fallback), removed captive portal trust, enforced HTTPS-only matching for HTTPS credentials, isolated filling to the active frame's origin (while keeping Android Autofill Compatibility Mode working), blocked pinning website logins to browser packages, added `FLAG_SECURE` to Autofill Settings, and enabled obscured-touch filtering on Android 11+.
- **Credential Manager & Passkeys hardening:** Prevented native apps from hijacking existing website logins during passkey creation, enforced real user verification (`FLAG_UV`) with Keystore-bound biometrics, master password, or device-credential fallback, flushed disk before returning newly created passkeys, enforced brute-force lockout on single-tap unlock, and allowlisted `CredentialProviderEventsService.onBind()`.
- **Locked-state & secret-handling hygiene:** Cleared all post-unlock ViewModels and snapped transitions immediately on vault lock; removed master passwords/passphrases from `rememberSaveable`; enforced `sensitiveData()` and password-keyboard hardening on multiline secrets, notes, live TOTP previews, generator output, text attachments, and scanner drafts; hardened brute-force lockout across reboots and fixed YubiKey cancel attempt counting.
- **Credential transfer & import hardening:** Prevented untrusted intent echoing and empty-type full-vault CXF exports, verified system selector flags and displayed importer package IDs, enforced `transferExportEnabled` and wiped export secrets on disable/wipe, bounded Aegis Scrypt slots and CXF import sizes, and fixed CXF passkey `userName` & AOSP `null` handling.
- **Privacy & packaging:** Stripped ML Kit `datatransport` telemetry services/receivers from the merged manifest (while keeping zero network permissions verified on Debug & Release), narrowed `ACTION_SEND` MIME types, pinned the official `Tessel Pass Pro` signing certificate SHA-256 by default, and strengthened R8 Full Mode keep rules for `kotpass` and `providerevents-play-services`.

### Fixed
- Fixed KDBX 3.1/SAF background document update races in `VaultRepository.publish`, KDF calibration limits vs. `checkSupported()`, same-second merge history preservation, and unpruned deleted attachment binaries.
- Fixed immediate auto-lock on screen off (at application scope) and activity-counted backgrounding so rotation and internal activities don't lock the vault.
- Fixed YubiKey NFC APDU continuation bounds, non-blocking NFC `close()`, USB HID `close()` synchronization, and monotonic quick-cache TTL.
- Fixed `PhotoScanner` / `QrScanner` bitmap recycle crashes, stale OCR races, and `CameraGate` permission refresh on resume.
- Fixed `ItemEditScreen` hiding internal `KPEX_PASSKEY_*` attributes, blocking invalid TOTP saves cleanly, double-URI-decoded `%` attachment names, live password history updates, Unicode IDN host normalization, uppercase `2FA` field classification, and hyphenated EFF word scoring in `PasswordStrength`.
- Fixed Android Lint errors across `:app` and `:pro`, removed 9 unused strings across all 12 locales, expanded unit tests (412 passing on Debug & Release), and fixed instrumented UI tests.

## [2.0.2] (versionCode 4) — 2026-12-01
- Previous early-access release baseline.
