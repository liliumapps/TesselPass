package com.liliumapps.tesselpass.tour

import android.content.Context
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Launch film footage: drives Tessel Pass at a human pace through the shots the launch video
 * uses, recording one clip per shot with `screenrecord`, and logs every tap and moment
 * (milliseconds from the clip's start) so liliumapps/branding can zoom on taps and trim waits.
 *
 * Uses the store screenshots' made-up household vault. Runs only with `-e film true`, on an
 * emulator (it wipes the vaults it finds); `liliumapps/branding/video/film/capture.sh` runs it.
 * Clips land in `/sdcard/Movies/tessel-film/`, the log in the app's `files/film/film.json`.
 */
@RunWith(AndroidJUnit4::class)
class LaunchFilmTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val device = UiDevice.getInstance(instrumentation)
    private val pkg = context.packageName
    private val logDir = File(context.getExternalFilesDir(null), "film").apply { deleteRecursively(); mkdirs() }

    private val clips = JSONArray()
    private var clip: JSONObject? = null
    private var clipStart = 0L
    private var recorder: ParcelFileDescriptor? = null

    @Test
    fun launchFilm() {
        assumeTrue("Run with -e film true", InstrumentationRegistry.getArguments().getString("film") == "true")
        StoreScreensTest().seedForFilm()
        shell("rm -rf $CLIP_DIR")
        shell("mkdir -p $CLIP_DIR")
        shell("cmd statusbar collapse")
        shell("svc power stayon true")
        shell("settings put system screen_off_timeout 1800000")
        shell("am start -W -n $pkg/com.liliumapps.tesselpass.MainActivity")
        device.wait(Until.hasObject(By.pkg(pkg).depth(0)), 20_000)
        waitFor(By.text("Unlock"))
        SystemClock.sleep(1500)

        try {
            unlock()
            browse()
            find()
            codes()
            generator()
            lock()
        } catch (failure: Throwable) {
            device.dumpWindowHierarchy(File(logDir, "failure-ui.xml"))
            throw failure
        } finally {
            stopClip()
            File(logDir, "film.json").writeText(JSONObject().put("width", device.displayWidth).put("height", device.displayHeight).put("clips", clips).toString(2))
        }
    }

    // ---- Shots -------------------------------------------------------------------------

    /** Type the master password, unlock, land on the vault. */
    private fun unlock() {
        startClip("unlock")
        SystemClock.sleep(900)
        tap(By.clazz("android.widget.EditText"))
        SystemClock.sleep(500)
        typeSlowly(StoreScreensTest.PASSWORD)
        SystemClock.sleep(450)
        tap(By.text("Unlock"))
        mark("unlocking")
        waitFor(By.text("Google"), 180_000)
        mark("unlocked")
        if (exists(By.desc("Show as one list"))) device.findObject(By.desc("Show as one list")).click()
        SystemClock.sleep(1800)
        stopClip()
    }

    /** A smooth scroll down the list and back up. */
    private fun browse() {
        startClip("browse")
        SystemClock.sleep(700)
        val w = device.displayWidth
        val h = device.displayHeight
        mark("scroll")
        swipe(w / 2, h * 3 / 4, w / 2, h * 3 / 8, 520)
        SystemClock.sleep(650)
        swipe(w / 2, h * 3 / 4, w / 2, h * 3 / 8, 520)
        SystemClock.sleep(650)
        swipe(w / 2, h / 3, w / 2, h * 9 / 10, 380)
        swipe(w / 2, h / 3, w / 2, h * 9 / 10, 380)
        SystemClock.sleep(1200)
        stopClip()
    }

    /** Search "cha", open Chase, reveal the values with the live one-time code. */
    private fun find() {
        startClip("find")
        SystemClock.sleep(700)
        tap(By.clazz("android.widget.EditText").pkg(pkg))
        SystemClock.sleep(500)
        typeSlowly("cha")
        SystemClock.sleep(900)
        tap(By.text("Chase").clazz("android.widget.TextView"))
        waitFor(By.text("Username"))
        mark("detail")
        SystemClock.sleep(1200)
        if (exists(By.desc("Show all values"))) tap(By.desc("Show all values"))
        SystemClock.sleep(2600)
        stopClip()
        backFromSearchResult()
    }

    /** The Codes tab with its countdown rings. */
    private fun codes() {
        check(searchIsEmpty()) { "The search from the find shot is still on screen" }
        startClip("codes")
        SystemClock.sleep(700)
        tap(By.text("Codes"))
        SystemClock.sleep(4200)
        stopClip()
        waitFor(By.text("Vault")).click()
        SystemClock.sleep(800)
    }

    /** New item, generate a password, a few more, then a passphrase. */
    private fun generator() {
        startClip("generator")
        SystemClock.sleep(700)
        tap(By.desc("New item"))
        SystemClock.sleep(500)
        tap(By.text("Generate a password"))
        waitFor(By.desc("Generate another"))
        SystemClock.sleep(900)
        repeat(2) {
            tap(By.desc("Generate another"))
            SystemClock.sleep(650)
        }
        tap(By.text("Passphrase"))
        SystemClock.sleep(900)
        tap(By.desc("Generate another"))
        SystemClock.sleep(1300)
        stopClip()
        closeSheet()
    }

    /** Lock the vault. */
    private fun lock() {
        startClip("lock")
        SystemClock.sleep(700)
        tap(By.desc("Lock vault"))
        waitFor(By.text("Unlock"))
        mark("locked")
        SystemClock.sleep(1800)
        stopClip()
    }

    /** From an open item (reached by searching), back to the vault list with the search cleared. */
    private fun backFromSearchResult() {
        device.pressBack()
        val clear = waitFor(By.desc("Clear search")).visibleCenter
        SystemClock.sleep(600)
        device.click(clear.x, clear.y)
        SystemClock.sleep(900)
        hideKeyboard()
        waitFor(By.text("Codes"))
        SystemClock.sleep(500)
    }

    /** From a sheet over the vault list, back to the list. */
    private fun closeSheet() {
        device.pressBack()
        SystemClock.sleep(900)
        hideKeyboard()
        waitFor(By.text("Codes"))
        SystemClock.sleep(500)
    }

    private fun hideKeyboard() {
        if (device.executeShellCommand("dumpsys input_method").contains("mInputShown=true")) {
            device.pressBack()
            SystemClock.sleep(700)
        }
    }

    private fun searchIsEmpty() = device.findObject(By.clazz("android.widget.EditText").pkg(pkg))?.text.isNullOrEmpty()

    private fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int) {
        device.executeShellCommand("input swipe $x1 $y1 $x2 $y2 $durationMs")
    }

    // ---- Recording ---------------------------------------------------------------------

    private fun startClip(name: String) {
        stopClip()
        clip = JSONObject().put("name", name).put("file", "$name.mp4").put("events", JSONArray())
        recorder = instrumentation.uiAutomation.executeShellCommand("screenrecord --bit-rate 24000000 $CLIP_DIR/$name.mp4")
        clipStart = SystemClock.uptimeMillis()
    }

    private fun stopClip() {
        val current = clip ?: return
        current.put("durationMs", SystemClock.uptimeMillis() - clipStart)
        device.executeShellCommand("pkill -INT screenrecord")
        SystemClock.sleep(1500) // let screenrecord finish the file
        recorder?.close()
        recorder = null
        clips.put(current)
        clip = null
    }

    private fun mark(name: String) {
        clip?.getJSONArray("events")?.put(JSONObject().put("t", SystemClock.uptimeMillis() - clipStart).put("type", "mark").put("name", name))
    }

    // ---- Input -------------------------------------------------------------------------

    private fun tap(selector: BySelector) = tapObject(waitFor(selector))

    private fun tapObject(target: UiObject2) {
        val point = target.visibleCenter
        clip?.getJSONArray("events")?.put(JSONObject().put("t", SystemClock.uptimeMillis() - clipStart).put("type", "tap").put("x", point.x).put("y", point.y))
        device.click(point.x, point.y)
        SystemClock.sleep(350)
    }

    /**
     * Types in two-character bursts (`input text` is slow; the edit speeds the typing up), waiting
     * for each burst to land so fast input never arrives out of order. No shell here, so no
     * quoting: letters, digits and hyphens only.
     */
    private fun typeSlowly(text: String) {
        mark("type")
        val field = device.findObject(By.focused(true).pkg(pkg))
        val start = field?.text?.length ?: 0
        var typed = 0
        text.chunked(2).forEach { chunk ->
            device.executeShellCommand("input text $chunk")
            typed += chunk.length
            val deadline = SystemClock.uptimeMillis() + 3000
            while (SystemClock.uptimeMillis() < deadline && (device.findObject(By.focused(true).pkg(pkg))?.text?.length ?: 0) < start + typed) SystemClock.sleep(30)
        }
        mark("typed")
    }

    private fun waitFor(selector: BySelector, timeout: Long = 15_000): UiObject2 =
        device.wait(Until.findObject(selector), timeout) ?: error("Not found: $selector")

    private fun exists(selector: BySelector) = device.hasObject(selector)

    private fun shell(command: String) {
        instrumentation.uiAutomation.executeShellCommand(command).close()
        SystemClock.sleep(300)
    }

    companion object {
        const val CLIP_DIR = "/sdcard/Movies/tessel-film"
    }
}
