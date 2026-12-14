package app.x3pro.voice

/** Screens / actions the voice assistant can trigger without any network. */
enum class VoiceIntent {
    MAPS, QURAN, RADIO, YOUTUBE, YOUTUBE_MUSIC, DRAMA, SETTINGS, READINGS, PRAYER, HOME,
    VOLUME_UP, VOLUME_DOWN, TIME,
    // v1.6.0-beta: answered on-device from CarTelemetryStore / the Quran player / Maps
    CAR_STATUS, ENGINE_TEMP, BATTERY_VOLTAGE, PRAYER_NEXT, WEATHER_NOW,
    NAVIGATE, QURAN_STOP, QURAN_NEXT,
    // v1.7: "close ..." commands -- stop the player and/or go back to the car home screen
    CLOSE_RADIO, CLOSE_QURAN, CLOSE_YOUTUBE, CLOSE_SCREEN,
    MEDIA_NEXT, MEDIA_PREV, MEDIA_PAUSE, MEDIA_RESUME,
}

enum class NavKind { DESTINATION, NEAREST }

/** [query] is cut from the original text, so it keeps the recognizer's spelling. */
data class NavRequest(val kind: NavKind, val query: String)

/**
 * Single, pure-Kotlin (no Android dependency) place that understands Arabic voice commands.
 *
 * Replaces three hand-copied `when { "خرائط" in c ... }` blocks (CarSession, AaPreviewActivity,
 * GeminiAssistantPresentation) that matched on the raw recognizer text, so any spelling
 * variation (ة/ه, أ/ا, ى/ي, tashkeel) silently broke a command.
 */
object VoiceCommandRouter {

    /**
     * ORDER MATTERS: first match wins.
     * SETTINGS must come before READINGS -- "اعدادات" contains the substring "عداد",
     * so the old order opened the OBD readings screen when the driver asked for settings.
     */
    private val rules: List<Pair<VoiceIntent, List<String>>> = listOf(
        VoiceIntent.VOLUME_UP to listOf("ارفع الصوت", "زد الصوت", "اعلي الصوت", "علي الصوت", "volume up"),
        VoiceIntent.VOLUME_DOWN to listOf("اخفض الصوت", "خفض الصوت", "وطي الصوت", "نزل الصوت", "قلل الصوت", "volume down"),
        VoiceIntent.TIME to listOf("كم الساعه", "الساعه كم", "كم الوقت", "الوقت الان", "what time"),
        // Specific phrases first: "أوقف القرآن" must not fall through to QURAN (open screen),
        // and "متى الصلاة" must not fall through to PRAYER (open screen).
        VoiceIntent.QURAN_STOP to listOf(
            "اوقف القران", "ايقاف القران", "وقف القران", "اوقف التلاوه", "وقف التلاوه", "ايقاف التلاوه", "stop quran",
        ),
        VoiceIntent.QURAN_NEXT to listOf("السوره التاليه", "السوره القادمه", "السوره بعدها", "next surah"),
        VoiceIntent.MEDIA_NEXT to listOf("المقطع التالي", "الاغنيه التاليه", "التالي", "next track", "next song"),
        VoiceIntent.MEDIA_PREV to listOf("المقطع السابق", "الاغنيه السابقه", "السابق", "previous track", "previous song"),
        VoiceIntent.MEDIA_PAUSE to listOf("اوقف الموسيقى", "ايقاف الموسيقى", "وقف الموسيقى", "اوقف التشغيل", "pause music", "stop music"),
        VoiceIntent.MEDIA_RESUME to listOf("اكمل الموسيقى", "شغل الموسيقى", "استئناف الموسيقى", "resume music", "play music"),
        VoiceIntent.CAR_STATUS to listOf("حاله السياره", "حاله المركبه", "تقرير السياره", "car status"),
        VoiceIntent.ENGINE_TEMP to listOf("حراره المحرك", "درجه حراره المحرك", "حراره الماء", "engine temp"),
        VoiceIntent.BATTERY_VOLTAGE to listOf("جهد البطاريه", "فولت البطاريه", "فولتيه البطاريه", "battery voltage"),
        VoiceIntent.PRAYER_NEXT to listOf(
            "متي الصلاه", "متي الاذان", "الصلاه القادمه", "الصلاه التاليه",
            "كم باقي علي الصلاه", "كم بقي علي الصلاه", "كم باقي علي الاذان", "next prayer",
        ),
        VoiceIntent.WEATHER_NOW to listOf(
            "كيف الطقس", "كيف حاله الطقس", "حاله الطقس", "الطقس اليوم", "الطقس الان", "الطقس عندنا", "how is the weather",
        ),
        VoiceIntent.MAPS to listOf("خرائط", "خريطه", "maps"),
        VoiceIntent.QURAN to listOf("قران", "quran"),
        VoiceIntent.RADIO to listOf("راديو", "radio"),
        VoiceIntent.YOUTUBE_MUSIC to listOf("يوتيوب ميوزيك", "يوتيوب موسيقى", "youtube music"),
        VoiceIntent.YOUTUBE to listOf("يوتيوب", "youtube"),
        VoiceIntent.DRAMA to listOf("دراما", "drama"),
        VoiceIntent.SETTINGS to listOf("اعدادات", "settings"),
        VoiceIntent.READINGS to listOf("قراءات", "قراءه", "عداد", "obd"),
        VoiceIntent.PRAYER to listOf("صلاه", "مواقيت", "prayer"),
        VoiceIntent.HOME to listOf("رئيسيه", "رجوع", "home"),
    ).map { (intent, words) -> intent to words.map { normalize(it) } }

    private val wakeTriggers: List<String> = listOf(
        "مرحبا جيلي", "مرحبا جلي", "هاي جيلي", "هاي جلي", "هايجيلي", "هايجلي",
        "يا جيلي", "يا جلي", "ياجيلي", "ياجلي",
        "هلا جيلي", "هلا جلي", "اهلا جيلي", "يا جالي", "مرحبا جيميناي", "يا جيميناي",
        "hey geely", "hi geely",
    ).map { normalize(it) }

    /** Short help line spoken when nothing matched and there is no AI to ask. */
    const val LOCAL_HELP = "قل مثلاً: افتح الخرائط، شغل القرآن، افتح الراديو، أغلق الراديو، أو افتح الإعدادات."

    // ---- "close X" -------------------------------------------------------------------------
    // Verbs are matched as whole words (optionally with a leading و / ف), so "سكر" can't match
    // inside "سكري". "اغلق النافذة" is deliberately NOT a command: it most likely means a car window.
    private val closeVerbs: List<String> = listOf(
        "اغلق", "اقفل", "سكر", "انهي", "اطفئ", "اطفي", "اغلاق", "اقفال", "close", "exit", "quit",
    ).map { normalize(it) }

    private val stopVerbs: List<String> = listOf("اوقف", "وقف", "ايقاف", "stop").map { normalize(it) }

    private val closeTargets: List<Pair<VoiceIntent, List<String>>> = listOf(
        VoiceIntent.CLOSE_RADIO to listOf("راديو", "اذاعه", "radio"),
        VoiceIntent.CLOSE_QURAN to listOf("قران", "تلاوه", "quran"),
        VoiceIntent.CLOSE_YOUTUBE to listOf("يوتيوب ميوزيك", "youtube music", "يوتيوب", "youtube"),
        VoiceIntent.CLOSE_SCREEN to listOf(
            "خرائط", "خريطه", "maps", "دراما", "drama", "اعدادات", "settings",
            "قراءات", "قراءه", "صلاه", "مواقيت", "الشاشه", "التطبيق", "البرنامج",
        ),
    ).map { (intent, words) -> intent to words.map { normalize(it) } }

    private val closeFillers: Set<String> = setOf("هذا", "هذه", "هذي", "الان", "من", "فضلك", "لو", "سمحت", "الكل")
        .map { normalize(it) }.toSet()

    private fun hasVerb(tokens: List<String>, verbs: List<String>) =
        tokens.any { t -> verbs.any { v -> t == v || t == "و$v" || t == "ف$v" } }

    /** "أغلق الراديو" / "أوقف الراديو" / "أغلق أندرويد أوتو" / bare "أغلق" -> a CLOSE_* intent, else null. */
    private fun closeIntent(text: String): VoiceIntent? {
        val tokens = text.split(' ').filter { it.isNotEmpty() }
        val close = hasVerb(tokens, closeVerbs)
        val stop = hasVerb(tokens, stopVerbs)
        if (!close && !stop) return null
        for ((intent, words) in closeTargets) {
            if (words.none { it in text }) continue
            // "أوقف القرآن" is the existing pause command; stop-verbs only close the radio.
            if (!close && intent != VoiceIntent.CLOSE_RADIO) continue
            return intent
        }
        if (close) {
            val rest = tokens.filterNot { t -> closeVerbs.any { v -> t == v || t == "و$v" || t == "ف$v" } || t in closeFillers }
            if (rest.isEmpty()) return VoiceIntent.CLOSE_SCREEN
        }
        return null
    }

    /** What to say after a CLOSE_* command; null for every other intent. */
    fun closeMessage(intent: VoiceIntent?): String? = when (intent) {
        VoiceIntent.CLOSE_RADIO -> "تم إغلاق الراديو."
        VoiceIntent.CLOSE_QURAN -> "تم إغلاق القرآن."
        VoiceIntent.CLOSE_YOUTUBE -> "تم إغلاق يوتيوب."
        VoiceIntent.CLOSE_SCREEN -> "تم الرجوع إلى الشاشة الرئيسية."
        else -> null
    }

    fun match(raw: String): VoiceIntent? {
        val text = normalize(raw)
        if (text.isEmpty()) return null
        closeIntent(text)?.let { return it }
        for ((intent, words) in rules) {
            // Navigation is checked before the generic screen rules (MAPS, PRAYER, ...) but after
            // the specific local answers above.
            if (intent == VoiceIntent.MAPS && navRequest(raw) != null) return VoiceIntent.NAVIGATE
            if (words.any { it in text }) return intent
        }
        return null
    }

    // "خذني إلى X" -> route to X.  "أقرب X" -> search X near the car. Must START the sentence, so a
    // general question that merely contains "أقرب" is still sent to the assistant.
    private val navDestinationTriggers: List<String> = listOf(
        "خذني الي", "وديني الي", "ودني الي", "اذهب الي", "وجهني الي", "ملاحه الي", "نافيجيشن الي",
        "navigate to", "take me to",
    ).map { normalize(it) }

    private val navNearestTriggers: List<String> = listOf(
        "ابحث عن اقرب", "دلني علي اقرب", "اين اقرب", "وين اقرب", "اقرب",
    ).map { normalize(it) }

    fun navRequest(raw: String): NavRequest? {
        for (t in navDestinationTriggers) {
            val q = afterPrefix(raw, t) ?: continue
            if (q.isNotBlank()) return NavRequest(NavKind.DESTINATION, q)
        }
        for (t in navNearestTriggers) {
            val q = afterPrefix(raw, t) ?: continue
            if (q.isNotBlank() && q.trim().split(' ').size <= 6) return NavRequest(NavKind.NEAREST, q)
        }
        return null
    }

    /**
     * If the normalized [raw] STARTS with [trigger] (followed by a word boundary), returns the rest of
     * the ORIGINAL text, trimmed of spaces and punctuation; otherwise null.
     */
    private fun afterPrefix(raw: String, trigger: String): String? {
        val n = Normalized.of(raw)
        if (!n.text.startsWith(trigger)) return null
        if (n.text.length > trigger.length && n.text[trigger.length] != ' ') return null
        val end = trigger.length
        val rawStart = if (end < n.map.size) n.map[end] else raw.length
        return raw.substring(rawStart).trim().trim('.', ',', '،', '؟', '?', '!', ' ')
    }

    /**
     * If [raw] contains a wake phrase, returns what was said after it (possibly empty);
     * otherwise null. The remainder is cut from the ORIGINAL text so that an AI prompt keeps
     * the recognizer's spelling.
     */
    fun extractWake(raw: String): String? {
        val n = Normalized.of(raw)
        for (t in wakeTriggers) {
            val idx = n.text.indexOf(t)
            if (idx >= 0) {
                val end = idx + t.length
                val rawStart = if (end < n.map.size) n.map[end] else raw.length
                return raw.substring(rawStart).trim()
            }
        }
        return null
    }

    fun isWakeOnly(raw: String): Boolean = extractWake(raw)?.isBlank() == true

    fun normalize(raw: String): String = Normalized.of(raw).text

    /** Normalized text plus, for every output char, the index it came from in the input. */
    private class Normalized(val text: String, val map: IntArray) {
        companion object {
            fun of(raw: String): Normalized {
                val sb = StringBuilder(raw.length)
                val map = IntArray(raw.length)
                var n = 0
                var lastSpace = true // also trims leading whitespace
                for (i in raw.indices) {
                    val ch = raw[i].lowercaseChar()
                    val out: Char? = when (ch) {
                        in '\u064B'..'\u065F', '\u0670', '\u0640' -> null // tashkeel, dagger alef, tatweel
                        'أ', 'إ', 'آ', 'ٱ' -> 'ا'
                        'ة' -> 'ه'
                        'ى' -> 'ي'
                        'ئ' -> 'ء'
                        in '\u0660'..'\u0669' -> '0' + (ch - '\u0660') // Arabic-Indic digits
                        '،', '؟', '؛', '!', '.', ',', '?', '"', '\'' -> ' '
                        else -> if (ch.isWhitespace()) ' ' else ch
                    }
                    if (out == null) continue
                    if (out == ' ') {
                        if (lastSpace) continue
                        lastSpace = true
                    } else {
                        lastSpace = false
                    }
                    sb.append(out)
                    map[n++] = i
                }
                // drop one trailing space, if any
                if (sb.isNotEmpty() && sb.last() == ' ') {
                    sb.setLength(sb.length - 1)
                    n--
                }
                return Normalized(sb.toString(), map.copyOf(n))
            }
        }
    }
}

/** Google Maps URLs for voice navigation (pure; the car shows them in its web presentation). */
object VoiceNavigation {
    fun mapsUrl(req: NavRequest): String {
        val q = java.net.URLEncoder.encode(req.query, "UTF-8")
        return when (req.kind) {
            NavKind.DESTINATION -> "https://www.google.com/maps/dir/?api=1&destination=$q&travelmode=driving&dir_action=navigate"
            NavKind.NEAREST -> "https://www.google.com/maps/search/?api=1&query=$q"
        }
    }
}

/**
 * Key codes that should open the assistant when the car forwards a steering-wheel button
 * (android.view.KeyEvent: VOICE_ASSIST 231, ASSIST 219, SEARCH 84, HEADSETHOOK 79).
 */
object SteeringKeys {
    private val voiceKeys = setOf(231, 219, 84, 79)
    fun isVoiceKey(code: Int): Boolean = code in voiceKeys
}
