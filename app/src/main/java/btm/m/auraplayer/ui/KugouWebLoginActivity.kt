package btm.m.auraplayer.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * KuGou login through the official site instead of a QR code.
 *
 * The user picks 登录 on `www.kugou.com` and signs in with phone + SMS (or password) on KuGou's own
 * page — credentials never touch this app. As soon as the site writes its session cookies we hand
 * back `KuGoo`'s `KugooID`/`t`, the `token`/`userid` cookies and the whole cookie jar, which is what
 * [btm.m.auraplayer.feature.kugou.KugouApi] then sends with every request.
 */
class KugouWebLoginActivity : ComponentActivity() {

    companion object {
        private const val LOGIN_URL = "https://www.kugou.com/"
        private const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/131.0.0.0 Safari/537.36"
        private val COOKIE_ORIGINS = listOf(
            "https://www.kugou.com",
            "https://m.kugou.com",
            "https://login-user.kugou.com",
            "https://wwwapi.kugou.com",
        )
        private const val POLL_MS = 900L

        /** Clicks the site's own 登录 entry so the user lands straight on the login form. */
        private const val OPEN_LOGIN_JS = """
            (function() {
              var tries = 0;
              var timer = setInterval(function() {
                tries++;
                var el = document.querySelector('.cmhead1_d5._login') ||
                         document.querySelector('._login') ||
                         document.querySelector('.login') ||
                         document.querySelector('a[href*="login"]');
                if (el) { try { el.click(); } catch (e) {} clearInterval(timer); }
                if (tries > 40) clearInterval(timer);
              }, 400);
            })();
        """

        fun createIntent(context: Context): Intent = Intent(context, KugouWebLoginActivity::class.java)
    }

    private var webView: WebView? = null
    private lateinit var status: TextView
    private lateinit var confirm: Button
    private var finished = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildContentView())
        startPolling()
    }

    override fun onDestroy() {
        finished = true
        webView?.let { view ->
            (view.parent as? ViewGroup)?.removeView(view)
            view.destroy()
        }
        webView = null
        super.onDestroy()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun buildContentView(): LinearLayout {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#101014"))
        }
        root.addView(
            TextView(this).apply {
                text = "登录酷狗音乐概念版"
                setTextColor(Color.WHITE)
                textSize = 19f
                gravity = Gravity.CENTER
                setPadding(dp(20), dp(22), dp(20), dp(6))
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        root.addView(
            TextView(this).apply {
                text = "在下方酷狗官网页面用手机号验证码登录，登录成功后会自动返回"
                setTextColor(Color.parseColor("#B9B9C3"))
                textSize = 13f
                gravity = Gravity.CENTER
                setPadding(dp(20), 0, dp(20), dp(10))
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        val web = buildWebView()
        webView = web
        root.addView(
            web,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f),
        )
        status = TextView(this).apply {
            text = "正在打开酷狗官网…"
            setTextColor(Color.parseColor("#9A9AA5"))
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(6), dp(20), dp(4))
        }
        root.addView(status, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        confirm = Button(this).apply {
            text = "我已登录完成"
            setOnClickListener {
                status.text = "正在读取登录状态…"
                checkCookies()
            }
        }
        root.addView(
            confirm,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(dp(20), dp(4), dp(20), dp(18))
            },
        )
        return root
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun buildWebView(): WebView {
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        val view = WebView(this)
        cm.setAcceptThirdPartyCookies(view, true)
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            userAgentString = DESKTOP_UA
        }
        view.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String?) {
                super.onPageFinished(view, url)
                if (finished) return
                view.evaluateJavascript(OPEN_LOGIN_JS, null)
                status.text = "在页面中登录后会自动返回"
                checkCookies()
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                super.onReceivedError(view, request, error)
                if (request.isForMainFrame) status.text = "页面加载失败：${error.description}"
            }
        }
        view.loadUrl(LOGIN_URL)
        return view
    }

    private fun startPolling() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (!finished) {
                    checkCookies()
                    delay(POLL_MS)
                }
            }
        }
    }

    private fun cookiesFor(origin: String): Map<String, String> {
        val raw = CookieManager.getInstance().getCookie(origin).orEmpty()
        if (raw.isBlank()) return emptyMap()
        val map = LinkedHashMap<String, String>()
        raw.split(';').forEach { part ->
            val key = part.substringBefore('=', "").trim()
            val value = part.substringAfter('=', "").trim()
            if (key.isNotEmpty() && value.isNotEmpty()) map[key] = value
        }
        return map
    }

    /** `KuGoo` is the site's packed cookie: `KugooID=<uid>&t=<token>&a_id=<appid>&ct=<ts>`. */
    private fun unpackKugoo(value: String): Map<String, String> {
        val decoded = runCatching { Uri.decode(value) }.getOrDefault(value)
        val map = LinkedHashMap<String, String>()
        decoded.split('&').forEach { part ->
            val key = part.substringBefore('=', "").trim()
            val v = part.substringAfter('=', "").trim()
            if (key.isNotEmpty() && v.isNotEmpty()) map[key] = v
        }
        return map
    }

    private fun checkCookies() {
        if (finished) return
        val merged = LinkedHashMap<String, String>()
        COOKIE_ORIGINS.forEach { origin -> cookiesFor(origin).forEach { (k, v) -> merged[k] = v } }
        if (merged.isEmpty()) return
        val kugoo = merged["KuGoo"]?.let(::unpackKugoo).orEmpty()
        val token = merged["token"]?.takeIf { it.length >= 16 }
            ?: kugoo["t"]?.takeIf { it.length >= 16 }
            ?: return
        val userId = (merged["userid"] ?: kugoo["KugooID"] ?: kugoo["kugooID"] ?: kugoo["UserID"])
            ?.trim()?.toLongOrNull()?.takeIf { it > 0L }
            ?: return
        val nickname = merged["UserName"]?.let { runCatching { Uri.decode(it) }.getOrDefault(it) }
            ?: kugoo["UserName"]?.let { runCatching { Uri.decode(it) }.getOrDefault(it) }.orEmpty()
        CookieManager.getInstance().flush()
        complete(token, userId, nickname, merged)
    }

    private fun complete(token: String, userId: Long, nickname: String, cookies: Map<String, String>) {
        if (finished) return
        finished = true
        val jar = cookies.entries.joinToString("; ") { (k, v) -> "$k=$v" }
        setResult(
            Activity.RESULT_OK,
            Intent()
                .putExtra(KugouLoginActivity.EXTRA_TOKEN, token)
                .putExtra(KugouLoginActivity.EXTRA_USER_ID, userId)
                .putExtra(KugouLoginActivity.EXTRA_NICKNAME, nickname)
                .putExtra(OfficialLoginActivity.EXTRA_COOKIE, jar),
        )
        finish()
    }
}
