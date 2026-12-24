package app.x3pro.link

import android.content.Context
import android.hardware.usb.UsbAccessory
import android.media.projection.MediaProjection
import android.util.Log
import app.x3pro.connection.ConnectionPhase
import app.x3pro.connection.ConnectionStateHolder
import app.x3pro.R
import app.x3pro.diagnostics.DiagnosticLogger
import app.x3pro.usb.UsbAccessoryConnection
import app.x3pro.video.CarDisplay
import app.x3pro.video.CarHomePresentation
import app.x3pro.video.DRAMA_LIVE_URL
import app.x3pro.video.YOUTUBE_MUSIC_URL
import app.x3pro.video.YOUTUBE_URL
import app.x3pro.video.CarVideoEncoder
import app.x3pro.video.VideoEncoder
import app.x3pro.video.WeatherProvider
import org.json.JSONObject
import java.util.ArrayDeque

/**
 * One connection to the head unit: ADB transport, PXC control, mirror
 * control/data, H.264 encoder and what's on the car screen.
 */
class CarSession(
    private val context: Context,
    private val accessory: UsbAccessory?,
    private val phone: PhoneActions,
    private val onEnded: (String) -> Unit,
) : MirrorHost {
    /** Strings in the app language (see AppLanguage.uiContext); re-read so a language switch applies. */
    private val ui: Context get() = app.x3pro.i18n.AppLanguage.uiContext(context)


    interface PhoneActions {
        fun requestScreenCapture()
        fun back()
    }

    private val logger = DiagnosticLogger(context, "car-session")
    private var transport: CarTransport? = null
    private var config: CaptureConfig? = null
    private var lastBitRate: Int = -1
    private var playedConnectChime: Boolean = false
    private var encoder: VideoEncoder? = null
    private var pxc: PxcChannel? = null
    private val features = CarFeatures(context)
    private val display = CarDisplay(context, buildList {
        add(CarHomePresentation.Tile(ui.getString(R.string.car_tile_phone_screen), R.drawable.ic_tile_phone_screen, "tile_mirror") { openMirror() })
        add(CarHomePresentation.Tile("YouTube", R.drawable.ic_tile_youtube, "tile_youtube") { openYouTube() })
        add(CarHomePresentation.Tile("YouTube Music", R.drawable.ic_tile_youtube_music, "tile_youtube_music") { openYouTubeMusic() })
        add(CarHomePresentation.Tile(ui.getString(R.string.car_tile_drama_live), R.drawable.ic_tile_drama_live, "tile_drama_live") { openDramaLive() })
        add(CarHomePresentation.Tile(ui.getString(R.string.car_tile_radio), R.drawable.ic_tile_radio, "tile_radio") { openRadio() })
        add(CarHomePresentation.Tile(ui.getString(R.string.car_tile_quran), R.drawable.ic_tile_quran, "tile_quran") { openQuran() })
        add(CarHomePresentation.Tile(ui.getString(R.string.car_tile_readings), R.drawable.ic_tile_readings, "tile_readings") { openReadings() })
        add(CarHomePresentation.Tile("عداد CVT", R.drawable.ic_tile_cvt, "tile_cvt") { openCvt() })
        add(CarHomePresentation.Tile(ui.getString(R.string.car_tile_tpms), R.drawable.ic_tile_tpms, "tile_tpms") { openTpms() })
        add(CarHomePresentation.Tile("الدليل", R.drawable.ic_tile_guide, "tile_guide") { openGuide() })
        add(CarHomePresentation.Tile(ui.getString(R.string.car_tile_prayer), R.drawable.ic_tile_prayer, "tile_prayer") { openPrayer() })
        add(CarHomePresentation.Tile(ui.getString(R.string.car_tile_assistant), R.drawable.ic_tile_assistant, "tile_assistant") { openAssistant() })
        add(CarHomePresentation.Tile(ui.getString(R.string.car_tile_settings), R.drawable.ic_tile_settings, "tile_settings") { openSettings() })
    }, onBack = { phone.back() }, onExit = ::exitToHome)

    private fun exitToHome(): Unit { display.showHome(); setVideoMode(false) }

    // Adaptive bitrate for full-motion content (YouTube). The static home
    // screen runs at the car's negotiated base; video starts there too and
    // ramps *up* toward VIDEO_MAX_BITRATE only while the link actually keeps
    // up, backing off fast the moment frames start dropping.
    @Volatile private var videoMode = false
    private var videoTarget = DEFAULT_BITRATE
    private var videoCeiling = DEFAULT_BITRATE
    private var cleanVideoFrames = 0
    private var encoderFps = 0

    /** Encoder input frame rate for the current mode. Video is capped low
     *  (VIDEO_FPS) so the encoder can't outrun the car's bursty pull and
     *  overflow the frame queue -- the measured cause of the wireless
     *  frame-drop/glitch. The home screen / AA keep the car's own cadence. */
    private fun targetFps(config: CaptureConfig): Int =
        if (config.wantFps > 0) config.wantFps else DEFAULT_PULL_FPS

    /**
     * (Re)build the encoder for [config] and point the car display at it. Only
     * the car's CONFIG_CAPTURE calls this -- NOT mode changes: rebuilding the
     * encoder mid-session stomps the input surface the live stream depends on,
     * which drops the (wireless) link. Video vs home is handled without a
     * rebuild (bitrate + pull-queue depth), see [setVideoMode].
     */
    private fun buildAndAttachEncoder(config: CaptureConfig, bitRate: Int): Boolean {
        val fps = targetFps(config)
        encoder?.release()
        val enc: VideoEncoder = CarVideoEncoder(config.encodeWidth, config.encodeHeight, fps, bitRate, ::onEncoderOutput)
        try {
            enc.start()
        } catch (e: Exception) {
            logger.log("encoder start failed: $e")
            return false
        }
        synchronized(frameLock) {
            // In direct video the car keeps getting AA's stream (and its SPS/PPS).
            codecConfig = null
            configSent = false
            pullQueue.clear()
            // Mid-session rebuild keeps the same data stream open: make the car
            // wait for this new encoder's first IDR before decoding again.
            waitingForKey = true
            discardingUntilKeyframe = false
            pendingRequests = 0
        }
        encoder = enc
        encoderFps = fps
        display.attach(enc.inputSurface, config.encodeWidth, config.encodeHeight)
        enc.requestKeyFrame()
        logger.log("encoder ${config.encodeWidth}x${config.encodeHeight}@${fps}fps ${bitRate / 1000}kbps video=$videoMode")
        return true
    }

    /**
     * Enter/leave video mode (YouTube on the car screen). No encoder
     * rebuild -- just a deeper pull queue (so bursty/jittery pulls, especially
     * over Wi-Fi, buffer instead of overflowing into a dropped-frame glitch)
     * and the adaptive-bitrate envelope. The home screen / AA keep the short
     * queue so touch stays responsive.
     */
    private fun setVideoMode(video: Boolean) {
        videoMode = video
        pullQueueLimit = if (video) VIDEO_PULL_QUEUE else MAX_PULL_QUEUE
        armVideoBitrate()
    }

    /** Reset the adaptive-bitrate envelope to the current mode's starting point. */
    private fun armVideoBitrate() {
        val enc = encoder ?: return
        val base = lastBitRate.takeIf { it > 0 } ?: DEFAULT_BITRATE
        synchronized(frameLock) {
            cleanVideoFrames = 0
            videoCeiling = if (videoMode) maxOf(base, VIDEO_MAX_BITRATE) else base
            videoTarget = base
            enc.setTargetBitrate(videoTarget)
        }
    }

    /** Caller holds [frameLock]. A dropped frame means the link is behind -- back video bitrate off hard. */
    private fun onVideoCongestion() {
        if (!videoMode) return
        cleanVideoFrames = 0
        val lowered = maxOf(videoTarget * 3 / 4, VIDEO_MIN_BITRATE)
        if (lowered != videoTarget) {
            videoTarget = lowered
            encoder?.setTargetBitrate(lowered)
        }
    }

    /** Caller holds [frameLock]. A run of clean sends means there's headroom -- nudge video bitrate up. */
    private fun onCleanVideoFrame() {
        if (!videoMode || videoTarget >= videoCeiling) return
        if (++cleanVideoFrames >= VIDEO_RAMP_FRAMES) {
            cleanVideoFrames = 0
            videoTarget = minOf(videoTarget + VIDEO_RAMP_STEP, videoCeiling)
            encoder?.setTargetBitrate(videoTarget)
        }
    }


    private val frameLock = Any()
    @Volatile private var dataStream: MirrorStream? = null
    private var codecConfig: ByteArray? = null
    private var configSent = false
    private val pullQueue = ArrayDeque<ByteArray>()
    // How many encoded frames may wait for the car to pull before we drop. Deep
    // for video (buffers Wi-Fi pull jitter -> smooth), short otherwise (low
    // latency for interactive home/AA). Set by [setVideoMode].
    @Volatile private var pullQueueLimit = MAX_PULL_QUEUE
    private var framesSent = 0L
    private var framesEncoded = 0L
    private var frameRequests = 0L
    private var pendingRequests = 0
    private var waitingForKey = true
    private var lastKeyFrame: ByteArray? = null
    // Confirmed from a real log (chatgpt-status.md "starvation" finding):
    // of 7303 total frame responses in one session, only 2777 were a fresh
    // encode -- the rest were this starvation fallback, and it was always
    // resending lastKeyFrame specifically, however old that keyframe was
    // relative to whatever the car had most recently been shown. Repeating
    // the actual last frame we sent (key or not) instead keeps every
    // fallback response the freshest thing the car has already seen, rather
    // than yanking the picture back to an arbitrarily older keyframe.
    private var lastSentFrame: ByteArray? = null
    // At most one starvation replay per encoded frame. Re-sending the same
    // cached H.264 access unit on every pull can make moving scenes visibly
    // loop/stutter while the encoder is behind.
    private var lastStarvationRepeat: ByteArray? = null

    // Periodic one-line stream-health log while a data stream is live. This is
    // the signal that identified the pull-queue-overflow glitch: it prints the
    // fresh frames/s and kbps the encoder is actually delivering, the pull
    // queue depth and pending pulls (near MAX_PULL_QUEUE == overflow/drops),
    // total drops, the adaptive bitrate target, and the encoder fps regime.
    private val statsHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val streamHealthTick = object : Runnable {
        override fun run() {
            if (dataStream == null) return
            val q: Int; val pend: Int
            synchronized(frameLock) { q = pullQueue.size; pend = pendingRequests }
            logger.log(
                "stream: ${app.x3pro.diagnostics.PerfStats.summary()} " +
                    "queue=$q/$pullQueueLimit pending=$pend target=${videoTarget / 1000}kbps " +
                    "encFps=$encoderFps video=$videoMode reqs=$frameRequests sent=$framesSent enc=$framesEncoded"
            )
            statsHandler.postDelayed(this, STREAM_LOG_MS)
        }
    }
    private fun startStreamHealthLog() {
        statsHandler.removeCallbacks(streamHealthTick)
        statsHandler.postDelayed(streamHealthTick, STREAM_LOG_MS)
    }

    fun start(): Boolean {
        app.x3pro.video.VoiceOverlayController.setCommandHandler(context) { cmd -> handleVoiceCommand(cmd) }
        app.x3pro.video.VoiceOverlayController.startWakeWord(context)
        val accessory = accessory ?: return false
        val conn = UsbAccessoryConnection.open(context, accessory) ?: run {
            logger.log("openAccessory() returned null")
            return false
        }
        logger.log("Opened accessory ${accessory.manufacturer}/${accessory.model}")
        ConnectionStateHolder.update {
            it.copy(phase = ConnectionPhase.ATTACHED, accessoryManufacturer = accessory.manufacturer,
                accessoryModel = accessory.model, lastError = null)
        }
        features.start()
        transport = AdbTransport(conn, logger, channels(), ::onTransportClosed).also { it.start() }
        startWeatherUpdates()
        return true
    }

    /** The same channels over the car's Wi-Fi Direct TCP connections (no USB). */
    fun startWireless() {
        app.x3pro.video.VoiceOverlayController.setCommandHandler(context) { cmd -> handleVoiceCommand(cmd) }
        app.x3pro.video.VoiceOverlayController.startWakeWord(context)
        features.start()
        transport = SocketTransport(logger, channels(), ::onTransportClosed).also { it.start() }
        startWeatherUpdates()
    }

    private fun channels(): (String) -> AdbTransport.StreamHandler? {
        val pxc = PxcChannel(logger, { info -> onClientInfo(info) }, features::replyBody).also { this.pxc = it }
        val ctrl = MirrorControlChannel(logger, this, context)
        val data = MirrorDataChannel(logger, this)
        return { service ->
            when (service) {
                "tcp:10922" -> pxc
                "tcp:10921" -> ctrl
                "tcp:10920" -> data
                else -> null
            }
        }
    }

    private fun onTransportClosed(reason: String) {
        Log.i(TAG, "transport closed: $reason")
        release()
        if (reason == "stopped by user") {
            ConnectionStateHolder.update { it.copy(phase = ConnectionPhase.DISCONNECTED, lastError = null) }
        } else {
            ConnectionStateHolder.update { it.copy(phase = ConnectionPhase.ERROR, lastError = reason) }
        }
        onEnded(reason)
    }

    @Volatile private var weatherThread: Thread? = null

    private fun startWeatherUpdates() {
        weatherThread = Thread({
            try {
                while (!Thread.currentThread().isInterrupted) {
                    WeatherProvider.fetchWeather(ui)?.let {
                        app.x3pro.voice.CarTelemetryStore.updateWeather(it)   // offline voice answer "كيف الطقس"
                        display.setWeather(it)
                    }
                    Thread.sleep(15 * 60 * 1000L)
                }
            } catch (_: InterruptedException) {
            }
        }, "CarWeather").also { it.isDaemon = true; it.start() }
    }

    fun stop() {
        transport?.stop("stopped by user") ?: release()
    }

    fun setProjection(projection: MediaProjection) {
        val show = mirrorWanted
        mirrorWanted = false
        display.setProjection(projection, showMirrorNow = show)
        logger.log("Screen capture granted (showMirror=$show)")
    }

    private fun release() {
        // Radio / Quran now survive leaving their screen; once the car link is gone there is no
        // on-car stop button, so don't leave them playing on the phone speaker.
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            app.x3pro.video.RadioPlayerHolder.stop()
            app.x3pro.video.QuranPlayerHolder.stop(context)
            app.x3pro.video.YouTubeMusicHolder.stop()
        }
        app.x3pro.video.VoiceOverlayController.clearSession()
        statsHandler.removeCallbacks(streamHealthTick)
        weatherThread?.interrupt()
        weatherThread = null
        android.os.Handler(android.os.Looper.getMainLooper()).post { features.stop() }
        encoder?.release()
        encoder = null
        display.release()
        synchronized(frameLock) { dataStream = null; pullQueue.clear() }
    }

    private fun onClientInfo(info: JSONObject) {
        logger.log("Head unit: ${info.optString("HUName")} screenType=${info.optInt("screenType")} " +
            "mirror=${info.optBoolean("supportScreenMirroring")} touch=${info.optBoolean("supportScreenTouch")}")
    }

    // --- car home screen actions ---

    @Volatile private var mirrorWanted = false

    private fun openMirror() {
        if (display.showMirror()) return
        mirrorWanted = true
        askForCapture()
    }

    private fun openYouTube() {
        display.showWeb(YOUTUBE_URL)
        setVideoMode(true)
    }

    private fun openYouTubeMusic() {
        display.showWeb(YOUTUBE_MUSIC_URL)
        setVideoMode(false)
    }

    private fun openDramaLive() {
        display.showWeb(DRAMA_LIVE_URL)
        setVideoMode(true)
    }



    private fun openRadio() {
        // Radio is a static list + audio; no full-motion video, so it stays in
        // the low-latency (non-video) encoder regime.
        display.showRadio()
        setVideoMode(false)
    }

    private fun openQuran() {
        // Lists + audio only; keep the low-latency (non-video) encoder regime like radio.
        display.showQuran()
        setVideoMode(false)
    }

    private fun openPrayer() {
        // Static screen; keep the low-latency (non-video) encoder regime.
        display.showPrayer()
        setVideoMode(false)
    }

    private fun openReadings() {
        display.showReadings()
        setVideoMode(false)
    }

    private fun openTpms() {
        display.showTpms()
        setVideoMode(false)
    }

    private fun openCvt() {
        display.showCvt()
        setVideoMode(false)
    }

    private fun openGuide() {
        display.showGuide()
        setVideoMode(false)
    }

    private fun openSettings() {
        display.showSettings()
        setVideoMode(false)
    }

    private fun openAssistant() {
        app.x3pro.video.VoiceOverlayController.activate(context)
    }

    private fun handleVoiceCommand(raw: String): Boolean {
        // Matching lives in VoiceCommandRouter (normalised Arabic, tested); this only maps to screens.
        when (app.x3pro.voice.VoiceCommandRouter.match(raw)) {
            app.x3pro.voice.VoiceIntent.NAVIGATE -> {
                val req = app.x3pro.voice.VoiceCommandRouter.navRequest(raw)
                if (req != null) openNavigation(req)
            }
            app.x3pro.voice.VoiceIntent.MAPS -> Unit
            app.x3pro.voice.VoiceIntent.QURAN -> openQuran()
            app.x3pro.voice.VoiceIntent.RADIO -> openRadio()
            app.x3pro.voice.VoiceIntent.YOUTUBE_MUSIC -> openYouTubeMusic()
            app.x3pro.voice.VoiceIntent.YOUTUBE -> openYouTube()
            app.x3pro.voice.VoiceIntent.DRAMA -> openDramaLive()
            app.x3pro.voice.VoiceIntent.SETTINGS -> openSettings()
            app.x3pro.voice.VoiceIntent.READINGS -> openReadings()
            app.x3pro.voice.VoiceIntent.PRAYER -> openPrayer()
            app.x3pro.voice.VoiceIntent.HOME -> exitToHome()
            app.x3pro.voice.VoiceIntent.CLOSE_RADIO -> {
                app.x3pro.video.RadioPlayerHolder.stop()
                if (display.mode == CarDisplay.Mode.RADIO) exitToHome()
            }
            app.x3pro.voice.VoiceIntent.CLOSE_QURAN -> {
                app.x3pro.video.QuranPlayerHolder.stop(context)
                if (display.mode == CarDisplay.Mode.QURAN) exitToHome()
            }
            // The WebView (YouTube / Maps / drama) is destroyed on leaving, which also ends its audio.
            app.x3pro.voice.VoiceIntent.CLOSE_YOUTUBE -> {
                app.x3pro.video.YouTubeMusicHolder.stop()
                if (display.mode == CarDisplay.Mode.WEB) exitToHome()
            }
            app.x3pro.voice.VoiceIntent.CLOSE_SCREEN -> if (display.mode != CarDisplay.Mode.HOME) exitToHome()
            else -> return false
        }
        return true
    }

    /** "خذني إلى X" -> route to X; "أقرب X" -> search X near the car. Opens Google Maps directly. */
    private fun openNavigation(req: app.x3pro.voice.NavRequest) {
        logger.log("voice navigation: ${req.kind}") // the destination is private: not logged
        display.showWeb(app.x3pro.voice.VoiceNavigation.mapsUrl(req))
        setVideoMode(true)
    }

    private fun askForCapture() {
        display.setStatus(ui.getString(R.string.car_status_allow_capture))
        phone.requestScreenCapture()
    }

    // --- MirrorHost ---

    override fun onCaptureConfig(config: CaptureConfig) {
        val previous = this.config
        this.config = config
        CarScreenInfo.update(config.width, config.height)
        // Keep videoMode in sync with what's actually on the car screen, so a
        // CONFIG_CAPTURE that lands mid-playback rebuilds at the video frame
        // cap, not the full pull cadence. The actual fps choice lives in
        // targetFps() / buildAndAttachEncoder().
        videoMode = display.mode == CarDisplay.Mode.WEB
        // Settings > Video > bitrate used to be decorative -- nothing ever
        // read it, the encoder always used either the car's own requested
        // bitrate or DEFAULT_BITRATE. Now it's a floor: the car's request
        // (it may know its own decode limits) is still respected if it's
        // already asking for more than the setting.
        val settingsBitrate = app.x3pro.settings.AppSettings.videoBitrateKbps(context) * 1000
        val carBitrate = if (config.bitRate > 0) config.bitRate else DEFAULT_BITRATE
        val bitRate = maxOf(carBitrate, settingsBitrate)
        // The dongle re-sends this CONFIG_CAPTURE control message on its own
        // periodically -- not just on an actual resolution/orientation change
        // -- confirmed from a real log: it showed up twice (~9s apart) during
        // a single unbroken AA session with nothing touched on either end.
        // Tearing down and reallocating the encoder/display on every one of
        // those stomped the surface AA's own video was actively streaming
        // into (BufferQueue abandoned, frames dropped), which is the visible
        // glitch/artifacting the owner reported -- and happened right before
        // that AA session died outright. Skip the rebuild when nothing the
        // encoder actually cares about changed.
        if (encoder != null && previous == config && bitRate == lastBitRate) {
            logger.log("CONFIG_CAPTURE repeated with no change -- not rebuilding encoder")
            return
        }
        lastBitRate = bitRate
        if (!buildAndAttachEncoder(config, bitRate)) return
        display.setStatus(ui.getString(R.string.car_status_connected))
        // Arm the adaptive-bitrate envelope for whatever's on screen now.
        armVideoBitrate()
    }

    override fun onStartVideo(): Boolean {
        encoder?.requestKeyFrame()
        return encoder != null
    }

    override fun onTouch(action: Int, x: Int, y: Int) {
        val c = config ?: return
        val enc = encoder ?: return
        // Car coordinates are in its own screen size; the encoder may be a few pixels smaller.
        val fx = x * enc.width.toFloat() / c.width
        val fy = y * enc.height.toFloat() / c.height
        display.touch(action, fx, fy)
    }

    override fun onKey(key: Int) {
        logger.log("car key $key")
        // Steering-wheel voice / assistant button. onKey runs on the transport thread, but the overlay and
        // SpeechRecognizer must be touched on the MAIN thread.
        if (app.x3pro.voice.SteeringKeys.isVoiceKey(key)) {
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                app.x3pro.video.VoiceOverlayController.activate(context)
            }
            return
        }
        if (key == MirrorControlChannel.KEY_HOME || key == MirrorControlChannel.KEY_BACK) {
            display.showHome()
            display.setStatus(ui.getString(R.string.car_status_connected))
            setVideoMode(false)
        }
    }

    override fun onDataStreamOpen(stream: MirrorStream) {
        synchronized(frameLock) {
            dataStream = stream
            configSent = false
            waitingForKey = true
            pendingRequests = 0
            pullQueue.clear()
            // Don't let a starvation fallback hand a brand-new stream a
            // frame left over from the previous one. lastKeyFrame was never
            // cleared here before -- confirmed real (ChatGPT repo-grounded
            // review, 2026-11-04): on a fresh reopen lastSentFrame is null,
            // so the fallback fell through to a *stale* lastKeyFrame from
            // the prior stream, the one case waitingForKey exists to
            // prevent on the normal (non-starvation) send path.
            lastSentFrame = null
            lastKeyFrame = null
            lastStarvationRepeat = null
            discardingUntilKeyframe = false
        }
        logger.log("data stream open; encoded so far=$framesEncoded, requesting keyframe")
        ConnectionStateHolder.update { it.copy(phase = ConnectionPhase.STREAMING) }
        if (!playedConnectChime) {
            playedConnectChime = true
            app.x3pro.video.CarAudioRouter.playConnectionChime()
        }
        encoder?.requestKeyFrame()
        startStreamHealthLog()
    }

    override fun onDataStreamClosed(stream: MirrorStream) {
        synchronized(frameLock) { if (dataStream === stream) dataStream = null }
        statsHandler.removeCallbacks(streamHealthTick)
        logger.log("data stream closed; requests=$frameRequests sent=$framesSent encoded=$framesEncoded")
    }

    override fun onFrameRequested(stream: MirrorStream) {
        frameRequests++
        if (frameRequests <= 3 || frameRequests % 100 == 0L) logger.log("frame request #$frameRequests (queued=${pullQueue.size})")
        synchronized(frameLock) {
            // CarbitLink blocks until the encoder has a frame instead of answering
            // "none", so hold the request and answer when the next frame lands.
            val next = pullQueue.poll()
            if (next == null) {
                pendingRequests++
                // Was unconditional here -- confirmed real (ChatGPT
                // repo-grounded review, 2026-11-04): with the car pulling at
                // ~79 req/s and the queue usually empty, this fired a sync-
                // frame request on nearly every single request, forcing
                // constant IDRs (much bigger than P-frames) instead of
                // letting the encoder's normal GOP structure run -- wasted
                // bandwidth that could've gone to actual picture quality.
                maybeRequestKeyFrame()
                scheduleStarvationCheck(stream)
                return
            }
            sendFrameLocked(stream, next)
        }
    }

    private var lastKeyFrameRequestMs = 0L

    /** Caller holds [frameLock]. Rate-limited so starvation/empty-pull don't force an IDR on nearly every frame request. */
    private fun maybeRequestKeyFrame() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastKeyFrameRequestMs < 500) return
        lastKeyFrameRequestMs = now
        encoder?.requestKeyFrame()
    }

    private val watchdog = android.os.Handler(android.os.Looper.getMainLooper())

    /**
     * If the encoder stays silent, answer with the freshest frame already
     * sent so the car never times out -- but never before this stream's own
     * first real keyframe has actually arrived ([waitingForKey]); until then
     * the pending request just stays pending rather than risk handing the
     * decoder a frame from before this stream existed. Caller holds no lock
     * on entry; the watchdog callback below takes [frameLock] itself.
     */
    private fun scheduleStarvationCheck(stream: MirrorStream) {
        watchdog.postDelayed({
            // The encoder missing its window repeatedly is a sign it's
            // genuinely behind, not a one-off -- nudge it toward a fresh IDR
            // instead of only ever resending old data (chatgpt-status.md
            // "Not yet confirmed" lead from the OpenCFLink comparison).
            synchronized(frameLock) {
                // Never fall back to any cached frame while still waiting for
                // this stream's own first real keyframe -- lastKeyFrame is
                // now cleared on reopen, so this is the empty-stream case,
                // not a stale one; sending nothing and letting the request
                // stay pending is correct here, the car already blocks.
                if (waitingForKey) return@synchronized
                maybeRequestKeyFrame()
                val repeat = lastSentFrame ?: lastKeyFrame
                if (pendingRequests > 0 && dataStream === stream && repeat != null && repeat !== lastStarvationRepeat) {
                    pendingRequests--
                    sendFrameLocked(stream, repeat)
                    lastStarvationRepeat = repeat
                }
            }
        }, ENCODER_STALL_MS)
    }

    /** Caller holds [frameLock]. Codec config always precedes the first frame. */
    private fun sendFrameLocked(stream: MirrorStream, frame: ByteArray) {
        // A real/newly selected frame makes one subsequent starvation replay
        // eligible; encoding alone does not if pull mode hasn't delivered it.
        lastStarvationRepeat = null
        val cfg = codecConfig
        if (!configSent && cfg != null) {
            stream.write(MirrorDataChannel.frame(cfg) + MirrorDataChannel.frame(frame))
            configSent = true
        } else {
            stream.write(MirrorDataChannel.frame(frame))
        }
        lastSentFrame = frame
        framesSent++
        onCleanVideoFrame()
        if (framesSent <= 3 || framesSent % 300 == 0L) logger.log("frame sent #$framesSent (${frame.size} bytes)")
    }

    private fun onEncoderOutput(data: ByteArray, isConfig: Boolean, isKey: Boolean) {
        onEncodedFrame(data, isConfig, isKey)
    }

    // Set whenever a non-key frame gets dropped instead of forwarded (queue/
    // backlog overflow). MediaCodec's internal reference chain still treats
    // that dropped frame as the previous picture, so every later P-frame we
    // *do* forward implicitly depends on a picture the car's decoder never
    // received -- that mismatch is corrupted macroblocks ("TV glitches")
    // until the next IDR. Confirmed real (real-headunit evidence review,
    // 2026-11-06): the old code only re-checked queue fullness on the next
    // frame, so as soon as the car drained one slot below MAX_PULL_QUEUE a
    // fresh non-key frame got enqueued again even though no keyframe had
    // landed yet, re-introducing the same corruption. This flag keeps
    // dropping every non-key frame until an actual keyframe arrives,
    // regardless of queue occupancy in between.
    private var discardingUntilKeyframe = false

    private fun onEncodedFrame(data: ByteArray, isConfig: Boolean, isKey: Boolean) {
        framesEncoded++
        if (!isConfig) app.x3pro.diagnostics.PerfStats.recordMirrorFrame(data.size)
        if (framesEncoded <= 2) logger.log("encoder output #$framesEncoded config=$isConfig key=$isKey ${data.size} bytes")
        val pull = (config?.wantFps ?: 0) == 0
        synchronized(frameLock) {
            if (isConfig) {
                codecConfig = data
                configSent = false
                return
            }
            if (isKey) {
                lastKeyFrame = data
                discardingUntilKeyframe = false
            } else if (discardingUntilKeyframe) {
                return
            }
            val stream = dataStream ?: return
            // The car's decoder needs to start on a keyframe.
            if (waitingForKey) {
                if (!isKey) { encoder?.requestKeyFrame(); return }
                waitingForKey = false
            }
            if (pull) {
                if (pendingRequests > 0) {
                    pendingRequests--
                    sendFrameLocked(stream, data)
                    return
                }
                if (pullQueue.size >= pullQueueLimit) {
                    if (!isKey) {
                        // Drop the whole stale backlog, not just this frame --
                        // letting the car drain MAX_PULL_QUEUE buffered-but-old
                        // frames just replays old motion instead of catching
                        // up, which is the "repeats motion" symptom.
                        app.x3pro.diagnostics.PerfStats.mirrorFramesDropped += pullQueue.size
                        pullQueue.clear()
                        discardingUntilKeyframe = true
                        onVideoCongestion()
                        encoder?.requestKeyFrame()
                        return
                    }
                    app.x3pro.diagnostics.PerfStats.mirrorFramesDropped += pullQueue.size
                    pullQueue.clear()
                }
                pullQueue.add(data)
                return
            }
            if (stream.backlogBytes() > MAX_PUSH_BACKLOG) {
                if (!isKey) {
                    stream.clearBacklog()
                    discardingUntilKeyframe = true
                    onVideoCongestion()
                    encoder?.requestKeyFrame()
                    return
                }
                stream.clearBacklog()
            }
            sendFrameLocked(stream, data)
        }
    }

    companion object {
        private const val TAG = "CarSession"
        private const val DEFAULT_BITRATE = 3_000_000
        // Adaptive video-bitrate envelope (YouTube). Starts at the car's
        // base and climbs toward MAX while the link stays clean, halving-ish
        // down to MIN on each dropped frame. RAMP_FRAMES clean sends (~1.5s at
        // 60fps) earns one +STEP step up.
        private const val VIDEO_MAX_BITRATE = 8_000_000
        private const val VIDEO_MIN_BITRATE = 2_000_000
        private const val VIDEO_RAMP_STEP = 500_000
        private const val VIDEO_RAMP_FRAMES = 90
        private const val DEFAULT_PULL_FPS = 60
        private const val STREAM_LOG_MS = 2_000L
        // Deep pull queue for video: buffers ~0.5s of Wi-Fi pull jitter so a
        // momentary stall doesn't overflow into a dropped-frame glitch. Home/AA
        // keep MAX_PULL_QUEUE so touch stays low-latency.
        private const val VIDEO_PULL_QUEUE = 30
        private const val APPSTATUS_BACKGROUND = 0x20030
        private const val MAX_PULL_QUEUE = 8
        // Direct video: AA's frames can't be re-encoded, so a dropped one
        // freezes the picture until AA's next IDR -- a little more headroom
        // than the interactive queue, still short enough for touch.
        private const val DIRECT_PULL_QUEUE = 12
        private const val ENCODER_STALL_MS = 500L
        private const val MAX_PUSH_BACKLOG = 2 * 1024 * 1024
        private const val AA_WATCHDOG_CHECK_MS = 5_000L
        private const val AA_WATCHDOG_STALL_MS = 10_000L
        private const val AA_WATCHDOG_STARTUP_MS = 60_000L
        private const val AA_WATCHDOG_STALL_MAX_MS = 60_000L
        private const val AA_TEARDOWN_RESTART_DELAY_MS = 1_500L
        private const val AA_SERVER_RECOVERY_RETRY_MS = 7_000L

        // AA's head unit server never answers again after a connection we close, so probe by bind, not connect.
        internal fun isListening(port: Int): Boolean = runCatching {
            java.net.ServerSocket(port, 1, java.net.InetAddress.getByName("127.0.0.1")).close()
            false
        }.getOrElse { it is java.net.BindException }
    }
}
