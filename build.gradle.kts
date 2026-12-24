// Top-level build file where you can add configuration options common to all sub-projects/modules.
import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import javax.xml.parsers.DocumentBuilderFactory

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.hilt) apply false
    alias(libs.plugins.ksp) apply false
}

// Every Android app in this repo (Tessel Pass and Tessel Pass Pro) must stay strictly offline.
// This verifies the merged manifest for every build variant and fails the build if any library
// re-introduces a network permission.
val forbiddenNetworkPermissions = setOf(
    "android.permission.INTERNET",
    "android.permission.ACCESS_NETWORK_STATE",
    "android.permission.ACCESS_WIFI_STATE",
    "android.permission.CHANGE_NETWORK_STATE",
    "android.permission.CHANGE_WIFI_STATE",
)

// All Android apps in this repo ship these locales in production.
// `verifyTranslationsRelease` runs on `check`, `assembleRelease`, and `bundleRelease` so
// builds cannot ship with missing, orphaned, or format-mismatched translations.
val requiredTranslationLocales = listOf(
    "values-de",
    "values-es",
    "values-fr",
    "values-in",
    "values-it",
    "values-pl",
    "values-pt-rBR",
    "values-ru",
    "values-tr",
    "values-uk",
    "values-vi",
)
val printfSpecifierRegex = Regex("""%(?:(\d+)\$)?[-#+0,(]*\d*(?:\.\d+)?[bBhHsScCdoxXeEfgGaA]""")

fun extractFormatSpecifiers(text: String): List<String> =
    printfSpecifierRegex.findAll(text).map { it.value }.sorted().toList()

data class ParsedStringsXml(
    val strings: Map<String, String>,
    val plurals: Map<String, Map<String, String>>,
    val stringArrays: Map<String, List<String>>,
)

fun parseStringsXml(file: java.io.File): ParsedStringsXml {
    val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
    val root = doc.documentElement
    val strings = linkedMapOf<String, String>()
    val plurals = linkedMapOf<String, Map<String, String>>()
    val stringArrays = linkedMapOf<String, List<String>>()
    val children = root.childNodes
    for (i in 0 until children.length) {
        val node = children.item(i) as? org.w3c.dom.Element ?: continue
        val name = node.getAttribute("name")
        if (name.isBlank() || node.getAttribute("translatable") == "false") continue
        when (node.tagName) {
            "string" -> strings[name] = node.textContent
            "plurals" -> {
                val items = linkedMapOf<String, String>()
                val itemNodes = node.getElementsByTagName("item")
                for (j in 0 until itemNodes.length) {
                    val item = itemNodes.item(j) as org.w3c.dom.Element
                    items[item.getAttribute("quantity")] = item.textContent
                }
                plurals[name] = items
            }
            "string-array" -> {
                val items = mutableListOf<String>()
                val itemNodes = node.getElementsByTagName("item")
                for (j in 0 until itemNodes.length) {
                    items += itemNodes.item(j).textContent
                }
                stringArrays[name] = items
            }
        }
    }
    return ParsedStringsXml(strings, plurals, stringArrays)
}

subprojects {
    plugins.withId("com.android.application") {
        val verifyTranslationsTask = tasks.register("verifyTranslationsRelease") {
            group = "verification"
            description = "Fails if any required locale has missing, extra, or format-mismatched translations."
            val resDir = layout.projectDirectory.dir("src/main/res")
            inputs.files(fileTree(resDir) { include("values*/strings.xml") })
            val outFile = layout.buildDirectory.file("reports/translations/release.ok")
            outputs.file(outFile)
            doLast {
                val baseFile = resDir.file("values/strings.xml").asFile
                if (!baseFile.isFile) {
                    throw GradleException("Missing base strings.xml at ${baseFile.path}")
                }
                val (baseStrings, basePlurals, baseArrays) = parseStringsXml(baseFile)
                val problems = mutableListOf<String>()
                for (localeDir in requiredTranslationLocales) {
                    val locFile = resDir.file("$localeDir/strings.xml").asFile
                    if (!locFile.isFile) {
                        problems += "$localeDir: missing strings.xml"
                        continue
                    }
                    val (locStrings, locPlurals, locArrays) = parseStringsXml(locFile)
                    val missing = (baseStrings.keys - locStrings.keys) +
                        (basePlurals.keys - locPlurals.keys) +
                        (baseArrays.keys - locArrays.keys)
                    val extra = (locStrings.keys - baseStrings.keys) +
                        (locPlurals.keys - basePlurals.keys) +
                        (locArrays.keys - baseArrays.keys)
                    if (missing.isNotEmpty()) {
                        problems += "$localeDir: missing ${missing.size} key(s): ${missing.sorted().joinToString()}"
                    }
                    if (extra.isNotEmpty()) {
                        problems += "$localeDir: extra ${extra.size} key(s): ${extra.sorted().joinToString()}"
                    }
                    for ((key, baseVal) in baseStrings) {
                        val locVal = locStrings[key] ?: continue
                        val baseSpecs = extractFormatSpecifiers(baseVal)
                        val locSpecs = extractFormatSpecifiers(locVal)
                        if (baseSpecs != locSpecs) {
                            problems += "$localeDir: format mismatch for '$key' (base=$baseSpecs, $localeDir=$locSpecs)"
                        }
                    }
                    for ((key, baseItems) in basePlurals) {
                        val locItems = locPlurals[key] ?: continue
                        val baseSpecs = baseItems.values.map(::extractFormatSpecifiers).distinct()
                        val expectedSpecs = if (baseSpecs.size == 1) baseSpecs.first() else null
                        if (expectedSpecs != null) {
                            for ((qty, locVal) in locItems) {
                                val locSpecs = extractFormatSpecifiers(locVal)
                                // Plural items (e.g. quantity="one") may omit a count placeholder when
                                // written out in words, but must never introduce unknown/mismatched ones.
                                val unexpected = locSpecs.filter { it !in expectedSpecs }
                                if (unexpected.isNotEmpty()) {
                                    problems += "$localeDir: format mismatch for plural '$key[$qty]' (base=$expectedSpecs, $localeDir=$locSpecs)"
                                }
                            }
                        }
                    }
                    for ((key, baseItems) in baseArrays) {
                        val locItems = locArrays[key] ?: continue
                        if (locItems.size != baseItems.size) {
                            problems += "$localeDir: string-array '$key' has ${locItems.size} item(s), expected ${baseItems.size}"
                        } else {
                            for (idx in baseItems.indices) {
                                if (locItems[idx].isBlank()) {
                                    problems += "$localeDir: string-array '$key[$idx]' is blank"
                                }
                                val baseSpecs = extractFormatSpecifiers(baseItems[idx])
                                val locSpecs = extractFormatSpecifiers(locItems[idx])
                                if (baseSpecs != locSpecs) {
                                    problems += "$localeDir: format mismatch for string-array '$key[$idx]' (base=$baseSpecs, $localeDir=$locSpecs)"
                                }
                            }
                        }
                    }
                }
                if (problems.isNotEmpty()) {
                    throw GradleException(
                        "Translation check failed for ${project.path}:\n" +
                            problems.joinToString("\n") { " - $it" }
                    )
                }
                outFile.get().asFile.apply {
                    parentFile.mkdirs()
                    writeText(
                        "OK: ${requiredTranslationLocales.size} locales verified " +
                            "(${baseStrings.size} strings, ${basePlurals.size} plurals, ${baseArrays.size} string-arrays)\n"
                    )
                }
            }
        }
        tasks.matching {
            it.name == "check" || it.name == "assembleRelease" || it.name == "bundleRelease"
        }.configureEach {
            dependsOn(verifyTranslationsTask)
        }

        extensions.configure<ApplicationAndroidComponentsExtension> {
            onVariants { variant ->
                val cap = variant.name.replaceFirstChar { it.uppercaseChar() }
                val mergedManifest = variant.artifacts.get(SingleArtifact.MERGED_MANIFEST)
                val verifyTask = tasks.register("verifyNoNetworkPermissions$cap") {
                    group = "verification"
                    description = "Fails if the merged ${variant.name} manifest declares any network permission."
                    inputs.file(mergedManifest)
                    val outFile = layout.buildDirectory.file("reports/no-network-permissions/${variant.name}.ok")
                    outputs.file(outFile)
                    doLast {
                        val manifestFile = mergedManifest.get().asFile
                        val doc = DocumentBuilderFactory.newInstance().apply {
                            isNamespaceAware = true
                        }.newDocumentBuilder().parse(manifestFile)
                        val found = mutableListOf<String>()
                        for (tag in listOf("uses-permission", "uses-permission-sdk-23")) {
                            val nodes = doc.getElementsByTagName(tag)
                            for (i in 0 until nodes.length) {
                                val name = nodes.item(i).attributes
                                    ?.getNamedItemNS("http://schemas.android.com/apk/res/android", "name")
                                    ?.nodeValue
                                if (name in forbiddenNetworkPermissions) {
                                    found += name!!
                                }
                            }
                        }
                        if (found.isNotEmpty()) {
                            throw GradleException(
                                "Forbidden network permission(s) found in ${project.path} ${variant.name} merged manifest: " +
                                    "${found.distinct().joinToString()}. Strip them with tools:node=\"remove\"."
                            )
                        }
                        outFile.get().asFile.apply {
                            parentFile.mkdirs()
                            writeText("OK: no network permissions in ${manifestFile.name}\n")
                        }
                    }
                }
                tasks.matching {
                    it.name == "check" || it.name == "assemble$cap" || it.name == "bundle$cap"
                }.configureEach {
                    dependsOn(verifyTask)
                }
            }
        }
    }
}
