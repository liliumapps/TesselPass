import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.isFile) f.inputStream().use(::load)
}

fun signingProp(proEnv: String, proProp: String, fallbackEnv: String, fallbackProp: String): String? =
    (System.getenv(proEnv)
        ?: localProps.getProperty(proProp)
        ?: System.getenv(fallbackEnv)
        ?: localProps.getProperty(fallbackProp))
        ?.trim()?.takeIf { it.isNotEmpty() }

val releaseStoreFile = signingProp(
    "TESSEL_PRO_UPLOAD_STORE_FILE", "pro.release.store.file",
    "TESSEL_UPLOAD_STORE_FILE", "release.store.file",
)?.let { rootProject.file(it) }
val releaseStorePassword = signingProp(
    "TESSEL_PRO_UPLOAD_STORE_PASSWORD", "pro.release.store.password",
    "TESSEL_UPLOAD_STORE_PASSWORD", "release.store.password",
)
val releaseKeyAlias = signingProp(
    "TESSEL_PRO_UPLOAD_KEY_ALIAS", "pro.release.key.alias",
    "TESSEL_UPLOAD_KEY_ALIAS", "release.key.alias",
)
val releaseKeyPassword = signingProp(
    "TESSEL_PRO_UPLOAD_KEY_PASSWORD", "pro.release.key.password",
    "TESSEL_UPLOAD_KEY_PASSWORD", "release.key.password",
)
val hasReleaseSigning = releaseStoreFile != null &&
    releaseStoreFile.isFile &&
    releaseStorePassword != null &&
    releaseKeyAlias != null &&
    releaseKeyPassword != null

android {
    namespace = "com.liliumapps.tesselpass.pro"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.liliumapps.tesselpass.pro"
        minSdk = 30
        targetSdk = 36
        versionCode = 2
        versionName = "1.1.0"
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
        debug {
            applicationIdSuffix = ".debug"
            buildConfigField("String", "MAIN_APP_PACKAGE", "\"com.liliumapps.tesselpass.debug\"")
        }
        release {
            buildConfigField("String", "MAIN_APP_PACKAGE", "\"com.liliumapps.tesselpass\"")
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
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        buildConfig = true
    }
    // Lists the app's languages (res/resources.properties names the default) so
    // Android 13+ offers Tessel Pass Pro in Settings > Apps > Language.
    androidResources {
        generateLocaleConfig = true
    }
    // Every language ships in the base APK, so language switching works offline.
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
}

// Intentionally zero runtime dependencies: keeps the unlocker tiny and guarantees no library
// can ever pull in network permissions or tracking SDKs.
dependencies {
}
