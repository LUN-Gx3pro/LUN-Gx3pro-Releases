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
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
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
    settingsPanel = buildSettingsContent(context, tiles = tiles, onLiveChange = { rebuildPreview() }, onClose = animatedClose)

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
    tiles: List<CarHomePresentation.Tile> = emptyList(),
    onLiveChange: () -> Unit = {},
    onClose: () -> Unit,
): SettingsCarContent {
    fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics).toInt()
    val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
    val match = ViewGroup.LayoutParams.MATCH_PARENT

    val bg = AppSettings.carBgColor(context)
    var accent = AppSettings.carAccentColor(context)

    val root = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(Color.parseColor("#F511161D"))
            setStroke(dp(1), Color.parseColor("#2A3340"))
        }
        elevation = dp(2).toFloat()
        setPadding(dp(16), dp(12), dp(16), dp(12))
    }

    val header = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, 0, 0, dp(10))
    }
    val titleTv = TextView(context).apply {
        text = "إعدادات شاشة السيارة"
        setTextColor(Color.WHITE)
        textSize = 16.5f
        setTypeface(null, android.graphics.Typeface.BOLD)
    }
    val closeBtn = Button(context).apply {
        text = "حفظ وعودة"
        setTextColor(Color.BLACK)
        textSize = 13.5f
        isAllCaps = false
        minHeight = dp(38)
        minimumHeight = dp(38)
        background = GradientDrawable().apply {
            cornerRadius = dp(8).toFloat()
            setColor(accent)
        }
        setPadding(dp(18), dp(6), dp(18), dp(6))
        setOnClickListener { onClose() }
    }
    header.addView(titleTv, LinearLayout.LayoutParams(0, wrap, 1f))
    header.addView(closeBtn, LinearLayout.LayoutParams(wrap, wrap))
    root.addView(header, LinearLayout.LayoutParams(match, wrap))

    val scroll = ScrollView(context)
    val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    fun styleSwitch(sw: Switch) = sw.apply {
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        val trackOn = Color.argb(102, Color.red(accent), Color.green(accent), Color.blue(accent))
        thumbTintList = ColorStateList(states, intArrayOf(accent, Color.parseColor("#94A3B8")))
        trackTintList = ColorStateList(states, intArrayOf(trackOn, Color.parseColor("#334155")))
    }

    fun subLabel(txt: String) = TextView(context).apply {
        text = txt
        setTextColor(Color.parseColor("#94A3B8"))
        textSize = 12.5f
        setTypeface(null, android.graphics.Typeface.BOLD)
        setPadding(0, dp(8), 0, dp(4))
    }

    fun addToggle(parent: LinearLayout, labelText: String, key: String, defaultVal: Boolean) {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(4))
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
                } else {
                    onLiveChange()
                }
            }
            minimumHeight = dp(46)
        }
        row.addView(tv, LinearLayout.LayoutParams(0, wrap, 1f))
        row.addView(sw, LinearLayout.LayoutParams(wrap, wrap))
        parent.addView(row)
    }

    fun optionRow(items: List<Pair<String, String>>, current: String, onPick: (String) -> Unit): LinearLayout {
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val buttons = mutableListOf<Pair<String, Button>>()
        items.forEachIndexed { idx, (key, title) ->
            val btn = Button(context).apply {
                text = title
                textSize = 12f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER
                minHeight = dp(40)
                minimumHeight = dp(40)
                setPadding(dp(6), dp(4), dp(6), dp(4))
                isAllCaps = false
            }
            buttons += key to btn
            row.addView(btn, LinearLayout.LayoutParams(0, dp(40), 1f).apply { if (idx > 0) marginStart = dp(6) })
        }
        var selected = current
        fun styleButtons() {
            buttons.forEach { (k, b) ->
                val active = k == selected
                b.setTextColor(if (active) Color.BLACK else Color.parseColor("#E2E8F0"))
                b.setTypeface(null, if (active) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
                b.background = GradientDrawable().apply {
                    cornerRadius = dp(8).toFloat()
                    setColor(if (active) accent else Color.parseColor("#1B212A"))
                    setStroke(dp(1), if (active) accent else Color.parseColor("#2E3846"))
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

    // Collapsible accordion sections with icons and clear visual separation
    data class AccordionEntry(val box: LinearLayout, val content: LinearLayout, val chevron: TextView, val titleTv: TextView)
    val sections = mutableListOf<AccordionEntry>()

    fun addSection(@Suppress("UNUSED_PARAMETER") icon: String, title: String, expandedByDefault: Boolean = false, buildContent: (LinearLayout) -> Unit) {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#171C24"))
                setStroke(dp(1), Color.parseColor("#27303C"))
            }
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(44)
            isClickable = true
            isFocusable = true
        }
        val secTitleTv = TextView(context).apply {
            text = title
            setTextColor(if (expandedByDefault) accent else Color.WHITE)
            textSize = 14f
            setTypeface(null, android.graphics.Typeface.BOLD)
        }
        val chevronTv = TextView(context).apply {
            text = if (expandedByDefault) "▾" else "◂"
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 15f
            setPadding(dp(8), 0, dp(4), 0)
        }
        headerRow.addView(secTitleTv, LinearLayout.LayoutParams(0, wrap, 1f))
        headerRow.addView(chevronTv, LinearLayout.LayoutParams(wrap, wrap))

        val contentBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (expandedByDefault) View.VISIBLE else View.GONE
            setPadding(0, dp(6), 0, dp(4))
        }
        buildContent(contentBox)

        val entry = AccordionEntry(card, contentBox, chevronTv, secTitleTv)
        sections += entry

        headerRow.setOnClickListener {
            val willOpen = contentBox.visibility != View.VISIBLE
            sections.forEach { sec ->
                val open = (sec === entry) && willOpen
                sec.content.visibility = if (open) View.VISIBLE else View.GONE
                sec.chevron.text = if (open) "▾" else "◂"
                sec.titleTv.setTextColor(if (open) accent else Color.WHITE)
            }
        }

        card.addView(headerRow, LinearLayout.LayoutParams(match, wrap))
        card.addView(contentBox, LinearLayout.LayoutParams(match, wrap))
        body.addView(card, LinearLayout.LayoutParams(match, wrap).apply { bottomMargin = dp(10) })
    }

    // Shared color dot / close button updater
    lateinit var colorDotRef: View

    // 1. Appearance & Colors
    addSection("", "المظهر والألوان", expandedByDefault = true) { sec ->
        sec.addView(subLabel("ثيم الخلفية"))
        sec.addView(optionRow(
            listOf("amoled" to "AMOLED", "midnight" to "أزرق ليلي", "crimson" to "أحمر رياضي", "gold" to "ذهبي"),
            AppSettings.carTheme(context),
        ) { picked ->
            AppSettings.setCarTheme(context, picked)
            AppSettings.setCarAccentHue(context, -1)
            onLiveChange()
            accent = AppSettings.carAccentColor(context)
            (colorDotRef.background as? GradientDrawable)?.setColor(accent)
            (closeBtn.background as? GradientDrawable)?.setColor(accent)
        })

        sec.addView(subLabel("لون الأيقونات والعناصر (اسحب الشريط)"))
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
        colorDotRef = colorDot
        val colorLabel = TextView(context).apply {
            text = if (AppSettings.carAccentHue(context) >= 0) "لون مخصص" else "لون الثيم الافتراضي"
            setTextColor(Color.WHITE)
            textSize = 14f
            setPadding(dp(12), 0, dp(12), 0)
        }
        val resetColorBtn = Button(context).apply {
            text = "الافتراضي"
            textSize = 12f
            isAllCaps = false
            minHeight = dp(34)
            minimumHeight = dp(34)
            setTextColor(Color.parseColor("#E2E8F0"))
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(Color.parseColor("#1B212A"))
                setStroke(dp(1), Color.parseColor("#2E3846"))
            }
            setPadding(dp(12), dp(4), dp(12), dp(4))
        }
        previewRow.addView(colorDot, LinearLayout.LayoutParams(dp(26), dp(26)))
        previewRow.addView(colorLabel, LinearLayout.LayoutParams(0, wrap, 1f))
        previewRow.addView(resetColorBtn, LinearLayout.LayoutParams(wrap, wrap))
        sec.addView(previewRow)

        val rainbow = intArrayOf(
            Color.RED, Color.YELLOW, Color.GREEN, Color.CYAN, Color.BLUE, Color.MAGENTA, Color.RED
        )
        val hueBar = SeekBar(context).apply {
            max = 360
            progress = AppSettings.carAccentHue(context).let { if (it in 0..360) it else 155 }
            progressDrawable = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, rainbow).apply {
                cornerRadius = dp(10).toFloat()
            }
            setPadding(dp(8), dp(14), dp(8), dp(6))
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
                override fun onStopTrackingTouch(sb: SeekBar?) { onLiveChange() }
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
        sec.addView(hueBar, LinearLayout.LayoutParams(match, dp(40)).apply { topMargin = dp(6) })
    }

    // 2. Icons, Dropdown Theme Selector (+ delete custom pack), Size Slider, Shape & Clock
    addSection("", "الأيقونات والشكل والحجم") { sec ->
        sec.addView(subLabel("ثيم الأيقونات"))
        val iconThemeOptions = mutableListOf<Pair<String, String>>()
        val labels = mutableListOf<String>()
        fun reloadThemeOptions() {
            iconThemeOptions.clear()
            iconThemeOptions += "classic" to "كلاسيكي"
            iconThemeOptions += "feminine" to "طابع نسائي"
            iconThemeOptions += "sporty" to "رياضي شبابي"
            ThemePackManager.listCustomPacks(context).forEach { pack ->
                iconThemeOptions += "pack:${pack.id}" to pack.name
            }
            labels.clear()
            labels += iconThemeOptions.map { it.second }
        }
        reloadThemeOptions()

        val adapter = object : ArrayAdapter<String>(context, android.R.layout.simple_spinner_item, labels) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                return (super.getView(position, convertView, parent) as TextView).apply {
                    setTextColor(Color.WHITE)
                    setBackgroundColor(Color.TRANSPARENT)
                    textSize = 13.5f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                }
            }

            override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
                return (super.getDropDownView(position, convertView, parent) as TextView).apply {
                    setTextColor(Color.WHITE)
                    setBackgroundColor(Color.parseColor("#141A22"))
                    textSize = 13.5f
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                }
            }
        }

        val themeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val deletePackBtn = Button(context).apply {
            text = "حذف الحزمة"
            textSize = 12f
            isAllCaps = false
            minHeight = dp(42)
            minimumHeight = dp(42)
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(Color.parseColor("#991B1B"))
                setStroke(dp(1), Color.parseColor("#DC2626"))
            }
            setPadding(dp(12), dp(4), dp(12), dp(4))
            visibility = if (ThemePackManager.isCustomTheme(AppSettings.iconTheme(context))) View.VISIBLE else View.GONE
        }

        val currentThemeKey = AppSettings.iconTheme(context)
        val initialIdx = iconThemeOptions.indexOfFirst { it.first == currentThemeKey }.coerceAtLeast(0)
        var spinnerReady = false
        val themeSpinner = Spinner(context).apply {
            this.adapter = adapter
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(Color.parseColor("#1B212A"))
                setStroke(dp(1), Color.parseColor("#2E3846"))
            }
            setPopupBackgroundDrawable(GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(Color.parseColor("#141A22"))
                setStroke(dp(1), Color.parseColor("#334155"))
            })
            setSelection(initialIdx, false)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                    if (!spinnerReady) return
                    val picked = iconThemeOptions.getOrNull(pos)?.first ?: return
                    deletePackBtn.visibility = if (ThemePackManager.isCustomTheme(picked)) View.VISIBLE else View.GONE
                    if (AppSettings.iconTheme(context) != picked) {
                        AppSettings.setIconTheme(context, picked)
                        onLiveChange()
                    }
                }
                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
            post { spinnerReady = true }
        }

        deletePackBtn.setOnClickListener {
            val active = AppSettings.iconTheme(context)
            if (ThemePackManager.isCustomTheme(active) && ThemePackManager.deletePack(context, active)) {
                reloadThemeOptions()
                adapter.notifyDataSetChanged()
                spinnerReady = false
                themeSpinner.setSelection(0, false)
                themeSpinner.post { spinnerReady = true }
                deletePackBtn.visibility = View.GONE
                onLiveChange()
                Toast.makeText(context, "تم حذف الحزمة", Toast.LENGTH_SHORT).show()
            }
        }

        themeRow.addView(themeSpinner, LinearLayout.LayoutParams(0, dp(42), 1f))
        themeRow.addView(deletePackBtn, LinearLayout.LayoutParams(wrap, dp(42)).apply { marginStart = dp(8) })
        sec.addView(themeRow, LinearLayout.LayoutParams(match, wrap))


        // Icon size slider
        val curScale = AppSettings.iconScale(context)
        val iconSizeHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val iconSizeLabel = TextView(context).apply {
            text = "حجم الأيقونات: $curScale%"
            setTextColor(Color.WHITE)
            textSize = 13.5f
        }
        val resetIconSizeBtn = Button(context).apply {
            text = "100%"
            setTextColor(Color.parseColor("#E2E8F0"))
            textSize = 12f
            minHeight = dp(32)
            minimumHeight = dp(32)
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(Color.parseColor("#1B212A"))
                setStroke(dp(1), Color.parseColor("#2E3846"))
            }
            setPadding(dp(10), dp(2), dp(10), dp(2))
        }
        iconSizeHeader.addView(iconSizeLabel, LinearLayout.LayoutParams(0, wrap, 1f))
        iconSizeHeader.addView(resetIconSizeBtn, LinearLayout.LayoutParams(wrap, wrap))
        sec.addView(iconSizeHeader, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(10) })

        val iconSizeBar = SeekBar(context).apply {
            max = 60 // 75%..135%
            progress = (curScale - 75).coerceIn(0, 60)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val pct = 75 + p
                    AppSettings.setIconScale(context, pct)
                    iconSizeLabel.text = "حجم الأيقونات: $pct%"
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) { onLiveChange() }
            })
        }
        resetIconSizeBtn.setOnClickListener {
            AppSettings.setIconScale(context, 100)
            iconSizeBar.progress = 25
            iconSizeLabel.text = "حجم الأيقونات: 100%"
            onLiveChange()
        }
        sec.addView(iconSizeBar, LinearLayout.LayoutParams(match, dp(36)))

        sec.addView(subLabel("شكل الأيقونات"))
        sec.addView(optionRow(
            listOf(
                "frameless" to "بدون إطار",
                "circle" to "دائري",
                "squircle" to "مربع ناعم",
                "hex" to "سداسي",
            ),
            AppSettings.iconShape(context),
        ) { picked ->
            AppSettings.setIconShape(context, picked)
            onLiveChange()
        })

        sec.addView(subLabel("شكل الساعة"))
        sec.addView(optionRow(
            listOf("digital" to "رقمية كبيرة", "analog" to "عقارب", "compact" to "مدمجة"),
            AppSettings.carClockStyle(context),
        ) { picked ->
            AppSettings.setCarClockStyle(context, picked)
            onLiveChange()
        })
    }

    // 3. Wallpapers (with long-press trash delete for custom wallpapers)
    addSection("", "خلفيات الشاشة") { sec ->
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

        fun rebuildWallpapers() {
            wpRow.removeAllViews()
            wpCards.clear()
            AppSettings.listWallpapers(context).forEachIndexed { idx, item ->
                val thumbBox = FrameLayout(context)
                val thumbView = ImageView(context).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    val bmp = AppSettings.loadWallpaperBitmap(context, item.id, 320)
                    if (bmp != null) {
                        setImageBitmap(bmp)
                    } else {
                        setBackgroundColor(AppSettings.carBgColor(context))
                    }
                }
                thumbBox.addView(thumbView, FrameLayout.LayoutParams(dp(130), dp(58)))

                val trashBtn = TextView(context).apply {
                    text = "✕"
                    textSize = 14f
                    gravity = Gravity.CENTER
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.parseColor("#DC2626"))
                        setStroke(dp(1), Color.WHITE)
                    }
                    visibility = View.GONE
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        AppSettings.deleteCustomWallpaper(context, item.id)
                        rebuildWallpapers()
                        CarHomePresentation.notifyBackgroundChanged()
                        onLiveChange()
                    }
                }
                val trashLp = FrameLayout.LayoutParams(dp(30), dp(30)).apply {
                    gravity = Gravity.TOP or Gravity.END
                    topMargin = dp(4)
                    marginEnd = dp(4)
                }
                thumbBox.addView(trashBtn, trashLp)

                val card = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                    isClickable = true
                    isFocusable = true
                    isLongClickable = true
                    // subtle feedback without bounce
                    addView(thumbBox, LinearLayout.LayoutParams(dp(130), dp(58)))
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
                    setOnLongClickListener {
                        if (item.isBuiltIn) {
                            Toast.makeText(context, "لا يمكن حذف الخلفيات الأساسية", Toast.LENGTH_SHORT).show()
                        } else {
                            trashBtn.visibility = if (trashBtn.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                        }
                        true
                    }
                }
                wpCards.add(item.id to card)
                wpRow.addView(card, LinearLayout.LayoutParams(wrap, wrap).apply { if (idx > 0) marginStart = dp(10) })
            }
            refreshWallpaperBorders()
        }
        rebuildWallpapers()
        wpScroll.addView(wpRow)
        sec.addView(wpScroll)
    }

    // 4. Du'a (Frameless + Font Size Slider + Color Picker)
    addSection("", "الدعاء والمظهر النصي") { sec ->
        addToggle(sec, "إظهار شريط الأدعية (بدون إطار)", "show_dua", true)

        val curSp = AppSettings.duaFontSizeSp(context)
        val duaSizeLabel = TextView(context).apply {
            text = "حجم خط الدعاء: ${curSp}sp"
            setTextColor(Color.WHITE)
            textSize = 13.5f
        }
        sec.addView(duaSizeLabel, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(6) })

        val duaSizeBar = SeekBar(context).apply {
            max = 18 // 12..30 sp
            progress = (curSp - 12).coerceIn(0, 18)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val sp = 12 + p
                    AppSettings.setDuaFontSizeSp(context, sp)
                    duaSizeLabel.text = "حجم خط الدعاء: ${sp}sp"
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) { onLiveChange() }
            })
        }
        sec.addView(duaSizeBar, LinearLayout.LayoutParams(match, dp(36)))

        sec.addView(subLabel("لون نص الدعاء (حسب الخلفية)"))
        sec.addView(optionRow(
            listOf(
                "auto" to "تلقائي",
                "white" to "أبيض",
                "black" to "أسود",
                "gold" to "ذهبي",
                "mint" to "نعناعي",
                "sky" to "سماوي",
            ),
            AppSettings.duaTextColor(context),
        ) { picked ->
            AppSettings.setDuaTextColor(context, picked)
            onLiveChange()
        })
    }

    // 5. Ambient Lights
    addSection("", "أضواء الأومبيانس (Ambient)") { sec ->
        addToggle(sec, "تفعيل إضاءة الأومبيانس (Ambient)", "ambient_edge_enabled", true)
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
            textSize = 13.5f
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
        sec.addView(ambientModeBtn, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(6) })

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
            textSize = 13.5f
            setOnClickListener {
                val next = (AppSettings.ambientSpread(context) % 3) + 1
                AppSettings.setAmbientSpread(context, next)
                onLiveChange()
                text = ambientSpreadLabel()
            }
        }
        sec.addView(ambientSpreadBtn, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(8) })
    }

    // 6. Voice Assistant
    addSection("", "المساعد الصوتي") { sec ->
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
        sec.addView(wakeSwitch)
        val followUpSwitch = styleSwitch(Switch(context)).apply {
            text = "متابعة الاستماع تلقائياً بعد الرد"
            setTextColor(Color.WHITE)
            textSize = 13.5f
            isChecked = AppSettings.followUpListening(context)
            setOnCheckedChangeListener { _, checked -> AppSettings.setFollowUpListening(context, checked) }
        }
        sec.addView(followUpSwitch)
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
            textSize = 13.5f
            setOnClickListener {
                val next = when (AppSettings.voiceMode(context)) { "auto" -> "offline"; "offline" -> "api"; else -> "auto" }
                AppSettings.setVoiceMode(context, next)
                text = voiceModeLabel()
            }
        }
        sec.addView(voiceModeBtn, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(6) })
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
            textSize = 13.5f
            setOnClickListener {
                val next = when (AppSettings.voiceMicSource(context)) { "auto" -> "phone"; "phone" -> "bluetooth"; else -> "auto" }
                AppSettings.setVoiceMicSource(context, next)
                text = micSourceLabel()
                VoiceOverlayController.refreshWakeWordState(context)
            }
        }
        sec.addView(micSourceBtn, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(8) })
        addToggle(sec, "إظهار أيقونة المساعد العائمة", "show_voice_dock", true)
        addToggle(sec, "عرض نص الكلام والرد تحت شعار المساعد", "show_voice_text", true)
    }

    // 7. Show/Hide Apps & Widgets (Quran is permanently visible and excluded from hiding)
    addSection("", "التطبيقات والأدوات (إظهار / إخفاء)") { sec ->
        sec.addView(subLabel("المرئيات والفيديو"))
        addToggle(sec, "YouTube", "tile_youtube", true)
        addToggle(sec, "دراما تيفي (Drama Live)", "tile_drama_live", true)
        addToggle(sec, "YouTube Music", "tile_youtube_music", true)

        sec.addView(subLabel("السمعيات"))
        addToggle(sec, "الإذاعة (الراديو)", "tile_radio", true)

        sec.addView(subLabel("الأدوات"))
        addToggle(sec, "عداد السرعة GPS", "show_speed", true)
        addToggle(sec, "الطقس", "show_weather", false)
        addToggle(sec, "الساعة والتاريخ", "show_clock", true)
        addToggle(sec, "بطاقة مواقيت الصلاة", "show_prayer", true)
        addToggle(sec, "المشغل الحالي (Now Playing)", "show_now_playing", true)
        addToggle(sec, "شاشة الهاتف (Mirror)", "tile_mirror", true)
        addToggle(sec, "أيقونة مواقيت الصلاة", "tile_prayer", true)
        addToggle(sec, "مساعد Gemini الصوتي", "tile_assistant", true)

        sec.addView(subLabel("المعلومات"))
        addToggle(sec, "دليل السيارة (GX3 Pro)", "tile_guide", true)
        addToggle(sec, "عداد CVT", "tile_cvt", true)
        addToggle(sec, "قارئ OBD", "tile_readings", true)
        addToggle(sec, "ضغط الإطارات TPMS", "tile_tpms", true)

        val orderable = tiles.filter { it.key.isNotEmpty() }
        if (orderable.isNotEmpty()) {
            sec.addView(subLabel("ترتيب الأيقونات في الشريط الرئيسي"))
            val orderBox = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            fun rebuildOrderList() {
                orderBox.removeAllViews()
                val sorted = AppSettings.sortTiles(context, orderable)
                sorted.forEachIndexed { idx, tile ->
                    val r = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(10), dp(6), dp(10), dp(6))
                        background = GradientDrawable().apply {
                            cornerRadius = dp(8).toFloat()
                            setColor(Color.parseColor("#181F29"))
                            setStroke(dp(1), Color.parseColor("#2A3442"))
                        }
                    }
                    r.addView(TextView(context).apply {
                        text = tile.label
                        setTextColor(Color.WHITE)
                        textSize = 13f
                    }, LinearLayout.LayoutParams(0, wrap, 1f))
                    fun moveBtn(sym: String, enabled: Boolean, delta: Int) = TextView(context).apply {
                        text = sym
                        setTextColor(if (enabled) Color.WHITE else Color.parseColor("#475569"))
                        textSize = 12f
                        gravity = Gravity.CENTER
                        background = GradientDrawable().apply {
                            cornerRadius = dp(6).toFloat()
                            setColor(Color.parseColor("#232C3A"))
                        }
                        isEnabled = enabled
                        isClickable = enabled
                        if (enabled) {
                            setOnClickListener {
                                val keys = sorted.map { it.key }.toMutableList()
                                val swap = idx + delta
                                if (swap in keys.indices) {
                                    val tmp = keys[idx]
                                    keys[idx] = keys[swap]
                                    keys[swap] = tmp
                                    AppSettings.setTileOrder(context, keys)
                                    rebuildOrderList()
                                    onLiveChange()
                                }
                            }
                        }
                    }
                    r.addView(moveBtn("▲", idx > 0, -1), LinearLayout.LayoutParams(dp(34), dp(30)).apply { marginEnd = dp(6) })
                    r.addView(moveBtn("▼", idx < sorted.lastIndex, 1), LinearLayout.LayoutParams(dp(34), dp(30)))
                    orderBox.addView(r, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(6) })
                }
            }
            rebuildOrderList()
            sec.addView(orderBox, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(4) })
        }
    }

    val resetPosBtn = Button(context).apply {
        text = "إعادة ضبط مواقع البطاقات المسحوبة"
        textSize = 13f
        isAllCaps = false
        minHeight = dp(40)
        minimumHeight = dp(40)
        setTextColor(Color.parseColor("#E2E8F0"))
        background = GradientDrawable().apply {
            cornerRadius = dp(8).toFloat()
            setColor(Color.parseColor("#1B212A"))
            setStroke(dp(1), Color.parseColor("#2E3846"))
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
    body.addView(resetPosBtn, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(4); bottomMargin = dp(12) })

    scroll.addView(body)
    root.addView(scroll, LinearLayout.LayoutParams(match, 0, 1f))
    val frame = FrameLayout(context).apply { setBackgroundColor(Color.TRANSPARENT) }
    frame.addView(root, FrameLayout.LayoutParams(match, match))
    addFrameTicker(frame, bg)
    return SettingsCarContent(frame)
}
