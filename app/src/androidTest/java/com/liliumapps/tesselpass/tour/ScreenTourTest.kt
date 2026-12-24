package com.liliumapps.tesselpass.tour

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import com.liliumapps.tesselpass.autofill.AppLinks
import com.liliumapps.tesselpass.data.backup.BackupStore
import com.liliumapps.tesselpass.data.repository.ProAccess
import com.liliumapps.tesselpass.data.repository.SettingsRepository
import com.liliumapps.tesselpass.data.repository.VaultRepository
import com.liliumapps.tesselpass.transfer.CredentialTransfer
import com.liliumapps.tesselpass.domain.CustomField
import com.liliumapps.tesselpass.domain.Folder
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.VaultItem
import com.liliumapps.tesselpass.security.BiometricKeystore
import com.liliumapps.tesselpass.security.VaultCrypto
import com.liliumapps.tesselpass.security.VaultKeyStore
import com.liliumapps.tesselpass.security.VaultStorage
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Screen tour: seeds a vault with every kind of item, then walks through the app's screens and
 * flows, saving a full-screen screenshot of each (system sheets and dialogs included) to
 * `Android/data/com.liliumapps.tesselpass/files/tour/`. The cases are listed in `docs/screen-tour.md`.
 *
 * Not part of the normal test run: it only runs with the instrumentation argument `tour=true`
 * (see docs/screen-tour.md for the command). All data is made up.
 */
@RunWith(AndroidJUnit4::class)
class ScreenTourTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val device = UiDevice.getInstance(instrumentation)
    private val pkg = context.packageName
    private val outDir = File(context.getExternalFilesDir(null), "tour").apply { deleteRecursively(); mkdirs() }
    private val log = StringBuilder()
    private var step = 0

    @Test
    fun tour() {
        assumeTrue("Run with -e tour true", InstrumentationRegistry.getArguments().getString("tour") == "true")
        seed()
        shell("pm grant $pkg android.permission.CAMERA")
        shell("settings put secure autofill_service $pkg/.autofill.TesselPassAutofillService")

        shell("cmd statusbar collapse")
        // Keep the screen on: Tessel Pass locks when the screen turns off.
        shell("svc power stayon true")
        shell("settings put system screen_off_timeout 1800000")
        launchApp()
        section("Unlock") { unlockScreens() }
        section("Home") { homeScreens() }
        section("New item") { newItemScreens() }
        section("Item view") { itemScreens() }
        section("Codes") { codesScreens() }
        section("Settings") { settingsScreens() }
        section("Scan to fill") { scanScreens() }
        section("Lock") { lockScreens() }
        section("Autofill") { autofillScreens() }

        File(outDir, "tour-log.txt").writeText(log.toString())
    }

    // ---- Data --------------------------------------------------------------------------

    private fun seed() = runBlocking {
        val settings = SettingsRepository(context)
        val keyStore = VaultKeyStore(context)
        val crypto = VaultCrypto(keyStore, BiometricKeystore(), VaultStorage(context, keyStore, BackupStore(context)))
        val repository = VaultRepository(crypto, ProAccess(settings), CredentialTransfer(context, settings))
        crypto.lock()
        keyStore.readProfiles().forEach { crypto.selectVault(it.id); crypto.wipe() }
        crypto.createVault("Personal", PASSWORD.toCharArray())
        repository.loadIntoMemory()

        val work = Folder(name = "Work", sortOrder = 0)
        val banking = Folder(name = "Banking", sortOrder = 1)
        val family = Folder(name = "Family", sortOrder = 2)
        val travel = Folder(name = "Travel", sortOrder = 3)
        val now = System.currentTimeMillis()
        val day = 86_400_000L
        fun item(type: ItemType, title: String, fields: Map<String, String>, folder: Folder? = null, fav: Boolean = false, tags: List<String> = emptyList(), notes: String = "", totp: String? = null, age: Long = 1, expires: Long? = null, custom: List<CustomField> = emptyList()) =
            VaultItem(type = type, title = title, fields = fields, folderId = folder?.id, favorite = fav, tags = tags, notes = notes, totpSecret = totp, createdAt = now - age * day, updatedAt = now - age * day, expiresAt = expires, customFields = custom)

        val items = listOf(
            item(ItemType.LOGIN, "GitHub", mapOf("username" to "alex@example.com", "password" to "Fjord-Cobalt-Lantern-72", "url" to "https://github.com"), work, fav = true, tags = listOf("dev", "2fa"), notes = "Recovery codes are attached.", totp = "JBSWY3DPEHPK3PXP", custom = listOf(CustomField("Security question", "First pet", secret = false), CustomField("Answer", "Pixel", secret = true))),
            item(ItemType.LOGIN, "Google", mapOf("username" to "alex.morgan@gmail.com", "password" to "Granite!Willow!Ember!19", "url" to "https://accounts.google.com"), fav = true, tags = listOf("personal", "2fa"), totp = "KRUGS4ZANFZSAYJA"),
            item(ItemType.LOGIN, "Amazon", mapOf("username" to "alex@example.com", "password" to "Summer2024!", "url" to "https://amazon.com"), tags = listOf("shopping")),
            item(ItemType.LOGIN, "Netflix", mapOf("username" to "alex@example.com", "password" to "Summer2024!", "url" to "https://netflix.com"), family, tags = listOf("shopping")),
            item(ItemType.LOGIN, "Old forum", mapOf("username" to "alex_m", "password" to "forum123", "url" to "https://forum.example.org"), age = 900, expires = now - 30 * day),
            AppLinks.withApp(item(ItemType.LOGIN, "Tour Login App", mapOf("username" to "demo-user", "password" to "Tour-Pass-1234")), "$pkg.test", null, now),
            item(ItemType.LOGIN, "Northstar Brokerage", mapOf("username" to "AB1234", "password" to "Kite-River-Otter-55", "url" to "https://brokerage.example.com"), banking, totp = "GEZDGNBVGY3TQOJQ"),
            item(ItemType.CARD, "Platinum Card", mapOf("cardholder" to "ALEX M MORGAN", "number" to "4111 1111 1111 1111", "brand" to "Visa", "expiry" to "09/28", "cvv" to "123", "pin" to "4321"), banking, fav = true),
            item(ItemType.IDENTITY, "Passport", mapOf("fullName" to "Alex Maria Morgan", "email" to "alex@example.com", "phone" to "+1 555 0199", "passport" to "L898902C3", "address" to "100 Main Street, Springfield"), family),
            item(ItemType.WIFI, "Home Wi-Fi", mapOf("ssid" to "Fjord-5G", "password" to "river-otter-42", "security" to "WPA2"), family),
            item(ItemType.CRYPTO, "Hardware wallet", mapOf("coin" to "Bitcoin", "address" to "bc1qexampleaddress0000", "seed" to "abandon ability able about above absent absorb abstract absurd abuse access accident")),
            item(ItemType.SERVER, "Home server", mapOf("host" to "192.168.1.10", "port" to "22", "username" to "root", "password" to "Server-Pass-Oak-31", "privateKey" to "-----BEGIN OPENSSH PRIVATE KEY-----\nexample-only\n-----END OPENSSH PRIVATE KEY-----"), work),
            item(ItemType.DATABASE, "Analytics DB", mapOf("engine" to "PostgreSQL", "host" to "db.example.com", "port" to "5432", "database" to "analytics", "username" to "reporter", "password" to "Db-Pass-Maple-88"), work),
            item(ItemType.API_KEY, "Stripe (test)", mapOf("service" to "Stripe", "key" to "pk_test_example_only_0000", "secret" to "sk_test_example_only_0000", "endpoint" to "https://api.stripe.com"), work, tags = listOf("dev")),
            item(ItemType.BANK, "Savings account", mapOf("bank" to "Metro Bank", "holder" to "Alex Morgan", "account" to "123456789012", "routing" to "021000021", "pin" to "2468"), banking),
            item(ItemType.NOTE, "Door codes", emptyMap(), family, notes = "Front gate: 2580\nGarage: 1357"),
            item(ItemType.LOGIN, "Flight booking", mapOf("username" to "alex@example.com", "password" to "Cloud-Atlas-Pine-27", "url" to "https://airline.example.com"), travel, tags = listOf("travel")),
            item(ItemType.LOGIN, "Old Twitter", mapOf("username" to "alex_m", "password" to "tweet-tweet"), age = 400),
        )
        repository.addAll(items, listOf(work, banking, family, travel))
        val github = items.first { it.title == "GitHub" }
        repository.addAttachment(github.id, "recovery-codes.txt", "1111-2222\n3333-4444\n5555-6666\n7777-8888\n".toByteArray())
        repository.addAttachment(github.id, "id-card.png", samplePng())
        repository.moveToTrash(items.first { it.title == "Old Twitter" }.id, now)
        crypto.flush()
        crypto.lock()
        repository.clear()
    }

    private fun samplePng(): ByteArray {
        val bitmap = Bitmap.createBitmap(800, 500, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply {
            drawColor(Color.rgb(20, 90, 80))
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 56f }
            drawText("SAMPLE ID CARD", 60f, 120f, p)
            p.textSize = 40f
            drawText("Alex Morgan · 0000 0000", 60f, 260f, p)
        }
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    // ---- Screens -----------------------------------------------------------------------

    private fun unlockScreens() {
        waitFor(By.text("Unlock options"))
        shot("unlock", "Unlock screen for the Personal vault")
        typeInto(By.clazz("android.widget.EditText"), "wrong password")
        click(By.text("Unlock"))
        waitFor(By.textContains("Wrong"), 120_000)
        shot("unlock-wrong-password", "Wrong master password error")
        click(By.text("Personal"))
        waitFor(By.text("Vaults"))
        shot("vault-switcher", "Vault switcher sheet")
        click(By.text("Add a vault"))
        waitFor(By.text("Create a new vault"))
        shot("setup-welcome", "Add a vault: welcome")
        click(By.text("Create a new vault"))
        waitFor(By.text("New vault"))
        typeInto(By.clazz("android.widget.EditText"), "Personal", index = 0, replace = true)
        typeInto(By.clazz("android.widget.EditText"), "lantern-otter-cobalt-meadow-7", index = 1)
        hideKeyboard()
        shot("setup-create", "Create a vault, with the strength meter")
        device.pressBack()
        waitFor(By.text("I already have a KeePass file"))
        click(By.text("I already have a KeePass file"))
        SystemClock.sleep(2000)
        shot("setup-open", "Open an existing KeePass database: the system file picker")
        // Back out of the picker and setup, one step at a time, without leaving the app.
        repeat(4) {
            if (exists(By.text("Unlock options"))) return@repeat
            device.pressBack(); SystemClock.sleep(900)
            if (!exists(By.pkg(pkg))) launchApp()
        }
        waitFor(By.text("Unlock options"))
        typeInto(By.clazz("android.widget.EditText"), PASSWORD, replace = true)
        click(By.text("Unlock"))
        SystemClock.sleep(700)
        shot("unlocking", "Unlocking: checking the password")
        waitFor(By.text("GitHub"), 180_000)
    }

    private fun homeScreens() {
        // A previous run may have left the folders view on.
        if (exists(By.desc("Show as one list"))) { click(By.desc("Show as one list")); SystemClock.sleep(800) }
        scrollTo(By.text("FAVOURITES"))
        shot("home-list", "Vault home, list view, favourites first")
        scroll(Direction.DOWN)
        shot("home-scrolled", "Home scrolled: title collapsed into the toolbar")
        scroll(Direction.UP)
        val toggle = waitFor(By.desc("Group by folder")).visibleCenter
        device.click(toggle.x, toggle.y)
        SystemClock.sleep(1200)
        shot("home-folders-view", "Folders view: collapsible folder groups")
        device.click(toggle.x, toggle.y) // the same button, now "Show as one list"
        SystemClock.sleep(800)
        click(By.textStartsWith("Work"))
        SystemClock.sleep(800)
        shot("folder-tab-work", "Folder tab: Work")
        device.swipe(device.displayWidth * 3 / 4, device.displayHeight / 2, device.displayWidth / 4, device.displayHeight / 2, 20)
        SystemClock.sleep(900)
        shot("folder-tab-swiped", "Swiped to the next folder")
        click(By.textStartsWith("All"))
        click(By.desc("Filter"))
        waitFor(By.text("Show"))
        shot("filter-sheet", "Filter sheet: favourites, types, tags")
        click(By.textStartsWith("Payment Card"))
        SystemClock.sleep(800)
        shot("filter-active", "A type filter, shown as a removable chip")
        click(By.desc("Clear filter"))
        click(searchField)
        SystemClock.sleep(800)
        shot("search-focused", "Search focused: the tag row appears")
        device.findObject(By.focused(true))?.text = "git"
        SystemClock.sleep(800)
        shot("search-results", "Search results")
        click(By.desc("Clear search"))
        device.pressBack()
        SystemClock.sleep(500)
        longPress(By.text("Amazon"))
        shot("row-menu", "Long-press menu on a row")
        device.pressBack()
    }

    private fun newItemScreens() {
        click(By.desc("New item"))
        waitFor(By.text("Payment Card"))
        shot("new-item-sheet", "New item: pick a type")
        click(By.text("Login"))
        waitFor(By.text("One-time code"))
        shot("edit-new-login", "New login editor")
        typeInto(By.text("Title"), "Example shop")
        hideKeyboard()
        scrollTo(By.text("Add a field"))
        click(By.text("Add a field"))
        SystemClock.sleep(500)
        click(By.text("Field name"))
        SystemClock.sleep(700)
        shot("custom-field-suggestions", "Custom field names suggested from other items")
        device.pressBack()
        scrollTo(By.text("TAGS"))
        shot("tag-suggestions", "Tags: your most used tags offered as chips")
        scrollTo(By.text("Folder"))
        click(By.text("Folder"))
        waitFor(By.text(java.util.regex.Pattern.compile("(?i)new folder|no folder")))
        shot("folder-picker", "Folder picker: pick or create")
        device.pressBack()
        scroll(Direction.UP)
        scrollTo(By.desc("Generate"))
        click(By.desc("Generate"))
        SystemClock.sleep(1000)
        shot("generator", "Password generator")
        device.pressBack()
        device.pressBack()
        SystemClock.sleep(600)
        if (!exists(By.text("GitHub"))) device.pressBack()
    }

    private fun itemScreens() {
        scrollTo(By.text("GitHub"))
        click(By.text("GitHub"))
        waitFor(By.text("Username"))
        shot("detail-login", "Login view with one-time code")
        click(By.desc("Show all values"))
        SystemClock.sleep(500)
        shot("detail-revealed", "All values shown")
        scroll(Direction.DOWN)
        shot("detail-scrolled", "Scrolled: attachments, fields, history")
        click(By.text("recovery-codes.txt"))
        SystemClock.sleep(1500)
        shot("attachment-text", "Text attachment viewer")
        device.pressBack()
        click(By.text("id-card.png"))
        SystemClock.sleep(1500)
        shot("attachment-image", "Image attachment viewer")
        device.pressBack()
        scroll(Direction.UP)
        click(By.desc("Edit"))
        waitFor(By.text("Save"))
        shot("edit-login", "Editing a login")
        scroll(Direction.DOWN)
        shot("edit-login-options", "Editor: notes, tags, options")
        device.pressBack()
        device.pressBack()
        for ((title, name) in listOf("Platinum Card" to "card", "Home Wi-Fi" to "wifi", "Door codes" to "note", "Home server" to "server", "Passport" to "identity", "Old forum" to "expired")) {
            openFromSearch(title)
            shot("detail-$name", "Item view: $title")
            device.pressBack()
            SystemClock.sleep(500)
        }
        if (exists(By.desc("Clear search"))) click(By.desc("Clear search"))
        hideKeyboard()
    }

    private fun codesScreens() {
        click(By.text("Codes"))
        SystemClock.sleep(1000)
        shot("codes", "Codes tab: one-time codes")
        click(By.desc("Scan a one-time code"))
        SystemClock.sleep(2500)
        shot("qr-scanner", "Scanning a setup QR code")
        device.pressBack()
        SystemClock.sleep(500)
        click(By.text("Vault"))
    }

    private fun settingsScreens() {
        click(By.desc("Settings"))
        waitFor(By.text("Password check"))
        shot("settings", "Settings")
        scroll(Direction.DOWN)
        shot("settings-2", "Settings, further down")
        scroll(Direction.DOWN)
        shot("settings-3", "Settings, bottom")
        scroll(Direction.UP); scroll(Direction.UP)
        click(By.text("Password check"))
        SystemClock.sleep(1000)
        shot("password-check", "Password check: reused, weak, old, expired")
        device.pressBack()
        for ((label, name) in listOf("Folders" to "folders", "Trash" to "trash", "Import & export" to "import-export", "Master password" to "change-master")) {
            if (scrollTo(By.textStartsWith(label))) {
                click(By.textStartsWith(label))
                SystemClock.sleep(1000)
                shot(name, label)
                device.pressBack()
                SystemClock.sleep(500)
            }
        }
        if (scrollTo(By.textStartsWith("Autofill"))) {
            click(By.textStartsWith("Autofill"))
            waitFor(By.text("Offer to save logins"))
            shot("autofill-settings", "Autofill settings")
            scroll(Direction.DOWN)
            shot("autofill-settings-2", "Autofill settings: blocklist, how matching works")
            device.pressBack()
        }
        if (scrollTo(By.textContains("credits"))) {
            click(By.textContains("credits"))
            SystemClock.sleep(800)
            shot("credits", "Open-source credits")
            device.pressBack()
        }
        device.pressBack()
    }

    private fun scanScreens() {
        click(By.desc("New item"))
        waitFor(By.text("Payment Card"))
        click(By.text("Payment Card"))
        waitFor(By.desc("Scan to fill"))
        click(By.desc("Scan to fill"))
        SystemClock.sleep(3000)
        shot("scan-camera", "Scan to fill: camera")
        device.pressBack()
        SystemClock.sleep(500)
        device.pressBack()
        SystemClock.sleep(500)
    }

    private fun lockScreens() {
        click(By.desc("Lock vault"))
        waitFor(By.text("Unlock options"))
        shot("locked", "Locked again")
        device.pressHome()
    }

    private fun autofillScreens() {
        val login = Intent().setComponent(ComponentName("$pkg.test", "$pkg.tour.TourLoginActivity")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        context.startActivity(login)
        waitFor(By.text("Sign in to Tour App"))
        tapLoginField(0)
        device.wait(Until.hasObject(By.textContains("Fill with Tessel Pass")), 10_000)
        shot("autofill-locked", "Autofill while locked: one Fill with Tessel Pass entry")
        if (exists(By.textContains("Fill with Tessel Pass"))) {
            click(By.textContains("Fill with Tessel Pass"))
            waitFor(By.text("Unlock and fill"))
            shot("autofill-unlock-sheet", "Unlock in a sheet over the app")
            typeInto(By.clazz("android.widget.EditText").pkg(pkg), PASSWORD)
            click(By.text("Unlock and fill"))
            waitFor(By.text(java.util.regex.Pattern.compile("(?i)suggested for.*")), 180_000)
            shot("autofill-picker", "Pick a login: suggestions first")
            click(By.text("Tour Login App"))
            SystemClock.sleep(1500)
            shot("autofill-filled", "Filled")
        }
        // Unlocked: direct suggestions plus Fill with Tessel Pass.
        context.startActivity(login)
        waitFor(By.text("Sign in to Tour App"))
        tapLoginField(0)
        device.wait(Until.hasObject(By.textContains("Fill with Tessel Pass")), 10_000)
        shot("autofill-unlocked", "Autofill while unlocked: suggestion and Fill with Tessel Pass")
        if (exists(By.textContains("Fill with Tessel Pass"))) {
            click(By.textContains("Fill with Tessel Pass"))
            // Still locked (the locked step didn't run): unlock in the sheet first.
            if (device.wait(Until.hasObject(By.text("Unlock and fill")), 3_000)) {
                typeInto(By.clazz("android.widget.EditText").pkg(pkg), PASSWORD)
                click(By.text("Unlock and fill"))
            }
            waitFor(By.text(java.util.regex.Pattern.compile("(?i)suggested for.*")))
            shot("autofill-pick-another", "Fill with Tessel Pass while unlocked: same picker")
            device.pressBack()
            SystemClock.sleep(800)
        }
        // A new login: typing and signing in offers to save.
        typeInto(loginFields, "new-user", index = 0, replace = true)
        typeInto(loginFields, "Brand-New-Pass-99", index = 1, replace = true)
        device.pressBack()
        click(By.text(java.util.regex.Pattern.compile("(?i)sign in")))
        SystemClock.sleep(2500)
        shot("autofill-save-prompt", "Android offers to save to Tessel Pass")
        val save = device.findObject(By.textContains("Save").clickable(true)) ?: device.findObject(By.text("Yes"))
        if (save != null) {
            save.click()
            SystemClock.sleep(2500)
            shot("autofill-save-sheet", "Save to Tessel Pass sheet")
            device.pressBack()
        }
    }

    // ---- Helpers -----------------------------------------------------------------------

    /** The vault list's search box (its placeholder isn't exposed, so found by class). */
    private val searchField: BySelector get() = By.clazz("android.widget.EditText").pkg(pkg)

    /** The tour login app's fields (hints, not text, so found by position). */
    private val loginFields: BySelector get() = By.clazz("android.widget.EditText").pkg("$pkg.test")

    private fun tapLoginField(index: Int) {
        waitFor(loginFields)
        device.findObjects(loginFields)[index].click()
    }

    /** Back to the vault list: relaunch and unlock if a previous step wandered off. */
    private fun ensureHome() {
        shell("cmd statusbar collapse")
        if (exists(By.desc("Lock vault")) && exists(By.text("Vault"))) {
            if (!exists(By.desc("New item"))) click(By.text("Vault"))
            return
        }
        launchApp()
        if (device.wait(Until.hasObject(By.text("Unlock options")), 8_000)) {
            typeInto(By.clazz("android.widget.EditText"), PASSWORD, replace = true)
            click(By.text("Unlock"))
        }
        waitFor(By.desc("Lock vault"), 180_000)
        if (!exists(By.desc("New item"))) click(By.text("Vault"))
    }

    private fun launchApp() {
        context.startActivity(context.packageManager.getLaunchIntentForPackage(pkg)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        device.wait(Until.hasObject(By.pkg(pkg).depth(0)), 20_000)
    }

    private fun section(name: String, block: () -> Unit) {
        log.appendLine("## $name")
        if (name !in setOf("Unlock", "Autofill")) runCatching { ensureHome() }
        runCatching(block).onFailure {
            log.appendLine("  ! stopped: ${it.message}")
            Log.w("ScreenTour", "Section $name stopped", it)
            shot("error-${name.lowercase().replace(' ', '-')}", "Where the $name section stopped")
            runCatching { device.dumpWindowHierarchy(File(outDir, "error-${name.lowercase().replace(' ', '-')}.xml")) }
        }
    }

    private fun shot(name: String, description: String) {
        SystemClock.sleep(400)
        step++
        val file = File(outDir, "%02d-%s.png".format(step, name))
        instrumentation.uiAutomation.takeScreenshot()?.let { bitmap -> file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        log.appendLine("${file.name}\t$description")
    }

    private fun waitFor(selector: BySelector, timeout: Long = 15_000): UiObject2 =
        device.wait(Until.findObject(selector), timeout) ?: error("Not found: $selector")

    private fun exists(selector: BySelector) = device.hasObject(selector)

    private fun click(selector: BySelector) {
        waitFor(selector).click()
        SystemClock.sleep(600)
    }

    private fun longPress(selector: BySelector) {
        waitFor(selector).longClick()
        SystemClock.sleep(800)
    }

    private fun typeInto(selector: BySelector, text: String, index: Int = 0, replace: Boolean = false) {
        val target = if (index == 0) waitFor(selector) else {
            waitFor(selector)
            device.findObjects(selector).getOrNull(index) ?: error("No field $index for $selector")
        }
        target.click()
        SystemClock.sleep(300)
        // The focused field in the same app (another window may also have a focused field).
        val field = device.findObject(By.focused(true).pkg(target.applicationPackage)) ?: target
        if (replace) field.clear()
        field.text = text
        SystemClock.sleep(400)
    }

    private fun scroll(direction: Direction) {
        // A swipe over an open keyboard types instead of scrolling.
        hideKeyboard()
        val w = device.displayWidth
        val h = device.displayHeight
        if (direction == Direction.DOWN) device.swipe(w / 2, h * 3 / 4, w / 2, h / 4, 25) else device.swipe(w / 2, h / 4, w / 2, h * 3 / 4, 25)
        SystemClock.sleep(700)
    }

    private fun scrollTo(selector: BySelector): Boolean {
        if (exists(selector)) return true
        repeat(10) { if (exists(selector)) return true; scroll(Direction.UP) }
        repeat(10) {
            if (exists(selector)) return true
            scroll(Direction.DOWN)
        }
        return exists(selector)
    }

    private fun openFromSearch(title: String) {
        ensureHome()
        if (!exists(By.desc("Clear search"))) click(searchField)
        val field = device.findObject(By.focused(true)) ?: waitFor(searchField)
        field.text = title
        SystemClock.sleep(800)
        hideKeyboard()
        click(By.text(title))
        SystemClock.sleep(1200)
    }

    /** Close the keyboard if it's open (a back press without one would leave the screen). */
    private fun hideKeyboard() {
        val out = instrumentation.uiAutomation.executeShellCommand("dumpsys input_method")
        val shown = android.os.ParcelFileDescriptor.AutoCloseInputStream(out).bufferedReader().use { it.readText() }.contains("mInputShown=true")
        if (shown) { device.pressBack(); SystemClock.sleep(500) }
    }

    private fun shell(command: String) {
        instrumentation.uiAutomation.executeShellCommand(command).close()
        SystemClock.sleep(300)
    }

    companion object {
        /** The tour vault's master password (test data only). */
        const val PASSWORD = "Tour-Vault-Fjord-2026"
    }
}
