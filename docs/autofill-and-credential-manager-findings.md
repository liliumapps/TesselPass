# Autofill and Credential Manager findings

Started on 2026-10-22. Sources:

- The Android Credential Manager and autofill documentation on developer.android.com/identity, plus
  the androidx release notes and API references.
- KeePassDX (github.com/Kunzisoft/KeePassDX at `25493ea`). KeePassDX is GPL, so use it only as a
  reference; don't copy code from it.
- Tests on a device (Android 15) with a real-world third-party banking/trading app.

Open items come first, completed ones at the end. Each item says what happens if we leave it.

---

## Open

### Autofill

| # | Item | Impact if not done | Priority |
|---|---|---|---|
| A1 | **KDBX app-link format shared with KeePassDX.** KeePassDX writes app IDs as `AndroidApp`, `AndroidApp_1`, `AndroidApp_2`, and so on. It stores each app's certificate in `AndroidApp Signature`, `AndroidApp Signature_1`, and so on, as colon-separated hex. Tessel Pass reads only `AndroidApp` and `androidapp://` URLs, and writes `pkg=hex` lines into one `AndroidApp Signature` field. | When a vault is shared with KeePassDX, Tessel Pass misses KeePassDX's `_n` links. KeePassDX reads our signature lines as a wrong fingerprint and **refuses to fill** the logins Tessel Pass linked. | High |
| A2 | **Its own keyboard (like KeePassDX's Magikeyboard)** for apps that block autofill entirely. | We can't help in apps that set `importantForAutofill=no`. | Low, and expensive to build |
| A3 | `Dataset.setId` for fill-event history. | No per-dataset last-used ordering from the framework. | Low |

### Credential Manager (Android 14+)

| # | Item | Impact if not done | Priority |
|---|---|---|---|
| C2 | **`CredentialProviderEventsService`** (`androidx.credentials.providerevents` 1.0.0-beta01). It is declared as `<events-service class-name=…/>` in `credential_provider.xml`. It handles `onSignalCredentialStateRequest` (unknown credential means hide it; the accepted-IDs list means hide or unhide; current user details means rename) and `onCreateCredentialRequest`, which is conditional create only. Conditional create needs no UI, an unlocked vault, a recently used login for that account, and a notification afterwards. Signals and conditional create are about passkeys only, so this follows C1 (done, see "Passkeys" below). `PasskeyFlow` notes where it plugs in. | Deleted or renamed passkeys stay stale in Tessel Pass (Android 15+). Silent passkey upgrades after a password sign-in never reach us. | High, after C1 |

### Backup

| # | Item | Impact if not done | Priority |
|---|---|---|---|
| B1 | On Android 12+, some OEMs ignore `allowBackup=false` for device-to-device transfer. Exclude the vault in `dataExtractionRules` for both `<cloud-backup>` and `<device-transfer>`, and keep it out of Android 16's `<cross-platform-transfer>`. | The encrypted vault (without its Keystore key) could be copied to a new device or to iOS. | Medium |

### Reference notes (no work needed)

- Android TV and Automotive don't support third-party providers. Wear OS can't create passkeys.
- `isCredential` and `pendingGetCredentialRequest` work only with Views, so they don't apply to our
  Compose UI.
- Restore Credentials and Block Store need Google's cloud and are for apps with a server. They don't
  apply to a local KDBX vault.
- Tessel Pass has no network, so Digital Asset Links can never be checked. Keep the signature-bound app
  links, and use trust on first use with user confirmation for native passkey callers. Never make
  "verify asset links" a requirement.

---

## Completed

### Kite login showed nothing (2026-10-22)

**Diagnosis.** Signing is not the cause. A debug build works the same way as a release build, and
Android did send Kite's fill requests to Tessel Pass (`adb shell dumpsys autofill`). Kite is a Flutter
app, and its fields declare clean `username` and `password` hints.

| # | Fix | Impact before the fix |
|---|---|---|
| D1 | Keyboard chips ("Unlock Tessel Pass", "Search Tessel Pass") are **no longer pinned**. Gboard doesn't draw a pinned chip there, and while a keyboard accepts inline suggestions Android shows no drop-down list. The last slot is still kept free for these chips. | Autofill looked broken whenever the vault was locked or no login matched. |
| D2 | The service passes the keyboard's `InlineSuggestionsRequest` to `AutofillActivity`, so the results after unlocking or picking come back as **keyboard chips**. | After unlocking, nothing appeared on keyboards with inline suggestions. |
| D3 | On Android 13+, datasets use `Presentations` (menu, dialog, inline) and `Field`. The **fill bottom sheet** is enabled with `setFillDialogTriggerIds` and `setDialogHeader` when logins match. On Android 13–15 this happens when the request has `FLAG_SUPPORTS_FILL_DIALOG`; on Android 16+, where the flag is deprecated, always. | No bottom sheet, and we relied on APIs deprecated in Android 13. |
| D4 | A login with only a website URL doesn't match a native app until it's linked (pick it once through "Search Tessel Pass"). Reinstalling locks the vault. | Expected behaviour, noted for QA. |

### Matching and parsing, following KeePassDX (2026-10-22)

| # | Fix | Impact before the fix |
|---|---|---|
| D5 | **Phone fields as the username.** Fields hinted `phone…` or `tel`, phone inputs, plain number inputs and HTML `type=number` count as the username when they sit right before a password. On their own (an address form) they're left alone. The `login` hint maps to the username. | Phone-number sign-ins ("Phone or User ID") weren't detected when the app marked the field as a phone field. |
| D6 | **More one-time-code fields.** Hints `one-time-password` and `2faAppOTPCode` are read as codes, checked before "password". Exact HTML `name` or `id` values are recognised: `mfa`, `code`, `token`, `totp`, `otp`, `verification_pin`, `challenge`, `idvpin`, `2fa`, `twofactor` and others. A `type=password` field stays a password. | TOTP wasn't offered on some second-step screens, and `one-time-password` fields were treated as the password. |
| D7 | **Full Public Suffix List, offline.** It is bundled as `assets/public_suffix_list.dat` (MPL-2.0, including private suffixes), read once by `PublicSuffixList` with support for wildcard and exception rules. A saved host that is itself a public suffix (`github.io`) only matches exactly. Refresh the file from publicsuffix.org now and then. | `alice.github.io` and `bob.github.io` were treated as one site (a login could fill on someone else's site), and suffixes missing from our short list mismatched. |
| D8 | **Pop-up windows ignored.** Windows titled `PopupWindow:…` (menus, spinners) aren't parsed. | Suggestions could appear over menus and pop-ups. |
| D9 | **WebViews inside apps.** The parser marks forms in a WebView. The new setting "Fill web pages inside apps" (on by default) turns them off. The header says "For <app> · web page". These forms are still matched only by the app, never by the site they claim. | No way to turn off fills in other apps' embedded web pages, and no sign that the form was a web page. |
| D10 | **Copy the one-time code after filling.** With the new setting (on by default), a login that has a TOTP, on a screen without a code field, fills through a quick screen that also copies the code (marked sensitive, cleared with the clipboard timer) for the next screen. The password stays out of the fill response until the user picks the login. | Users had to switch to Tessel Pass to get the code. |

### Credential Manager (2026-10-22)

| # | Fix | Impact before the fix |
|---|---|---|
| D11 | **Password provider for Android 14+.** `TesselPassCredentialService` with `credential_provider.xml` (passwords; settings and subtitle) and `CredentialActivity`. Sign-in: entries for logins linked to the calling app with a matching certificate, most recent first, honouring `allowedUserIds`. While locked, it shows one "Unlock Tessel Pass" action and answers after unlock. Save: "Save to Tessel Pass" goes to the usual save screen. Clear state: nothing to clear. PendingIntents are mutable, never one-shot, with a unique request code each. The service and activity are disabled below API 34. The AutofillService stays for every version. | Apps using Credential Manager for passwords couldn't use Tessel Pass. |
| D12 | **Single-tap biometric set explicitly.** On Android 15+ entries and the save entry carry `BiometricPromptData(allowedAuthenticators = BIOMETRIC_STRONG)`; unset, Android defaults to BIOMETRIC_WEAK for sign-in and DEVICE_WEAK for saving. A failed result cancels. A **null** result (Android 14, no strong biometric, or a device that requires its PIN) is handled by Tessel Pass: unlocking in the sheet counts; otherwise the vault's own biometric key is used again when biometric unlock is on. | Weaker checks than intended, or passwords released without checking the user. |
| D13 | Credential Manager runs only on Android 14+, and Google Password Manager is the only provider below that. The AutofillService is kept, and minSdk is now 30. | Older devices would have lost autofill. |

### Tessel Pass's own screens (2026-10-22)

| # | Fix | Impact before the fix |
|---|---|---|
| D14 | The master password field has no autofill content type. Tessel Pass's windows exclude autofill (`IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS`). The unlock screen now also calls `LocalAutofillManager.cancel()` when it goes away. | Another password manager might offer to save the vault's master password. |
| D15 | `Modifier.sensitiveData()` (`isSensitiveData`, Compose 1.9; the BOM moved from 2025.06.00 to 2025.10.01 and foundation to 1.9.4) is applied to every secret text field, the master password, revealed or masked secret values, and one-time codes (item detail and the Codes tab). | Accessibility services that aren't accessibility tools could read secrets on screen. |

### Platform (2026-10-22)

| # | Fix | Impact |
|---|---|---|
| D16 | `minSdk` raised from 26 to **30 (Android 11, about 87% of devices worldwide, Statcounter April 2026)**. Removed the Android 9 and 11 checks and fallbacks: the old certificate lookup (`GET_SIGNATURES`), the `BitmapFactory` path, the clipboard-clearing fallback, the guard on the suggestion header, the save flow without an `IntentSender`, and every inline guard. "Suggestions in the keyboard" now always shows. | Devices on Android 8 to 10 (about 9%) can no longer install new versions. |

To check on a device:

1. Set Tessel Pass as the autofill service (Settings › Passwords & autofill). On Android 14+ it also
   appears as a Credential Manager provider.
2. Tap a login field. You should see "Unlock Tessel Pass", and after unlocking, the login chips.
3. Use `adb shell dumpsys autofill` to see the sessions and the request history, and
   `adb shell dumpsys credential` for the provider.

### Credential transfer, passkey wording, single-tap unlock (2026-10-22)

- **C4, credential transfer (FIDO CXF 1.0).** `transfer/CxfCodec.kt` converts both ways (unit-tested): passwords (`basic-auth`), one-time codes, notes, Wi-Fi, cards, PKCS#8 SSH keys, other fields (`custom-fields`), websites and linked apps with certificates (`scope`), and folders (collections). Imported passkeys are stored as KeePassXC's `KPEX_PASSKEY_*` fields. Export: Tessel Pass registers with `ProviderEventsManager` on unlock (setting "Let other password managers import", on by default); `CredentialExportActivity` (manifest `requireContentUriPermissionFromCaller="write"`) checks the secret entry id and that the caller is the selector (`com.google.android.gms`), then asks the user to unlock and confirm in a sheet. Errors return with `RESULT_OK`. Import: Import & export › "From another password manager", with a confirm dialog; items already in the vault are left alone. Needs Google Play services (the selector lives there); `androidx.credentials.providerevents` is 1.0.0-beta01.
- **C5, passkey wording.** Strings (`passkey_create`, `passkey_save_to`, `passkey_sign_in`, `passkey_delete`, `passkey_explainer`) and the filled Material passkey icon (`ic_passkey`) are in place for the passkey screens (C1). No "log in" wording anywhere.
- **C6, single-tap unlock when saving.** While the vault is locked, the "Save to Tessel Pass" entry's Android 15 prompt carries the vault's biometric cipher (`SingleTapUnlock` keeps it in memory), so the one tap unlocks the vault and goes straight to saving. Signing in can't do this: while locked there are no entries to attach it to (the logins are encrypted), so that path keeps "Unlock Tessel Pass".

### Website passwords through Credential Manager (2026-10-22)

- Browsers that ask Credential Manager on behalf of a site (with an origin) now get that site's Tessel Pass logins, exact host first, then the rest of the registrable domain. `credentials/CallerOrigin.kt` believes an origin only through `CallingAppInfo.getOrigin()` against the bundled `res/raw/privileged_browsers.json` (Google Password Manager's published list, 66 browsers, release signatures only; refresh it with app releases since there's no network). Only https origins are answered; other origins, and apps claiming one, get nothing. Saving from a browser links the login to the site. The blocklist applies to sites as well as apps. Unit-tested in `CallerOriginTest`.

### Passkeys (C1, 2026-11-01)

- **C1, passkeys.** Tessel Pass is a Credential Manager passkey provider (`androidx.credentials.TYPE_PUBLIC_KEY_CREDENTIAL` in `credential_provider.xml`). The service answers `BeginCreatePublicKeyCredentialRequest` (no entry when ES256 isn't allowed or the RP ID isn't the caller's) and `BeginGetPublicKeyCredentialOption` (one `PublicKeyCredentialEntry` per usable passkey, `ic_passkey`, Android 15 single-tap prompt as for passwords); while locked, "Unlock Tessel Pass" answers with passwords and passkeys together. `CredentialActivity` creates and signs in after unlocking and the same user check as passwords (vault unlock, the platform prompt, or the vault's fingerprint key).
  - **WebAuthn** (`credentials/WebAuthn.kt`, JDK only): `org.json` parsing; ES256 P-256 keys from `java.security`; 32-byte random credential IDs; authenticator data with UP, UV, BE, BS (and AT on create), sign count 0, attested credential data with Tessel Pass's AAGUID **`d2a9b18b-337a-4dba-8c83-4e9a9db707d3`** (generated once; register it with the community AAGUID list when published) and an EC2 COSE key; a `none` attestation object from a minimal canonical CBOR encoder; `clientDataJSON` in spec order (`androidPackageName` added for apps). When a privileged browser supplies `clientDataHash`, it is used and `clientDataJSON` is left out, as Android's provider guide shows; a hash from any other caller is ignored. Responses carry `id`, `rawId`, `type`, `authenticatorAttachment: "platform"`, `clientExtensionResults` (`credProps.rk` when asked), and `response.{clientDataJSON, attestationObject, transports, authenticatorData, publicKey (SPKI), publicKeyAlgorithm}` or `response.{clientDataJSON, authenticatorData, signature (DER), userHandle}`.
  - **Options honoured:** `pubKeyCredParams` without ES256 → `NotSupportedError`; `excludeCredentials` matching a passkey stored for that RP → `InvalidStateError`; `allowCredentials` filters sign-in; every passkey is discoverable (`residentKey` any value) and every use verifies the user (`userVerification` any value, UV always set).
  - **Origins and trust** (`credentials/PasskeyCaller.kt`): browsers only through `CallerOrigin.trustedOrigin` (the bundled privileged-browser list), https only; the RP ID must be the page's host or a suffix of it that is still a registrable domain per the bundled Public Suffix List. Native apps get `android:apk-key-hash:<base64url SHA-256 of the signing certificate>`, never a claimed origin. Since asset links can't be checked, creating a passkey for an app shows who is asking, the site and the account with a warning, and the item is then linked to the app's package and certificate (`AppLinks.withApp`). Sign-in: browsers get every passkey for the RP; an app gets passkeys linked to it, and passkeys linked to no app (made on the web or in KeePassXC) after confirming once, which links them; passkeys linked to other apps are never offered.
  - **Storage** (`credentials/Passkeys.kt`) matches KeePassXC (`BrowserService::addPasskeyToEntry`): `KPEX_PASSKEY_USERNAME`, `KPEX_PASSKEY_RELYING_PARTY`, `KPEX_PASSKEY_FLAG_BE`/`_BS` = `1` plain; `KPEX_PASSKEY_CREDENTIAL_ID`, `KPEX_PASSKEY_USER_HANDLE` (base64url, no padding) and `KPEX_PASSKEY_PRIVATE_KEY_PEM` (PKCS#8, 64 columns) protected; tag `Passkey`; a new item is a Login titled with the RP name whose URL is the page origin (the RP's https URL for apps). It goes on the login for that site and username without a passkey when there is one, and replaces the passkey of the same account (RP and user handle). `KPEX_PASSKEY_GENERATED_USER_ID` and `KPXC_PASSKEY_USERNAME` are read too. KeePassXC's RS256 and EdDSA keys sign as well. CXF-imported passkeys use the same fields and sign in.
  - **UI:** item details show the passkey (site, username) with "Delete passkey" (removes the `KPEX_PASSKEY_*` fields and tag; the KDBX history keeps the previous version) and hide its raw fields.
  - **Not done:** the Signal API and conditional create (C2), and passkeys in CXF export. Unit-tested in `WebAuthnTest` and `PasskeysTest` (CBOR, authenticator data, COSE, base64url, signatures, response JSON, RP ID and public-suffix rules, `excludeCredentials`, app binding, KDBX round trip, CXF import, KeePassXC's own test vectors).
