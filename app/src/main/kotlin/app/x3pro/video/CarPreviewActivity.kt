package app.x3pro.video

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import android.widget.Toast
import app.x3pro.R

/**
 * On-phone stand-in for the car screen, for testing without the car: opens
 * on X3Pro's own home screen (same view-building code the real car
 * Presentation uses, via [buildHomeContent]).
 */
class CarPreviewActivity : Activity() {
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(app.x3pro.i18n.AppLanguage.wrap(newBase))
    }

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
            app.x3pro.voice.VoiceIntent.CLOSE_RADIO,
            app.x3pro.voice.VoiceIntent.CLOSE_QURAN,
            app.x3pro.voice.VoiceIntent.CLOSE_YOUTUBE,
            app.x3pro.voice.VoiceIntent.CLOSE_SCREEN -> showHome()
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
        app.x3pro.service.UsbLinkForegroundService.promoteMic(this)
    }

    private var web: WebCarContent? = null
    private var radio: RadioContent? = null
    private var prayer: PrayerContent? = null
    private var quran: QuranContent? = null
    private var readings: ReadingsContent? = null
    private var settingsCar: SettingsCarContent? = null
    private var assistantCar: GeminiAssistantContent? = null

    private fun showRadio() {
        radio?.destroy()
        radio = buildRadioContent(this).also { setScreen(it.root) }
    }

    private fun showQuran() {
        quran?.destroy()
        quran = buildQuranContent(this).also { setScreen(app.x3pro.i18n.AppLanguage.directed(it.root, this)) }
    }

    private fun showPrayer() {
        prayer?.destroy()
        prayer = buildPrayerContent(this).also { setScreen(it.root) }
    }

    private fun showReadings() {
        readings?.destroy()
        readings = buildReadingsContent(this).also { setScreen(it.root) }
    }

    private fun showSettings() {
        settingsCar?.destroy()
        settingsCar = buildSettingsContent(this) { showHome() }.also { setScreen(app.x3pro.i18n.AppLanguage.directed(it.root, this)) }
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
        settingsCar?.destroy(); settingsCar = null
        assistantCar?.destroy(); assistantCar = null
        val home = buildHomeContent(
            this,
            buildList {
                add(CarHomePresentation.Tile(getString(R.string.car_tile_maps), R.drawable.ic_tile_maps, "tile_maps") { showWeb(GOOGLE_MAPS_URL) })
                add(CarHomePresentation.Tile(getString(R.string.car_tile_phone_screen), R.drawable.ic_tile_phone_screen, "tile_mirror") {
                    Toast.makeText(
                        this@CarPreviewActivity,
                        getString(R.string.car_preview_mirror_unavailable),
                        Toast.LENGTH_LONG,
                    ).show()
                })
                add(CarHomePresentation.Tile("YouTube", R.drawable.ic_tile_youtube, "tile_youtube") { showWeb(YOUTUBE_URL) })
                add(CarHomePresentation.Tile(getString(R.string.car_tile_drama_live), R.drawable.ic_tile_drama_live, "tile_drama_live") { showWeb(DRAMA_LIVE_URL) })
                add(CarHomePresentation.Tile(getString(R.string.car_tile_radio), R.drawable.ic_tile_radio, "tile_radio") { showRadio() })
                add(CarHomePresentation.Tile(getString(R.string.car_tile_quran), R.drawable.ic_tile_quran, "tile_quran") { showQuran() })
                add(CarHomePresentation.Tile(getString(R.string.car_tile_readings), R.drawable.ic_tile_readings, "tile_readings") { showReadings() })
                add(CarHomePresentation.Tile(getString(R.string.car_tile_prayer), R.drawable.ic_tile_prayer, "tile_prayer") { showPrayer() })
                add(CarHomePresentation.Tile(getString(R.string.car_tile_assistant), R.drawable.ic_tile_assistant, "tile_assistant") { VoiceOverlayController.activate(this@CarPreviewActivity) })
                add(CarHomePresentation.Tile(getString(R.string.car_tile_settings), R.drawable.ic_tile_settings, "tile_settings") { showSettings() })
            },
        )
        setScreen(home.root, home = true)
        Thread {
            val w = WeatherProvider.fetchWeather(this)
            if (w != null) app.x3pro.voice.CarTelemetryStore.updateWeather(w)
            runOnUiThread { if (!isDestroyed) home.setWeather(w) }
        }.apply { isDaemon = true }.start()
    }

    private var onHomeScreen = true

    private fun setScreen(view: View, home: Boolean = false, showNavBar: Boolean = true) {
        onHomeScreen = home
        val wrapped = if (showNavBar) withCarNavBar(this, view, onBack = { navBack() }, onHome = { showHome() }) else view
        val host = FrameLayout(this).apply {
            addView(wrapped, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        VoiceOverlayController.attachHost(this, host, showDockButton = !home)
        setContentView(host)
    }

    private fun navBack(): Boolean {
        if (onHomeScreen) return false
        val screens = listOfNotNull(web?.back, radio?.back, quran?.back)
        if (!screens.any { it() }) showHome()
        return true
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!navBack()) finish()
    }

    override fun onDestroy() {
        VoiceOverlayController.clearSession()
        web?.destroy(); web = null
        radio?.destroy(); radio = null
        prayer?.destroy(); prayer = null
        quran?.destroy(); quran = null
        readings?.destroy(); readings = null
        super.onDestroy()
    }
}
