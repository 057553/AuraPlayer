// SPDX-License-Identifier: AGPL-3.0-or-later
@file:Suppress("INVISIBLE_REFERENCE", "INVISIBLE_MEMBER")

package btm.m.auraplayer.ui

import android.app.Activity
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberOverscrollEffect
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import btm.m.auraplayer.AuraViewModel
import btm.m.auraplayer.data.HomeBannerTarget
import btm.m.auraplayer.data.HomeSectionTarget
import btm.m.auraplayer.data.InstalledWorkshopPlugin
import btm.m.auraplayer.data.LocalBannerStyle
import btm.m.auraplayer.data.MusicCollection
import btm.m.auraplayer.data.WorkshopClient
import btm.m.auraplayer.data.WorkshopHomeContent
import btm.m.auraplayer.data.WorkshopSourceProtocol
import btm.m.auraplayer.data.WorkshopTrackResult
import btm.m.auraplayer.ui.player.LocalSongActions
import btm.m.auraplayer.ui.player.SongActionRequest
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.More
import top.yukonga.miuix.kmp.icon.symbol.Music1
import top.yukonga.miuix.kmp.icon.symbol.Refresh
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.basic.Text as MochiText
import ui.feice.mochi.icons.MochiIconStyle
import ui.feice.mochi.icons.MochiIonicon

@Composable
internal fun WorkshopSourceHomePage(
    model: AuraViewModel,
    plugin: InstalledWorkshopPlugin,
    padding: PaddingValues,
    immersiveTopPadding: Dp = 0.dp,
) {
    val source = plugin.manifest.sourcePayload ?: return
    val context = LocalContext.current
    val workshopStore = model.app.workshop
    val settings = model.settings.value
    val scope = rememberCoroutineScope()
    val layout = LocalAuraLayout.current
    val pageMargin = layout.pageMargin
    val scheme = MiuixTheme.colorScheme
    val backdrop = LocalToolbarBackdrop.current
    val showSongActions = LocalSongActions.current
    val lang = I18n.language
    val isQishui = source.protocol == WorkshopSourceProtocol.QISHUI_BUILTIN

    // Align Home Banner & Immersive Pull with CloudHomePage (NetEase)
    val bannerSource = settings.effectiveBannerTarget(HomeBannerTarget.NETEASE)
    val bannerConfig = settings.bannerConfig(bannerSource)
    val profile = homeBannerProfile(model, bannerSource)
    val styleConfig = bannerConfig.styleConfig(bannerConfig.style)
    val immersiveBanner = (bannerConfig.style == LocalBannerStyle.IMMERSIVE ||
        bannerConfig.style == LocalBannerStyle.IMMERSIVE_GLASS) && immersiveTopPadding > 0.dp
    val itemHorizontalPadding = if (immersiveBanner) pageMargin else 0.dp
    val rowContentPadding = if (immersiveBanner) PaddingValues(horizontal = pageMargin) else PaddingValues(0.dp)
    val immersivePull = rememberImmersiveHomePullState(enabled = immersiveBanner)

    val pluginId = plugin.manifest.id
    val workshopState by workshopStore.state.collectAsState()
    val credentialRevision = workshopState.sourceConfigRevisions[pluginId] ?: 0L
    val creds = remember(pluginId, credentialRevision) { workshopStore.getSourceCredentials(pluginId) }

    var content by remember(source, creds) { mutableStateOf(WorkshopHomeContent()) }
    var loading by remember(source, creds) { mutableStateOf(true) }
    var error by remember(source, creds) { mutableStateOf<String?>(null) }
    var showExplorerSheet by remember(pluginId) { mutableStateOf(false) }
    var refreshNonce by remember(pluginId) { mutableIntStateOf(0) }
    var singlesShuffleSeed by remember { mutableIntStateOf(0) }

    fun openTracks(id: String, title: String, subtitle: String, artwork: String, tracks: List<WorkshopTrackResult>) {
        model.openCollection(MusicCollection(
            key = "workshop:$pluginId:$id",
            title = title,
            subtitle = subtitle,
            artwork = artwork,
            songs = tracks.map { it.toSong(pluginId) }.distinctBy { it.key },
        ))
    }

    val officialLoginLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val capturedCookie = result.data?.getStringExtra(OfficialLoginActivity.EXTRA_COOKIE).orEmpty()
            if (capturedCookie.isNotBlank()) {
                scope.launch {
                    val account = runCatching { WorkshopClient.verifyQishuiCookie(capturedCookie) }.getOrNull()
                    workshopStore.saveSourceCredentials(
                        plugin.manifest.id,
                        creds.copy(
                            cookie = capturedCookie,
                            accountName = account?.nickname.orEmpty().ifBlank { "汽水音乐用户" },
                            accountId = account?.accountId.orEmpty(),
                        ),
                    )
                }
            }
        }
    }

    val configurationRequired = tr("workshop_source_not_configured", "尚未配置服务器地址，请前往「设置 → Aura 工坊」填写连接配置")
    val requestFailed = tr("workshop_sync_error_short", "同步失败，点击重试")
    LaunchedEffect(source, creds, credentialRevision, refreshNonce) {
        loading = true
        error = null
        try {
            content = WorkshopClient.fetchSourceHomeContent(source, creds)
        } catch (err: CancellationException) {
            throw err
        } catch (err: Exception) {
            error = when (err.message) {
                "SOURCE_URL_REQUIRED", "SOURCE_CONFIG_REQUIRED" -> configurationRequired
                else -> requestFailed
            }
        } finally {
            loading = false
        }
    }

    // Align Home Section Ordering with Settings -> 首页排序 (HomeSectionTarget.NETEASE)
    val homeLayout = settings.homeLayout(HomeSectionTarget.NETEASE)
    val renderedSections = remember(homeLayout, content) {
        homeLayout.order.filter { sectionId ->
            if (sectionId in homeLayout.hidden) return@filter false
            when (sectionId) {
                "daily_radar" -> content.dailyTracks.isNotEmpty()
                "singles" -> content.singleTracks.isNotEmpty()
                "recommend" -> content.playlists.isNotEmpty()
                "charts" -> content.charts.isNotEmpty()
                else -> false
            }
        }
    }

    val displayedSingles = remember(content.singleTracks, singlesShuffleSeed) {
        if (singlesShuffleSeed == 0) content.singleTracks
        else content.singleTracks.shuffled(kotlin.random.Random(singlesShuffleSeed))
    }

    val loggedIn = creds.cookie.isNotBlank()
    val bannerDisplayName = if (isQishui && loggedIn && creds.accountName.isNotBlank()) {
        creds.accountName
    } else {
        profile.name.ifBlank { plugin.manifest.localizedName(lang) }
    }
    val bannerSignature = when {
        creds.baseUrl.isNotBlank() -> "${plugin.manifest.localizedName(lang)} · ${tr("workshop_mode_custom", "自建 API")}"
        isQishui && loggedIn && creds.accountId.isNotBlank() -> "${plugin.manifest.localizedName(lang)} · UID ${creds.accountId}"
        else -> profile.signature.ifBlank { plugin.manifest.localizedName(lang) }
    }

    val effectivePadding = if (immersiveBanner) {
        padding
    } else {
        PaddingValues(
            start = pageMargin,
            end = pageMargin,
            top = padding.calculateTopPadding(),
            bottom = padding.calculateBottomPadding(),
        )
    }

    LazyColumn(
        modifier = pageContentModifier(),
        contentPadding = effectivePadding,
        verticalArrangement = Arrangement.spacedBy(18.dp),
        overscrollEffect = immersivePull?.overscrollEffect ?: rememberOverscrollEffect(),
    ) {
        // 1. 首页横幅 (Aligned with NetEase CloudHomePage)
        item("welcome") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (profile.isVisible(bannerConfig.style)) {
                    HomeProfileHeader(
                        avatarUri = profile.avatar,
                        displayName = bannerDisplayName,
                        signature = bannerSignature,
                        bannerStyle = bannerConfig.style,
                        bannerUri = bannerConfig.imagePath,
                        styleConfig = styleConfig,
                        immersiveTopPadding = immersiveTopPadding,
                        pageMargin = pageMargin,
                        motionPlayMode = bannerConfig.motionPlayMode,
                        pullState = immersivePull,
                        onClick = {
                            if (isQishui && !loggedIn && creds.baseUrl.isBlank()) {
                                officialLoginLauncher.launch(
                                    OfficialLoginActivity.createIntent(context, clearCookies = false, provider = "qishui"),
                                )
                            } else {
                                showExplorerSheet = true
                            }
                        },
                    )
                }
                if (isQishui && !loggedIn && creds.baseUrl.isBlank()) {
                    Box(Modifier.padding(horizontal = itemHorizontalPadding)) {
                        SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 26.dp, insideMargin = PaddingValues(0.dp)) {
                            Preference(
                                title = tr("qishui_official_login", "汽水音乐官方登录"),
                                summary = tr("workshop_home_tap_to_login", "点击登录汽水音乐账号，或直接检索与试听"),
                            ) {
                                officialLoginLauncher.launch(
                                    OfficialLoginActivity.createIntent(context, clearCookies = false, provider = "qishui"),
                                )
                            }
                        }
                    }
                }
            }
        }

        item("source_explorer") {
            Box(Modifier.padding(horizontal = itemHorizontalPadding)) {
                SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 26.dp, insideMargin = PaddingValues(0.dp)) {
                    Preference(
                        title = tr("workshop_source_query", "检索"),
                        summary = tr("workshop_edit_config", "连接配置"),
                        onClick = { showExplorerSheet = true },
                    )
                }
            }
        }

        if (loading && content.dailyTracks.isEmpty() && content.singleTracks.isEmpty()) {
            item("loading") {
                WorkshopLoading(
                    label = tr("loading", "加载中"),
                    modifier = Modifier.padding(top = 24.dp),
                )
            }
        } else if (error != null || renderedSections.isEmpty()) {
            item("error") {
                Box(Modifier.padding(horizontal = itemHorizontalPadding)) {
                    SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 26.dp, insideMargin = PaddingValues(18.dp)) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(error ?: tr("no_songs", "没有找到歌曲"), fontSize = 13.sp, color = scheme.onSurfaceVariantSummary)
                            if (error != configurationRequired) AuraMochiTheme {
                                MochiButton(onClick = { refreshNonce++ }, style = MochiButtonStyle.Tonal) {
                                    MochiText(tr("retry", "重试"))
                                }
                            }
                        }
                    }
                }
            }
        } else {
            // 2. Ordered Sections (Respects Settings -> 首页排序)
            renderedSections.forEachIndexed { visibleIndex, sectionId ->
                val showTitle = visibleIndex > 0
                when (sectionId) {
                    // 日推 (今日精选 / 每日推荐大卡片)
                    "daily_radar" -> item("daily_radar") {
                        val dailySongs = remember(content.dailyTracks, plugin.manifest.id) {
                            content.dailyTracks.map { it.toSong(plugin.manifest.id) }
                        }
                        val dailyTitle = tr("daily_recommend", "每日推荐")
                        val sourceName = plugin.manifest.localizedName(lang)
                        val dailyArtwork = content.dailyTracks.firstOrNull()?.artworkUrl.orEmpty()
                        val radarTracks = content.singleTracks.ifEmpty { content.dailyTracks }
                        val radarSongs = remember(radarTracks, plugin.manifest.id) {
                            radarTracks.map { it.toSong(plugin.manifest.id) }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (showTitle) {
                                Box(Modifier.padding(horizontal = itemHorizontalPadding)) {
                                    HomeSectionHeader(tr("today_for_you", "今日精选"))
                                }
                            }
                            LazyRow(
                                contentPadding = rowContentPadding,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                item("card_daily") {
                                    WorkshopSpotlightCard(
                                        title = dailyTitle,
                                        subtitle = sourceName,
                                        artworkUrl = dailyArtwork,
                                        accentColor = Color(0xFF4F6BF6),
                                        onClick = { openTracks("daily", dailyTitle, sourceName, dailyArtwork, content.dailyTracks) },
                                        onPlay = { if (dailySongs.isNotEmpty()) model.play(dailySongs, start = 0) },
                                    )
                                }
                                item("card_radar") {
                                    WorkshopSpotlightCard(
                                        title = tr("private_roaming", "私人漫游"),
                                        subtitle = tr("workshop_radar_sub", "即刻畅听热门旋律"),
                                        artworkUrl = radarTracks.firstOrNull()?.artworkUrl.orEmpty(),
                                        accentColor = Color(0xFF8B5CF6),
                                        onClick = { if (radarSongs.isNotEmpty()) model.play(radarSongs, start = 0, shuffle = true) },
                                        onPlay = { if (radarSongs.isNotEmpty()) model.play(radarSongs, start = 0, shuffle = true) },
                                    )
                                }
                            }
                        }
                    }

                    // 单曲推荐 (推荐单曲 + 换一批刷新)
                    "singles" -> item("singles") {
                        val songs = remember(displayedSingles, plugin.manifest.id) {
                            displayedSingles.map { it.toSong(plugin.manifest.id) }
                        }
                        Column(
                            modifier = Modifier.padding(horizontal = itemHorizontalPadding),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = tr("recommended_songs", "推荐单曲"),
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = scheme.onSurface,
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = tr("play_all", "播放全部"),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = scheme.primary,
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .clickable { if (songs.isNotEmpty()) model.play(songs, start = 0) }
                                            .padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                    IconButton(onClick = { singlesShuffleSeed++ }) {
                                        Icon(
                                            imageVector = MiuixIcons.Symbol.Refresh.toImageVector(),
                                            contentDescription = tr("refresh", "刷新"),
                                            tint = scheme.onSurfaceVariantSummary,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                            }
                            SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 26.dp, insideMargin = PaddingValues(0.dp)) {
                                displayedSingles.take(6).forEachIndexed { idx, track ->
                                    val song = songs[idx]
                                    WorkshopTrackRowItem(
                                        title = track.title,
                                        subtitle = listOf(track.artist, track.album).filter { it.isNotBlank() }.joinToString(" · "),
                                        artworkUrl = track.artworkUrl,
                                        onClick = { model.play(songs, start = idx) },
                                        onMore = { showSongActions(SongActionRequest(song, backdrop)) },
                                    )
                                    if (idx < displayedSingles.take(6).lastIndex) {
                                        HorizontalDivider(
                                            modifier = Modifier.padding(start = 72.dp, end = 16.dp),
                                            color = scheme.dividerLine.copy(alpha = 0.5f),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 歌单推荐 (推荐歌单横向大封面卡片)
                    "recommend" -> item("recommend") {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(Modifier.padding(horizontal = itemHorizontalPadding)) {
                                HomeSectionHeader(tr("recommended_playlists", "推荐歌单"))
                            }
                            LazyRow(
                                contentPadding = rowContentPadding,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                items(content.playlists, key = { it.id }) { pl ->
                                    Column(
                                        modifier = Modifier
                                            .width(136.dp)
                                            .clip(RoundedCornerShape(16.dp))
                                            .clickable { openTracks("playlist:${pl.id}", pl.title, pl.subtitle, pl.artworkUrl, pl.tracks) },
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(136.dp)
                                                .clip(RoundedCornerShape(18.dp))
                                                .background(scheme.surfaceContainerHighest),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            if (pl.artworkUrl.isNotBlank()) {
                                                AsyncImage(
                                                    model = pl.artworkUrl,
                                                    contentDescription = null,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize(),
                                                )
                                            } else {
                                                Icon(
                                                    imageVector = MiuixIcons.Symbol.Music1.toImageVector(),
                                                    contentDescription = null,
                                                    tint = scheme.onSurfaceVariantSummary,
                                                    modifier = Modifier.size(32.dp),
                                                )
                                            }
                                        }
                                        Text(
                                            text = pl.title,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = scheme.onSurface,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = pl.subtitle,
                                            fontSize = 11.sp,
                                            color = scheme.onSurfaceVariantSummary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 排行榜 (热门榜单)
                    "charts" -> item("charts") {
                        Column(
                            modifier = Modifier.padding(horizontal = itemHorizontalPadding),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            HomeSectionHeader(tr("charts", "排行榜"))
                            content.charts.forEach { chart ->
                                val chartTitle = chart.title.ifBlank { tr("charts", "排行榜") }
                                val chartSongs = remember(chart.tracks, plugin.manifest.id) {
                                    chart.tracks.map { it.toSong(plugin.manifest.id) }
                                }
                                SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 26.dp, insideMargin = PaddingValues(14.dp)) {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = chartTitle,
                                                fontSize = 16.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = scheme.onSurface,
                                                modifier = Modifier.weight(1f).clickable {
                                                    openTracks("chart:${chart.id}", chartTitle, plugin.manifest.localizedName(lang),
                                                        chart.tracks.firstOrNull()?.artworkUrl.orEmpty(), chart.tracks)
                                                },
                                            )
                                            Text(
                                                text = tr("play_all", "播放全部"),
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = scheme.primary,
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .clickable { if (chartSongs.isNotEmpty()) model.play(chartSongs, start = 0) }
                                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                                            )
                                        }
                                        chart.tracks.take(3).forEachIndexed { idx, track ->
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .clickable { model.play(chartSongs, start = idx) }
                                                    .padding(vertical = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            ) {
                                                Text(
                                                    text = "${idx + 1}",
                                                    fontSize = 14.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (idx == 0) scheme.primary else scheme.onSurfaceVariantSummary,
                                                    modifier = Modifier.width(18.dp),
                                                )
                                                Text(
                                                    text = track.title,
                                                    fontSize = 14.sp,
                                                    color = scheme.onSurface,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f),
                                                )
                                                Text(
                                                    text = track.artist,
                                                    fontSize = 12.sp,
                                                    color = scheme.onSurfaceVariantSummary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Source Explorer / Config Mochi Sheet
    AuraMochiSheet(
        show = showExplorerSheet,
        onDismissRequest = { showExplorerSheet = false },
        initiallyExpanded = true,
    ) {
        WorkshopSourceExplorerSheetContent(
            plugin = plugin,
            lang = lang,
            initialCreds = creds,
            onSaveCreds = { updated ->
                workshopStore.saveSourceCredentials(plugin.manifest.id, updated)
                Toast.makeText(context, tr("workshop_source_saved", "已保存音源配置"), Toast.LENGTH_SHORT).show()
            },
            onPlayTracks = { tracks, idx ->
                val songs = tracks.map { it.toSong(plugin.manifest.id) }
                model.play(songs, start = idx)
            },
            onEnqueueAll = { tracks ->
                val songs = tracks.map { it.toSong(plugin.manifest.id) }
                if (model.enqueueAll(songs)) {
                    Toast.makeText(
                        context,
                        tr("added_to_queue_count", "已添加 %d 首歌曲到播放队列").format(songs.size),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            },
            onClose = { showExplorerSheet = false },
        )
    }
}

@Composable
private fun WorkshopSpotlightCard(
    title: String,
    subtitle: String,
    artworkUrl: String,
    accentColor: Color,
    onClick: () -> Unit,
    onPlay: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(width = 168.dp, height = 168.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(accentColor.copy(alpha = 0.28f))
            .clickable(onClick = onClick),
    ) {
        if (artworkUrl.isNotBlank()) {
            AsyncImage(
                model = artworkUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Black.copy(alpha = 0.08f), Color.Black.copy(alpha = 0.72f)),
                    ),
                ),
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                fontSize = 11.sp,
                color = Color.White.copy(alpha = 0.82f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(10.dp)
                .size(34.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.24f))
                .clickable(onClick = onPlay),
            contentAlignment = Alignment.Center,
        ) {
            MochiIonicon("play", style = MochiIconStyle.Filled, tint = Color.White, size = 16.dp)
        }
    }
}

@Composable
private fun WorkshopTrackRowItem(
    title: String,
    subtitle: String,
    artworkUrl: String,
    onClick: () -> Unit,
    onMore: () -> Unit,
) {
    val scheme = MiuixTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(scheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center,
        ) {
            if (artworkUrl.isNotBlank()) {
                AsyncImage(
                    model = artworkUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    imageVector = MiuixIcons.Symbol.Music1.toImageVector(),
                    contentDescription = null,
                    tint = scheme.onSurfaceVariantSummary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                color = scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                fontSize = 12.sp,
                color = scheme.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            imageVector = MiuixIcons.Symbol.More.toImageVector(),
            contentDescription = tr("more", "更多"),
            tint = scheme.onSurfaceVariantSummary,
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .clickable(onClick = onMore),
        )
    }
}
