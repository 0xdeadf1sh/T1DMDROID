package com.polyphemus.core.i18n

import android.app.LocaleManager
import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import java.util.Locale

/** Declaration order is the picker's order. */
enum class AppLanguage(val tag: String) {
    EN("en"),
    DE("de"),
    FR("fr"),
    TR("tr"),
    ;

    val locale: Locale get() = Locale.forLanguageTag(tag)

    /** From the platform, so the picker's names never put a non-ASCII literal in the source. */
    val nativeName: String
        get() = locale.getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) }

    companion object {
        fun of(tag: String?): AppLanguage? {
            val lang = tag?.substringBefore('-')?.substringBefore('_')?.lowercase() ?: return null
            return entries.firstOrNull { it.tag == lang }
        }
    }
}

/** On 33+ the framework owns the choice; below, only AppCompat activities see it, so we mirror. */
object AppLocale {
    private const val PREFS = "t1dm.locale"
    private const val KEY_TAG = "tag"

    @Volatile private var app: Context? = null
    @Volatile private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        app = context.applicationContext
    }

    private fun prefs(): SharedPreferences? =
        prefs ?: app?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.also { prefs = it }

    /** Null until the user picks one. */
    fun chosen(): AppLanguage? {
        val tags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            app?.getSystemService(LocaleManager::class.java)?.applicationLocales?.toLanguageTags()
        } else {
            prefs()?.getString(KEY_TAG, null)
        }
        return AppLanguage.of(tags?.substringBefore(','))
    }

    fun system(): AppLanguage? = AppLanguage.of(Resources.getSystem().configuration.locales[0].language)

    fun current(): AppLanguage = chosen() ?: system() ?: AppLanguage.EN

    /** AppCompat recreates the activities; posted because it must run on the main thread. */
    fun set(language: AppLanguage) {
        prefs()?.edit()?.putString(KEY_TAG, language.tag)?.apply()
        val apply = { AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(language.tag)) }
        if (Looper.myLooper() == Looper.getMainLooper()) apply() else Handler(Looper.getMainLooper()).post(apply)
    }
}

/** For resources only: services and workers below 33 run in the system locale otherwise. */
fun Context.localized(): Context {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return this
    val language = AppLocale.chosen() ?: return this
    if (resources.configuration.locales[0].language == language.tag) return this
    val config = Configuration(resources.configuration).apply { setLocale(language.locale) }
    return createConfigurationContext(config)
}
