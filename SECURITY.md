# Security Policy

## Reporting security issues

We take security seriously and appreciate responsible disclosure. To report a
security vulnerability, use one of these:

- **GitHub Security Advisory:** the
  ["Report a vulnerability"](https://github.com/liliumapps/TesselPass/security/advisories/new)
  button on this repository's Security tab.
- **Email:** liliumappshq@gmail.com, with "Tessel Pass security" in the
  subject.

Please **do not** use public GitHub issues for the first report of a genuine
security vulnerability. Never include real vault files or real passwords;
use a test vault.

We will reply with the next steps. If we decide the report is not a security
vulnerability, we may move it to a public issue. With your permission, we
credit reporters in the release notes.

If the problem is in a third-party library Tessel Pass uses, please report it
to that library's maintainers too. Only the latest release receives security
fixes.

### Examples of security vulnerabilities

- Access to vault contents or credentials without the master password or key.
- Bypassing the vault lock, biometric unlock, or YubiKey protection.
- Broken or weakened encryption, key derivation, or KDBX handling.
- A crafted vault or import file that leaks or corrupts data.
- Autofill filling credentials into the wrong app or website.
- Secrets leaking to other apps (clipboard, logs, files, backups) beyond what
  the user chose.

### Not security vulnerabilities

Report these as normal [issues](https://github.com/liliumapps/TesselPass/issues):

- Problems that need a modified app, a rooted device, or a compromised OS.
- Crashes or misbehavior from normal use.
- Hardening suggestions and feature requests.

## Official channels

Official Tessel Pass builds come only from:

- [GitHub Releases](https://github.com/liliumapps/TesselPass/releases) of this repository
- Google Play, published by Lilium Apps:
  [Tessel Pass](https://play.google.com/store/apps/details?id=com.liliumapps.tesselpass) and
  [Tessel Pass Pro](https://play.google.com/store/apps/details?id=com.liliumapps.tesselpass.pro)
- [tesselpass.liliumapps.com](https://tesselpass.liliumapps.com)

Official application IDs are `com.liliumapps.tesselpass` (the app) and
`com.liliumapps.tesselpass.pro` (the Pro unlocker).

## Verifying a build

Every official APK, from GitHub or Google Play, is signed with the same
certificate (`CN=Lilium Apps, O=Lilium Apps`). Its SHA-256 fingerprint is:

```text
8f06daf2ac4d8b4ae699b748673bf34d09c691c1695949522165c5aa0a8918ff
```

Some tools show it in this form:

```text
8F:06:DA:F2:AC:4D:8B:4A:E6:99:B7:48:67:3B:F3:4D:09:C6:91:C1:69:59:49:52:21:65:C5:AA:0A:89:18:FF
```

Check an APK before installing it:

```bash
apksigner verify --print-certs TesselPass.apk
```

The `SHA-256 digest` of the signer must match the fingerprint above. Apps such
as AppVerifier and Obtainium can also check it. GitHub releases are immutable
and include `SHA256SUMS.txt`. Verify a release and a downloaded APK with:

```bash
gh release verify -R liliumapps/TesselPass <tag>
gh release verify-asset -R liliumapps/TesselPass <tag> <apk-file>
```

A build signed with a different certificate is not an official build. If you
see one using the Tessel Pass name or icon, let us know at
liliumappshq@gmail.com.
