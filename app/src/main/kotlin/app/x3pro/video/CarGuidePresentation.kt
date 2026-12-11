package app.x3pro.video

import android.app.Presentation
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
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
import android.widget.TextView
import app.x3pro.R
import app.x3pro.i18n.AppFonts
import app.x3pro.i18n.AppLanguage
import app.x3pro.settings.AppSettings
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

class CarGuidePresentation(
    outerContext: Context,
    display: Display,
    private val onExit: () -> Unit,
) : Presentation(outerContext, display) {
    private var content: GuideContent? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val built = buildGuideContent(context, onExit)
        content = built
        setContentView(AppLanguage.directed(built.root, context))
    }

    override fun onStop() {
        content?.destroy()
        content = null
        super.onStop()
    }
}

class GuideContent(
    val root: View,
    private val onDestroy: () -> Unit = {},
) {
    fun destroy() = onDestroy()
}

private data class GuideItem(
    val title: String,
    val badge: String,
    val badgeColor: Int,
    val body: String,
    val iconRes: Int? = null,
)

fun buildGuideContent(context: Context, onExit: () -> Unit): GuideContent {
    val uiCtx = AppLanguage.uiContext(context)
    fun dp(v: Int) = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), uiCtx.resources.displayMetrics
    ).toInt()
    val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
    val match = ViewGroup.LayoutParams.MATCH_PARENT

    val accent = AppSettings.carAccentColor(uiCtx)
    val bgColor = Color.parseColor("#0E0E10")
    val cardColor = Color.parseColor("#18181B")
    val subColor = Color.parseColor("#23252C")
    val txtHi = Color.parseColor("#F4F6F9")
    val txtLo = Color.parseColor("#A4ACB9")

    val red = Color.parseColor("#EF4444")
    val amber = Color.parseColor("#F59E0B")
    val green = Color.parseColor("#10B981")
    val blue = Color.parseColor("#38BDF8")

    fun cardBg(color: Int, radiusDp: Int) = GradientDrawable().apply {
        cornerRadius = dp(radiusDp).toFloat()
        setColor(color)
    }

    val lightsItems = listOf(
        GuideItem("ضغط الزيت (إبريق الزيت)", "أحمر • توقف فوراً", red, "انخفاض ضغط أو مستوى زيت المحرك. أطفئ المحرك فوراً وتحقق من مستوى الزيت لتفادي تلف المحرك.", R.drawable.ic_warn_oil),
        GuideItem("حرارة المحرك (ميزان الحرارة)", "أحمر • توقف فوراً", red, "ارتفاع حرارة سائل التبريد. توقف في مكان آمن ولا تفتح غطاء القربة والمحرك ساخن.", R.drawable.ic_warn_temp),
        GuideItem("البطارية والشحن", "أحمر • فحص عاجل", red, "خلل في شحن الدينامو أو ضعف البطارية أو ارتخاء الأقطاب/السير.", R.drawable.ic_warn_battery),
        GuideItem("الفرامل (! / P)", "أحمر • أمان", red, "فرامل اليد مرفوعة، أو نقص في مستوى زيت الفرامل إذا بقي الضوء مضاءً أثناء السير.", R.drawable.ic_warn_brake),
        GuideItem("الوسائد الهوائية (Airbag)", "أحمر • أمان", red, "خلل في منظومة الأمان والحساسات؛ يجب فحصها بجهاز التشخيص.", R.drawable.ic_warn_airbag),
        GuideItem("لمبة المحرك (Check Engine)", "أصفر • فحص قريب", amber, "خلل في الحساسات أو الاحتراق أو جودة الوقود أو غطاء التانكي؛ إذا كانت ترمش خفف السرعة فوراً.", R.drawable.ic_warn_engine),
        GuideItem("مانع انغلاق الفرامل (ABS)", "أصفر • تنبيه", amber, "النظام معطّل لكن الفرامل العادية تعمل؛ قد بأمان وتجنب الكبح المفاجئ حتى الفحص.", R.drawable.ic_warn_abs),
        GuideItem("ضغط الإطارات (TPMS)", "أصفر • تنبيه", amber, "نقص هواء في أحد الإطارات أو خلل في الحساس؛ راجع ضغط الإطارات الأربعة وهي باردة.", R.drawable.ic_warn_tpms),
        GuideItem("الثبات الإلكتروني (ESP / ESC)", "أصفر • تنبيه", amber, "يومض عند الانزلاق؛ إذا بقي مضاءً باستمرار فهناك خلل في حساس التوجيه أو نظام الثبات.", R.drawable.ic_warn_esp),
        GuideItem("الأضواء ومثبت السرعة", "أخضر / أزرق", green, "تؤكد تفعيل الوظيفة بشكل طبيعي فقط ولا تدل على أي عطل.", R.drawable.ic_warn_lights),
    )

    val oilItems = listOf(
        GuideItem("زيت المحرك (1.5L DVVT)", "5W-30 تخليقي", blue, "الدرجة الموصى بها: 5W-30 تخليقي بالكامل بمعيار API SP / SN+ وILSAC GF-6، بمقدار تقريبي 4 لترات مع الفلتر."),
        GuideItem("موعد تغيير الزيت والفلتر", "7,500–10,000 كم", green, "كل 7,500 إلى 10,000 كم (أو 6 أشهر) للزيت التخليقي الكامل، وتُقلّص إلى 5,000–7,000 كم في الزحام والحر الشديد."),
        GuideItem("فلتر الهواء والمكيف (CN95)", "15,000–20,000 كم", blue, "فحص وتنظيف عند كل صيانة وتغيير كل 15,000–20,000 كم (أو أبكر في المناطق المغبرة)."),
        GuideItem("شمعات الاحتراق (البواجي)", "30,000–40,000 كم", amber, "فحص وتبديل كل 30,000–40,000 كم حسب النوعية وجودة الوقود."),
        GuideItem("زيت القير (CVT / يدوي)", "40,000–60,000 كم", amber, "استخدام زيت CVT المعتمد حصراً لناقل CVT (يُمنع خلطه بزيت ATF العادي)."),
        GuideItem("سائل التبريد وزيت الفرامل", "40,000–50,000 كم", blue, "فحص المستوى أسبوعياً وتجديدهما كل 40,000–50,000 كم أو سنتين مع مراجعة كتيّب السيارة."),
    )

    val faultsItems = listOf(
        GuideItem("صعوبة التشغيل أو تأخر السلف", "فحص أولي", amber, "افحص أقطاب البطارية وجهدها (الطبيعي قبل التشغيل 12.4–12.7V وبعده 13.8–14.4V)، ثم جودة الوقود والفيوزات."),
        GuideItem("ضعف السحب أو تقطيع المحرك", "فحص أولي", amber, "تحقق من نظافة فلتر الهواء، حالة البواجي، وفلتر الوقود، وتجنب التزود من محطات مشكوك في نظافتها."),
        GuideItem("ارتفاع حرارة المحرك", "عاجل", red, "راقب عمل مروحة التبريد، مستوى سائل التبريد في القربة (وهي باردة)، أو وجود تسريب في الأنابيب والردياتير."),
        GuideItem("اهتزاز عند الكبح أو في المقود", "فحص أولي", blue, "عند الكبح يعني غالباً تآكل الفحمات/الأقراص؛ وعند 80–110 كم/س يعني حاجة الإطارات للترصيص أو ضبط الزوايا."),
        GuideItem("ضعف تبريد المكيف", "فحص أولي", blue, "افحص فلتر المكيف، نظافة مكثف المكيف الأمامي من الأتربة، ثم ضغط غاز التبريد."),
    )

    val tipsItems = listOf(
        GuideItem("التسخين الصباحي الصحيح", "30–60 ثانية", green, "يكفي الانتظار 30 إلى 60 ثانية حتى تستقر دورات المحرك (RPM) ثم السير بهدوء أول دقيقتين دون ضغط عالٍ."),
        GuideItem("حماية ناقل الحركة CVT", "قيادة سليمة", blue, "لا تنقل بين R وD إلا بعد توقف السيارة تماماً، وتجنب التسارع المفاجئ القاسي عند الانطلاق من الصفر."),
        GuideItem("التوقف في الازدحام", "تقليل الحرارة", blue, "عند الوقوف الطويل استخدم N مع الفرامل أو P لتخفيف الحمل والحرارة على الناقل."),
        GuideItem("الوقود والبطارية", "وقاية", green, "لا تنتظر وصول الوقود لآخر قطرة لحماية مضخة البنزين، وافصل الملحقات الكهربائية الإضافية عند إطفاء المحرك."),
    )

    val categories = listOf(
        "مؤشرات الأضواء" to lightsItems,
        "الزيت والصيانة" to oilItems,
        "الأعطال وحلولها" to faultsItems,
        "نصائح القيادة" to tipsItems,
    )

    val root = LinearLayout(uiCtx).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(bgColor)
        setPadding(dp(18), dp(14), dp(18), dp(14))
    }

    val header = LinearLayout(uiCtx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val titleTv = TextView(uiCtx).apply {
        text = "دليل السيارة — Geely GX3 Pro / Livan X3 Pro"
        setTextColor(txtHi)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        typeface = AppFonts.bold(uiCtx)
    }
    val backBtn = Button(uiCtx).apply {
        text = "رجوع"
        setTextColor(txtHi)
        textSize = 13f
        background = cardBg(subColor, 10)
        setPadding(dp(16), dp(8), dp(16), dp(8))
        setOnClickListener { onExit() }
    }
    header.addView(titleTv, LinearLayout.LayoutParams(0, wrap, 1f))
    header.addView(backBtn, LinearLayout.LayoutParams(wrap, wrap))
    root.addView(header, LinearLayout.LayoutParams(match, wrap).apply { bottomMargin = dp(10) })

    val tabsRow = LinearLayout(uiCtx).apply { orientation = LinearLayout.HORIZONTAL }
    val scroll = ScrollView(uiCtx)
    val listContainer = LinearLayout(uiCtx).apply { orientation = LinearLayout.VERTICAL }
    scroll.addView(listContainer, FrameLayout.LayoutParams(match, wrap))

    var selectedTab = 0
    val tabViews = ArrayList<TextView>()

    fun buildVidangeTrackerCard(): LinearLayout {
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        fun smallBtn(labelTxt: String, bg: Int = subColor, fg: Int = txtHi, onTap: () -> Unit) = TextView(uiCtx).apply {
            text = labelTxt
            setTextColor(fg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = AppFonts.bold(uiCtx)
            gravity = Gravity.CENTER
            background = cardBg(bg, 10)
            setPadding(dp(12), dp(7), dp(12), dp(7))
            isClickable = true
            isFocusable = true
            setOnClickListener { onTap() }
        }

        val card = LinearLayout(uiCtx).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg(cardColor, 14)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        val title = TextView(uiCtx).apply {
            text = "متابعة آخر فيدونج (تغيير الزيت)"
            setTextColor(accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = AppFonts.bold(uiCtx)
        }
        val infoTv = TextView(uiCtx).apply {
            setTextColor(txtHi)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = AppFonts.regular(uiCtx)
        }
        val nextTv = TextView(uiCtx).apply {
            setTextColor(green)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = AppFonts.bold(uiCtx)
        }

        fun refreshText() {
            val d = AppSettings.lastVidangeDate(uiCtx).ifBlank { "غير مسجل" }
            val km = AppSettings.lastVidangeKm(uiCtx)
            val interval = AppSettings.vidangeIntervalKm(uiCtx)
            infoTv.text = "تاريخ آخر فيدونج: $d   •   العداد: $km كم   •   الدورة: $interval كم"
            nextTv.text = if (km > 0) "موعد الفيدونج القادم عند: ${km + interval} كم" else "حدّد الكيلومتراج لحساب الفيدونج القادم تلقائياً"
        }
        refreshText()

        fun shiftDays(delta: Int) {
            val cal = Calendar.getInstance()
            val cur = AppSettings.lastVidangeDate(uiCtx)
            if (cur.isNotBlank()) runCatching { fmt.parse(cur)?.let { cal.time = it } }
            cal.add(Calendar.DAY_OF_MONTH, delta)
            AppSettings.setLastVidangeDate(uiCtx, fmt.format(cal.time))
            refreshText()
        }

        val dateRow = LinearLayout(uiCtx).apply { orientation = LinearLayout.HORIZONTAL }
        dateRow.addView(smallBtn("تعيين تاريخ اليوم", accent, Color.BLACK) {
            AppSettings.setLastVidangeDate(uiCtx, fmt.format(Calendar.getInstance().time))
            refreshText()
        }, LinearLayout.LayoutParams(wrap, wrap).apply { setMarginEnd(dp(8)) })
        dateRow.addView(smallBtn("-1 يوم") { shiftDays(-1) }, LinearLayout.LayoutParams(wrap, wrap).apply { setMarginEnd(dp(6)) })
        dateRow.addView(smallBtn("+1 يوم") { shiftDays(1) }, LinearLayout.LayoutParams(wrap, wrap))

        val kmRow = LinearLayout(uiCtx).apply { orientation = LinearLayout.HORIZONTAL }
        fun addKmStep(labelTxt: String, delta: Int) {
            kmRow.addView(smallBtn(labelTxt) {
                AppSettings.setLastVidangeKm(uiCtx, AppSettings.lastVidangeKm(uiCtx) + delta)
                refreshText()
            }, LinearLayout.LayoutParams(wrap, wrap).apply { setMarginEnd(dp(6)) })
        }
        addKmStep("-1000 كم", -1000)
        addKmStep("-100", -100)
        addKmStep("+100", 100)
        addKmStep("+1000 كم", 1000)
        kmRow.addView(smallBtn("دورة: ${AppSettings.vidangeIntervalKm(uiCtx)} كم", subColor, accent) {
            val nextInt = when (AppSettings.vidangeIntervalKm(uiCtx)) {
                5000 -> 7500
                7500 -> 10000
                else -> 5000
            }
            AppSettings.setVidangeIntervalKm(uiCtx, nextInt)
            refreshText()
        })

        card.addView(title, LinearLayout.LayoutParams(match, wrap))
        card.addView(infoTv, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(6) })
        card.addView(nextTv, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(3) })
        card.addView(dateRow, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(10) })
        card.addView(kmRow, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(8) })
        return card
    }

    fun renderItems() {
        listContainer.removeAllViews()
        if (selectedTab == 1) {
            listContainer.addView(buildVidangeTrackerCard(), LinearLayout.LayoutParams(match, wrap).apply { bottomMargin = dp(10) })
        }
        val items = categories[selectedTab].second
        items.forEach { item ->
            val card = LinearLayout(uiCtx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = cardBg(cardColor, 14)
                setPadding(dp(14), dp(11), dp(14), dp(11))
            }
            if (item.iconRes != null) {
                val iconBox = FrameLayout(uiCtx).apply {
                    background = cardBg(subColor, 999)
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                }
                iconBox.addView(ImageView(uiCtx).apply {
                    setImageResource(item.iconRes)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                }, FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER))
                card.addView(iconBox, LinearLayout.LayoutParams(dp(50), dp(50)).apply { setMarginEnd(dp(12)) })
            }
            val textCol = LinearLayout(uiCtx).apply { orientation = LinearLayout.VERTICAL }
            val rowTop = LinearLayout(uiCtx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val itemTitle = TextView(uiCtx).apply {
                text = item.title
                setTextColor(txtHi)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                typeface = AppFonts.bold(uiCtx)
            }
            val badgeTv = TextView(uiCtx).apply {
                text = item.badge
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = AppFonts.bold(uiCtx)
                background = cardBg(item.badgeColor, 999)
                setPadding(dp(10), dp(4), dp(10), dp(4))
            }
            rowTop.addView(itemTitle, LinearLayout.LayoutParams(0, wrap, 1f))
            rowTop.addView(badgeTv, LinearLayout.LayoutParams(wrap, wrap))
            textCol.addView(rowTop, LinearLayout.LayoutParams(match, wrap))

            val bodyTv = TextView(uiCtx).apply {
                text = item.body
                setTextColor(txtLo)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = AppFonts.regular(uiCtx)
            }
            textCol.addView(bodyTv, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(5) })

            card.addView(textCol, LinearLayout.LayoutParams(0, wrap, 1f))
            listContainer.addView(card, LinearLayout.LayoutParams(match, wrap).apply { bottomMargin = dp(8) })
        }
        scroll.scrollTo(0, 0)
    }

    fun selectTab(idx: Int) {
        selectedTab = idx
        tabViews.forEachIndexed { i, tv ->
            val active = i == idx
            tv.setTextColor(if (active) Color.WHITE else txtLo)
            tv.background = cardBg(if (active) accent else subColor, 10)
        }
        renderItems()
    }

    categories.forEachIndexed { idx, (labelText, _) ->
        val tv = TextView(uiCtx).apply {
            text = labelText
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = AppFonts.bold(uiCtx)
            setPadding(dp(10), dp(9), dp(10), dp(9))
            isClickable = true
            isFocusable = true
            setOnClickListener { selectTab(idx) }
        }
        tabViews.add(tv)
        val lp = LinearLayout.LayoutParams(0, wrap, 1f)
        if (idx < categories.lastIndex) lp.setMarginEnd(dp(8))
        tabsRow.addView(tv, lp)
    }

    root.addView(tabsRow, LinearLayout.LayoutParams(match, wrap).apply { bottomMargin = dp(10) })
    root.addView(scroll, LinearLayout.LayoutParams(match, 0, 1f))
    selectTab(0)

    return GuideContent(root)
}
