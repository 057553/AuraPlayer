package btm.m.auraplayer.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Bundle
import android.util.Base64
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import btm.m.auraplayer.AuraApplication
import btm.m.auraplayer.feature.kugou.KugouApi
import btm.m.auraplayer.feature.kugou.KugouQrState
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * QQ open-platform scan login, used only to obtain a KuGou **App** token.
 *
 * The daily Concept Edition reward rejects website tokens with 51002, and KuGou's own SMS endpoint
 * is captcha-gated (20028 + `ssa-code`). QQ login is the remaining path that yields an app token
 * without installing the KuGou client: the user scans with QQ (or confirms on it), the QQ ticket is
 * traded for a KuGou session through `/v6/login_by_openplat`.
 */
class KugouQqLoginActivity : ComponentActivity() {

    companion object {
        private const val POLL_MS = 2000L
        private const val MAX_REGENERATIONS = 3

        fun createIntent(context: Context): Intent = Intent(context, KugouQqLoginActivity::class.java)
    }

    private lateinit var api: KugouApi
    private lateinit var image: ImageView
    private lateinit var status: TextView
    private lateinit var retry: Button
    private var pollJob: Job? = null
    private var session: KugouApi.KugouQqLogin? = null
    private var generations = 0
    private var finished = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as AuraApplication
        api = app.kugouClient
        setContentView(buildContentView())
        requestCode()
    }

    override fun onStop() {
        pollJob?.cancel()
        pollJob = null
        super.onStop()
    }

    override fun onDestroy() {
        finished = true
        super.onDestroy()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun buildContentView(): LinearLayout {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Color.parseColor("#101014"))
            setPadding(dp(24), dp(36), dp(24), dp(28))
        }
        root.addView(
            TextView(this).apply {
                text = "QQ 扫码登录（拿 App 令牌）"
                setTextColor(Color.WHITE)
                textSize = 20f
                gravity = Gravity.CENTER
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        root.addView(
            TextView(this).apply {
                text = "用 QQ 或 TIM 扫一扫；登录后自动返回。不需要安装酷狗 App，也不需要手机验证码"
                setTextColor(Color.parseColor("#B9B9C3"))
                textSize = 13f
                gravity = Gravity.CENTER
                setPadding(0, dp(10), 0, dp(16))
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        image = ImageView(this).apply {
            setBackgroundColor(Color.WHITE)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        root.addView(
            image,
            LinearLayout.LayoutParams(dp(260), dp(260)).apply { gravity = Gravity.CENTER_HORIZONTAL },
        )
        status = TextView(this).apply {
            text = "正在向 QQ 申请二维码…"
            setTextColor(Color.parseColor("#B9B9C3"))
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(0, dp(16), 0, dp(8))
        }
        root.addView(status)
        retry = Button(this).apply {
            text = "重新生成二维码"
            setOnClickListener { requestCode() }
        }
        root.addView(retry)
        return root
    }

    private fun log(line: String) {
        android.util.Log.d("KugouQq", line)
        runCatching {
            java.io.File(filesDir, "kugou-qq.log").appendText("${System.currentTimeMillis()} $line\n")
        }
    }

    private fun requestCode() {
        if (finished) return
        pollJob?.cancel()
        status.text = "正在向 QQ 申请二维码…"
        retry.isEnabled = false
        pollJob = lifecycleScope.launch {
            while (!finished) {
                val qr = runCatching { api.qqQrCreate() }.getOrElse { error ->
                    log("create failed: ${error.message}")
                    status.text = "二维码申请失败：${error.message.orEmpty().ifBlank { "网络错误" }}"
                    retry.isEnabled = true
                    return@launch
                }
                session = qr
                log("create ok qrsig=${qr.qrsig.take(6)}…")
                val bytes = runCatching { Base64.decode(qr.imageBase64, Base64.DEFAULT) }.getOrNull()
                val bitmap = bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                image.setImageBitmap(bitmap)
                status.text = "请用 QQ 扫码，扫码后在手机上确认"
                retry.isEnabled = true

                var regenerate = false
                var failures = 0
                while (!finished && !regenerate) {
                    val result = runCatching { api.qqQrCheck(qr) }
                    val state = result.getOrNull()
                    result.exceptionOrNull()?.let { error ->
                        failures++
                        log("check failed($failures): ${error.message}")
                        status.text = "登录未完成：${error.message.orEmpty().ifBlank { "未知错误" }}（继续等待扫码）"
                        if (failures >= 5) {
                            status.text = "多次失败：${error.message.orEmpty()}，请点下方按钮重试"
                            retry.isEnabled = true
                            return@launch
                        }
                    }
                    when (state) {
                        is KugouQrState.Authorized -> {
                            log("authorized uid=${state.userId}")
                            complete(state)
                            return@launch
                        }
                        is KugouQrState.Scanned -> {
                            status.text = "已扫码，请在 QQ 里确认登录"
                            log("scanned")
                        }
                        is KugouQrState.Expired -> regenerate = true
                        else -> Unit
                    }
                    delay(POLL_MS)
                }
                generations++
                if (generations > MAX_REGENERATIONS) {
                    status.text = "二维码多次过期，请点下方按钮重试"
                    retry.isEnabled = true
                    return@launch
                }
                status.text = "二维码已过期，正在重新生成…"
            }
        }
    }

    private fun complete(state: KugouQrState.Authorized) {
        if (finished) return
        finished = true
        setResult(
            Activity.RESULT_OK,
            Intent()
                .putExtra(KugouLoginActivity.EXTRA_TOKEN, state.token)
                .putExtra(KugouLoginActivity.EXTRA_USER_ID, state.userId)
                .putExtra(KugouLoginActivity.EXTRA_NICKNAME, state.nickname)
                .putExtra(KugouLoginActivity.EXTRA_AVATAR, state.avatar)
                .putExtra(OfficialLoginActivity.EXTRA_COOKIE, state.cookie),
        )
        finish()
    }
}
