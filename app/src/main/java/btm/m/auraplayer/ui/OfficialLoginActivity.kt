package btm.m.auraplayer.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import btm.m.auraplayer.AuraApplication
import btm.m.auraplayer.data.QqSession
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import ui.feice.mochi.basic.MochiBarButton
import ui.feice.mochi.basic.MochiBarGroup
import ui.feice.mochi.basic.MochiBarGroupItem
import ui.feice.mochi.icons.MochiIonicon

/** Hosts the official login sheet and returns the provider's session to the caller. */
class OfficialLoginActivity : ComponentActivity() {
    companion object {
        const val EXTRA_CLEAR_COOKIES = "clear_cookies"
        const val EXTRA_COOKIE = "cookie"
        const val EXTRA_PROVIDER = "provider"
        private const val LOGIN_URL = "https://music.163.com/login"
        private const val QQ_LOGIN_URL = "https://y.qq.com/n/ryqq/profile"
        private const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private val DESKTOP_HEADERS = mapOf(
            "Sec-CH-UA" to "\"Chromium\";v=\"131\", \"Not_A Brand\";v=\"24\"",
            "Sec-CH-UA-Mobile" to "?0",
            "Sec-CH-UA-Platform" to "\"Windows\"",
        )
        private const val FORCE_DESKTOP_JS = """
            (function() {
              try {
                var def = function(obj, prop, val) {
                  try { Object.defineProperty(obj, prop, { get: function(){ return val; }, configurable: true }); } catch(e) {}
                };
                var ua = '$DESKTOP_UA';
                def(Navigator.prototype, 'userAgent', ua);
                def(Navigator.prototype, 'appVersion', ua.replace('Mozilla/', ''));
                def(Navigator.prototype, 'platform', 'Win32');
                def(Navigator.prototype, 'maxTouchPoints', 0);
                def(Navigator.prototype, 'userAgentData', {
                  brands: [{brand:'Chromium',version:'131'},{brand:'Not_A Brand',version:'24'}],
                  mobile: false,
                  platform: 'Windows',
                  getHighEntropyValues: function(){ return Promise.resolve({platform:'Windows',mobile:false,architecture:'x86',bitness:'64'}); }
                });
                def(Screen.prototype, 'width', 1920);
                def(Screen.prototype, 'height', 1080);
                def(Screen.prototype, 'availWidth', 1920);
                def(Screen.prototype, 'availHeight', 1040);
                if ('ontouchstart' in window) { try { delete window.ontouchstart; } catch(e) {} }
                var origMM = window.matchMedia;
                if (origMM) {
                  window.matchMedia = function(q) {
                    if (/pointer\s*:\s*coarse|hover\s*:\s*none/i.test(q)) {
                      return { matches: false, media: q, onchange: null, addListener: function(){}, removeListener: function(){}, addEventListener: function(){}, removeEventListener: function(){}, dispatchEvent: function(){ return false; } };
                    }
                    return origMM.call(window, q);
                  };
                }
                if (location.hostname === 'y.qq.com' || location.hostname === 'music.163.com') {
                  var applyViewport = function() {
                    var head = document.head || document.documentElement;
                    if (!head) return;
                    var vp = document.querySelector('meta[name="viewport"]');
                    if (!vp) { vp = document.createElement('meta'); vp.name = 'viewport'; head.appendChild(vp); }
                    vp.content = 'width=1280, initial-scale=0.32, minimum-scale=0.2, maximum-scale=3.0, user-scalable=yes';
                    if (!document.getElementById('aura-force-desktop-style')) {
                      var s = document.createElement('style');
                      s.id = 'aura-force-desktop-style';
                      s.textContent = 'html,body{min-width:1280px !important;overflow-x:auto !important;}';
                      head.appendChild(s);
                    }
                  };
                  applyViewport();
                  document.addEventListener('DOMContentLoaded', applyViewport, { once: true });
                }
              } catch(e) {}
            })();
        """
        private val SESSION_COOKIE_KEYS = setOf("MUSIC_U", "__csrf", "MUSIC_A", "NMTID")

        fun createIntent(context: Context, clearCookies: Boolean, provider: String = "netease"): Intent =
            Intent(context, OfficialLoginActivity::class.java)
                .putExtra(EXTRA_CLEAR_COOKIES, clearCookies)
                .putExtra(EXTRA_PROVIDER, provider)
    }

    private var webView: WebView? = null
    private var submitted = false
    private var isQq = false
    private var showSheet by mutableStateOf(true)
    private var failed by mutableStateOf(false)
    private var canGoBack by mutableStateOf(false)
    private var canGoForward by mutableStateOf(false)
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        isQq = intent.getStringExtra(EXTRA_PROVIDER) == "qq"
        val app = application as AuraApplication

        setContent {
            ProvideAuraAppTheme(
                settings = app.settings.value,
                previewColor = app.settings.previewColor,
            ) {
                val lightSurface = MiuixTheme.colorScheme.surface.luminance() >= 0.5f
                val lightNavigationBars = AuraSheetSystemBars.lightNavigationBars ?: lightSurface
                SideEffect {
                    WindowCompat.getInsetsController(window, window.decorView).apply {
                        isAppearanceLightStatusBars = lightSurface
                        isAppearanceLightNavigationBars = lightNavigationBars
                    }
                }
                AuraMochiSheet(
                    show = showSheet,
                    onDismissRequest = { showSheet = false },
                    onDismissFinished = { finish() },
                    expandedOnly = true,
                ) {
                    LoginSheetContent()
                }
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (showSheet) {
                    checkLoginCookie()
                    delay(1200)
                }
            }
        }
    }

    @Composable
    private fun LoginSheetContent() {
        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .padding(bottom = LocalAuraSheetBottomInset.current),
        ) {
            AuraMochiSheetHeader(
                title = if (isQq) tr("qq_official_login", "QQ音乐官方登录") else tr("official_login", "网易云音乐官方登录"),
                onClose = { showSheet = false },
                onConfirm = null,
            )
            AndroidView(
                factory = ::createWebView,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                onReset = null,
                onRelease = { view ->
                    webView = null
                    view.stopLoading()
                    view.destroy()
                },
            )
            if (failed) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = tr("official_page_failed", "登录页加载失败，请检查网络后重试"),
                        style = MiuixTheme.textStyles.body2,
                        modifier = Modifier.weight(1f),
                    )
                    MochiBarButton(text = tr("retry", "重试"), onClick = {
                        failed = false
                        webView?.reload()
                    })
                }
            }
            MochiBarGroup(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                MochiBarGroupItem(
                    onClick = { webView?.takeIf { it.canGoBack() }?.goBack() },
                    enabled = canGoBack,
                ) {
                    MochiIonicon(
                        "chevron-back",
                        size = 20.dp,
                        contentDescription = tr("official_web_back", "上一页"),
                        optical = false,
                    )
                }
                MochiBarGroupItem(
                    onClick = { webView?.takeIf { it.canGoForward() }?.goForward() },
                    enabled = canGoForward,
                ) {
                    MochiIonicon(
                        "chevron-forward",
                        size = 20.dp,
                        contentDescription = tr("official_web_forward", "下一页"),
                        optical = false,
                    )
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    private fun createWebView(context: Context): WebView {
        val view = WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.userAgentString = DESKTOP_UA
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.setSupportZoom(true)
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            setInitialScale(0)
            setOnTouchListener { web, event ->
                // A gesture starting in the webpage belongs to WebView (scroll, zoom, selection).
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    web.parent?.requestDisallowInterceptTouchEvent(true)
                }
                false
            }
            val cookieManager = CookieManager.getInstance()
            cookieManager.setAcceptCookie(true)
            cookieManager.setAcceptThirdPartyCookies(this, isQq)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val url = request.url
                    if (url.scheme != "https") return true
                    val host = url.host.orEmpty()
                    val path = url.path.orEmpty()
                    if (isQq && request.isForMainFrame &&
                        (host == "i.y.qq.com" || (host == "y.qq.com" && (path.startsWith("/m/") || path.startsWith("/n2/m/"))))
                    ) {
                        view.loadUrl(QQ_LOGIN_URL, DESKTOP_HEADERS)
                        return true
                    }
                    if (!isQq && request.isForMainFrame &&
                        ((host == "music.163.com" && (path == "/m" || path.startsWith("/m/"))) || host == "y.music.163.com")
                    ) {
                        view.loadUrl(LOGIN_URL, DESKTOP_HEADERS)
                        return true
                    }
                    val allowed = if (isQq) {
                        host == "qq.com" || host.endsWith(".qq.com") || host == "open.weixin.qq.com"
                    } else {
                        host == "music.163.com" || host.endsWith(".163.com")
                    }
                    return !allowed
                }

                override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                    failed = false
                    view.evaluateJavascript(FORCE_DESKTOP_JS, null)
                }

                override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                    updateHistory(view)
                }

                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (request.isForMainFrame) failed = true
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    updateHistory(view)
                    view.evaluateJavascript(FORCE_DESKTOP_JS, null)
                    checkLoginCookie()
                }
            }
        }
        webView = view

        val loginUrl = if (isQq) QQ_LOGIN_URL else LOGIN_URL
        val clearCookies = intent.getBooleanExtra(EXTRA_CLEAR_COOKIES, false)
        if (clearCookies) {
            CookieManager.getInstance().removeAllCookies {
                mainHandler.post {
                    if (showSheet && webView === view && !isFinishing && !isDestroyed) {
                        view.loadUrl(loginUrl, DESKTOP_HEADERS)
                    }
                }
            }
        } else {
            view.loadUrl(loginUrl, DESKTOP_HEADERS)
        }
        return view
    }

    private fun updateHistory(view: WebView) {
        canGoBack = view.canGoBack()
        canGoForward = view.canGoForward()
    }

    private fun checkLoginCookie() {
        if (submitted || !showSheet) return
        val currentUrl = webView?.url ?: return
        if (isQq) {
            // Let the OAuth redirect finish writing the music session before returning to the app.
            val page = android.net.Uri.parse(currentUrl)
            if (page.host != "y.qq.com" || page.path?.startsWith("/n/ryqq") != true) return
            val cookie = QqSession.loginCookie(
                listOf("https://y.qq.com", "https://u.y.qq.com", "https://c.y.qq.com").map { origin ->
                    CookieManager.getInstance().getCookie(origin).orEmpty()
                },
            )
            if (QqSession(cookie).hasCredentials) {
                completeLogin(cookie)
            }
            return
        }
        val rawCookies = CookieManager.getInstance().getCookie("https://music.163.com").orEmpty()
            .split(';')
            .map { it.trim() }
            .filter { it.substringBefore('=') in SESSION_COOKIE_KEYS && it.substringAfter('=', "").isNotBlank() }
        val hasMusicU = rawCookies.any { it.substringBefore('=') == "MUSIC_U" }
        val cookie = (if (hasMusicU) rawCookies.filterNot { it.substringBefore('=') == "MUSIC_A" } else rawCookies)
            .joinToString("; ")
        if (hasMusicU) {
            completeLogin(cookie)
        }
    }

    private fun completeLogin(cookie: String) {
        submitted = true
        setResult(RESULT_OK, Intent().putExtra(EXTRA_COOKIE, cookie))
        showSheet = false
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        CookieManager.getInstance().removeAllCookies(null)
        super.onDestroy()
    }
}
