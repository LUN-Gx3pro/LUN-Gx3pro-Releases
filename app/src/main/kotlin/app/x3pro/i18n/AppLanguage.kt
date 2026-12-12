package app.x3pro.i18n

import android.app.Activity
import android.app.Application
import android.app.LocaleManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import android.view.View
import androidx.preference.PreferenceManager
import java.util.Locale

/**
 * The app's UI language: Arabic (default), French or English.
 *
 * On Android 13+ this is the system per-app language ([LocaleManager]), so it
 * also shows up in Android's own "App languages" settings and applies to the
 * whole process -- activities, the foreground service and the car screens.
 * Below 13 the choice lives in our preferences and is applied by hand
 * ([wrap] in each activity/service, plus the application resources).
 *
 * Arabic uses Latin digits ("ar-u-nu-latn") so clocks and prayer times read
 * 13:05 rather than mixing digit systems.
 */
object AppLanguage {
    const val PREF_KEY = "app_language"
    const val DEFAULT = "ar"
    val SUPPORTED = listOf("ar", "fr", "en")

    private fun tagFor(code: String) = if (code == "ar") "ar-u-nu-latn" else code
    private fun prefs(c: Context) = PreferenceManager.getDefaultSharedPreferences(c.applicationContext)

    /** Current language code: "ar", "fr" or "en". */
    fun current(c: Context): String =
        prefs(c).getString(PREF_KEY, DEFAULT)?.takeIf { it in SUPPORTED } ?: DEFAULT

    fun isArabic(c: Context) = current(c) == "ar"

    fun locale(c: Context): Locale = Locale.forLanguageTag(tagFor(current(c)))

    /** Call once from Application.onCreate. */
    fun init(app: Application) {
        if (Build.VERSION.SDK_INT >= 33) {
            val lm = app.getSystemService(LocaleManager::class.java)
            val system = lm.applicationLocales
            val systemLang = if (system.isEmpty) null else system[0].language
            when {
                // Changed from Android's own per-app language screen: adopt it.
                systemLang != null && systemLang in SUPPORTED ->
                    if (systemLang != current(app)) prefs(app).edit().putString(PREF_KEY, systemLang).apply()
                // First run (nothing set yet) or an unsupported language: apply ours (Arabic by default).
                else -> lm.applicationLocales = LocaleList.forLanguageTags(tagFor(current(app)))
            }
        } else {
            applyToResources(app)
        }
    }

    /** Switch language from Settings; the UI is rebuilt in the new language. */
    fun setFromCar(context: Context, code: String) {
        prefs(context).edit().putString(PREF_KEY, code).apply()
        (context.applicationContext as? Application)?.let { applyToResources(it) }
    }

    fun set(activity: Activity, code: String) {
        if (code !in SUPPORTED || code == current(activity)) return
        prefs(activity).edit().putString(PREF_KEY, code).commit()
        if (Build.VERSION.SDK_INT >= 33) {
            // The system recreates every activity with the new locale.
            activity.getSystemService(LocaleManager::class.java).applicationLocales =
                LocaleList.forLanguageTags(tagFor(code))
        } else {
            applyToResources(activity.application)
            // Restart the task so activities already in the back stack pick it up too.
            activity.packageManager.getLaunchIntentForPackage(activity.packageName)?.let {
                activity.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            }
        }
    }

    /**
     * For attachBaseContext() in activities and services. A no-op on Android
     * 13+, where the system already applies the per-app locale.
     */
    fun wrap(base: Context): Context {
        if (Build.VERSION.SDK_INT >= 33) return base
        val loc = locale(base)
        Locale.setDefault(loc)
        val cfg = Configuration(base.resources.configuration).apply {
            setLocale(loc)
            setLayoutDirection(loc)
        }
        return base.createConfigurationContext(cfg)
    }

    /**
     * Context for UI drawn outside activities -- the car screens. Those are
     * Presentations on a virtual display, and Android gives a display's
     * windows the *system* configuration, not the per-app language, so
     * without this the car showed English (and left-to-right) while the
     * phone preview showed Arabic. Keeps [base]'s theme, window and services;
     * only the resources (strings, locale, layout direction) change.
     */
    fun uiContext(base: Context): Context {
        val loc = locale(base)
        val cfg = Configuration(base.resources.configuration).apply {
            setLocale(loc)
            setLayoutDirection(loc)
        }
        val res = base.createConfigurationContext(cfg).resources
        return object : android.content.ContextWrapper(base) {
            override fun getResources(): android.content.res.Resources = res
        }
    }

    /** Sets [root]'s layout direction to the app language's (RTL for Arabic) and returns it. */
    fun <T : View> directed(root: T, c: Context): T = root.apply {
        layoutDirection = if (isArabic(c)) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
    }

    @Suppress("DEPRECATION")
    private fun applyToResources(app: Application) {
        val loc = locale(app)
        Locale.setDefault(loc)
        val res = app.resources
        val cfg = Configuration(res.configuration).apply {
            setLocale(loc)
            setLayoutDirection(loc)
        }
        res.updateConfiguration(cfg, res.displayMetrics)
    }
}
