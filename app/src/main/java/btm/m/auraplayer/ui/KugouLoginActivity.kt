package btm.m.auraplayer.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import btm.m.auraplayer.AuraApplication
import btm.m.auraplayer.feature.kugou.KugouApi
import btm.m.auraplayer.feature.kugou.KugouQrState
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * KuGou Concept Edition QR login.
 *
 * The app never embeds a KuGou login page: it asks the login service for a QR key, renders the
 * official H5 login URL as a QR code, and polls until the user confirms in the KuGou app. The
 * authorised token is returned through the activity result, exactly like the NetEase/QQ web login.
 */
class KugouLoginActivity : androidx.activity.ComponentActivity() {

    companion object {
        const val EXTRA_TOKEN = "kugou_token"
        const val EXTRA_USER_ID = "kugou_user_id"
        const val EXTRA_NICKNAME = "kugou_nickname"
        const val EXTRA_AVATAR = "kugou_avatar"

        private const val POLL_MS = 1500L
        private const val MAX_REGENERATIONS = 4

        fun createIntent(context: Context): Intent = Intent(context, KugouLoginActivity::class.java)
    }

    private lateinit var api: KugouApi
    private lateinit var image: ImageView
    private lateinit var status: TextView
    private lateinit var retry: Button
    private var pollJob: Job? = null
    private var key: String? = null
    private var generations = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as AuraApplication
        api = KugouApi(token = { "" }, account = { null }, device = { app.kugouDevice.device() })
        setContentView(buildContentView())
        requestKey()
    }

    override fun onStart() {
        super.onStart()
        if (pollJob?.isActive != true) requestKey()
    }

    override fun onStop() {
        pollJob?.cancel()
        pollJob = null
        super.onStop()
    }

    private fun buildContentView(): LinearLayout {
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Color.parseColor("#101014"))
            setPadding(dp(28), dp(40), dp(28), dp(32))
        }
        root.addView(TextView(this).apply {
            text = "登录酷狗概念版"
            setTextColor(Color.WHITE)
            textSize = 22f
            gravity = Gravity.CENTER
        })
        root.addView(TextView(this).apply {
            text = "打开酷狗概念版 App，扫描下方二维码并确认登录"
            setTextColor(Color.parseColor("#B9B9C3"))
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, dp(24))
        })
        image = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(240), dp(240))
            setBackgroundColor(Color.WHITE)
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        root.addView(image)
        status = TextView(this).apply {
            text = "正在生成二维码…"
            setTextColor(Color.parseColor("#B9B9C3"))
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, dp(20), 0, dp(12))
        }
        root.addView(status)
        retry = Button(this).apply {
            text = "重新生成二维码"
            isAllCaps = false
            visibility = Button.GONE
            setOnClickListener {
                generations = 0
                requestKey()
            }
        }
        root.addView(retry, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(TextView(this).apply {
            text = "二维码由酷狗官方登录服务签发，App 不保存你的密码"
            setTextColor(Color.parseColor("#7C7C86"))
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(0, dp(28), 0, 0)
        })
        return root
    }

    private fun requestKey() {
        pollJob?.cancel()
        retry.visibility = Button.GONE
        status.text = "正在生成二维码…"
        pollJob = lifecycleScope.launch {
            val created = runCatching { api.qrCreate() }.getOrNull()
            if (created == null) {
                fail("二维码生成失败，请检查网络后重试")
                return@launch
            }
            key = created.key
            image.setImageBitmap(qrBitmap(created.url))
            status.text = "等待使用酷狗概念版扫码…"
            while (isActive) {
                delay(POLL_MS)
                when (val state = runCatching { api.qrCheck(created.key) }.getOrNull()) {
                    null -> Unit
                    KugouQrState.Waiting -> status.text = "等待使用酷狗概念版扫码…"
                    KugouQrState.Scanned -> status.text = "已扫码，请在手机上确认登录"
                    KugouQrState.Expired -> {
                        if (generations++ < MAX_REGENERATIONS) {
                            status.text = "二维码已过期，正在重新生成…"
                            requestKey()
                        } else {
                            fail("二维码已过期，请重试")
                        }
                        return@launch
                    }
                    is KugouQrState.Authorized -> {
                        setResult(
                            Activity.RESULT_OK,
                            Intent()
                                .putExtra(EXTRA_TOKEN, state.token)
                                .putExtra(EXTRA_USER_ID, state.userId)
                                .putExtra(EXTRA_NICKNAME, state.nickname)
                                .putExtra(EXTRA_AVATAR, state.avatar),
                        )
                        finish()
                        return@launch
                    }
                }
            }
        }
    }

    private fun fail(message: String) {
        status.text = message
        retry.visibility = Button.VISIBLE
    }

    private fun qrBitmap(content: String): Bitmap {
        val size = 640
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size)
        val pixels = IntArray(size * size)
        for (y in 0 until size) {
            for (x in 0 until size) {
                pixels[y * size + x] = if (matrix[x, y]) Color.BLACK else Color.WHITE
            }
        }
        return Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, size, 0, 0, size, size)
        }
    }
}
