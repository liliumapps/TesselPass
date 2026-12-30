# Tessel Pass — Roadmap

This roadmap outlines upcoming areas of exploration and planned improvements for **Tessel Pass**. Every item follows Tessel Pass's core commitments:

- **100% offline by design** — zero internet permission, zero analytics, and zero cloud lock-in.
- **Open KDBX standard** — your encrypted `.kdbx` vault stays portable and fully under your control.
- **Security is never paywalled** — core encryption, hardware keys, biometrics, 2FA, passkeys, autofill, and import/export remain free for everyone.

Timelines are intentionally flexible and shaped by community feedback.

---

## Autofill & Input

- **Dedicated offline privacy keyboard (IME)** — an optional, zero-network input method for signing into apps and custom forms that explicitly disable Android Autofill.
- **Framework fill-event ordering** — support `Dataset.setId` so Android's autofill framework can prioritize frequently used logins naturally.

## Passkeys & Standards

- **Passkey AAGUID registration** — register Tessel Pass's AAGUID (`d2a9b18b-337a-4dba-8c83-4e9a9db707d3`) with community passkey registries so websites display "Tessel Pass" next to saved passkeys.
- **Multiple passkeys per entry** — support storing and selecting among multiple passkeys on a single vault entry.
- **Stable AndroidX credential & biometric dependencies** — adopt stable releases of AndroidX Credential Provider Events and Biometric libraries as they graduate from preview.

## Vault & Hardware Security

- **Extended KDBX metadata & compatibility** — entry custom colors, Auto-Type sequence inspection, and an optional KDBX 3.1 write-preservation mode for legacy workflows.
- **Broader hardware key support** — expanded USB and NFC challenge-response compatibility and diagnostics.
- **Richer attachment & note workflows** — additional offline attachment previews and structured note templates.

## Adaptive UX & Reach

- **Large-screen & foldable layouts** — adaptive multi-pane vault browsing on tablets and foldables.
- **Localized store listings & release notes** — bring Play Store listings and changelogs to full parity with all 12 in-app languages.
- **Accessibility & RTL polish** — continued TalkBack, dynamic font scaling, and right-to-left layout refinements.

---

Have a suggestion or want to contribute? Open an issue or discussion in the [GitHub repository](https://github.com/liliumapps/TesselPass/issues).
