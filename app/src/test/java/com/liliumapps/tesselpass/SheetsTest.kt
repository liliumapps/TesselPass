package com.liliumapps.tesselpass

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** Every bottom sheet is built on QpModalSheet, so none flickers when its content is flung to the end. */
class SheetsTest {
    @Test
    fun everySheetIsAQpModalSheet() {
        val sources = File("src/main/java").walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        check(sources.isNotEmpty()) { "Run from the app module" }
        val offenders = sources
            .filter { it.name != "Sheets.kt" && it.readText().contains("ModalBottomSheet(") }
            .map { it.path }
        assertEquals("Use QpModalSheet (ui/design/Sheets.kt) instead of ModalBottomSheet", emptyList<String>(), offenders)
    }
}
