import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

/** What sets the debug-key builds' package apart from the Play one. */
val DEVKEY_SUFFIX = ".debug"

/** Signing certificate SHA-256 of the official com.liliumapps.tesselpass.pro unlocker (SECURITY.md). */
val OFFICIAL_PRO_SIGNING_CERT_SHA256 = "8f06daf2ac4d8b4ae699b748673bf34d09c691c1695949522165c5aa0a8918ff"

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.isFile) f.inputStream().use(::load)
}
val proSigningCertSha256: String = sequenceOf(
    providers.gradleProperty("proSigningCertSha256").orNull,
    System.getenv("TESSEL_PRO_SIGNING_CERT_SHA256"),
    localProps.getProperty("pro.signing.cert.sha256"),
    OFFICIAL_PRO_SIGNING_CERT_SHA256,
).mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }.first()

fun signingProp(envName: String, propName: String): String? =
    (System.getenv(envName) ?: localProps.getProperty(propName))?.trim()?.takeIf { it.isNotEmpty() }

val releaseStoreFile = signingProp("TESSEL_UPLOAD_STORE_FILE", "release.store.file")?.let { rootProject.file(it) }
val releaseStorePassword = signingProp("TESSEL_UPLOAD_STORE_PASSWORD", "release.store.password")
val releaseKeyAlias = signingProp("TESSEL_UPLOAD_KEY_ALIAS", "release.key.alias")
val releaseKeyPassword = signingProp("TESSEL_UPLOAD_KEY_PASSWORD", "release.key.password")
val hasReleaseSigning = releaseStoreFile != null &&
    releaseStoreFile.isFile &&
    releaseStorePassword != null &&
    releaseKeyAlias != null &&
    releaseKeyPassword != null

android {
    namespace = "com.liliumapps.tesselpass"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.liliumapps.tesselpass"
        minSdk = 30
        targetSdk = 36
        versionCode = 5
        versionName = "2.1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Early access: shows an "Early access" badge and note in the app. To end it, set this to
        // false and drop "Beta" from app_name in src/main/res/values/strings.xml.
        buildConfigField("Boolean", "EARLY_ACCESS", "true")
        buildConfigField("String", "PRO_SIGNING_CERT_SHA256", "\"${proSigningCertSha256.replace("\"", "\\\"")}\"")
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        // Builds signed with the debug key are a separate app, "Tessel Pass Debug" with its own
        // icon (src/devkey), so it installs next to the Play version and never touches its vaults.
        debug {
            // en-XA / ar-XB pseudo-locales, to spot clipped text and RTL issues.
            isPseudoLocalesEnabled = true
            applicationIdSuffix = DEVKEY_SUFFIX
            // Debug-key builds are the Dev channel: Tessel Pass Pro is on (see ProAccess).
            buildConfigField("Boolean", "DEV_CHANNEL", "true")
        }
        release {
            buildConfigField("Boolean", "DEV_CHANNEL", "false")
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        // Release code (R8, not debuggable) signed with the debug key, so it installs over a
        // debug build for on-device performance checks.
        create("profile") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
            applicationIdSuffix = DEVKEY_SUFFIX
            buildConfigField("Boolean", "DEV_CHANNEL", "true")
        }
        // Like profile but without R8, for quick on-device comparisons.
        create("bench") {
            initWith(getByName("release"))
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
            applicationIdSuffix = DEVKEY_SUFFIX
            buildConfigField("Boolean", "DEV_CHANNEL", "true")
        }
    }

    sourceSets {
        listOf("debug", "profile", "bench").forEach { getByName(it).res.srcDir("src/devkey/res") }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    // Lists the app's languages (res/resources.properties names the default) so
    // Android 13+ offers Tessel Pass in Settings > Apps > Language.
    androidResources {
        generateLocaleConfig = true
    }
    // Every language ships in the base APK, so Settings > Language works offline for any of them.
    bundle {
        language {
            enableSplit = false
        }
    }
    lint {
        checkReleaseBuilds = true
        abortOnError = true
        fatal += setOf("MissingTranslation", "ExtraTranslation", "StringFormatInvalid", "StringFormatMatches")
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    // KeePass (KDBX 4) vault format
    implementation(libs.kotpass)

    // Password strength
    implementation(libs.zxcvbn)

    // Scanning cards and documents, fully on device
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.view)
    implementation(libs.mlkit.text)
    implementation(libs.zxing.core)
    implementation(libs.androidx.autofill)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.providerevents)
    implementation(libs.androidx.credentials.providerevents.play.services)

    // Hilt
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.hilt.navigation)

    // Core Android
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)

    // Coroutines
    implementation(libs.coroutines.android)

    // DataStore (pre-unlock config)
    implementation(libs.datastore.preferences)
    implementation(libs.okio)

    // Compose
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    implementation(libs.compose.animation)
    implementation(libs.compose.activity)
    implementation(libs.compose.lifecycle)
    implementation(libs.compose.viewmodel)
    implementation(libs.compose.navigation)
    implementation(libs.compose.foundation)
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)

    // Biometric
    implementation(libs.biometric)

    // Testing
    testImplementation(libs.junit)
    // Real org.json for JVM tests of the credential-exchange codec (android.jar has only stubs).
    testImplementation(libs.org.json)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.uiautomator)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
}

// ---- Sample vault for manual testing ------------------------------------------------
// ./gradlew :app:generateSampleVault        writes build/sample-vault/Sample.kdbx (100 made-up items)
// ./gradlew :app:pushSampleVault            also copies it to the phone's Download folder over adb
// Options: -PsampleVaultPassword=… (default asdfghjkl@123), -PsampleVaultCount=…, -PsampleVaultSeed=…
// The generator is SampleVaultGenerator in the unit tests, so it uses the app's own KDBX code.
val sampleVaultFile = layout.buildDirectory.file("sample-vault/Sample.kdbx")
val wantsSampleVault = gradle.startParameter.taskNames.any { it.endsWith("generateSampleVault") || it.endsWith("pushSampleVault") }
if (wantsSampleVault) {
    tasks.withType<Test>().configureEach {
        filter { includeTestsMatching("com.liliumapps.tesselpass.SampleVaultGenerator") }
        systemProperty("sampleVault.out", sampleVaultFile.get().asFile.absolutePath)
        systemProperty("sampleVault.password", providers.gradleProperty("sampleVaultPassword").getOrElse("asdfghjkl@123"))
        providers.gradleProperty("sampleVaultCount").orNull?.let { systemProperty("sampleVault.count", it) }
        providers.gradleProperty("sampleVaultSeed").orNull?.let { systemProperty("sampleVault.seed", it) }
        testLogging { showStandardStreams = true }
        outputs.upToDateWhen { false }
    }
}
tasks.register("generateSampleVault") {
    group = "tessel pass"
    description = "Writes a sample KDBX vault of made-up items to build/sample-vault/Sample.kdbx."
    dependsOn("testDebugUnitTest")
}
tasks.register<Exec>("pushSampleVault") {
    group = "tessel pass"
    description = "Generates the sample vault and copies it to /sdcard/Download on the adb device (ANDROID_SERIAL picks one)."
    dependsOn("generateSampleVault")
    commandLine("adb", "push", sampleVaultFile.get().asFile.absolutePath, "/sdcard/Download/Sample.kdbx")
}
