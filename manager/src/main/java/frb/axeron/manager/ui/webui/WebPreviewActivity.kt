package frb.axeron.manager.ui.webui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Message
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import frb.axeron.manager.R

/**
 * AX2: links opened from a plugin WebUI stay inside the app.
 * Deliberately registers NO addJavascriptInterface: WebUIActivity's shell-command
 * bridges (Axeron / ksu) must never be reachable from an arbitrary web page.
 */
class WebPreviewActivity : ComponentActivity() {

    companion object {
        private const val EXTRA_URL = "axeron.preview.url"

        fun intentFor(context: Context, url: String): Intent =
            Intent(context, WebPreviewActivity::class.java).putExtra(EXTRA_URL, url)
    }

    private lateinit var webView: WebView
    private lateinit var addressView: TextView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        val startUrl = intent.getStringExtra(EXTRA_URL)
        if (startUrl.isNullOrBlank()) {
            finish()
            return
        }

        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.TRANSPARENT)
            setFitsSystemWindows(true)
        }

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val back = TextView(this).apply {
            text = getString(R.string.axeron_web_preview_back)
            textSize = 14f
            setPadding(dp(4), dp(4), dp(14), dp(4))
            setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        }
        addressView = TextView(this).apply {
            text = getString(R.string.axeron_web_preview_title)
            textSize = 13f
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        bar.addView(back)
        bar.addView(addressView)
        root.addView(
            bar,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            isIndeterminate = false
        }
        root.addView(
            progress,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2))
        )

        webView = WebView(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest
                ): Boolean {
                    val scheme = request.url.scheme ?: return true
                    // Web pages stay right here; other schemes are not pages.
                    return !(scheme == "http" || scheme == "https")
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    if (!url.isNullOrBlank()) addressView.text = url
                }
            }

            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    progress.progress = newProgress
                    progress.visibility = if (newProgress < 100) View.VISIBLE else View.GONE
                }

                override fun onReceivedTitle(view: WebView?, title: String?) {
                    if (!title.isNullOrBlank()) addressView.text = title
                }

                /** window.open / target=_blank also stays in this WebView. */
                override fun onCreateWindow(
                    view: WebView?,
                    isDialog: Boolean,
                    isUserGesture: Boolean,
                    resultMsg: Message?
                ): Boolean {
                    val msg = resultMsg ?: return false
                    val transport = msg.obj as? WebView.WebViewTransport ?: return false
                    val child = WebView(this@WebPreviewActivity)
                    child.webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            v: WebView,
                            request: WebResourceRequest
                        ): Boolean {
                            val u = request.url.toString()
                            if (u.startsWith("http://") || u.startsWith("https://")) {
                                webView.loadUrl(u)
                            }
                            return true
                        }
                    }
                    transport.webView = child
                    msg.sendToTarget()
                    return true
                }
            }

            loadUrl(startUrl)
        }
        root.addView(
            webView,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )
        setContentView(root)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) webView.goBack() else finish()
            }
        })
    }

    override fun onDestroy() {
        if (::webView.isInitialized) webView.destroy()
        super.onDestroy()
    }
}
