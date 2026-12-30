package com.pixoapp.android
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import android.app.LocaleManager
import java.util.Locale

/**
 * App language support for Android 6+.
 * Android 13+ delegates persistence and system settings integration to LocaleManager.
 * Earlier versions use a private app preference and a localized configuration context.
 */
object PixoLocaleManager {
    private const val PREFS_NAME = "pixo_language"
    private const val KEY_LANGUAGE = "language_tag"
    private const val KEY_INITIAL_CHOICE = "initial_language_choice_completed"
    const val SYSTEM_LANGUAGE = "system"
    const val ARABIC = "ar"
    const val ENGLISH = "en"

    fun currentLanguage(context: Context): String {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val tags = context.getSystemService(LocaleManager::class.java)
                .applicationLocales.toLanguageTags()
            tags.substringBefore(',').ifBlank { SYSTEM_LANGUAGE }
        } else {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_LANGUAGE, SYSTEM_LANGUAGE) ?: SYSTEM_LANGUAGE
        }
    }

    fun hasCompletedInitialLanguageChoice(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_INITIAL_CHOICE, false)

    fun setLanguage(context: Context, languageTag: String) {
        require(languageTag in setOf(SYSTEM_LANGUAGE, ARABIC, ENGLISH)) {
            "Unsupported Pixo language: $languageTag"
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_INITIAL_CHOICE, true)
            .apply()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val locales = if (languageTag == SYSTEM_LANGUAGE) {
                LocaleList.getEmptyLocaleList()
            } else {
                LocaleList.forLanguageTags(languageTag)
            }
            context.getSystemService(LocaleManager::class.java).applicationLocales = locales
        } else {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_LANGUAGE, languageTag)
                .apply()
            applyLegacyLanguage(context.applicationContext, languageTag)
        }
    }

    fun recreateActivityForLegacyLanguage(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            context.findActivity()?.recreate()
        }
    }

    private tailrec fun Context.findActivity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }

    fun wrap(context: Context): Context {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return context
        val languageTag = currentLanguage(context)
        val locale = if (languageTag == SYSTEM_LANGUAGE) {
            Resources.getSystem().configuration.locale
        } else {
            Locale.forLanguageTag(languageTag)
        }
        Locale.setDefault(locale)
        val configuration = Configuration(context.resources.configuration)
        configuration.setLocale(locale)
        configuration.setLayoutDirection(locale)
        return context.createConfigurationContext(configuration)
    }

    private fun applyLegacyLanguage(context: Context, languageTag: String) {
        val locale = if (languageTag == SYSTEM_LANGUAGE) {
            Resources.getSystem().configuration.locale
        } else {
            Locale.forLanguageTag(languageTag)
        }
        Locale.setDefault(locale)
        val configuration = Configuration(context.resources.configuration)
        configuration.setLocale(locale)
        configuration.setLayoutDirection(locale)
        @Suppress("DEPRECATION")
        context.resources.updateConfiguration(configuration, context.resources.displayMetrics)
    }
}
