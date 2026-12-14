package app.x3pro.voice

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.speech.RecognizerIntent
import app.x3pro.settings.AppSettings
import app.x3pro.video.WeatherProvider
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import app.x3pro.video.QuranPlayerHolder
import app.x3pro.video.RadioPlayerHolder
import app.x3pro.video.YouTubeMusicHolder
import app.x3pro.widgets.NowPlayingInfo

/**
 * One decision point for every spoken sentence, shared by the car overlay and the full-screen
 * assistant. Order is fixed and does NOT depend on the network, so Offline never waits on API:
 *
 *   1. local action (volume, time)            -> done, offline
 *   2. host screen command (maps, quran ...)  -> done, offline
 *   3. mode == OFFLINE                        -> friendly "I only do commands" reply
 *   4. no Gemini key                          -> same, plus how to add one
 *   5. no validated internet                  -> same (auto-fallback, nothing is disabled)
 *   6. otherwise ask Gemini (12 s budget); any failure degrades to a friendly local reply
 *
 * Nothing here touches other app features; the network is only used in step 6.
 */
object VoiceBrain {

    enum class Mode { AUTO, OFFLINE, API }
    enum class MicSource { AUTO, PHONE, BLUETOOTH }

    sealed class Outcome {
        /** Handled on-device. */
        data class Done(val spoken: String, val label: String) : Outcome()
        /** Answer from Gemini. */
        data class Answer(val text: String) : Outcome()
        /** Could not answer; [text] is safe to show and speak (never a raw error). */
        data class Fallback(val text: String, val label: String) : Outcome()
    }

    data class RecognitionPlan(val preferOffline: Boolean, val lang: String)

    const val DEFAULT_LANG = "ar-DZ"

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "VoiceBrain").apply { isDaemon = true } }

    // SpeechRecognizer error codes (the API 31+ ones are inlined constants, safe on API 29/30).
    private const val ERROR_NETWORK_TIMEOUT = 1
    private const val ERROR_NETWORK = 2
    private const val ERROR_SERVER = 4
    private const val ERROR_RECOGNIZER_BUSY = 8
    private const val ERROR_INSUFFICIENT_PERMISSIONS = 9
    const val ERROR_LANGUAGE_NOT_SUPPORTED = 12
    const val ERROR_LANGUAGE_UNAVAILABLE = 13

    fun mode(ctx: Context): Mode = when (AppSettings.voiceMode(ctx)) {
        "offline" -> Mode.OFFLINE
        "api" -> Mode.API
        else -> Mode.AUTO
    }

    fun micSource(ctx: Context): MicSource = when (AppSettings.voiceMicSource(ctx)) {
        "phone" -> MicSource.PHONE
        "bluetooth" -> MicSource.BLUETOOTH
        else -> MicSource.AUTO
    }

    /** Capture a command through the car / headset Bluetooth mic? (falls back to the phone mic at runtime). */
    fun useBluetoothForCapture(ctx: Context): Boolean =
        micSource(ctx) != MicSource.PHONE && BluetoothMicRouter.available(ctx)

    /** Keep a Bluetooth link open for the always-on wake-word listening (explicit opt-in only). */
    fun useBluetoothForWake(ctx: Context): Boolean =
        micSource(ctx) == MicSource.BLUETOOTH && BluetoothMicRouter.available(ctx)

    /** True when the Gemini path would actually be attempted right now. */
    fun apiReady(ctx: Context): Boolean =
        mode(ctx) != Mode.OFFLINE && AppSettings.geminiApiKey(ctx).isNotBlank() && ConnectivityGate.isOnline(ctx)

    /** Should the speech recognizer be asked to stay on-device? */
    fun useOfflineRecognition(ctx: Context): Boolean = when (mode(ctx)) {
        Mode.OFFLINE -> true
        Mode.API -> false
        Mode.AUTO -> !ConnectivityGate.isOnline(ctx)
    }

    fun recognizerIntent(partial: Boolean, preferOffline: Boolean, lang: String = DEFAULT_LANG): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, partial)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, preferOffline)
        }

    /**
     * What to try after a recognizer error, or null to give up (max 2 retries):
     *  - cloud recognition failed (network/server) -> retry on-device;
     *  - "ar-DZ" has no language pack            -> retry with generic "ar".
     */
    fun nextRecognitionPlan(error: Int, preferOffline: Boolean, lang: String, tries: Int): RecognitionPlan? {
        if (tries >= 2) return null
        return when {
            (error == ERROR_NETWORK || error == ERROR_NETWORK_TIMEOUT || error == ERROR_SERVER) && !preferOffline ->
                RecognitionPlan(true, lang)
            (error == ERROR_LANGUAGE_NOT_SUPPORTED || error == ERROR_LANGUAGE_UNAVAILABLE) && lang != "ar" ->
                RecognitionPlan(preferOffline, "ar")
            else -> null
        }
    }

    fun recognizerErrorMessage(error: Int): String = when (error) {
        ERROR_INSUFFICIENT_PERMISSIONS -> "يرجى منح إذن الميكروفون من الهاتف"
        ERROR_LANGUAGE_NOT_SUPPORTED, ERROR_LANGUAGE_UNAVAILABLE ->
            "حزمة التعرف الصوتي العربية غير مثبتة للعمل دون إنترنت. نزّلها من إعدادات Google ← الكلام ← التعرف دون اتصال"
        ERROR_NETWORK, ERROR_NETWORK_TIMEOUT, ERROR_SERVER ->
            "تعذّر الاتصال بخدمة التعرف الصوتي. تحقق من الإنترنت أو نزّل الحزمة العربية للعمل دون اتصال"
        ERROR_RECOGNIZER_BUSY -> "خدمة التعرف مشغولة، حاول بعد لحظة"
        else -> "لم أسمع بوضوح، اضغط للمحاولة"
    }

    /**
     * Must be called on the main thread. [onOutcome] and [onThinking] are always invoked on the
     * main thread; [onOutcome] exactly once.
     */
    fun handle(
        ctx: Context,
        spoken: String,
        hostHandler: (String) -> Boolean,
        systemPrompt: String,
        onThinking: () -> Unit = {},
        onOutcome: (Outcome) -> Unit,
    ) {
        val app = ctx.applicationContext

        // 1. on-device actions that need no screen
        val intent = VoiceCommandRouter.match(spoken)
        when (intent) {
            VoiceIntent.VOLUME_UP -> { adjustVolume(app, AudioManager.ADJUST_RAISE); onOutcome(Outcome.Done("رفعت الصوت", "تم التنفيذ ✓")); return }
            VoiceIntent.VOLUME_DOWN -> { adjustVolume(app, AudioManager.ADJUST_LOWER); onOutcome(Outcome.Done("خفضت الصوت", "تم التنفيذ ✓")); return }
            VoiceIntent.TIME -> { onOutcome(Outcome.Done(timeSentence(), "الوقت")); return }
            // v1.6.0-beta: car data / prayer / Quran -- all answered on-device, no internet needed
            VoiceIntent.CAR_STATUS -> { onOutcome(Outcome.Done(CarTelemetryStore.carStatusSentence(), "حالة السيارة")); return }
            VoiceIntent.ENGINE_TEMP -> { onOutcome(Outcome.Done(CarTelemetryStore.engineTempSentence(), "حرارة المحرك")); return }
            VoiceIntent.BATTERY_VOLTAGE -> { onOutcome(Outcome.Done(CarTelemetryStore.batterySentence(), "جهد البطارية")); return }
            VoiceIntent.PRAYER_NEXT -> { onOutcome(Outcome.Done(CarTelemetryStore.prayerSentence(app), "مواقيت الصلاة")); return }
            VoiceIntent.QURAN_STOP -> { onOutcome(Outcome.Done(QuranVoiceControl.stop(app), "القرآن الكريم")); return }
            VoiceIntent.QURAN_NEXT -> { onOutcome(Outcome.Done(QuranVoiceControl.next(app), "القرآن الكريم")); return }
            VoiceIntent.WEATHER_NOW -> { answerWeather(app, onThinking, onOutcome); return }
            // Closing a player works without any screen; the host (below) then leaves its screen.
            VoiceIntent.MEDIA_NEXT -> {
                when {
                    YouTubeMusicHolder.isActive() -> {
                        YouTubeMusicHolder.nextTrack()
                        onOutcome(Outcome.Done("انتقلت إلى المقطع التالي", "YouTube Music"))
                    }
                    QuranPlayerHolder.isActive() -> onOutcome(Outcome.Done(QuranVoiceControl.next(app), "القرآن الكريم"))
                    else -> {
                        NowPlayingInfo.nextTrack(app)
                        onOutcome(Outcome.Done("المقطع التالي", "الوسائط"))
                    }
                }
                return
            }
            VoiceIntent.MEDIA_PREV -> {
                when {
                    YouTubeMusicHolder.isActive() -> {
                        YouTubeMusicHolder.prevTrack()
                        onOutcome(Outcome.Done("عدت إلى المقطع السابق", "YouTube Music"))
                    }
                    QuranPlayerHolder.isActive() -> {
                        QuranPlayerHolder.player?.seekToPreviousMediaItem()
                        onOutcome(Outcome.Done("السورة السابقة", "القرآن الكريم"))
                    }
                    else -> {
                        NowPlayingInfo.prevTrack(app)
                        onOutcome(Outcome.Done("المقطع السابق", "الوسائط"))
                    }
                }
                return
            }
            VoiceIntent.MEDIA_PAUSE -> {
                when {
                    YouTubeMusicHolder.isActive() -> {
                        YouTubeMusicHolder.pause()
                        onOutcome(Outcome.Done("أوقفت الموسيقى مؤقتاً", "YouTube Music"))
                    }
                    RadioPlayerHolder.isActive() -> {
                        RadioPlayerHolder.stop()
                        onOutcome(Outcome.Done("أوقفت الإذاعة", "الإذاعة"))
                    }
                    QuranPlayerHolder.isActive() -> {
                        QuranPlayerHolder.player?.playWhenReady = false
                        onOutcome(Outcome.Done("أوقفت التلاوة مؤقتاً", "القرآن الكريم"))
                    }
                    else -> {
                        NowPlayingInfo.stopPlayback(app)
                        onOutcome(Outcome.Done("أوقفت التشغيل", "الوسائط"))
                    }
                }
                return
            }
            VoiceIntent.MEDIA_RESUME -> {
                when {
                    YouTubeMusicHolder.isActive() -> {
                        if (!YouTubeMusicHolder.isPlaying) YouTubeMusicHolder.togglePlayPause()
                        onOutcome(Outcome.Done("أكملت التشغيل", "YouTube Music"))
                    }
                    QuranPlayerHolder.player != null -> {
                        QuranPlayerHolder.player?.playWhenReady = true
                        onOutcome(Outcome.Done("أكملت التلاوة", "القرآن الكريم"))
                    }
                    else -> {
                        NowPlayingInfo.togglePlayPause(app)
                        onOutcome(Outcome.Done("أكملت التشغيل", "الوسائط"))
                    }
                }
                return
            }
            VoiceIntent.CLOSE_RADIO -> RadioPlayerHolder.stop()
            VoiceIntent.CLOSE_QURAN -> QuranPlayerHolder.stop(app)
            else -> Unit
        }
        val closeMessage = VoiceCommandRouter.closeMessage(intent)

        // 2. screen commands owned by whoever hosts the assistant
        if (runCatching { hostHandler(spoken) }.getOrDefault(false)) {
            onOutcome(Outcome.Done(closeMessage ?: "حاضر، تم تنفيذ الأمر.", "تم التنفيذ ✓"))
            return
        }
        // No screen to close (e.g. nothing hosts the assistant), but the player itself was stopped.
        if (closeMessage != null) {
            onOutcome(Outcome.Done(closeMessage, "تم التنفيذ ✓"))
            return
        }

        // 3-5. cases where the API must not (or cannot) be used
        if (mode(app) == Mode.OFFLINE) {
            onOutcome(Outcome.Fallback("أنا في الوضع المحلي. ${VoiceCommandRouter.LOCAL_HELP}", "وضع محلي"))
            return
        }
        val key = AppSettings.geminiApiKey(app)
        if (key.isBlank()) {
            onOutcome(Outcome.Fallback("الأوامر المحلية متاحة. أضف مفتاح Gemini API في الإعدادات للأسئلة الذكية. ${VoiceCommandRouter.LOCAL_HELP}", "بدون مفتاح Gemini API"))
            return
        }
        if (!ConnectivityGate.isOnline(app)) {
            onOutcome(Outcome.Fallback("لا يوجد اتصال بالإنترنت الآن، أعمل بالأوامر المحلية. ${VoiceCommandRouter.LOCAL_HELP}", "وضع محلي (بدون إنترنت)"))
            return
        }

        // 6. API
        onThinking()
        io.execute {
            val result = runCatching { GeminiClient.ask(app, key, spoken, systemPrompt) }
                .getOrElse { GeminiResult.Fail(GeminiResult.Kind.OTHER, it.javaClass.simpleName) }
            main.post { onOutcome(toOutcome(result)) }
        }
    }

    /** Cached weather if fresh; otherwise fetch (needs internet + location); offline falls back to the last one. */
    private fun answerWeather(app: Context, onThinking: () -> Unit, onOutcome: (Outcome) -> Unit) {
        val label = "الطقس"
        if (CarTelemetryStore.hasFreshWeather()) {
            CarTelemetryStore.weatherSentence(app)?.let { onOutcome(Outcome.Done(it, label)); return }
        }
        if (!ConnectivityGate.isOnline(app)) {
            val stale = CarTelemetryStore.weatherSentence(app)
            onOutcome(
                if (stale != null) Outcome.Done("لا يوجد إنترنت، هذه آخر معلومات متاحة. $stale", label)
                else Outcome.Fallback("لا يوجد إنترنت لجلب الطقس الآن.", label),
            )
            return
        }
        onThinking()
        io.execute {
            val w = runCatching { WeatherProvider.fetchWeather(app) }.getOrNull()
            main.post {
                if (w != null) CarTelemetryStore.updateWeather(w)
                val text = if (w != null) CarTelemetryStore.weatherSentence(app) else null
                onOutcome(
                    if (text != null) Outcome.Done(text, label)
                    else Outcome.Fallback("تعذّر جلب الطقس. تأكد من إذن الموقع والإنترنت.", label),
                )
            }
        }
    }

    private fun toOutcome(r: GeminiResult): Outcome = when (r) {
        is GeminiResult.Ok -> Outcome.Answer(r.text)
        is GeminiResult.Fail -> when (r.kind) {
            GeminiResult.Kind.NO_NETWORK, GeminiResult.Kind.TIMEOUT ->
                Outcome.Fallback("تعذّر الوصول إلى الإنترنت، سأعمل بالأوامر المحلية مؤقتاً. ${VoiceCommandRouter.LOCAL_HELP}", "وضع محلي (الشبكة ضعيفة)")
            GeminiResult.Kind.AUTH ->
                Outcome.Fallback("مفتاح Gemini غير صالح. تحقق منه في الإعدادات.", "مفتاح غير صالح")
            GeminiResult.Kind.QUOTA ->
                Outcome.Fallback("تم تجاوز حد استخدام Gemini. حاول لاحقاً.", "تجاوز الحد")
            GeminiResult.Kind.OTHER ->
                Outcome.Fallback("تعذّر الحصول على إجابة الآن. حاول مجدداً.", "تعذّر الرد")
        }
    }

    private fun adjustVolume(ctx: Context, direction: Int) {
        runCatching {
            ctx.getSystemService(AudioManager::class.java)
                ?.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0)
        }
    }

    private fun timeSentence(): String =
        "الساعة الآن " + SimpleDateFormat("h:mm a", Locale("ar")).format(Date())
}
