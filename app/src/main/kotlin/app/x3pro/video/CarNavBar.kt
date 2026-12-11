package app.x3pro.video

import android.annotation.SuppressLint
import android.app.Presentation
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout

/** Height of the permanent car navigation bar. */
internal const val CAR_NAV_BAR_DP = 46

/**
 * Base for every car-screen Presentation: whatever the screen passes to
 * [setContentView] gets a permanent Android-style navigation bar (Back,
 * Home) along the bottom. The bar sits *below* the content, not over it, so
 * it stays visible in every state -- lists, players, full-screen video --
 * and those screens no longer carry their own home/back buttons.
 *
 * Home always calls [onNavHome] (X3Pro's own car home screen). Back first
 * asks the screen via [onNavBack] (close a drawer, leave the player, go up a
 * folder, WebView history...); when the screen has nowhere left to go back
 * to it returns false and Back acts as Home.
 */
abstract class CarScreenPresentation(
    context: Context,
    display: Display,
    private val onNavHome: () -> Unit,
) : Presentation(context, display) {

    /** In-screen back. Return true if handled, false when already at the screen's root. */
    protected open fun onNavBack(): Boolean = false

    /** False for full-screen presentations like Android Auto that omit the bottom nav bar. */
    protected open val showCarNavBar: Boolean get() = true
    protected open val showVoiceDock: Boolean get() = showCarNavBar

    override fun setContentView(view: View) {
        val ui = app.x3pro.i18n.AppLanguage.uiContext(context)
        val content = if (showCarNavBar) {
            withCarNavBar(ui, view, onBack = { if (!onNavBack()) onNavHome() }, onHome = onNavHome)
        } else {
            view
        }
        if (this is GeminiAssistantPresentation) {
            super.setContentView(content)
        } else {
            val host = android.widget.FrameLayout(ui).apply {
                addView(content, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            }
            if (showCarNavBar && app.x3pro.settings.AppSettings.ambientEdgeEnabled(ui)) {
                host.addView(
                    AmbientEdgeView(ui),
                    android.widget.FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    ),
                )
            }
            VoiceOverlayController.attachHost(ui, host, showDockButton = showVoiceDock)
            super.setContentView(host)
        }
    }
}

/** [content] stacked above a [CarNavBar]. */
fun withCarNavBar(context: Context, content: View, onBack: () -> Unit, onHome: () -> Unit): View =
    LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(Color.BLACK)
        addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        addView(CarNavBar(context, onBack, onHome), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, carDp(context, CAR_NAV_BAR_DP)))
    }

/** The bar itself: Back (◁) and Home (○), centred, like Android's 3-button navigation. */
@SuppressLint("ViewConstructor")
class CarNavBar(context: Context, onBack: () -> Unit, onHome: () -> Unit) : LinearLayout(context) {
    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER
        // Same order in every language, like the system bar's own layout.
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        setBackgroundColor(Color.BLACK)
        val keyW = carDp(context, 132)
        val gap = carDp(context, 72)
        addView(NavKey(context, NavKey.BACK, onBack), LayoutParams(keyW, ViewGroup.LayoutParams.MATCH_PARENT))
        addView(NavKey(context, NavKey.HOME, onHome), LayoutParams(keyW, ViewGroup.LayoutParams.MATCH_PARENT).apply { marginStart = gap })
    }
}

@SuppressLint("ViewConstructor")
private class NavKey(context: Context, private val kind: Int, onTap: () -> Unit) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = carDp(context, 2).toFloat()
        strokeJoin = Paint.Join.ROUND
        color = Color.argb(235, 255, 255, 255)
    }
    private val path = Path()

    init {
        isClickable = true
        contentDescription = if (kind == BACK) "Back" else "Home"
        val r = carDp(context, 20).toFloat()
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), GradientDrawable().apply { cornerRadius = r; setColor(Color.argb(60, 255, 255, 255)) })
            addState(intArrayOf(), GradientDrawable().apply { setColor(Color.TRANSPARENT) })
        }
        setOnClickListener { onTap() }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val s = minOf(height * 0.42f, carDp(context, 20).toFloat())
        when (kind) {
            HOME -> canvas.drawCircle(cx, cy, s / 2f, paint)
            BACK -> {
                path.reset()
                path.moveTo(cx - s * 0.45f, cy)
                path.lineTo(cx + s * 0.40f, cy - s * 0.50f)
                path.lineTo(cx + s * 0.40f, cy + s * 0.50f)
                path.close()
                canvas.drawPath(path, paint)
            }
        }
    }

    companion object {
        const val BACK = 0
        const val HOME = 1
    }
}

private fun carDp(context: Context, v: Int) =
    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics).toInt()
