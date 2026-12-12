package app.x3pro.video

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.preference.PreferenceManager
import app.x3pro.R
import app.x3pro.i18n.AppFonts
import app.x3pro.i18n.AppLanguage
import org.json.JSONObject

/**
 * On-screen keyboard drawn on the car screen itself, for [WebView] pages.
 *
 * Android's own keyboard can't help here: the car display is X3Pro's
 * private VirtualDisplay, and the system IME only shows on the phone's
 * screen (or a trusted display), never on a private one. So instead this
 * keyboard types straight into the page through JavaScript:
 *
 * - A small page script reports when an editable element gains/loses focus
 *   ([Bridge.editing]) so the keyboard shows itself only when needed. A
 *   post-tap activeElement check backs that up, in case a focus event never
 *   fires (the car display's window isn't the system-focused one).
 * - Keys insert text with `execCommand('insertText')`, which goes through
 *   the browser's normal editing path and fires real `input` events; if that
 *   refuses, the element's value is set directly plus a synthetic `input`.
 */
class CarKeyboard(
    context: Context,
    private val web: WebView? = null,
    private val onDirectType: ((String) -> Unit)? = null,
    private val onDirectBackspace: (() -> Unit)? = null,
    private val onDirectEnter: (() -> Unit)? = null,
) : LinearLayout(context) {

    private val main = Handler(Looper.getMainLooper())

    /** Exposed to page JavaScript as `X3ProKb`. Only says "show"/"hide". */
    inner class Bridge {
        @JavascriptInterface
        fun editing(on: Boolean) {
            main.post { if (on) show() else hide() }
        }
    }

    /** Layout currently shown: one of [LAYOUTS]' keys. Remembered across sessions. */
    private var layout: String = prefs().getString(PREF_LAYOUT, null)?.takeIf { it in LAYOUTS }
        ?: AppLanguage.current(context).takeIf { it in LAYOUTS } ?: "en"

    init {
        orientation = VERTICAL
        // Key order is fixed left-to-right for every layout (the Arabic one too,
        // like a physical Arabic keyboard), even when the app UI is in Arabic.
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        setBackgroundColor(Color.parseColor("#E6101619"))
        setPadding(dp(6), dp(6), dp(6), dp(6))
        visibility = View.GONE
        isClickable = true // swallow taps between keys instead of passing them to the page
        buildKeys()
    }

    /** Next layout in [LAYOUTS], saved so the keyboard reopens in it. */
    private fun switchLayout() {
        val order = LAYOUTS.keys.toList()
        layout = order[(order.indexOf(layout) + 1) % order.size]
        prefs().edit().putString(PREF_LAYOUT, layout).apply()
        buildKeys()
    }

    private fun buildKeys() {
        removeAllViews()
        val rows = LAYOUTS.getValue(layout)
        rows.dropLast(1).forEach { keys -> addRow(keys.map { c -> Key(c.toString()) { type(c.toString()) } }) }
        addRow(rows.last().map { c -> Key(c.toString()) { type(c.toString()) } } + Key("⌫", 1.5f) { backspace() })
        val (left, right) = EXTRA_KEYS.getValue(layout)
        addRow(
            listOf(
                Key("▾", 1.2f) { hide() },
                Key("🌐 " + layout.uppercase(), 1.8f) { switchLayout() },
                Key(left) { type(left) },
                Key(context.getString(R.string.car_kb_space), 4f) { type(" ") },
                Key(right) { type(right) },
                Key(context.getString(R.string.car_kb_search), 2.5f, accent = true) { enter() },
            ),
        )
    }

    private fun prefs() = PreferenceManager.getDefaultSharedPreferences(context.applicationContext)

    /** Call once on the WebView before loading, and [onPageFinished] on every page load. */
    @SuppressLint("JavascriptInterface")
    fun install() {
        val w = web ?: return
        w.addJavascriptInterface(Bridge(), "X3ProKb")
        // Backup for a focus event that never fires: after each tap on the
        // page, ask it directly whether an editable element now has focus.
        w.setOnTouchListener { _, ev ->
            if (ev.actionMasked == MotionEvent.ACTION_UP) {
                main.postDelayed({
                    web.evaluateJavascript("($IS_EDITABLE)(document.activeElement)") { r -> if (r == "true") show() }
                }, 350)
            }
            false
        }
    }

    fun onPageFinished() {
        web?.evaluateJavascript(FOCUS_WATCHER, null)
    }

    fun show() {
        visibility = View.VISIBLE
    }

    fun hide() {
        visibility = View.GONE
    }

    private fun type(text: String) {
        onDirectType?.let { it(text); return }
        val w = web ?: return
        val t = JSONObject.quote(text)
        w.evaluateJavascript(
            """(function(t){var e=document.activeElement;if(!e)return;
              |if(document.execCommand('insertText',false,t))return;
              |if(!('value' in e))return;
              |var s=e.selectionStart!=null?e.selectionStart:e.value.length,n=e.selectionEnd!=null?e.selectionEnd:s;
              |$SET_VALUE(e,e.value.slice(0,s)+t+e.value.slice(n));
              |try{e.setSelectionRange(s+t.length,s+t.length)}catch(x){}})($t)""".trimMargin(),
            null,
        )
    }

    private fun backspace() {
        onDirectBackspace?.let { it(); return }
        val w = web ?: return
        w.evaluateJavascript(
            """(function(){var e=document.activeElement;if(!e)return;
              |if(document.execCommand('delete'))return;
              |if(!('value' in e)||!e.value)return;
              |var s=e.selectionStart!=null?e.selectionStart:e.value.length,n=e.selectionEnd!=null?e.selectionEnd:s;
              |if(s===n&&s>0)s--;
              |$SET_VALUE(e,e.value.slice(0,s)+e.value.slice(n));
              |try{e.setSelectionRange(s,s)}catch(x){}})()""".trimMargin(),
            null,
        )
    }

    /**
     * On YouTube's own search box, go straight to its results page -- a
     * synthetic Enter keypress is untrusted and sites may ignore it, so the
     * search we actually care about doesn't depend on that. Anywhere else:
     * send Enter, and submit the field's form if the page didn't handle it.
     */
    private fun enter() {
        if (onDirectEnter != null) { onDirectEnter.invoke(); hide(); return }
        val w = web ?: return
        w.evaluateJavascript(
            """(function(){var e=document.activeElement;if(!e)return;
              |var v=('value' in e)?e.value.trim():'';
              |if(/(^|\.)youtube\.com$/.test(location.hostname)&&v&&(e.type==='search'||e.closest('form,ytm-searchbox'))){
              |  e.blur();location.href='/results?search_query='+encodeURIComponent(v);return;}
              |var o={key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true,cancelable:true};
              |var go=e.dispatchEvent(new KeyboardEvent('keydown',o));
              |e.dispatchEvent(new KeyboardEvent('keyup',o));
              |if(go&&e.form){if(e.form.requestSubmit)e.form.requestSubmit();else e.form.submit();}
              |e.blur();})()""".trimMargin(),
            null,
        )
        hide()
    }

    private class Key(val label: String, val weight: Float = 1f, val accent: Boolean = false, val onTap: () -> Unit)

    private fun addRow(keys: List<Key>) {
        val row = LinearLayout(context).apply { orientation = HORIZONTAL }
        keys.forEach { key ->
            row.addView(
                TextView(context).apply {
                    text = key.label
                    gravity = Gravity.CENTER
                    setTextColor(Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, if (key.label.length > 1) 17f else 22f)
                    typeface = AppFonts.regular(context)
                    background = keyBackground(if (key.accent) "#CC0000" else "#2A353C")
                    isClickable = true
                    setOnClickListener { key.onTap() }
                },
                LayoutParams(0, dp(46), key.weight).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) },
            )
        }
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    private fun keyBackground(color: String) = StateListDrawable().apply {
        fun shape(c: Int) = GradientDrawable().apply {
            cornerRadius = dp(8).toFloat()
            setColor(c)
        }
        addState(intArrayOf(android.R.attr.state_pressed), shape(Color.parseColor("#5A6A74")))
        addState(intArrayOf(), shape(Color.parseColor(color)))
    }

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private companion object {
        const val PREF_LAYOUT = "car_kb_layout"

        /** Letter rows per layout; the last row gets ⌫ appended. */
        val LAYOUTS = linkedMapOf(
            "en" to listOf("1234567890", "qwertyuiop", "asdfghjkl", "zxcvbnm"),
            "ar" to listOf("1234567890", "ضصثقفغعهخحج", "شسيبلاتنمكط", "ذءؤرىةوزظدئ"),
        )

        /** The two punctuation/extra keys either side of the space bar. */
        val EXTRA_KEYS = mapOf("en" to ("-" to "'"), "ar" to ("أ" to "إ"))

        /** JS function: is this element something you type into? */
        const val IS_EDITABLE = "function(e){if(!e)return false;if(e.isContentEditable)return true;" +
            "if(e.tagName==='TEXTAREA')return true;if(e.tagName!=='INPUT')return false;" +
            "return !/^(button|checkbox|radio|submit|reset|file|image|range|color|hidden)$/i.test(e.type||'')}"

        /**
         * JS function: set an input's value the way frameworks notice. Uses
         * the prototype's native setter (a plain `e.value=` assignment can be
         * swallowed by framework-wrapped inputs), then fires `input`.
         */
        const val SET_VALUE = "(function(e,v){var d=Object.getOwnPropertyDescriptor(Object.getPrototypeOf(e),'value');" +
            "if(d&&d.set)d.set.call(e,v);else e.value=v;e.dispatchEvent(new Event('input',{bubbles:true}))})"

        /** Installed once per document; reports focus moving into/out of editable elements. */
        const val FOCUS_WATCHER = "(function(){if(window.__caKb)return;window.__caKb=1;var ed=$IS_EDITABLE;" +
            "document.addEventListener('focusin',function(ev){if(ed(ev.target))X3ProKb.editing(true)},true);" +
            "document.addEventListener('focusout',function(){setTimeout(function(){" +
            "if(!ed(document.activeElement))X3ProKb.editing(false)},150)},true);" +
            "if(ed(document.activeElement))X3ProKb.editing(true)})()"
    }
}
