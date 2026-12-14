package app.x3pro.settings

import android.content.Context
import app.x3pro.wireless.RememberedCar
import androidx.preference.PreferenceManager

/**
 * Typed reads over the preferences declared in res/xml/root_preferences.xml.
 * Nothing in the capture/protocol pipeline consumes these yet — they're wired
 * up as that code lands. Keys here must
 * stay in sync with root_preferences.xml.
 */
object AppSettings {

    enum class ResolutionMode { AUTO, CUSTOM }
    enum class UsbRoleOverride { AUTO, FORCE_ACCESSORY, FORCE_HOST }
    enum class AaAudioRoute { BT_PREFERRED, DEVICE_ONLY, PHONE_DIRECT }
    enum class CarOrientation { AUTO, LANDSCAPE, PORTRAIT }
    enum class AaFillMode { FIT, FILL }
    enum class UpdateChannel { STABLE, DEV }

    private fun prefs(context: Context) =
        PreferenceManager.getDefaultSharedPreferences(context)

    fun resolutionMode(context: Context): ResolutionMode =
        when (prefs(context).getString("video_resolution_mode", "auto")) {
            "custom" -> ResolutionMode.CUSTOM
            else -> ResolutionMode.AUTO
        }

    /** Only meaningful when [resolutionMode] is CUSTOM; null falls back to AUTO behavior. */
    fun customResolution(context: Context): Pair<Int, Int>? {
        val w = prefs(context).getString("video_resolution_custom_width", null)?.toIntOrNull()
        val h = prefs(context).getString("video_resolution_custom_height", null)?.toIntOrNull()
        return if (w != null && h != null) w to h else null
    }

    /**
     * Shape of the actual head unit panel -- picks which AA resolution set
     * is valid. Defaults to AUTO, which goes by what the car itself reported
     * in its `CONFIG_CAPTURE` ([app.x3pro.link.CarScreenInfo]); the
     * manual landscape/portrait options stay for when that hasn't happened
     * yet (e.g. the on-phone preview before ever connecting to a car) or the
     * car is wrong/unavailable.
     */
    fun carOrientation(context: Context): CarOrientation =
        when (prefs(context).getString("car_orientation", "auto")) {
            "landscape" -> CarOrientation.LANDSCAPE
            "portrait" -> CarOrientation.PORTRAIT
            else -> CarOrientation.AUTO
        }

    fun frameRate(context: Context): Int =
        prefs(context).getString("video_frame_rate", "30")?.toIntOrNull() ?: 30

    fun videoBitrateKbps(context: Context): Int =
        prefs(context).getString("video_bitrate_kbps", "6000")?.toIntOrNull() ?: 6000

    /**
     * Auto-detect replicates the exact formula CarDisplay.attach() already
     * uses for the car's own virtual display -- scaled off the video's own
     * [width]x[height], not the phone's screen density (that sized the car
     * home screen correctly; the phone's own density has nothing to do with
     * how big things render on the car's panel). Manual is a straight AA
     * `density` value.
     */
    fun videoDpi(context: Context, width: Int, height: Int): Int {
        if (videoDpiAuto(context)) {
            return (minOf(width, height) / 720f * 213).toInt().coerceIn(120, 320)
        }
        return manualVideoDpi(context)
    }

    /** True if the auto-DPI formula is in use; false means a manual value was set. */
    fun videoDpiAuto(context: Context): Boolean = prefs(context).getBoolean("video_dpi_auto", true)

    fun manualVideoDpi(context: Context): Int =
        prefs(context).getString("video_dpi_manual", "160")?.toIntOrNull() ?: 160

    fun audioSampleRateHz(context: Context): Int =
        prefs(context).getString("audio_sample_rate", "48000")?.toIntOrNull() ?: 48000

    fun audioStereo(context: Context): Boolean =
        prefs(context).getBoolean("audio_stereo", true)

    /**
     * Read by `CarSession.openAndroidAuto()` when the AA tile is tapped and
     * the head unit server isn't already up: true (default) drives AA's
     * Settings via the accessibility service automatically; false just
     * notifies the owner to start it themselves, no accessibility
     * automation triggered. (This key existed before but was never
     * actually wired to anything -- fixed 2026-11-02.)
     */
    fun autoStartHeadUnitServer(context: Context): Boolean =
        prefs(context).getBoolean("auto_start_head_unit_server", true)

    fun autoReconnectUsb(context: Context): Boolean =
        prefs(context).getBoolean("auto_reconnect_usb", true)

    /** Debug-only. USB role is CONFIRMED (phone = accessory) */
    fun usbRoleOverride(context: Context): UsbRoleOverride =
        when (prefs(context).getString("usb_role_override", "auto")) {
            "accessory" -> UsbRoleOverride.FORCE_ACCESSORY
            "host" -> UsbRoleOverride.FORCE_HOST
            else -> UsbRoleOverride.AUTO
        }

    fun verboseLogging(context: Context): Boolean =
        prefs(context).getBoolean("debug_verbose_logging", false)

    fun debugOverlay(context: Context): Boolean =
        prefs(context).getBoolean("debug_overlay", false)

    fun autoSaveCrashLog(context: Context): Boolean =
        prefs(context).getBoolean("auto_save_crash_log", false)

    /**
     * When on (default), `AaServiceDiscovery.configFromSettings()` computes
     * `width_margin`/`height_margin` automatically from the car's real
     * reported screen size (CarScreenInfo) vs. the chosen AA resolution's
     * aspect ratio, instead of leaving it at 0 (plain letterbox/pillarbox)
     * or requiring a manually-typed debug value. The per-side-vs-total
     * semantics of the wire field are still unconfirmed (internal protocol notes)
     * -- turn this off if a live test shows the crop going the wrong way.
     */
    fun aaAutoCrop(context: Context): Boolean =
        prefs(context).getBoolean("aa_auto_crop", true)

    /**
     * Experimental "direct video": Android Auto's own H.264 goes to the car
     * as-is (only its SPS crop rewritten, see app.x3pro.aa.H264Sps) instead
     * of being decoded and re-encoded by X3Pro. Off by default.
     */
    fun aaDirectVideo(context: Context): Boolean =
        prefs(context).getBoolean("aa_direct_video", false)

    fun aaAutoLaunch(context: Context): Boolean =
        prefs(context).getBoolean("aa_auto_launch", false)

    /**
     * Separate from Custom resolution (which is an exact owner-typed WxH):
     * force a 720p tier even when the panel-fit Auto policy would otherwise
     * choose 1080p. Auto already chooses 720p for a known 1920x720 ultrawide
     * panel. Custom resolution still wins outright when set.
     */
    fun videoDownscale720p(context: Context): Boolean =
        prefs(context).getBoolean("video_downscale_720p", false)

    /**
     * AA only offers 9 fixed resolutions (see AaServiceDiscovery), none of
     * which matches CarbitLink's own 2.67:1 panel (confirmed: 1920x720) --
     * so AA's video can never exactly fill that screen no matter which of
     * the 9 is picked. FIT (default) letterboxes/pillarboxes so nothing is
     * ever cropped; FILL scales up to cover the whole panel at the cost of
     * clipping some of AA's UI off the top/bottom or sides.
     */
    fun aaFillMode(context: Context): AaFillMode =
        when (prefs(context).getString("aa_fill_mode", "fit")) {
            "fill" -> AaFillMode.FILL
            else -> AaFillMode.FIT
        }

    fun aaAudioRoute(context: Context): AaAudioRoute =
        when (prefs(context).getString("aa_audio_route", "bt_preferred")) {
            "device_only" -> AaAudioRoute.DEVICE_ONLY
            "phone_direct" -> AaAudioRoute.PHONE_DIRECT
            else -> AaAudioRoute.BT_PREFERRED
        }

    fun updateChannel(context: Context): UpdateChannel =
        when (prefs(context).getString("update_channel", "stable")) {
            "dev" -> UpdateChannel.DEV
            else -> UpdateChannel.STABLE
        }

    fun updateAutoCheck(context: Context): Boolean =
        prefs(context).getBoolean("update_auto_check", true)

    // --- wireless (Wi-Fi Direct) remembered car ---
    fun wirelessCar(context: Context): RememberedCar? {
        val p = prefs(context)
        val address = p.getString("wireless_car_address", null) ?: return null
        return RememberedCar(p.getString("wireless_car_name", null) ?: address, address)
    }

    fun setWirelessCar(context: Context, car: RememberedCar?) {
        val e = prefs(context).edit()
        if (car == null) e.remove("wireless_car_address").remove("wireless_car_name")
        else e.putString("wireless_car_address", car.address).putString("wireless_car_name", car.name)
        e.apply()
    }

    fun showWeather(context: Context): Boolean =
        prefs(context).getBoolean("show_weather", false)

    fun showSpeed(context: Context): Boolean =
        prefs(context).getBoolean("show_speed", true)

    fun autoNightDim(context: Context): Boolean =
        prefs(context).getBoolean("auto_night_dim", false)

    fun showTile(context: Context, key: String, default: Boolean = true): Boolean =
        if (key == "tile_quran") true else prefs(context).getBoolean(key, default)

    fun tileOrder(context: Context): List<String> =
        prefs(context).getString("tile_order", "")?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList()

    fun setTileOrder(context: Context, keys: List<String>) {
        prefs(context).edit().putString("tile_order", keys.joinToString(",")).apply()
    }

    fun sortTiles(context: Context, tiles: List<app.x3pro.video.CarHomePresentation.Tile>): List<app.x3pro.video.CarHomePresentation.Tile> {
        val order = tileOrder(context)
        if (order.isEmpty()) return tiles
        val rank = order.withIndex().associate { it.value to it.index }
        return tiles.withIndex().sortedWith(compareBy(
            { rank[it.value.key] ?: Int.MAX_VALUE },
            { it.index },
        )).map { it.value }
    }

    fun showDua(context: Context): Boolean =
        prefs(context).getBoolean("show_dua", true)

    /** Font size in sp for the frameless Du'a bar (12..30, default 18). */
    fun duaFontSizeSp(context: Context): Int {
        val p = prefs(context)
        if (p.contains("dua_font_sp")) {
            return p.getInt("dua_font_sp", 18).coerceIn(12, 30)
        }
        return when (p.getString("dua_size", "medium")) {
            "small" -> 14
            "large" -> 24
            else -> 18
        }
    }

    fun setDuaFontSizeSp(context: Context, sp: Int) {
        prefs(context).edit().putInt("dua_font_sp", sp.coerceIn(12, 30)).apply()
    }

    /** "auto" | "white" | "black" | "gold" | "mint" | "sky" */
    fun duaTextColor(context: Context): String =
        prefs(context).getString("dua_text_color", "auto") ?: "auto"

    fun setDuaTextColor(context: Context, value: String) {
        prefs(context).edit().putString("dua_text_color", value).apply()
    }

    fun speedTheme(context: Context): String =
        prefs(context).getString("speed_theme", "mint") ?: "mint"

    fun obdAddress(context: Context): String? =
        prefs(context).getString("obd_device_address", null)

    fun obdName(context: Context): String? =
        prefs(context).getString("obd_device_name", null)

    fun setObdDevice(context: Context, name: String?, address: String?) {
        val e = prefs(context).edit()
        if (address == null) e.remove("obd_device_address").remove("obd_device_name")
        else e.putString("obd_device_address", address).putString("obd_device_name", name ?: address)
        e.apply()
    }

    fun carBluetoothAddress(context: Context): String? =
        prefs(context).getString("car_bt_address", null)

    fun carBluetoothName(context: Context): String? =
        prefs(context).getString("car_bt_name", null)

    fun setCarBluetoothDevice(context: Context, name: String?, address: String?) {
        val e = prefs(context).edit()
        if (address == null) e.remove("car_bt_address").remove("car_bt_name")
        else e.putString("car_bt_address", address).putString("car_bt_name", name ?: address)
        e.apply()
    }

    fun tirePsi(context: Context): String =
        prefs(context).getString("tire_psi_summary", "2.3 / 2.3 · 2.3 / 2.3 BAR") ?: "2.3 / 2.3 · 2.3 / 2.3 BAR"

    fun setTirePsi(context: Context, value: String) {
        prefs(context).edit().putString("tire_psi_summary", value).apply()
    }

    fun setBool(context: Context, key: String, value: Boolean) {
        prefs(context).edit().putBoolean(key, value).apply()
    }

    fun showClock(context: Context): Boolean = prefs(context).getBoolean("show_clock", true)
    fun showPrayer(context: Context): Boolean = prefs(context).getBoolean("show_prayer", true)
    fun showNowPlaying(context: Context): Boolean = prefs(context).getBoolean("show_now_playing", true)

    fun carTheme(context: Context): String =
        prefs(context).getString("car_theme", "amoled") ?: "amoled"

    fun setCarTheme(context: Context, value: String) {
        prefs(context).edit().putString("car_theme", value).apply()
    }

    /** "classic" (default) | "feminine" | "sporty" */
    fun iconTheme(context: Context): String =
        prefs(context).getString("icon_theme", "classic") ?: "classic"

    fun setIconTheme(context: Context, value: String) {
        prefs(context).edit().putString("icon_theme", value).apply()
    }

    /** "frameless" (default) | "circle" | "squircle" | "hex" */
    fun iconShape(context: Context): String =
        prefs(context).getString("icon_shape", "frameless") ?: "frameless"

    fun setIconShape(context: Context, value: String) {
        prefs(context).edit().putString("icon_shape", value).apply()
    }

    /** Icon size scale percentage (75..135, default 100). */
    fun iconScale(context: Context): Int =
        prefs(context).getInt("icon_scale", 100).coerceIn(75, 135)

    fun setIconScale(context: Context, percent: Int) {
        prefs(context).edit().putInt("icon_scale", percent.coerceIn(75, 135)).apply()
    }

    fun carClockStyle(context: Context): String =
        prefs(context).getString("car_clock_style", "digital") ?: "digital"

    fun setCarClockStyle(context: Context, value: String) {
        prefs(context).edit().putString("car_clock_style", value).apply()
    }

    fun carAccentHue(context: Context): Int =
        prefs(context).getInt("car_accent_hue", -1)

    fun setCarAccentHue(context: Context, hue: Int) {
        prefs(context).edit().putInt("car_accent_hue", hue).apply()
    }

    fun carAccentColor(context: Context): Int {
        val hue = carAccentHue(context)
        if (hue in 0..360) {
            return android.graphics.Color.HSVToColor(floatArrayOf(hue.toFloat(), 0.68f, 0.92f))
        }
        return when (carTheme(context)) {
            "midnight" -> android.graphics.Color.parseColor("#4FC3F7")
            "crimson" -> android.graphics.Color.parseColor("#FF5252")
            "gold" -> android.graphics.Color.parseColor("#FFD54F")
            else -> android.graphics.Color.parseColor("#5ED3A8")
        }
    }

    fun carBgColor(context: Context): Int = when (carTheme(context)) {
        "midnight" -> android.graphics.Color.parseColor("#0A101D")
        "crimson" -> android.graphics.Color.parseColor("#120A0D")
        "gold" -> android.graphics.Color.parseColor("#12100A")
        else -> android.graphics.Color.parseColor("#0B0D0E")
    }

    fun geminiApiKey(context: Context): String {
        val raw = prefs(context).getString("gemini_api_key", "")?.trim().orEmpty()
        if (raw.isEmpty()) return ""
        if (!raw.startsWith(KeystoreCrypto.PREFIX)) {
            setGeminiApiKey(context, raw)
            return raw
        }
        return KeystoreCrypto.decrypt(raw)
    }

    fun setGeminiApiKey(context: Context, key: String) {
        val trimmed = key.trim()
        val stored = if (trimmed.isEmpty()) "" else KeystoreCrypto.encrypt(trimmed)
        prefs(context).edit().putString("gemini_api_key", stored).apply()
    }

    /** "auto" (default: offline <-> Gemini by connectivity) | "offline" | "api". */
    fun voiceMode(context: Context): String =
        prefs(context).getString("voice_mode", "auto") ?: "auto"

    fun setVoiceMode(context: Context, mode: String) {
        prefs(context).edit().putString("voice_mode", mode).apply()
    }

    /**
     * Which microphone the assistant uses: "auto" (default: car/headset Bluetooth mic for commands when
     * one is connected, phone mic otherwise) | "phone" | "bluetooth" (also for the always-on wake-word
     * listening -- keeps a Bluetooth SCO link open, so music plays at call quality while it is on).
     */
    fun voiceMicSource(context: Context): String =
        prefs(context).getString("voice_mic_source", "auto") ?: "auto"

    fun setVoiceMicSource(context: Context, source: String) {
        prefs(context).edit().putString("voice_mic_source", source).apply()
    }

    /** Re-open the mic automatically after a Gemini answer, for follow-up questions. */
    fun followUpListening(context: Context): Boolean =
        prefs(context).getBoolean("voice_follow_up", false)

    fun setFollowUpListening(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("voice_follow_up", enabled).apply()
    }

    fun wakeWordEnabled(context: Context): Boolean =
        prefs(context).getBoolean("wake_word_enabled", false)

    fun setWakeWordEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("wake_word_enabled", enabled).apply()
    }

    fun ambientEdgeEnabled(context: Context): Boolean =
        prefs(context).getBoolean("ambient_edge_enabled", true)

    fun setAmbientEdgeEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("ambient_edge_enabled", enabled).apply()
    }

    fun showVoiceDock(context: Context): Boolean =
        prefs(context).getBoolean("show_voice_dock", true)

    fun setShowVoiceDock(context: Context, show: Boolean) {
        prefs(context).edit().putBoolean("show_voice_dock", show).apply()
    }

    /** "rgb" (default) or "theme" */
    fun ambientMode(context: Context): String =
        prefs(context).getString("ambient_mode", "rgb") ?: "rgb"

    fun setAmbientMode(context: Context, mode: String) {
        prefs(context).edit().putString("ambient_mode", mode).apply()
    }

    /** 1 = normal, 2 = wide (default), 3 = extra wide */
    fun ambientSpread(context: Context): Int =
        prefs(context).getInt("ambient_spread", 2).coerceIn(1, 3)

    fun setAmbientSpread(context: Context, spread: Int) {
        prefs(context).edit().putInt("ambient_spread", spread.coerceIn(1, 3)).apply()
    }

    fun reduceMotion(context: Context): Boolean =
        prefs(context).getBoolean("reduce_motion", false)

    fun setReduceMotion(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("reduce_motion", enabled).apply()
    }

    fun readingsShow(context: Context, key: String): Boolean =
        prefs(context).getBoolean("readings_show_$key", true)

    fun setReadingsShow(context: Context, key: String, show: Boolean) {
        prefs(context).edit().putBoolean("readings_show_$key", show).apply()
    }

    fun lastVidangeDate(context: Context): String =
        prefs(context).getString("last_vidange_date", "") ?: ""

    fun setLastVidangeDate(context: Context, date: String) {
        prefs(context).edit().putString("last_vidange_date", date).apply()
    }

    fun lastVidangeKm(context: Context): Int =
        prefs(context).getInt("last_vidange_km", 0)

    fun setLastVidangeKm(context: Context, km: Int) {
        prefs(context).edit().putInt("last_vidange_km", km.coerceAtLeast(0)).apply()
    }

    fun vidangeIntervalKm(context: Context): Int =
        prefs(context).getInt("vidange_interval_km", 7500)

    fun setVidangeIntervalKm(context: Context, km: Int) {
        prefs(context).edit().putInt("vidange_interval_km", km).apply()
    }

    data class WallpaperItem(val id: String, val label: String, val isBuiltIn: Boolean)

    const val WALLPAPER_NONE = "none"

    private val builtInWallpapers = listOf(
        WallpaperItem("asset:bg_studio_dark.jpg", "أستوديو داكن (GX3 Pro)", true),
        WallpaperItem("asset:bg_mountain_twilight.jpg", "طريق جبلي ليلي", true),
        WallpaperItem("asset:bg_studio_light.jpg", "أستوديو فاتح (GX3 Pro)", true),
    )

    fun wallpapersDir(context: Context): java.io.File =
        java.io.File(context.filesDir, "wallpapers").apply { if (!exists()) mkdirs() }

    private fun legacyBackgroundFile(context: Context): java.io.File =
        java.io.File(context.filesDir, "custom_bg.jpg")

    fun activeWallpaper(context: Context): String {
        val saved = prefs(context).getString("active_wallpaper", null)
        if (!saved.isNullOrBlank()) return saved
        return if (legacyBackgroundFile(context).exists()) "legacy:custom_bg.jpg" else WALLPAPER_NONE
    }

    fun setActiveWallpaper(context: Context, id: String) {
        prefs(context).edit().putString("active_wallpaper", id).apply()
    }

    fun listWallpapers(context: Context): List<WallpaperItem> = buildList {
        add(WallpaperItem(WALLPAPER_NONE, "بدون صورة (لون الثيم)", true))
        addAll(builtInWallpapers)
        val legacy = legacyBackgroundFile(context)
        if (legacy.exists()) {
            add(WallpaperItem("legacy:custom_bg.jpg", "خلفية مخصصة سابقة", false))
        }
        val files = wallpapersDir(context).listFiles()
            ?.filter { it.isFile && (it.name.endsWith(".jpg", true) || it.name.endsWith(".png", true)) }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()
        files.forEachIndexed { idx, f ->
            add(WallpaperItem("file:${f.name}", "صورة محفوظة #${idx + 1}", false))
        }
    }

    fun saveCustomWallpaper(context: Context, bmp: android.graphics.Bitmap): String {
        val name = "wp_${System.currentTimeMillis()}.jpg"
        val out = java.io.File(wallpapersDir(context), name)
        out.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
        val id = "file:$name"
        setActiveWallpaper(context, id)
        return id
    }

    fun deleteCustomWallpaper(context: Context, id: String) {
        when {
            id.startsWith("file:") -> {
                val f = java.io.File(wallpapersDir(context), id.removePrefix("file:"))
                if (f.exists()) f.delete()
            }
            id == "legacy:custom_bg.jpg" -> {
                val f = legacyBackgroundFile(context)
                if (f.exists()) f.delete()
            }
        }
        if (activeWallpaper(context) == id) setActiveWallpaper(context, WALLPAPER_NONE)
    }

    fun cycleNextWallpaper(context: Context): WallpaperItem {
        val all = listWallpapers(context)
        val cur = activeWallpaper(context)
        val idx = all.indexOfFirst { it.id == cur }
        val next = all[(idx + 1) % all.size]
        setActiveWallpaper(context, next.id)
        return next
    }

    fun loadWallpaperBitmap(context: Context, id: String, maxDim: Int = 1920): android.graphics.Bitmap? {
        if (id == WALLPAPER_NONE || id.isBlank()) return null
        return runCatching {
            when {
                id.startsWith("asset:") -> {
                    val assetPath = "wallpapers/" + id.removePrefix("asset:")
                    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    context.assets.open(assetPath).use { android.graphics.BitmapFactory.decodeStream(it, null, bounds) }
                    var sample = 1
                    while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) sample *= 2
                    context.assets.open(assetPath).use {
                        android.graphics.BitmapFactory.decodeStream(
                            it,
                            null,
                            android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
                        )
                    }
                }
                id.startsWith("file:") -> {
                    val f = java.io.File(wallpapersDir(context), id.removePrefix("file:"))
                    if (!f.exists()) return null
                    decodeFileScaled(f, maxDim)
                }
                id == "legacy:custom_bg.jpg" -> {
                    val f = legacyBackgroundFile(context)
                    if (!f.exists()) return null
                    decodeFileScaled(f, maxDim)
                }
                else -> null
            }
        }.getOrNull()
    }

    fun loadActiveWallpaperBitmap(context: Context, maxDim: Int = 1920): android.graphics.Bitmap? =
        loadWallpaperBitmap(context, activeWallpaper(context), maxDim)

    private fun decodeFileScaled(f: java.io.File, maxDim: Int): android.graphics.Bitmap? {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(f.path, bounds)
        var sample = 1
        while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) sample *= 2
        return android.graphics.BitmapFactory.decodeFile(
            f.path,
            android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
        )
    }


    // --- Car identity & first-time onboarding wizard (v1.7.13-beta) ---
    fun setupWizardDone(context: Context): Boolean =
        prefs(context).getBoolean("setup_wizard_done", false)

    fun setSetupWizardDone(context: Context, done: Boolean) {
        prefs(context).edit().putBoolean("setup_wizard_done", done).apply()
    }

    /** "geely" | "livan" | "coolray" | "supermax" */
    fun carModel(context: Context): String =
        prefs(context).getString("car_model", "geely") ?: "geely"

    fun setCarModel(context: Context, model: String) {
        prefs(context).edit().putString("car_model", model).apply()
    }

    /** "auto" (CVT) | "manual" */
    fun carTransmission(context: Context): String =
        prefs(context).getString("car_transmission", "auto") ?: "auto"

    fun setCarTransmission(context: Context, transmission: String) {
        prefs(context).edit().putString("car_transmission", transmission).apply()
    }

    /** Custom title rendered top-center on the car home screen. */
    fun carHeaderTitle(context: Context): String =
        prefs(context).getString("car_header_title", "")?.trim() ?: ""

    fun setCarHeaderTitle(context: Context, title: String) {
        prefs(context).edit().putString("car_header_title", title.trim()).apply()
    }

    fun applyCarProfileDefaults(context: Context, model: String, transmission: String) {
        val effectiveTx = if (model == "supermax") "manual" else transmission
        prefs(context).edit()
            .putString("car_model", model)
            .putString("car_transmission", effectiveTx)
            .putBoolean("tile_cvt", effectiveTx == "auto")
            .apply()
    }

    fun defaultHeaderForModel(model: String): String = when (model) {
        "livan" -> "Livan X3 Pro"
        "coolray" -> "Geely Coolray"
        "supermax" -> "SuperMax"
        else -> "Geely GX3 Pro"
    }

}
