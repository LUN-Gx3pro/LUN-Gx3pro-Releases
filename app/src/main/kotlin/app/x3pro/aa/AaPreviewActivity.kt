package app.x3pro.aa

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.widget.FrameLayout
import android.widget.Toast
import app.x3pro.R
import app.x3pro.video.CarHomePresentation
import app.x3pro.video.WebCarContent
import app.x3pro.video.DRAMA_LIVE_URL
import app.x3pro.video.GOOGLE_MAPS_URL
import app.x3pro.video.YOUTUBE_KIDS_URL
import app.x3pro.video.YOUTUBE_URL
import app.x3pro.video.buildHomeContent
import app.x3pro.video.buildWebContent
import app.x3pro.video.RadioContent
import app.x3pro.video.buildRadioContent
import app.x3pro.video.PrayerContent
import app.x3pro.video.buildPrayerContent
import app.x3pro.video.GuideContent
import app.x3pro.video.buildGuideContent
import app.x3pro.video.buildLiveSettingsOverlay
import app.x3pro.video.QuranContent
import app.x3pro.video.ReadingsContent
import app.x3pro.video.CvtDashboardContent
import app.x3pro.video.buildCvtDashboardContent
import app.x3pro.video.buildReadingsContent
import app.x3pro.video.SettingsCarContent
import app.x3pro.video.buildSettingsContent
import app.x3pro.video.GeminiAssistantContent
import app.x3pro.video.buildGeminiAssistantContent
import app.x3pro.video.buildQuranContent
import app.x3pro.video.withCarNavBar

/**
 * On-phone stand-in for the car screen, for testing without the car: opens
 * on X3Pro's own home screen (same view-building code the real car
 * Presentation uses, via [buildHomeContent]) and only starts the actual AA
 * session -- [AaSessionProbe] plus a decoded, interactive video view -- once
 * the "Android Auto" tile is tapped, same as it works on the car.
 *
 * The tile row used to hardcode just "Android Auto" -- a real car's home
 * screen (see [app.x3pro.link.CarSession]) always shows all three
 * (Android Auto, Phone screen, Settings), so a preview missing two of
 * them wasn't actually previewing what the car sees. Phone screen has
 * nothing to preview on the phone itself (mirroring the phone's screen
 * onto the phone is circular -- it only does something with a real car
 * plugged in), so it explains that instead of silently doing nothing;
 * Settings is fully real, same screen MainActivity's own button opens.
 */
class AaPreviewActivity : Activity() {
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(app.x3pro.i18n.AppLanguage.wrap(newBase))
    }


    private var decoder: AaVideoDecoder? = null
    private var probe: AaSessionProbe? = null

    private fun handlePreviewVoiceCommand(raw: String): Boolean {
        when (app.x3pro.voice.VoiceCommandRouter.match(raw)) {
            app.x3pro.voice.VoiceIntent.NAVIGATE -> {
                val req = app.x3pro.voice.VoiceCommandRouter.navRequest(raw)
                showWeb(if (req != null) app.x3pro.voice.VoiceNavigation.mapsUrl(req) else GOOGLE_MAPS_URL)
            }
            app.x3pro.voice.VoiceIntent.MAPS -> showWeb(GOOGLE_MAPS_URL)
            app.x3pro.voice.VoiceIntent.QURAN -> showQuran()
            app.x3pro.voice.VoiceIntent.RADIO -> showRadio()
            app.x3pro.voice.VoiceIntent.YOUTUBE -> showWeb(YOUTUBE_URL)
            app.x3pro.voice.VoiceIntent.DRAMA -> showWeb(DRAMA_LIVE_URL)
            app.x3pro.voice.VoiceIntent.SETTINGS -> showSettings()
            app.x3pro.voice.VoiceIntent.READINGS -> showReadings()
            app.x3pro.voice.VoiceIntent.PRAYER -> showPrayer()
            app.x3pro.voice.VoiceIntent.HOME -> showHome()
            // Preview has no car link: closing = stop the player (VoiceBrain did) and go home.
            app.x3pro.voice.VoiceIntent.CLOSE_RADIO, app.x3pro.voice.VoiceIntent.CLOSE_QURAN,
            app.x3pro.voice.VoiceIntent.CLOSE_YOUTUBE, app.x3pro.voice.VoiceIntent.CLOSE_SCREEN,
            app.x3pro.voice.VoiceIntent.CLOSE_ANDROID_AUTO -> showHome()
            else -> return false
        }
        return true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        app.x3pro.video.VoiceOverlayController.setCommandHandler(this) { raw -> handlePreviewVoiceCommand(raw) }
        app.x3pro.video.VoiceOverlayController.startWakeWord(this)
        showHome()
    }

    override fun onResume() {
        super.onResume()
        // App is visible: the only moment Android 14+ lets the link service gain the microphone type.
        app.x3pro.service.UsbLinkForegroundService.promoteMic(this)
    }

    private var web: WebCarContent? = null
    private var radio: RadioContent? = null
    private var prayer: PrayerContent? = null
    private var quran: QuranContent? = null
    private var readings: ReadingsContent? = null
    private var cvtCar: CvtDashboardContent? = null
    private var guideCar: GuideContent? = null
    private var settingsCar: SettingsCarContent? = null
    private var assistantCar: GeminiAssistantContent? = null

    private fun showRadio() {
        radio?.destroy()
        radio = buildRadioContent(this).also { setScreen(it.root, showVoiceDock = false) }
    }

    private fun showQuran() {
        quran?.destroy()
        quran = buildQuranContent(this).also { setScreen(app.x3pro.i18n.AppLanguage.directed(it.root, this), showVoiceDock = false) }
    }

    private fun showPrayer() {
        prayer?.destroy()
        prayer = buildPrayerContent(this).also { setScreen(it.root) }
    }

    private fun showGuide() {
        guideCar?.destroy()
        guideCar = buildGuideContent(this) { showHome() }.also { setScreen(app.x3pro.i18n.AppLanguage.directed(it.root, this)) }
    }

    private fun showReadings() {
        readings?.destroy()
        readings = buildReadingsContent(this).also { setScreen(it.root) }
    }

    private fun showCvt() {
        cvtCar?.destroy()
        cvtCar = buildCvtDashboardContent(this) { showHome() }.also { setScreen(it.root) }
    }

    private fun showSettings() {
        settingsCar?.destroy()
        settingsCar = buildLiveSettingsOverlay(this, previewTiles()) { showHome() }.also { setScreen(app.x3pro.i18n.AppLanguage.directed(it.root, this), showVoiceDock = false) }
    }

    private fun showAssistant() {
        assistantCar?.destroy()
        assistantCar = buildGeminiAssistantContent(this) { raw ->
            val c = raw.lowercase()
            when {
                "خرائط" in c || "maps" in c -> { showWeb(GOOGLE_MAPS_URL); true }
                "قرآن" in c || "قران" in c || "quran" in c -> { showQuran(); true }
                "راديو" in c || "radio" in c -> { showRadio(); true }
                "يوتيوب" in c || "youtube" in c -> { showWeb(YOUTUBE_URL); true }
                "قراءات" in c || "obd" in c -> { showReadings(); true }
                "صلاة" in c || "prayer" in c -> { showPrayer(); true }
                "اعدادات" in c || "إعدادات" in c || "settings" in c -> { showSettings(); true }
                "رئيسية" in c || "home" in c -> { showHome(); true }
                else -> false
            }
        }.also { setScreen(app.x3pro.i18n.AppLanguage.directed(it.root, this)) }
    }

    private fun showWeb(url: String) {
        web?.destroy()
        web = buildWebContent(this, url).also { setScreen(it.root) }
    }

    private fun previewTiles(): List<CarHomePresentation.Tile> = buildList {
        add(CarHomePresentation.Tile(getString(R.string.car_tile_phone_screen), R.drawable.ic_tile_phone_screen, "tile_mirror") {
            Toast.makeText(
                this@AaPreviewActivity,
                getString(R.string.car_preview_mirror_unavailable),
                Toast.LENGTH_LONG,
            ).show()
        })
        add(CarHomePresentation.Tile("YouTube", R.drawable.ic_tile_youtube, "tile_youtube") { showWeb(YOUTUBE_URL) })
        add(CarHomePresentation.Tile("YouTube Kids", R.drawable.ic_tile_youtube_kids, "tile_youtube_kids") { showWeb(YOUTUBE_KIDS_URL) })
        add(CarHomePresentation.Tile(getString(R.string.car_tile_drama_live), R.drawable.ic_tile_drama_live, "tile_drama_live") { showWeb(DRAMA_LIVE_URL) })
        add(CarHomePresentation.Tile(getString(R.string.car_tile_radio), R.drawable.ic_tile_radio, "tile_radio") { showRadio() })
        add(CarHomePresentation.Tile(getString(R.string.car_tile_quran), R.drawable.ic_tile_quran, "tile_quran") { showQuran() })
        add(CarHomePresentation.Tile(getString(R.string.car_tile_readings), R.drawable.ic_tile_readings, "tile_readings") { showReadings() })
        add(CarHomePresentation.Tile("عداد CVT", R.drawable.ic_tile_cvt, "tile_cvt") { showCvt() })
        add(CarHomePresentation.Tile("الدليل", R.drawable.ic_tile_guide, "tile_guide") { showGuide() })
        add(CarHomePresentation.Tile(getString(R.string.car_tile_prayer), R.drawable.ic_tile_prayer, "tile_prayer") { showPrayer() })
        add(CarHomePresentation.Tile(getString(R.string.car_tile_assistant), R.drawable.ic_tile_assistant, "tile_assistant") { app.x3pro.video.VoiceOverlayController.activate(this@AaPreviewActivity) })
        add(CarHomePresentation.Tile(getString(R.string.car_tile_settings), R.drawable.ic_tile_settings, "tile_settings") { showSettings() })
    }

    private fun showHome() {
        web?.destroy(); web = null
        radio?.destroy(); radio = null
        prayer?.destroy(); prayer = null
        quran?.destroy(); quran = null
        readings?.destroy(); readings = null
        cvtCar?.destroy(); cvtCar = null
        guideCar?.destroy(); guideCar = null
        settingsCar?.destroy(); settingsCar = null
        assistantCar?.destroy(); assistantCar = null
        val home = buildHomeContent(this, previewTiles())
        setScreen(home.root, home = true)
        // Same weather card as the car; fetched off the main thread.
        Thread {
            val w = app.x3pro.video.WeatherProvider.fetchWeather(this)
            if (w != null) app.x3pro.voice.CarTelemetryStore.updateWeather(w)
            runOnUiThread { if (!isDestroyed) home.setWeather(w) }
        }.apply { isDaemon = true }.start()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showAaSession() {
        // Must match what AaSessionProbe actually negotiates with the phone
        // (also configFromSettings) -- a decoder configured for a different
        // size than what's really arriving silently fails to produce frames.
        val config = AaServiceDiscovery.configFromSettings(this, preview = true)

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val surfaceView = SurfaceView(this)
        root.addView(surfaceView, FrameLayout.LayoutParams(1, 1, Gravity.CENTER))

        // AA only offers 16:9-family resolutions, but a modern phone's own
        // screen is nowhere close to 16:9 in either orientation -- FIT
        // (honouring the owner's car setting, meant for the car's own
        // panel) made that mismatch visible as letterbox bars, worse-looking
        // in landscape even though the actual proportional mismatch is the
        // same in both orientations. Car Preview always crops to fill
        // instead, same tradeoff FILL mode already makes for a real car's
        // odd-aspect panel -- this is a dev preview tool, not meant to
        // reproduce the car's exact letterboxing.
        root.clipChildren = true
        root.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            val targetW = config.resolution.width.toFloat()
            val targetH = config.resolution.height.toFloat()
            val availW = v.width
            val availH = v.height
            if (availW <= 0 || availH <= 0) return@addOnLayoutChangeListener
            val scale = maxOf(availW / targetW, availH / targetH)
            val lp = surfaceView.layoutParams as FrameLayout.LayoutParams
            val newW = (targetW * scale).toInt()
            val newH = (targetH * scale).toInt()
            if (lp.width != newW || lp.height != newH) {
                lp.width = newW
                lp.height = newH
                surfaceView.layoutParams = lp
            }
        }

        // Map this view's own pixels onto the AA video's coordinate space
        // (the resolution we told the phone we're rendering at) and forward
        // as touch events on the input channel -- lets this screen stand in
        // for the car head unit's touchscreen. ACTION_MOVE is coalesced to
        // one send per frame tick rather than one per raw pointer-move
        // event: at full rate a swipe can fire dozens of MotionEvents before
        // the previous send even reaches the phone, which is what made touch
        // feel laggy (on top of the logging fix in AaTlsChannel).
        // Multi-touch (pinch/rotate in Maps etc.): AA's TouchEvent.touch_location
        // is a repeated field (confirmed from mrmees/open-android-auto's
        // docs/protocol-reference.md, GPL-3.0, field numbers only) -- every
        // currently-down finger goes in one message, with actionIndex saying
        // which one triggered this particular down/up/move.
        var lastMoveAt = 0L
        surfaceView.setOnTouchListener { view, event ->
            val action = when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> 0
                MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> 1
                MotionEvent.ACTION_MOVE -> {
                    val now = System.currentTimeMillis()
                    if (now - lastMoveAt < 30) return@setOnTouchListener true
                    lastMoveAt = now
                    2
                }
                else -> return@setOnTouchListener false
            }
            val pointers = (0 until event.pointerCount).map { i ->
                val x = (event.getX(i) / view.width * config.resolution.width).toInt().coerceIn(0, config.resolution.width - 1)
                val y = (event.getY(i) / view.height * config.resolution.height).toInt().coerceIn(0, config.resolution.height - 1)
                Triple(x, y, event.getPointerId(i))
            }
            probe?.sendTouch(pointers, event.actionIndex, action)
            true
        }

        surfaceView.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                val dec = AaVideoDecoder(config.resolution.width, config.resolution.height)
                dec.start(holder.surface)
                decoder = dec

                val target = AaSessionProbe.active
                    ?: AaSessionProbe(this@AaPreviewActivity, AaSessionProbe.Config(preview = true))
                target.attachVideoSink { ts, nal -> decoder?.feed(ts, nal) }
                probe = target
                if (AaSessionProbe.active == null) target.start()
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {}

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                // Same fix as CarSession's real-car path: actually end the
                // session instead of just detaching the sink, so backing
                // out of the preview disconnects from the phone's own
                // head-unit-server mode instead of leaving it connected.
                probe?.stop()
                probe?.videoSink = null
                decoder?.stop()
                decoder = null
            }
        })

        app.x3pro.diagnostics.PerfStats.attachHud(this, root)

        setScreen(root, home = false, showNavBar = false)
    }

    private var onHomeScreen = true

    /** Shows [view] with the same bottom Back/Home bar the car screens have. */
    private fun setScreen(view: View, home: Boolean = false, showNavBar: Boolean = true, showVoiceDock: Boolean = !home) {
        onHomeScreen = home
        val wrapped = if (showNavBar) withCarNavBar(this, view, onBack = { navBack() }, onHome = { showHome() }) else view
        val host = FrameLayout(this).apply {
            addView(wrapped, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        app.x3pro.video.VoiceOverlayController.attachHost(this, host, showDockButton = showVoiceDock)
        setContentView(host)
    }

    /** The bar's Back: in-screen first, then this preview's home. False when already home. */
    private fun navBack(): Boolean {
        if (onHomeScreen) return false
        val screens = listOfNotNull(web?.back, radio?.back, quran?.back)
        if (!screens.any { it() }) showHome()
        return true
    }

    override fun onBackPressed() {
        if (!navBack()) finish()
    }

    override fun onDestroy() {
        app.x3pro.video.VoiceOverlayController.clearSession()
        web?.destroy(); web = null
        radio?.destroy(); radio = null
        prayer?.destroy(); prayer = null
        quran?.destroy(); quran = null
        readings?.destroy(); readings = null
        super.onDestroy()
    }
}
