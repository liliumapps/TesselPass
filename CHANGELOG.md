# Changelog

All notable changes to Tessel Pass are documented in this file.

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
