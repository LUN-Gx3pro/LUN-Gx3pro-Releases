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
import app.x3pro.video.YOUTUBE_KIDS_URL
import app.x3pro.video.YOUTUBE_URL
import app.x3pro.video.CarVideoEncoder
import app.x3pro.video.VideoEncoder
import app.x3pro.video.WeatherProvider
import org.json.JSONObject
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean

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
    private var encoder: VideoEncoder? = null
    private var pxc: PxcChannel? = null
    private val features = CarFeatures(context)
    private val display = CarDisplay(context, buildList {
        add(CarHomePresentation.Tile(ui.getString(R.string.car_tile_phone_screen), R.drawable.ic_tile_phone_screen, "tile_mirror") { openMirror() })
        add(CarHomePresentation.Tile("YouTube", R.drawable.ic_tile_youtube, "tile_youtube") { openYouTube() })
        add(CarHomePresentation.Tile("YouTube Kids", R.drawable.ic_tile_youtube_kids, "tile_youtube_kids") { openYouTubeKids() })
        add(CarHomePresentation.Tile(ui.getString(R.string.car_tile_drama_live), R.drawable.ic_tile_drama_live, "tile_drama_live") { openDramaLive() })
        add(CarHomePresentation.Tile(ui.getString(R.string.car_tile_radio), R.drawable.ic_tile_radio, "tile_radio") { openRadio() })
        add(CarHomePresentation.Tile(ui.getString(R.string.car_tile_quran), R.drawable.ic_tile_quran, "tile_quran") { openQuran() })
        add(CarHomePresentation.Tile(ui.getString(R.string.car_tile_readings), R.drawable.ic_tile_readings, "tile_readings") { openReadings() })
        add(CarHomePresentation.Tile("عداد CVT", R.drawable.ic_tile_cvt, "tile_cvt") { openCvt() })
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
            encoderCodecConfig = null
            // In direct video the car keeps getting AA's stream (and its SPS/PPS).
            if (!aaDirect) codecConfig = null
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
        pullQueueLimit = if (aaDirect) DIRECT_PULL_QUEUE else if (video) VIDEO_PULL_QUEUE else MAX_PULL_QUEUE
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
                    "encFps=$encoderFps video=$videoMode reqs=$frameRequests sent=$framesSent enc=$framesEncoded" +
                    if (aaDirect) " direct: aaFrames=$directFrames idr=$directIdrs noFrame=$directNoFrames" else "",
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
        }
        app.x3pro.video.VoiceOverlayController.clearSession()
        aaWatchdog.removeCallbacks(aaWatchdogTick)
        statsHandler.removeCallbacks(streamHealthTick)
        app.x3pro.aa.AaReconnectBus.onVideoSettingsChanged = null
        app.x3pro.aa.AaSessionProbe.active?.stop()
        aaDecoder?.stop()
        aaDecoder = null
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

    private var aaDecoder: app.x3pro.aa.AaVideoDecoder? = null

    /**
     * Starts the real AA receiver (app.x3pro.aa.AaSessionProbe -- the
     * old AaTlsReceiver above this comment used to be wired here, but it's
     * a dead end that never got past a raw TLS handshake; superseded) and
     * shows its decoded video + live touch on the car's own screen, at
     * whatever resolution Settings > Video actually negotiates. Audio plays
     * on the *phone's* speaker -- CarbitLink's own wire protocol doesn't
     * carry audio to the car at all yet (not implemented anywhere, mirroring
     * included), so that's a separate, later piece of work.
     */
    // Confirmed from a real logcat capture: openAndroidAuto()'s only guard
    // was checking AaSessionProbe.active on the CALLING thread, but the
    // probe itself isn't created until partway through the background
    // Thread below -- a real gap where `active` is still null (old probe
    // just stopped, new one not constructed yet) that TWO calls can both
    // walk through at once (e.g. the watchdog's own restart racing a tap on
    // the AA tile a moment later). Both then ran their own independent
    // accessibility-toggle check concurrently -- one's "server not up, tap
    // Start" stepped on the other's freshly-started session by tapping
    // "Stop" on it instead (the overflow menu read stale "on" state),
    // killing a session that had just barely connected (session failed:
    // Connection reset, immediately after that tap, logged live).
    @Volatile private var openingAa = false
    private val aaServerRecoveryRequested = AtomicBoolean(false)

    private fun openAndroidAuto() {
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            app.x3pro.video.RadioPlayerHolder.stop()
            app.x3pro.video.QuranPlayerHolder.stop(context)
        }
        if (app.x3pro.aa.AaSessionProbe.active != null) {
            display.setStatus(ui.getString(R.string.car_status_aa_running))
            showAaSurface()
            return
        }
        synchronized(this) {
            if (openingAa) {
                logger.log("openAndroidAuto: already opening -- ignoring concurrent call")
                return
            }
            openingAa = true
        }
        display.setStatus(ui.getString(R.string.car_status_aa_checking))
        logger.log("openAndroidAuto: checking 127.0.0.1:5277 before starting")
        Thread({
          // try/finally: any exception below used to leave openingAa=true forever, after which
          // every later tap on the AA tile was silently ignored until the app was restarted.
          try {
            fun serverUp() = isListening(5277)
            var up = serverUp()
            if (!up) {
                if (app.x3pro.settings.AppSettings.autoStartHeadUnitServer(context)) {
                    // Start is state-aware: it taps only when AA's menu says
                    // the server is off. A failed TCP probe alone must never
                    // trigger a Stop action on an enabled server.
                    logger.log("openAndroidAuto: server not accepting TCP -- requesting safe start")
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        display.setStatus(ui.getString(R.string.car_status_aa_starting))
                        app.x3pro.accessibility.HeadUnitServerLauncher.start(context)
                    }
                    Thread.sleep(2500)
                    up = serverUp()
                    if (!up) logger.log("openAndroidAuto: server did not accept TCP after start request; continuing without another toggle")
                } else {
                    // "Auto-start head unit server" is off (Settings > Connection) --
                    // the owner wants to flip AA's developer-mode switch themselves,
                    // not have this app drive the accessibility service for them.
                    // Just tell them, same notification the "service not enabled"
                    // path already uses, no accessibility automation triggered.
                    logger.log("openAndroidAuto: server not listening, auto-start disabled -- notifying only")
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        display.setStatus(ui.getString(R.string.car_status_aa_start_manually))
                        app.x3pro.accessibility.HeadUnitServerLauncher.notifyOpenAndroidAutoManually(context)
                    }
                }
            }
            // Confirmed from a real logcat capture: exiting AA closes our
            // socket, which kicks off gearhead's OWN teardown of the whole
            // car-projection session (releases automotive projection, tears
            // down its displays, disconnects its car-client connector --
            // that disconnect logged TWICE, ~2.1s apart). The dev-mode
            // socket (127.0.0.1:5277) stays listening the whole time since
            // only the specific session tore down, not the server itself --
            // so reopening right after exit used to skip straight to a new
            // AaSessionProbe with no delay at all, landing while gearhead's
            // teardown was still mid-flight (its window manager was still
            // "tearing down a window that's still in use" a second after
            // our new probe had already started). Give it the same grace
            // window the accessibility-retry path already gets.
            if (up) Thread.sleep(650)
            logger.log("openAndroidAuto: starting AA session probe")
            val probe = app.x3pro.aa.AaSessionProbe(context)
            probe.onInitialConnectionFailure = { error ->
                val canRecover = app.x3pro.settings.AppSettings.autoStartHeadUnitServer(context) &&
                    app.x3pro.accessibility.HeadUnitServerLauncher.isAccessibilityServiceEnabled(context)
                if (canRecover && aaServerRecoveryRequested.compareAndSet(false, true)) {
                    logger.log("AA startup handshake failed (${error.javaClass.simpleName}) -- requesting one state-aware server recovery")
                    val main = android.os.Handler(android.os.Looper.getMainLooper())
                    main.post { app.x3pro.accessibility.HeadUnitServerLauncher.recover(context) }
                    // Give accessibility automation time to read the menu,
                    // perform at most one Stop/Start cycle, and let Gearhead
                    // reopen its listener before the next protocol attempt.
                    main.postDelayed({
                        if (display.mode == CarDisplay.Mode.AA && app.x3pro.aa.AaSessionProbe.active == null) {
                            openAndroidAuto()
                        }
                    }, AA_SERVER_RECOVERY_RETRY_MS)
                    true
                } else false
            }
            probe.start()
            android.os.Handler(android.os.Looper.getMainLooper()).post { showAaSurface() }
          } catch (t: Throwable) {
            logger.log("openAndroidAuto failed: ${t.javaClass.simpleName}: ${t.message}")
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                display.setStatus(ui.getString(R.string.car_status_aa_start_manually))
            }
          } finally {
            openingAa = false
          }
        }, "AA-server-check").start()
    }

    /**
     * Auto-recovery for a frozen (not disconnected) AA session: the TCP
     * socket can stay open with no data ever arriving again (head unit
     * reboot on the AA side, a wedged gearhead service, etc.) without
     * throwing anything AaSessionProbe's own reconnect logic would catch --
     * that logic only fires on an actual socket/TLS error. This polls
     * [AaSessionProbe.lastVideoFrameAt] and, if it's gone stale while the
     * car is actually showing the AA screen, tears down and restarts the
     * whole session instead of leaving a dead picture up indefinitely.
     */
    private val aaWatchdog = android.os.Handler(android.os.Looper.getMainLooper())
    // Confirmed from a real log: when gearhead's own head-unit-server is
    // wedged/recovering, a fixed 10s stall timeout fires faster than it can
    // actually come back -- every restarted probe's FIRST attempt alone (TLS
    // handshake against an unresponsive peer) was eating most of that 10s,
    // so the watchdog kept killing and replacing the probe (always logging
    // "attempt 1/8", never getting to attempt 2) every ~10-15s for 42
    // straight seconds before one attempt happened to land. That's a worse,
    // self-inflicted version of "have to restart head unit server" -- back
    // off the stall threshold on each consecutive watchdog-triggered restart
    // instead of hammering it at the same fixed interval forever.
    private var watchdogRestartStreak = 0
    private val aaWatchdogTick = object : Runnable {
        override fun run() {
            val probe = app.x3pro.aa.AaSessionProbe.active
            if (display.mode == CarDisplay.Mode.AA) {
                if (probe == null) {
                    // The session ended on its own (e.g. the phone's AA app
                    // sent a clean SHUTDOWN_REQUEST -- see AaSessionProbe)
                    // rather than CarSession's own UI ever calling
                    // AaSessionProbe.stop(). Without this the car was left
                    // staring at AA's last frozen frame forever instead of
                    // falling back to X3Pro's own home screen, the way a
                    // real head unit returns to its launcher when AA exits.
                    logger.log("AA watchdog: session ended on its own -- returning to car home")
                    watchdogRestartStreak = 0
                    display.showHome()
                } else {
                    val staleMs = System.currentTimeMillis() - probe.lastVideoFrameAt
                    if (probe.hasReceivedVideo && !probe.isConnectionActive) {
                        // AaSessionProbe owns reconnects after EOF/reset and
                        // deliberately backs off between attempts. Do not
                        // mistake that quiet backoff window for a frozen,
                        // still-connected video stream and cancel the retry.
                        aaWatchdog.postDelayed(this, AA_WATCHDOG_CHECK_MS)
                        return
                    }
                    if (!probe.hasReceivedVideo) {
                        val startupMs = staleMs
                        if (startupMs > AA_WATCHDOG_STARTUP_MS) {
                            logger.log("AA watchdog: no video after ${startupMs}ms startup grace -- restarting session")
                            app.x3pro.diagnostics.PerfStats.aaReconnects++
                            watchdogRestartStreak++
                            probe.stop()
                            aaWatchdog.postDelayed({ if (display.mode == CarDisplay.Mode.AA) openAndroidAuto() }, AA_TEARDOWN_RESTART_DELAY_MS)
                        }
                        aaWatchdog.postDelayed(this, AA_WATCHDOG_CHECK_MS)
                        return
                    }
                    val stallThreshold = (AA_WATCHDOG_STALL_MS * (1 shl watchdogRestartStreak.coerceAtMost(3)))
                        .coerceAtMost(AA_WATCHDOG_STALL_MAX_MS)
                    if (staleMs > stallThreshold) {
                        logger.log("AA watchdog: no video frame in ${staleMs}ms (threshold ${stallThreshold}ms, " +
                            "streak $watchdogRestartStreak) -- restarting session")
                        app.x3pro.diagnostics.PerfStats.aaReconnects++
                        watchdogRestartStreak++
                        probe.stop()
                        aaWatchdog.postDelayed({ if (display.mode == CarDisplay.Mode.AA) openAndroidAuto() }, AA_TEARDOWN_RESTART_DELAY_MS)
                    } else if (staleMs < AA_WATCHDOG_CHECK_MS) {
                        // A frame actually arrived since the last tick -- the
                        // session is genuinely healthy again, not just early
                        // in its grace window. Reset the backoff.
                        watchdogRestartStreak = 0
                    }
                }
            }
            aaWatchdog.postDelayed(this, AA_WATCHDOG_CHECK_MS)
        }
    }

    private fun showAaSurface() {
        aaWatchdog.removeCallbacks(aaWatchdogTick)
        aaWatchdog.postDelayed(aaWatchdogTick, AA_WATCHDOG_CHECK_MS)
        // No mid-session resolution/DPI renegotiation exists in AA (confirmed,
        // see roadmap.md) -- the only way to apply a changed video setting is
        // a full reconnect, so arm the bus SettingsActivity signals through.
        app.x3pro.aa.AaReconnectBus.onVideoSettingsChanged = {
            logger.log("AA video settings changed -- reconnecting session")
            app.x3pro.aa.AaSessionProbe.active?.stop()
            // Confirmed from a real log: reconnecting immediately after
            // stop() got a healthy TCP connect but then silence -- no
            // VERSION_RESPONSE ever, watchdog restarting every 10s with the
            // same result, needing a full app/server restart to recover.
            // This is a *warm* restart (gearhead had a live session we just
            // yanked away), not the cold-start "service not up yet" case --
            // it likely needs a moment to actually tear down the old
            // session before it's ready to service a new one. A brief
            // grace period before reconnecting, same idea as the existing
            // accessibility-auto-start delay, gives it that room instead of
            // racing it.
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ openAndroidAuto() }, 1500)
        }
        val config = app.x3pro.aa.AaServiceDiscovery.configFromSettings(context)
        val fillMode = app.x3pro.settings.AppSettings.aaFillMode(context)
        logger.log(
            "AA config: resolution=${config.resolution.width}x${config.resolution.height} " +
                "fps=${config.frameRate} density=${config.density} " +
                "widthMargin=${config.widthMargin} heightMargin=${config.heightMargin} " +
                "autoCrop=${app.x3pro.settings.AppSettings.aaAutoCrop(context)} fillMode=$fillMode " +
                "carScreen=${app.x3pro.link.CarScreenInfo.width}x${app.x3pro.link.CarScreenInfo.height}",
        )
        // My first attempt at this fix (guarding on AaSessionProbe.active ===
        // myProbe) was wrong -- confirmed wrong by a real log, a fresh probe
        // still died ~2ms after starting, every single restart. The actual
        // mechanism: ANY restart (watchdog, settings change) dismisses the
        // OLD AaCarPresentation as part of building a new one, even though
        // we're staying in AA mode the whole time. That old presentation's
        // surfaceDestroyed teardown is indistinguishable from "user left AA
        // for Home/Mirror" by probe identity alone -- active already points
        // at the brand-new probe by the time it fires, so the old guard was
        // always true. The real signal for "did the user actually leave AA"
        // is display.mode: showHome()/showMirror() set it away from AA
        // *before* dismissing this presentation, while an in-place restart
        // sets it to AA first and only then dismisses -- so checking it here
        // tells the two cases apart correctly.
        val myProbe = app.x3pro.aa.AaSessionProbe.active
        val directWanted = app.x3pro.settings.AppSettings.aaDirectVideo(context) &&
            app.x3pro.link.CarScreenInfo.width > 0 && (config.widthMargin > 0 || config.heightMargin > 0 ||
                (config.resolution.width == app.x3pro.link.CarScreenInfo.width && config.resolution.height == app.x3pro.link.CarScreenInfo.height))
        if (app.x3pro.settings.AppSettings.aaDirectVideo(context) && !directWanted) {
            logger.log("direct video: on in Settings but the AA frame can't be cropped to the car screen -- using decode/re-encode")
        }
        display.showAa(
            videoWidth = config.resolution.width,
            videoHeight = config.resolution.height,
            widthMargin = config.widthMargin,
            heightMargin = config.heightMargin,
            onSurface = { surface ->
                if (surface != null && directWanted) {
                    // Direct video: AA's own H.264 goes to the car; nothing
                    // is decoded here and the presentation stays black.
                    aaDecoder?.stop()
                    aaDecoder = null
                    enterDirect(config)
                    myProbe?.attachVideoSink { _, nal -> onAaDirectFrame(nal) }
                } else if (surface != null) {
                    exitDirect()
                    val dec = app.x3pro.aa.AaVideoDecoder(config.resolution.width, config.resolution.height)
                    dec.start(surface)
                    aaDecoder = dec
                    myProbe?.attachVideoSink { ts, nal -> aaDecoder?.feed(ts, nal) }
                } else {
                    // Left AA (Home, car key, session ended): back to our own
                    // encoder. An in-place AA restart stays in AA mode and
                    // re-enters direct video from the new presentation.
                    if (display.mode != app.x3pro.video.CarDisplay.Mode.AA) exitDirect()
                    // Leaving the AA tile (Home/Mirror picked instead) used to
                    // just detach the video sink, leaving AaSessionProbe's TLS
                    // connection to the phone's own head-unit-server mode
                    // sitting open in the background indefinitely. Actually
                    // end the session so the phone disconnects for real --
                    // but only when we really left AA mode, not when this is
                    // just the previous presentation's own teardown mid-restart.
                    if (display.mode != app.x3pro.video.CarDisplay.Mode.AA &&
                        app.x3pro.aa.AaSessionProbe.active === myProbe
                    ) {
                        myProbe?.stop()
                    }
                    aaDecoder?.stop()
                    aaDecoder = null
                }
            },
            onTouch = { pointers, actionIndex, action ->
                app.x3pro.aa.AaSessionProbe.active?.sendTouch(pointers, actionIndex, action)
            },
        )
    }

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

    private fun openYouTubeKids() {
        display.showWeb(YOUTUBE_KIDS_URL)
        setVideoMode(true)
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
            app.x3pro.voice.VoiceIntent.YOUTUBE -> openYouTube()
            app.x3pro.voice.VoiceIntent.DRAMA -> openDramaLive()
            app.x3pro.voice.VoiceIntent.SETTINGS -> openSettings()
            app.x3pro.voice.VoiceIntent.READINGS -> openReadings()
            app.x3pro.voice.VoiceIntent.PRAYER -> openPrayer()
            app.x3pro.voice.VoiceIntent.ANDROID_AUTO -> openAndroidAuto()
            app.x3pro.voice.VoiceIntent.HOME -> exitToHome()
            app.x3pro.voice.VoiceIntent.CLOSE_RADIO -> {
                app.x3pro.video.RadioPlayerHolder.stop()
                if (display.mode == CarDisplay.Mode.RADIO) exitToHome()
            }
            app.x3pro.voice.VoiceIntent.CLOSE_QURAN -> {
                app.x3pro.video.QuranPlayerHolder.stop(context)
                if (display.mode == CarDisplay.Mode.QURAN) exitToHome()
            }
            // Leaving AA mode is what ends the session: the AA surface teardown (see showAaSurface)
            // stops the probe and decoder once display.mode is no longer AA.
            app.x3pro.voice.VoiceIntent.CLOSE_ANDROID_AUTO -> {
                if (display.mode == CarDisplay.Mode.AA) exitToHome()
                else if (app.x3pro.aa.AaSessionProbe.active != null) app.x3pro.aa.AaSessionProbe.active?.stop()
            }
            // The WebView (YouTube / Maps / drama) is destroyed on leaving, which also ends its audio.
            app.x3pro.voice.VoiceIntent.CLOSE_YOUTUBE -> if (display.mode == CarDisplay.Mode.WEB) exitToHome()
            app.x3pro.voice.VoiceIntent.CLOSE_SCREEN -> if (display.mode != CarDisplay.Mode.HOME) exitToHome()
            else -> return false
        }
        return true
    }

    /** "خذني إلى X" -> route to X; "أقرب X" -> search X near the car. Opens Google Maps directly. */
    private fun openNavigation(req: app.x3pro.voice.NavRequest) {
        logger.log("voice navigation: ${req.kind} '${req.query}'")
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
        // Settings > Android Auto > "Jump straight to Android Auto" had a
        // getter (AppSettings.aaAutoLaunch) but nothing ever called it --
        // confirmed live, the toggle did nothing. This is the first point in
        // a session where the car display actually exists to switch away
        // from; only do it once per session (display.attach() re-runs this
        // on every real CONFIG_CAPTURE, not just the first).
        if (!autoLaunchedAa && app.x3pro.settings.AppSettings.aaAutoLaunch(context)) {
            autoLaunchedAa = true
            openAndroidAuto()
        }
    }

    @Volatile private var autoLaunchedAa = false

    override fun onStartVideo(): Boolean {
        encoder?.requestKeyFrame()
        return encoder != null
    }

    override fun onTouch(action: Int, x: Int, y: Int) {
        val c = config ?: return
        if (aaDirect) {
            directTouch(c, action, x, y)
            return
        }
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
        // Direct video can't ask AA for a fresh IDR: restart the car's decoder
        // from AA's latest one (codecConfig still holds AA's SPS/PPS).
        if (aaDirect) directLastIdr?.let {
            logger.log("direct video: data stream reopened -- replaying AA's last IDR")
            onEncodedFrame(it, false, true)
        }
        ConnectionStateHolder.update { it.copy(phase = ConnectionPhase.STREAMING) }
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
                if (aaDirect) {
                    // Re-sending one of AA's P-frames would make the car decode
                    // it twice (corrupt picture). Answer "no frame" (int32 0,
                    // CarbitLink's own reply when it has nothing, see
                    // roadmap.md "Mirror data") and let the car pull again.
                    if (pendingRequests > 0 && dataStream === stream) {
                        pendingRequests--
                        stream.write(MirrorDataChannel.NO_FRAME)
                        directNoFrames++
                    }
                    return@synchronized
                }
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

    // --- Direct video: Android Auto's H.264 straight to the car ---
    //
    // Normal AA path: AA's H.264 -> AaVideoDecoder -> our virtual display ->
    // CarVideoEncoder -> car. Direct video skips the middle: AA's own access
    // units go to the car as they are, with only the SPS's frame-cropping
    // fields rewritten (H264Sps) so the car's decoder drops AA's black
    // margin and gets exactly its own panel size. Our encoder keeps running
    // (it owns the CONFIG_CAPTURE surface) but its output is not sent.

    @Volatile private var aaDirect = false
    /** Pixels to crop off AA's frame: left, right, top, bottom. */
    @Volatile private var directCrop: IntArray? = null
    /** AA content size (touch space). */
    @Volatile private var directContent: Pair<Int, Int> = 0 to 0
    /** Our own encoder's SPS/PPS, restored when direct video ends. */
    private var encoderCodecConfig: ByteArray? = null
    private var directFrames = 0L
    private var directIdrs = 0L
    private var directNoFrames = 0L
    private var lastDirectIdrAt = 0L
    private var directSpsLogged = false
    /** AA's latest IDR (SPS already rewritten), replayed if the car reopens its data stream. */
    @Volatile private var directLastIdr: ByteArray? = null
    private var lastDirectMoveAt = 0L

    private fun onEncoderOutput(data: ByteArray, isConfig: Boolean, isKey: Boolean) {
        if (isConfig) synchronized(frameLock) { encoderCodecConfig = data }
        if (aaDirect) return
        onEncodedFrame(data, isConfig, isKey)
    }

    private fun enterDirect(config: app.x3pro.aa.AaServiceDiscovery.Config) {
        val wm = config.widthMargin
        val hm = config.heightMargin
        synchronized(frameLock) {
            directCrop = intArrayOf(wm / 2, wm - wm / 2, hm / 2, hm - hm / 2)
            directContent = (config.resolution.width - wm) to (config.resolution.height - hm)
            if (!aaDirect) {
                aaDirect = true
                directFrames = 0; directIdrs = 0; directNoFrames = 0
                lastDirectIdrAt = 0L
                directSpsLogged = false
                directLastIdr = null
            }
            // The car's decoder restarts on AA's own SPS/PPS + IDR.
            codecConfig = null
            configSent = false
            waitingForKey = true
            discardingUntilKeyframe = false
            pullQueue.clear()
            lastSentFrame = null
            lastKeyFrame = null
            lastStarvationRepeat = null
        }
        pullQueueLimit = DIRECT_PULL_QUEUE
        logger.log("direct video ON: AA ${config.resolution.width}x${config.resolution.height} " +
            "margins ${wm}x$hm -> car ${directContent.first}x${directContent.second}")
    }

    private fun exitDirect() {
        if (!aaDirect) return
        synchronized(frameLock) {
            aaDirect = false
            directCrop = null
            directLastIdr = null
            codecConfig = encoderCodecConfig
            configSent = false
            waitingForKey = true
            discardingUntilKeyframe = false
            pullQueue.clear()
            lastSentFrame = null
            lastKeyFrame = null
            lastStarvationRepeat = null
        }
        pullQueueLimit = if (videoMode) VIDEO_PULL_QUEUE else MAX_PULL_QUEUE
        encoder?.requestKeyFrame()
        logger.log("direct video OFF: aaFrames=$directFrames idr=$directIdrs noFrame=$directNoFrames")
    }

    /** One AA access unit (or its SPS/PPS), on the probe's media thread. */
    private fun onAaDirectFrame(nal: ByteArray) {
        if (!aaDirect) return
        val crop = directCrop ?: return
        val hasSps = app.x3pro.aa.H264Sps.containsSps(nal)
        val data = if (hasSps) app.x3pro.aa.H264Sps.addCrop(nal, crop[0], crop[1], crop[2], crop[3]) else nal
        if (hasSps && !directSpsLogged) {
            directSpsLogged = true
            val before = app.x3pro.aa.H264Sps.info(nal)
            val after = app.x3pro.aa.H264Sps.info(data)
            logger.log("direct video: AA SPS profile=${before?.profileIdc} level=${before?.levelIdc} " +
                "${before?.width}x${before?.height} -> cropped ${after?.width}x${after?.height}" +
                if (data === nal) " (SPS NOT rewritten)" else "")
        }
        val isKey = app.x3pro.aa.H264Sps.hasNal(data, 5)
        // AA's MEDIA_CODEC_CONFIG is SPS/PPS alone; treat it like an encoder's codec config.
        val isConfig = hasSps && !isKey && !app.x3pro.aa.H264Sps.hasNal(data, 1)
        if (!isConfig) {
            directFrames++
            if (isKey) {
                directIdrs++
                val now = android.os.SystemClock.elapsedRealtime()
                if (directIdrs <= 5 || directIdrs % 20 == 0L) {
                    logger.log("direct video: AA IDR #$directIdrs (${data.size} bytes)" +
                        if (lastDirectIdrAt > 0) ", ${now - lastDirectIdrAt}ms since the previous one" else "")
                }
                lastDirectIdrAt = now
                directLastIdr = data
            }
        }
        onEncodedFrame(data, isConfig, isKey)
    }

    /** Car touch straight to AA: the car shows exactly AA's content region, so it's a plain rescale. */
    private fun directTouch(c: CaptureConfig, action: Int, x: Int, y: Int) {
        if (action == android.view.MotionEvent.ACTION_MOVE) {
            val now = android.os.SystemClock.uptimeMillis()
            if (now - lastDirectMoveAt < 30) return
            lastDirectMoveAt = now
        }
        val (cw, ch) = directContent
        if (cw <= 0 || ch <= 0 || c.width <= 0 || c.height <= 0) return
        val ax = (x.toLong() * cw / c.width).toInt().coerceIn(0, cw - 1)
        val ay = (y.toLong() * ch / c.height).toInt().coerceIn(0, ch - 1)
        // MotionEvent DOWN/UP/MOVE (0/1/2) are AA's own action codes too (see AaCarPresentation).
        app.x3pro.aa.AaSessionProbe.active?.sendTouch(listOf(Triple(ax, ay, 0)), 0, action)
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
