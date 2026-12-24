package com.liliumapps.tesselpass.data.backup

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

private val Context.backupStore by preferencesDataStore(
    name = "tesselpass_backups",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/** Why the last automatic backup didn't happen. */
enum class BackupFailure {
    /** The folder is gone or Tessel Pass lost access to it. */
    FOLDER_UNAVAILABLE,

    /** The copy couldn't be written (full, offline provider, or it read back different). */
    WRITE_FAILED,

    /** The vault file itself couldn't be read. */
    VAULT_UNREADABLE,
}

/** One vault's automatic backups. Kept when Pro ends, so they resume if it comes back. */
data class BackupConfig(
    /** The chosen folder (an ACTION_OPEN_DOCUMENT_TREE grant); null when backups are off. */
    val folderUri: String? = null,
    val folderName: String? = null,
    val keep: Int = BackupRules.DEFAULT_KEEP,
    val lastBackupAt: Long? = null,
    val lastAttemptAt: Long? = null,
    val lastFailure: BackupFailure? = null,
    /** Backups this feature wrote for this vault, oldest first; only these are ever rotated. */
    val files: List<String> = emptyList(),
) {
    val enabled: Boolean get() = folderUri != null

    internal fun toJson(): String = JSONObject().apply {
        folderUri?.let { put("folderUri", it) }
        folderName?.let { put("folderName", it) }
        put("keep", keep)
        lastBackupAt?.let { put("lastBackupAt", it) }
        lastAttemptAt?.let { put("lastAttemptAt", it) }
        lastFailure?.let { put("lastFailure", it.name) }
        put("files", JSONArray(files))
    }.toString()

    internal companion object {
        private fun JSONObject.optNonBlank(key: String): String? =
            if (isNull(key)) null else optString(key).ifEmpty { null }

        fun fromJson(raw: String): BackupConfig = runCatching {
            val o = JSONObject(raw)
            val files = o.optJSONArray("files")
            BackupConfig(
                folderUri = o.optNonBlank("folderUri"),
                folderName = o.optNonBlank("folderName"),
                keep = o.optInt("keep", BackupRules.DEFAULT_KEEP),
                lastBackupAt = o.optLong("lastBackupAt", 0L).takeIf { it > 0 },
                lastAttemptAt = o.optLong("lastAttemptAt", 0L).takeIf { it > 0 },
                lastFailure = o.optNonBlank("lastFailure")?.let { name -> BackupFailure.entries.firstOrNull { it.name == name } },
                files = (0 until (files?.length() ?: 0)).map { files!!.getString(it) },
            )
        }.getOrDefault(BackupConfig())
    }
}

/**
 * Device-local backup settings per vault, beside the vault list. Holds folder grants and file
 * names only; nothing from inside a vault.
 */
@Singleton
class BackupStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private fun key(vaultId: String) = stringPreferencesKey("backup_$vaultId")

    private fun Preferences.configs(): Map<String, BackupConfig> =
        asMap().entries
            .filter { it.key.name.startsWith("backup_") }
            .associate { (k, v) -> k.name.removePrefix("backup_") to BackupConfig.fromJson(v as? String ?: "") }

    val all: Flow<Map<String, BackupConfig>> = context.backupStore.data.map { it.configs() }

    suspend fun read(vaultId: String): BackupConfig = all.first()[vaultId] ?: BackupConfig()

    suspend fun update(vaultId: String, transform: (BackupConfig) -> BackupConfig) {
        context.backupStore.edit { prefs ->
            val current = prefs[key(vaultId)]?.let(BackupConfig::fromJson) ?: BackupConfig()
            prefs[key(vaultId)] = transform(current).toJson()
        }
    }

    suspend fun remove(vaultId: String) {
        context.backupStore.edit { prefs ->
            prefs.remove(key(vaultId))
        }
    }
}
