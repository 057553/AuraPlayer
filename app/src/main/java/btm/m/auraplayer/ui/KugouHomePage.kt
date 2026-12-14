package btm.m.auraplayer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import btm.m.auraplayer.AuraViewModel
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * The KuGou Concept Edition home. It is the third entry of 设置 → 云端 → 通用 → 首页内容, and
 * mirrors what the NetEase and QQ homes offer at the same position: the account, today's
 * recommendations, editorial playlists and the charts.
 */
@Composable
fun KugouHomePage(
    model: AuraViewModel,
    padding: PaddingValues,
    login: () -> Unit,
    immersiveTopPadding: androidx.compose.ui.unit.Dp = 0.dp,
) {
    val account = model.kugouAccount
    LaunchedEffect(account?.userId) {
        if (model.kugouPlaylists.isEmpty() && model.kugouRecommended.isEmpty() && !model.kugouLoading) {
            model.refreshKugou()
        }
    }
    LazyColumn(
        pageContentModifier(),
        contentPadding = PaddingValues(
            top = padding.calculateTopPadding() + immersiveTopPadding,
            bottom = padding.calculateBottomPadding(),
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "kugou_home_account") {
            SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 26.dp, insideMargin = PaddingValues(0.dp)) {
                if (account == null) {
                    Preference(
                        title = tr("kugou_login", "酷狗概念版登录"),
                        summary = tr("kugou_login_summary", "App 内生成二维码，用酷狗概念版扫码确认"),
                    ) { login() }
                } else {
                    Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                        Artwork(account.avatar, Modifier.size(56.dp), circular = true)
                        Column(Modifier.padding(start = 16.dp)) {
                            Text(account.nickname)
                            Text(
                                if (model.kugouVipInfo.active) "${model.kugouVipInfo.label} · ${tr("active", "生效中")}"
                                else tr("kugou_no_vip", "概念版 VIP 未生效"),
                                style = MiuixTheme.textStyles.body2,
                            )
                        }
                    }
                }
            }
        }
        if (model.kugouDailySongs.isNotEmpty()) {
            item(key = "kugou_home_daily") {
                Group(tr("daily_recommend", "每日推荐")) {
                    model.kugouDailySongs.take(8).forEachIndexed { index, song ->
                        Preference(
                            title = song.title,
                            summary = listOf(song.artist, song.album).filter { it.isNotBlank() }.joinToString(" · "),
                        ) { model.play(model.kugouDailySongs, index) }
                    }
                }
            }
        }
        if (model.kugouRecommended.isNotEmpty()) {
            item(key = "kugou_home_recommended") {
                Group(tr("recommended_playlists", "推荐歌单")) {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(model.kugouRecommended.take(12), key = { it.id }) { playlist ->
                            Column(Modifier.width(132.dp).clickable { model.openCloudPlaylist(playlist) }) {
                                Artwork(playlist.artwork, Modifier.size(132.dp), cornerRadius = 16.dp)
                                Text(playlist.name, style = MiuixTheme.textStyles.body1, maxLines = 2)
                                Text(
                                    tr("song_count", "%d 首歌曲").format(playlist.count),
                                    style = MiuixTheme.textStyles.body2,
                                )
                            }
                        }
                    }
                    model.kugouRecommended.take(6).forEach { playlist ->
                        Preference(title = playlist.name, summary = tr("open_playlist", "打开歌单")) {
                            model.openCloudPlaylist(playlist)
                        }
                    }
                }
            }
        }
        if (model.kugouRanks.isNotEmpty()) {
            item(key = "kugou_home_ranks") {
                Group(tr("charts", "排行榜")) {
                    model.kugouRanks.take(8).forEach { rank ->
                        Preference(title = rank.name, summary = tr("open_playlist", "打开歌单")) {
                            model.openCloudPlaylist(rank)
                        }
                    }
                }
            }
        }
        if (account != null && model.kugouPlaylists.isNotEmpty()) {
            item(key = "kugou_home_mine") {
                Group(tr("my_playlists", "我的歌单")) {
                    model.kugouPlaylists.forEach { playlist ->
                        Preference(title = playlist.name, summary = tr("song_count", "%d 首歌曲").format(playlist.count)) {
                            model.openCloudPlaylist(playlist)
                        }
                    }
                }
            }
        }
        if (model.kugouFailed) {
            item(key = "kugou_home_failed") {
                Text(
                    text = model.kugouMessage.ifBlank { tr("kugou_request_failed", "酷狗概念版请求失败，请检查网络或重新登录") },
                    style = MiuixTheme.textStyles.body2,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
            }
        }
    }
}
