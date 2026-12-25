# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Uncomment this to preserve the line number information for
# debugging stack traces.
#-keepattributes SourceFile,LineNumberTable

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile
# kotpass: Tessel Pass builds Credentials from stored key hashes through the private
# constructor (see Kdbx.credentials), so keep it under its original signature.
-keep class app.keemobile.kotpass.database.Credentials {
    private <init>(app.keemobile.kotpass.cryptography.EncryptedValue, app.keemobile.kotpass.cryptography.EncryptedValue);
}

# kotpass: a vault protected by a YubiKey keeps its KDF seed between saves, so Tessel Pass calls
# kotpass's private encodeAsBinary (encode without regenerating seeds) by reflection; see
# KotpassInternals.encodeAsIs. Keep the file facade, method, and parameter types under their
# original names and signatures under R8 Full Mode.
-keep class app.keemobile.kotpass.xml.XmlContentParser
-keep class app.keemobile.kotpass.cryptography.format.KdfProvider
-keep class app.keemobile.kotpass.database.EncoderKt {
    private static app.keemobile.kotpass.database.KeePassDatabase encodeAsBinary(app.keemobile.kotpass.database.KeePassDatabase, java.io.OutputStream, app.keemobile.kotpass.xml.XmlContentParser, java.util.List, app.keemobile.kotpass.cryptography.format.KdfProvider);
}

# androidx.credentials.providerevents:providerevents-play-services:1.0.0-beta01 omits consumer
# keep rules; these classes are instantiated reflectively by ProviderFactory and the manifest.
-if class androidx.credentials.providerevents.service.CredentialProviderEventsService
-keep class androidx.credentials.providerevents.playservices.CredentialEventsProviderPlayServices { *; }
-if class androidx.credentials.providerevents.ProviderEventsManager
-keep class androidx.credentials.providerevents.playservices.ProviderEventsApiProviderPlayServices { *; }
-keep class androidx.credentials.providerevents.playservices.ImportExportFileProvider { *; }
