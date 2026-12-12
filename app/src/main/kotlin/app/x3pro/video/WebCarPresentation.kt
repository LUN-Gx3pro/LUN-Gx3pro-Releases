package app.x3pro.video

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.content.pm.PackageManager
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import androidx.core.content.ContextCompat
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout

/** YouTube's touch-first mobile site; the desktop site is unusable at car-screen density. */
const val YOUTUBE_URL = "https://m.youtube.com/"
const val YOUTUBE_KIDS_URL = "https://www.youtubekids.com/"
const val GOOGLE_MAPS_URL = "https://maps.google.com/"
const val DRAMA_LIVE_URL = "https://web.dramalive.app/"

/**
 * Car-side web app (YouTube, via its mobile site) in our own WebView.
 *
 * Why a WebView instead of launching the real YouTube app onto the car
 * display: the car display is a private VirtualDisplay owned by X3Pro,
 * and stock Android only lets a normal app put ITS OWN content there --
 * another app's activity needs allowEmbedded or a trusted display (system
 * permission), which is what Android Auto's privileged gearhead has and we
 * don't. A WebView is our own content, so it renders here exactly like the
 * home screen does, with no phone-screen mirroring involved.
 */
class WebCarPresentation(
    context: Context,
    display: Display,
    private val url: String,
    onExit: () -> Unit,
) : CarScreenPresentation(context, display, onExit) {

    private var content: WebCarContent? = null

    override fun onNavBack(): Boolean = content?.back?.invoke() ?: false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Car windows get the system language otherwise -- see AppLanguage.uiContext.
        val context = app.x3pro.i18n.AppLanguage.uiContext(this.context)
        val built = buildWebContent(context, url)
        content = built
        setContentView(app.x3pro.i18n.AppLanguage.directed(built.root, context))
    }

    override fun onStop() {
        content?.destroy()
        content = null
        super.onStop()
    }
}

class WebCarContent(
    val root: View,
    val webView: WebView,
    private val audio: CarAudioRouter? = null,
    /** Leave full-screen video, else WebView history; false at the first page. */
    val back: () -> Boolean = { false },
) {
    fun destroy() {
        audio?.stop()
        webView.stopLoading()
        webView.loadUrl("about:blank")
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.destroy()
    }
}

/**
 * Builds the web screen as a plain view tree, shared by [WebCarPresentation]
 * (the car) and [app.x3pro.aa.AaPreviewActivity] (on-phone preview),
 * same pattern as [buildHomeContent].
 *
 * Layout: the WebView fills the screen; Home/Back are the car nav bar's
 * (see [CarScreenPresentation]), which [WebCarContent.back] drives.
 */
@SuppressLint("SetJavaScriptEnabled")
fun buildWebContent(context: Context, url: String): WebCarContent {
    fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics).toInt()

    val root = FrameLayout(context).apply { setBackgroundColor(Color.BLACK) }
    val web = WebView(context)
    val keyboard = CarKeyboard(context, web)

    // Fullscreen video (the player's fullscreen button) hands us its own view
    // via onShowCustomView; without this the button silently does nothing.
    var fullscreenView: View? = null
    var fullscreenCallback: WebChromeClient.CustomViewCallback? = null
    val chrome = object : WebChromeClient() {
        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
            fullscreenView?.let { root.removeView(it) }
            fullscreenView = view
            fullscreenCallback = callback
            root.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }

        override fun onPermissionRequest(request: android.webkit.PermissionRequest) {
            val resources = request.resources
            if (resources.contains(android.webkit.PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID)) {
                request.grant(request.resources)
            } else {
                super.onPermissionRequest(request)
            }
        }

        override fun onHideCustomView() {
            fullscreenView?.let { root.removeView(it) }
            fullscreenView = null
            fullscreenCallback?.onCustomViewHidden()
            fullscreenCallback = null
        }

        override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
            val granted = ContextCompat.checkSelfPermission(context, android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, android.Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
            callback.invoke(origin, granted, false)
        }
    }
    web.webChromeClient = chrome
    web.webViewClient = object : WebViewClient() {
        // The mobile site offers "open in app" links (intent:, vnd.youtube:).
        // Following them would launch the real app on the PHONE screen, not
        // the car -- keep everything inside this WebView instead.
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val scheme = request.url.scheme ?: return true
            return scheme != "http" && scheme != "https"
        }

        override fun onPageFinished(view: WebView, url: String?) {
            keyboard.onPageFinished()
            // Cookies are written to disk lazily; flush so a sign-in made on
            // the phone side (YouTubeAccountActivity) and anything set here
            // survive the app being killed.
            CookieManager.getInstance().flush()
        }
    }
    web.settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        databaseEnabled = true
        mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        mediaPlaybackRequiresUserGesture = false
        @Suppress("DEPRECATION")
        setGeolocationEnabled(true)
    }
    // Persist cookies so the site's consent/region prompts are answered once.
    CookieManager.getInstance().apply {
        setAcceptCookie(true)
        setAcceptThirdPartyCookies(web, true)
    }
    keyboard.install()
    web.loadUrl(url)

    // Keyboard overlays the bottom of the page (search boxes sit at the top).
    val webArea = FrameLayout(context)
    webArea.addView(web, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    webArea.addView(keyboard, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
    root.addView(webArea, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    // Same keep-frames-flowing ticker as the home screen: a paused video or
    // idle page produces no new frames, and the car gives up when they stop.
    addFrameTicker(root, Color.BLACK)
    // Steer the page's audio to the car's Bluetooth, like Android Auto's.
    val audio = CarAudioRouter(context)
    root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) { audio.start() }
        override fun onViewDetachedFromWindow(v: View) { audio.stop() }
    })
    return WebCarContent(root, web, audio) {
        when {
            fullscreenView != null -> { chrome.onHideCustomView(); true }
            web.canGoBack() -> { web.goBack(); true }
            else -> false
        }
    }
}
