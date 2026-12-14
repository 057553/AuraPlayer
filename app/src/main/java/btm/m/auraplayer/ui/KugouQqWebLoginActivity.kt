package btm.m.auraplayer.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import btm.m.auraplayer.AuraApplication
import btm.m.auraplayer.feature.kugou.KugouApi
import btm.m.auraplayer.feature.kugou.KugouCrypto
import kotlinx.coroutines.launch

/**
 * QQ login driven entirely by QQ's own page, then traded for a KuGou app token.
 *
 * The previous version reproduced QQ's QR polling by hand, which left us guessing whether a scan
 * registered. Here QQ's mobile page does the scanning/confirming, and the moment it redirects to
 * `auth://tauth.qq.com/#access_token=…&openid=…` we grab the pair and call `/v6/login_by_openplat`.
 * If anything fails the page says so instead of spinning silently.
 */
class KugouQqWebLoginActivity : ComponentActivity() {

    companion object {
        private const val QQ_SIG_MD5 = "fe4a24d80fcf253a00676a808f62c2c6"
        private const val QQ_APPID = "101706348"
        private const val DESKTOP_UA =
            "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131 Mobile Safari/537.36"

        fun createIntent(context: Context): Intent = Intent(context, KugouQqWebLoginActivity::class.java)
    }

    private lateinit var api: KugouApi
    private lateinit var web: WebView
    private lateinit var status: TextView
    private var finished = false
    private var trading = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        api = (application as AuraApplication).kugouClient
        setContentView(buildContentView())
        web.loadUrl(authorizeUrl())
    }

    override fun onDestroy() {
        finished = true
        runCatching {
            (web.parent as? ViewGroup)?.removeView(web)
            web.destroy()
        }
        super.onDestroy()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun authorizeUrl(): String {
        val seconds = System.currentTimeMillis() / 1000
        val sign = KugouCrypto.md5Hex("${QQ_SIG_MD5}_$seconds")
        return Uri.parse("https://openmobile.qq.com/oauth2.0/m_authorize").buildUpon()
            .appendQueryParameter("cancel_display", "1")
            .appendQueryParameter("sdkp", "a")
            .appendQueryParameter("display", "mobile")
            .appendQueryParameter("format", "json")
            .appendQueryParameter("sign", sign)
            .appendQueryParameter("sdkv", "3.5.11.lite")
            .appendQueryParameter("response_type", "token")
            .appendQueryParameter("status_os", "11")
            .appendQueryParameter("client_id", QQ_APPID)
            .appendQueryParameter("switch", "1")
            .appendQueryParameter("status_version", "30")
            .appendQueryParameter("show_download_ui", "true")
            .appendQueryParameter("pf", "openmobile_android")
            .appendQueryParameter("scope", "all")
            .appendQueryParameter("compat_v", "1")
            .appendQueryParameter("status_machine", "MEIZU+18+Pro")
            .appendQueryParameter("style", "qr")
            .appendQueryParameter("time", seconds.toString())
            .appendQueryParameter("redirect_uri", "auth://tauth.qq.com/")
            .build()
            .toString()
    }

    private fun buildContentView(): LinearLayout {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#101014"))
        }
        root.addView(
            TextView(this).apply {
                text = "QQ 登录（换酷狗 App 令牌）"
                setTextColor(Color.WHITE)
                textSize = 19f
                setPadding(dp(20), dp(22), dp(20), dp(6))
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        status = TextView(this).apply {
            text = "在下方 QQ 页面扫码或确认登录，完成后自动返回"
            setTextColor(Color.parseColor("#B9B9C3"))
            textSize = 13f
            setPadding(dp(20), 0, dp(20), dp(8))
        }
        root.addView(status)
        web = buildWebView()
        root.addView(web, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(
            Button(this).apply {
                text = "重新加载 QQ 登录页"
                setOnClickListener {
                    status.text = "正在重新加载…"
                    web.loadUrl(authorizeUrl())
                }
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(dp(20), dp(6), dp(20), dp(16))
            },
        )
        return root
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun buildWebView(): WebView {
        val view = WebView(this)
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(view, true)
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
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                handle(request.url.toString())

            @Deprecated("Legacy callbacks for older WebViews")
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean = handle(url)

            override fun onPageFinished(view: WebView, url: String?) {
                super.onPageFinished(view, url)
                if (!finished && !trading) status.text = "扫描二维码或在 QQ 页面确认登录"
            }
        }
        return view
    }

    private fun handle(url: String): Boolean {
        if (finished) return true
        // QQ hands the ticket back through its custom scheme; nothing else needs to load.
        if (!url.startsWith("http") && !url.startsWith("about:")) {
            val openid = Regex("openid=([^&#]+)").find(url)?.groupValues?.getOrNull(1).orEmpty()
            val token = Regex("access_token=([^&#]+)").find(url)?.groupValues?.getOrNull(1).orEmpty()
            if (openid.isNotBlank() && token.isNotBlank()) {
                trade(openid, token)
                return true
            }
            status.text = "QQ 返回了未知跳转：${url.take(80)}"
            return true
        }
        return false
    }

    private fun trade(openid: String, accessToken: String) {
        if (trading || finished) return
        trading = true
        status.text = "QQ 已授权，正在换取酷狗 App 令牌…"
        val cookie = CookieManager.getInstance().getCookie("https://xui.ptlogin2.qq.com").orEmpty()
        lifecycleScope.launch {
            runCatching { api.loginByQqTicket(openid, accessToken, cookie) }
                .onSuccess { account ->
                    if (finished) return@onSuccess
                    finished = true
                    setResult(
                        Activity.RESULT_OK,
                        Intent()
                            .putExtra(KugouLoginActivity.EXTRA_TOKEN, account.token)
                            .putExtra(KugouLoginActivity.EXTRA_USER_ID, account.userId)
                            .putExtra(KugouLoginActivity.EXTRA_NICKNAME, account.nickname)
                            .putExtra(KugouLoginActivity.EXTRA_AVATAR, account.avatar),
                    )
                    finish()
                }
                .onFailure { error ->
                    trading = false
                    status.text = "换取酷狗令牌失败：${error.message.orEmpty().ifBlank { "未知错误" }}"
                }
        }
    }
}
