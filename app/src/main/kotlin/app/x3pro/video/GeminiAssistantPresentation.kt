package app.x3pro.video

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.x3pro.settings.AppSettings
import app.x3pro.voice.VoiceBrain
import java.util.Locale

class GeminiAssistantPresentation(
    context: Context,
    display: Display,
    onExit: () -> Unit,
    private val onCommand: (String) -> Boolean,
) : CarScreenPresentation(context, display, onExit) {

    private var content: GeminiAssistantContent? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ui = app.x3pro.i18n.AppLanguage.uiContext(this.context)
        content = buildGeminiAssistantContent(ui, onCommand).also {
            setContentView(app.x3pro.i18n.AppLanguage.directed(it.root, ui))
        }
    }

    override fun onStop() {
        content?.destroy()
        content = null
        super.onStop()
    }
}

class GeminiAssistantContent(
    val root: View,
    private val onDestroy: () -> Unit,
) {
    fun destroy() = onDestroy()
}

fun buildGeminiAssistantContent(
    context: Context,
    onCommand: (String) -> Boolean,
): GeminiAssistantContent {
    fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics).toInt()
    val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
    val match = ViewGroup.LayoutParams.MATCH_PARENT
    val bg = AppSettings.carBgColor(context)
    val accent = AppSettings.carAccentColor(context)
    val stroke = Color.argb(110, Color.red(accent), Color.green(accent), Color.blue(accent))
    val main = Handler(Looper.getMainLooper())

    val frame = FrameLayout(context).apply { setBackgroundColor(bg) }
    val root = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(24), dp(16), dp(24), dp(16))
    }

    val header = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val titleTv = TextView(context).apply {
        text = "مساعد Gemini الصوتي"
        setTextColor(Color.WHITE)
        textSize = 22f
        setTypeface(null, android.graphics.Typeface.BOLD)
    }
    val statusTv = TextView(context).apply {
        text = "اضغط على المايكروفون وتحدث"
        setTextColor(accent)
        textSize = 15f
        gravity = Gravity.END
    }
    header.addView(titleTv, LinearLayout.LayoutParams(0, wrap, 1f))
    header.addView(statusTv, LinearLayout.LayoutParams(wrap, wrap))
    root.addView(header, LinearLayout.LayoutParams(match, wrap))

    val orbView = SiriGeminiOrbView(context).apply {
        logoOnly = true
        setState(SiriGeminiOrbView.OrbState.IDLE)
        alpha = 0f
        scaleX = 0.02f
        scaleY = 0.02f
    }
    root.addView(orbView, LinearLayout.LayoutParams(dp(380), dp(156)).apply {
        gravity = Gravity.CENTER_HORIZONTAL
        topMargin = dp(4)
    })
    orbView.post {
        orbView.pivotX = orbView.width / 2f
        orbView.pivotY = orbView.height / 2f
        orbView.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(280L)
            .setInterpolator(OvershootInterpolator(1.25f))
            .start()
    }

    val userTv = WordPillsFlowView(context, centered = false, textSizeSp = 15f).apply {
        setPadding(dp(8), dp(6), dp(8), dp(6))
        setWords("يمكنك قول: افتح الخرائط، شغّل القرآن، افتح الراديو، قراءات السيارة، أو اسأل أي سؤال", wordByWord = false)
    }
    root.addView(userTv, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(10) })

    val replyScroll = ScrollView(context)
    val replyTv = WordPillsFlowView(context, centered = false, textSizeSp = 18f).apply {
        setPadding(dp(14), dp(12), dp(14), dp(12))
    }
    replyScroll.addView(replyTv, FrameLayout.LayoutParams(match, wrap))
    replyScroll.background = GradientDrawable().apply {
        cornerRadius = dp(16).toFloat()
        setColor(Color.parseColor("#16191B"))
        setStroke(dp(1), stroke)
    }
    root.addView(replyScroll, LinearLayout.LayoutParams(match, 0, 1f).apply { topMargin = dp(10) })

    var tts: TextToSpeech? = null
    tts = TextToSpeech(context.applicationContext) { st ->
        if (st == TextToSpeech.SUCCESS) {
            runCatching { tts?.language = Locale("ar") }
        }
    }

    fun speak(msg: String) {
        runCatching {
            tts?.speak(msg, TextToSpeech.QUEUE_FLUSH, null, "lun_gemini")
        }
    }

    fun handleUtterance(spoken: String) {
        userTv.setWords("أنت: $spoken", wordByWord = false)
        VoiceBrain.handle(
            ctx = context,
            spoken = spoken,
            hostHandler = onCommand,
            systemPrompt = GEMINI_SCREEN_PROMPT,
            onThinking = {
                orbView.setState(SiriGeminiOrbView.OrbState.THINKING)
                statusTv.text = "جاري التفكير..."
            },
            onOutcome = { outcome ->
                orbView.setState(SiriGeminiOrbView.OrbState.SPEAKING)
                when (outcome) {
                    is VoiceBrain.Outcome.Done -> { statusTv.text = outcome.label; replyTv.setWords(outcome.spoken, wordByWord = true); speak(outcome.spoken) }
                    is VoiceBrain.Outcome.Answer -> { replyTv.setWords(outcome.text, wordByWord = true); statusTv.text = "جاهز"; speak(outcome.text) }
                    is VoiceBrain.Outcome.Fallback -> { replyTv.setWords(outcome.text, wordByWord = true); statusTv.text = outcome.label; speak(outcome.text) }
                }
            },
        )
    }

    var recognizer: SpeechRecognizer? = null
    val micBtn = Button(context).apply {
        text = "🎙️  اضغط وتحدث"
        textSize = 18f
        setTextColor(Color.BLACK)
        background = GradientDrawable().apply {
            cornerRadius = dp(24).toFloat()
            setColor(accent)
        }
        setPadding(dp(28), dp(12), dp(28), dp(12))
    }

    val quickRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
    for ((lbl, cmd) in listOf("الخرائط" to "افتح الخرائط", "القرآن" to "شغل القرآن", "الراديو" to "افتح الراديو", "القراءات" to "افتح القراءات")) {
        val b = Button(context).apply {
            text = lbl
            textSize = 13f
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(Color.TRANSPARENT); setStroke(dp(1), stroke) }
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener { handleUtterance(cmd) }
        }
        quickRow.addView(b, LinearLayout.LayoutParams(wrap, wrap).apply { marginStart = dp(6); marginEnd = dp(6) })
    }

    val bottomBar = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    bottomBar.addView(micBtn, LinearLayout.LayoutParams(wrap, wrap))
    bottomBar.addView(quickRow, LinearLayout.LayoutParams(0, wrap, 1f).apply { marginStart = dp(12) })
    root.addView(bottomBar, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(12) })

    fun startRec(preferOffline: Boolean, lang: String, tries: Int) {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            statusTv.text = "يرجى منح إذن الميكروفون من الهاتف"
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            statusTv.text = "التعرف الصوتي غير متاح"
            return
        }
        runCatching { recognizer?.destroy() }
        val sr = SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = sr
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                orbView.setState(SiriGeminiOrbView.OrbState.LISTENING)
                statusTv.text = if (preferOffline) "استمع الآن... (دون إنترنت)" else "استمع الآن..."
            }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) { orbView.setRmsDb(rmsdB) }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { orbView.setState(SiriGeminiOrbView.OrbState.THINKING); statusTv.text = "جاري المعالجة..." }
            override fun onError(error: Int) {
                val plan = VoiceBrain.nextRecognitionPlan(error, preferOffline, lang, tries)
                if (plan != null) {
                    main.postDelayed({ startRec(plan.preferOffline, plan.lang, tries + 1) }, 150L)
                    return
                }
                orbView.setState(SiriGeminiOrbView.OrbState.IDLE)
                statusTv.text = VoiceBrain.recognizerErrorMessage(error)
            }
            override fun onResults(results: Bundle?) {
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                if (text.isNotBlank()) handleUtterance(text)
            }
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        runCatching { sr.startListening(VoiceBrain.recognizerIntent(false, preferOffline, lang)) }
    }

    micBtn.setOnClickListener {
        startRec(VoiceBrain.useOfflineRecognition(context), VoiceBrain.DEFAULT_LANG, 0)
    }

    frame.addView(root, FrameLayout.LayoutParams(match, match))
    addFrameTicker(frame, bg)

    main.postDelayed({ micBtn.performClick() }, 180L)
    return GeminiAssistantContent(frame) {
        runCatching { recognizer?.destroy() }
        runCatching { tts?.stop(); tts?.shutdown() }
    }
}

private const val GEMINI_SCREEN_PROMPT =
    "أنت مساعد قيادة ذكي ومختصر جداً باللغة العربية لسيارة Geely GX3 Pro. أجب بجمل قصيرة وواضحة ومناسبة للقراءة الصوتية أثناء القيادة بدون رموز أو تنسيق معقد."
