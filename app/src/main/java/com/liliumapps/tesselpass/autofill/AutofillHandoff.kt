package com.liliumapps.tesselpass.autofill

import javax.inject.Inject
import javax.inject.Singleton

/**
 * A login Android asked to save, held in memory between [TesselPassAutofillService] and the save
 * screen, so the password never travels in an Intent (which the system keeps and can log).
 */
@Singleton
class AutofillHandoff @Inject constructor() {

    data class PendingSave(
        val username: String,
        val password: String,
        /** The app the login was typed into. */
        val packageName: String,
        /** The website, only when a trusted browser reported it. */
        val webDomain: String?,
    )

    @Volatile private var pending: PendingSave? = null

    fun put(save: PendingSave) { pending = save }

    fun peek(): PendingSave? = pending

    fun clear() { pending = null }
}
