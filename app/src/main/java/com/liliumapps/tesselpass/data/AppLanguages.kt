package com.liliumapps.tesselpass.data

import android.annotation.SuppressLint
import android.app.LocaleConfig
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import org.xmlpull.v1.XmlPullParser
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The language Tessel Pass shows: the system's (null), or one the person chose in
 * Settings. On Android 13 and later this is Android's own per-app language
 * ([LocaleManager]), the same one Settings > Apps > Tessel Pass > Language sets, and
 * Android updates open screens itself. Before 13 the choice is kept here and
 * applied by [AppLanguages.wrap] to each activity and to the app's resources.
 */
@Singleton
class AppLanguages @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    /** Language tags Tessel Pass is translated into, read from the build's locale config: the default first. */
    val available: List<String> by lazy { readAvailable(context) }

    /** The chosen language tag, or null to follow the system. */
    fun selected(): String? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.getSystemService(LocaleManager::class.java)?.applicationLocales
                ?.takeUnless(LocaleList::isEmpty)?.get(0)?.toLanguageTag()
        } else {
            storedTag(context)
        }

    /**
     * Chooses [tag], or the system's language for null. On Android 13 and
     * later Android recreates Tessel Pass's screens; before that the caller
     * recreates the one on screen ([needsRecreate]).
     */
    fun select(tag: String?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.getSystemService(LocaleManager::class.java)?.applicationLocales =
                tag?.let { LocaleList.forLanguageTags(it) } ?: LocaleList.getEmptyLocaleList()
        } else {
            preferences(context).edit { if (tag == null) remove(KEY) else putString(KEY, tag) }
            applyToProcess(context)
        }
    }

    /** Whether a screen must be recreated by hand to show a new choice (before Android 13). */
    val needsRecreate: Boolean get() = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU

    companion object {
        private const val PREFERENCES = "tesselpass_language"
        private const val KEY = "language_tag"

        /**
         * [base] in the chosen language, for an activity's or the app's
         * `attachBaseContext`; [base] itself on Android 13 and later, where
         * Android applies it, and when the system's language is followed.
         */
        fun wrap(base: Context): Context {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return base
            val locale = storedTag(base)?.let(Locale::forLanguageTag) ?: return base
            Locale.setDefault(locale)
            val configuration = Configuration(base.resources.configuration).apply { setLocales(LocaleList(locale)) }
            return base.createConfigurationContext(configuration)
        }

        /**
         * Before Android 13: puts the chosen language (or the system's) on the
         * process's own resources, which services and notifications read.
         */
        @Suppress("DEPRECATION")
        fun applyToProcess(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return
            val app = context.applicationContext
            val locales = storedTag(app)?.let { LocaleList.forLanguageTags(it) }?.takeUnless(LocaleList::isEmpty)
                ?: android.content.res.Resources.getSystem().configuration.locales
            if (!locales.isEmpty) Locale.setDefault(locales[0])
            val configuration = Configuration(app.resources.configuration).apply { setLocales(locales) }
            app.resources.updateConfiguration(configuration, app.resources.displayMetrics)
        }

        private fun preferences(context: Context) = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

        private fun storedTag(context: Context): String? =
            preferences(context).getString(KEY, null)?.takeIf { it.isNotBlank() }

        private fun readAvailable(context: Context): List<String> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                LocaleConfig(context).supportedLocales?.let { list ->
                    return (0 until list.size()).map { list[it].toLanguageTag() }
                }
            }
            return readLocaleConfigXml(context)
        }

        /**
         * The locale config AGP generates from the app's translations
         * (`generateLocaleConfig`): only the app module knows its id, so it is
         * looked up by name.
         */
        @SuppressLint("DiscouragedApi")
        private fun readLocaleConfigXml(context: Context): List<String> {
            val id = context.resources.getIdentifier("_generated_res_locale_config", "xml", context.packageName)
            if (id == 0) return emptyList()
            val tags = ArrayList<String>()
            context.resources.getXml(id).use { xml ->
                while (xml.next() != XmlPullParser.END_DOCUMENT) {
                    if (xml.eventType == XmlPullParser.START_TAG && xml.name == "locale") {
                        xml.getAttributeValue("http://schemas.android.com/apk/res/android", "name")?.let(tags::add)
                    }
                }
            }
            return tags
        }
    }
}
