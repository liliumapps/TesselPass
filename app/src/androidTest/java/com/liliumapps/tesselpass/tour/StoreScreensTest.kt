package com.liliumapps.tesselpass.tour

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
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
import java.io.File

/**
 * Google Play screenshots: seeds a vault that looks like a real person's (a made-up US
 * household, every value invented), then saves the screens the store listing uses to
 * `Android/data/com.liliumapps.tesselpass/files/store/`, named for liliumapps/branding's
 * listing. Runs only with `-e store true`; see docs/screen-tour.md. Wipes the vaults it finds,
 * so only on an emulator.
 */
@RunWith(AndroidJUnit4::class)
class StoreScreensTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val device = UiDevice.getInstance(instrumentation)
    private val pkg = context.packageName
    private val outDir = File(context.getExternalFilesDir(null), "store").apply { deleteRecursively(); mkdirs() }

    @Test
    fun storeScreens() {
        assumeTrue("Run with -e store true", InstrumentationRegistry.getArguments().getString("store") == "true")
        seed()
        shell("cmd statusbar collapse")
        // Keep the screen on: Tessel Pass locks when the screen turns off.
        shell("svc power stayon true")
        shell("settings put system screen_off_timeout 1800000")
        launchApp()

        waitFor(By.text("Unlock"))
        shot("unlock")
        typeInto(By.clazz("android.widget.EditText"), PASSWORD)
        click(By.text("Unlock"))
        waitFor(By.text("Google"), 180_000)
        if (exists(By.desc("Show as one list"))) click(By.desc("Show as one list"))
        SystemClock.sleep(1000)
        shot("home")

        click(By.text("Chase").clazz("android.widget.TextView"))
        waitFor(By.text("Username"))
        if (exists(By.desc("Show all values"))) click(By.desc("Show all values"))
        SystemClock.sleep(800)
        shot("login")
        device.pressBack()
        SystemClock.sleep(600)

        click(By.desc("Settings"))
        waitFor(By.text("Password check"))
        click(By.text("Password check"))
        SystemClock.sleep(2500)
        shot("check")
        device.pressBack()
        waitFor(By.text("Password check"))
        scrollTo(By.textStartsWith("Import & export"))
        click(By.textStartsWith("Import & export"))
        SystemClock.sleep(1500)
        shot("keepass")
        device.pressBack()
        // Turn on Side Folder Tabs (still Light theme) for the notebook paper showcase shot.
        runBlocking {
            SettingsRepository(context).setSideFolderRail(true)
        }
        device.pressBack()
        SystemClock.sleep(1500)
        shot("notebook")

        // Only Codes screen in Dark theme.
        runBlocking {
            val settings = SettingsRepository(context)
            settings.setSideFolderRail(false)
            settings.setThemeMode(com.liliumapps.tesselpass.domain.ThemeMode.DARK)
        }
        SystemClock.sleep(600)
        click(By.text("Codes"))
        SystemClock.sleep(1200)
        shot("codes")
    }

    // ---- Data --------------------------------------------------------------------------

    /** The store vault, for [LaunchFilmTest]. */
    fun seedForFilm() = seed()

    private fun seed() = runBlocking {
        val settings = SettingsRepository(context)
        settings.setOnboardingComplete(true)
        settings.setThemeMode(com.liliumapps.tesselpass.domain.ThemeMode.LIGHT)
        settings.setSideFolderRail(false)
        settings.setDebugPro(true)
        val keyStore = VaultKeyStore(context)
        val crypto = VaultCrypto(keyStore, BiometricKeystore(), VaultStorage(context, keyStore, BackupStore(context)))
        val repository = VaultRepository(crypto, ProAccess(settings), CredentialTransfer(context, settings))
        crypto.lock()
        keyStore.readProfiles().forEach { crypto.selectVault(it.id); crypto.wipe() }
        crypto.createVault("Personal", PASSWORD.toCharArray())
        repository.loadIntoMemory()

        val banking = Folder(name = "Banking", colorIndex = 1, sortOrder = 0)
        val family = Folder(name = "Family", colorIndex = 5, sortOrder = 1)
        val travel = Folder(name = "Travel", colorIndex = 4, sortOrder = 2)
        val work = Folder(name = "Work", colorIndex = 2, sortOrder = 3)
        val now = System.currentTimeMillis()
        val day = 86_400_000L
        val email = "jordan.miller@gmail.com"
        fun item(type: ItemType, title: String, fields: Map<String, String>, folder: Folder? = null, fav: Boolean = false, tags: List<String> = emptyList(), notes: String = "", totp: String? = null, age: Long = 30, custom: List<CustomField> = emptyList()) =
            VaultItem(type = type, title = title, fields = fields, folderId = folder?.id, favorite = fav, tags = tags, notes = notes, totpSecret = totp, createdAt = now - age * day, updatedAt = now - age * day, customFields = custom)

        val items = listOf(
            item(ItemType.LOGIN, "Google", mapOf("username" to email, "password" to "Harbor-Maple-Quilt-48", "url" to "https://accounts.google.com"), fav = true, tags = listOf("2fa"), totp = "KRUGS4ZANFZSAYJA"),
            item(ItemType.LOGIN, "Chase", mapOf("username" to "jmiller84", "password" to "Cedar!Lantern!Brook!27", "url" to "https://secure.chase.com"), banking, fav = true, tags = listOf("2fa"), totp = "JBSWY3DPEHPK3PXP", custom = listOf(CustomField("Security question", "City where you met your spouse", secret = false), CustomField("Answer", "Portland", secret = true))),
            item(ItemType.CARD, "Sapphire Preferred", mapOf("cardholder" to "JORDAN A MILLER", "number" to "4147 2096 3815 4821", "brand" to "Visa", "expiry" to "08/29", "cvv" to "319", "pin" to "7264"), banking, fav = true),
            item(ItemType.LOGIN, "Amazon", mapOf("username" to email, "password" to "Pebble-Orchard-Vine-63", "url" to "https://www.amazon.com"), tags = listOf("shopping")),
            item(ItemType.LOGIN, "Apple Account", mapOf("username" to email, "password" to "Summit#Willow#Fern#90", "url" to "https://account.apple.com"), totp = "MFRGGZDFMZTWQ2LK"),
            item(ItemType.LOGIN, "Netflix", mapOf("username" to email, "password" to "MillerFamily2021", "url" to "https://www.netflix.com"), family, tags = listOf("streaming")),
            item(ItemType.LOGIN, "Hulu", mapOf("username" to email, "password" to "MillerFamily2021", "url" to "https://www.hulu.com"), family, tags = listOf("streaming"), age = 700),
            item(ItemType.LOGIN, "Spotify", mapOf("username" to email, "password" to "Velvet-Canyon-Drum-15", "url" to "https://open.spotify.com"), family, tags = listOf("streaming")),
            item(ItemType.LOGIN, "Venmo", mapOf("username" to "jordan-miller-84", "password" to "Copper!Tide!Meadow!52", "url" to "https://venmo.com"), banking, totp = "GEZDGNBVGY3TQOJQ"),
            item(ItemType.LOGIN, "Delta SkyMiles", mapOf("username" to "9215447380", "password" to "Atlas-Harbor-Plume-34", "url" to "https://www.delta.com"), travel, tags = listOf("travel")),
            item(ItemType.LOGIN, "Airbnb", mapOf("username" to email, "password" to "Juniper-Coast-Lamp-71", "url" to "https://www.airbnb.com"), travel, tags = listOf("travel")),
            item(ItemType.LOGIN, "Slack", mapOf("username" to "jordan@northfieldstudio.com", "password" to "Granite-Echo-Sail-26", "url" to "https://northfieldstudio.slack.com"), work, totp = "ONSWG4TFORZWK5DT"),
            item(ItemType.LOGIN, "Microsoft 365", mapOf("username" to "jordan@northfieldstudio.com", "password" to "Birch-Signal-Ridge-83", "url" to "https://login.microsoftonline.com"), work),
            item(ItemType.CARD, "Amex Gold", mapOf("cardholder" to "JORDAN A MILLER", "number" to "3782 822463 10005", "brand" to "American Express", "expiry" to "03/28", "cvv" to "4417"), banking),
            item(ItemType.BANK, "Chase checking", mapOf("bank" to "JPMorgan Chase", "holder" to "Jordan A. Miller", "account" to "483920157", "routing" to "021000021", "pin" to "5813"), banking),
            item(ItemType.IDENTITY, "Passport", mapOf("fullName" to "Jordan Alexander Miller", "email" to email, "phone" to "(503) 555-0148", "passport" to "A12345678", "address" to "1428 SE Alder St, Portland, OR 97214"), family),
            item(ItemType.IDENTITY, "Driver's license", mapOf("fullName" to "Jordan Alexander Miller", "address" to "1428 SE Alder St, Portland, OR 97214"), family, custom = listOf(CustomField("License number", "7349218", secret = false), CustomField("State", "Oregon", secret = false))),
            item(ItemType.WIFI, "Home Wi-Fi", mapOf("ssid" to "Miller-Home-5G", "password" to "porch-lantern-river-62", "security" to "WPA3"), family),
            item(ItemType.NOTE, "Garage & alarm", emptyMap(), family, notes = "Garage keypad: 4071\nAlarm: 8826, then Away"),
        )
        repository.addAll(items, listOf(banking, family, travel, work))
        crypto.flush()
        crypto.lock()
        repository.clear()
    }

    // ---- Helpers -----------------------------------------------------------------------

    private fun launchApp() {
        shell("am start -W -n $pkg/com.liliumapps.tesselpass.MainActivity")
        device.wait(Until.hasObject(By.pkg(pkg).depth(0)), 20_000)
    }

    private fun shot(name: String) {
        SystemClock.sleep(500)
        val file = File(outDir, "$name.png")
        instrumentation.uiAutomation.takeScreenshot()?.let { bitmap -> file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }

    private fun waitFor(selector: BySelector, timeout: Long = 15_000): UiObject2 =
        device.wait(Until.findObject(selector), timeout) ?: error("Not found: $selector")

    private fun exists(selector: BySelector) = device.hasObject(selector)

    private fun click(selector: BySelector) {
        waitFor(selector).click()
        SystemClock.sleep(700)
    }

    private fun typeInto(selector: BySelector, text: String) {
        waitFor(selector).click()
        SystemClock.sleep(300)
        (device.findObject(By.focused(true).pkg(pkg)) ?: waitFor(selector)).text = text
        SystemClock.sleep(400)
    }

    private fun scrollTo(selector: BySelector): Boolean {
        repeat(8) {
            if (exists(selector)) return true
            device.swipe(device.displayWidth / 2, device.displayHeight * 3 / 4, device.displayWidth / 2, device.displayHeight / 4, 25)
            SystemClock.sleep(700)
        }
        return exists(selector)
    }

    private fun shell(command: String) {
        instrumentation.uiAutomation.executeShellCommand(command).close()
        SystemClock.sleep(300)
    }

    companion object {
        /** The store vault's master password (test data only). */
        const val PASSWORD = "Store-Vault-Harbor-2026"
    }
}
