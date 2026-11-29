package com.liliumapps.tesselpass

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Guards against user-visible English sneaking into Kotlin UI sources instead of strings.xml,
 * where it cannot be translated or pluralized.
 *
 * Mark an intentional literal (e.g. a brand name or license identifier) with `// l10n-ok: <reason>`.
 */
class HardcodedTextTest {
    private val sources = File("src/main/java/com/liliumapps/tesselpass")

    // Text("Close"), contentDescription = "Back", title = "Settings", label = "Copy", …
    private val hardcodedText = listOf(
        Regex("""\bText\(\s*"([^"]*)""""),
        Regex("""\b(?:contentDescription|title|subtitle|label|placeholder)\s*=\s*"([^"]*)""""),
        Regex("""\b(?:errorMessage|successMessage)\s*=\s*"([^"]*)""""),
    )

    // Animation labels like label = "unlock-step" or label = "seg$i".
    private val allowedAnimationLabel = Regex("""\blabel\s*=\s*"[a-z][A-Za-z0-9_$-]*"""")

    // Strip Kotlin string template expressions (${...} and $ident) before checking for literal words.
    private val templateExpr = Regex("""\$\{[^}]*\}|\$[A-Za-z_][A-Za-z0-9_]*""")
    private val asciiWord = Regex("""[A-Za-z]{2,}""")

    private val handBuiltPlural = Regex("""if \([^)]*== 1L?\) "[^"]*" else "[^"]*s"""")

    // AccentPalette.label in Color.kt is an internal identifier; UI displays labelRes().
    private val excludedFiles = setOf("Color.kt")

    @Test
    fun `UI has no hard-coded English text`() {
        val offenders = findLines(excludedFiles) { line ->
            if ("l10n-ok" in line) return@findLines false
            val code = line.substringBefore("//").trim()
            if (code.startsWith("*") || code.startsWith("/*")) return@findLines false
            if (allowedAnimationLabel.containsMatchIn(code)) return@findLines false
            hardcodedText.any { pattern ->
                pattern.findAll(code).any { match ->
                    val literalWithoutTemplates = templateExpr.replace(match.groupValues[1], "")
                    asciiWord.containsMatchIn(literalWithoutTemplates)
                }
            }
        }
        assertTrue(
            "Move these to strings.xml (or mark intentional literals with `// l10n-ok: reason`):\n" +
                offenders.joinToString("\n"),
            offenders.isEmpty(),
        )
    }

    @Test
    fun `counts use plurals rather than hand-built suffixes`() {
        val offenders = findLines(emptySet()) { line ->
            if ("l10n-ok" in line) return@findLines false
            handBuiltPlural.containsMatchIn(line)
        }
        assertTrue(
            "Use <plurals> instead of hand-built singular/plural branches:\n" +
                offenders.joinToString("\n"),
            offenders.isEmpty(),
        )
    }

    private fun findLines(excluded: Set<String>, offends: (String) -> Boolean): List<String> {
        require(sources.isDirectory) { "sources not found at ${sources.absolutePath}" }
        return sources
            .walkTopDown()
            .filter { it.isFile && it.extension == "kt" && it.name !in excluded }
            .flatMap { file ->
                file.readLines().mapIndexedNotNull { index, line ->
                    if (offends(line)) "${file.name}:${index + 1}: ${line.trim()}" else null
                }
            }
            .toList()
    }
}
