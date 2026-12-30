package com.liliumapps.tesselpass.transfer

import android.content.Context
import android.graphics.Bitmap
import androidx.core.graphics.drawable.toBitmap
import androidx.credentials.providerevents.ProviderEventsManager
import androidx.credentials.providerevents.transfer.ClearExportRequest
import androidx.credentials.providerevents.transfer.CredentialTypes
import androidx.credentials.providerevents.transfer.ExportEntry
import androidx.credentials.providerevents.transfer.ImportCredentialsRequest
import androidx.credentials.providerevents.transfer.RegisterExportRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.liliumapps.tesselpass.data.repository.SettingsRepository
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Android's credential transfer between password managers on the same phone (FIDO CXF, through
 * `androidx.credentials.providerevents`):
 * - **Export**: Tessel Pass registers itself, so another password manager's "Import" lists it.
 *   Picking it opens [CredentialExportActivity], where the user unlocks and confirms.
 * - **Import**: [importFrom] asks Android to let the user pick another password manager; its
 *   answer is CXF JSON for [CxfCodec.import].
 *
 * Android's selector runs in Google Play services, so this needs a phone that has them.
 */
@Singleton
class CredentialTransfer @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: SettingsRepository,
) {
    private val manager by lazy { ProviderEventsManager.create(context) }
    private val secretMutex = Mutex()

    /** The types Tessel Pass can send and take. */
    val types: Set<String> = setOf(
        CredentialTypes.CREDENTIAL_TYPE_BASIC_AUTH,
        CredentialTypes.CREDENTIAL_TYPE_TOTP,
        CredentialTypes.CREDENTIAL_TYPE_NOTE,
        CredentialTypes.CREDENTIAL_TYPE_WIFI,
        CredentialTypes.CREDENTIAL_TYPE_CREDIT_CARD,
        CredentialTypes.CREDENTIAL_TYPE_SSH_KEY,
        CredentialTypes.CREDENTIAL_TYPE_CUSTOM_FIELDS,
        CredentialTypes.CREDENTIAL_TYPE_PUBLIC_KEY,
    )

    /**
     * Offer the vault for export (or withdraw the offer when the setting is off). The entry's id
     * is a random secret that every export request must echo back.
     */
    suspend fun refreshExport(vaultName: String) {
        if (!settings.settings.first().transferExportEnabled) {
            clearExport()
            return
        }
        runCatching {
            val entry = ExportEntry(
                id = exportSecret(),
                accountDisplayName = vaultName,
                userDisplayName = "Tessel Pass",
                icon = appIcon(),
                supportedCredentialTypes = types,
            )
            manager.registerExport(RegisterExportRequest.create(context, listOf(entry)))
        }
    }

    suspend fun clearExport() {
        runCatching { manager.clearExport(ClearExportRequest()) }
        secretMutex.withLock { settings.setTransferExportId("") }
    }

    /** Whether [credId] from an export request is the secret Tessel Pass registered. */
    suspend fun isOurExport(credId: String?): Boolean {
        val current = settings.settings.first()
        if (!current.transferExportEnabled) return false
        val secret = current.transferExportId
        return !credId.isNullOrEmpty() && secret.isNotEmpty() && java.security.MessageDigest.isEqual(credId.toByteArray(), secret.toByteArray())
    }

    /** Let the user pick a password manager to import from; returns its CXF JSON and name. */
    suspend fun importFrom(activityContext: Context): Pair<String, String> {
        val response = manager.importCredentials(activityContext, ImportCredentialsRequest(types, emptySet()))
        val pkg = response.callingAppInfo.packageName
        val label = runCatching { context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
        return response.response.responseJson to label
    }

    private suspend fun exportSecret(): String = secretMutex.withLock {
        val existing = settings.settings.first().transferExportId
        if (existing.isNotEmpty()) return@withLock existing
        val fresh = ByteArray(32).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
        settings.setTransferExportId(fresh)
        fresh
    }

    private fun appIcon(): Bitmap = context.packageManager.getApplicationIcon(context.packageName).toBitmap(96, 96)

    companion object {
        /** Android's credential selector, the only app allowed to start an export. */
        const val SELECTOR_PACKAGE = "com.google.android.gms"
    }
}
