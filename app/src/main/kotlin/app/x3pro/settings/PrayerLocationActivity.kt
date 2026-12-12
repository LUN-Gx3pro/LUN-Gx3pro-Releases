package app.x3pro.settings

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import app.x3pro.R
import app.x3pro.i18n.AppFonts
import app.x3pro.prayer.PrayerCity
import app.x3pro.prayer.PrayerCityDb
import app.x3pro.prayer.PrayerPrefs

/**
 * Phone-side prayer location picker: type a city, pick from the matches. The
 * choice (name, coordinates, timezone) is stored by [PrayerPrefs]; the car's
 * Prayer screen and the home-screen table then compute times offline for it.
 * City search runs offline over Salatuk's city list ([PrayerCityDb]), with the
 * free Open-Meteo geocoding API as a fallback when nothing matches locally.
 */
class PrayerLocationActivity : Activity() {
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(app.x3pro.i18n.AppLanguage.wrap(newBase))
    }

    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = getString(R.string.set_prayer_location_title)
        fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

        val bgPage = Color.parseColor("#0E0E10")
        val bgSurface = Color.parseColor("#18181B")
        val borderCol = Color.parseColor("#2E323A")
        val textPrimary = Color.parseColor("#EDEDEF")
        val textSecondary = Color.parseColor("#A1A1AA")
        val accentBlue = Color.parseColor("#2563EB")

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bgPage)
            setPadding(dp(18), dp(18), dp(18), dp(18))
        }

        root.addView(TextView(this).apply {
            text = PrayerPrefs.city(this@PrayerLocationActivity)?.let { getString(R.string.set_prayer_current, it.name, it.country) }
                ?: getString(R.string.set_prayer_no_city)
            typeface = AppFonts.bold(this@PrayerLocationActivity)
            setTextColor(textPrimary)
            textSize = 15f
            setPadding(0, 0, 0, dp(12))
        })

        val field = EditText(this).apply {
            setHint(R.string.set_prayer_search_hint)
            typeface = AppFonts.regular(this@PrayerLocationActivity)
            setTextColor(textPrimary)
            setHintTextColor(textSecondary)
            textSize = 16f
            minHeight = dp(48)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(bgSurface)
                setStroke(dp(1), borderCol)
            }
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            isSingleLine = true
        }
        root.addView(field, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val searchBtn = Button(this).apply {
            setText(R.string.set_prayer_search)
            typeface = AppFonts.bold(this@PrayerLocationActivity)
            setTextColor(Color.WHITE)
            textSize = 15f
            minHeight = dp(48)
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(accentBlue)
            }
        }
        root.addView(searchBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(10)
        })

        val status = TextView(this).apply {
            setPadding(dp(4), dp(12), dp(4), dp(8))
            typeface = AppFonts.regular(this@PrayerLocationActivity)
            setTextColor(textSecondary)
            textSize = 14f
        }
        root.addView(status)

        val results = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(12))
        }
        val resultsScroll = ScrollView(this).apply {
            addView(results)
            isFillViewport = true
            setBackgroundColor(bgPage)
            setOnScrollChangeListener { _, _, y, _, oldY -> if (y != oldY) hideKeyboard(field) }
        }
        root.addView(resultsScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        fun select(city: PrayerCity) {
            PrayerPrefs.save(this, city)
            Toast.makeText(this, getString(R.string.set_prayer_saved, city.name), Toast.LENGTH_SHORT).show()
            finish()
        }

        var generation = 0
        val lang = app.x3pro.i18n.AppLanguage.current(this)

        fun rowBackground(): android.graphics.drawable.Drawable {
            val base = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(bgSurface)
                setStroke(dp(1), borderCol)
            }
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                RippleDrawable(ColorStateList.valueOf(Color.argb(60, 255, 255, 255)), base, ColorDrawable(Color.WHITE))
            } else base
        }

        fun show(q: String, list: List<PrayerCity>) {
            results.removeAllViews()
            if (list.isEmpty()) {
                status.text = getString(R.string.set_prayer_no_results, q)
                return
            }
            status.setText(R.string.set_prayer_tap_city)
            resultsScroll.scrollTo(0, 0)
            list.forEach { city ->
                val titleStr = if (city.altName.isBlank()) city.name else "${city.name} (${city.altName})"
                val whereStr = listOf(city.admin, city.country).filter { it.isNotBlank() }.joinToString(", ")

                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(56)
                    setPaddingRelative(dp(14), dp(12), dp(14), dp(12))
                    background = rowBackground()
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { select(city) }

                    addView(TextView(this@PrayerLocationActivity).apply {
                        text = titleStr
                        setTextColor(textPrimary)
                        textSize = 16f
                        typeface = AppFonts.bold(this@PrayerLocationActivity)
                    })
                    if (whereStr.isNotBlank()) {
                        addView(TextView(this@PrayerLocationActivity).apply {
                            text = whereStr
                            setTextColor(textSecondary)
                            textSize = 13f
                            typeface = AppFonts.regular(this@PrayerLocationActivity)
                            setPadding(0, dp(2), 0, 0)
                        })
                    }
                }
                results.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8)
                })
            }
        }

        fun runSearch(online: Boolean) {
            val q = field.text.toString().trim()
            if (q.isEmpty()) {
                if (online) Toast.makeText(this, R.string.set_prayer_type_city, Toast.LENGTH_SHORT).show()
                return
            }
            val gen = ++generation
            status.setText(R.string.set_prayer_searching)
            Thread {
                val r = runCatching {
                    PrayerCityDb.search(this, q, lang).ifEmpty {
                        if (online) runCatching { PrayerPrefs.searchCitiesOnline(q) }.getOrDefault(emptyList()) else emptyList()
                    }
                }
                main.post {
                    if (gen != generation || isFinishing) return@post
                    r.onFailure { results.removeAllViews(); status.text = getString(R.string.set_prayer_search_failed, it.message ?: "") }
                    r.onSuccess { show(q, it) }
                }
            }.start()
        }

        val typed = Runnable { runSearch(online = false) }
        field.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                main.removeCallbacks(typed)
                if ((s?.trim()?.length ?: 0) >= 2) main.postDelayed(typed, 250)
                else { generation++; results.removeAllViews(); status.text = "" }
            }
        })
        searchBtn.setOnClickListener { main.removeCallbacks(typed); hideKeyboard(field); runSearch(online = true) }
        field.setOnEditorActionListener { _, _, _ -> main.removeCallbacks(typed); hideKeyboard(field); runSearch(online = true); true }
        PrayerCityDb.warmUp(this)

        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(dp(18) + bars.left, dp(18) + bars.top, dp(18) + bars.right, dp(18) + bars.bottom)
            insets
        }
        setContentView(root)
        root.gravity = Gravity.TOP
        field.requestFocus()
    }

    private fun hideKeyboard(field: View) {
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(field.windowToken, 0)
    }
}
