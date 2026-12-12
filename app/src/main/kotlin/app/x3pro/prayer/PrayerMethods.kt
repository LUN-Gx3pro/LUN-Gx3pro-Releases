package app.x3pro.prayer

import android.content.Context
import androidx.annotation.StringRes
import app.x3pro.R

/** Named calculation methods offered in Settings (angles from Salatuk's table). */
object PrayerMethods {
    data class Method(val key: String, @StringRes val labelRes: Int, val params: PrayerParams)

    val ALL: List<Method> = listOf(
        Method("makkah", R.string.set_method_makkah, PrayerParams(18.5, 0.0, 90.0, 0.0)),
        Method("mwl", R.string.set_method_mwl, PrayerParams(18.0, 17.0, 0.0, 0.0)),
        Method("isna", R.string.set_method_isna, PrayerParams(15.0, 15.0, 0.0, 0.0)),
        Method("egypt", R.string.set_method_egypt, PrayerParams(19.5, 17.5, 0.0, 0.0)),
        Method("karachi", R.string.set_method_karachi, PrayerParams(18.0, 18.0, 0.0, 0.0)),
        Method("tehran", R.string.set_method_tehran, PrayerParams(17.7, 14.0, 0.0, 4.5)),
        Method("jafari", R.string.set_method_jafari, PrayerParams(16.0, 14.0, 0.0, 4.0)),
        Method("dubai", R.string.set_method_dubai, PrayerParams(18.5, 18.5, 0.0, 0.0)),
        Method("qatar", R.string.set_method_qatar, PrayerParams(18.0, 0.0, 90.0, 0.0)),
        Method("kuwait", R.string.set_method_kuwait, PrayerParams(18.0, 17.5, 0.0, 0.0)),
        Method("turkey", R.string.set_method_turkey, PrayerParams(18.0, 16.93, 0.0, 0.0)),
        Method("morocco", R.string.set_method_morocco, PrayerParams(19.09, 17.0, 0.0, 0.0)),
        Method("algeria", R.string.set_method_algeria, PrayerParams(18.0, 17.0, 0.0, 0.0)),
        Method("tunisia", R.string.set_method_tunisia, PrayerParams(18.0, 18.0, 0.0, 0.0)),
        Method("uoif", R.string.set_method_uoif, PrayerParams(12.0, 12.0, 0.0, 0.0)),
        Method("indonesia", R.string.set_method_indonesia, PrayerParams(20.0, 18.0, 0.0, 0.0)),
        Method("singapore", R.string.set_method_singapore, PrayerParams(20.0, 18.0, 0.0, 0.0)),
    )

    fun params(key: String): PrayerParams = (ALL.firstOrNull { it.key == key } ?: ALL[1]).params
    fun label(context: Context, key: String): String =
        context.getString((ALL.firstOrNull { it.key == key } ?: ALL[1]).labelRes)
    fun entryLabels(context: Context): Array<String> = ALL.map { context.getString(it.labelRes) }.toTypedArray()
    val entryValues get() = ALL.map { it.key }.toTypedArray()
}
