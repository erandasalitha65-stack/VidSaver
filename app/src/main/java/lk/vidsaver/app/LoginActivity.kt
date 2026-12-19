package lk.vidsaver.app

import android.annotation.SuppressLint
import android.app.Activity
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import java.io.File

/** Facebook's own login page. VidSaver never sees the password; the login stays on this phone. */
class LoginActivity : Activity() {
    private lateinit var web: WebView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                // Stay on Facebook; ignore links to anything else
                if (!request.isForMainFrame) return false
                val host = request.url.host.orEmpty()
                val ok = request.url.scheme == "https" && (host == "facebook.com" || host.endsWith(".facebook.com"))
                return !ok
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (isFinishing || !Login.active()) return
                CookieManager.getInstance().flush()
                Toast.makeText(this@LoginActivity, L.t("Login වුණා", "Logged in"), Toast.LENGTH_SHORT).show()
                finish()
            }
        }
        setContentView(FrameLayout(this).apply {
            fitsSystemWindows = true
            addView(web)
        })
        web.loadUrl("https://m.facebook.com/login/")
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (web.canGoBack()) web.goBack() else finish()
    }

    override fun onDestroy() {
        web.destroy()
        super.onDestroy()
    }
}

object Login {
    private const val SITE = "https://www.facebook.com/"

    private fun cookies(): List<Pair<String, String>> =
        CookieManager.getInstance().getCookie(SITE).orEmpty().split(";").mapNotNull {
            val name = it.substringBefore("=", "").trim()
            if (name.isEmpty()) null else name to it.substringAfter("=").trim()
        }

    fun active(): Boolean {
        val names = cookies().map { it.first }
        return "c_user" in names && "xs" in names
    }

    fun logout(done: () -> Unit) {
        CookieManager.getInstance().removeAllCookies {
            CookieManager.getInstance().flush()
            done()
        }
    }

    /** Writes the login in the form yt-dlp reads. The caller deletes the file after the download. */
    fun write(file: File) {
        val until = System.currentTimeMillis() / 1000 + 86_400
        file.writeText(cookies().joinToString("\n", "# Netscape HTTP Cookie File\n", "\n") { (n, v) ->
            ".facebook.com\tTRUE\t/\tTRUE\t$until\t$n\t$v"
        })
    }
}
