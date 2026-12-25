package com.liliumapps.tesselpass

import android.app.Application
import dagger.hilt.android.HiltAndroidApp
import com.liliumapps.tesselpass.autofill.PublicSuffixes
import com.liliumapps.tesselpass.data.backup.AutoBackup
import com.liliumapps.tesselpass.security.LockManager
import com.liliumapps.tesselpass.util.AttachmentCache
import javax.inject.Inject

@HiltAndroidApp
class TesselPassApplication : Application() {
    @Inject lateinit var attachments: AttachmentCache

    /** Created at start so it hears every save (Tessel Pass Pro's automatic backups). */
    @Inject lateinit var backups: AutoBackup

    /** Created at start so screen-off locking and cached auto-lock settings work from any entry point. */
    @Inject lateinit var lockManager: LockManager

    override fun onCreate() {
        super.onCreate()
        // Before Android 13: the language chosen in Settings, for services and notifications too.
        com.liliumapps.tesselpass.data.AppLanguages.applyToProcess(this)
        // Decrypted copies left behind if the process died before the vault locked.
        attachments.clear()
        // Remove any legacy ML Kit datatransport SQLite DB from older installs now that its
        // scheduler/transport components are stripped from the manifest.
        runCatching { deleteDatabase("com.google.android.datatransport.events") }
        // Website matching reads the bundled Public Suffix List on first use.
        PublicSuffixes.init(this)
    }
}
