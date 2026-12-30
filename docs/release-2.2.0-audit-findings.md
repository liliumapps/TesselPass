# Release 2.2.0 Pre-Release Audit & Findings

Audited on 2026-12-30 across the 19 unpushed commits (`origin/main..HEAD`, `0b05016..d6257d7`) plus on-device UX adjustments.

Open / non-blocking items come first, followed by fixed issues (prioritized by severity) and the release verification log.

---

## Open / Non-Blocking Notes

| # | Area | Detail | Impact if deferred | Priority |
|---|---|---|---|---|
| N1 | Emergency Sheet i18n | `app/src/main/java/com/liliumapps/tesselpass/data/backup/EmergencySheet.kt` localizes the outer document title and warning banner via `strings.xml`, while inner HTML field labels/instructions remain in English (`<html lang="en">`). | Non-English users see localized title/warning and English HTML table labels. Strictly offline (zero scripts/links, HTML-escaped). | Low |
| N2 | KDBX Database Settings lower bounds | `app/src/main/java/com/liliumapps/tesselpass/data/kdbx/DatabaseSettings.kt` permits users to lower Argon2 memory/iterations down to 1 MiB / 1 iteration (covered by `DatabaseSettingsTest`), while upper bounds are enforced by `KdbxKdf.checkSupported()`. | Intentional for user compatibility with older/constrained devices, though low KDF settings reduce offline cracking resistance if chosen manually. | Low / Informational |
| N3 | Generator pattern fallback | `app/src/main/java/com/liliumapps/tesselpass/security/PasswordGenerator.kt` falls back to the full character class in `generatePattern()` if `excludedChars` removes every character in that class. | Safe crash-prevention behavior; avoids empty-charset failures. | Informational |

---

## Fixed Issues

### High — Security & Stability

| # | Issue | Files | Impact if unfixed | Fix & Verification |
|---|---|---|---|---|
| H1 | **Unbounded Argon2id parameters in encrypted Bitwarden JSON import (OOM / CPU DoS)** | `app/src/main/java/com/liliumapps/tesselpass/transfer/importers/BitwardenImport.kt` | A crafted password-encrypted Bitwarden JSON (`kdfType == 1`) with huge `kdfMemory` / `kdfIterations` / `kdfParallelism` could OOM or hang the app during key derivation. | Enforced upper bounds (`MAX_ARGON2_MEMORY_MIB = 1024`, `MAX_ARGON2_ITERATIONS = 500`, `MAX_ARGON2_PARALLELISM = 64`) and validated with `KdbxKdf.checkSupported(params)` prior to derivation. Added `PasswordFileImportTest.bitwardenRejectsUnboundedArgon2Parameters`. |
| H2 | **`VaultCrypto.rekeyAndWrite()` bypassed read-only vault enforcement** | `app/src/main/java/com/liliumapps/tesselpass/security/VaultCrypto.kt`, `app/src/main/java/com/liliumapps/tesselpass/ui/screens/settings/VaultSecurity.kt`, `app/src/main/java/com/liliumapps/tesselpass/ui/design/KeyFile.kt`, `app/src/main/java/com/liliumapps/tesselpass/ui/screens/settings/SettingsYubiKey.kt` | Changing master password, key file, or YubiKey could overwrite a read-only vault on disk. | Added explicit `isReadOnly` guard at the entry of `VaultCrypto.rekeyAndWrite()` throwing `LocalizedException(R.string.vault_read_only_error)`, and disabled master password, key file, and YubiKey controls in `VaultSecurityGroup` when `vault?.readOnly == true`. |
| H3 | **Passkey sign-in failed on read-only vaults due to optional app-link upsert** | `app/src/main/java/com/liliumapps/tesselpass/credentials/CredentialActivity.kt` | In `answerPasskey()`, auto-linking a native app to the matched item called `repository.upsert(linked)` unconditionally, throwing `vault_read_only_error` and turning a successful passkey assertion into `AssertPasskeyCancelled`. | Gated optional app-link writes behind `!repository.isReadOnly` and isolated them inside `runCatching` so passkey sign-in always completes on read-only vaults. |
| H4 | **Uncaught `LocalizedException` crashes across read-only UI paths** | `app/src/main/java/com/liliumapps/tesselpass/ui/screens/home/HomeScreen.kt`, `ui/screens/vault/VaultScreen.kt`, `ui/screens/vault/VaultViewModel.kt`, `ui/screens/item/ItemDetailScreen.kt`, `ui/screens/item/ItemDetailViewModel.kt`, `ui/screens/item/PasskeySection.kt`, `ui/screens/item/EntryHistorySheet.kt`, `ui/screens/item/ItemEditScreen.kt`, `ui/screens/item/ItemEditViewModel.kt`, `ui/screens/authenticator/AuthenticatorViewModel.kt`, `ui/screens/codes/CodesScreen.kt`, `ui/screens/folders/FoldersScreen.kt`, `ui/screens/folders/FoldersViewModel.kt`, `ui/screens/trash/TrashScreen.kt`, `ui/screens/trash/TrashViewModel.kt`, `ui/screens/templates/TemplatesScreen.kt`, `ui/screens/templates/TemplatesViewModel.kt`, `ui/screens/security/SecurityViewModel.kt`, `ui/screens/check/CheckScreen.kt`, `ui/screens/backup/ImportExportScreen.kt`, `ui/screens/backup/ImportExportViewModel.kt`, `ui/screens/settings/SettingsScreen.kt`, `ui/screens/settings/SettingsViewModel.kt`, `ui/screens/settings/SettingsCustomisation.kt` | Tapping mutating actions (favorite, trash, batch selection, HOTP advance, attachments, passkey delete, history restore/delete, folder create/edit/delete, trash restore/empty, template edit/delete, duplicate merge, vault color, import, or saving from the "New Item" launcher shortcut) on a read-only vault threw an uncaught exception in `viewModelScope.launch`, crashing the app. | Exposed `readOnly` across all affected ViewModels, hid/disabled mutating UI affordances (keeping copy/view/export actions active), and wrapped ViewModel write paths with `isReadOnly` checks and exception handling. |
| H5 | **Quick Unlock passcode path lacked explicit `AppLockManager` lockout check** | `app/src/main/java/com/liliumapps/tesselpass/ui/screens/auth/AuthViewModel.kt` | Defense-in-depth gap: `unlockWithQuickPasscode()` relied on UI gating rather than checking brute-force lockout status in the ViewModel itself. | Checked `appLockManager.remainingLockMs(...) > 0L` inside `unlockWithQuickPasscode()` before validating the passcode. |
| H6 | **Plaintext file import buffer retained in memory after parsing** | `app/src/main/java/com/liliumapps/tesselpass/ui/screens/backup/ImportExportViewModel.kt` | Raw plaintext CSV/JSON/XML export bytes remained on the JVM heap until GC after `importFile()` finished reading them. | Zeroed `bytes.fill(0)` in a `finally` block inside `importFile()`. |

### Medium — Data Correctness, Interop & Reliability

| # | Issue | Files | Impact if unfixed | Fix & Verification |
|---|---|---|---|---|
| M1 | **HOTP counter dropped on file imports, mis-exported in CXF 1.0, and wrong in `{TOTP}` field references** | `app/src/main/java/com/liliumapps/tesselpass/transfer/importers/CsvImport.kt`, `BitwardenImport.kt`, `OnePasswordImport.kt`, `ProtonPassImport.kt`, `KeepassXmlImport.kt`, `app/src/main/java/com/liliumapps/tesselpass/transfer/CxfCodec.kt`, `app/src/main/java/com/liliumapps/tesselpass/domain/FieldReferences.kt` | Importing `otpauth://hotp/...` silently converted entries to TOTP; exporting HOTP via CXF 1.0 (which has no counter field) produced broken TOTP codes; `{TOTP}` references generated time-based codes instead of counter-based HOTP codes. | Preserved `totpCounter = totp?.counter` across all 5 file importers; skipped HOTP items in `CxfCodec.exportable()` and `export()`; passed `counter = owner.totpCounter` in `FieldReferences`. Added tests in `PasswordFileImportTest`, `CxfCodecTest`, and `FieldReferencesTest`. |
| M2 | **KeePass XML importer ignored native KeePass 2 `TimeOtp-*` / `HmacOtp-*` & `TOTP Seed` attributes and allocated uppercase copy for DTD check** | `app/src/main/java/com/liliumapps/tesselpass/transfer/importers/KeepassXmlImport.kt` | KeePass 2.x XML exports using `TimeOtp-Secret-Base32` / `HmacOtp-Secret-Base32` / `TOTP Seed` lost their 2FA tokens; `xmlText.uppercase()` doubled memory on large XML imports. | Added `parseKeepassOtp()` covering `otp`, `TOTP Seed` + `TOTP Settings`, `TimeOtp-*`, and `HmacOtp-*`; replaced `uppercase()` with zero-allocation `contains(..., ignoreCase = true)`. Added `PasswordFileImportTest.keepassXmlImportsTimeOtpAndHmacOtpAttributes`. |
| M3 | **Passkey Base64 vs Base64URL encoding fragility in Bitwarden & Proton Pass imports** | `app/src/main/java/com/liliumapps/tesselpass/transfer/importers/BitwardenImport.kt`, `app/src/main/java/com/liliumapps/tesselpass/transfer/importers/ProtonPassImport.kt` | Passkeys encoded with standard Base64 in Bitwarden or Base64URL in Proton Pass could fail to decode and be dropped. | Added Base64 / Base64URL cross-fallback when decoding passkey private keys in both importers. |
| M4 | **Nested folder deduplication collided on duplicate leaf folder names** | `app/src/main/java/com/liliumapps/tesselpass/transfer/importers/ImportDedup.kt` | Matching imported folders only by leaf `name` could merge an imported `Personal/Finance` folder into `Work/Finance`. | Updated folder matching to resolve by case-insensitive full `path` first, falling back to top-level leaf `name`. |
| M5 | **Stale Quick-Copy notification dismiss intent could cancel a newly pinned notification** | `app/src/main/java/com/liliumapps/tesselpass/util/QuickCopyNotification.kt` | Dismissing an older notification intent after pinning a new item still cancelled `timeoutJob` and removed the active notification even though the token didn't match. | Changed `QuickCopyState.clearIfMatches(token)` to return `Boolean` and only cancel `timeoutJob` / notification when the token matches. Updated `QuickCopyNotificationTest`. |
| M6 | **Main-thread ContentResolver I/O & HTML generation in Emergency Sheet export** | `app/src/main/java/com/liliumapps/tesselpass/ui/screens/backup/ImportExportViewModel.kt` | `exportEmergencySheet()` called `fileLabel()` (SAF `ContentResolver.query`) and `EmergencySheet.renderHtml()` on the main thread before switching to `Dispatchers.IO`. | Moved both calls inside `withContext(Dispatchers.IO)`. |

### UX Polish (On-Device Feedback)

| # | Change | Files |
|---|---|---|
| U1 | Compacted the empty-vault "Nothing here yet" header (removed icon, tightened padding) so the **Get started** checklist and **Import your passwords** row are immediately visible. | `app/src/main/java/com/liliumapps/tesselpass/ui/screens/vault/MigrationGuides.kt` |
| U2 | Reformatted **Switch from another app** (`MigrationGuideSheet`) and **Sync your vault offline** (`SyncGuideSheet`) into hanging-indent accent bullet lists across all 12 locales. | `app/src/main/java/com/liliumapps/tesselpass/ui/screens/vault/MigrationGuides.kt`, `app/src/main/res/values*/strings.xml` |

---

## Release Prep & Verification Log

- **Version bump:** `app/build.gradle.kts` updated to `versionCode = 6`, `versionName = "2.2.0"` (`:pro` unchanged at `versionCode = 2`, `versionName = "1.1.0"`).
- **Documentation & store metadata:** Updated `CHANGELOG.md`, `README.md`, and Google Play release notes (`app/src/main/play/release-notes/en-US/default.txt`, ≤ 500 chars).
- **R8 / ProGuard review:** Verified `app/proguard-rules.pro` — no new reflection or serialization keep rules required (`QuickLockTileService` kept via manifest, parsers use explicit JSON/XML/CSV parsing).
- **Verification suite (PASSED — 2026-12-30):**
  - Command: `./gradlew --max-workers=1 -Pkotlin.incremental=false :app:testDebugUnitTest :app:testReleaseUnitTest :app:lintDebug :app:lintRelease :app:verifyTranslationsRelease :app:verifyNoNetworkPermissionsRelease :app:assembleRelease :pro:check`
  - `:app:testDebugUnitTest`: **474 tests** (0 failures, 0 errors, 1 skipped — `SampleVaultGenerator` `@Ignore`)
  - `:app:testReleaseUnitTest`: **471 tests** (0 failures, 0 errors, 1 skipped — `SampleVaultGenerator` `@Ignore`)
  - `:app:lintDebug` & `:app:lintRelease`: **PASSED** (0 errors)
  - `:app:verifyTranslationsRelease`: **PASSED** (all 12 locales synchronized)
  - `:app:verifyNoNetworkPermissionsRelease`: **PASSED** (zero network permissions in merged Release manifest)
  - `:app:assembleRelease`: **PASSED** (R8 minification + resource shrinking + ART baseline profile → `app/build/outputs/apk/release/app-release-unsigned.apk`)
  - `:pro:check`: **PASSED** (lint, translations, zero-network verification)

