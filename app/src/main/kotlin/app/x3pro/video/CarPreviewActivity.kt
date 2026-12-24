package app.x3pro.video

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import android.widget.Toast
import app.x3pro.R
import app.x3pro.service.UsbLinkForegroundService
import app.x3pro.voice.VoiceCommandRouter
import app.x3pro.voice.VoiceIntent
import app.x3pro.voice.VoiceNavigation

/**
 * On-phone preview of the car head-unit launcher screen, using the same
 * view-building code ([buildHomeContent]) as the live car presentation.
 */
class CarPreviewActivity : Activity() {
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(app.x3pro.i18n.AppLanguage.wrap(newBase))
    }

    private fun handlePreviewVoiceCommand(raw: String): Boolean {
        when (VoiceCommandRouter.match(raw)) {
            VoiceIntent.NAVIGATE -> {
                val req = VoiceCommandRouter.navRequest(raw)
                showWeb(if (req != null) VoiceNavigation.mapsUrl(req) else GOOGLE_MAPS_URL)
            }
            VoiceIntent.MAPS -> showWeb(GOOGLE_MAPS_URL)
            VoiceIntent.QURAN -> showQuran()
            VoiceIntent.RADIO -> showRadio()
            VoiceIntent.YOUTUBE -> showWeb(YOUTUBE_URL)
            VoiceIntent.DRAMA -> showWeb(DRAMA_LIVE_URL)
            VoiceIntent.SETTINGS -> showSettings()
            VoiceIntent.READINGS -> showReadings()
            VoiceIntent.PRAYER -> showPrayer()
            VoiceIntent.HOME -> showHome()
            VoiceIntent.CLOSE_RADIO, VoiceIntent.CLOSE_QURAN,
            VoiceIntent.CLOSE_YOUTUBE, VoiceIntent.CLOSE_SCREEN -> showHome()
            else -> return false
        }
        return true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        VoiceOverlayController.setCommandHandler(this) { raw -> handlePreviewVoiceCommand(raw) }
        VoiceOverlayController.startWakeWord(this)
        showHome()
    }

    override fun onResume() {
        super.onResume()
        UsbLinkForegroundService.promoteMic(this)
    }

    private var web: WebCarContent? = null
    private var radio: RadioContent? = null
    private var prayer: PrayerContent? = null
    private var quran: QuranContent? = null
    private var readings: ReadingsContent? = null
    private var tpms: TpmsContent? = null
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

    private fun showTpms() {
        tpms?.destroy()
        tpms = buildTpmsContent(this).also { setScreen(it.root) }
    }

    private fun showCvt() {
        cvtCar?.destroy()
        cvtCar = buildCvtDashboardContent(this) { showHome() }.also { setScreen(it.root) }
    }

    private fun showSettings() {
        settingsCar?.destroy()
        settingsCar = buildLiveSettingsOverlay(this, previewTiles()) { showHome() }
            .also { setScreen(app.x3pro.i18n.AppLanguage.directed(it.root, this), showVoiceDock = false) }
    }

    private fun previewTiles(): List<CarHomePresentation.Tile> = buildList {
        add(CarHomePresentation.Tile(getString(R.string.car_tile_phone_screen), R.drawable.ic_tile_phone_screen, "tile_mirror") {
            Toast.makeText(
                this@CarPreviewActivity,
                getString(R.string.car_preview_mirror_unavailable),
                Toast.LENGTH_LONG,
            ).show()
        })
        add(CarHomePresentation.Tile("YouTube", R.drawable.ic_tile_youtube, "tile_youtube") { showWeb(YOUTUBE_URL) })
        add(CarHomePresentation.Tile("YouTube Music", R.drawable.ic_tile_youtube_music, "tile_youtube_music") { showWeb(YOUTUBE_MUSIC_URL) })
        add(CarHomePresentation.Tile(getString(R.string.car_tile_drama_live), R.drawable.ic_tile_drama_live, "tile_drama_live") { showWeb(DRAMA_LIVE_URL) })
        add(CarHomePresentation.Tile(getString(R.string.car_tile_radio), R.drawable.ic_tile_radio, "tile_radio") { showRadio() })
        add(CarHomePresentation.Tile(getString(R.string.car_tile_quran), R.drawable.ic_tile_quran, "tile_quran") { showQuran() })
        add(CarHomePresentation.Tile(getString(R.string.car_tile_readings), R.drawable.ic_tile_readings, "tile_readings") { showReadings() })
        add(CarHomePresentation.Tile("عداد CVT", R.drawable.ic_tile_cvt, "tile_cvt") { showCvt() })
        add(CarHomePresentation.Tile(getString(R.string.car_tile_tpms), R.drawable.ic_tile_tpms, "tile_tpms") { showTpms() })
        add(CarHomePresentation.Tile("الدليل", R.drawable.ic_tile_guide, "tile_guide") { showGuide() })
        add(CarHomePresentation.Tile(getString(R.string.car_tile_prayer), R.drawable.ic_tile_prayer, "tile_prayer") { showPrayer() })
        add(CarHomePresentation.Tile(getString(R.string.car_tile_assistant), R.drawable.ic_tile_assistant, "tile_assistant") { VoiceOverlayController.activate(this@CarPreviewActivity) })
        add(CarHomePresentation.Tile(getString(R.string.car_tile_settings), R.drawable.ic_tile_settings, "tile_settings") { showSettings() })
    }

    private fun showWeb(url: String) {
        web?.destroy()
        web = buildWebContent(this, url).also { setScreen(it.root) }
    }

    private fun showHome() {
        web?.destroy(); web = null
        radio?.destroy(); radio = null
        prayer?.destroy(); prayer = null
        quran?.destroy(); quran = null
        readings?.destroy(); readings = null
        tpms?.destroy(); tpms = null
        cvtCar?.destroy(); cvtCar = null
        guideCar?.destroy(); guideCar = null
        settingsCar?.destroy(); settingsCar = null
        assistantCar?.destroy(); assistantCar = null
        val home = buildHomeContent(this, previewTiles())
        setScreen(home.root, home = true)
        Thread {
            val w = WeatherProvider.fetchWeather(this)
            if (w != null) app.x3pro.voice.CarTelemetryStore.updateWeather(w)
            runOnUiThread { if (!isDestroyed) home.setWeather(w) }
        }.apply { isDaemon = true }.start()
    }

    private var onHome = false

    private fun setScreen(content: View, home: Boolean = false, showVoiceDock: Boolean = true) {
        onHome = home
        val base = if (home) content else withCarNavBar(this, content, onBack = { showHome() }, onHome = { showHome() })
        val container = FrameLayout(this)
        container.addView(base, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        VoiceOverlayController.attachHost(this, container, showDockButton = showVoiceDock)
        setContentView(container)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        VoiceOverlayController.dismiss()
        if (!onHome) showHome() else @Suppress("DEPRECATION") super.onBackPressed()
    }

    override fun onDestroy() {
        VoiceOverlayController.clearSession()
        VoiceOverlayController.stopWakeWord()
        web?.destroy()
        radio?.destroy()
        prayer?.destroy()
        quran?.destroy()
        readings?.destroy()
        tpms?.destroy()
        cvtCar?.destroy()
        guideCar?.destroy()
        settingsCar?.destroy()
        assistantCar?.destroy()
        super.onDestroy()
    }
}
