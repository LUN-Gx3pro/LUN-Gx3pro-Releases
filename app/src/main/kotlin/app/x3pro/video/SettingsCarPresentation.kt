package app.x3pro.video

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import app.x3pro.settings.AppSettings

class SettingsCarPresentation(
    context: Context,
    display: Display,
    onExit: () -> Unit,
    private val tiles: List<CarHomePresentation.Tile> = emptyList(),
) : CarScreenPresentation(context, display, onExit) {

    override val showVoiceDock: Boolean get() = false
    private var onExitCb: (() -> Unit)? = onExit

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ui = app.x3pro.i18n.AppLanguage.uiContext(this.context)
        val built = buildLiveSettingsOverlay(ui, tiles) { onExitCb?.invoke() }
        setContentView(app.x3pro.i18n.AppLanguage.directed(built.root, ui))
    }
}

class SettingsCarContent(val root: View, private val onDestroy: () -> Unit = {}) {
    fun destroy() = onDestroy()
}

fun buildLiveSettingsOverlay(
    context: Context,
    tiles: List<CarHomePresentation.Tile>,
    onClose: () -> Unit,
): SettingsCarContent {
    fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics).toInt()
    val overlayRoot = FrameLayout(context)
    val previewHolder = FrameLayout(context)

    fun rebuildPreview() {
        previewHolder.removeAllViews()
        if (tiles.isNotEmpty()) {
            val built = buildHomeContent(context, tiles)
            previewHolder.addView(
                built.root,
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
            )
        }
    }
    rebuildPreview()

    val halfRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutDirection = View.LAYOUT_DIRECTION_LTR
    }
    var closing = false
    lateinit var settingsPanel: SettingsCarContent
    val leftScrim = View(context).apply {
        setBackgroundColor(Color.argb(90, 0, 0, 0))
        isClickable = true
    }
    val animatedClose: () -> Unit = {
        if (!closing) {
            closing = true
            CarMotion.animatePanelClose(settingsPanel.root, leftScrim, onClose)
        }
    }
    leftScrim.setOnClickListener { animatedClose() }
    settingsPanel = buildSettingsContent(context, onLiveChange = { rebuildPreview() }, onClose = animatedClose)

    halfRow.addView(leftScrim, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.7f))
    val panelLp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.3f).apply {
        setMargins(dp(10), dp(12), dp(12), dp(12))
    }
    halfRow.addView(settingsPanel.root, panelLp)

    overlayRoot.addView(previewHolder, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    overlayRoot.addView(halfRow, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    CarMotion.animatePanelOpen(settingsPanel.root, leftScrim)
    return SettingsCarContent(overlayRoot)
}

fun buildSettingsContent(
    context: Context,
    onLiveChange: () -> Unit = {},
    onClose: () -> Unit,
): SettingsCarContent {
    fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics).toInt()
    val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
    val match = ViewGroup.LayoutParams.MATCH_PARENT

    val bg = AppSettings.carBgColor(context)
    var accent = AppSettings.carAccentColor(context)
    val cardBgColor = Color.parseColor("#16191B")
    val edgeColor = Color.parseColor("#262B2E")

    val root = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            cornerRadius = dp(20).toFloat()
            setColor(Color.parseColor("#EB12151B"))
            setStroke(dp(1), Color.parseColor("#334155"))
        }
        elevation = dp(18).toFloat()
        setPadding(dp(18), dp(12), dp(18), dp(12))
    }

    val header = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, 0, 0, dp(12))
    }
    val titleTv = TextView(context).apply {
        text = "إعدادات شاشة السيارة"
        setTextColor(Color.WHITE)
        textSize = 17f
        setTypeface(null, android.graphics.Typeface.BOLD)
    }
    val closeBtn = Button(context).apply {
        text = "حفظ وعودة"
        setTextColor(Color.BLACK)
        background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(accent)
        }
        setPadding(dp(20), dp(8), dp(20), dp(8))
        CarMotion.attachPressMotion(this, accent)
        setOnClickListener { onClose() }
    }
    header.addView(titleTv, LinearLayout.LayoutParams(0, wrap, 1f))
    header.addView(closeBtn, LinearLayout.LayoutParams(wrap, wrap))
    root.addView(header, LinearLayout.LayoutParams(match, wrap))

    val scroll = ScrollView(context)
    val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    fun styleSwitch(sw: Switch) = sw.apply {
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        thumbTintList = ColorStateList(states, intArrayOf(Color.parseColor("#22C55E"), Color.parseColor("#9CA3AF")))
        trackTintList = ColorStateList(states, intArrayOf(Color.parseColor("#6622C55E"), Color.parseColor("#4B5563")))
    }

    fun sectionTitle(txt: String) = TextView(context).apply {
        text = txt
        setTextColor(accent)
        textSize = 13.5f
        setTypeface(null, android.graphics.Typeface.BOLD)
        setPadding(0, dp(10), 0, dp(4))
    }

    fun cardBox() = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(4), dp(4), dp(4), dp(8))
        background = GradientDrawable().apply {
            setColor(Color.TRANSPARENT)
        }
    }

    fun addToggle(parent: LinearLayout, labelText: String, key: String, defaultVal: Boolean) {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        val tv = TextView(context).apply {
            text = labelText
            setTextColor(Color.WHITE)
            textSize = 13.5f
        }
        val sw = styleSwitch(Switch(context)).apply {
            isChecked = AppSettings.showTile(context, key, defaultVal)
            setOnCheckedChangeListener { _, checked ->
                AppSettings.setBool(context, key, checked)
                if (key == "show_voice_dock" || key == "show_voice_text") {
                    VoiceOverlayController.refreshDock()
                } else if (key == "ambient_edge_enabled") {
                    onLiveChange()
                }
            }
            minimumHeight = dp(48)
        }
        row.addView(tv, LinearLayout.LayoutParams(0, wrap, 1f))
        row.addView(sw, LinearLayout.LayoutParams(wrap, wrap))
        parent.addView(row)
    }

    body.addView(sectionTitle("أضواء الأومبيانس (Ambient)"))
    val ambientCard = cardBox()
    addToggle(ambientCard, "تفعيل إضاءة الأومبيانس (Ambient)", "ambient_edge_enabled", true)
    fun ambientModeLabel() = "نمط الأومبيانس: " + when (AppSettings.ambientMode(context)) {
        "rgb" -> "RGB (ألوان متعددة متحركة)"
        "orbit" -> "دوران مع الإطار (RGB)"
        else -> "لون الثيم المختار"
    }
    val ambientModeBtn = Button(context).apply {
        text = ambientModeLabel()
        setTextColor(Color.WHITE)
        background = GradientDrawable().apply {
            cornerRadius = dp(10).toFloat()
            setColor(Color.parseColor("#23282B"))
            setStroke(dp(1), Color.parseColor("#333A3F"))
        }
        setPadding(dp(14), dp(10), dp(14), dp(10))
        textSize = 14f
        setOnClickListener {
            val next = when (AppSettings.ambientMode(context)) {
                "rgb" -> "orbit"
                "orbit" -> "theme"
                else -> "rgb"
            }
            AppSettings.setAmbientMode(context, next)
            onLiveChange()
            text = ambientModeLabel()
        }
    }
    ambientCard.addView(ambientModeBtn, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(6) })
    fun ambientSpreadLabel() = "مجال/انتشار الأومبيانس: " + when (AppSettings.ambientSpread(context)) {
        1 -> "عادي"
        2 -> "واسع"
        else -> "أقصى انتشار"
    }
    val ambientSpreadBtn = Button(context).apply {
        text = ambientSpreadLabel()
        setTextColor(Color.WHITE)
        background = GradientDrawable().apply {
            cornerRadius = dp(10).toFloat()
            setColor(Color.parseColor("#23282B"))
            setStroke(dp(1), Color.parseColor("#333A3F"))
        }
        setPadding(dp(14), dp(10), dp(14), dp(10))
        textSize = 14f
        setOnClickListener {
            val next = (AppSettings.ambientSpread(context) % 3) + 1
            AppSettings.setAmbientSpread(context, next)
            onLiveChange()
            text = ambientSpreadLabel()
        }
    }
    ambientCard.addView(ambientSpreadBtn, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(8) })
    body.addView(ambientCard, LinearLayout.LayoutParams(match, wrap))

    body.addView(sectionTitle("لون الأيقونات والعناصر (اسحب الشريط)"))
    val colorCard = cardBox()
    val previewRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val colorDot = View(context).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(accent)
            setStroke(dp(2), Color.WHITE)
        }
    }
    val colorLabel = TextView(context).apply {
        text = if (AppSettings.carAccentHue(context) >= 0) "لون مخصص" else "لون الثيم الافتراضي"
        setTextColor(Color.WHITE)
        textSize = 15f
        setPadding(dp(12), 0, dp(12), 0)
    }
    val resetColorBtn = Button(context).apply {
        text = "الافتراضي"
        setTextColor(Color.WHITE)
        background = GradientDrawable().apply {
            cornerRadius = dp(10).toFloat()
            setColor(Color.parseColor("#23282B"))
        }
        setPadding(dp(14), dp(4), dp(14), dp(4))
    }
    previewRow.addView(colorDot, LinearLayout.LayoutParams(dp(28), dp(28)))
    previewRow.addView(colorLabel, LinearLayout.LayoutParams(0, wrap, 1f))
    previewRow.addView(resetColorBtn, LinearLayout.LayoutParams(wrap, wrap))
    colorCard.addView(previewRow)

    val rainbow = intArrayOf(
        Color.RED, Color.YELLOW, Color.GREEN, Color.CYAN, Color.BLUE, Color.MAGENTA, Color.RED
    )
    val hueBar = SeekBar(context).apply {
        max = 360
        progress = AppSettings.carAccentHue(context).let { if (it in 0..360) it else 155 }
        progressDrawable = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, rainbow).apply {
            cornerRadius = dp(10).toFloat()
        }
        setPadding(dp(8), dp(16), dp(8), dp(8))
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (!fromUser) return
                AppSettings.setCarAccentHue(context, p)
                accent = AppSettings.carAccentColor(context)
                (colorDot.background as? GradientDrawable)?.setColor(accent)
                (closeBtn.background as? GradientDrawable)?.setColor(accent)
                colorLabel.text = "لون مخصص ($p°)"
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })
    }
    resetColorBtn.setOnClickListener {
        AppSettings.setCarAccentHue(context, -1)
        onLiveChange()
        accent = AppSettings.carAccentColor(context)
        (colorDot.background as? GradientDrawable)?.setColor(accent)
        (closeBtn.background as? GradientDrawable)?.setColor(accent)
        colorLabel.text = "لون الثيم الافتراضي"
    }
    colorCard.addView(hueBar, LinearLayout.LayoutParams(match, dp(42)).apply { topMargin = dp(8) })
    body.addView(colorCard, LinearLayout.LayoutParams(match, wrap))

    fun optionRow(items: List<Pair<String, String>>, current: String, onPick: (String) -> Unit): LinearLayout {
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val buttons = mutableListOf<Pair<String, Button>>()
        items.forEachIndexed { idx, (key, title) ->
            val btn = Button(context).apply {
                text = title
                textSize = 14f
                setPadding(dp(10), dp(10), dp(10), dp(10))
            }
            buttons += key to btn
            row.addView(btn, LinearLayout.LayoutParams(0, wrap, 1f).apply { if (idx > 0) marginStart = dp(8) })
        }
        var selected = current
        fun styleButtons() {
            buttons.forEach { (k, b) ->
                val active = k == selected
                b.setTextColor(if (active) Color.BLACK else Color.WHITE)
                b.background = GradientDrawable().apply {
                    cornerRadius = dp(12).toFloat()
                    setColor(if (active) accent else Color.parseColor("#23282B"))
                }
            }
        }
        styleButtons()
        buttons.forEach { (k, b) ->
            b.setOnClickListener {
                selected = k
                onPick(k)
                styleButtons()
            }
        }
        return row
    }

    body.addView(sectionTitle("ثيم الخلفية"))
    val themeCard = cardBox()
    themeCard.addView(optionRow(
        listOf("amoled" to "AMOLED أسود", "midnight" to "أزرق ليلي", "crimson" to "أحمر رياضي", "gold" to "ذهبي"),
        AppSettings.carTheme(context),
    ) { picked ->
        AppSettings.setCarTheme(context, picked)
        AppSettings.setCarAccentHue(context, -1)
        onLiveChange()
        accent = AppSettings.carAccentColor(context)
        (colorDot.background as? GradientDrawable)?.setColor(accent)
        (closeBtn.background as? GradientDrawable)?.setColor(accent)
        root.setBackgroundColor(AppSettings.carBgColor(context))
    })
    body.addView(themeCard, LinearLayout.LayoutParams(match, wrap))

    body.addView(sectionTitle("ثيم الأيقونات"))
    val iconThemeCard = cardBox()
    val iconThemeOptions = buildList {
        add("classic" to "كلاسيكي")
        add("feminine" to "طابع نسائي")
        add("sporty" to "رياضي شبابي")
        ThemePackManager.listCustomPacks(context).forEach { pack ->
            add("pack:${pack.id}" to pack.name)
        }
    }
    iconThemeCard.addView(optionRow(
        iconThemeOptions,
        AppSettings.iconTheme(context),
    ) { picked ->
        AppSettings.setIconTheme(context, picked)
        onLiveChange()
    })
    body.addView(iconThemeCard, LinearLayout.LayoutParams(match, wrap))

    body.addView(sectionTitle("شكل الأيقونات"))
    val iconShapeCard = cardBox()
    iconShapeCard.addView(optionRow(
        listOf(
            "frameless" to "حر بدون إطار",
            "circle" to "دائري",
            "squircle" to "مربع ناعم",
            "hex" to "سداسي",
        ),
        AppSettings.iconShape(context),
    ) { picked ->
        AppSettings.setIconShape(context, picked)
        onLiveChange()
    })
    body.addView(iconShapeCard, LinearLayout.LayoutParams(match, wrap))

    body.addView(sectionTitle("شكل الساعة"))
    val clockCard = cardBox()
    clockCard.addView(optionRow(
        listOf("digital" to "رقمية كبيرة", "analog" to "عقارب (أنالوج)", "compact" to "مدمجة"),
        AppSettings.carClockStyle(context),
    ) { picked ->
        AppSettings.setCarClockStyle(context, picked)
    })
    body.addView(clockCard, LinearLayout.LayoutParams(match, wrap))

    body.addView(sectionTitle("خلفيات الشاشة (تعدد الخلفيات)"))
    val wpCard = cardBox()
    val wpScroll = android.widget.HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
    }
    val wpRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
    val wpCards = mutableListOf<Pair<String, LinearLayout>>()
    fun refreshWallpaperBorders() {
        val activeId = AppSettings.activeWallpaper(context)
        val curAccent = AppSettings.carAccentColor(context)
        wpCards.forEach { (id, box) ->
            val selected = id == activeId
            box.background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(if (selected) Color.parseColor("#243036") else Color.parseColor("#1A1E21"))
                setStroke(dp(if (selected) 2 else 1), if (selected) curAccent else Color.parseColor("#2D3439"))
            }
        }
    }
    AppSettings.listWallpapers(context).forEachIndexed { idx, item ->
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            isClickable = true
            isFocusable = true
            CarMotion.attachPressMotion(this, accent)
            val thumbView = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                val bmp = AppSettings.loadWallpaperBitmap(context, item.id, 320)
                if (bmp != null) {
                    setImageBitmap(bmp)
                } else {
                    setBackgroundColor(AppSettings.carBgColor(context))
                }
            }
            addView(thumbView, LinearLayout.LayoutParams(dp(130), dp(58)))
            addView(TextView(context).apply {
                text = item.label
                setTextColor(Color.WHITE)
                textSize = 11.5f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(dp(130), wrap).apply { topMargin = dp(6) })
            setOnClickListener {
                AppSettings.setActiveWallpaper(context, item.id)
                refreshWallpaperBorders()
                CarHomePresentation.notifyBackgroundChanged()
                onLiveChange()
            }
        }
        wpCards.add(item.id to card)
        wpRow.addView(card, LinearLayout.LayoutParams(wrap, wrap).apply { if (idx > 0) marginStart = dp(10) })
    }
    refreshWallpaperBorders()
    wpScroll.addView(wpRow)
    wpCard.addView(wpScroll)
    body.addView(wpCard, LinearLayout.LayoutParams(match, wrap))

    body.addView(sectionTitle("المساعد الصوتي"))
    val voiceCard = cardBox()
    val wakeSwitch = styleSwitch(Switch(context)).apply {
        text = "الاستدعاء الصوتي (مرحبا جيلي)"
        setTextColor(Color.WHITE)
        textSize = 13.5f
        isChecked = AppSettings.wakeWordEnabled(context)
        setOnCheckedChangeListener { _, checked ->
            AppSettings.setWakeWordEnabled(context, checked)
            VoiceOverlayController.refreshWakeWordState(context)
        }
    }
    voiceCard.addView(wakeSwitch)
    val followUpSwitch = styleSwitch(Switch(context)).apply {
        text = "متابعة الاستماع تلقائياً بعد الرد"
        setTextColor(Color.WHITE)
        textSize = 13.5f
        isChecked = AppSettings.followUpListening(context)
        setOnCheckedChangeListener { _, checked -> AppSettings.setFollowUpListening(context, checked) }
    }
    voiceCard.addView(followUpSwitch)
    fun voiceModeLabel() = "وضع المساعد: " + when (AppSettings.voiceMode(context)) {
        "offline" -> "محلي فقط (دون إنترنت)"
        "api" -> "Gemini API فقط"
        else -> "تلقائي (محلي ↔ API)"
    }
    val voiceModeBtn = Button(context).apply {
        text = voiceModeLabel()
        setTextColor(Color.WHITE)
        background = GradientDrawable().apply {
            cornerRadius = dp(10).toFloat()
            setColor(Color.parseColor("#23282B"))
            setStroke(dp(1), Color.parseColor("#333A3F"))
        }
        setPadding(dp(14), dp(10), dp(14), dp(10))
        textSize = 14f
        setOnClickListener {
            val next = when (AppSettings.voiceMode(context)) { "auto" -> "offline"; "offline" -> "api"; else -> "auto" }
            AppSettings.setVoiceMode(context, next)
            text = voiceModeLabel()
        }
    }
    voiceCard.addView(voiceModeBtn)
    fun micSourceLabel() = "ميكروفون المساعد: " + when (AppSettings.voiceMicSource(context)) {
        "phone" -> "ميكروفون الهاتف"
        "bluetooth" -> "بلوتوث السيارة (حتى لكلمة التنبيه)"
        else -> "تلقائي (بلوتوث السيارة عند توفره)"
    }
    val micSourceBtn = Button(context).apply {
        text = micSourceLabel()
        setTextColor(Color.WHITE)
        background = GradientDrawable().apply {
            cornerRadius = dp(10).toFloat()
            setColor(Color.parseColor("#23282B"))
            setStroke(dp(1), Color.parseColor("#333A3F"))
        }
        setPadding(dp(14), dp(10), dp(14), dp(10))
        textSize = 14f
        setOnClickListener {
            val next = when (AppSettings.voiceMicSource(context)) { "auto" -> "phone"; "phone" -> "bluetooth"; else -> "auto" }
            AppSettings.setVoiceMicSource(context, next)
            text = micSourceLabel()
            // wake-word listening picks the new route on its next cycle
            VoiceOverlayController.refreshWakeWordState(context)
        }
    }
    voiceCard.addView(micSourceBtn)
    addToggle(voiceCard, "إظهار أيقونة المساعد العائمة", "show_voice_dock", true)
    addToggle(voiceCard, "عرض نص الكلام والرد تحت شعار المساعد", "show_voice_text", true)
    body.addView(voiceCard)

    body.addView(sectionTitle("قسم المرئيات والفيديو"))
    val videoCard = cardBox()
    addToggle(videoCard, "YouTube", "tile_youtube", true)
    addToggle(videoCard, "دراما تيفي (Drama Live)", "tile_drama_live", true)
    addToggle(videoCard, "YouTube Kids", "tile_youtube_kids", true)
    body.addView(videoCard, LinearLayout.LayoutParams(match, wrap))

    body.addView(sectionTitle("قسم السمعيات"))
    val audioCard = cardBox()
    addToggle(audioCard, "القرآن الكريم", "tile_quran", true)
    addToggle(audioCard, "الإذاعة (الراديو)", "tile_radio", true)
    body.addView(audioCard, LinearLayout.LayoutParams(match, wrap))

    body.addView(sectionTitle("قسم الأدوات"))
    val toolsCard = cardBox()
    addToggle(toolsCard, "عداد السرعة GPS", "show_speed", true)
    addToggle(toolsCard, "الطقس", "show_weather", false)
    addToggle(toolsCard, "شريط الأدعية", "show_dua", true)
    toolsCard.addView(optionRow(
        listOf("small" to "دعاء صغير", "medium" to "متوسط", "large" to "كبير"),
        AppSettings.duaSize(context),
    ) { picked ->
        AppSettings.setDuaSize(context, picked)
        onLiveChange()
    })
    addToggle(toolsCard, "الساعة والتاريخ", "show_clock", true)
    addToggle(toolsCard, "بطاقة مواقيت الصلاة", "show_prayer", true)
    addToggle(toolsCard, "المشغل الحالي (Now Playing)", "show_now_playing", true)
    addToggle(toolsCard, "شاشة الهاتف (Mirror)", "tile_mirror", true)
    addToggle(toolsCard, "أيقونة مواقيت الصلاة", "tile_prayer", true)
    addToggle(toolsCard, "مساعد Gemini الصوتي", "tile_assistant", true)
    body.addView(toolsCard, LinearLayout.LayoutParams(match, wrap))

    body.addView(sectionTitle("قسم المعلومات"))
    val infoCard = cardBox()
    addToggle(infoCard, "دليل السيارة (GX3 Pro)", "tile_guide", true)
    addToggle(infoCard, "عداد CVT", "tile_cvt", true)
    addToggle(infoCard, "قارئ OBD", "tile_readings", true)
    body.addView(infoCard, LinearLayout.LayoutParams(match, wrap))

    val resetPosBtn = Button(context).apply {
        text = "إعادة ضبط مواقع البطاقات المسحوبة"
        setTextColor(Color.WHITE)
        background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(Color.parseColor("#23282B"))
        }
        setOnClickListener {
            val p = androidx.preference.PreferenceManager.getDefaultSharedPreferences(context)
            val ed = p.edit()
            p.all.keys.filter { it.startsWith("drag_") }.forEach { ed.remove(it) }
            ed.apply()
            onLiveChange()
            text = "تمت إعادة الضبط ✓"
        }
    }
    body.addView(resetPosBtn, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(14); bottomMargin = dp(12) })

    scroll.addView(body)
    root.addView(scroll, LinearLayout.LayoutParams(match, 0, 1f))
    val frame = FrameLayout(context).apply { setBackgroundColor(Color.TRANSPARENT) }
    frame.addView(root, FrameLayout.LayoutParams(match, match))
    addFrameTicker(frame, bg)
    return SettingsCarContent(frame)
}
