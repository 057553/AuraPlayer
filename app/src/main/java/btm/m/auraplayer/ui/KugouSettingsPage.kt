package btm.m.auraplayer.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import btm.m.auraplayer.AuraViewModel
import btm.m.auraplayer.data.CloudApiException
import btm.m.auraplayer.data.CloudVipInfo
import btm.m.auraplayer.feature.kugou.KugouCookieLogin
import btm.m.auraplayer.feature.kugou.KugouDailyPolicy
import btm.m.auraplayer.feature.kugou.KugouDailyRecord
import btm.m.auraplayer.feature.kugou.KugouDailyStatus
import btm.m.auraplayer.feature.kugou.KugouQrState
import btm.m.auraplayer.playback.StreamQuality
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.basic.Text as MochiText

/** The two official login entries KuGou offers: the website (default) and the QR fallback. */
class KugouLoginLaunchers(val web: () -> Unit, val qr: () -> Unit, val qq: () -> Unit)

/**
 * Holds the "copy the cookie out of any browser" dialog.
 *
 * This is the no-app path: log in on kuGou's own site in any browser (or in the built-in page),
 * copy `document.cookie` / the `KuGoo` fragment, paste it here. No KuGou client, no QR scan.
 */
class KugouPasteLoginState {
    internal val visible: MutableState<Boolean> = mutableStateOf(false)
    internal val text: MutableState<String> = mutableStateOf("")
    fun open() {
        visible.value = true
    }
}

@Composable
fun rememberKugouPasteLoginState(): KugouPasteLoginState = remember { KugouPasteLoginState() }

@Composable
fun KugouPasteLoginSheet(model: AuraViewModel, state: KugouPasteLoginState) {
    val context = LocalContext.current
    AuraInputSheet(
        show = state.visible.value,
        title = tr("kugou_paste_login", "粘贴 Cookie 登录"),
        summary = tr(
            "kugou_paste_summary",
            "任意浏览器登录酷狗后，复制整段 Cookie（或 KuGoo 那一段）粘到这里，不用装酷狗 App，也不用扫码",
        ),
        onDismissRequest = { state.visible.value = false },
        onConfirm = {
            val parsed = KugouCookieLogin.parse(state.text.value)
            if (parsed == null) {
                Toast.makeText(
                    context,
                    tr("kugou_paste_invalid", "没识别到 token / userid，请复制完整的 Cookie 再试"),
                    Toast.LENGTH_SHORT,
                ).show()
            } else {
                state.visible.value = false
                state.text.value = ""
                model.completeKugouLogin(
                    KugouQrState.Authorized(
                        token = parsed.token,
                        userId = parsed.userId,
                        nickname = parsed.nickname,
                        avatar = "",
                        cookie = parsed.cookie,
                    ),
                )
            }
        },
        confirmEnabled = state.text.value.isNotBlank(),
        confirmLabel = tr("login", "登录"),
    ) {
        MochiFormField(
            state.text.value,
            { state.text.value = it },
            modifier = Modifier.fillMaxWidth(),
            label = tr("kugou_cookie", "Cookie"),
            maxLines = 6,
        )
    }
}

private fun openKugouSite(context: Context) {
    runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse("https://www.kugou.com/"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

@Composable
fun rememberKugouLoginLaunchers(model: AuraViewModel): KugouLoginLaunchers {
    val context = LocalContext.current
    val webLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        handleKugouLoginResult(model, result)
    }
    val qrLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        handleKugouLoginResult(model, result)
    }
    val qqLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        handleKugouLoginResult(model, result)
    }
    return remember(model, context, webLauncher, qrLauncher, qqLauncher) {
        KugouLoginLaunchers(
            web = { webLauncher.launch(KugouWebLoginActivity.createIntent(context)) },
            qr = { qrLauncher.launch(KugouLoginActivity.createIntent(context)) },
            qq = { qqLauncher.launch(KugouQqWebLoginActivity.createIntent(context)) },
        )
    }
}

private fun handleKugouLoginResult(model: AuraViewModel, result: ActivityResult) {
    if (result.resultCode != android.app.Activity.RESULT_OK) return
    val data = result.data ?: return
    val token = data.getStringExtra(KugouLoginActivity.EXTRA_TOKEN).orEmpty()
    val userId = data.getLongExtra(KugouLoginActivity.EXTRA_USER_ID, 0L)
    if (token.isBlank() || userId <= 0L) return
    model.completeKugouLogin(
        KugouQrState.Authorized(
            token = token,
            userId = userId,
            nickname = data.getStringExtra(KugouLoginActivity.EXTRA_NICKNAME).orEmpty(),
            avatar = data.getStringExtra(KugouLoginActivity.EXTRA_AVATAR).orEmpty(),
            cookie = data.getStringExtra(OfficialLoginActivity.EXTRA_COOKIE).orEmpty(),
        ),
    )
}

/**
 * KuGou Concept Edition settings: account, the daily reward's current state with a manual retry,
 * and the playback quality the tracker is asked for.
 *
 * Rendered both as 设置 → 云端 → 酷狗音乐概念版 and as the `kugou_settings` page so the two entry
 * points can never drift apart.
 */
@Composable
fun KugouSettingsPage(
    model: AuraViewModel,
    padding: PaddingValues,
    @Suppress("UNUSED_PARAMETER") open: (String) -> Unit,
) {
    val context = LocalContext.current
    val logins = rememberKugouLoginLaunchers(model)
    val paste = rememberKugouPasteLoginState()
    val sms = rememberKugouSmsLoginState()
    LazyColumn(pageContentModifier(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        kugouCloudItems(
            model = model,
            logins = logins,
            onOpenBrowser = { openKugouSite(context) },
            onPasteCookie = paste::open,
            onSmsLogin = sms::open,
        )
    }
    KugouPasteLoginSheet(model, paste)
    KugouSmsLoginSheet(model, sms)
    LaunchedEffect(model.kugouAccount?.userId) {
        if (model.kugouAccount != null && model.kugouDaily == null) model.refreshKugouDaily(manual = false)
    }
}

fun LazyListScope.kugouCloudItems(
    model: AuraViewModel,
    logins: KugouLoginLaunchers,
    onOpenBrowser: () -> Unit,
    onPasteCookie: () -> Unit,
    onSmsLogin: () -> Unit,
) {
    item(key = "kugou_account") {
        val account = model.kugouAccount
        SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 26.dp, insideMargin = PaddingValues(0.dp)) {
            if (account == null) {
                Preference(
                    title = tr("kugou_qq_login", "QQ 扫码登录（推荐）"),
                    summary = tr(
                        "kugou_qq_row",
                        "用 QQ/TIM 扫一扫换酷狗 App 令牌，每日 VIP 领取只认这种令牌；不用装酷狗",
                    ),
                ) { logins.qq() }
                Preference(
                    title = tr("kugou_sms_login", "手机号验证码登录"),
                    summary = tr(
                        "kugou_sms_row",
                        "酷狗短信接口现在要求先过滑动验证（20028），可能发不出码；不行就用 QQ 扫码",
                    ),
                ) { onSmsLogin() }
                Preference(
                    title = tr("kugou_login", "在 App 内打开官网登录"),
                    summary = tr(
                        "kugou_login_summary",
                        "在下面打开的酷狗官网页面用手机号验证码登录，不需要扫码，也不用装酷狗 App",
                    ),
                ) { logins.web() }
                Preference(
                    title = tr("kugou_open_browser", "在浏览器打开酷狗官网"),
                    summary = tr("kugou_open_browser_summary", "登录后回来点「粘贴 Cookie 登录」即可，不用装 App"),
                ) { onOpenBrowser() }
                Preference(
                    title = tr("kugou_paste_login", "粘贴 Cookie 登录"),
                    summary = tr("kugou_paste_login_summary", "把浏览器里酷狗的整段 Cookie 粘进来，直接换成本 App 的登录态"),
                ) { onPasteCookie() }
                Preference(
                    title = tr("kugou_login_qr", "扫码登录（备用）"),
                    summary = tr("kugou_login_qr_summary", "只想用酷狗 App 扫码确认时使用"),
                ) { logins.qr() }
            } else {
                Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Artwork(account.avatar, Modifier.size(60.dp), circular = true)
                    Column(Modifier.padding(start = 16.dp)) {
                        Text(account.nickname)
                        Text("酷狗 ${account.userId}", style = MiuixTheme.textStyles.body2)
                        Text(vipSummary(model.kugouVipInfo), style = MiuixTheme.textStyles.body2)
                    }
                }
                Preference(
                    title = tr("switch_user", "切换账号"),
                    summary = if (model.savedKugouAccounts.size > 1) {
                        tr("kugou_saved_accounts", "已保存 %d 个账号").format(model.savedKugouAccounts.size)
                    } else null,
                ) {
                    val next = model.savedKugouAccounts.firstOrNull { it.userId != account.userId }
                    if (next != null) model.switchKugouAccount(next.userId)
                }
                Preference(
                    title = tr("kugou_qq_login", "QQ 扫码登录（推荐）"),
                    summary = tr("kugou_qq_row_switch", "换成 App 令牌后每日 VIP 领取才可用"),
                ) { logins.qq() }
                Preference(
                    title = tr("kugou_sms_login", "手机号验证码登录"),
                    summary = tr("kugou_sms_row_switch", "酷狗短信接口需要先过滑动验证，通常发不出码"),
                ) { onSmsLogin() }
                Preference(
                    title = tr("kugou_relogin", "重新登录（官网页面）"),
                    summary = tr("kugou_relogin_summary", "在酷狗官网页面重新登录并刷新令牌"),
                ) { logins.web() }
                Preference(title = tr("logout", "退出登录")) { model.logoutKugou() }
                Preference(title = tr("kugou_login_qr_alt", "改用扫码登录"), summary = null) { logins.qr() }
            }
        }
    }
    item(key = "kugou_accounts") {
        val saved = model.savedKugouAccounts
        val currentId = model.kugouAccount?.userId
        if (saved.size > 1) {
            Group(tr("account", "账号")) {
                saved.forEach { account ->
                    Preference(
                        title = account.nickname,
                        summary = if (account.userId == currentId) tr("current_account", "当前账号")
                        else "酷狗 ${account.userId}",
                    ) { model.switchKugouAccount(account.userId) }
                    if (account.userId != currentId) {
                        Preference(title = tr("delete_account", "删除该账号")) { model.deleteKugouAccount(account.userId) }
                    }
                }
            }
        }
    }
    item(key = "kugou_daily") {
        val account = model.kugouAccount
        Group(tr("kugou_daily_reward", "每日概念版 VIP")) {
            val record = model.kugouDaily
            val today = KugouDailyPolicy.dayKeyNow()
            Preference(
                title = tr("kugou_daily_status", "今日领取状态"),
                summary = when {
                    account == null -> tr("kugou_daily_login_first", "登录后自动领取")
                    model.kugouDailyRunning -> tr("kugou_daily_running", "正在领取…")
                    record == null || record.day != today -> tr("kugou_daily_pending", "今天尚未领取，打开 App 时会自动执行")
                    else -> record.summary()
                },
            ) {
                if (account != null) model.refreshKugouDaily(manual = true)
            }
            Preference(
                title = tr("kugou_daily_retry", "手动重试"),
                summary = tr("kugou_daily_retry_summary", "自动领取失败或当天未成功时使用；风控拦截需要稍后重试"),
            ) {
                if (account != null) model.refreshKugouDaily(manual = true)
            }
        }
    }
    item(key = "kugou_quality") {
        Group(tr("flow_and_cache", "流量与缓存")) {
            val qualities = listOf(
                StreamQuality.STANDARD,
                StreamQuality.HIGHER,
                StreamQuality.HIGH,
                StreamQuality.LOSSLESS,
                StreamQuality.HIRES,
                StreamQuality.MASTER,
            )
            val labels = listOf(
                tr("quality_standard", "标准"),
                tr("kugou_quality_higher", "较高 192k"),
                tr("kugou_quality_high", "高品质 320k"),
                tr("quality_lossless", "无损 FLAC"),
                tr("quality_hires", "Hi-Res"),
                tr("kugou_quality_master", "臻品母带"),
            )
            GlassDropdownPreference(
                title = tr("default_playback_quality", "默认播放音质"),
                items = labels,
                selectedIndex = qualities.indexOf(model.kugouQuality()).coerceAtLeast(0),
                backdrop = LocalToolbarBackdrop.current,
            ) { index -> model.changeKugouQuality(qualities[index]) }
            Text(
                text = tr(
                    "kugou_quality_summary",
                    "VIP 有效时按所选档位取链；VIP 失效时服务端自动降级为免费音质",
                ),
                style = MiuixTheme.textStyles.body2,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
        }
    }
    item(key = "kugou_notice") {
        SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 26.dp, insideMargin = PaddingValues(0.dp)) {
            Text(
                text = tr(
                    "kugou_daily_notice",
                    "登录用的是酷狗官网自己的页面，App 不接触账号密码；领取按账号与北京时间日期幂等执行，当天不会重复请求，遇到验证码或风控会停止自动流程并提示手动处理。",
                ),
                style = MiuixTheme.textStyles.body2,
                modifier = Modifier.padding(20.dp),
            )
        }
    }
}

private fun vipSummary(info: CloudVipInfo): String =
    if (info.active) "${info.label.ifBlank { "VIP" }} · ${tr("active", "生效中")}" else tr("kugou_no_vip", "概念版 VIP 未生效")

private fun KugouDailyRecord.summary(): String {
    fun status(value: KugouDailyStatus): String = when (value) {
        KugouDailyStatus.DONE -> tr("kugou_status_done", "已领取")
        KugouDailyStatus.ALREADY -> tr("kugou_status_already", "今日已领取")
        KugouDailyStatus.FAILED -> tr("kugou_status_failed", "失败")
        KugouDailyStatus.BLOCKED -> tr("kugou_status_manual", "需要手动验证")
        KugouDailyStatus.SKIPPED -> tr("kugou_status_skipped", "已跳过")
        KugouDailyStatus.PENDING -> tr("kugou_status_pending", "未执行")
    }
    val base = "${tr("kugou_sign", "签到")}：${status(sign)} · VIP：${status(vip)}"
    return if (message.isBlank()) base else "$base\n$message"
}

/**
 * The app-token login: KuGou's own SMS endpoint.
 *
 * The reward endpoints (`youth/...`) only honour a token minted by the client login; a token copied
 * out of the website is rejected with `51002`. This sheet therefore asks for 手机号 + 短信验证码 and
 * logs in exactly the way the Concept Edition app does — no password is stored, no app installed.
 */
class KugouSmsLoginState {
    internal val visible: MutableState<Boolean> = mutableStateOf(false)
    internal val mobile: MutableState<String> = mutableStateOf("")
    internal val code: MutableState<String> = mutableStateOf("")
    internal val busy: MutableState<Boolean> = mutableStateOf(false)
    internal val message: MutableState<String> = mutableStateOf("")
    fun open() {
        visible.value = true
    }
}

@Composable
fun rememberKugouSmsLoginState(): KugouSmsLoginState = remember { KugouSmsLoginState() }

@Composable
fun KugouSmsLoginSheet(model: AuraViewModel, state: KugouSmsLoginState) {
    val scope = rememberCoroutineScope()
    fun report(error: Throwable) {
        state.message.value = when (error) {
            is CloudApiException -> error.message.orEmpty().ifBlank { "登录失败（${error.status}）" }
            else -> error.message.orEmpty().ifBlank { "登录失败" }
        }
    }
    AuraInputSheet(
        show = state.visible.value,
        title = tr("kugou_sms_login", "手机号验证码登录"),
        summary = tr(
            "kugou_sms_login_summary",
            "走酷狗 App 自己的短信登录，拿到的是 App 令牌；每日 VIP 领取只认这个令牌，网页令牌会被拒",
        ),
        onDismissRequest = { if (!state.busy.value) state.visible.value = false },
        onConfirm = {
            val mobile = state.mobile.value.trim()
            val code = state.code.value.trim()
            if (mobile.length < 6 || code.length < 4) {
                state.message.value = tr("kugou_sms_incomplete", "请填写手机号与验证码")
            } else {
                scope.launch {
                    state.busy.value = true
                    state.message.value = ""
                    runCatching { model.app.kugouClient.loginByCode(mobile, code) }
                        .onSuccess { account ->
                            state.visible.value = false
                            state.mobile.value = ""
                            state.code.value = ""
                            model.completeKugouLogin(
                                KugouQrState.Authorized(
                                    token = account.token,
                                    userId = account.userId,
                                    nickname = account.nickname,
                                    avatar = account.avatar,
                                ),
                            )
                        }
                        .onFailure(::report)
                    state.busy.value = false
                }
            }
        },
        confirmEnabled = !state.busy.value,
        confirmLabel = tr("login", "登录"),
        dismissEnabled = !state.busy.value,
    ) {
        MochiFormField(
            state.mobile.value,
            { state.mobile.value = it.filter(Char::isDigit).take(11) },
            modifier = Modifier.fillMaxWidth(),
            label = tr("phone", "手机号"),
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
        )
        MochiButton(
            onClick = {
                val mobile = state.mobile.value.trim()
                if (mobile.length < 6) {
                    state.message.value = tr("kugou_sms_need_mobile", "先填写手机号")
                } else {
                    scope.launch {
                        state.busy.value = true
                        state.message.value = ""
                        runCatching { model.app.kugouClient.sendLoginCode(mobile) }
                            .onSuccess { state.message.value = tr("kugou_sms_sent", "验证码已发送，请查收短信") }
                            .onFailure(::report)
                        state.busy.value = false
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = !state.busy.value && state.mobile.value.length >= 6,
            style = MochiButtonStyle.Tonal,
        ) {
            MochiText(tr("send_captcha", "获取验证码"))
        }
        MochiFormField(
            state.code.value,
            { state.code.value = it.filter(Char::isDigit).take(8) },
            modifier = Modifier.fillMaxWidth(),
            label = tr("captcha", "验证码"),
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
        if (state.message.value.isNotBlank()) {
            Text(
                text = state.message.value,
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
        Text(
            text = tr(
                "kugou_sms_notice",
                "验证码只用于这一次换取令牌，App 不保存密码；接口是酷狗官方 login.user.kugou.com",
            ),
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}
