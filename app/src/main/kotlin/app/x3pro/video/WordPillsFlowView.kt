package app.x3pro.video

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.widget.TextView

/**
 * Wrapping flow container that renders each word in its own black rounded pill
 * with white text, revealing words sequentially one-by-one.
 */
class WordPillsFlowView(
    context: Context,
    private val centered: Boolean = true,
    private val textSizeSp: Float = 16f,
) : ViewGroup(context) {

    private val main = Handler(Looper.getMainLooper())
    private var currentText: String = ""
    private var currentWords: List<String> = emptyList()
    private val pendingRunnables = mutableListOf<Runnable>()

    private fun dp(v: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics
    ).toInt()

    private val hGap = dp(6)
    private val vGap = dp(6)

    fun clear() {
        cancelAnimations()
        currentText = ""
        currentWords = emptyList()
        removeAllViews()
    }

    fun setWords(text: String, wordByWord: Boolean = true) {
        val clean = text.trim()
        if (clean.isEmpty()) {
            clear()
            return
        }
        if (clean == currentText) return

        val words = clean.split(Regex("\\s+")).filter { it.isNotEmpty() }

        // If streaming partial recognition, keep already-shown pills and only animate newly added words
        val isIncrementalAppend = !wordByWord &&
            currentWords.isNotEmpty() &&
            words.size >= currentWords.size &&
            words.subList(0, currentWords.size) == currentWords

        cancelAnimations()
        currentText = clean

        if (!isIncrementalAppend) {
            removeAllViews()
            currentWords = words
            val stepMs = if (wordByWord) (2200L / words.size.coerceAtLeast(1)).coerceIn(75L, 140L) else 0L
            words.forEachIndexed { idx, w ->
                val pill = createWordPill(w).apply {
                    if (wordByWord) {
                        visibility = View.INVISIBLE
                        alpha = 0f
                        scaleX = 0.70f
                        scaleY = 0.70f
                    }
                }
                addView(pill)
                if (wordByWord) {
                    val r = Runnable {
                        pill.visibility = View.VISIBLE
                        pill.animate()
                            .alpha(1f)
                            .scaleX(1f)
                            .scaleY(1f)
                            .setDuration(140L)
                            .setInterpolator(OvershootInterpolator(1.1f))
                            .start()
                    }
                    pendingRunnables.add(r)
                    main.postDelayed(r, idx * stepMs)
                }
            }
        } else {
            val startIdx = currentWords.size
            currentWords = words
            for (i in startIdx until words.size) {
                val pill = createWordPill(words[i]).apply {
                    alpha = 0f
                    scaleX = 0.75f
                    scaleY = 0.75f
                }
                addView(pill)
                pill.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(120L)
                    .setInterpolator(OvershootInterpolator(1.1f))
                    .start()
            }
        }
    }

    private fun createWordPill(word: String): TextView = TextView(context).apply {
        text = word
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp)
        setTypeface(null, Typeface.BOLD)
        gravity = Gravity.CENTER
        setPadding(dp(10), dp(4), dp(10), dp(4))
        background = GradientDrawable().apply {
            cornerRadius = dp(10).toFloat()
            setColor(Color.parseColor("#EB000000"))
            setStroke(dp(1), Color.parseColor("#2EFFFFFF"))
        }
    }

    private fun cancelAnimations() {
        pendingRunnables.forEach { main.removeCallbacks(it) }
        pendingRunnables.clear()
        for (i in 0 until childCount) {
            getChildAt(i).animate().cancel()
        }
    }

    override fun onDetachedFromWindow() {
        cancelAnimations()
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val maxW = MeasureSpec.getSize(widthMeasureSpec)
        val availW = (maxW - paddingLeft - paddingRight).coerceAtLeast(1)
        val childWidthSpec = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) {
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        } else {
            MeasureSpec.makeMeasureSpec(availW, MeasureSpec.AT_MOST)
        }
        val childHeightSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)

        var lineW = 0
        var lineH = 0
        var totalH = paddingTop + paddingBottom
        var maxLineW = 0

        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == View.GONE) continue
            child.measure(childWidthSpec, childHeightSpec)
            val cw = child.measuredWidth
            val ch = child.measuredHeight
            val needed = if (lineW == 0) cw else lineW + hGap + cw
            if (MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED && lineW > 0 && needed > availW) {
                totalH += lineH + vGap
                maxLineW = maxOf(maxLineW, lineW)
                lineW = cw
                lineH = ch
            } else {
                lineW = needed
                lineH = maxOf(lineH, ch)
            }
        }
        if (lineH > 0) {
            totalH += lineH
            maxLineW = maxOf(maxLineW, lineW)
        }

        val desiredW = maxLineW + paddingLeft + paddingRight
        val finalW = resolveSize(desiredW, widthMeasureSpec)
        val finalH = resolveSize(totalH, heightMeasureSpec)
        setMeasuredDimension(finalW, finalH)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val availW = (r - l - paddingLeft - paddingRight).coerceAtLeast(1)
        val isRtl = layoutDirection == View.LAYOUT_DIRECTION_RTL

        val lines = mutableListOf<Pair<MutableList<View>, Int>>() // views, maxHeight
        var curLine = mutableListOf<View>()
        var lineW = 0
        var lineH = 0

        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == View.GONE) continue
            val cw = child.measuredWidth
            val ch = child.measuredHeight
            val needed = if (lineW == 0) cw else lineW + hGap + cw
            if (curLine.isNotEmpty() && needed > availW) {
                lines.add(curLine to lineH)
                curLine = mutableListOf(child)
                lineW = cw
                lineH = ch
            } else {
                curLine.add(child)
                lineW = needed
                lineH = maxOf(lineH, ch)
            }
        }
        if (curLine.isNotEmpty()) lines.add(curLine to lineH)

        var y = paddingTop
        for ((views, rowH) in lines) {
            val contentW = views.sumOf { it.measuredWidth } + (views.size - 1).coerceAtLeast(0) * hGap
            var xStart = when {
                centered -> paddingLeft + (availW - contentW) / 2
                isRtl -> (r - l - paddingRight) - contentW
                else -> paddingLeft
            }
            val ordered = if (isRtl) views.reversed() else views
            for (v in ordered) {
                val cw = v.measuredWidth
                val ch = v.measuredHeight
                val top = y + (rowH - ch) / 2
                v.layout(xStart, top, xStart + cw, top + ch)
                xStart += cw + hGap
            }
            y += rowH + vGap
        }
    }
}
