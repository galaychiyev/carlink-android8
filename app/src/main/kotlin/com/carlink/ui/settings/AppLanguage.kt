package com.carlink.ui.settings

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import androidx.annotation.StringRes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * In-app UI language (English / Türkçe / Azərbaycan).
 *
 * The choice is stored in SharedPreferences and applied without restarting the activity:
 * the Compose root provides a [LocalizedContext] for the current language, and non-Compose
 * code (status texts in CarlinkManager) resolves strings through [getString].
 */
enum class AppLanguage(
    val tag: String,
    val nativeName: String,
) {
    ENGLISH("en", "English"),
    TURKISH("tr", "Türkçe"),
    AZERBAIJANI("az", "Azərbaycan"),
    ;

    val locale: Locale get() = Locale.forLanguageTag(tag)

    companion object {
        val DEFAULT = ENGLISH

        fun fromTag(tag: String?): AppLanguage = entries.firstOrNull { it.tag == tag } ?: DEFAULT
    }
}

object LanguagePreference {
    private const val PREFS_NAME = "carlink_language"
    private const val KEY_LANGUAGE = "language"

    private val state = MutableStateFlow(AppLanguage.DEFAULT)
    private val resourcesCache = HashMap<AppLanguage, Resources>()

    @Volatile private var loaded = false

    /** Current language as a flow (loads the saved choice on first call). */
    fun flow(context: Context): StateFlow<AppLanguage> {
        current(context)
        return state.asStateFlow()
    }

    fun current(context: Context): AppLanguage {
        if (!loaded) {
            synchronized(this) {
                if (!loaded) {
                    val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    state.value = AppLanguage.fromTag(prefs.getString(KEY_LANGUAGE, null))
                    loaded = true
                }
            }
        }
        return state.value
    }

    fun set(
        context: Context,
        language: AppLanguage,
    ) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LANGUAGE, language.tag)
            .apply()
        loaded = true
        state.value = language
    }

    /** Resources of [base] with the locale replaced by [language]. Cached per language. */
    @Synchronized
    fun resources(
        base: Context,
        language: AppLanguage,
    ): Resources =
        resourcesCache.getOrPut(language) {
            val config = Configuration(base.resources.configuration)
            config.setLocale(language.locale)
            config.setLayoutDirection(language.locale)
            base.applicationContext.createConfigurationContext(config).resources
        }

    /** Localized string for non-Compose code. */
    fun getString(
        context: Context,
        @StringRes id: Int,
        vararg args: Any,
    ): String {
        val res = resources(context, current(context))
        return if (args.isEmpty()) res.getString(id) else res.getString(id, *args)
    }
}

/**
 * Keeps the activity (window, startActivity, system services) but serves localized
 * resources. Used as LocalContext in the Compose tree.
 */
class LocalizedContext(
    base: Context,
    private val localizedResources: Resources,
) : ContextWrapper(base) {
    override fun getResources(): Resources = localizedResources
}
