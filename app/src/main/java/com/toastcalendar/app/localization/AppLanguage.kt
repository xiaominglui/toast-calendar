package com.toastcalendar.app.localization

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import androidx.annotation.StringRes
import java.util.Locale

/** The platform owns the choice on Android 13+. Older devices use one app preference. */
internal object AppLanguage {
    const val SYSTEM = ""
    val choices = linkedMapOf("zh-Hans" to "简体中文", "zh-Hant" to "繁體中文", "en" to "English", "ja" to "日本語")
    private const val PREFERENCES = "app_language"
    private const val KEY = "locale"
    @Volatile private var application: Context? = null
    @Volatile private var legacyResources: Pair<String, Resources>? = null

    fun initialize(context: Context) {
        application = context.applicationContext
        if (Build.VERSION.SDK_INT >= 33) {
            val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            val saved = preferences.getString(KEY, null)
            if (saved != null) {
                val system = context.getSystemService(LocaleManager::class.java)
                if (saved in choices && system.applicationLocales.isEmpty) {
                    system.applicationLocales = LocaleList.forLanguageTags(saved)
                }
                preferences.edit().remove(KEY).apply()
            }
        }
    }

    fun selection(context: Context): String =
        if (Build.VERSION.SDK_INT >= 33) {
            val locales = context.getSystemService(LocaleManager::class.java).applicationLocales
            if (locales.isEmpty) SYSTEM else {
                val locale = locales[0]
                when (locale.language) {
                    "zh" -> if (locale.script == "Hant" || locale.country in setOf("TW", "HK", "MO")) "zh-Hant" else "zh-Hans"
                    else -> locale.language
                }
            }
        } else context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getString(KEY, SYSTEM).orEmpty()

    fun select(context: Context, tag: String) {
        require(tag == SYSTEM || tag in choices)
        if (tag == selection(context)) return
        if (Build.VERSION.SDK_INT >= 33) {
            context.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(tag)
        } else {
            context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit().putString(KEY, tag).apply()
            legacyResources = null
            (context as? Activity)?.recreate()
        }
    }

    fun attach(context: Context): Context {
        if (Build.VERSION.SDK_INT >= 33) return context
        val tag = selection(context)
        return if (tag.isEmpty()) context else withLocale(context, tag)
    }

    private fun withLocale(context: Context, tag: String): Context {
        val configuration = Configuration(context.resources.configuration)
        configuration.setLocales(LocaleList.forLanguageTags(tag))
        return context.createConfigurationContext(configuration)
    }

    fun resources(): Resources? {
        val context = application ?: return null
        if (Build.VERSION.SDK_INT >= 33) return context.resources
        val tag = selection(context)
        if (tag.isEmpty()) return context.resources
        return legacyResources?.takeIf { it.first == tag }?.second
            ?: withLocale(context, tag).resources.also { legacyResources = tag to it }
    }

    fun locale(): Locale {
        val locales = resources()?.configuration?.locales ?: return Locale.SIMPLIFIED_CHINESE
        return (0 until locales.size()).asSequence().map(locales::get)
            .firstOrNull { it.language == "zh" || it.language == "en" || it.language == "ja" }
            ?: Locale.SIMPLIFIED_CHINESE
    }
}

/** The fallback also keeps pure JVM validation independent of Android resources. */
internal fun uiText(@StringRes id: Int, fallback: String, vararg args: Any?): String {
    val resources = AppLanguage.resources()
    return when {
        resources != null && args.isNotEmpty() -> resources.getString(id, *args)
        resources != null -> resources.getString(id)
        args.isNotEmpty() -> String.format(Locale.ROOT, fallback, *args)
        else -> fallback
    }
}
