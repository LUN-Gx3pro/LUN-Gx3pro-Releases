package app.x3pro.video

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import app.x3pro.R
import app.x3pro.i18n.AppFonts
import app.x3pro.quran.Moshaf
import app.x3pro.quran.QuranCatalog
import app.x3pro.quran.QuranFavorites
import app.x3pro.quran.QuranPrefs
import app.x3pro.quran.Reciter
import app.x3pro.quran.Surah
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

/**
 * Car-side Quran player. Start edge: a "now reciting" panel (8-point-star
 * medallion, surah name in Amiri, reciter, seek bar, big controls). End edge:
 * the library -- famous reciters or all of mp3quran.net's catalogue, then a
 * reciter's surahs (with a riwaya picker when they have several).
 *
 * Audio only: plays the whole recitation as a playlist (auto-advances to the
 * next surah, or repeats one), routed to the car over Bluetooth like radio.
 * Where you stopped is remembered and offered as "Continue listening".
 */
class QuranCarPresentation(
    context: Context,
    display: Display,
    onExit: () -> Unit,
) : CarScreenPresentation(context, display, onExit) {

    private var content: QuranContent? = null

    override fun onNavBack(): Boolean = content?.back?.invoke() ?: false

    override val showVoiceDock: Boolean get() = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Car windows get the system language otherwise -- see AppLanguage.uiContext.
        val context = app.x3pro.i18n.AppLanguage.uiContext(this.context)
        content = buildQuranContent(context).also { setContentView(app.x3pro.i18n.AppLanguage.directed(it.root, context)) }
    }

    override fun onStop() {
        content?.destroy()
        content = null
        super.onStop()
    }
}

object QuranPlayerHolder {
    var player: ExoPlayer? = null
    var reciter: Reciter? = null
    var moshaf: Moshaf? = null
    var activeListener: Player.Listener? = null

    fun saveNow(context: Context) {
        val p = player ?: return
        val r = reciter ?: return
        val m = moshaf ?: return
        val s = p.currentMediaItem?.mediaId?.toIntOrNull() ?: return
        QuranPrefs.saveLast(context, r.id, m.id, s, p.currentPosition)
    }

    /** True while a recitation is loaded and meant to play (also while buffering). */
    fun isActive(): Boolean = player?.let {
        it.playWhenReady && it.playbackState != Player.STATE_IDLE && it.playbackState != Player.STATE_ENDED
    } == true

    /** Safe from any thread: ExoPlayer is only touched on the main looper. */
    fun stop(context: Context) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            val appCtx = context.applicationContext
            Handler(Looper.getMainLooper()).post { stop(appCtx) }
            return
        }
        saveNow(context)
        activeListener?.let { player?.removeListener(it) }
        activeListener = null
        player?.release()
        player = null
    }
}

class QuranContent(
    val root: View,
    /** Car nav bar Back: surah list -> reciters; false at the reciters grid. */
    val back: () -> Boolean = { false },
    private val onDestroy: () -> Unit,
) {
    fun destroy() = onDestroy()
}

// Palette: AMOLED black + mint green accent (matching the car home screen).
private val Q_BG_TOP = Color.parseColor("#0B0D0E")
private val Q_BG_BOTTOM = Color.parseColor("#07090A")
private val Q_PANEL_TOP = Color.parseColor("#16191B")
private val Q_PANEL_BOTTOM = Color.parseColor("#101315")
private val Q_CARD = Color.parseColor("#16191B")
private val Q_CARD_PRESSED = Color.parseColor("#23282B")
private val Q_CARD_EDGE = Color.parseColor("#22272A")
private val Q_GOLD = Color.parseColor("#5ED3A8")
private val Q_GOLD_DEEP = Color.parseColor("#3C9BE8")
private val Q_GOLD_LIGHT = Color.parseColor("#8CE4C4")
private val Q_CREAM = Color.parseColor("#F1F3F4")
private val Q_MUTED = Color.parseColor("#9AA0A4")
private val Q_INK = Color.parseColor("#0B0D0E")

/** Medallion fills, picked per reciter so the grid isn't a wall of one colour. */
private val MEDALLION_FILLS = listOf(
    intArrayOf(Color.parseColor("#1D6B50"), Color.parseColor("#0C3527")),
    intArrayOf(Color.parseColor("#1E5E6B"), Color.parseColor("#0C2E36")),
    intArrayOf(Color.parseColor("#33467A"), Color.parseColor("#172345")),
    intArrayOf(Color.parseColor("#7A3446"), Color.parseColor("#3D1622")),
    intArrayOf(Color.parseColor("#7A5D2A"), Color.parseColor("#3D2C11")),
    intArrayOf(Color.parseColor("#55692B"), Color.parseColor("#2A3612")),
)

private const val BISMILLAH = "بِسْمِ ٱللَّهِ ٱلرَّحْمَٰنِ ٱلرَّحِيمِ"

@SuppressLint("SetTextI18n")
fun buildQuranContent(context: Context): QuranContent {
    fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics).toInt()
    fun dpf(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, context.resources.displayMetrics)
    val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
    val match = ViewGroup.LayoutParams.MATCH_PARENT
    val main = Handler(Looper.getMainLooper())
    val carAccent = app.x3pro.settings.AppSettings.carAccentColor(context)
    val lang = QuranCatalog.lang(context)
    val arabicUi = lang == "ar"
    val amiri = ResourcesCompat.getFont(context, R.font.amiri_regular) ?: Typeface.SERIF
    val amiriBold = ResourcesCompat.getFont(context, R.font.amiri_bold) ?: Typeface.create(Typeface.SERIF, Typeface.BOLD)
    val audio = CarAudioRouter(context)
    var alive = true

    fun text(sizeSp: Float, color: Int, face: Typeface = AppFonts.regular(context)) = TextView(context).apply {
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        typeface = face
        includeFontPadding = false
    }

    fun surahTitle(s: Surah) = if (arabicUi) "سورة ${s.arabic}" else s.arabic
    fun surahInfo(s: Surah): String {
        val place = context.getString(if (s.makki) R.string.car_quran_makki else R.string.car_quran_madani)
        val ayahs = context.resources.getQuantityString(R.plurals.car_quran_ayahs, s.ayahs, s.ayahs)
        return when (lang) {
            "ar" -> "$place · $ayahs"
            "fr" -> "${s.french} · $ayahs"
            else -> "${s.transliteration} · ${s.meaning}"
        }
    }
    fun reciterName(r: Reciter) = QuranCatalog.displayName(r, lang)

    val surahs = QuranCatalog.surahs(context)

    // ======================================================== root / layout
    val root = FrameLayout(context)
    root.addView(QuranBackgroundView(context), FrameLayout.LayoutParams(match, match))

    val columns = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        setPaddingRelative(dp(14), dp(14), dp(14), dp(14))
    }
    // Laid out on the car's ~540dp-tall design canvas and scaled to fit, so
    // shorter screens (the on-phone preview) keep the same proportions.
    root.addView(FitHeightCanvas(context, dp(HOME_DESIGN_HEIGHT_DP)).apply { addView(columns) }, FrameLayout.LayoutParams(match, match))

    // ===================================================== now-playing panel
    val panel = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(22), dp(18), dp(22), dp(16))
        background = PatternCardDrawable(dpf(28f), Q_PANEL_TOP, Q_PANEL_BOTTOM, dpf(1f), dpf(46f))
    }
    columns.addView(panel, LinearLayout.LayoutParams(0, match, 0.40f))

    val statusPill = text(13f, Q_GOLD, AppFonts.bold(context)).apply {
        gravity = Gravity.CENTER
        setPadding(dp(14), dp(5), dp(14), dp(5))
        background = GradientDrawable().apply {
            cornerRadius = dpf(999f)
            setColor(Color.argb(60, 0, 0, 0))
            setStroke(dp(1), Color.argb(110, 227, 197, 107))
        }
    }
    // Star: favourite the surah that is playing (with its reciter / recitation) in one tap.
    val panelFav = text(28f, Q_MUTED, AppFonts.bold(context)).apply {
        text = "☆"
        gravity = Gravity.CENTER
        minimumWidth = dp(48)
        minimumHeight = dp(48)
        isClickable = true
        visibility = View.INVISIBLE
    }
    val pillRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(statusPill, LinearLayout.LayoutParams(wrap, wrap))
        addView(panelFav, LinearLayout.LayoutParams(wrap, wrap).apply { marginStart = dp(6) })
    }
    panel.addView(pillRow, LinearLayout.LayoutParams(wrap, wrap))

    // The medallion takes whatever height is left, so the controls below always fit
    // (Amiri's tall line box makes the text block's height vary by font/scale).
    val medallion = StarMedallion(context, amiriBold, big = true)
    panel.addView(medallion, LinearLayout.LayoutParams(match, 0, 1f).apply { topMargin = dp(6); bottomMargin = dp(4) })

    val surahName = text(34f, Q_CREAM, amiriBold).apply {
        gravity = Gravity.CENTER
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setShadowLayer(dpf(10f), 0f, 0f, Color.argb(90, 227, 197, 107))
    }
    panel.addView(surahName, LinearLayout.LayoutParams(match, wrap))
    val surahSub = text(15f, Q_MUTED).apply { gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    panel.addView(surahSub, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(2) })

    // Ornamental divider: line · diamond · line
    panel.addView(OrnamentDivider(context), LinearLayout.LayoutParams(dp(180), dp(14)).apply { topMargin = dp(8); bottomMargin = dp(6) })

    val reciterLine = text(18f, Q_GOLD, AppFonts.bold(context)).apply { gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    panel.addView(reciterLine, LinearLayout.LayoutParams(match, wrap))
    val moshafLine = text(13f, Q_MUTED).apply { gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    panel.addView(moshafLine, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(4); bottomMargin = dp(6) })

    // Progress (always LTR: elapsed on the left, like every media QuranPlayerHolder.player).
    val seek = SeekView(context)
    val elapsed = text(13f, Q_MUTED, AppFonts.regular(context)).apply { fontFeatureSettings = "tnum" }
    val total = text(13f, Q_MUTED, AppFonts.regular(context)).apply { fontFeatureSettings = "tnum"; gravity = Gravity.END }
    val progressBox = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        addView(seek, LinearLayout.LayoutParams(match, dp(30)))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(elapsed, LinearLayout.LayoutParams(0, wrap, 1f))
            addView(total, LinearLayout.LayoutParams(0, wrap, 1f))
        }, LinearLayout.LayoutParams(match, wrap))
    }
    panel.addView(progressBox, LinearLayout.LayoutParams(match, wrap))

    // Controls: repeat · previous · PLAY · next · go-to-reciter (also LTR).
    val repeatBtn = GlyphView(context, Glyph.REPEAT, Q_MUTED)
    val prevBtn = GlyphView(context, Glyph.PREV, Q_CREAM, circle = Color.argb(60, 0, 0, 0), ring = Q_CARD_EDGE)
    val playBtn = GlyphView(context, Glyph.PLAY, Q_INK, gradient = intArrayOf(Q_GOLD_LIGHT, Q_GOLD, Q_GOLD_DEEP))
    val nextBtn = GlyphView(context, Glyph.NEXT, Q_CREAM, circle = Color.argb(60, 0, 0, 0), ring = Q_CARD_EDGE)
    val listBtn = GlyphView(context, Glyph.LIST, Q_MUTED)
    val controls = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        addView(repeatBtn, LinearLayout.LayoutParams(dp(46), dp(46)))
        addView(prevBtn, LinearLayout.LayoutParams(dp(56), dp(56)).apply { marginStart = dp(12) })
        addView(playBtn, LinearLayout.LayoutParams(dp(74), dp(74)).apply { marginStart = dp(16); marginEnd = dp(16) })
        addView(nextBtn, LinearLayout.LayoutParams(dp(56), dp(56)).apply { marginEnd = dp(12) })
        addView(listBtn, LinearLayout.LayoutParams(dp(46), dp(46)))
    }
    panel.addView(controls, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(4) })

    // ============================================================= library
    val library = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    columns.addView(library, LinearLayout.LayoutParams(0, match, 0.60f).apply { marginStart = dp(18) })

    val header = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val titleCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    val title = text(30f, Q_GOLD, amiriBold).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; includeFontPadding = true }
    val subtitle = text(14f, Q_MUTED).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    titleCol.addView(title, LinearLayout.LayoutParams(wrap, wrap))
    titleCol.addView(subtitle, LinearLayout.LayoutParams(wrap, wrap))
    header.addView(titleCol, LinearLayout.LayoutParams(0, wrap, 1f))

    // Segmented tabs: Famous | All
    fun segment(label: String) = text(15f, Q_CREAM, AppFonts.bold(context)).apply {
        text = label
        gravity = Gravity.CENTER
        setPadding(dp(18), dp(10), dp(18), dp(10))
        isClickable = true
    }
    val tabFeatured = segment(context.getString(R.string.car_quran_tab_featured))
    val tabAll = segment(context.getString(R.string.car_quran_tab_all))
    val tabs = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(dp(4), dp(4), dp(4), dp(4))
        background = GradientDrawable().apply {
            cornerRadius = dpf(999f)
            setColor(Color.argb(110, 0, 0, 0))
            setStroke(dp(1), Q_CARD_EDGE)
        }
        addView(tabFeatured)
        addView(tabAll, LinearLayout.LayoutParams(wrap, wrap).apply { marginStart = dp(4) })
    }
    header.addView(tabs, LinearLayout.LayoutParams(wrap, wrap).apply { marginStart = dp(12) })
    // Driver side: in the RTL layout the last header child sits at the physical left.
    val favTab = text(15f, Q_CREAM, AppFonts.bold(context)).apply {
        text = "★  " + context.getString(R.string.car_quran_favorites)
        gravity = Gravity.CENTER
        minimumHeight = dp(48)
        setPadding(dp(18), dp(10), dp(18), dp(10))
        isClickable = true
    }
    header.addView(favTab, LinearLayout.LayoutParams(wrap, wrap).apply { marginStart = dp(10) })
    library.addView(header, LinearLayout.LayoutParams(match, wrap))

    // Riwaya chips (only for a reciter with several recitations).
    val chipRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
    val chipScroll = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        addView(chipRow)
        visibility = View.GONE
    }
    library.addView(chipScroll, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(10) })

    val adapter = QuranGridAdapter(context, amiri, amiriBold) { dp(it) }
    val grid = GridLayoutManager(context, 2)
    val recycler = RecyclerView(context).apply {
        layoutManager = grid
        this.adapter = adapter
        clipToPadding = false
        setPadding(0, dp(6), 0, dp(6))
        itemAnimator = null
        isVerticalFadingEdgeEnabled = true
        setFadingEdgeLength(dp(24))
    }
    library.addView(recycler, LinearLayout.LayoutParams(match, 0, 1f).apply { topMargin = dp(8) })

    // ============================================================== QuranPlayerHolder.player

    var errorText: String? = null
    var showingFavorites = false
    var showFavorites: () -> Unit = {}
    var lastSaved = 0L
    val mediaSourceFactory = DefaultMediaSourceFactory(
        DefaultHttpDataSource.Factory().setUserAgent("X3Pro/1.0").setAllowCrossProtocolRedirects(true),
    )

    // What "Continue listening" would resume, when nothing is loaded yet.
    var resume: QuranPrefs.Last? = QuranPrefs.last(context)
    fun resumeReciter() = resume?.let { QuranCatalog.reciter(context, it.reciterId) }
    fun resumeMoshaf(r: Reciter) = resume?.let { r.moshaf(it.moshafId) } ?: r.defaultMoshaf

    fun playingSurah(): Int? = QuranPlayerHolder.player?.currentMediaItem?.mediaId?.toIntOrNull()

    fun saveNow() {
        val p = QuranPlayerHolder.player ?: return
        val r = QuranPlayerHolder.reciter ?: return
        val m = QuranPlayerHolder.moshaf ?: return
        val s = playingSurah() ?: return
        QuranPrefs.saveLast(context, r.id, m.id, s, p.currentPosition)
        resume = QuranPrefs.last(context)
        lastSaved = System.currentTimeMillis()
    }

    // Library + panel refreshers are mutually recursive with playback; assigned below.
    var refreshPanel: () -> Unit = {}
    var refreshLibrary: () -> Unit = {}

    val listener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            errorText = null
            saveNow(); refreshPanel(); refreshLibrary()
        }
        override fun onIsPlayingChanged(isPlaying: Boolean) { refreshPanel() }
        override fun onPlaybackStateChanged(playbackState: Int) { refreshPanel() }
        override fun onPlayerError(error: PlaybackException) {
            errorText = context.getString(R.string.car_quran_play_error)
            refreshPanel()
        }
    }

    fun play(r: Reciter, m: Moshaf, surah: Int, positionMs: Long = 0L) {
        val existing = QuranPlayerHolder.player
        if (existing != null && QuranPlayerHolder.reciter?.id == r.id && QuranPlayerHolder.moshaf?.id == m.id) {
            val idx = m.surahs.indexOf(surah)
            if (idx >= 0) {
                errorText = null
                existing.seekTo(idx, positionMs)
                if (existing.playbackState == Player.STATE_IDLE) existing.prepare()
                existing.play()
                refreshPanel(); refreshLibrary()
                return
            }
        }
        RadioPlayerHolder.stop()
        YouTubeMusicHolder.pause()
        saveNow()
        existing?.release()
        val p = ExoPlayer.Builder(context.applicationContext)
            .setMediaSourceFactory(mediaSourceFactory)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
        runCatching { p.setPreferredAudioDevice(audio.preferredDevice()) }
        val items = m.surahs.map { n -> MediaItem.Builder().setUri(m.url(n)).setMediaId(n.toString()).build() }
        val start = m.surahs.indexOf(surah).coerceAtLeast(0)
        p.setMediaItems(items, start, positionMs.coerceAtLeast(0L))
        p.repeatMode = if (QuranPrefs.repeatSurah(context)) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        QuranPlayerHolder.activeListener?.let { p.removeListener(it) }
        QuranPlayerHolder.activeListener = listener
        p.addListener(listener)
        p.prepare()
        p.playWhenReady = true
        QuranPlayerHolder.player = p
        QuranPlayerHolder.reciter = r
        QuranPlayerHolder.moshaf = m
        errorText = null
        saveNow()
        refreshPanel(); refreshLibrary()
    }

    fun togglePlay() {
        val p = QuranPlayerHolder.player
        if (p == null) {
            val r = resumeReciter() ?: return
            val last = resume ?: return
            play(r, resumeMoshaf(r), last.surah, last.positionMs)
            return
        }
        when {
            p.isPlaying -> p.pause()
            p.playbackState == Player.STATE_ENDED -> { p.seekTo(0, 0L); p.play() }
            else -> { if (p.playbackState == Player.STATE_IDLE) p.prepare(); errorText = null; p.play() }
        }
        refreshPanel()
    }

    fun skip(forward: Boolean) {
        val p = QuranPlayerHolder.player
        if (p == null) {
            // Nothing loaded: step from the remembered surah.
            val r = resumeReciter() ?: return
            val m = resumeMoshaf(r)
            val idx = m.surahs.indexOf(resume?.surah ?: return)
            val target = m.surahs.getOrNull(if (forward) idx + 1 else idx - 1) ?: return
            play(r, m, target)
            return
        }
        errorText = null
        if (forward) {
            if (p.hasNextMediaItem()) p.seekToNextMediaItem()
        } else {
            if (p.currentPosition > 4000 || !p.hasPreviousMediaItem()) p.seekTo(0L) else p.seekToPreviousMediaItem()
        }
        if (p.playbackState == Player.STATE_IDLE) p.prepare()
        p.play()
    }

    fun stopPlayer() {
        saveNow()
        QuranPlayerHolder.activeListener?.let { QuranPlayerHolder.player?.removeListener(it) }
        QuranPlayerHolder.activeListener = null
    }

    playBtn.setOnClickListener { togglePlay() }
    prevBtn.setOnClickListener { skip(false) }
    nextBtn.setOnClickListener { skip(true) }
    repeatBtn.setOnClickListener {
        val on = !QuranPrefs.repeatSurah(context)
        QuranPrefs.setRepeatSurah(context, on)
        QuranPlayerHolder.player?.repeatMode = if (on) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        refreshPanel()
    }
    panelFav.setOnClickListener {
        val r = QuranPlayerHolder.reciter ?: resumeReciter() ?: return@setOnClickListener
        val m = QuranPlayerHolder.moshaf ?: resumeMoshaf(r)
        val n = playingSurah() ?: resume?.surah ?: return@setOnClickListener
        QuranFavorites.toggleSurah(context, r.id, m.id, n)
        refreshPanel()
        if (showingFavorites) showFavorites() else refreshLibrary()
    }
    seek.onSeek = { fraction ->
        val p = QuranPlayerHolder.player
        if (p != null && p.duration > 0) p.seekTo((p.duration * fraction).toLong())
    }

    refreshPanel = refresh@{
        val p = QuranPlayerHolder.player
        val r = QuranPlayerHolder.reciter ?: resumeReciter()
        val m = QuranPlayerHolder.moshaf ?: r?.let { resumeMoshaf(it) }
        val surahNo = playingSurah() ?: resume?.surah
        val s = surahNo?.let { surahs.getOrNull(it - 1) }
        val repeatOn = QuranPrefs.repeatSurah(context)
        repeatBtn.setTint(if (repeatOn) Q_GOLD else Q_MUTED)
        repeatBtn.badge = repeatOn

        if (r == null || m == null || s == null) {
            // First visit: a calm welcome with the basmala.
            statusPill.visibility = View.INVISIBLE
            panelFav.visibility = View.INVISIBLE
            medallion.set(null, "ﷲ", 0)
            surahName.text = BISMILLAH
            surahName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
            surahSub.text = context.getString(R.string.car_quran_choose)
            reciterLine.text = ""
            moshafLine.text = ""
            progressBox.visibility = View.INVISIBLE
            controls.alpha = 0.35f
            playBtn.glyph = Glyph.PLAY
            return@refresh
        }
        controls.alpha = 1f
        progressBox.visibility = View.VISIBLE
        surahName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 34f)
        medallion.set(s.number.toString(), null, r.id)
        surahName.text = surahTitle(s)
        surahSub.text = surahInfo(s)
        reciterLine.text = reciterName(r)
        moshafLine.text = m.name(lang)

        val buffering = p?.playbackState == Player.STATE_BUFFERING && p.playWhenReady
        statusPill.visibility = View.VISIBLE
        val favNow = QuranFavorites.isSurah(context, r.id, m.id, s.number)
        panelFav.visibility = View.VISIBLE
        panelFav.text = if (favNow) "★" else "☆"
        panelFav.setTextColor(if (favNow) Q_GOLD else Q_MUTED)
        statusPill.text = when {
            errorText != null -> errorText
            p == null -> context.getString(R.string.car_quran_continue)
            buffering -> context.getString(R.string.car_quran_buffering)
            p.isPlaying -> "●  " + context.getString(R.string.car_quran_now_playing)
            else -> context.getString(R.string.car_quran_paused)
        }
        statusPill.setTextColor(if (errorText != null) Color.parseColor("#F2A38F") else Q_GOLD)
        playBtn.glyph = if (p != null && p.playWhenReady && p.playbackState != Player.STATE_ENDED && errorText == null) Glyph.PAUSE else Glyph.PLAY
        medallion.spinning = p?.isPlaying == true
        val idx = m.surahs.indexOf(s.number)
        prevBtn.alpha = if (idx > 0 || (p?.currentPosition ?: 0) > 4000) 1f else 0.4f
        nextBtn.alpha = if (idx in 0 until m.surahs.size - 1) 1f else 0.4f

        val dur = p?.duration?.takeIf { it > 0 && it != C.TIME_UNSET }
        val pos = p?.currentPosition ?: resume?.positionMs ?: 0L
        elapsed.text = formatTime(pos)
        total.text = dur?.let { formatTime(it) } ?: "--:--"
        if (!seek.dragging) seek.fraction = if (dur != null) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f
    }

    // ============================================================ browsing
    var showingReciter: Reciter? = null
    var showingMoshaf: Moshaf? = null
    var showAll = QuranPrefs.showAll(context)

    fun styleTabs() {
        fun style(tv: TextView, on: Boolean) {
            tv.setTextColor(if (on) Q_INK else Q_CREAM)
            tv.background = if (on) GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Q_GOLD_LIGHT, Q_GOLD, Q_GOLD_DEEP)).apply { cornerRadius = dpf(999f) } else null
        }
        style(tabFeatured, !showAll && !showingFavorites)
        style(tabAll, showAll && !showingFavorites)
        favTab.setTextColor(if (showingFavorites) Q_INK else Q_GOLD_LIGHT)
        favTab.background = if (showingFavorites) GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Q_GOLD_LIGHT, Q_GOLD, Q_GOLD_DEEP)).apply { cornerRadius = dpf(999f) }
        else GradientDrawable().apply { cornerRadius = dpf(999f); setColor(Color.argb(110, 0, 0, 0)); setStroke(dp(1), Q_GOLD_DEEP) }
    }

    fun setSpans(minDp: Int, maxSpans: Int = 2) {
        val w = recycler.width.takeIf { it > 0 } ?: return
        val spans = (w / dp(minDp)).coerceIn(1, maxSpans)
        if (grid.spanCount != spans) grid.spanCount = spans
    }

    var showReciter: (Reciter, Moshaf) -> Unit = { _, _ -> }

    fun showReciters() {
        showingFavorites = false
        showingReciter = null
        showingMoshaf = null
        chipScroll.visibility = View.GONE
        tabs.visibility = View.VISIBLE
        // The Arabic title is the ornament in every language; the subtitle carries the translation.
        title.text = "القرآن الكريم"
        title.typeface = amiriBold
        val list = if (showAll) QuranCatalog.all(context) else QuranCatalog.featured(context)
        val count = context.resources.getQuantityString(R.plurals.car_quran_reciters, list.size, list.size)
        subtitle.text = if (arabicUi) count else "${context.getString(R.string.car_quran_title)} · $count"
        styleTabs()
        setSpans(250, 2)
        adapter.submit(list.map { r ->
            val sub = if (r.moshafs.size > 1) context.resources.getQuantityString(R.plurals.car_quran_recitations, r.moshafs.size, r.moshafs.size)
            else r.moshafs.first().name(lang)
            QuranGridAdapter.Item.ReciterItem(r, reciterName(r), sub)
        })
        recycler.scrollToPosition(0)
    }

    showReciter = { r, m ->
        showingFavorites = false
        showingReciter = r
        showingMoshaf = m
        tabs.visibility = View.GONE
        title.text = reciterName(r)
        title.typeface = if (arabicUi) amiriBold else AppFonts.bold(context)
        subtitle.text = context.resources.getQuantityString(R.plurals.car_quran_surahs, m.surahs.size, m.surahs.size) + " · " + m.name(lang)
        chipRow.removeAllViews()
        if (r.moshafs.size > 1) {
            chipScroll.visibility = View.VISIBLE
            r.moshafs.forEachIndexed { i, mo ->
                val on = mo.id == m.id
                chipRow.addView(text(14f, if (on) Q_INK else Q_CREAM, AppFonts.bold(context)).apply {
                    text = mo.name(lang)
                    setPadding(dp(16), dp(9), dp(16), dp(9))
                    isClickable = true
                    background = if (on) GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Q_GOLD_LIGHT, Q_GOLD, Q_GOLD_DEEP)).apply { cornerRadius = dpf(999f) }
                    else GradientDrawable().apply { cornerRadius = dpf(999f); setColor(Q_CARD); setStroke(dp(1), Q_CARD_EDGE) }
                    setOnClickListener { if (!on) showReciter(r, mo) }
                }, LinearLayout.LayoutParams(wrap, wrap).apply { if (i > 0) marginStart = dp(8) })
            }
        } else {
            chipScroll.visibility = View.GONE
        }
        setSpans(220, 2)
        adapter.submit(m.surahs.mapNotNull { n -> surahs.getOrNull(n - 1) }.map { s ->
            QuranGridAdapter.Item.SurahItem(s, surahTitle(s), surahInfo(s))
        })
        // Land on the surah that's playing, if it's this recitation.
        val playingIdx = if (QuranPlayerHolder.reciter?.id == r.id && QuranPlayerHolder.moshaf?.id == m.id) playingSurah()?.let { m.surahs.indexOf(it) } else null
        recycler.scrollToPosition((playingIdx ?: 0).coerceAtLeast(0))
    }

    showFavorites = {
        showingFavorites = true
        showingReciter = null
        showingMoshaf = null
        chipScroll.visibility = View.GONE
        tabs.visibility = View.VISIBLE
        title.text = "القرآن الكريم"
        title.typeface = amiriBold
        val favSurahs = QuranFavorites.surahs(context).mapNotNull { f ->
            val r = QuranCatalog.reciter(context, f.reciterId) ?: return@mapNotNull null
            val m = r.moshafs.firstOrNull { it.id == f.moshafId } ?: return@mapNotNull null
            val su = surahs.getOrNull(f.surah - 1) ?: return@mapNotNull null
            QuranGridAdapter.Item.FavSurahItem(r, m, su, surahTitle(su), reciterName(r) + " · " + m.name(lang))
        }
        val favReciters = QuranFavorites.reciters(context).mapNotNull { id -> QuranCatalog.reciter(context, id) }
        val items = favSurahs + favReciters.map { r ->
            val sub = if (r.moshafs.size > 1) context.resources.getQuantityString(R.plurals.car_quran_recitations, r.moshafs.size, r.moshafs.size)
            else r.moshafs.first().name(lang)
            QuranGridAdapter.Item.ReciterItem(r, reciterName(r), sub)
        }
        subtitle.text = if (items.isEmpty()) context.getString(R.string.car_quran_favorites_hint)
        else context.getString(R.string.car_quran_favorites) + " · " +
            context.resources.getQuantityString(R.plurals.car_quran_surahs, favSurahs.size, favSurahs.size) + " · " +
            context.resources.getQuantityString(R.plurals.car_quran_reciters, favReciters.size, favReciters.size)
        styleTabs()
        setSpans(250, 2)
        adapter.submit(items)
        recycler.scrollToPosition(0)
    }

    adapter.isFavorite = { item ->
        when (item) {
            is QuranGridAdapter.Item.ReciterItem -> QuranFavorites.isReciter(context, item.reciter.id)
            is QuranGridAdapter.Item.SurahItem -> {
                val r = showingReciter; val m = showingMoshaf
                r != null && m != null && QuranFavorites.isSurah(context, r.id, m.id, item.surah.number)
            }
            is QuranGridAdapter.Item.FavSurahItem -> true
        }
    }
    adapter.onStar = { item ->
        when (item) {
            is QuranGridAdapter.Item.ReciterItem -> QuranFavorites.toggleReciter(context, item.reciter.id)
            is QuranGridAdapter.Item.SurahItem -> {
                val r = showingReciter; val m = showingMoshaf
                if (r != null && m != null) QuranFavorites.toggleSurah(context, r.id, m.id, item.surah.number)
            }
            is QuranGridAdapter.Item.FavSurahItem -> QuranFavorites.toggleSurah(context, item.reciter.id, item.moshaf.id, item.surah.number)
        }
        // In the favourites list an un-starred card disappears; elsewhere just repaint the stars.
        if (showingFavorites) showFavorites() else adapter.refreshHighlights()
        refreshPanel()
    }

    refreshLibrary = {
        adapter.playing = { item ->
            when (item) {
                is QuranGridAdapter.Item.FavSurahItem ->
                    item.reciter.id == QuranPlayerHolder.reciter?.id && item.moshaf.id == QuranPlayerHolder.moshaf?.id && item.surah.number == playingSurah()
                is QuranGridAdapter.Item.ReciterItem -> item.reciter.id == QuranPlayerHolder.reciter?.id
                is QuranGridAdapter.Item.SurahItem ->
                    showingReciter?.id == QuranPlayerHolder.reciter?.id && showingMoshaf?.id == QuranPlayerHolder.moshaf?.id && item.surah.number == playingSurah()
            }
        }
        adapter.refreshHighlights()
    }

    adapter.onTap = { item ->
        when (item) {
            is QuranGridAdapter.Item.ReciterItem -> {
                val r = item.reciter
                val m = if (QuranPlayerHolder.reciter?.id == r.id) QuranPlayerHolder.moshaf ?: r.defaultMoshaf
                else if (resume?.reciterId == r.id) resumeMoshaf(r) else r.defaultMoshaf
                showReciter(r, m)
                refreshLibrary()
            }
            is QuranGridAdapter.Item.SurahItem -> {
                val r = showingReciter
                val m = showingMoshaf
                if (r != null && m != null) play(r, m, item.surah.number)
            }
            // One tap: play that surah with the reciter / recitation it was starred on.
            is QuranGridAdapter.Item.FavSurahItem -> play(item.reciter, item.moshaf, item.surah.number)
        }
    }

    favTab.setOnClickListener { showFavorites(); refreshLibrary() }
    tabFeatured.setOnClickListener { if (showAll || showingFavorites) { showAll = false; QuranPrefs.setShowAll(context, false); showReciters(); refreshLibrary() } }
    tabAll.setOnClickListener { if (!showAll || showingFavorites) { showAll = true; QuranPrefs.setShowAll(context, true); showReciters(); refreshLibrary() } }
    listBtn.setOnClickListener {
        val r = QuranPlayerHolder.reciter ?: resumeReciter() ?: return@setOnClickListener
        showReciter(r, QuranPlayerHolder.moshaf ?: resumeMoshaf(r))
        refreshLibrary()
    }

    // Spans depend on the list's width, known only after layout.
    recycler.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or_, ob ->
        if (r - l != or_ - ol) main.post { setSpans(if (showingReciter != null) 220 else 250, 2) }
        val availH = (b - t - recycler.paddingTop - recycler.paddingBottom).coerceAtLeast(0)
        if (availH > 0 && (b - t != ob - ot)) {
            val rowH = (availH / 4) - dp(10)
            if (rowH >= dp(72) && kotlin.math.abs(adapter.surahRowHeightPx - rowH) > dp(2)) {
                adapter.surahRowHeightPx = rowH
                main.post { adapter.notifyDataSetChanged() }
            }
        }
    }

    // ============================================================== tick
    val tick = object : Runnable {
        override fun run() {
            if (!alive) return
            val p = QuranPlayerHolder.player
            if (p != null) {
                refreshPanel()
                if (p.isPlaying && System.currentTimeMillis() - lastSaved > 2000) saveNow()
            }
            main.postDelayed(this, 500)
        }
    }

    root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) { audio.start(); main.post(tick) }
        override fun onViewDetachedFromWindow(v: View) { audio.stop(); main.removeCallbacks(tick) }
    })
    root.setBackgroundColor(app.x3pro.settings.AppSettings.carBgColor(context))
    addFrameTicker(root, app.x3pro.settings.AppSettings.carBgColor(context))

    QuranPlayerHolder.player?.let {
        QuranPlayerHolder.activeListener?.let { old -> it.removeListener(old) }
        QuranPlayerHolder.activeListener = listener
        it.addListener(listener)
    }
    showReciters()
    refreshPanel()
    refreshLibrary()

    // Pick up new reciters / servers in the background (at most daily).
    QuranCatalog.refreshAsync(context) {
        main.post { if (alive && showingReciter == null && !showingFavorites) { showReciters(); refreshLibrary() } }
    }

    return QuranContent(root, back = {
        if (showingReciter != null || showingFavorites) { showReciters(); refreshLibrary(); true } else false
    }) {
        alive = false
        main.removeCallbacks(tick)
        stopPlayer()
        audio.stop()
    }
}

private fun formatTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, sec) else String.format(Locale.ROOT, "%d:%02d", m, sec)
}

// ===================================================================== grid

/** Reciter cards (medallion + name) and surah cards (star number + Amiri name). */
private class QuranGridAdapter(
    private val context: Context,
    private val amiri: Typeface,
    private val amiriBold: Typeface,
    private val dp: (Int) -> Int,
) : RecyclerView.Adapter<QuranGridAdapter.VH>() {

    sealed class Item {
        class ReciterItem(val reciter: Reciter, val title: String, val subtitle: String) : Item()
        class SurahItem(val surah: Surah, val title: String, val subtitle: String) : Item()
        /** A starred surah together with the reciter / recitation it was starred on. */
        class FavSurahItem(val reciter: Reciter, val moshaf: Moshaf, val surah: Surah, val title: String, val subtitle: String) : Item()
    }

    var onTap: (Item) -> Unit = {}
    var onStar: (Item) -> Unit = {}
    var isFavorite: (Item) -> Boolean = { false }
    var playing: (Item) -> Boolean = { false }
    var surahRowHeightPx: Int = dp(88)
    private var items: List<Item> = emptyList()

    @SuppressLint("NotifyDataSetChanged")
    fun submit(list: List<Item>) { items = list; notifyDataSetChanged() }

    fun refreshHighlights() = notifyItemRangeChanged(0, items.size, PAYLOAD_HIGHLIGHT)

    override fun getItemCount() = items.size
    override fun getItemViewType(position: Int) = if (items[position] is Item.ReciterItem) 0 else 1 // surah + favourite-surah share a layout

    class VH(val root: LinearLayout, val badge: StarMedallion, val title: TextView, val subtitle: TextView, val eq: EqualizerView, val star: TextView) : RecyclerView.ViewHolder(root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val reciter = viewType == 0
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPaddingRelative(dp(12), dp(8), dp(12), dp(8))
            isClickable = true
            layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, if (reciter) dp(92) else surahRowHeightPx).apply {
                setMargins(dp(5), dp(5), dp(5), dp(5))
            }
        }
        val badge = StarMedallion(context, amiriBold, big = false)
        row.addView(badge, LinearLayout.LayoutParams(dp(if (reciter) 60 else 46), dp(if (reciter) 60 else 46)))
        val texts = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL }
        val title = TextView(context).apply {
            setTextColor(Q_CREAM)
            includeFontPadding = !reciter
            maxLines = if (reciter) 2 else 1
            ellipsize = TextUtils.TruncateAt.END
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            if (reciter) {
                typeface = AppFonts.bold(context)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            } else {
                typeface = amiriBold
                setAutoSizeTextTypeUniformWithConfiguration(15, 22, 1, TypedValue.COMPLEX_UNIT_SP)
            }
        }
        val subtitle = TextView(context).apply {
            setTextColor(Q_MUTED)
            typeface = AppFonts.regular(context)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        }
        texts.addView(title, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        texts.addView(subtitle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) })
        val eq = EqualizerView(context)
        row.addView(eq, LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginStart = dp(8) })
        // Favourite star, last in the row = the driver's side. >= 48dp touch target.
        val star = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
            gravity = Gravity.CENTER
            includeFontPadding = false
            isClickable = true
        }
        row.addView(star, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(4) })
        return VH(row, badge, title, subtitle, eq, star)
    }

    override fun onBindViewHolder(holder: VH, position: Int, payloads: MutableList<Any>) {
        if (payloads.isNotEmpty() && payloads.all { it == PAYLOAD_HIGHLIGHT }) highlight(holder, items[position]) else onBindViewHolder(holder, position)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        if (item !is Item.ReciterItem) {
            val lp = holder.root.layoutParams
            if (lp != null && lp.height != surahRowHeightPx) {
                lp.height = surahRowHeightPx
                holder.root.layoutParams = lp
            }
        }
        when (item) {
            is Item.ReciterItem -> {
                holder.title.text = item.title
                holder.subtitle.text = item.subtitle
                holder.badge.set(null, initialOf(item.title), item.reciter.id)
            }
            is Item.SurahItem -> {
                holder.title.text = item.title
                holder.subtitle.text = item.subtitle
                holder.badge.set(item.surah.number.toString(), null, -1)
            }
            is Item.FavSurahItem -> {
                holder.title.text = item.title
                holder.subtitle.text = item.subtitle
                holder.badge.set(item.surah.number.toString(), null, -1)
            }
        }
        holder.root.setOnClickListener { onTap(item) }
        holder.star.setOnClickListener { onStar(item) }
        highlight(holder, item)
    }

    private fun highlight(holder: VH, item: Item) {
        val on = playing(item)
        val r = dp(18).toFloat()
        holder.root.background = android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), GradientDrawable().apply { cornerRadius = r; setColor(Q_CARD_PRESSED); setStroke(dp(1), Q_GOLD_DEEP) })
            addState(intArrayOf(), GradientDrawable(GradientDrawable.Orientation.TL_BR,
                if (on) intArrayOf(Color.parseColor("#1A332B"), Color.parseColor("#11211C")) else intArrayOf(Q_CARD, Q_CARD)).apply {
                cornerRadius = r
                setStroke(dp(if (on) 2 else 1), if (on) Q_GOLD else Q_CARD_EDGE)
            })
        }
        holder.title.setTextColor(if (on) Q_GOLD_LIGHT else Q_CREAM)
        holder.eq.visibility = if (on) View.VISIBLE else View.GONE
        holder.eq.animating = on
        val fav = isFavorite(item)
        holder.star.text = if (fav) "★" else "☆"
        holder.star.setTextColor(if (fav) Q_GOLD else Q_MUTED)
    }

    private fun initialOf(name: String): String =
        QuranCatalog.sortKey(name).removePrefix("ال").firstOrNull { it.isLetter() }?.toString()?.uppercase() ?: "۞"

    companion object { private const val PAYLOAD_HIGHLIGHT = "hl" }
}

// ============================================================ custom views

private enum class Glyph { PLAY, PAUSE, NEXT, PREV, REPEAT, LIST }

/** A round control drawn with Paint (no icon fonts: they render differently per phone). */
@SuppressLint("ViewConstructor")
private class GlyphView(
    context: Context,
    glyph: Glyph,
    private var tint: Int,
    private val circle: Int? = null,
    private val ring: Int? = null,
    private val gradient: IntArray? = null,
) : View(context) {
    var glyph: Glyph = glyph
        set(v) { if (field != v) { field = v; invalidate() } }
    var badge = false
        set(v) { if (field != v) { field = v; invalidate() } }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND }
    private val path = Path()
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)

    init { isClickable = true }

    fun setTint(c: Int) { if (tint != c) { tint = c; invalidate() } }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        gradient?.let { fill.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), it, null, Shader.TileMode.CLAMP) }
        glow.shader = RadialGradient(w / 2f, h / 2f, w / 2f, intArrayOf(Color.argb(90, 227, 197, 107), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val cx = w / 2; val cy = h / 2
        val pressedScale = if (isPressed) 0.93f else 1f
        canvas.save()
        canvas.scale(pressedScale, pressedScale, cx, cy)
        if (gradient != null) {
            canvas.drawCircle(cx, cy, w / 2, glow)
            canvas.drawCircle(cx, cy, w * 0.42f, fill)
        } else if (circle != null) {
            fill.color = circle
            canvas.drawCircle(cx, cy, w / 2 - 1, fill)
        }
        if (ring != null) {
            ringPaint.color = ring; ringPaint.strokeWidth = w * 0.025f
            canvas.drawCircle(cx, cy, w / 2 - ringPaint.strokeWidth, ringPaint)
        }
        ink.color = tint
        val u = if (gradient != null) w * 0.84f else w // glyph unit
        val ox = cx - u / 2; val oy = cy - u / 2
        fun x(f: Float) = ox + u * f
        fun y(f: Float) = oy + u * f
        path.reset()
        when (glyph) {
            Glyph.PLAY -> {
                ink.style = Paint.Style.FILL_AND_STROKE; ink.strokeWidth = u * 0.06f
                path.moveTo(x(0.40f), y(0.30f)); path.lineTo(x(0.40f), y(0.70f)); path.lineTo(x(0.71f), y(0.50f)); path.close()
                canvas.drawPath(path, ink)
            }
            Glyph.PAUSE -> {
                ink.style = Paint.Style.FILL
                val r = u * 0.03f
                canvas.drawRoundRect(RectF(x(0.35f), y(0.30f), x(0.45f), y(0.70f)), r, r, ink)
                canvas.drawRoundRect(RectF(x(0.55f), y(0.30f), x(0.65f), y(0.70f)), r, r, ink)
            }
            Glyph.NEXT, Glyph.PREV -> {
                ink.style = Paint.Style.FILL_AND_STROKE; ink.strokeWidth = u * 0.04f
                canvas.save()
                if (glyph == Glyph.PREV) canvas.scale(-1f, 1f, cx, cy)
                path.moveTo(x(0.33f), y(0.33f)); path.lineTo(x(0.33f), y(0.67f)); path.lineTo(x(0.58f), y(0.50f)); path.close()
                canvas.drawPath(path, ink)
                canvas.drawRoundRect(RectF(x(0.61f), y(0.33f), x(0.67f), y(0.67f)), u * 0.02f, u * 0.02f, ink)
                canvas.restore()
            }
            Glyph.REPEAT -> {
                ink.style = Paint.Style.STROKE; ink.strokeWidth = u * 0.065f
                val rect = RectF(x(0.24f), y(0.24f), x(0.76f), y(0.76f))
                canvas.drawArc(rect, -60f, 300f, false, ink)
                // arrow head at the arc's end (angle -60deg)
                val a = Math.toRadians(-60.0)
                val ex = (rect.centerX() + rect.width() / 2 * cos(a)).toFloat()
                val ey = (rect.centerY() + rect.height() / 2 * sin(a)).toFloat()
                ink.style = Paint.Style.FILL_AND_STROKE; ink.strokeWidth = u * 0.03f
                path.moveTo(ex - u * 0.13f, ey - u * 0.05f); path.lineTo(ex + u * 0.06f, ey - u * 0.10f); path.lineTo(ex + u * 0.02f, ey + u * 0.09f); path.close()
                canvas.drawPath(path, ink)
                if (badge) {
                    ink.style = Paint.Style.FILL
                    ink.textSize = u * 0.26f; ink.textAlign = Paint.Align.CENTER; ink.typeface = Typeface.DEFAULT_BOLD
                    canvas.drawText("1", cx, cy + u * 0.09f, ink)
                }
            }
            Glyph.LIST -> {
                ink.style = Paint.Style.STROKE; ink.strokeWidth = u * 0.06f
                for (f in floatArrayOf(0.36f, 0.50f, 0.64f)) {
                    canvas.drawLine(x(0.42f), y(f), x(0.72f), y(f), ink)
                    canvas.drawPoint(x(0.30f), y(f), ink)
                }
            }
        }
        canvas.restore()
    }

    override fun drawableStateChanged() { super.drawableStateChanged(); invalidate() }
}

/**
 * An 8-point star (two overlapping squares, the rub el hizb) in gold leaf
 * with a coloured core: the surah number, or a reciter's initial. The big
 * one in the now-playing panel slowly turns its outer ring while reciting.
 */
@SuppressLint("ViewConstructor")
private class StarMedallion(context: Context, private val face: Typeface, private val big: Boolean) : View(context) {
    private var number: String? = null
    private var letter: String? = null
    private var colorKey = -1
    private var angle = 0f
    var spinning = false
        set(v) { if (field != v) { field = v; invalidate() } }

    private val gold = Paint(Paint.ANTI_ALIAS_FLAG)
    private val core = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val path = Path()
    private val bounds = Rect()

    fun set(number: String?, letter: String?, colorKey: Int) {
        this.number = number; this.letter = letter; this.colorKey = colorKey
        updateShaders(); invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = updateShaders()

    private fun updateShaders() {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f) return
        gold.shader = LinearGradient(0f, 0f, w, h, intArrayOf(Q_GOLD_LIGHT, Q_GOLD, Q_GOLD_DEEP, Q_GOLD), null, Shader.TileMode.CLAMP)
        val fills = if (colorKey < 0) intArrayOf(Color.parseColor("#123C30"), Color.parseColor("#082019"))
        else MEDALLION_FILLS[colorKey % MEDALLION_FILLS.size]
        core.shader = LinearGradient(0f, 0f, 0f, h, fills, null, Shader.TileMode.CLAMP)
        halo.shader = RadialGradient(w / 2, h / 2, w / 2, intArrayOf(Color.argb(if (big) 80 else 0, 227, 197, 107), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
    }

    private fun star(cx: Float, cy: Float, r: Float, rot: Float): Path {
        path.reset()
        for (i in 0 until 16) {
            // 8-point star: alternate outer/inner radius (inner ratio of the rub el hizb ~0.80)
            val rr = if (i % 2 == 0) r else r * 0.80f
            val a = Math.toRadians((rot + i * 22.5f - 90f).toDouble())
            val px = cx + (rr * cos(a)).toFloat(); val py = cy + (rr * sin(a)).toFloat()
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        path.close()
        return path
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val cx = w / 2; val cy = h / 2
        val r = minOf(w, h) / 2
        if (big) canvas.drawCircle(cx, cy, r, halo)
        val outer = if (big) r * 0.92f else r * 0.98f
        if (big) {
            // Outer turning ring of dots.
            line.color = Color.argb(130, 227, 197, 107); line.strokeWidth = r * 0.012f
            canvas.drawCircle(cx, cy, outer, line)
            gold.style = Paint.Style.FILL
            for (i in 0 until 24) {
                val a = Math.toRadians((angle + i * 15f).toDouble())
                canvas.drawCircle(cx + (outer * cos(a)).toFloat(), cy + (outer * sin(a)).toFloat(), r * (if (i % 3 == 0) 0.028f else 0.014f), gold)
            }
        }
        val starR = if (big) r * 0.78f else outer
        // Gold star, then the coloured core star inset inside it, then a fine inner outline.
        gold.style = Paint.Style.FILL
        canvas.drawPath(star(cx, cy, starR, 0f), gold)
        canvas.drawPath(star(cx, cy, starR * 0.86f, 0f), core)
        line.color = Color.argb(150, 227, 197, 107); line.strokeWidth = r * 0.018f
        canvas.drawCircle(cx, cy, starR * 0.56f, line)

        val text = number ?: letter ?: return
        val isNumber = number != null
        label.color = Q_CREAM
        label.typeface = if (isNumber) Typeface.create("sans-serif-medium", Typeface.BOLD) else face
        label.textSize = when {
            !isNumber -> starR * 0.66f
            text.length >= 3 -> starR * 0.42f
            else -> starR * 0.50f
        }
        label.getTextBounds(text, 0, text.length, bounds)
        canvas.drawText(text, cx, cy - bounds.exactCenterY(), label)

        if (big && spinning) {
            angle = (angle + 0.25f) % 360f
            postInvalidateOnAnimation()
        }
    }
}

/** Three little bars bouncing next to whatever is playing. */
private class EqualizerView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Q_GOLD }
    private var t = 0f
    var animating = false
        set(v) { if (field != v) { field = v; invalidate() } }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val bw = w / 5
        for (i in 0 until 3) {
            val phase = t + i * 1.7f
            val f = if (animating) 0.35f + 0.65f * ((sin(phase) + 1f) / 2f) else 0.5f
            val left = bw * (i * 2) ; val top = h * (1f - f)
            canvas.drawRoundRect(RectF(left, top, left + bw, h), bw / 2, bw / 2, paint)
        }
        if (animating) { t += 0.12f; postInvalidateOnAnimation() }
    }
}

/** A thin gold track with a draggable knob. */
private class SeekView(context: Context) : View(context) {
    var fraction = 0f
        set(v) { if (field != v) { field = v; invalidate() } }
    var dragging = false
        private set
    var onSeek: (Float) -> Unit = {}

    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(55, 255, 255, 255) }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val knob = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Q_CREAM }
    private val knobRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Q_GOLD; style = Paint.Style.STROKE }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        fill.shader = LinearGradient(0f, 0f, w.toFloat(), 0f, intArrayOf(Q_GOLD_DEEP, Q_GOLD, Q_GOLD_LIGHT), null, Shader.TileMode.CLAMP)
    }

    private fun pad() = height * 0.3f

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val p = pad(); val th = h * 0.14f; val cy = h / 2
        canvas.drawRoundRect(RectF(p, cy - th / 2, w - p, cy + th / 2), th, th, track)
        val x = p + (w - 2 * p) * fraction
        canvas.drawRoundRect(RectF(p, cy - th / 2, x.coerceAtLeast(p + th), cy + th / 2), th, th, fill)
        val kr = h * (if (dragging) 0.30f else 0.22f)
        canvas.drawCircle(x, cy, kr, knob)
        knobRing.strokeWidth = h * 0.06f
        canvas.drawCircle(x, cy, kr, knobRing)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val p = pad()
        val f = ((event.x - p) / (width - 2 * p)).coerceIn(0f, 1f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { dragging = true; parent?.requestDisallowInterceptTouchEvent(true); fraction = f; invalidate() }
            MotionEvent.ACTION_MOVE -> { fraction = f; invalidate() }
            MotionEvent.ACTION_UP -> { dragging = false; fraction = f; onSeek(f); invalidate() }
            MotionEvent.ACTION_CANCEL -> { dragging = false; invalidate() }
        }
        return true
    }
}

/** ——— ◆ ——— in fading gold. */
private class OrnamentDivider(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val diamond = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Q_GOLD }
    private val path = Path()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        paint.shader = LinearGradient(0f, 0f, w.toFloat(), 0f,
            intArrayOf(Color.TRANSPARENT, Q_GOLD, Color.TRANSPARENT), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        paint.strokeWidth = h * 0.09f
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val cx = w / 2; val cy = h / 2
        val d = h * 0.38f
        canvas.drawLine(0f, cy, cx - d * 1.8f, cy, paint)
        canvas.drawLine(cx + d * 1.8f, cy, w, cy, paint)
        path.reset()
        path.moveTo(cx, cy - d); path.lineTo(cx + d, cy); path.lineTo(cx, cy + d); path.lineTo(cx - d, cy); path.close()
        canvas.drawPath(path, diamond)
        canvas.drawCircle(cx - d * 1.4f, cy, d * 0.22f, diamond)
        canvas.drawCircle(cx + d * 1.4f, cy, d * 0.22f, diamond)
    }
}

/**
 * Screen background: deep emerald gradient, a faint lattice of 8-point stars
 * joined by diagonals (classic girih feel), and a soft vignette. Drawn once
 * into a bitmap -- the car pulls frames continuously.
 */
private class QuranBackgroundView(context: Context) : View(context) {
    private var cache: android.graphics.Bitmap? = null

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        cache?.recycle(); cache = null
        if (w <= 0 || h <= 0) return
        val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val bg = Paint().apply { shader = LinearGradient(0f, 0f, w * 0.3f, h.toFloat(), Q_BG_TOP, Q_BG_BOTTOM, Shader.TileMode.CLAMP) }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bg)
        drawLattice(c, w.toFloat(), h.toFloat(), h / 5.5f, Color.argb(20, 227, 197, 107), h / 400f)
        val vignette = Paint().apply {
            shader = RadialGradient(w / 2f, h / 2f, maxOf(w, h) * 0.75f, intArrayOf(Color.TRANSPARENT, Color.argb(150, 0, 0, 0)), floatArrayOf(0.55f, 1f), Shader.TileMode.CLAMP)
        }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), vignette)
        cache = bmp
    }

    override fun onDraw(canvas: Canvas) { cache?.let { canvas.drawBitmap(it, 0f, 0f, null) } }

    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); cache?.recycle(); cache = null }
}

/** Shared lattice: stars on a grid with diagonals threading through them. */
private fun drawLattice(c: Canvas, w: Float, h: Float, step: Float, color: Int, stroke: Float) {
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; this.color = color; strokeWidth = stroke.coerceAtLeast(1f) }
    val path = Path()
    val r = step * 0.36f
    var y = 0f
    var row = 0
    while (y < h + step) {
        var x = if (row % 2 == 0) 0f else step / 2
        while (x < w + step) {
            for (rot in doubleArrayOf(0.0, Math.PI / 4)) {
                path.reset()
                for (i in 0..3) {
                    val a = rot + Math.PI / 2 * i + Math.PI / 4
                    val px = x + (r * cos(a)).toFloat(); val py = y + (r * sin(a)).toFloat()
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                path.close()
                c.drawPath(path, p)
            }
            c.drawCircle(x, y, r * 0.28f, p)
            x += step
        }
        y += step / 2
        row++
    }
}

/** Rounded card with a vertical gradient, the star lattice in gold and a hairline gold edge. */
private class PatternCardDrawable(
    private val radius: Float,
    private val top: Int,
    private val bottom: Int,
    private val edge: Float,
    private val step: Float,
) : Drawable() {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val clip = Path()
    private val rect = RectF()

    override fun onBoundsChange(b: Rect) {
        rect.set(b)
        fill.shader = LinearGradient(0f, b.top.toFloat(), 0f, b.bottom.toFloat(), top, bottom, Shader.TileMode.CLAMP)
        edgePaint.shader = LinearGradient(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat(),
            intArrayOf(Color.argb(150, 227, 197, 107), Color.argb(30, 227, 197, 107), Color.argb(110, 227, 197, 107)), null, Shader.TileMode.CLAMP)
        edgePaint.strokeWidth = edge
        clip.reset()
        clip.addRoundRect(rect, radius, radius, Path.Direction.CW)
    }

    override fun draw(canvas: Canvas) {
        canvas.drawRoundRect(rect, radius, radius, fill)
        canvas.save()
        canvas.clipPath(clip)
        canvas.translate(rect.left, rect.top)
        drawLattice(canvas, rect.width(), rect.height(), step, Color.argb(24, 227, 197, 107), edge)
        canvas.restore()
        val inset = edge / 2
        canvas.drawRoundRect(RectF(rect.left + inset, rect.top + inset, rect.right - inset, rect.bottom - inset), radius, radius, edgePaint)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
