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

subprojects {
    plugins.withId("com.android.application") {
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
