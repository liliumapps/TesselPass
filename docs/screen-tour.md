# Screen tour

A scripted walk through Tessel Pass's screens and flows that saves a screenshot of each, for design
reviews and before releases. It lives in
`app/src/androidTest/java/com/liliumapps/tesselpass/tour/ScreenTourTest.kt` and only runs when asked
(`tour=true`), so it never slows down the normal test run.

## Run it

```bash
# On an emulator (not a phone with a real vault: the tour wipes the vaults it finds).
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
adb -s emulator-5554 install -r -t app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5554 install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s emulator-5554 shell am instrument -w -e tour true \
  -e class com.liliumapps.tesselpass.tour.ScreenTourTest \
  com.liliumapps.tesselpass.debug.test/androidx.test.runner.AndroidJUnitRunner
adb -s emulator-5554 pull /sdcard/Android/data/com.liliumapps.tesselpass.debug/files/tour ./screen-tour
```

`tour-log.txt` in the pulled folder lists every screenshot with a one-line description, and
notes any section that stopped early (with an `error-…` screenshot of where).

Don't use `connectedAndroidTest` for the tour: it uninstalls the app afterwards, which deletes
the screenshots before they can be pulled.

## What it sets up

A vault named **Personal** (master password `Tour-Vault-Fjord-2026`, test data only) with:

| Kind | Items |
| --- | --- |
| Logins | GitHub (favourite, one-time code, custom fields, 2 attachments), Google (favourite, code), Amazon and Netflix (same weak password, for Check), Old forum (expired, 900 days old), Tour Login App (linked to the tour's login app), Northstar Brokerage (code), Flight booking |
| Other types | Platinum card, Passport identity, Home Wi-Fi, Hardware wallet, Home server, Analytics DB, Stripe API key, Savings bank account, Door codes note |
| Folders | Work, Banking, Family, Travel (and items with no folder) |
| Tags | dev, 2fa, personal, shopping, travel |
| Trash | Old Twitter |

It also grants the camera permission and makes Tessel Pass the autofill service.

## Cases

From the run on 2026-10-22 (59 screens). Numbers are the screenshot order; a skipped step
shifts them, so `tour-log.txt` is the authority for any given run.

**Unlock**

1. `01-unlock.png` — Unlock screen for the Personal vault
2. `02-unlock-wrong-password.png` — Wrong master password error
3. `03-vault-switcher.png` — Vault switcher sheet
4. `04-setup-welcome.png` — Add a vault: welcome
5. `05-setup-create.png` — Create a vault, with the strength meter
6. `06-setup-open.png` — Open an existing KeePass database: the system file picker
7. `07-unlocking.png` — Unlocking: checking the password

**Home**

8. `08-home-list.png` — Vault home, list view, favourites first
9. `09-home-scrolled.png` — Home scrolled: title collapsed into the toolbar
10. `10-home-folders-view.png` — Folders view: collapsible folder groups
11. `11-folder-tab-work.png` — Folder tab: Work
12. `12-folder-tab-swiped.png` — Swiped to the next folder
13. `13-filter-sheet.png` — Filter sheet: favourites, types, tags
14. `14-filter-active.png` — A type filter, shown as a removable chip
15. `15-search-focused.png` — Search focused: the tag row appears
16. `16-search-results.png` — Search results
17. `17-row-menu.png` — Long-press menu on a row

**New item**

18. `18-new-item-sheet.png` — New item: pick a type
19. `19-edit-new-login.png` — New login editor
20. `20-custom-field-suggestions.png` — Custom field names suggested from other items
21. `21-tag-suggestions.png` — Tags: your most used tags offered as chips
22. `22-folder-picker.png` — Folder picker: pick or create
23. `23-generator.png` — Password generator

**Item view**

24. `24-detail-login.png` — Login view with one-time code
25. `25-detail-revealed.png` — All values shown
26. `26-detail-scrolled.png` — Scrolled: attachments, fields, history
27. `27-attachment-text.png` — Text attachment viewer
28. `28-attachment-image.png` — Image attachment viewer
29. `29-edit-login.png` — Editing a login
30. `30-edit-login-options.png` — Editor: notes, tags, options
31. `31-detail-card.png` — Item view: Platinum Card
32. `32-detail-wifi.png` — Item view: Home Wi-Fi
33. `33-detail-note.png` — Item view: Door codes
34. `34-detail-server.png` — Item view: Home server
35. `35-detail-identity.png` — Item view: Passport
36. `36-detail-expired.png` — Item view: Old forum

**Codes**

38. `38-codes.png` — Codes tab: one-time codes
39. `39-qr-scanner.png` — Scanning a setup QR code

**Settings**

40. `40-settings.png` — Settings
41. `41-settings-2.png` — Settings, further down
42. `42-settings-3.png` — Settings, bottom
43. `43-password-check.png` — Password check: reused, weak, old, expired
44. `44-folders.png` — Folders
45. `45-trash.png` — Trash
46. `46-import-export.png` — Import & export
47. `47-change-master.png` — Master password
48. `48-autofill-settings.png` — Autofill settings
49. `49-autofill-settings-2.png` — Autofill settings: blocklist, how matching works
50. `50-credits.png` — Open-source credits

**Scan to fill**

51. `51-scan-camera.png` — Scan to fill: camera

**Lock**

52. `52-locked.png` — Locked again

**Autofill**

53. `53-autofill-locked.png` — Autofill while locked: one Fill with Tessel Pass entry
54. `54-autofill-unlock-sheet.png` — Unlock in a sheet over the app
55. `55-autofill-picker.png` — Pick a login: suggestions first
56. `56-autofill-filled.png` — Filled
57. `57-autofill-unlocked.png` — Autofill while unlocked: suggestion and Fill with Tessel Pass
58. `58-autofill-pick-another.png` — Fill with Tessel Pass while unlocked: same picker
59. `59-autofill-save-prompt.png` — Android offers to save to Tessel Pass
60. `60-autofill-save-sheet.png` — Save to Tessel Pass sheet

## Seen in the 2026-10-22 run

- "Open a KeePass database" showed no file picker within 2 s on the emulator (screen 6 still
  shows the welcome page). Check by hand.
- The scripted sideways swipe didn't move from the Work folder to the next one. Check folder
  swiping by hand.
- The picker, save sheet and fill sheet show the tour app's package name instead of its label:
  the tour app has no launcher icon, so Tessel Pass can't see its label. Real apps show their name.
- Android's save prompt says "Tessel Pass Autofill" (the service label).

## Not covered (needs another app or the system)

- **Credential Manager sign-in and save:** needs an app that calls Credential Manager, and
  Tessel Pass enabled under Settings › Passwords & accounts.
- **Credential transfer:** needs another password manager to import from or export to.
- **Biometric unlock and the single-tap prompt:** needs an enrolled fingerprint.
- **Chrome autofill:** needs Chrome's "Autofill using another service" and network for a site.
- **Keyboard (inline) suggestions:** depend on the keyboard; the tour shows the dropdown.

## Store screenshots

`StoreScreensTest` (next to the tour) seeds a vault that looks like a real person's (a made-up
US household: Chase, Amazon, Netflix, a passport, and so on, every value invented) and saves
just the screens the Google Play listing uses, named for `liliumapps/branding`'s listing
(`apps/tessel-pass/listing/screens`). Like the tour it wipes the vaults it finds, so only on an
emulator:

```bash
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
adb -s emulator-5554 install -r -t app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5554 install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s emulator-5554 shell am instrument -w -e store true \
  -e class com.liliumapps.tesselpass.tour.StoreScreensTest \
  com.liliumapps.tesselpass.debug.test/androidx.test.runner.AndroidJUnitRunner
adb -s emulator-5554 pull /sdcard/Android/data/com.liliumapps.tesselpass.debug/files/store ./store-screens
```

## Launch film footage

`tour/LaunchFilmTest.kt` (`-e film true`) drives the same store vault through the launch
video's shots at a human pace, recording a clip per shot with `screenrecord` and logging taps
and moments to `files/film/film.json`. Don't run it by hand: `liliumapps/branding`'s
`npm run film:capture` builds, installs, runs it on the `LiliumFilm` emulator and pulls the
results (see `branding/video/film/README.md`).
