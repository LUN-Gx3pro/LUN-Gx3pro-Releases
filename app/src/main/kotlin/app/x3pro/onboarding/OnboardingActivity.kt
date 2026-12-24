package app.x3pro.onboarding

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import app.x3pro.R
import app.x3pro.accessibility.HeadUnitServerAccessibilityService
import app.x3pro.i18n.AppFonts
import app.x3pro.settings.AppSettings
import app.x3pro.video.CarHomePresentation
import com.google.android.material.button.MaterialButton

/**
 * First-run (and Settings-relaunchable) multi-step setup wizard:
 * 0. Car model (Geely / Livan / Coolray / SuperMax)
 * 1. Transmission type (Auto CVT / Manual) for Geely & Livan
 * 2. Custom car-screen header name (centered at top of car display)
 * 3. Car theme, accent color & wallpaper
 * 4. Car tiles & services switches
 * 5. Essential Android permissions checklist -> Finish to HomeScreen
 */
class OnboardingActivity : Activity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(app.x3pro.i18n.AppLanguage.wrap(newBase))
    }

    private lateinit var root: LinearLayout
    private var currentStep = 0

    private var selectedModel = "geely"
    private var selectedTransmission = "auto"
    private var headerTitleDraft = ""
    private var headerTouched = false

    private val bgColor = Color.parseColor("#0B0D0E")
    private val cardColor = Color.parseColor("#16191B")
    private val cardHiColor = Color.parseColor("#1E2326")
    private val borderColor = Color.parseColor("#2A3035")
    private val accentColor = Color.parseColor("#5ED3A8")
    private val textHi = Color.parseColor("#F1F3F4")
    private val textLo = Color.parseColor("#9AA0A4")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        selectedModel = AppSettings.carModel(this)
        selectedTransmission = AppSettings.carTransmission(this)
        headerTitleDraft = AppSettings.carHeaderTitle(this)
        if (headerTitleDraft.isBlank()) {
            headerTitleDraft = AppSettings.defaultHeaderForModel(selectedModel)
        } else {
            headerTouched = true
        }

        val pad = dp(20)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, dp(24), pad, dp(24))
        }
        setContentView(
            ScrollView(this).apply {
                setBackgroundColor(bgColor)
                isFillViewport = true
                addView(
                    root,
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ),
                )
            },
        )
        render()
    }

    override fun onResume() {
        super.onResume()
        if (currentStep == STEP_PERMISSIONS) render()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (currentStep > 0) {
            goPrevious()
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    private fun needsTransmissionStep(): Boolean =
        selectedModel == "geely" || selectedModel == "livan"

    private fun goNext() {
        when (currentStep) {
            STEP_CAR_MODEL -> {
                if (selectedModel == "supermax") {
                    selectedTransmission = "manual"
                    AppSettings.applyCarProfileDefaults(this, selectedModel, selectedTransmission)
                    currentStep = STEP_HEADER_NAME
                } else if (selectedModel == "coolray") {
                    selectedTransmission = "auto"
                    AppSettings.applyCarProfileDefaults(this, selectedModel, selectedTransmission)
                    currentStep = STEP_HEADER_NAME
                } else {
                    currentStep = STEP_TRANSMISSION
                }
            }
            STEP_TRANSMISSION -> {
                AppSettings.applyCarProfileDefaults(this, selectedModel, selectedTransmission)
                currentStep = STEP_HEADER_NAME
            }
            STEP_HEADER_NAME -> {
                AppSettings.setCarHeaderTitle(this, headerTitleDraft)
                CarHomePresentation.notifyBackgroundChanged()
                currentStep = STEP_APPEARANCE
            }
            STEP_APPEARANCE -> {
                CarHomePresentation.notifyBackgroundChanged()
                currentStep = STEP_TILES
            }
            STEP_TILES -> {
                currentStep = STEP_PERMISSIONS
            }
            STEP_PERMISSIONS -> {
                finishWizard()
                return
            }
        }
        render()
    }

    private fun goPrevious() {
        currentStep = when (currentStep) {
            STEP_HEADER_NAME -> if (needsTransmissionStep()) STEP_TRANSMISSION else STEP_CAR_MODEL
            else -> (currentStep - 1).coerceAtLeast(0)
        }
        render()
    }

    private fun finishWizard() {
        AppSettings.applyCarProfileDefaults(this, selectedModel, selectedTransmission)
        AppSettings.setCarHeaderTitle(this, headerTitleDraft)
        AppSettings.setSetupWizardDone(this, true)
        getPreferences(MODE_PRIVATE).edit().putBoolean(PREF_INTRO_SHOWN, true).apply()
        CarHomePresentation.notifyBackgroundChanged()
        finish()
    }

    private fun render() {
        root.removeAllViews()
        renderStepHeader()

        when (currentStep) {
            STEP_CAR_MODEL -> renderCarModelStep()
            STEP_TRANSMISSION -> renderTransmissionStep()
            STEP_HEADER_NAME -> renderHeaderNameStep()
            STEP_APPEARANCE -> renderAppearanceStep()
            STEP_TILES -> renderTilesStep()
            STEP_PERMISSIONS -> renderPermissionsStep()
        }

        renderNavFooter()
    }

    private fun renderStepHeader() {
        val totalDisplaySteps = 6
        val displayStep = currentStep + 1
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topRow.addView(TextView(this).apply {
            text = "LUN-Gx3pro"
            typeface = AppFonts.bold(this@OnboardingActivity)
            setTextColor(accentColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        topRow.addView(TextView(this).apply {
            text = "الخطوة $displayStep من $totalDisplaySteps"
            typeface = AppFonts.semibold(this@OnboardingActivity)
            setTextColor(textLo)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        })
        root.addView(topRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = totalDisplaySteps
            progress = displayStep
            progressTintList = android.content.res.ColorStateList.valueOf(accentColor)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(borderColor)
        }
        root.addView(progress, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(6)).apply {
            topMargin = dp(10)
            bottomMargin = dp(18)
        })
    }

    private fun addStepTitle(title: String, subtitle: String) {
        root.addView(TextView(this).apply {
            text = title
            typeface = AppFonts.bold(this@OnboardingActivity)
            setTextColor(textHi)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
        })
        root.addView(TextView(this).apply {
            text = subtitle
            typeface = AppFonts.regular(this@OnboardingActivity)
            setTextColor(textLo)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(0, dp(6), 0, dp(18))
        })
    }

    private fun addChoiceCard(
        title: String,
        subtitle: String,
        selected: Boolean,
        onClick: () -> Unit,
    ) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(if (selected) cardHiColor else cardColor)
                setStroke(dp(if (selected) 2 else 1), if (selected) accentColor else borderColor)
            }
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
        val textCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        textCol.addView(TextView(this).apply {
            text = title
            typeface = AppFonts.bold(this@OnboardingActivity)
            setTextColor(if (selected) accentColor else textHi)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        })
        textCol.addView(TextView(this).apply {
            text = subtitle
            typeface = AppFonts.regular(this@OnboardingActivity)
            setTextColor(textLo)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, dp(4), 0, 0)
        })
        card.addView(textCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        card.addView(TextView(this).apply {
            text = if (selected) "✓" else ""
            typeface = AppFonts.bold(this@OnboardingActivity)
            setTextColor(accentColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (selected) Color.argb(38, 94, 211, 168) else Color.TRANSPARENT)
                setStroke(dp(1), if (selected) accentColor else borderColor)
            }
        }, LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginStart = dp(12) })

        root.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(12)
        })
    }

    private fun renderCarModelStep() {
        addStepTitle(
            title = "اختر نوع سيارتك",
            subtitle = "يساعدنا اختيار السيارة في ضبط الواجهة والأيقونات المناسبة تلقائياً.",
        )
        val models = listOf(
            Triple("geely", "جيلي (Geely GX3 Pro)", "واجهة متكاملة تدعم الأوتوماتيك واليدوي"),
            Triple("livan", "ليفان (Livan X3 Pro)", "واجهة مخصصة مع دعم عداد CVT ليفان"),
            Triple("coolray", "كولوراي (Geely Coolray)", "سيارة أوتوماتيك مع شاشة عريضة"),
            Triple("supermax", "سوبر ماكس يدوية (SuperMax)", "علبة سرعات يدوية وإعدادات مبسطة"),
        )
        models.forEach { (id, title, sub) ->
            addChoiceCard(title, sub, selectedModel == id) {
                selectedModel = id
                if (!headerTouched) {
                    headerTitleDraft = AppSettings.defaultHeaderForModel(id)
                }
                if (id == "supermax") selectedTransmission = "manual"
                if (id == "coolray") selectedTransmission = "auto"
                render()
            }
        }
    }

    private fun renderTransmissionStep() {
        addStepTitle(
            title = "نوع علبة السرعات",
            subtitle = "اختر نوع القير في سيارتك لتفعيل أو إخفاء عداد CVT تلقائياً.",
        )
        addChoiceCard(
            title = "أوتوماتيك (CVT)",
            subtitle = "يُفعّل شاشة عداد السرعة الخاص بعلبة CVT مع مؤشر P R N D S.",
            selected = selectedTransmission == "auto",
        ) {
            selectedTransmission = "auto"
            render()
        }
        addChoiceCard(
            title = "يدوية (Manual)",
            subtitle = "يُخفي شاشة عداد CVT تلقائياً مع إبقاء القراءات الأساسية.",
            selected = selectedTransmission == "manual",
        ) {
            selectedTransmission = "manual"
            render()
        }
    }

    private fun renderHeaderNameStep() {
        addStepTitle(
            title = "هوية شاشة السيارة",
            subtitle = "اكتب اسماً يظهر في أعلى منتصف شاشة السيارة بشكل مندمج وناعم (اتركه فارغاً لإخفائه).",
        )
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(cardColor)
                setStroke(dp(1), borderColor)
            }
        }
        val input = EditText(this).apply {
            setText(headerTitleDraft)
            hint = "مثال: Livan X3 Pro"
            setTextColor(textHi)
            setHintTextColor(textLo)
            typeface = AppFonts.semibold(this@OnboardingActivity)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(dp(4), dp(8), dp(4), dp(8))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    headerTouched = true
                    headerTitleDraft = s?.toString() ?: ""
                }
            })
        }
        box.addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val chipsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, 0)
        }
        listOf(
            AppSettings.defaultHeaderForModel(selectedModel),
            "GX3 Pro",
            "إخفاء الاسم",
        ).forEachIndexed { idx, labelText ->
            val chip = TextView(this).apply {
                text = labelText
                typeface = AppFonts.semibold(this@OnboardingActivity)
                setTextColor(textHi)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(12), dp(6), dp(12), dp(6))
                background = GradientDrawable().apply {
                    cornerRadius = dp(999).toFloat()
                    setColor(cardHiColor)
                    setStroke(dp(1), borderColor)
                }
                setOnClickListener {
                    headerTouched = true
                    val v = if (idx == 2) "" else labelText
                    headerTitleDraft = v
                    input.setText(v)
                    input.setSelection(v.length)
                }
            }
            chipsRow.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                if (idx > 0) marginStart = dp(8)
            })
        }
        box.addView(chipsRow)
        root.addView(box, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(16)
        })
    }

    private fun renderAppearanceStep() {
        addStepTitle(
            title = "تخصيص المظهر والخلفية",
            subtitle = "اختر لون الثيم، لون التمييز، وخلفية شاشة السيارة.",
        )

        // Theme selector
        addSectionLabel("ثيم الشاشة")
        val themeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val activeTheme = AppSettings.carTheme(this)
        listOf(
            "amoled" to "AMOLED",
            "midnight" to "أزرق ليلي",
            "crimson" to "قرمزي",
            "gold" to "ذهبي",
        ).forEachIndexed { idx, (id, title) ->
            val sel = activeTheme == id
            val pill = TextView(this).apply {
                text = title
                typeface = AppFonts.bold(this@OnboardingActivity)
                setTextColor(if (sel) Color.BLACK else textHi)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(10), dp(10), dp(10))
                background = GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat()
                    setColor(if (sel) accentColor else cardColor)
                    setStroke(dp(1), if (sel) accentColor else borderColor)
                }
                setOnClickListener {
                    AppSettings.setCarTheme(this@OnboardingActivity, id)
                    AppSettings.setCarAccentHue(this@OnboardingActivity, -1)
                    render()
                }
            }
            themeRow.addView(pill, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (idx > 0) marginStart = dp(8)
            })
        }
        root.addView(themeRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(18)
        })

        // Icon Theme
        addSectionLabel("ثيم الأيقونات")
        val iconThemeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val activeIconTheme = AppSettings.iconTheme(this)
        listOf(
            "classic" to "كلاسيكي",
            "feminine" to "طابع نسائي",
            "sporty" to "رياضي شبابي",
        ).forEachIndexed { idx, (key, title) ->
            val sel = activeIconTheme == key
            val pill = TextView(this).apply {
                text = title
                typeface = AppFonts.bold(this@OnboardingActivity)
                setTextColor(if (sel) Color.BLACK else textHi)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(10), dp(10), dp(10))
                background = GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat()
                    setColor(if (sel) accentColor else cardColor)
                    setStroke(dp(1), if (sel) accentColor else borderColor)
                }
                setOnClickListener {
                    AppSettings.setIconTheme(this@OnboardingActivity, key)
                    render()
                }
            }
            iconThemeRow.addView(pill, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (idx > 0) marginStart = dp(8)
            })
        }
        root.addView(iconThemeRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(18)
        })

        // Accent color swatches
        addSectionLabel("لون التمييز")
        val swatchRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val activeHue = AppSettings.carAccentHue(this)
        listOf(
            -1 to Color.parseColor("#5ED3A8"),
            205 to Color.HSVToColor(floatArrayOf(205f, 0.68f, 0.92f)),
            275 to Color.HSVToColor(floatArrayOf(275f, 0.68f, 0.92f)),
            28 to Color.HSVToColor(floatArrayOf(28f, 0.68f, 0.92f)),
            0 to Color.HSVToColor(floatArrayOf(0f, 0.68f, 0.92f)),
            45 to Color.HSVToColor(floatArrayOf(45f, 0.68f, 0.92f)),
        ).forEachIndexed { idx, (hue, colorInt) ->
            val sel = activeHue == hue
            val dot = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(colorInt)
                    setStroke(dp(if (sel) 3 else 1), if (sel) Color.WHITE else borderColor)
                }
                setOnClickListener {
                    AppSettings.setCarAccentHue(this@OnboardingActivity, hue)
                    render()
                }
            }
            swatchRow.addView(dot, LinearLayout.LayoutParams(dp(40), dp(40)).apply {
                if (idx > 0) marginStart = dp(12)
            })
        }
        root.addView(swatchRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(18)
        })

        // Wallpaper gallery
        addSectionLabel("خلفية شاشة السيارة")
        val activeWp = AppSettings.activeWallpaper(this)
        val wpRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        AppSettings.listWallpapers(this).forEachIndexed { idx, item ->
            val sel = item.id == activeWp
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(8), dp(8), dp(8), dp(8))
                background = GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat()
                    setColor(cardColor)
                    setStroke(dp(if (sel) 2 else 1), if (sel) accentColor else borderColor)
                }
                setOnClickListener {
                    AppSettings.setActiveWallpaper(this@OnboardingActivity, item.id)
                    render()
                }
            }
            val thumb = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = GradientDrawable().apply {
                    cornerRadius = dp(10).toFloat()
                    setColor(AppSettings.carBgColor(this@OnboardingActivity))
                }
                clipToOutline = true
                val bmp = AppSettings.loadWallpaperBitmap(this@OnboardingActivity, item.id, 360)
                if (bmp != null) setImageBitmap(bmp)
            }
            card.addView(thumb, LinearLayout.LayoutParams(dp(140), dp(62)))
            card.addView(TextView(this).apply {
                text = (if (sel) "✓ " else "") + item.label
                typeface = AppFonts.semibold(this@OnboardingActivity)
                setTextColor(if (sel) accentColor else textHi)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                maxLines = 1
                setPadding(0, dp(6), 0, 0)
            })
            wpRow.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                if (idx > 0) marginStart = dp(10)
            })
        }
        root.addView(
            HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                addView(wpRow)
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(16)
            },
        )
    }

    private fun renderTilesStep() {
        addStepTitle(
            title = "الأيقونات والخدمات",
            subtitle = "فعّل أو أوقف التطبيقات والخدمات التي تريد ظهورها على شاشة السيارة.",
        )
        val toggles = listOf(
            Triple("tile_youtube", "YouTube", true),
            Triple("tile_youtube_music", "YouTube Music", true),
            Triple("tile_drama_live", "Drama Live", true),
            Triple("tile_radio", "الراديو", true),
            Triple("tile_readings", "قراءات السيارة (OBD-II)", true),
            Triple("tile_tpms", "ضغط الإطارات (TPMS)", true),
            Triple("tile_cvt", "عداد CVT (ليفان)", selectedTransmission == "auto"),
            Triple("tile_prayer", "مواقيت الصلاة", true),
            Triple("tile_guide", "دليل السيارة", true),
            Triple("tile_mirror", "شاشة الهاتف (Mirror)", true),
            Triple("tile_assistant", "مساعد Gemini الصوتي", true),
        )
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(cardColor)
                setStroke(dp(1), borderColor)
            }
        }
        toggles.forEachIndexed { idx, (key, title, defVal) ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(10), 0, dp(10))
            }
            row.addView(TextView(this).apply {
                text = title
                typeface = AppFonts.semibold(this@OnboardingActivity)
                setTextColor(textHi)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val sw = SwitchCompat(this).apply {
                isChecked = AppSettings.showTile(this@OnboardingActivity, key, defVal)
                setOnCheckedChangeListener { _, isChecked ->
                    AppSettings.setBool(this@OnboardingActivity, key, isChecked)
                }
            }
            row.addView(sw)
            card.addView(row)
            if (idx < toggles.lastIndex) {
                card.addView(View(this).apply { setBackgroundColor(borderColor) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)))
            }
        }
        root.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(16)
        })
    }

    private fun renderPermissionsStep() {
        addStepTitle(
            title = getString(R.string.ui_onb_checklist_title),
            subtitle = "تأكد من تفعيل هذه الصلاحيات لضمان استقرار الاتصال أثناء القيادة.",
        )

        addPermissionItem(
            title = getString(R.string.ui_onb_accessibility_title),
            detail = getString(R.string.ui_onb_accessibility_detail),
            done = isAccessibilityServiceEnabled(),
            actionLabel = getString(R.string.ui_onb_open_settings),
        ) { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }

        addPermissionItem(
            title = getString(R.string.ui_onb_battery_title),
            detail = getString(R.string.ui_onb_battery_detail),
            done = isIgnoringBatteryOptimizations(),
            actionLabel = getString(R.string.ui_onb_request_exemption),
        ) { requestIgnoreBatteryOptimizations() }

        if (Build.VERSION.SDK_INT >= 33) {
            addPermissionItem(
                title = getString(R.string.ui_onb_notifications_title),
                detail = getString(R.string.ui_onb_notifications_detail),
                done = hasNotificationPermission(),
                actionLabel = getString(R.string.ui_onb_open_settings),
            ) {
                startActivity(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, packageName),
                )
            }
        }

        if (isXiaomiOrHyperOs()) {
            addPermissionItem(
                title = getString(R.string.ui_onb_hyperos_title),
                detail = getString(R.string.ui_onb_hyperos_detail),
                done = false,
                actionLabel = getString(R.string.ui_onb_open_settings),
            ) { openXiaomiBackgroundSettings() }
        } else if (isOtherAggressiveOem()) {
            addPermissionItem(
                title = getString(R.string.ui_onb_oem_title),
                detail = getString(R.string.ui_onb_oem_detail),
                done = false,
                actionLabel = getString(R.string.ui_onb_open_settings),
            ) {
                startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                        .setData(Uri.parse("package:$packageName")),
                )
            }
        }
    }

    private fun renderNavFooter() {
        val navRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, 0)
        }
        if (currentStep > 0) {
            navRow.addView(MaterialButton(
                this,
                null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle,
            ).apply {
                text = "السابق"
                typeface = AppFonts.semibold(this@OnboardingActivity)
                isAllCaps = false
                textSize = 15f
                cornerRadius = dp(16)
                setTextColor(textHi)
                strokeColor = android.content.res.ColorStateList.valueOf(borderColor)
                setOnClickListener { goPrevious() }
            }, LinearLayout.LayoutParams(0, dp(52), 1f).apply { marginEnd = dp(10) })
        }

        val isLast = currentStep == STEP_PERMISSIONS
        navRow.addView(MaterialButton(this).apply {
            text = if (isLast) "إنهاء والبدء" else "التالي"
            typeface = AppFonts.bold(this@OnboardingActivity)
            isAllCaps = false
            textSize = 16f
            cornerRadius = dp(16)
            setBackgroundColor(accentColor)
            setTextColor(Color.parseColor("#0B0D0E"))
            setOnClickListener { goNext() }
        }, LinearLayout.LayoutParams(0, dp(52), if (currentStep > 0) 1.6f else 1f))

        root.addView(navRow)
    }

    private fun addSectionLabel(text: String) {
        root.addView(TextView(this).apply {
            this.text = text
            typeface = AppFonts.bold(this@OnboardingActivity)
            setTextColor(textHi)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setPadding(0, 0, 0, dp(8))
        })
    }

    private fun addPermissionItem(title: String, detail: String, done: Boolean, actionLabel: String, onFix: () -> Unit) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(16)
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(cardColor)
                setStroke(dp(1), if (done) accentColor else borderColor)
            }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12)
            }
        }
        card.addView(TextView(this).apply {
            text = (if (done) "✓  " else "○  ") + title
            typeface = AppFonts.bold(this@OnboardingActivity)
            setTextColor(if (done) accentColor else textHi)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        })
        card.addView(TextView(this).apply {
            text = detail
            typeface = AppFonts.regular(this@OnboardingActivity)
            setTextColor(textLo)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, dp(4), 0, 0)
        })
        if (!done) {
            card.addView(MaterialButton(
                this,
                null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle,
            ).apply {
                text = actionLabel
                typeface = AppFonts.semibold(this@OnboardingActivity)
                isAllCaps = false
                textSize = 14f
                setOnClickListener { onFix() }
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(42)).apply {
                    topMargin = dp(10)
                }
                cornerRadius = dp(12)
                setTextColor(textHi)
                strokeColor = android.content.res.ColorStateList.valueOf(borderColor)
            })
        }
        root.addView(card)
    }

    private fun isOtherAggressiveOem(): Boolean {
        val m = Build.MANUFACTURER.lowercase()
        return m.contains("samsung") || m.contains("oppo") || m.contains("realme") ||
            m.contains("oneplus") || m.contains("huawei") || m.contains("honor") || m.contains("vivo")
    }

    private fun isXiaomiOrHyperOs(): Boolean {
        val m = Build.MANUFACTURER.lowercase()
        return m.contains("xiaomi") || m.contains("redmi") || m.contains("poco")
    }

    private fun openXiaomiBackgroundSettings() {
        val autostart = Intent().apply {
            component = android.content.ComponentName(
                "com.miui.securitycenter",
                "com.miui.permcenter.autostart.AutoStartManagementActivity",
            )
        }
        try {
            startActivity(autostart)
        } catch (_: Exception) {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    .setData(Uri.parse("package:$packageName")),
            )
        }
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).toInt()

    private fun isAccessibilityServiceEnabled(): Boolean =
        HeadUnitServerAccessibilityService.isEnabled(this)

    private fun isIgnoringBatteryOptimizations(): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(packageName)
    }

    private fun requestIgnoreBatteryOptimizations() {
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:$packageName")
        }
        try {
            startActivity(direct)
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    private fun hasNotificationPermission(): Boolean {
        if (Build.VERSION.SDK_INT < 33) return true
        return ContextCompat.checkSelfPermission(this, android.Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    companion object {
        private const val PREF_INTRO_SHOWN = "intro_shown"
        private const val STEP_CAR_MODEL = 0
        private const val STEP_TRANSMISSION = 1
        private const val STEP_HEADER_NAME = 2
        private const val STEP_APPEARANCE = 3
        private const val STEP_TILES = 4
        private const val STEP_PERMISSIONS = 5
    }
}
