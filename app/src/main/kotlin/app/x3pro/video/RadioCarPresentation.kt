package app.x3pro.video

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import app.x3pro.R
import app.x3pro.i18n.AppFonts
import app.x3pro.radio.RadioApi
import app.x3pro.radio.RadioCache
import app.x3pro.radio.RadioCountry
import app.x3pro.radio.RadioFavorites
import app.x3pro.radio.RadioStation
import app.x3pro.settings.AppSettings

/**
 * Car-side internet-radio screen (Radio-Browser catalogue) with a large
 * driver-side Favorites button and persistent station favorites.
 */
class RadioCarPresentation(
    context: Context,
    display: Display,
    onExit: () -> Unit,
) : CarScreenPresentation(context, display, onExit) {

    private var content: RadioContent? = null

    override fun onNavBack(): Boolean = content?.back?.invoke() ?: false

    override val showVoiceDock: Boolean get() = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val context = app.x3pro.i18n.AppLanguage.uiContext(this.context)
        content = buildRadioContent(context).also { setContentView(app.x3pro.i18n.AppLanguage.directed(it.root, context)) }
    }

    override fun onStop() {
        content?.destroy()
        content = null
        super.onStop()
    }
}


object RadioPlayerHolder {
    var player: ExoPlayer? = null
    var stationName: String? = null
    var stationUrl: String? = null

    fun isPlaying(): Boolean = player?.isPlaying == true

    /** True while a station is loaded and meant to play (also while buffering / paused by focus loss). */
    fun isActive(): Boolean = player?.playWhenReady == true

    /** Safe from any thread: ExoPlayer must be released on the main (application) looper. */
    fun stop() {
        val p = player
        player = null
        stationName = null
        stationUrl = null
        if (p == null) return
        if (Looper.myLooper() == Looper.getMainLooper()) runCatching { p.release() }
        else Handler(Looper.getMainLooper()).post { runCatching { p.release() } }
    }
}

class RadioContent(
    val root: View,
    /** Car nav bar Back: true if handled, false at the root list. */
    val back: () -> Boolean = { false },
    private val onDestroy: () -> Unit,
) {
    fun destroy() = onDestroy()
}

@SuppressLint("SetTextI18n")
fun buildRadioContent(context: Context): RadioContent {
    fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics).toInt()
    val main = Handler(Looper.getMainLooper())
    val icons = IconLoader()
    val audio = CarAudioRouter(context)
    val accent = AppSettings.carAccentColor(context)

    val root = FrameLayout(context).apply { setBackgroundColor(Color.parseColor("#0A0F12")) }

    // --- audio player (radio is audio only; no video surface) ---
    var currentStation: RadioStation? = null
    var errorListener: Player.Listener? = null
    var currentUrl: String? = RadioPlayerHolder.stationUrl
    var currentCountry: RadioCountry? = null
    var showingFavorites = false
    val mediaSourceFactory = DefaultMediaSourceFactory(
        DefaultHttpDataSource.Factory().setUserAgent("X3Pro/1.0").setAllowCrossProtocolRedirects(true),
    )

    // --- list + status ---
    val adapter = RowAdapter(icons) { dp(it) }
    val recycler = RecyclerView(context).apply {
        layoutManager = LinearLayoutManager(context)
        this.adapter = adapter
        setHasFixedSize(true)
    }
    val status = TextView(context).apply {
        setTextColor(Color.parseColor("#C9D3DA"))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        setPadding(dp(16), dp(24), dp(16), dp(24))
        typeface = AppFonts.regular(context)
        visibility = View.GONE
    }
    fun setStatus(text: String?) {
        if (text == null) { status.visibility = View.GONE } else {
            status.text = text; status.visibility = View.VISIBLE; adapter.submit(emptyList())
        }
    }
    fun render(rows: List<Row>) { setStatus(null); adapter.submit(rows) }

    // --- now-playing bar ---
    val nowPlaying = TextView(context).apply {
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        setPadding(dp(16), dp(14), dp(16), dp(14))
        typeface = AppFonts.regular(context)
    }
    val favNowBtn = TextView(context).apply {
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        typeface = AppFonts.bold(context)
        setPadding(dp(18), dp(10), dp(18), dp(10))
        isClickable = true
    }
    val stopBtn = TextView(context).apply {
        text = context.getString(R.string.car_stop)
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        typeface = AppFonts.regular(context)
        setPadding(dp(18), dp(10), dp(18), dp(10))
        isClickable = true
        background = GradientDrawable().apply { setColor(Color.parseColor("#B3000000")); cornerRadius = dp(22).toFloat() }
    }
    val nowPlayingBar = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(Color.parseColor("#12181D"))
        setPaddingRelative(dp(8), dp(6), dp(12), dp(6))
        visibility = View.GONE
        addView(nowPlaying, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(favNowBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = dp(10)
        })
        addView(stopBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    // Large driver-side Favorites button in the top header
    val headerTitle = TextView(context).apply {
        text = context.getString(R.string.car_radio_title)
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        typeface = AppFonts.bold(context)
        includeFontPadding = false
    }
    val driverFavBtn = TextView(context).apply {
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        typeface = AppFonts.bold(context)
        minWidth = dp(180)
        minHeight = dp(52)
        setPadding(dp(22), dp(10), dp(22), dp(10))
        isClickable = true
        includeFontPadding = false
    }

    fun updateFavButtonsUi() {
        val count = RadioFavorites.list(context).size
        if (showingFavorites) {
            headerTitle.text = "★ المفضلة ($count)"
            driverFavBtn.text = "← كل الدول"
            driverFavBtn.setTextColor(Color.BLACK)
            driverFavBtn.background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(accent)
            }
        } else {
            headerTitle.text = context.getString(R.string.car_radio_title)
            driverFavBtn.text = "★ المفضلة ($count)"
            driverFavBtn.setTextColor(accent)
            driverFavBtn.background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(Color.parseColor("#131C1A"))
                setStroke(dp(2), accent)
            }
        }

        val cur = currentStation
        if (cur != null) {
            val isFav = RadioFavorites.isFavorite(context, cur.url)
            favNowBtn.text = if (isFav) "★ في المفضلة" else "☆ إضافة للمفضلة"
            favNowBtn.setTextColor(if (isFav) Color.BLACK else accent)
            favNowBtn.background = GradientDrawable().apply {
                cornerRadius = dp(22).toFloat()
                setColor(if (isFav) accent else Color.parseColor("#131C1A"))
                setStroke(dp(1), accent)
            }
        }
    }

    var onBack: (() -> Unit)? = null
    var showCountries: () -> Unit = {}
    var showStations: (RadioCountry) -> Unit = {}
    var showFavorites: () -> Unit = {}

    fun refreshActiveList() {
        updateFavButtonsUi()
        when {
            showingFavorites -> showFavorites()
            currentCountry != null -> currentCountry?.let { showStations(it) }
        }
    }

    fun stopPlayer() {
        RadioPlayerHolder.stop()
        currentStation = null
        currentUrl = null
        nowPlayingBar.visibility = View.GONE
        refreshActiveList()
    }

    fun play(station: RadioStation) {
        if (station.url.isBlank()) return
        QuranPlayerHolder.stop(context)
        RadioPlayerHolder.stop()
        // applicationContext: the player now outlives this screen, so it must not pin a Presentation context.
        // Audio focus + becoming-noisy + network wake lock: the radio keeps playing in the background.
        val p = ExoPlayer.Builder(context.applicationContext)
            .setMediaSourceFactory(mediaSourceFactory)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        runCatching { p.setPreferredAudioDevice(audio.preferredDevice()) }
        errorListener?.let { old -> RadioPlayerHolder.player?.removeListener(old) }
        val l = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                // Dead stream: release it and say so, instead of showing "playing" forever.
                if (RadioPlayerHolder.player !== p) return
                RadioPlayerHolder.stop()
                currentUrl = null
                nowPlaying.text = "⚠  " + station.name + " — تعذر التشغيل"
                refreshActiveList()
            }
        }
        errorListener = l
        p.addListener(l)
        p.setMediaItem(MediaItem.fromUri(station.url)); p.prepare(); p.playWhenReady = true
        RadioPlayerHolder.player = p
        RadioPlayerHolder.stationName = station.name
        RadioPlayerHolder.stationUrl = station.url
        currentStation = station
        currentUrl = station.url
        nowPlaying.text = "▶  ${station.name}"
        nowPlayingBar.visibility = View.VISIBLE
        refreshActiveList()
    }

    stopBtn.setOnClickListener { stopPlayer() }
    favNowBtn.setOnClickListener {
        val s = currentStation ?: return@setOnClickListener
        RadioFavorites.toggle(context, s)
        refreshActiveList()
    }

    fun stationRows(stations: List<RadioStation>): List<Row> {
        val favUrls = RadioFavorites.list(context).mapTo(HashSet()) { it.url }
        return stations.map { s ->
            val sub = listOfNotNull(s.codec.ifBlank { null }, if (s.bitrate > 0) "${s.bitrate} kbps" else null).joinToString(" · ")
            val prefix = buildString {
                if (s.url == currentUrl) append("▶  ")
                if (s.url in favUrls) append("★ ")
            }
            Row(prefix + s.name, sub.ifBlank { null }, s.favicon) { play(s) }
        }
    }

    showFavorites = {
        showingFavorites = true
        currentCountry = null
        onBack = { showCountries() }
        updateFavButtonsUi()
        val favs = RadioFavorites.list(context)
        if (favs.isEmpty()) {
            setStatus("لا توجد محطات في المفضلة بعد.\nشغّل أي محطة واضغط على «☆ إضافة للمفضلة» لحفظها هنا.")
        } else {
            render(stationRows(favs))
        }
    }

    showStations = { country ->
        showingFavorites = false
        currentCountry = country
        onBack = { showCountries() }
        updateFavButtonsUi()
        val cached = RadioCache.stationsByCountry[country.code]
        if (cached != null) {
            if (cached.isEmpty()) setStatus(context.getString(R.string.car_radio_no_stations, country.name)) else render(stationRows(cached))
        } else {
            setStatus(context.getString(R.string.car_radio_loading_stations, country.name))
            Thread {
                val r = runCatching { RadioApi.stations(country.code) }
                main.post {
                    r.onSuccess {
                        RadioCache.stationsByCountry[country.code] = it
                        if (it.isEmpty()) setStatus(context.getString(R.string.car_radio_no_stations, country.name)) else render(stationRows(it))
                    }.onFailure { setStatus(context.getString(R.string.car_radio_load_stations_failed, it.message ?: "")) }
                }
            }.start()
        }
    }

    fun renderCountries(list: List<RadioCountry>) {
        render(list.map { c -> Row(c.name, context.resources.getQuantityString(R.plurals.car_radio_station_count, c.stationCount, c.stationCount), c.flagUrl) { showStations(c) } })
    }

    showCountries = {
        showingFavorites = false
        onBack = null
        currentCountry = null
        updateFavButtonsUi()
        val cached = RadioCache.countries
        if (cached != null) {
            renderCountries(cached)
        } else {
            setStatus(context.getString(R.string.car_radio_loading_countries))
            Thread {
                val r = runCatching { RadioApi.countries() }
                main.post {
                    r.onSuccess { RadioCache.countries = it; renderCountries(it) }
                        .onFailure { setStatus(context.getString(R.string.car_radio_load_countries_failed, it.message ?: "")) }
                }
            }.start()
        }
    }

    driverFavBtn.setOnClickListener {
        if (showingFavorites) showCountries() else showFavorites()
    }

    val header = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16), dp(10), dp(16), dp(10))
        setBackgroundColor(Color.parseColor("#060A0C"))
        // In RTL, first child appears on the Right and last child on the physical Left (driver side)
        addView(headerTitle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(driverFavBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    // --- assemble ---
    val listArea = FrameLayout(context).apply {
        addView(recycler, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        addView(status, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }
    val contentColumn = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(listArea, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        addView(nowPlayingBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }
    root.addView(contentColumn, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    addFrameTicker(root, 0xFF0A0F12.toInt())
    root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) { audio.start() }
        override fun onViewDetachedFromWindow(v: View) { audio.stop() }
    })

    if (RadioPlayerHolder.isPlaying()) {
        nowPlaying.text = "▶  ${RadioPlayerHolder.stationName ?: ""}"
        nowPlayingBar.visibility = View.VISIBLE
    }
    updateFavButtonsUi()
    showCountries()

    return RadioContent(root, back = { onBack?.let { it(); true } ?: false }) {
        // Playback continues in the background; only drop this screen's listener (it references our views).
        errorListener?.let { RadioPlayerHolder.player?.removeListener(it) }
        errorListener = null
        audio.stop()
        icons.shutdown()
    }
}
