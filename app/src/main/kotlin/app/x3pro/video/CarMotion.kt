package app.x3pro.video

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import app.x3pro.settings.AppSettings

/**
 * Unified, driving-safe motion tokens and ViewPropertyAnimator helpers for the
 * car head-unit UI (100ms press, 200ms reveal, 250ms panel slide).
 */
object CarMotion {
    const val PRESS_MS = 100L
    const val REVEAL_MS = 200L
    const val PANEL_MS = 250L
    const val PANEL_CLOSE_MS = 200L
    const val PRESS_SCALE = 0.95f

    fun isMotionEnabled(context: Context): Boolean {
        if (AppSettings.reduceMotion(context)) return false
        val scale = runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            )
        }.getOrDefault(1f)
        return scale > 0f
    }

    @SuppressLint("ClickableViewAccessibility")
    fun attachPressMotion(view: View, accentColor: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && view.foreground == null) {
            val rippleColor = ColorStateList.valueOf(
                Color.argb(
                    64,
                    Color.red(accentColor),
                    Color.green(accentColor),
                    Color.blue(accentColor),
                )
            )
            view.foreground = RippleDrawable(rippleColor, null, ColorDrawable(Color.WHITE))
        }
        view.setOnTouchListener { v, ev ->
            if (!isMotionEnabled(v.context)) return@setOnTouchListener false
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().cancel()
                    v.animate()
                        .scaleX(PRESS_SCALE)
                        .scaleY(PRESS_SCALE)
                        .setDuration(PRESS_MS)
                        .setInterpolator(DecelerateInterpolator())
                        .start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().cancel()
                    v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(PRESS_MS + 40L)
                        .setInterpolator(OvershootInterpolator(1.4f))
                        .start()
                }
            }
            false
        }
    }

    fun revealFadeSlide(view: View, offsetYDp: Float = 10f) {
        if (!isMotionEnabled(view.context)) {
            view.alpha = 1f
            view.translationY = 0f
            return
        }
        val offsetPx = offsetYDp * view.resources.displayMetrics.density
        view.animate().cancel()
        view.alpha = 0f
        view.translationY = offsetPx
        view.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(REVEAL_MS)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    fun animatePanelOpen(panel: View, scrim: View) {
        if (!isMotionEnabled(panel.context)) {
            panel.alpha = 1f
            panel.translationX = 0f
            scrim.alpha = 1f
            return
        }
        scrim.alpha = 0f
        panel.alpha = 0f
        panel.post {
            val w = if (panel.width > 0) panel.width.toFloat() else 420f * panel.resources.displayMetrics.density
            val isRtl = panel.layoutDirection == View.LAYOUT_DIRECTION_RTL
            panel.translationX = if (isRtl) -w else w
            scrim.animate()
                .alpha(1f)
                .setDuration(PANEL_MS)
                .setInterpolator(DecelerateInterpolator())
                .start()
            panel.animate()
                .alpha(1f)
                .translationX(0f)
                .setDuration(PANEL_MS)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
    }

    fun animatePanelClose(panel: View, scrim: View, onEnd: () -> Unit) {
        if (!isMotionEnabled(panel.context)) {
            onEnd()
            return
        }
        val w = if (panel.width > 0) panel.width.toFloat() else 420f * panel.resources.displayMetrics.density
        val isRtl = panel.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val targetX = if (isRtl) -w else w
        scrim.animate()
            .alpha(0f)
            .setDuration(PANEL_CLOSE_MS)
            .setInterpolator(DecelerateInterpolator())
            .start()
        panel.animate()
            .alpha(0f)
            .translationX(targetX)
            .setDuration(PANEL_CLOSE_MS)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction { onEnd() }
            .start()
    }
}
