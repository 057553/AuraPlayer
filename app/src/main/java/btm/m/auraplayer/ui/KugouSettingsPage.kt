package btm.m.auraplayer.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import btm.m.auraplayer.AuraViewModel
import btm.m.auraplayer.data.CloudVipInfo
import btm.m.auraplayer.feature.kugou.KugouDailyPolicy
import btm.m.auraplayer.feature.kugou.KugouDailyRecord
import btm.m.auraplayer.feature.kugou.KugouDailyStatus
import btm.m.auraplayer.playback.StreamQuality
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * KuGou Concept Edition settings: account, the daily reward's current state with a manual retry,
 * and the playback quality the tracker is asked for. Reached from 设置 → 云端 → 通用.
 */
@Composable
fun KugouSettingsPage(
    model: AuraViewModel,
    padding: PaddingValues,
    @Suppress("UNUSED_PARAMETER") open: (String) -> Unit,
) {
    val context = LocalContext.current
    val account = model.kugouAccount
    val loginLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            val token = result.data?.getStringExtra(KugouLoginActivity.EXTRA_TOKEN).orEmpty()
            val userId = result.data?.getLongExtra(KugouLoginActivity.EXTRA_USER_ID, 0L) ?: 0L
            if (token.isNotBlank() && userId > 0L) {
                model.completeKugouLogin(
                    btm.m.auraplayer.feature.kugou.KugouQrState.Authorized(
                        token = token,
                        userId = userId,
                        nickname = result.data?.getStringExtra(KugouLoginActivity.EXTRA_NICKNAME).orEmpty(),
                        avatar = result.data?.getStringExtra(KugouLoginActivity.EXTRA_AVATAR).orEmpty(),
                    ),
                )
            }
        }
    }
    LazyColumn(pageContentModifier(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item(key = "kugou_account") {
            SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 26.dp, insideMargin = PaddingValues(0.dp)) {
                if (account == null) {
                    Preference(
                        title = tr("kugou_login", "酷狗概念版登录"),
                        summary = tr("kugou_login_summary", "App 内生成二维码，用酷狗概念版扫码确认，无需服务器或手动 Cookie"),
                    ) { loginLauncher.launch(KugouLoginActivity.createIntent(context)) }
                } else {
                    Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                        Artwork(account.avatar, Modifier.size(60.dp), circular = true)
                        Column(Modifier.padding(start = 16.dp)) {
                            Text(account.nickname)
                            Text("酷狗 ${account.userId}", style = MiuixTheme.textStyles.body2)
                            Text(vipSummary(model.kugouVipInfo), style = MiuixTheme.textStyles.body2)
                        }
                    }
                    ArrowPreference(
                        title = tr("switch_user", "切换账号"),
                        summary = if (model.savedKugouAccounts.size > 1) {
                            tr("kugou_saved_accounts", "已保存 %d 个账号").format(model.savedKugouAccounts.size)
                        } else null,
                    ) {
                        val next = model.savedKugouAccounts.firstOrNull { it.userId != account.userId }
                        if (next != null) model.switchKugouAccount(next.userId)
                    }
                    Preference(title = tr("kugou_relogin", "重新扫码登录")) {
                        loginLauncher.launch(KugouLoginActivity.createIntent(context))
                    }
                    Preference(title = tr("logout", "退出登录")) { model.logoutKugou() }
                }
            }
        }
        if (model.savedKugouAccounts.size > 1) {
            item(key = "kugou_accounts") {
                Group(tr("account", "账号")) {
                    model.savedKugouAccounts.forEach { saved ->
                        Preference(
                            title = saved.nickname,
                            summary = if (saved.userId == account?.userId) tr("current_account", "当前账号")
                            else "酷狗 ${saved.userId}",
                        ) { model.switchKugouAccount(saved.userId) }
                        if (saved.userId != account?.userId) {
                            Preference(title = tr("delete_account", "删除该账号")) { model.deleteKugouAccount(saved.userId) }
                        }
                    }
                }
            }
        }
        item(key = "kugou_daily") {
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
                        "领取按账号与北京时间日期幂等执行，当天不会重复请求；遇到验证码或风控会停止自动流程并提示手动处理。",
                    ),
                    style = MiuixTheme.textStyles.body2,
                    modifier = Modifier.padding(20.dp),
                )
            }
        }
    }
    LaunchedEffect(account?.userId) {
        if (account != null && model.kugouDaily == null) model.refreshKugouDaily(manual = false)
    }
}

private fun vipSummary(info: CloudVipInfo): String =
    if (info.active) "${info.label.ifBlank { "VIP" }} · ${tr("active", "生效中")}" else tr("kugou_no_vip", "概念版 VIP 未生效")

private fun KugouDailyRecord.summary(): String {
    fun status(value: KugouDailyStatus): String = when (value) {
        KugouDailyStatus.DONE -> tr("kugou_status_done", "已领取")
        KugouDailyStatus.ALREADY -> tr("kugou_status_already", "今日已领取")
        KugouDailyStatus.FAILED -> tr("kugou_status_failed", "失败")
        KugouDailyStatus.BLOCKED -> tr("kugou_status_blocked", "需要手动验证")
        KugouDailyStatus.SKIPPED -> tr("kugou_status_skipped", "已跳过")
        KugouDailyStatus.PENDING -> tr("kugou_status_pending", "未执行")
    }
    val base = "${tr("kugou_sign", "签到")}：${status(sign)} · VIP：${status(vip)}"
    return if (message.isBlank()) base else "$base\n$message"
}
