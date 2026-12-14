package app.x3pro.video

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import app.x3pro.settings.AppSettings
import app.x3pro.service.UsbLinkForegroundService
import app.x3pro.voice.BluetoothMicRouter
import app.x3pro.voice.CarTelemetryStore
import app.x3pro.voice.ConnectivityGate
import app.x3pro.voice.EnergyGate
import app.x3pro.voice.GeminiClient
import app.x3pro.voice.SilentMicMonitor
import app.x3pro.voice.VoiceBrain
import app.x3pro.voice.VoiceCommandRouter
import java.lang.ref.WeakReference
import java.util.Locale

/**
 * Car-wide floating Siri/Gemini voice overlay + optional "مرحبا جيلي" wake-word listener.
 * Attaches seamlessly above any active car screen without closing Maps, Quran, or Readings.
 *
 * Offline / API switching lives in [VoiceBrain] (policy) and [ConnectivityGate] (network state);
 * this class owns the UI, the speech recognizer lifecycle and the microphone route:
 *
 *  - Wake word: [SilentMicMonitor] (cheap AudioRecord energy gate) wakes the recognizer only when
 *    something speech-like is heard -- no continuous recognizer, no beeps. If the gate can't run it
 *    falls back to the old recognizer loop.
 *  - Commands: captured through the car / headset Bluetooth mic when one is connected
 *    ([BluetoothMicRouter]), phone mic otherwise; the Bluetooth link is released before the answer is
 *    spoken so music/navigation audio returns to normal quality.
 *  - Optional follow-up listening after a Gemini answer, and proactive spoken alerts ([announceAlert]).
 */
object VoiceOverlayController {



    private val main = Handler(Looper.getMainLooper())
    private var appContext: Context? = null
    private var commandHandler: ((String) -> Boolean)? = null

    private var activeOverlayVisible = false
    private var wasOverlayVisible = false
    private var currentStatus = "أستمع إليك..."
    private var currentTranscript = ""
    private var currentReply = ""
    private var currentOrbState = SiriGeminiOrbView.OrbState.IDLE
    private var currentRmsDb = 0f

    private var hostRef: WeakReference<FrameLayout>? = null
    private var dockBtnRef: WeakReference<SiriGeminiOrbView>? = null
    private var modeDotRef: WeakReference<View>? = null
    private var sheetRef: WeakReference<LinearLayout>? = null
    private var sheetOrbRef: WeakReference<SiriGeminiOrbView>? = null
    private var statusTvRef: WeakReference<TextView>? = null
    private var textColRef: WeakReference<LinearLayout>? = null
    private var transcriptTvRef: WeakReference<WordPillsFlowView>? = null
    private var replyTvRef: WeakReference<WordPillsFlowView>? = null

    private var activeRecognizer: SpeechRecognizer? = null
    private var wakeRecognizer: SpeechRecognizer? = null
    private var wakeRunning = false

    // v1.6.0-beta
    private const val TAG = "VoiceOverlay"
    private const val MAX_FOLLOW_UPS = 3
    private var monitor: SilentMicMonitor? = null
    private val monitorGate = EnergyGate()
    private var useLegacyWake = false
    private var btHeldForWake = false
    private var btHeldForCapture = false
    private var followUpPending = false
    private var followUpChain = 0
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    private val autoDismissRunnable = Runnable { dismiss() }
    private val wakeRestartRunnable = Runnable { if (wakeRunning && !activeOverlayVisible) startWakeCycle() }

    /** Called (main thread) when the validated-internet state flips: refresh the status dot. */
    private val connectivityListener: (Boolean) -> Unit = { updateModeDot() }

    fun setCommandHandler(ctx: Context, handler: (String) -> Boolean) {
        appContext = ctx.applicationContext
        commandHandler = handler
        ConnectivityGate.start(ctx)
        ConnectivityGate.addListener(connectivityListener)
        ensureTts(ctx.applicationContext)
        CarTelemetryStore.alertSink = { text -> announceAlert(text) }
    }

    /** True while a car session is attached (wake-word listening only makes sense then). */
    fun hasSession(): Boolean = commandHandler != null

    fun clearSession() {
        stopWakeWord()
        dismiss()
        commandHandler = null
        CarTelemetryStore.alertSink = null
        GeminiClient.clearSession()   // short conversation memory ends with the session
        ConnectivityGate.removeListener(connectivityListener)
        ConnectivityGate.stop()
    }

    fun refreshWakeWordState(ctx: Context) {
        appContext = ctx.applicationContext
        if (AppSettings.wakeWordEnabled(ctx)) {
            // Re-apply route settings (e.g. the mic source was just changed): drop the current monitor and
            // any Bluetooth link, then begin a fresh cycle.
            stopMonitor()
            releaseWakeBt()
            startWakeWord(ctx)
            if (wakeRunning && !activeOverlayVisible) {
                main.removeCallbacks(wakeRestartRunnable)
                main.post(wakeRestartRunnable)
            }
        } else {
            stopWakeWord()
        }
    }

    fun startWakeWord(ctx: Context) {
        appContext = ctx.applicationContext
        if (!AppSettings.wakeWordEnabled(ctx)) return
        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        if (!SpeechRecognizer.isRecognitionAvailable(ctx)) return
        // Listening with the screen off needs a foreground service of type "microphone" (Android 11+).
        UsbLinkForegroundService.promoteMic(ctx)
        if (wakeRunning) return
        wakeRunning = true
        main.post { if (wakeRunning && !activeOverlayVisible) startWakeCycle() }
    }

    fun stopWakeWord() {
        wakeRunning = false
        main.removeCallbacks(wakeRestartRunnable)
        main.post {
            stopMonitor()
            releaseWakeBt()
            runCatching { wakeRecognizer?.destroy() }
            wakeRecognizer = null
        }
    }

    private var showDockFlag = true

    fun attachHost(context: Context, container: FrameLayout, showDockButton: Boolean = true) {
        if (container.findViewWithTag<View>("voice_overlay_sheet") != null) return
        showDockFlag = showDockButton
        appContext = context.applicationContext
        ConnectivityGate.start(context)
        ConnectivityGate.addListener(connectivityListener)
        ensureTts(context.applicationContext)

        fun dp(v: Int) = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics
        ).toInt()

        // Docked floating mini Siri/Gemini orb at top-end corner
        // The new neon grille emblem on its own: no round plate / border around it.
        val dockOrb = SiriGeminiOrbView(context).apply {
            logoOnly = true
            staticIdle = true
            setState(SiriGeminiOrbView.OrbState.IDLE)
            setOnClickListener { activate(context) }
        }
        val dockAllowed = showDockButton && app.x3pro.settings.AppSettings.showVoiceDock(context)
        if (!dockAllowed) dockOrb.visibility = View.GONE
        // Tiny status dot on the orb's corner: green = Gemini reachable, amber = local commands only.
        val modeDot = View(context).apply {
            isClickable = false
            isFocusable = false
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#F59E0B"))
                setStroke(dp(1), Color.parseColor("#B80B0E14"))
            }
            if (!dockAllowed) visibility = View.GONE
        }
        val dockWrapper = FrameLayout(context).apply {
            addView(dockOrb, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(modeDot, FrameLayout.LayoutParams(dp(12), dp(12)).apply {
                gravity = Gravity.TOP or Gravity.END
            })
        }
        val dockLp = FrameLayout.LayoutParams(dp(78), dp(48)).apply {
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            marginEnd = dp(10)
        }
        container.addView(dockWrapper, dockLp)

        // Assistant while it runs: only the animated emblem, with no panel / border around it.
        // The recognised text and the reply float under it as plain shadowed text (can be switched
        // off with "show_voice_text").
        val sheet = LinearLayout(context).apply {
            tag = "voice_overlay_sheet"
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            visibility = if (activeOverlayVisible) View.VISIBLE else View.GONE
            setOnClickListener { dismiss() }
        }

        val bigOrb = SiriGeminiOrbView(context).apply {
            setState(currentOrbState)
            setRmsDb(currentRmsDb)
        }
        sheet.addView(bigOrb, LinearLayout.LayoutParams(dp(250), dp(128)))

        fun floatingText(tv: TextView) = tv.apply {
            gravity = Gravity.CENTER
            setShadowLayer(dp(6).toFloat(), 0f, dp(1).toFloat(), Color.parseColor("#E6000000"))
        }
        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val statusTv = TextView(context).apply {
            text = currentStatus
            setTextColor(Color.WHITE)
            textSize = 13f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(dp(12), dp(4), dp(12), dp(4))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(Color.parseColor("#EB000000"))
            }
        }
        val transcriptTv = WordPillsFlowView(context, centered = true, textSizeSp = 15f).apply {
            if (currentTranscript.isNotEmpty()) setWords(currentTranscript, wordByWord = false)
            visibility = if (currentTranscript.isNotEmpty()) View.VISIBLE else View.GONE
        }
        val replyTv = WordPillsFlowView(context, centered = true, textSizeSp = 17f).apply {
            if (currentReply.isNotEmpty()) setWords(currentReply, wordByWord = true)
            visibility = if (currentReply.isNotEmpty()) View.VISIBLE else View.GONE
        }
        textCol.addView(statusTv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        textCol.addView(transcriptTv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        textCol.addView(replyTv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        sheet.addView(textCol, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val sheetLp = FrameLayout.LayoutParams(
            dp(560),
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(10)
        }
        container.addView(sheet, sheetLp)

        hostRef = WeakReference(container)
        dockBtnRef = WeakReference(dockOrb)
        modeDotRef = WeakReference(modeDot)
        sheetRef = WeakReference(sheet)
        sheetOrbRef = WeakReference(bigOrb)
        statusTvRef = WeakReference(statusTv)
        textColRef = WeakReference(textCol)
        transcriptTvRef = WeakReference(transcriptTv)
        replyTvRef = WeakReference(replyTv)

        syncUi()
        updateModeDot()
    }

    fun activate(ctx: Context, preCapturedCommand: String? = null) {
        followUpChain = 0
        activateInternal(ctx, preCapturedCommand)
    }

    private fun activateInternal(ctx: Context, preCapturedCommand: String?) {
        val c = appContext ?: ctx.applicationContext
        main.removeCallbacks(autoDismissRunnable)
        main.removeCallbacks(wakeRestartRunnable)
        stopMonitor()
        runCatching { wakeRecognizer?.destroy() }
        wakeRecognizer = null
        followUpPending = false

        activeOverlayVisible = true
        currentReply = ""
        currentTranscript = preCapturedCommand?.let { "أنت: $it" } ?: ""
        syncUi()

        if (!preCapturedCommand.isNullOrBlank()) {
            processUtterance(c, preCapturedCommand)
            return
        }

        if (c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            currentOrbState = SiriGeminiOrbView.OrbState.IDLE
            currentStatus = "يرجى منح إذن الميكروفون من الهاتف"
            syncUi()
            scheduleDismiss(3200L)
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(c)) {
            currentOrbState = SiriGeminiOrbView.OrbState.IDLE
            currentStatus = "خدمة التعرف الصوتي غير متاحة"
            syncUi()
            scheduleDismiss(3200L)
            return
        }

        // Car / headset microphone over Bluetooth when connected; any failure falls back to the phone mic.
        if (!btHeldForCapture && VoiceBrain.useBluetoothForCapture(c)) {
            btHeldForCapture = true
            currentOrbState = SiriGeminiOrbView.OrbState.THINKING
            currentStatus = "جاري الاتصال بميكروفون السيارة..."
            syncUi()
            BluetoothMicRouter.acquire(c) { ok ->
                if (!activeOverlayVisible) {
                    releaseCaptureBt(c)
                } else {
                    if (!ok) {
                        releaseCaptureBt(c)
                        Log.i(TAG, "Bluetooth mic not available -> phone mic")
                    }
                    beginCapture(c)
                }
            }
        } else {
            beginCapture(c)
        }
    }

    private fun beginCapture(c: Context) {
        val offline = VoiceBrain.useOfflineRecognition(c)
        currentOrbState = SiriGeminiOrbView.OrbState.LISTENING
        currentStatus = when {
            btHeldForCapture && offline -> "أستمع إليك... (ميكروفون السيارة، دون إنترنت)"
            btHeldForCapture -> "أستمع إليك... (ميكروفون السيارة)"
            offline -> "أستمع إليك... (دون إنترنت)"
            else -> "أستمع إليك..."
        }
        syncUi()
        startListening(c, offline, VoiceBrain.DEFAULT_LANG, 0)
    }

    private fun releaseCaptureBt(c: Context) {
        if (!btHeldForCapture) return
        btHeldForCapture = false
        BluetoothMicRouter.release(c)
    }

    private fun releaseWakeBt() {
        if (!btHeldForWake) return
        btHeldForWake = false
        appContext?.let { BluetoothMicRouter.release(it) }
    }

    /**
     * (Re)starts the recognizer. On a cloud/network failure it retries once on-device, and when
     * the "ar-DZ" language pack is missing it retries with generic "ar" -- the driver never has
     * to do anything for the switch to happen.
     */
    private fun createRecognizer(ctx: Context, preferOnDevice: Boolean): SpeechRecognizer =
        if (preferOnDevice && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx)
        ) {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)
        } else {
            SpeechRecognizer.createSpeechRecognizer(ctx)
        }

    private fun startListening(c: Context, preferOffline: Boolean, lang: String, tries: Int) {
        runCatching { activeRecognizer?.destroy() }
        val sr = createRecognizer(c, preferOffline)
        activeRecognizer = sr
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                currentStatus = if (preferOffline) "تحدث الآن... (دون إنترنت)" else "تحدث الآن..."
                syncUi()
            }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {
                currentRmsDb = rmsdB
                sheetOrbRef?.get()?.setRmsDb(rmsdB)
            }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {
                currentOrbState = SiriGeminiOrbView.OrbState.THINKING
                currentStatus = "جاري المعالجة..."
                syncUi()
            }
            override fun onError(error: Int) {
                if (!activeOverlayVisible) return
                val plan = VoiceBrain.nextRecognitionPlan(error, preferOffline, lang, tries)
                if (plan != null) {
                    main.postDelayed({
                        if (activeOverlayVisible) startListening(c, plan.preferOffline, plan.lang, tries + 1)
                    }, 150L)
                    return
                }
                releaseCaptureBt(c)
                currentOrbState = SiriGeminiOrbView.OrbState.IDLE
                currentStatus = VoiceBrain.recognizerErrorMessage(error)
                syncUi()
                val needsPack = error == VoiceBrain.ERROR_LANGUAGE_NOT_SUPPORTED || error == VoiceBrain.ERROR_LANGUAGE_UNAVAILABLE
                scheduleDismiss(if (needsPack) 6500L else 2600L)
            }
            override fun onResults(results: Bundle?) {
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                releaseCaptureBt(c)   // back to normal audio quality before the answer is spoken
                if (text.isBlank()) {
                    dismiss()
                } else {
                    processUtterance(c, text)
                }
            }
            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                if (partial.isNotBlank()) {
                    currentTranscript = "أنت: $partial"
                    syncUi()
                }
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        runCatching { sr.startListening(VoiceBrain.recognizerIntent(true, preferOffline, lang)) }
    }

    fun dismiss() {
        main.removeCallbacks(autoDismissRunnable)
        activeOverlayVisible = false
        followUpPending = false
        currentOrbState = SiriGeminiOrbView.OrbState.IDLE
        runCatching { activeRecognizer?.destroy() }
        activeRecognizer = null
        appContext?.let { releaseCaptureBt(it) }
        syncUi()
        if (wakeRunning) {
            main.removeCallbacks(wakeRestartRunnable)
            main.postDelayed(wakeRestartRunnable, 600L)
        }
    }

    private fun scheduleDismiss(delayMs: Long) {
        main.removeCallbacks(autoDismissRunnable)
        main.postDelayed(autoDismissRunnable, delayMs)
    }

    private fun processUtterance(ctx: Context, spoken: String) {
        currentTranscript = "أنت: $spoken"
        VoiceBrain.handle(
            ctx = ctx,
            spoken = spoken,
            hostHandler = { commandHandler?.invoke(it) ?: false },
            systemPrompt = app.x3pro.voice.GeminiClient.carSystemPrompt(ctx),
            onThinking = {
                if (activeOverlayVisible) {
                    currentOrbState = SiriGeminiOrbView.OrbState.THINKING
                    currentStatus = "جاري التفكير..."
                    syncUi()
                }
            },
            onOutcome = { outcome ->
                if (activeOverlayVisible) {
                    currentOrbState = SiriGeminiOrbView.OrbState.SPEAKING
                    followUpPending = outcome is VoiceBrain.Outcome.Answer &&
                        followUpChain < MAX_FOLLOW_UPS && AppSettings.followUpListening(ctx)
                    when (outcome) {
                        is VoiceBrain.Outcome.Done -> { currentStatus = outcome.label; currentReply = outcome.spoken }
                        is VoiceBrain.Outcome.Answer -> { currentStatus = "Gemini"; currentReply = outcome.text }
                        is VoiceBrain.Outcome.Fallback -> { currentStatus = outcome.label; currentReply = outcome.text }
                    }
                    syncUi()
                    speakAndDismiss(currentReply)
                }
            },
        )
    }

    private fun ensureTts(ctx: Context) {
        if (tts != null) return
        tts = TextToSpeech(ctx) { st ->
            if (st == TextToSpeech.SUCCESS) {
                ttsReady = true
                runCatching { tts?.language = Locale("ar") }
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) {
                        if (utteranceId == "lun_orb_tts") {
                            main.post { afterSpeech() }
                        }
                    }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        main.post { followUpPending = false; scheduleDismiss(2500L) }
                    }
                })
            }
        }
    }

    private fun speakAndDismiss(text: String) {
        if (ttsReady && tts != null) {
            runCatching { tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "lun_orb_tts") }
            // safety net only; the normal end is the TTS onDone callback (long answers need longer)
            scheduleDismiss((text.length * 85L).coerceIn(6_000L, 30_000L) + 3_000L)
        } else {
            if (followUpPending) afterSpeech() else scheduleDismiss(3800L)
        }
    }

    /** Speech finished: re-open the mic for a follow-up question (if enabled) or close the panel. */
    private fun afterSpeech() {
        if (followUpPending && activeOverlayVisible) {
            followUpPending = false
            followUpChain++
            main.removeCallbacks(autoDismissRunnable)
            main.postDelayed({
                val c = appContext
                if (c != null && activeOverlayVisible) activateInternal(c, null)
            }, 400L)
        } else {
            followUpPending = false
            scheduleDismiss(2200L)
        }
    }

    /**
     * Proactive spoken alert (coolant too hot, battery low). Returns true only if it was announced; false
     * when the driver is mid-conversation or TTS isn't ready yet, so the caller retries on the next sample.
     */
    fun announceAlert(text: String): Boolean {
        val c = appContext ?: return false
        ensureTts(c)
        if (activeOverlayVisible || !ttsReady || tts == null) return false
        main.removeCallbacks(wakeRestartRunnable)
        stopMonitor()
        runCatching { wakeRecognizer?.destroy() }
        wakeRecognizer = null
        activeOverlayVisible = true
        followUpPending = false
        currentOrbState = SiriGeminiOrbView.OrbState.SPEAKING
        currentStatus = "تنبيه"
        currentTranscript = ""
        currentReply = text
        syncUi()
        speakAndDismiss(text)
        return true
    }

    /** Re-evaluates dock visibility right away (called when "show_voice_dock" is toggled in car settings). */
    fun refreshDock() {
        main.post { syncUi() }
    }

    private fun updateModeDot() {
        val c = appContext ?: return
        val color = if (VoiceBrain.apiReady(c)) "#5ED3A8" else "#F59E0B"
        (modeDotRef?.get()?.background as? GradientDrawable)?.setColor(Color.parseColor(color))
    }

    private fun syncUi() {
        val sheet = sheetRef?.get()
        val orb = sheetOrbRef?.get()
        if (activeOverlayVisible) {
            sheet?.visibility = View.VISIBLE
            if (!wasOverlayVisible && sheet != null) {
                sheet.animate().cancel()
                sheet.alpha = 0f
                sheet.scaleX = 0.02f
                sheet.scaleY = 0.02f
                sheet.post {
                    sheet.pivotX = sheet.width / 2f
                    sheet.pivotY = (orb?.height?.toFloat() ?: sheet.height.toFloat()) / 2f
                    sheet.animate()
                        .alpha(1f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(280L)
                        .setInterpolator(OvershootInterpolator(1.25f))
                        .start()
                }
            }
        } else {
            sheet?.animate()?.cancel()
            sheet?.visibility = View.GONE
            transcriptTvRef?.get()?.clear()
            replyTvRef?.get()?.clear()
        }
        wasOverlayVisible = activeOverlayVisible

        val dockAllowed = showDockFlag && (appContext?.let { app.x3pro.settings.AppSettings.showVoiceDock(it) } ?: true)
        val dockVisible = !activeOverlayVisible && dockAllowed
        dockBtnRef?.get()?.visibility = if (dockVisible) View.VISIBLE else View.GONE
        modeDotRef?.get()?.visibility = if (dockVisible) View.VISIBLE else View.GONE
        orb?.setState(currentOrbState)
        statusTvRef?.get()?.text = currentStatus
        textColRef?.get()?.visibility =
            if (appContext?.let { AppSettings.showTile(it, "show_voice_text", true) } != false) View.VISIBLE else View.GONE
        transcriptTvRef?.get()?.apply {
            if (currentTranscript.isNotEmpty()) {
                visibility = View.VISIBLE
                setWords(currentTranscript, wordByWord = false)
            } else {
                clear()
                visibility = View.GONE
            }
        }
        replyTvRef?.get()?.apply {
            if (currentReply.isNotEmpty()) {
                visibility = View.VISIBLE
                setWords(currentReply, wordByWord = true)
            } else {
                clear()
                visibility = View.GONE
            }
        }
    }

    private fun startWakeCycle() {
        val ctx = appContext ?: return
        if (!wakeRunning || activeOverlayVisible) return
        val am = ctx.getSystemService(AudioManager::class.java)
        if (am != null && am.mode != AudioManager.MODE_NORMAL) {
            main.postDelayed(wakeRestartRunnable, 3000L)   // phone call / VoIP in progress
            return
        }
        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return

        if (useLegacyWake) {
            runWakeRecognition { delayMs ->
                main.removeCallbacks(wakeRestartRunnable)
                main.postDelayed(wakeRestartRunnable, delayMs)
            }
        } else {
            startMonitor(ctx)
        }
    }

    private fun stopMonitor() {
        monitor?.stop()
        monitor = null
    }

    /** Silent energy gate first; the recognizer only runs when something speech-like is heard. */
    private fun startMonitor(ctx: Context) {
        stopMonitor()
        fun begin() {
            if (!wakeRunning || activeOverlayVisible) {
                releaseWakeBt()
                return
            }
            val viaBluetooth = btHeldForWake && BluetoothMicRouter.isActive()
            monitor = SilentMicMonitor(
                ctx,
                monitorGate,
                if (viaBluetooth) { { BluetoothMicRouter.preferredInputDevice(ctx) } } else null,
                { onMonitorSpeech() },
                { st -> onMonitorStatus(st) },
            ).also { it.start() }
        }
        if (!btHeldForWake && VoiceBrain.useBluetoothForWake(ctx)) {
            btHeldForWake = true
            BluetoothMicRouter.acquire(ctx) { ok ->
                if (!ok) releaseWakeBt()
                begin()
            }
        } else {
            begin()
        }
    }

    private fun onMonitorSpeech() {
        monitor = null   // the monitor ended itself and freed the mic
        if (!wakeRunning || activeOverlayVisible) return
        // onDone runs only when NO wake phrase was found (a match goes straight to activate()).
        runWakeRecognition { _ ->
            monitorGate.onFalseTrigger()   // noise, not the wake phrase: be harder to trigger for a while
            main.removeCallbacks(wakeRestartRunnable)
            main.postDelayed(wakeRestartRunnable, 300L)
        }
    }

    private fun onMonitorStatus(st: SilentMicMonitor.Status) {
        val ctx = appContext ?: return
        when (st) {
            SilentMicMonitor.Status.RUNNING -> Log.i(TAG, "silent mic monitor running")
            SilentMicMonitor.Status.SILENCED -> {
                // OS feeds zeros: usually a foreground service without the microphone type. Ask for it
                // (works once the app has been visible); the monitor keeps running and recovers by itself.
                Log.w(TAG, "mic silenced -> requesting microphone foreground type")
                UsbLinkForegroundService.promoteMic(ctx)
            }
            SilentMicMonitor.Status.UNAVAILABLE -> {
                Log.w(TAG, "silent monitor unavailable -> legacy recognizer loop")
                useLegacyWake = true
                stopMonitor()
                main.removeCallbacks(wakeRestartRunnable)
                main.post(wakeRestartRunnable)
            }
        }
    }

    /**
     * One wake-phrase recognition round (always on-device: it must not stream cabin audio).
     * [onDone] receives the suggested restart delay when NO wake phrase was found.
     */
    private var wakePreferOffline = true

    private fun runWakeRecognition(onDone: (Long) -> Unit) {
        val ctx = appContext ?: return
        runCatching { wakeRecognizer?.destroy() }
        val sr = createRecognizer(ctx, wakePreferOffline)
        wakeRecognizer = sr
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onError(error: Int) {
                if ((error == VoiceBrain.ERROR_LANGUAGE_NOT_SUPPORTED || error == VoiceBrain.ERROR_LANGUAGE_UNAVAILABLE) && wakePreferOffline) {
                    wakePreferOffline = false
                    if (wakeRunning && !activeOverlayVisible) onDone(400L)
                    return
                }
                if (error == VoiceBrain.ERROR_LANGUAGE_NOT_SUPPORTED || error == VoiceBrain.ERROR_LANGUAGE_UNAVAILABLE) {
                    wakeRunning = false
                    releaseWakeBt()
                    return
                }
                if (wakeRunning && !activeOverlayVisible) {
                    val delay = if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) 450L else 1200L
                    onDone(delay)
                }
            }
            override fun onResults(results: Bundle?) {
                val alts = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                for (text in alts) {
                    val wakeRemainder = VoiceCommandRouter.extractWake(text)
                    if (wakeRemainder != null) {
                        activate(ctx, wakeRemainder.ifBlank { null })
                        return
                    }
                }
                if (wakeRunning && !activeOverlayVisible) onDone(500L)
            }
            override fun onPartialResults(partialResults: Bundle?) {
                val alts = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                if (alts.any { VoiceCommandRouter.isWakeOnly(it) }) {
                    runCatching { sr.stopListening() }
                }
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        runCatching { sr.startListening(VoiceBrain.recognizerIntent(true, preferOffline = wakePreferOffline)) }
    }
}
