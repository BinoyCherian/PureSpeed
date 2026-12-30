package com.binoycherian.purespeed

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/** The languages the app is translated into, as listed in locales_config.xml. */
internal val APP_LANGUAGES = listOf("en", "fr", "es", "de", "it", "nl", "pt", "pl", "ro", "uk", "zh", "ja", "hi", "ml", "ta")

/** A language's name in that language, so that it can be found whatever the screen shows now. */
internal fun languageName(tag: String): String {
    val locale = Locale.forLanguageTag(tag)
    return locale.getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) }
}

/**
 * The language chosen inside the app. Android 13 and newer keep it themselves, and show the
 * same choice in the phone's settings. Older versions need it saved and applied by the app.
 */
internal object AppLanguage {
    private const val PREFS = "purespeed_language"
    private const val KEY = "tag"

    /** Null means the phone's language. */
    fun current(context: Context): String? =
        if (Build.VERSION.SDK_INT >= 33) {
            val chosen = context.getSystemService(LocaleManager::class.java).applicationLocales
            if (chosen.isEmpty) null else chosen[0].language
        } else context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)

    fun choose(activity: Activity, tag: String?) {
        if (tag == current(activity)) return
        if (Build.VERSION.SDK_INT >= 33) {
            // Android restarts the screen by itself.
            activity.getSystemService(LocaleManager::class.java).applicationLocales =
                if (tag == null) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag)
        } else {
            activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, tag).apply()
            activity.recreate()
        }
    }

    /** A context whose texts, dates and numbers use the chosen language. */
    fun wrap(context: Context): Context {
        if (Build.VERSION.SDK_INT >= 33) return context
        val tag = current(context)
        val locales = if (tag == null) Resources.getSystem().configuration.locales
            else LocaleList.forLanguageTags(tag)
        LocaleList.setDefault(locales)
        if (tag == null) return context
        val configuration = Configuration(context.resources.configuration)
        configuration.setLocales(locales)
        return context.createConfigurationContext(configuration)
    }
}

/** The screen that a context belongs to, through any wrappers. */
internal fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
