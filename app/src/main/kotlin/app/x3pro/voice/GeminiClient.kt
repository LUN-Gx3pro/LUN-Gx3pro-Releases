package app.x3pro.voice

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException

sealed class GeminiResult {
    data class Ok(val text: String) : GeminiResult()
    data class Fail(val kind: Kind, val detail: String) : GeminiResult()
    enum class Kind { NO_NETWORK, TIMEOUT, AUTH, QUOTA, OTHER }
}

/**
 * Gemini REST client, moved out of GeminiAssistantPresentation.kt.
 *
 * Differences from the old askGeminiSmart():
 *  - returns a typed result instead of an error *string* that used to be read aloud to the driver;
 *  - one overall time budget (previously up to ~5 models x (15s connect + 30s read));
 *  - API key goes in the x-goog-api-key header, not in the URL (URLs end up in logs);
 *  - an invalid key / quota error stops immediately instead of trying every model.
 */
object GeminiClient {

    private const val TAG = "GeminiClient"
    /** A conversation older than this is treated as a new one. */
    private const val SESSION_IDLE_MS = 10 * 60_000L

    /** Last 4 rounds, so follow-ups like "وما عاصمتها؟" work while driving. Cleared when the session closes. */
    private val memory = ConversationMemory()
    @Volatile private var lastTurnAt = 0L

    fun clearSession() {
        memory.clear()
        lastTurnAt = 0L
    }
    private const val TOTAL_BUDGET_MS = 12_000L
    private const val MIN_ATTEMPT_MS = 1_500L
    private const val PREF_FILE = "x3pro_prefs"
    private const val PREF_MODEL = "gemini_working_model"
    private val FALLBACK_MODELS = listOf("gemini-3.5-flash-lite", "gemini-3.8-flash", "gemini-2.5-flash-lite")

    fun carSystemPrompt(context: Context): String {
        val modelName = app.x3pro.settings.AppSettings.defaultHeaderForModel(
            app.x3pro.settings.AppSettings.carModel(context)
        )
        return "أنت مساعد قيادة ذكي ومختصر جداً باللغة العربية لسيارة $modelName. أجب بجمل قصيرة وواضحة ومناسبة للقراءة الصوتية أثناء القيادة بدون رموز أو تنسيق معقد."
    }

    /** Blocking. Call from a background thread. */
    fun ask(ctx: Context, apiKey: String, prompt: String, systemPrompt: String): GeminiResult {
        val deadline = System.currentTimeMillis() + TOTAL_BUDGET_MS
        if (System.currentTimeMillis() - lastTurnAt > SESSION_IDLE_MS) memory.clear()
        val history = memory.snapshot()
        val prefs = ctx.applicationContext.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
        val cached = prefs.getString(PREF_MODEL, null)
        val candidates = mutableListOf<String>().apply {
            if (!cached.isNullOrBlank()) add(cached)
            FALLBACK_MODELS.forEach { if (it !in this) add(it) }
        }

        var last: GeminiResult.Fail? = null
        for (model in candidates) {
            val r = attempt(ctx, apiKey, model, prompt, systemPrompt, history, deadline)
            when (r) {
                is Attempt.Text -> {
                    prefs.edit().putString(PREF_MODEL, model).apply()
                    remember(prompt, r.text)
                    return GeminiResult.Ok(r.text)
                }
                is Attempt.TryNext -> last = GeminiResult.Fail(GeminiResult.Kind.OTHER, r.detail)
                is Attempt.Stop -> return r.fail
            }
        }

        // Every known model name was rejected: ask the API which flash model exists.
        if (deadline - System.currentTimeMillis() > MIN_ATTEMPT_MS) {
            val discovered = discoverFlashModel(ctx, apiKey, deadline)
            if (discovered != null && discovered !in candidates) {
                when (val r = attempt(ctx, apiKey, discovered, prompt, systemPrompt, history, deadline)) {
                    is Attempt.Text -> {
                        prefs.edit().putString(PREF_MODEL, discovered).apply()
                        remember(prompt, r.text)
                        return GeminiResult.Ok(r.text)
                    }
                    is Attempt.TryNext -> last = GeminiResult.Fail(GeminiResult.Kind.OTHER, r.detail)
                    is Attempt.Stop -> return r.fail
                }
            }
        }
        return last ?: GeminiResult.Fail(GeminiResult.Kind.TIMEOUT, "no time left")
    }

    private fun remember(user: String, model: String) {
        memory.add(user, model)
        lastTurnAt = System.currentTimeMillis()
    }

    private sealed class Attempt {
        data class Text(val text: String) : Attempt()
        data class TryNext(val detail: String) : Attempt()
        data class Stop(val fail: GeminiResult.Fail) : Attempt()
    }

    private fun attempt(
        ctx: Context, apiKey: String, model: String, prompt: String, systemPrompt: String,
        history: List<ConversationMemory.Turn>, deadline: Long,
    ): Attempt {
        val remaining = deadline - System.currentTimeMillis()
        if (remaining < MIN_ATTEMPT_MS) {
            return Attempt.Stop(GeminiResult.Fail(GeminiResult.Kind.TIMEOUT, "budget exhausted"))
        }
        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/${model.removePrefix("models/")}:generateContent")
        var conn: HttpURLConnection? = null
        return try {
            val c = openConnection(url, ctx)
            conn = c
            c.apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = minOf(5_000L, remaining).toInt()
                readTimeout = remaining.coerceAtMost(10_000L).toInt()
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("x-goog-api-key", apiKey)
            }
            val body = JSONObject().apply {
                put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt))))
                put("contents", JSONArray().apply {
                    history.forEach { t ->
                        put(message("user", t.user))
                        put(message("model", t.model))
                    }
                    put(message("user", prompt))
                })
            }
            c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            val raw = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.readText().orEmpty()
            if (code in 200..299) {
                val text = runCatching {
                    JSONObject(raw).optJSONArray("candidates")?.optJSONObject(0)
                        ?.optJSONObject("content")?.optJSONArray("parts")?.optJSONObject(0)
                        ?.optString("text", "")?.trim().orEmpty()
                }.getOrDefault("")
                if (text.isEmpty()) {
                    Attempt.Stop(GeminiResult.Fail(GeminiResult.Kind.OTHER, "empty response ($model)"))
                } else {
                    Attempt.Text(text)
                }
            } else {
                val msg = runCatching { JSONObject(raw).optJSONObject("error")?.optString("message", "") }.getOrNull().orEmpty()
                Log.w(TAG, "HTTP $code ($model): ${msg.take(200)}")
                when {
                    code == 401 || code == 403 || (code == 400 && msg.contains("api key", ignoreCase = true)) ->
                        Attempt.Stop(GeminiResult.Fail(GeminiResult.Kind.AUTH, "HTTP $code"))
                    code == 429 -> Attempt.Stop(GeminiResult.Fail(GeminiResult.Kind.QUOTA, "HTTP 429"))
                    code == 400 || code == 404 -> Attempt.TryNext("HTTP $code ($model)")
                    else -> Attempt.Stop(GeminiResult.Fail(GeminiResult.Kind.OTHER, "HTTP $code"))
                }
            }
        } catch (e: SocketTimeoutException) {
            Attempt.Stop(GeminiResult.Fail(GeminiResult.Kind.TIMEOUT, "timeout"))
        } catch (e: UnknownHostException) {
            Attempt.Stop(GeminiResult.Fail(GeminiResult.Kind.NO_NETWORK, "dns"))
        } catch (e: IOException) {
            Attempt.Stop(GeminiResult.Fail(GeminiResult.Kind.NO_NETWORK, e.javaClass.simpleName))
        } catch (e: Exception) {
            Attempt.Stop(GeminiResult.Fail(GeminiResult.Kind.OTHER, e.javaClass.simpleName))
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private fun message(role: String, text: String): JSONObject =
        JSONObject().put("role", role).put("parts", JSONArray().put(JSONObject().put("text", text)))

    private fun discoverFlashModel(ctx: Context, apiKey: String, deadline: Long): String? = runCatching {
        val remaining = deadline - System.currentTimeMillis()
        if (remaining < MIN_ATTEMPT_MS) return@runCatching null
        val conn = openConnection(URL("https://generativelanguage.googleapis.com/v1beta/models"), ctx).apply {
            requestMethod = "GET"
            connectTimeout = minOf(4_000L, remaining).toInt()
            readTimeout = remaining.coerceAtMost(6_000L).toInt()
            setRequestProperty("x-goog-api-key", apiKey)
        }
        try {
            if (conn.responseCode !in 200..299) return@runCatching null
            val arr = JSONObject(conn.inputStream.bufferedReader().readText()).optJSONArray("models") ?: return@runCatching null
            var fallbackAny: String? = null
            for (i in 0 until arr.length()) {
                val m = arr.optJSONObject(i) ?: continue
                val name = m.optString("name", "")
                val methods = m.optJSONArray("supportedGenerationMethods")?.toString().orEmpty()
                if ("generateContent" !in methods) continue
                if ("flash" in name.lowercase()) return@runCatching name.removePrefix("models/")
                if (fallbackAny == null) fallbackAny = name.removePrefix("models/")
            }
            fallbackAny
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    /**
     * Prefer a validated cellular network (the dongle's Wi-Fi usually has no internet) -- same
     * behavior as the old openValidatedConnection().
     */
    @Suppress("DEPRECATION")
    private fun openConnection(url: URL, ctx: Context): HttpURLConnection {
        val cm = ctx.applicationContext.getSystemService(ConnectivityManager::class.java)
        if (cm != null) {
            fun usable(caps: NetworkCapabilities?) = caps != null &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            val nets = cm.allNetworks
            val preferred = nets.firstOrNull { n ->
                val c = cm.getNetworkCapabilities(n)
                usable(c) && c!!.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
            } ?: nets.firstOrNull { n -> usable(cm.getNetworkCapabilities(n)) }
            if (preferred != null) return preferred.openConnection(url) as HttpURLConnection
        }
        return url.openConnection() as HttpURLConnection
    }
}
