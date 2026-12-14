package app.x3pro.settings

import android.annotation.SuppressLint
import android.app.Activity
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import app.x3pro.R

/**
 * Phone-side Google sign-in for the car's YouTube screen.
 *
 * Every WebView in this app shares one cookie store (single process, one
 * WebView data directory), so signing in here, with the phone's own normal
 * keyboard, leaves the car-side WebView ([app.x3pro.video.WebCarPresentation])
 * signed in too -- nothing has to be typed on the car.
 */
class YouTubeAccountActivity : Activity() {
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(app.x3pro.i18n.AppLanguage.wrap(newBase))
    }


    private lateinit var web: WebView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = getString(R.string.set_youtube_sign_in_title)
        web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
        web.settings.allowFileAccess = false
        web.settings.allowContentAccess = false
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(web, true)
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val scheme = request.url.scheme ?: return true
                return scheme != "http" && scheme != "https"
            }

            // Google sends you back to YouTube once sign-in completes; that's
            // the cue to save the cookies and close.
            override fun onPageFinished(view: WebView, url: String?) {
                CookieManager.getInstance().flush()
                val host = url?.let { android.net.Uri.parse(it).host } ?: return
                if (host.endsWith("youtube.com") && isSignedIn()) {
                    Toast.makeText(this@YouTubeAccountActivity, R.string.set_toast_youtube_signed_in, Toast.LENGTH_LONG).show()
                    finish()
                }
            }
        }
        setContentView(web)
        web.loadUrl(SIGN_IN_URL)
    }

    override fun onPause() {
        CookieManager.getInstance().flush()
        super.onPause()
    }

    @Deprecated("Activity back handling")
    override fun onBackPressed() {
        if (web.canGoBack()) web.goBack() else finish()
    }

    override fun onDestroy() {
        web.destroy()
        super.onDestroy()
    }

    companion object {
        private const val SIGN_IN_URL =
            "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fm.youtube.com%2F"

        /** YouTube's signed-in cookies; absent when browsing anonymously. */
        fun isSignedIn(): Boolean {
            val cookies = CookieManager.getInstance().getCookie("https://m.youtube.com/") ?: return false
            val names = cookies.split(';').map { it.trim().substringBefore('=') }.toSet()
            return "LOGIN_INFO" in names || "SAPISID" in names
        }

        /** Clears every cookie and site storage in the app's WebViews (only YouTube uses them). */
        fun signOut(done: () -> Unit) {
            WebStorage.getInstance().deleteAllData()
            CookieManager.getInstance().removeAllCookies {
                CookieManager.getInstance().flush()
                done()
            }
        }
    }
}
