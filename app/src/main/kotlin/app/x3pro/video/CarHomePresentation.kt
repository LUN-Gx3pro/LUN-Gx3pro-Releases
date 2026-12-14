package app.x3pro.video

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import app.x3pro.R
import app.x3pro.i18n.AppFonts
import app.x3pro.i18n.AppLanguage
import app.x3pro.prayer.PrayerPrefs
import app.x3pro.widgets.NowPlayingInfo
import java.io.File

/**
 * The screen the car shows when nothing is being mirrored: a big clock, the
 * next prayer, a Sunnah du'a rotating every minute (or what's playing) and large tiles for a
 * touchscreen in a moving car. Rendered on
 * our own private virtual display, so it needs no screen-capture permission
 * and Samsung DeX never sees it.
 */
class CarHomePresentation(
    context: Context,
    display: Display,
    private val tiles: List<Tile>,
    /** The nav bar's Home: rebuilds this screen (also recovers it if ever stuck). */
    onHome: () -> Unit = {},
) : CarScreenPresentation(context, display, onHome) {

    data class Tile(val label: String, val iconRes: Int, val key: String = "", val onTap: () -> Unit)

    private lateinit var statusView: TextView
    private lateinit var setWeatherOnCard: (WeatherProvider.Weather?) -> Unit

    /** Already home: Back has nowhere to go. */
    override fun onNavBack(): Boolean = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Car windows get the system language otherwise -- see AppLanguage.uiContext.
        val context = app.x3pro.i18n.AppLanguage.uiContext(this.context)
        val frame = FrameLayout(context).apply { setBackgroundColor(app.x3pro.settings.AppSettings.carBgColor(context)) }
        val built = buildHomeContent(context, tiles)
        statusView = built.statusView
        setWeatherOnCard = built.setWeather
        frame.addView(built.root, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        addFrameTicker(frame, HOME_BG)
        VoiceOverlayController.attachHost(context, frame, showDockButton = false)
        setContentView(app.x3pro.i18n.AppLanguage.directed(frame, context))
    }

    fun setStatus(text: String) {
        if (::statusView.isInitialized) statusView.text = text
    }

    /** Latest weather for the weather card (null: not available). */
    fun setWeather(w: WeatherProvider.Weather?) {
        if (::setWeatherOnCard.isInitialized) setWeatherOnCard(w)
    }

    companion object {
        /** Image the owner picked on the phone (Settings tab in the app). */
        fun backgroundFile(context: Context) = File(context.applicationContext.filesDir, "car_background.jpg")

        // The home screen only reads backgroundFile() when it's (re)built, so
        // picking/resetting a photo in Settings mid-session never reached the
        // car until the next connect or Home rebuild. CarDisplay listens here
        // and rebuilds the home screen right away.
        private val backgroundListeners = java.util.concurrent.CopyOnWriteArraySet<() -> Unit>()
        fun addBackgroundListener(l: () -> Unit) { backgroundListeners.add(l) }
        fun removeBackgroundListener(l: () -> Unit) { backgroundListeners.remove(l) }
        /** Call after backgroundFile() was written or deleted. Any thread. */
        fun notifyBackgroundChanged() = backgroundListeners.forEach { it() }
    }
}

/**
 * Some hardware encoders emit nothing for an unchanged screen; the car pulls
 * frames continuously and gives up if they stop. A 1px view in the top-left
 * corner that flickers between [base] and a near-identical colour keeps
 * frames flowing.
 */
fun addFrameTicker(parent: FrameLayout, base: Int) {
    val ticker = View(parent.context)
    parent.addView(ticker, FrameLayout.LayoutParams(1, 1))
    val alt = (base and 0xFFFFFF00.toInt()) or (((base and 0xFF) + 1).coerceAtMost(0xFF))
    android.animation.ValueAnimator.ofInt(0, 1).apply {
        duration = 1000L / 30
        repeatCount = android.animation.ValueAnimator.INFINITE
        addUpdateListener { ticker.setBackgroundColor(if (it.animatedValue == 0) base else alt) }
        start()
    }
}

/** What [buildHomeContent] returns: the full view plus its live-updatable pieces. */
data class CarHomeContent(
    val root: android.view.View,
    val statusView: TextView,
    val setWeather: (WeatherProvider.Weather?) -> Unit,
)

// Car home palette: near-black background, dark cards with a hairline edge,
// one mint accent, and a green->blue gradient reserved for highlights.
private val HOME_BG = Color.parseColor("#0B0D0E")
internal val HOME_CARD = Color.parseColor("#16191B")
private val HOME_CARD_PRESSED = Color.parseColor("#23282B")
internal val HOME_CARD_EDGE = Color.parseColor("#384147")
private val HOME_MINT = Color.parseColor("#5ED3A8")
internal val HOME_TEXT = Color.parseColor("#F1F3F4")
internal val HOME_TEXT_LO = Color.parseColor("#C4CCD0")
private val HOME_GRADIENT = intArrayOf(
    Color.parseColor("#62B46B"),
    Color.parseColor("#47B59B"),
    Color.parseColor("#3C9BE8"),
)

private val PRAYER_NAMES = mapOf(
    "fajr" to R.string.car_prayer_fajr, "dhuhr" to R.string.car_prayer_dhuhr, "asr" to R.string.car_prayer_asr,
    "maghrib" to R.string.car_prayer_maghrib, "isha" to R.string.car_prayer_isha,
)

/** "in 2h 3m" / "in 3m" style countdown, localized. Shared with the car prayer screen. */
internal fun formatPrayerCountdown(context: Context, deltaMin: Int): String {
    val h = deltaMin / 60
    val m = deltaMin % 60
    return if (h > 0) context.getString(R.string.car_countdown_hm, h, m) else context.getString(R.string.car_countdown_m, m)
}

/**
 * Builds the car home screen's content -- clock, next prayer, du'a / now
 * playing, tiles -- as a plain [android.view.View] tree, decoupled from
 * [Presentation] so the exact same screen can be shown both on the car (via
 * [CarHomePresentation]) and in an on-phone preview
 * ([app.x3pro.video.CarPreviewActivity]) without two implementations drifting apart.
 *
 * Layout uses start/end throughout so it mirrors correctly once Arabic (RTL)
 * is added.
 */
fun buildHomeContent(
    context: Context,
    tiles: List<CarHomePresentation.Tile>,
): CarHomeContent {
    fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics).toInt()
    val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
    val match = ViewGroup.LayoutParams.MATCH_PARENT

    fun label(sizeSp: Float, color: Int, bold: Boolean = false) = TextView(context).apply {
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        typeface = if (bold) AppFonts.bold(context) else AppFonts.regular(context)
        includeFontPadding = false
        setShadowLayer(6f, 0f, 2f, Color.argb(160, 0, 0, 0))
    }
    fun cardBg(color: Int, radius: Int = 22) = GradientDrawable().apply {
        cornerRadius = dp(radius).toFloat()
        setColor(color)
        setStroke(dp(1), HOME_CARD_EDGE)
    }
    fun pressableCard(radius: Int = 22) = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), cardBg(HOME_CARD_PRESSED, radius))
        addState(intArrayOf(), cardBg(HOME_CARD, radius))
    }
    fun gradientBg(orientation: GradientDrawable.Orientation, radius: Float) =
        GradientDrawable(orientation, HOME_GRADIENT).apply { cornerRadius = radius }

    val accent = app.x3pro.settings.AppSettings.carAccentColor(context)
    val bgColor = app.x3pro.settings.AppSettings.carBgColor(context)
    val clockStyle = app.x3pro.settings.AppSettings.carClockStyle(context)
    val visibleTiles = app.x3pro.settings.AppSettings.sortTiles(context, tiles).filter { it.key.isEmpty() || app.x3pro.settings.AppSettings.showTile(context, it.key) }
    val frame = FrameLayout(context).apply { setBackgroundColor(bgColor) }
    val bgImageView = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        visibility = View.GONE
    }
    val bgScrimView = View(context).apply {
        background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                Color.argb(135, 0, 0, 0),
                Color.argb(15, 0, 0, 0),
                Color.argb(165, 0, 0, 0),
            ),
        )
        visibility = View.GONE
    }
    val bgFillView = View(context).apply { setBackgroundColor(bgColor) }
    frame.addView(bgFillView, FrameLayout.LayoutParams(match, match))
    frame.addView(bgImageView, FrameLayout.LayoutParams(match, match))
    frame.addView(bgScrimView, FrameLayout.LayoutParams(match, match))
    fun applyActiveWallpaper() {
        val bmp = app.x3pro.settings.AppSettings.loadActiveWallpaperBitmap(context)
        if (bmp != null) {
            bgImageView.setImageDrawable(BitmapDrawable(context.resources, bmp))
            bgImageView.visibility = View.VISIBLE
            bgScrimView.visibility = View.VISIBLE
        } else {
            bgImageView.setImageDrawable(null)
            bgImageView.visibility = View.GONE
            bgScrimView.visibility = View.GONE
        }
    }
    applyActiveWallpaper()

    val root = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(24), dp(14), dp(24), dp(10))
    }

    // ===== hero: clock column (start) + next-prayer card (end) =====
    val hero = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(match, 0, 1f)
    }

    val clockCol = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.TOP or Gravity.START
    }

    // Brand row: app name, live status, battery.
    val statusView = label(15f, HOME_TEXT_LO).apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    val weatherCornerTv = label(18f, accent, bold = false).apply {
        text = ""
        fontFeatureSettings = "tnum"
        visibility = View.GONE
    }
    val batteryView = label(15f, HOME_TEXT_LO).apply { visibility = View.GONE }
    val bgStopBtn = TextView(context).apply {
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        typeface = AppFonts.bold(context)
        setPadding(dp(14), dp(6), dp(14), dp(6))
        background = GradientDrawable().apply {
            cornerRadius = dp(999).toFloat()
            setColor(Color.parseColor("#CCEF4444"))
        }
        visibility = View.GONE
        isClickable = true
        setOnClickListener {
            RadioPlayerHolder.stop()
            QuranPlayerHolder.stop(context)
            visibility = View.GONE
        }
    }
    CarMotion.attachPressMotion(bgStopBtn, Color.parseColor("#EF4444"))
    val wallpaperBtn = TextView(context).apply {
        text = "🖼 الخلفية"
        setTextColor(HOME_TEXT)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        typeface = AppFonts.bold(context)
        setPadding(dp(12), dp(6), dp(12), dp(6))
        background = GradientDrawable().apply {
            cornerRadius = dp(999).toFloat()
            setColor(Color.parseColor("#B3161B22"))
            setStroke(dp(1), Color.parseColor("#33FFFFFF"))
        }
        isClickable = true
        isFocusable = true
        CarMotion.attachPressMotion(this, accent)
        setOnClickListener {
            app.x3pro.settings.AppSettings.cycleNextWallpaper(context)
            applyActiveWallpaper()
        }
    }
    val brandRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL

        addView(statusView, LinearLayout.LayoutParams(0, wrap, 1f).apply { marginStart = dp(12); marginEnd = dp(12) })
        addView(bgStopBtn, LinearLayout.LayoutParams(wrap, wrap).apply { marginEnd = dp(8) })
        addView(wallpaperBtn, LinearLayout.LayoutParams(wrap, wrap).apply { marginEnd = dp(8) })
        addView(weatherCornerTv, LinearLayout.LayoutParams(wrap, wrap).apply { marginEnd = dp(10) })
        addView(batteryView)
    }
    clockCol.addView(brandRow, LinearLayout.LayoutParams(match, wrap))

    // Big bold clock with a mint diamond "colon".
    fun clockPart(f12: String, f24: String) = TextClock(context).apply {
        format12Hour = f12
        format24Hour = f24
        setTextColor(HOME_TEXT)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 104f)
        typeface = AppFonts.regular(context)
        fontFeatureSettings = "tnum"
        includeFontPadding = false
        setShadowLayer(10f, 0f, 3f, Color.argb(190, 0, 0, 0))
    }
    val showClock = app.x3pro.settings.AppSettings.showClock(context)
    val hijriView = label(17f, HOME_TEXT_LO)
    if (showClock) {
        if (clockStyle == "analog") {
            val analogRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            analogRow.addView(AnalogClockView(context, accent), LinearLayout.LayoutParams(dp(150), dp(150)))
            val sideInfo = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(18), 0, 0, 0)
            }
            sideInfo.addView(TextClock(context).apply {
                format12Hour = "h:mm"
                format24Hour = "HH:mm"
                setTextColor(HOME_TEXT)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
                typeface = AppFonts.regular(context)
            })
            sideInfo.addView(TextClock(context).apply {
                format12Hour = context.getString(R.string.car_date_pattern)
                format24Hour = context.getString(R.string.car_date_pattern)
                setTextColor(HOME_TEXT_LO)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            }, LinearLayout.LayoutParams(wrap, wrap).apply { topMargin = dp(6) })
            sideInfo.addView(hijriView, LinearLayout.LayoutParams(wrap, wrap).apply { topMargin = dp(4) })
            analogRow.addView(sideInfo)
            clockCol.addView(analogRow, LinearLayout.LayoutParams(wrap, wrap).apply { topMargin = dp(14) })
        } else {
            val digitSp = if (clockStyle == "compact") 52f else 64f
            fun styledClockPart(f12: String, f24: String) = clockPart(f12, f24).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, digitSp)
            }
            val clockRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                val hours = styledClockPart("h", "HH")
                addView(hours, inkOnly(hours, "0123456789", LinearLayout.LayoutParams(wrap, wrap)))
                addView(DiamondColon(context, accent), LinearLayout.LayoutParams(dp(12), match).apply {
                    marginStart = dp(3); marginEnd = dp(3)
                })
                val minutes = styledClockPart("mm", "mm")
                addView(minutes, inkOnly(minutes, "0123456789", LinearLayout.LayoutParams(wrap, wrap)))
            }
            clockCol.addView(clockRow, LinearLayout.LayoutParams(wrap, wrap).apply { topMargin = dp(4) })
            clockCol.addView(TextClock(context).apply {
                format12Hour = context.getString(R.string.car_date_pattern)
                format24Hour = context.getString(R.string.car_date_pattern)
                setTextColor(HOME_TEXT)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = AppFonts.regular(context)
                includeFontPadding = false
            }, LinearLayout.LayoutParams(wrap, wrap).apply { topMargin = dp(4) })
            clockCol.addView(hijriView, LinearLayout.LayoutParams(wrap, wrap).apply { topMargin = dp(6) })
        }
    }

    root.clipChildren = false
    root.clipToPadding = false
    hero.clipChildren = false
    hero.clipToPadding = false

    val dragPrefs = androidx.preference.PreferenceManager.getDefaultSharedPreferences(context)
    val touchSlop = android.view.ViewConfiguration.get(context).scaledTouchSlop
    fun makeDraggable(target: View, key: String) {
        target.translationX = dragPrefs.getFloat("drag_${key}_x", 0f)
        target.translationY = dragPrefs.getFloat("drag_${key}_y", 0f)
        var downX = 0f
        var downY = 0f
        var startTx = 0f
        var startTy = 0f
        var dragging = false
        val lpHandler = Handler(Looper.getMainLooper())
        val longPress = Runnable {
            dragging = true
            target.bringToFront()
            target.animate().scaleX(1.04f).scaleY(1.04f).setDuration(100).start()
        }
        target.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX
                    downY = ev.rawY
                    startTx = v.translationX
                    startTy = v.translationY
                    dragging = false
                    lpHandler.postDelayed(longPress, 450L)
                    false
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downX
                    val dy = ev.rawY - downY
                    if (!dragging && (kotlin.math.abs(dx) > touchSlop || kotlin.math.abs(dy) > touchSlop)) {
                        lpHandler.removeCallbacks(longPress)
                    }
                    if (dragging) {
                        val s = if (root.scaleX > 0f) root.scaleX else 1f
                        v.translationX = startTx + dx / s
                        v.translationY = startTy + dy / s
                        true
                    } else false
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    lpHandler.removeCallbacks(longPress)
                    if (dragging) {
                        dragging = false
                        v.animate().scaleX(1f).scaleY(1f).setDuration(100).start()
                        dragPrefs.edit()
                            .putFloat("drag_${key}_x", v.translationX)
                            .putFloat("drag_${key}_y", v.translationY)
                            .apply()
                        true
                    } else false
                }
                else -> false
            }
        }
    }
    makeDraggable(clockCol, "clock")
    hero.addView(clockCol, LinearLayout.LayoutParams(0, match, 5f))

    // Weather card (optional via Settings -> Appearance).
    val (weatherCard, setWeather) = buildWeatherCard(context)


    // Live GPS speedometer card (optional via Settings -> Appearance).
    if (app.x3pro.settings.AppSettings.showSpeed(context)) {
        val transparentStroke = android.graphics.Color.argb(100, android.graphics.Color.red(accent), android.graphics.Color.green(accent), android.graphics.Color.blue(accent))
        val speedCard = FrameLayout(context).apply {
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(24).toFloat()
                setColor(Color.TRANSPARENT)
                }
            addView(SpeedGauge(context), FrameLayout.LayoutParams(match, match))
        }
        makeDraggable(speedCard, "speed")
        hero.addView(speedCard, LinearLayout.LayoutParams(0, match, 2.6f).apply {
            marginStart = dp(16); topMargin = dp(4); bottomMargin = dp(4)
        })
    }

    // Next-prayer card (compact & draggable).
    val prayerTile = tiles.firstOrNull { it.iconRes == R.drawable.ic_tile_prayer }
    val white85 = Color.argb(217, 255, 255, 255)
    val prayerLabel = label(13f, white85)
    val prayerName = label(26f, Color.WHITE, bold = true)
    val prayerTime = label(22f, Color.WHITE, bold = true).apply { fontFeatureSettings = "tnum" }
    val prayerCountdown = label(13f, white85).apply { setPadding(0, dp(4), 0, 0) }
    val prayerStroke = android.graphics.Color.argb(110, android.graphics.Color.red(accent), android.graphics.Color.green(accent), android.graphics.Color.blue(accent))
    val prayerCard = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(12), dp(16), dp(12))
        background = GradientDrawable().apply {
            cornerRadius = dp(20).toFloat()
            setColor(Color.TRANSPARENT)
        }
        if (prayerTile != null) {
            isClickable = true
            CarMotion.attachPressMotion(this, accent)
        setOnClickListener { prayerTile.onTap() }
        }
        addView(prayerLabel)
        val names = PRAYER_NAMES.values.joinToString("") { context.getString(it) } + context.getString(R.string.car_home_not_set)
        addView(prayerName, inkOnly(prayerName, names, LinearLayout.LayoutParams(wrap, wrap)).apply { topMargin += dp(6) })
        addView(prayerTime, inkOnly(prayerTime, "0123456789:", LinearLayout.LayoutParams(wrap, wrap)).apply { topMargin += dp(6) })
        addView(prayerCountdown)
        if (prayerTile != null) {
            addView(label(13f, Color.WHITE, bold = true).apply {
                text = context.getString(R.string.car_home_all_times)
                gravity = Gravity.END
            }, LinearLayout.LayoutParams(match, wrap))
        }
    }
    if (!app.x3pro.settings.AppSettings.showPrayer(context)) prayerCard.visibility = View.GONE
    makeDraggable(prayerCard, "prayer")
    clockCol.addView(prayerCard, LinearLayout.LayoutParams(wrap, wrap).apply {
        topMargin = dp(8)
    })
    root.addView(hero)

    fun refreshPrayer() {
        hijriView.text = PrayerPrefs.hijriLabel(context) ?: ""
        val res = PrayerPrefs.today(context)
        if (res == null) {
            prayerLabel.text = context.getString(R.string.car_home_prayer_times)
            prayerName.text = context.getString(R.string.car_home_not_set)
            prayerTime.visibility = View.GONE
            prayerCountdown.text = context.getString(R.string.car_prayer_set_city_hint)
            return
        }
        val nowMin = PrayerPrefs.nowMinutes(context)
        val order = listOf("fajr", "dhuhr", "asr", "maghrib", "isha")
        val next = order.firstOrNull { (res.minutes[it] ?: -1) > nowMin } ?: "fajr"
        val target = res.minutes[next] ?: 0
        val delta = if (target > nowMin) target - nowMin else 1440 - nowMin + target
        prayerLabel.text = context.getString(R.string.car_home_next_prayer)
        prayerName.text = PRAYER_NAMES[next]?.let { context.getString(it) }
        prayerTime.visibility = View.VISIBLE
        prayerTime.text = when (next) {
            "fajr" -> res.fajr; "dhuhr" -> res.dhuhr; "asr" -> res.asr
            "maghrib" -> res.maghrib; else -> res.isha
        }
        prayerCountdown.text = formatPrayerCountdown(context, delta)
    }

    // ===== middle bar: frameless du'a text or now playing pill =====
    val showDua = app.x3pro.settings.AppSettings.showDua(context)
    val pill = label(11f, Color.WHITE, bold = true).apply {
        setPadding(dp(10), dp(2), dp(10), dp(2))
        background = gradientBg(GradientDrawable.Orientation.LEFT_RIGHT, dp(999).toFloat())
    }
    val duaFontSp = app.x3pro.settings.AppSettings.duaFontSizeSp(context).toFloat()
    val duaColorKey = app.x3pro.settings.AppSettings.duaTextColor(context)
    val isLightBg = app.x3pro.settings.AppSettings.activeWallpaper(context).contains("light")
    val resolvedDuaColor = when (duaColorKey) {
        "white" -> Color.WHITE
        "black" -> Color.parseColor("#111827")
        "gold" -> Color.parseColor("#FACC15")
        "mint" -> Color.parseColor("#4ADE80")
        "sky" -> Color.parseColor("#38BDF8")
        else -> if (isLightBg) Color.parseColor("#111827") else Color.WHITE
    }
    val duaShadowColor = if (resolvedDuaColor == Color.parseColor("#111827")) {
        Color.argb(180, 255, 255, 255)
    } else {
        Color.argb(235, 0, 0, 0)
    }
    val mainLine = TextView(context).apply {
        setTextColor(resolvedDuaColor)
        typeface = AppFonts.bold(context)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, duaFontSp)
        gravity = Gravity.CENTER
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
        setShadowLayer(8f, 0f, 2f, duaShadowColor)
    }
    val subLine = label(12f, resolvedDuaColor).apply {
        gravity = Gravity.CENTER
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setShadowLayer(6f, 0f, 1f, duaShadowColor)
    }
    val middleCardBg = GradientDrawable().apply {
        cornerRadius = dp(999).toFloat()
        setColor(HOME_CARD)
        setStroke(dp(1), accent)
    }
    val middle = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        setPadding(dp(16), dp(4), dp(16), dp(4))
        background = null
        addView(pill, LinearLayout.LayoutParams(wrap, wrap).apply { marginEnd = dp(10) })
        addView(mainLine, LinearLayout.LayoutParams(0, wrap, 1f))
        addView(subLine, LinearLayout.LayoutParams(wrap, wrap).apply { marginStart = dp(10) })
    }
    // ===== compact floating media capsule (Dribbble-inspired Automotive HMI) =====
    val mediaBar = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(10), dp(6), dp(10), dp(4))
        background = GradientDrawable().apply {
            cornerRadius = dp(24).toFloat()
            setColor(Color.parseColor("#EB11161D"))
            setStroke(dp(1), Color.parseColor("#2A3544"))
        }
        elevation = dp(4).toFloat()
        visibility = View.GONE
    }
    val mediaRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val mediaSourceIcon = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        setPadding(dp(6), dp(6), dp(6), dp(6))
        background = GradientDrawable().apply {
            cornerRadius = dp(17).toFloat()
            setColor(Color.parseColor("#1A222D"))
            setStroke(dp(1), Color.parseColor("#2E3A4B"))
        }
        isClickable = true
        isFocusable = true
    }
    fun openActiveMediaSource() {
        val targetKey = when {
            QuranPlayerHolder.isActive() -> "tile_quran"
            RadioPlayerHolder.isActive() -> "tile_radio"
            YouTubeMusicHolder.isActive() -> "tile_youtube_music"
            else -> null
        }
        if (targetKey != null) {
            tiles.firstOrNull { it.key == targetKey }?.onTap?.invoke()
        }
    }
    mediaSourceIcon.setOnClickListener { openActiveMediaSource() }
    val mediaTextCol = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        isClickable = true
        isFocusable = true
        CarMotion.attachPressMotion(this, accent)
        setOnClickListener { openActiveMediaSource() }
    }
    val mediaTitleTv = label(13f, HOME_TEXT, bold = true).apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    val mediaSubTv = label(10.5f, Color.parseColor("#94A3B8"), bold = false).apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    mediaTextCol.addView(mediaTitleTv, LinearLayout.LayoutParams(match, wrap))
    mediaTextCol.addView(mediaSubTv, LinearLayout.LayoutParams(match, wrap))

    fun mediaBtn(sym: String, sizeDp: Int, primary: Boolean = false, neutralClose: Boolean = false, onTap: () -> Unit) = TextView(context).apply {
        text = sym
        setTextColor(when {
            primary -> Color.BLACK
            neutralClose -> Color.parseColor("#94A3B8")
            else -> HOME_TEXT
        })
        setTextSize(TypedValue.COMPLEX_UNIT_SP, if (neutralClose) 12.5f else 15f)
        typeface = AppFonts.bold(context)
        gravity = Gravity.CENTER
        background = GradientDrawable().apply {
            cornerRadius = dp(sizeDp / 2).toFloat()
            setColor(when {
                primary -> accent
                neutralClose -> Color.parseColor("#171E28")
                else -> Color.parseColor("#1C2430")
            })
            setStroke(dp(1), if (primary) accent else Color.parseColor("#2B3646"))
        }
        isClickable = true
        isFocusable = true
        CarMotion.attachPressMotion(this, accent)
        setOnClickListener { onTap() }
    }
    val mediaPrevBtn = mediaBtn("‹", 34) {
        when {
            QuranPlayerHolder.isActive() -> QuranPlayerHolder.player?.seekToPreviousMediaItem()
            YouTubeMusicHolder.isActive() -> YouTubeMusicHolder.prevTrack()
            NowPlayingInfo.hasExternalSession() -> NowPlayingInfo.prevTrack(context)
        }
    }
    lateinit var mediaPlayPauseBtn: TextView
    mediaPlayPauseBtn = mediaBtn("⏸", 36, primary = true) {
        val qp = QuranPlayerHolder.player
        val rp = RadioPlayerHolder.player
        when {
            qp != null -> {
                qp.playWhenReady = !qp.playWhenReady
                mediaPlayPauseBtn.text = if (qp.playWhenReady) "⏸" else "▶"
            }
            rp != null -> {
                rp.playWhenReady = !rp.playWhenReady
                mediaPlayPauseBtn.text = if (rp.playWhenReady) "⏸" else "▶"
            }
            YouTubeMusicHolder.isActive() -> {
                YouTubeMusicHolder.togglePlayPause()
                mediaPlayPauseBtn.text = if (YouTubeMusicHolder.isPlaying) "⏸" else "▶"
            }
            NowPlayingInfo.hasExternalSession() -> NowPlayingInfo.togglePlayPause(context)
        }
    }
    val mediaNextBtn = mediaBtn("›", 34) {
        when {
            QuranPlayerHolder.isActive() -> QuranPlayerHolder.player?.seekToNextMediaItem()
            YouTubeMusicHolder.isActive() -> YouTubeMusicHolder.nextTrack()
            NowPlayingInfo.hasExternalSession() -> NowPlayingInfo.nextTrack(context)
        }
    }
    val mediaCloseBtn = mediaBtn("✕", 30, neutralClose = true) {
        RadioPlayerHolder.stop()
        QuranPlayerHolder.stop(context)
        YouTubeMusicHolder.stop()
        if (NowPlayingInfo.hasExternalSession()) {
            NowPlayingInfo.stopPlayback(context)
        }
        mediaBar.visibility = View.GONE
    }
    mediaRow.addView(mediaSourceIcon, LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(10) })
    mediaRow.addView(mediaTextCol, LinearLayout.LayoutParams(dp(190), wrap).apply { marginEnd = dp(10) })
    mediaRow.addView(mediaPrevBtn, LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(6) })
    mediaRow.addView(mediaPlayPauseBtn, LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(6) })
    mediaRow.addView(mediaNextBtn, LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(8) })
    mediaRow.addView(mediaCloseBtn, LinearLayout.LayoutParams(dp(30), dp(30)))
    mediaBar.addView(mediaRow, LinearLayout.LayoutParams(wrap, wrap))

    val mediaProgressFill = View(context).apply {
        background = GradientDrawable().apply {
            cornerRadius = dp(1).toFloat()
            setColor(accent)
        }
    }
    val mediaProgressRest = View(context)
    val mediaProgressTrack = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(dp(12), 0, dp(12), 0)
        background = GradientDrawable().apply {
            cornerRadius = dp(1).toFloat()
            setColor(Color.parseColor("#243040"))
        }
        addView(mediaProgressFill, LinearLayout.LayoutParams(0, match, 0f))
        addView(mediaProgressRest, LinearLayout.LayoutParams(0, match, 1f))
        visibility = View.GONE
    }
    mediaBar.addView(mediaProgressTrack, LinearLayout.LayoutParams(match, dp(2)).apply {
        topMargin = dp(4)
        marginStart = dp(10)
        marginEnd = dp(10)
    })
    root.addView(mediaBar, LinearLayout.LayoutParams(wrap, wrap).apply {
        gravity = Gravity.CENTER_HORIZONTAL
        topMargin = dp(4)
    })

    root.addView(middle, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(8) })
    makeDraggable(middle, "dua")

    // Du'a rotation: a new one every minute, or right away when the card is tapped
    // (which also restarts the minute so the tapped one doesn't vanish at once).
    var duaIndex = initialSunnahDuaIndex()
    var duaShownAt = System.currentTimeMillis()

    fun refreshMiddle() {
        val title = if (app.x3pro.settings.AppSettings.showNowPlaying(context)) NowPlayingInfo.title else null
        middle.isClickable = title == null
        if (title != null) {
            middle.background = middleCardBg
            middle.setPadding(dp(20), dp(8), dp(20), dp(8))
            mainLine.setTextColor(HOME_TEXT)
            mainLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            middle.visibility = View.VISIBLE
            pill.visibility = View.VISIBLE
            pill.text = context.getString(if (NowPlayingInfo.isPlaying) R.string.car_home_now_playing else R.string.car_home_paused)
            mainLine.text = title
            subLine.text = NowPlayingInfo.artist ?: ""
            subLine.visibility = if (NowPlayingInfo.artist.isNullOrBlank()) View.GONE else View.VISIBLE
        } else if (!showDua) {
            middle.visibility = View.GONE
        } else {
            middle.background = null
            middle.setPadding(dp(16), dp(4), dp(16), dp(4))
            mainLine.setTextColor(resolvedDuaColor)
            mainLine.setTextSize(TypedValue.COMPLEX_UNIT_SP, duaFontSp)
            middle.visibility = View.VISIBLE
            pill.visibility = View.GONE
            val now = System.currentTimeMillis()
            if (now - duaShownAt >= SUNNAH_DUA_INTERVAL_MS) {
                duaIndex = (duaIndex + 1) % SUNNAH_DUAS.size
                duaShownAt = now
            }
            val dua = SUNNAH_DUAS[duaIndex]
            mainLine.text = dua.ar
            if (AppLanguage.isArabic(context)) {
                subLine.visibility = View.GONE
            } else {
                subLine.text = dua.translation(context)
                subLine.visibility = View.VISIBLE
            }
        }
    }

    middle.setOnClickListener {
        duaIndex = (duaIndex + 1) % SUNNAH_DUAS.size
        duaShownAt = System.currentTimeMillis()
        refreshMiddle()
    }

    // ===== tiles (Single horizontal scrollable strip + 4-squares All Apps button) =====
    val currentIconTheme = app.x3pro.settings.AppSettings.iconTheme(context)
    val currentIconShape = app.x3pro.settings.AppSettings.iconShape(context)
    val iconScale = app.x3pro.settings.AppSettings.iconScale(context) / 100f
    fun makeTileButton(tile: CarHomePresentation.Tile, compact: Boolean = false): LinearLayout {
        val baseIconDp = if (compact) 60 else 62
        val iconSize = dp((baseIconDp * iconScale).toInt())
        val padV = dp(4)
        val labelSize = if (compact) 13f else 13.5f
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(4), padV, dp(4), padV)
            background = null
            isClickable = true
            isFocusable = true
            CarMotion.attachPressMotion(this, accent)
            setOnClickListener { tile.onTap() }
            addView(ImageView(context).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                setImageDrawable(TileIconThemes.resolve(context, tile.key, tile.iconRes, currentIconTheme, currentIconShape))
            }, LinearLayout.LayoutParams(iconSize, iconSize))
            addView(label(labelSize, HOME_TEXT, bold = true).apply {
                text = tile.label
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setShadowLayer(8f, 0f, 2f, Color.argb(230, 0, 0, 0))
            }, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(5) })
        }
    }

    // All-Apps modal overlay (opened by the 4-squares button)
    val allAppsOverlay = FrameLayout(context).apply {
        setBackgroundColor(Color.parseColor("#CC090D12"))
        visibility = View.GONE
        isClickable = true
        isFocusable = true
    }
    fun closeAllAppsOverlay() {
        allAppsOverlay.animate().alpha(0f).setDuration(160).withEndAction {
            allAppsOverlay.visibility = View.GONE
            allAppsOverlay.alpha = 1f
        }.start()
    }
    allAppsOverlay.setOnClickListener { closeAllAppsOverlay() }

    val allAppsCard = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(16), dp(20), dp(18))
        background = GradientDrawable().apply {
            cornerRadius = dp(18).toFloat()
            setColor(Color.parseColor("#141A22"))
            setStroke(dp(1), Color.parseColor("#2A3442"))
        }
        elevation = dp(8).toFloat()
        isClickable = true
    }
    val allAppsHeader = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    allAppsHeader.addView(label(17f, HOME_TEXT, bold = true).apply {
        text = context.getString(R.string.car_home_all_apps_title)
    }, LinearLayout.LayoutParams(0, wrap, 1f))
    val allAppsCloseBtn = TextView(context).apply {
        text = "✕"
        setTextColor(Color.parseColor("#CBD5E1"))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        typeface = AppFonts.bold(context)
        gravity = Gravity.CENTER
        background = GradientDrawable().apply {
            cornerRadius = dp(17).toFloat()
            setColor(Color.parseColor("#1E2633"))
            setStroke(dp(1), Color.parseColor("#334155"))
        }
        isClickable = true
        isFocusable = true
        CarMotion.attachPressMotion(this, accent)
        setOnClickListener { closeAllAppsOverlay() }
    }
    allAppsHeader.addView(allAppsCloseBtn, LinearLayout.LayoutParams(dp(34), dp(34)))
    allAppsCard.addView(allAppsHeader, LinearLayout.LayoutParams(match, wrap).apply { bottomMargin = dp(14) })

    val allAppsGridContainer = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    val cols = 5
    visibleTiles.chunked(cols).forEachIndexed { rowIdx, rowItems ->
        val gridRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        rowItems.forEachIndexed { colIdx, tile ->
            val btn = makeTileButton(tile, compact = true).apply {
                setOnClickListener {
                    closeAllAppsOverlay()
                    tile.onTap()
                }
            }
            gridRow.addView(btn, LinearLayout.LayoutParams(0, wrap, 1f).apply {
                if (colIdx > 0) marginStart = dp(8)
            })
        }
        if (rowItems.size < cols) {
            repeat(cols - rowItems.size) {
                gridRow.addView(View(context), LinearLayout.LayoutParams(0, wrap, 1f).apply { marginStart = dp(8) })
            }
        }
        allAppsGridContainer.addView(gridRow, LinearLayout.LayoutParams(match, wrap).apply {
            if (rowIdx > 0) topMargin = dp(12)
        })
    }
    val allAppsScroll = ScrollView(context).apply {
        isVerticalScrollBarEnabled = false
        addView(allAppsGridContainer, FrameLayout.LayoutParams(match, wrap))
    }
    allAppsCard.addView(allAppsScroll, LinearLayout.LayoutParams(match, wrap))
    allAppsOverlay.addView(allAppsCard, FrameLayout.LayoutParams(match, wrap, Gravity.CENTER).apply {
        setMargins(dp(36), dp(24), dp(36), dp(24))
    })

    fun openAllAppsOverlay() {
        allAppsOverlay.alpha = 0f
        allAppsOverlay.visibility = View.VISIBLE
        allAppsOverlay.animate().alpha(1f).setDuration(180).start()
    }

    val tilesBar = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val tilesScroll = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        isFillViewport = true
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        clipToPadding = false
    }
    val tilesStrip = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
    }
    visibleTiles.forEachIndexed { i, tile ->
        tilesStrip.addView(makeTileButton(tile, compact = false), LinearLayout.LayoutParams(dp(106), match).apply {
            if (i > 0) marginStart = dp(8)
        })
    }
    tilesScroll.addView(tilesStrip, FrameLayout.LayoutParams(wrap, match))
    if (AppLanguage.isArabic(context)) {
        tilesScroll.post { tilesScroll.fullScroll(View.FOCUS_RIGHT) }
    }

    val allAppsBtn = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(dp(6), dp(6), dp(6), dp(4))
        background = GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            setColor(Color.parseColor("#141B24"))
            setStroke(dp(1), Color.parseColor("#2A3544"))
        }
        isClickable = true
        isFocusable = true
        CarMotion.attachPressMotion(this, accent)
        setOnClickListener { openAllAppsOverlay() }
        val gridIconSize = dp((54 * iconScale).toInt().coerceIn(40, 66))
        addView(ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageResource(R.drawable.ic_tile_all_apps)
        }, LinearLayout.LayoutParams(gridIconSize, gridIconSize))
        addView(label(13f, HOME_TEXT, bold = true).apply {
            text = context.getString(R.string.car_home_all_apps)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setShadowLayer(8f, 0f, 2f, Color.argb(230, 0, 0, 0))
        }, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(5) })
    }

    tilesBar.addView(tilesScroll, LinearLayout.LayoutParams(0, match, 1f))
    tilesBar.addView(allAppsBtn, LinearLayout.LayoutParams(dp(92), dp(102)).apply { marginStart = dp(10) })
    root.addView(tilesBar, LinearLayout.LayoutParams(match, dp(110)).apply { topMargin = dp(6) })

    // Lay the screen out on a fixed-height design canvas and scale it to fit,
    // so the car (any resolution/density) and the shorter on-phone preview
    // show the same proportions instead of squeezing the hero away.
    frame.addView(FitHeightCanvas(context, dp(HOME_DESIGN_HEIGHT_DP)).apply { addView(root) }, FrameLayout.LayoutParams(match, match))
    frame.addView(allAppsOverlay, FrameLayout.LayoutParams(match, match))
    YouTubeMusicHolder.attachBackgroundHost(frame)
    val customHeader = app.x3pro.settings.AppSettings.carHeaderTitle(context)
    if (customHeader.isNotBlank()) {
        val headerTv = TextView(context).apply {
            text = customHeader
            setTextColor(Color.argb(232, 241, 243, 244))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = AppFonts.bold(context)
            letterSpacing = 0.08f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setShadowLayer(10f, 0f, 2f, Color.argb(210, 0, 0, 0))
            isClickable = false
            isFocusable = false
        }
        frame.addView(
            headerTv,
            FrameLayout.LayoutParams(wrap, wrap, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = dp(10)
            },
        )
    }
    if (app.x3pro.settings.AppSettings.autoNightDim(context)) {
        val prayerToday = PrayerPrefs.today(context)
        val isNight = if (prayerToday != null) {
            val nowMin = PrayerPrefs.nowMinutes(context)
            val fajrMin = prayerToday.minutes["fajr"] ?: 360
            val maghribMin = prayerToday.minutes["maghrib"] ?: 1140
            nowMin >= maghribMin || nowMin < fajrMin
        } else {
            val hr = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
            hr >= 19 || hr < 6
        }
        if (isNight) {
            frame.addView(View(context).apply {
                setBackgroundColor(Color.argb(65, 0, 0, 0))
                isClickable = false
            }, FrameLayout.LayoutParams(match, match))
        }
    }

    // Live bits: battery + now playing every 3 s, prayer countdown every 30 s.
    val handler = Handler(Looper.getMainLooper())
    var lastPrayerRefresh = 0L
    val tick = object : Runnable {
        override fun run() {
            batteryView.visibility = View.GONE
            YouTubeMusicHolder.refreshState()
            val radioPlaying = RadioPlayerHolder.isActive()
            val quranPlaying = QuranPlayerHolder.isActive()
            val ytMusicPlaying = !radioPlaying && !quranPlaying && YouTubeMusicHolder.isActive()
            val extPlaying = !radioPlaying && !quranPlaying && !ytMusicPlaying && NowPlayingInfo.hasExternalSession()
            if (radioPlaying || quranPlaying || ytMusicPlaying || extPlaying) {
                bgStopBtn.visibility = View.GONE
                val activeTitle = when {
                    ytMusicPlaying -> YouTubeMusicHolder.title?.takeIf { it.isNotBlank() } ?: "YouTube Music"
                    else -> NowPlayingInfo.title?.takeIf { it.isNotBlank() } ?: when {
                        radioPlaying -> "الإذاعة المباشرة"
                        quranPlaying -> "القرآن الكريم"
                        else -> "الصوت الخارجي"
                    }
                }
                val activeSub = when {
                    ytMusicPlaying -> YouTubeMusicHolder.artist?.takeIf { it.isNotBlank() } ?: "YouTube Music"
                    else -> NowPlayingInfo.artist?.takeIf { it.isNotBlank() } ?: when {
                        radioPlaying -> "البث الإذاعي"
                        quranPlaying -> "تلاوة القرآن"
                        else -> "مشغّل الهاتف"
                    }
                }
                mediaTitleTv.text = activeTitle
                mediaSubTv.text = activeSub
                mediaSourceIcon.setImageResource(when {
                    radioPlaying -> R.drawable.ic_tile_radio
                    quranPlaying -> R.drawable.ic_tile_quran
                    else -> R.drawable.ic_tile_youtube_music
                })
                val isPlayingNow = when {
                    ytMusicPlaying -> YouTubeMusicHolder.isPlaying
                    extPlaying -> NowPlayingInfo.isPlaying
                    else -> (QuranPlayerHolder.player?.playWhenReady ?: RadioPlayerHolder.player?.playWhenReady) ?: NowPlayingInfo.isPlaying
                }
                mediaPlayPauseBtn.text = if (isPlayingNow) "⏸" else "▶"
                val hasTrackControls = quranPlaying || ytMusicPlaying || extPlaying
                mediaPrevBtn.visibility = if (hasTrackControls) View.VISIBLE else View.GONE
                mediaNextBtn.visibility = if (hasTrackControls) View.VISIBLE else View.GONE
                val progFrac = when {
                    quranPlaying -> {
                        val qp = QuranPlayerHolder.player
                        if (qp != null && qp.duration > 0L) (qp.currentPosition.toFloat() / qp.duration.toFloat()).coerceIn(0f, 1f) else -1f
                    }
                    ytMusicPlaying -> YouTubeMusicHolder.progressFraction
                    else -> -1f
                }
                if (progFrac >= 0f) {
                    (mediaProgressFill.layoutParams as LinearLayout.LayoutParams).weight = progFrac.coerceAtLeast(0.01f)
                    (mediaProgressRest.layoutParams as LinearLayout.LayoutParams).weight = (1f - progFrac).coerceAtLeast(0.01f)
                    mediaProgressTrack.requestLayout()
                    mediaProgressTrack.visibility = View.VISIBLE
                } else {
                    mediaProgressTrack.visibility = View.GONE
                }
                mediaBar.visibility = View.VISIBLE
            } else {
                bgStopBtn.visibility = View.GONE
                mediaBar.visibility = View.GONE
            }

            refreshMiddle()
            val now = System.currentTimeMillis()
            if (now - lastPrayerRefresh >= 30_000) {
                lastPrayerRefresh = now
                refreshPrayer()
            }
            handler.postDelayed(this, 3000)
        }
    }
    root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) { lastPrayerRefresh = 0L; tick.run() }
        override fun onViewDetachedFromWindow(v: View) { handler.removeCallbacks(tick) }
    })

    val updateWeather: (WeatherProvider.Weather?) -> Unit = { w ->
        setWeather(w)
        if (w != null) {
            weatherCornerTv.text = "${w.temp}°C"
            weatherCornerTv.setTextColor(accent)
            weatherCornerTv.visibility = View.VISIBLE
        } else {
            weatherCornerTv.visibility = View.GONE
        }
    }
    return CarHomeContent(frame, statusView, updateWeather)
}

internal const val HOME_DESIGN_HEIGHT_DP = 540

/**
 * Measures its single child at [designHeightPx] tall (and as wide as the
 * aspect ratio allows), then scales it uniformly to fill this view's height.
 * Touch input follows the scale automatically.
 */
@SuppressLint("ViewConstructor")
internal class FitHeightCanvas(context: Context, private val designHeightPx: Int) : FrameLayout(context) {
    private fun scale() = if (height > 0) height.toFloat() / designHeightPx else 1f

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(w, h)
        val child = getChildAt(0) ?: return
        val scale = if (h > 0) h.toFloat() / designHeightPx else 1f
        child.measure(
            MeasureSpec.makeMeasureSpec((w / scale).toInt(), MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(designHeightPx, MeasureSpec.EXACTLY),
        )
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val child = getChildAt(0) ?: return
        child.layout(0, 0, child.measuredWidth, child.measuredHeight)
        child.pivotX = 0f
        child.pivotY = 0f
        child.scaleX = scale()
        child.scaleY = scale()
    }
}

/**
 * Some fonts (Cairo especially) reserve far more room above and below the
 * glyphs than they draw, which makes big text push its neighbours apart.
 * Pulls [lp]'s top/bottom margins in by that unused room, measured from
 * [sample]'s actual glyph bounds, so only the ink takes up layout space.
 */
internal fun inkOnly(view: TextView, sample: String, lp: LinearLayout.LayoutParams): LinearLayout.LayoutParams {
    val fm = view.paint.fontMetrics
    val ink = android.graphics.Rect()
    view.paint.getTextBounds(sample, 0, sample.length, ink)
    lp.topMargin -= (ink.top - fm.ascent).toInt().coerceAtLeast(0)
    lp.bottomMargin -= (fm.descent - ink.bottom).toInt().coerceAtLeast(0)
    return lp
}

/** Two mint diamonds standing in for the clock's ":"; the row is trimmed to digit height, so they sit at its upper and lower quarters. */
@SuppressLint("ViewConstructor")
private class DiamondColon(context: Context, color: Int) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    private val path = Path()

    override fun onDraw(canvas: Canvas) {
        val r = width * 0.28f
        val cx = width / 2f
        for (fy in floatArrayOf(0.27f, 0.73f)) {
            val cy = height * fy
            path.reset()
            path.moveTo(cx, cy - r)
            path.lineTo(cx + r, cy)
            path.lineTo(cx, cy + r)
            path.lineTo(cx - r, cy)
            path.close()
            canvas.drawPath(path, paint)
        }
    }
}


private class AnalogClockView(context: Context, private val accent: Int) : View(context) {
    private val ringPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE
        strokeWidth = 5f
        color = accent
    }
    private val tickPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 3f
        color = Color.parseColor("#88FFFFFF")
    }
    private val hourPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 8f
        strokeCap = android.graphics.Paint.Cap.ROUND
        color = Color.WHITE
    }
    private val minPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 5f
        strokeCap = android.graphics.Paint.Cap.ROUND
        color = accent
    }
    private val ticker = object : Runnable {
        override fun run() {
            invalidate()
            postDelayed(this, 15_000L)
        }
    }
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        post(ticker)
    }
    override fun onDetachedFromWindow() {
        removeCallbacks(ticker)
        super.onDetachedFromWindow()
    }
    override fun onDraw(canvas: android.graphics.Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = (minOf(width, height) / 2f) - 8f
        if (r <= 0f) return
        canvas.drawCircle(cx, cy, r, ringPaint)
        for (i in 0 until 12) {
            val ang = Math.toRadians(i * 30.0)
            val x1 = cx + (r - 12f) * kotlin.math.sin(ang).toFloat()
            val y1 = cy - (r - 12f) * kotlin.math.cos(ang).toFloat()
            val x2 = cx + r * kotlin.math.sin(ang).toFloat()
            val y2 = cy - r * kotlin.math.cos(ang).toFloat()
            canvas.drawLine(x1, y1, x2, y2, tickPaint)
        }
        val cal = java.util.Calendar.getInstance()
        val m = cal.get(java.util.Calendar.MINUTE)
        val h = (cal.get(java.util.Calendar.HOUR) % 12) + m / 60f
        val ha = Math.toRadians(h * 30.0)
        val ma = Math.toRadians(m * 6.0)
        canvas.drawLine(cx, cy, cx + r * 0.52f * kotlin.math.sin(ha).toFloat(), cy - r * 0.52f * kotlin.math.cos(ha).toFloat(), hourPaint)
        canvas.drawLine(cx, cy, cx + r * 0.78f * kotlin.math.sin(ma).toFloat(), cy - r * 0.78f * kotlin.math.cos(ma).toFloat(), minPaint)
    }
}
