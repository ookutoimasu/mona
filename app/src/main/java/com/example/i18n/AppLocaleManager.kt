package com.example.i18n

import android.content.Context
import android.content.ContextWrapper
import android.content.res.AssetManager
import android.content.res.Configuration
import android.content.res.Resources
import android.os.LocaleList
import java.util.Locale

data class AppLanguageOption(
    val tag: String,
    val nativeName: String,
)

/**
 * ContextWrapper that preserves the real Activity as [getBaseContext] (so casts,
 * ActivityResultRegistry, and Window lookups keep working) while serving resources
 * and assets from a configuration-wrapped localized [Context].
 */
class LocalizedActivityContextWrapper(
    base: Context,
    private val localizedContext: Context,
) : ContextWrapper(base) {
    override fun getResources(): Resources = localizedContext.resources
    override fun getAssets(): AssetManager = localizedContext.assets
}

/**
 * Manages Mona's 10-language localization (System default + 10 explicit languages)
 * with instant in-app switching via Compose [LocalContext]/[LocalConfiguration]
 * (zero Activity restart, zero LocaleManager flicker) plus cold-start support in
 * `MainActivity.attachBaseContext` across Android 7–16.
 */
object AppLocaleManager {
    const val SYSTEM_DEFAULT_TAG = ""
    private const val PREFS_NAME = "mona_locale_prefs"
    private const val KEY_LANGUAGE_TAG = "app_language_tag"

    val SUPPORTED_LANGUAGES: List<AppLanguageOption> = listOf(
        AppLanguageOption(tag = "en", nativeName = "English"),
        AppLanguageOption(tag = "ru", nativeName = "Русский"),
        AppLanguageOption(tag = "es", nativeName = "Español"),
        AppLanguageOption(tag = "de", nativeName = "Deutsch"),
        AppLanguageOption(tag = "fr", nativeName = "Français"),
        AppLanguageOption(tag = "pt", nativeName = "Português"),
        AppLanguageOption(tag = "zh-CN", nativeName = "简体中文"),
        AppLanguageOption(tag = "ja", nativeName = "日本語"),
        AppLanguageOption(tag = "ko", nativeName = "한국어"),
        AppLanguageOption(tag = "hi", nativeName = "हिन्दी"),
    )

    private val SUPPORTED_TAGS: Set<String> = SUPPORTED_LANGUAGES.map { it.tag }.toSet()

    fun normalizeSupportedTag(rawTag: String?): String? {
        val cleaned = rawTag?.trim()?.replace('_', '-').orEmpty()
        if (cleaned.isEmpty()) return null
        val lower = cleaned.lowercase(Locale.ROOT)
        if (lower == "zh" || lower.startsWith("zh-")) {
            return "zh-CN"
        }
        val primary = lower.substringBefore('-')
        return SUPPORTED_TAGS.firstOrNull { it.equals(lower, ignoreCase = true) }
            ?: SUPPORTED_TAGS.firstOrNull { it.equals(primary, ignoreCase = true) }
    }

    fun resolveEffectiveTag(
        storedTag: String,
        systemLocales: List<Locale>,
    ): String {
        normalizeSupportedTag(storedTag)?.let { return it }
        for (locale in systemLocales) {
            val match = normalizeSupportedTag(locale.toLanguageTag())
                ?: normalizeSupportedTag(locale.language)
            if (match != null) return match
        }
        return "en"
    }

    fun nativeNameForTag(tag: String): String? =
        SUPPORTED_LANGUAGES.firstOrNull { it.tag.equals(tag, ignoreCase = true) }?.nativeName

    fun localeForTag(tag: String): Locale {
        val normalized = normalizeSupportedTag(tag) ?: "en"
        return if (normalized == "zh-CN") {
            Locale.SIMPLIFIED_CHINESE
        } else {
            Locale.forLanguageTag(normalized)
        }
    }

    fun getSavedTagSync(context: Context): String {
        val appCtx = context.applicationContext ?: context
        val raw = appCtx
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LANGUAGE_TAG, SYSTEM_DEFAULT_TAG)
            .orEmpty()
        return normalizeSupportedTag(raw) ?: SYSTEM_DEFAULT_TAG
    }

    fun saveTagSync(context: Context, tag: String): String {
        val normalized = if (tag.isBlank()) SYSTEM_DEFAULT_TAG else (normalizeSupportedTag(tag) ?: SYSTEM_DEFAULT_TAG)
        val appCtx = context.applicationContext ?: context
        appCtx
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LANGUAGE_TAG, normalized)
            .commit()
        return normalized
    }

    /**
     * Persists the chosen language tag synchronously. Never triggers an Activity restart
     * or `LocaleManager` recreation — Compose updates instantaneously via `activeLanguageTag`.
     */
    fun applyLocale(context: Context, tag: String): Boolean {
        saveTagSync(context, tag)
        return false
    }

    private fun readOsSystemLocales(fallbackContext: Context): List<Locale> {
        val list = runCatching { Resources.getSystem().configuration.locales }.getOrNull()
            ?: fallbackContext.resources.configuration.locales
        return buildList {
            for (i in 0 until list.size()) {
                add(list[i])
            }
        }
    }

    /**
     * Resolves the real Android OS system language's native display name (unaffected by
     * Mona's in-app locale override) for the Language Picker's "System default" subtitle.
     */
    fun resolveOsSystemNativeName(fallbackContext: Context): String {
        val effective = resolveEffectiveTag(SYSTEM_DEFAULT_TAG, readOsSystemLocales(fallbackContext))
        return nativeNameForTag(effective) ?: "English"
    }

    /**
     * Builds an updated [Configuration] and a [LocalizedActivityContextWrapper] preserving
     * the Activity base context while applying [languageTag] (`""` = OS System default).
     */
    fun buildLocalizedActivityContext(
        base: Context,
        baseConfig: Configuration,
        languageTag: String,
    ): Pair<Configuration, Context> {
        val effectiveTag = resolveEffectiveTag(languageTag, readOsSystemLocales(base))
        val targetLocale = localeForTag(effectiveTag)
        Locale.setDefault(targetLocale)
        val config = Configuration(baseConfig)
        config.setLocale(targetLocale)
        config.setLocales(LocaleList(targetLocale))
        val localized = base.createConfigurationContext(config)
        return config to LocalizedActivityContextWrapper(base, localized)
    }

    /**
     * Wraps the base context in `MainActivity.attachBaseContext` on all Android versions (7–16)
     * so cold-start immediately resolves the saved language without waiting for DataStore.
     */
    fun wrapBaseContext(base: Context): Context {
        val saved = base
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LANGUAGE_TAG, SYSTEM_DEFAULT_TAG)
            .orEmpty()
        val normalized = normalizeSupportedTag(saved) ?: return base
        val targetLocale = localeForTag(normalized)
        Locale.setDefault(targetLocale)
        val config = Configuration(base.resources.configuration)
        config.setLocale(targetLocale)
        config.setLocales(LocaleList(targetLocale))
        return base.createConfigurationContext(config)
    }

    /**
     * Returns a Context configured with Mona's active language so ViewModel toasts and Share messages
     * always resolve strings in the selected language across all Android versions.
     */
    fun localizedContext(context: Context): Context {
        val saved = getSavedTagSync(context)
        val effectiveTag = resolveEffectiveTag(saved, readOsSystemLocales(context))
        val targetLocale = localeForTag(effectiveTag)
        val config = Configuration(context.resources.configuration)
        config.setLocale(targetLocale)
        config.setLocales(LocaleList(targetLocale))
        return context.createConfigurationContext(config)
    }
}
