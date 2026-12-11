package app.x3pro.video

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import app.x3pro.accessibility.HeadUnitServerLauncher

/**
 * Car-side view for a live Android Auto session: the decoded video,
 * letterboxed to its real resolution, with touches forwarded live
 * (down/move/up) rather than replayed as a synthesized stroke -- AA expects
 * real-time touch, not a single gesture like phone mirroring does.
 */
class AaCarPresentation(
    context: Context,
    display: Display,
    private val videoWidth: Int,
    private val videoHeight: Int,
    /**
     * What we told AA to pad the frame with (see AaServiceDiscovery's
     * autoMargin()) -- confirmed from mrmees/open-android-auto's own docs
     * (docs/video-resolution.md, GPL-3.0, facts only): the phone renders
     * its UI into a CENTERED sub-region of the frame and fills the margin
     * itself with black, and the head unit is expected to crop that black
     * out, not just scale the whole (content+black) frame to fit. We were
     * doing the latter -- scaling the full frame shrinks the actual
     * content more than necessary, which is the "could be sized bigger"
     * extra black space reported live. Zero when autoCrop/margins aren't
     * in use (e.g. FILL mode, which sends no margin at all).
     */
    private val widthMargin: Int = 0,
    private val heightMargin: Int = 0,
    onExit: () -> Unit,
    private val onSurface: (Surface?) -> Unit,
    private val onTouch: (pointers: List<Triple<Int, Int, Int>>, actionIndex: Int, action: Int) -> Unit,
) : CarScreenPresentation(context, display, onExit) {

    private var surface: Surface? = null
    private val touchLogger = app.x3pro.diagnostics.DiagnosticLogger(context, "aa-touch")
    private var frameReceived = false
    private var rootOverlay: View? = null
    private var exitCallback: (() -> Unit)? = onExit
    override val showCarNavBar: Boolean get() = false

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Car windows get the system language otherwise -- see AppLanguage.uiContext.
        val context = app.x3pro.i18n.AppLanguage.uiContext(this.context)
        val mainHandler = Handler(Looper.getMainLooper())
        val root = FrameLayout(context).apply { setBackgroundColor(Color.BLACK) }
        val area = FrameLayout(context)
        val texture = TextureView(context)
        texture.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                st.setDefaultBufferSize(videoWidth, videoHeight)
                surface = Surface(st).also(onSurface)
            }
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                onSurface(null)
                surface?.release()
                surface = null
                return true
            }
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {
                if (!frameReceived) {
                    frameReceived = true
                    rootOverlay?.let { ov ->
                        ov.animate()
                            .alpha(0f)
                            .setDuration(260L)
                            .withEndAction { ov.visibility = View.GONE }
                            .start()
                    }
                }
            }
        }

        // Multi-touch (pinch/rotate): AA's TouchEvent.touch_location is a
        // repeated field (confirmed from mrmees/open-android-auto's
        // docs/protocol-reference.md, GPL-3.0, field numbers only) -- every
        // currently-down finger goes in one message, with actionIndex saying
        // which one triggered this particular down/up/move.
        var lastMoveAt = 0L
        texture.setOnTouchListener { v, ev ->
            val action = when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> 0
                MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> 1
                MotionEvent.ACTION_MOVE -> {
                    val now = android.os.SystemClock.uptimeMillis()
                    if (now - lastMoveAt < 30) return@setOnTouchListener true
                    lastMoveAt = now
                    2
                }
                else -> return@setOnTouchListener true
            }
            // AA expects touch already remapped into the CONTENT region's
            // own coordinate space (0..contentWidth, 0..contentHeight), not
            // the full frame -- confirmed from mrmees/open-android-auto's
            // docs/video-resolution.md (GPL-3.0, facts only): "Touches in
            // the content region map to full AA coordinate space
            // (0-remoteWidth x 0-remoteHeight)", remoteWidth/Height being
            // the content dimensions, margins split evenly. We were sending
            // full-FRAME coordinates (margin baked in) unchanged -- off by
            // exactly half the margin on whichever axis has one, which is
            // exactly the "touch registers lower" symptom (half of a 360px
            // heightMargin = 180px low).
            val contentWidth = (videoWidth - widthMargin).coerceAtLeast(1)
            val contentHeight = (videoHeight - heightMargin).coerceAtLeast(1)
            val pointers = (0 until ev.pointerCount).map { i ->
                val fullX = (ev.getX(i) / v.width * videoWidth).toInt()
                val fullY = (ev.getY(i) / v.height * videoHeight).toInt()
                val x = (fullX - widthMargin / 2).coerceIn(0, contentWidth - 1)
                val y = (fullY - heightMargin / 2).coerceIn(0, contentHeight - 1)
                Triple(x, y, ev.getPointerId(i))
            }
            // Owner reports touch registering lower than where they press,
            // for AA specifically -- the render/crop math checks out on
            // paper (touch and render use the identical scale+offset), so
            // rather than guess again, log the actual numbers: raw view
            // coords, view size, and the resulting video-pixel coords. Next
            // capture, compare the logged (x,y) for a tap on a known AA
            // button against that button's real on-screen position.
            if (action == 0) {
                touchLogger.log(
                    "DOWN rawX=${ev.getX(0)} rawY=${ev.getY(0)} viewW=${v.width} viewH=${v.height} " +
                        "videoW=$videoWidth videoH=$videoHeight widthMargin=$widthMargin heightMargin=$heightMargin " +
                        "-> mappedX=${pointers[0].first} mappedY=${pointers[0].second}",
                )
            }
            onTouch(pointers, ev.actionIndex, action)
            true
        }

        area.clipChildren = true
        area.addView(texture, FrameLayout.LayoutParams(0, 0, Gravity.CENTER))
        area.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
            val aw = r - l
            val ah = b - t
            if (aw <= 0 || ah <= 0) return@addOnLayoutChangeListener
            // AA has no resolution matching CarbitLink's 2.67:1 panel (confirmed:
            // the car reports 1920x720, AA only offers 16:9-family sizes), so one
            // of these two tradeoffs is unavoidable. FIT (min) letterboxes/
            // pillarboxes with nothing cropped; FILL (max) covers the whole
            // panel and relies on `area.clipChildren` to cut off the overflow.
            // With a margin in use, the real content region is smaller than
            // the full frame -- scale against THAT so the content (not the
            // content-plus-AA's-own-black-padding) fills the available
            // space; the margin portion then extends past the screen edge
            // and gets clipped by area.clipChildren, cropping the black out
            // exactly as the protocol doc describes.
            val contentWidth = (videoWidth - widthMargin).coerceAtLeast(1)
            val contentHeight = (videoHeight - heightMargin).coerceAtLeast(1)
            val scale = if (app.x3pro.settings.AppSettings.aaFillMode(context) == app.x3pro.settings.AppSettings.AaFillMode.FILL) {
                maxOf(aw.toFloat() / contentWidth, ah.toFloat() / contentHeight)
            } else {
                minOf(aw.toFloat() / contentWidth, ah.toFloat() / contentHeight)
            }
            val w = (videoWidth * scale).toInt()
            val h = (videoHeight * scale).toInt()
            val lp = texture.layoutParams as FrameLayout.LayoutParams
            if (lp.width != w || lp.height != h) {
                lp.width = w
                lp.height = h
                texture.post { texture.layoutParams = lp }
            }
        }
        root.addView(area, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val mint = Color.parseColor("#5ED3A8")
        val overlay = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#E60B0D0E"))
            setPadding(48, 32, 48, 32)
        }
        val titleTv = TextView(context).apply {
            text = "جاري تشغيل Android Auto..."
            setTextColor(mint)
            textSize = 21f
            gravity = Gravity.CENTER
        }
        val serverBadgeTv = TextView(context).apply {
            text = "Head Unit Server: جاري الفحص..."
            setTextColor(Color.parseColor("#B0BEC5"))
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, 10, 0, 4)
        }
        val hintTv = TextView(context).apply {
            text = "إذا استمرت الشاشة سوداء، تأكد من تفعيل Start head unit server على الهاتف"
            setTextColor(Color.parseColor("#B0BEC5"))
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 20)
            visibility = View.GONE
        }

        fun checkServerAsync() {
            Thread({
                // Probe by BIND, never by connect: AA's head unit server never answers again after a
                // connection we open and close (see CarSession.isListening).
                val up = app.x3pro.link.CarSession.isListening(5277)
                mainHandler.post {
                    if (!frameReceived) {
                        serverBadgeTv.text = if (up) {
                            "Head Unit Server: مفعّل ✓"
                        } else {
                            "Head Unit Server: غير مفعّل ✕"
                        }
                        serverBadgeTv.setTextColor(if (up) mint else Color.parseColor("#FF7A59"))
                    }
                }
            }, "AA-overlay-check").apply { isDaemon = true; start() }
        }
        checkServerAsync()

        val retryBtn = Button(context).apply {
            text = "تشغيل السيرفر / إعادة الفحص"
            setTextColor(mint)
            background = GradientDrawable().apply {
                cornerRadius = 18f
                setColor(Color.parseColor("#162320"))
                setStroke(2, mint)
            }
            setPadding(32, 14, 32, 14)
            setOnClickListener {
                serverBadgeTv.text = "جاري محاولة تشغيل Head Unit Server..."
                serverBadgeTv.setTextColor(mint)
                HeadUnitServerLauncher.start(context)
                mainHandler.postDelayed({ checkServerAsync() }, 2000L)
            }
        }
        val backBtn = Button(context).apply {
            text = "العودة للرئيسية"
            setTextColor(Color.BLACK)
            background = GradientDrawable().apply {
                cornerRadius = 18f
                setColor(mint)
            }
            setPadding(36, 14, 36, 14)
            setOnClickListener { exitCallback?.invoke() }
        }
        val actionsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            addView(retryBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = 16
            })
            addView(backBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        overlay.addView(titleTv)
        overlay.addView(serverBadgeTv)
        overlay.addView(hintTv)
        overlay.addView(actionsRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = 16
        })
        rootOverlay = overlay
        root.addView(overlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        mainHandler.postDelayed({
            if (!frameReceived) {
                hintTv.visibility = View.VISIBLE
                checkServerAsync()
            }
        }, 4_500L)

        app.x3pro.diagnostics.PerfStats.attachHud(context, root)
        setContentView(app.x3pro.i18n.AppLanguage.directed(root, context))
    }
}
