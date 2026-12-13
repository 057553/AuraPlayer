// SPDX-License-Identifier: AGPL-3.0-or-later
@file:Suppress("INVISIBLE_REFERENCE", "INVISIBLE_MEMBER")

package btm.m.auraplayer.ui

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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import btm.m.auraplayer.AuraApplication
import btm.m.auraplayer.AuraViewModel
import btm.m.auraplayer.data.InstalledWorkshopPlugin
import btm.m.auraplayer.data.WorkshopCategory
import btm.m.auraplayer.data.WorkshopClient
import btm.m.auraplayer.data.WorkshopCloudEntry
import btm.m.auraplayer.data.WorkshopPluginManifest
import btm.m.auraplayer.data.WorkshopRepoSource
import btm.m.auraplayer.data.WorkshopSourceCredentials
import btm.m.auraplayer.data.WorkshopTrackResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Clear
import top.yukonga.miuix.kmp.icon.symbol.CloudFill
import top.yukonga.miuix.kmp.icon.symbol.Delete
import top.yukonga.miuix.kmp.icon.symbol.Play
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import ui.feice.mochi.basic.MochiActivityIndicator
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.basic.MochiChip
import ui.feice.mochi.basic.MochiChipGroup
import ui.feice.mochi.basic.MochiRefreshIndicator
import ui.feice.mochi.basic.Text as MochiText
import ui.feice.mochi.basic.mochiRefreshHold
import ui.feice.mochi.basic.rememberMochiRefreshState
import ui.feice.mochi.effect.overscroll.rememberMochiOverscrollEffect
import ui.feice.mochi.theme.MochiTheme
import java.util.Locale

private const val WorkshopRefreshSpacerKey = "workshop_refresh_spacer"

private enum class WorkshopFilter {
    ALL,
    ACTIVE_OR_AVAILABLE,
    SOURCE,
    THEME,
    AUDIO,
    LYRICS,
    LANGUAGE,
}

@Composable
internal fun AuraWorkshopPage(
    model: AuraViewModel,
    padding: PaddingValues,
    tab: Int,
    onSwitchTab: (Int) -> Unit,
    importTriggerNonce: Int,
    refreshTriggerNonce: Int,
    repoSheetTriggerNonce: Int,
    open: (String) -> Unit,
) {
    val context = LocalContext.current
    val app = context.applicationContext as AuraApplication
    val store = app.workshop
    val state by store.state.collectAsState()
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val layout = LocalAuraLayout.current
    val scheme = MiuixTheme.colorScheme
    val lang = I18n.language

    var searchQuery by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(WorkshopFilter.ALL) }
    var detailLocalPlugin by remember { mutableStateOf<InstalledWorkshopPlugin?>(null) }
    var detailCloudEntry by remember { mutableStateOf<WorkshopCloudEntry?>(null) }
    var showRepoSheet by remember { mutableStateOf(false) }
    var sourceExplorerPlugin by remember { mutableStateOf<InstalledWorkshopPlugin?>(null) }
    var pendingUninstall by remember { mutableStateOf<InstalledWorkshopPlugin?>(null) }

    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                ?: error("EMPTY_FILE")
        }.onSuccess { raw ->
            store.installRawManifest(raw, sourceRepoId = "local-import", autoEnable = true)
                .onSuccess { installed ->
                    Toast.makeText(
                        context,
                        tr("workshop_import_success", "已导入插件：%s").format(installed.manifest.localizedName(lang)),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
                .onFailure { err ->
                    Toast.makeText(
                        context,
                        tr("workshop_import_failed", "插件导入失败：%s").format(err.message ?: "Invalid JSON"),
                        Toast.LENGTH_LONG,
                    ).show()
                }
        }.onFailure { err ->
            Toast.makeText(
                context,
                tr("workshop_import_failed", "插件导入失败：%s").format(err.message ?: "IO Error"),
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    LaunchedEffect(Unit) {
        if (state.cloudRepository == null && !state.loadingCloud) {
            store.refreshCloud()
        }
    }

    LaunchedEffect(importTriggerNonce) {
        if (importTriggerNonce > 0) {
            importPicker.launch(arrayOf("application/json", "text/plain", "*/*"))
        }
    }

    LaunchedEffect(refreshTriggerNonce) {
        if (refreshTriggerNonce > 0) {
            store.refreshCloud().onFailure { err ->
                Toast.makeText(
                    context,
                    tr("workshop_sync_failed", "同步云端仓库失败：%s").format(err.message ?: ""),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    LaunchedEffect(repoSheetTriggerNonce) {
        if (repoSheetTriggerNonce > 0) {
            showRepoSheet = true
        }
    }

    val normalizedQuery = searchQuery.trim().lowercase(Locale.ROOT)

    val filteredLocal = remember(state.installed, filter, normalizedQuery, lang) {
        state.installed.filter { item ->
            val m = item.manifest
            val matchesFilter = when (filter) {
                WorkshopFilter.ALL -> true
                WorkshopFilter.ACTIVE_OR_AVAILABLE -> item.enabled
                WorkshopFilter.SOURCE -> m.category == WorkshopCategory.SOURCE
                WorkshopFilter.THEME -> m.category == WorkshopCategory.THEME
                WorkshopFilter.AUDIO -> m.category == WorkshopCategory.AUDIO
                WorkshopFilter.LYRICS -> m.category == WorkshopCategory.LYRICS
                WorkshopFilter.LANGUAGE -> m.category == WorkshopCategory.LANGUAGE
            }
            val matchesQuery = normalizedQuery.isEmpty() ||
                m.localizedName(lang).lowercase(Locale.ROOT).contains(normalizedQuery) ||
                m.localizedSummary(lang).lowercase(Locale.ROOT).contains(normalizedQuery) ||
                m.author.lowercase(Locale.ROOT).contains(normalizedQuery) ||
                m.id.lowercase(Locale.ROOT).contains(normalizedQuery) ||
                m.tags.any { it.lowercase(Locale.ROOT).contains(normalizedQuery) }
            matchesFilter && matchesQuery
        }
    }

    val installedById = remember(state.installed) { state.installed.associateBy { it.manifest.id } }

    val filteredCloud = remember(state.cloudRepository, installedById, filter, normalizedQuery, lang) {
        val list = state.cloudRepository?.plugins.orEmpty()
        list.filter { entry ->
            val matchesFilter = when (filter) {
                WorkshopFilter.ALL -> true
                WorkshopFilter.ACTIVE_OR_AVAILABLE -> entry.id in installedById
                WorkshopFilter.SOURCE -> entry.category == WorkshopCategory.SOURCE
                WorkshopFilter.THEME -> entry.category == WorkshopCategory.THEME
                WorkshopFilter.AUDIO -> entry.category == WorkshopCategory.AUDIO
                WorkshopFilter.LYRICS -> entry.category == WorkshopCategory.LYRICS
                WorkshopFilter.LANGUAGE -> entry.category == WorkshopCategory.LANGUAGE
            }
            val matchesQuery = normalizedQuery.isEmpty() ||
                entry.localizedName(lang).lowercase(Locale.ROOT).contains(normalizedQuery) ||
                entry.localizedSummary(lang).lowercase(Locale.ROOT).contains(normalizedQuery) ||
                entry.author.lowercase(Locale.ROOT).contains(normalizedQuery) ||
                entry.id.lowercase(Locale.ROOT).contains(normalizedQuery) ||
                entry.tags.any { it.lowercase(Locale.ROOT).contains(normalizedQuery) }
            matchesFilter && matchesQuery
        }
    }

    val listState = rememberLazyListState()
    val overscroll = rememberMochiOverscrollEffect()
    val onPullRefresh: suspend () -> Unit = remember(tab, store) {
        {
            val start = System.currentTimeMillis()
            if (tab == 0) {
                store.reapplyRuntimeOverlays()
            }
            store.refreshCloud().onFailure { err ->
                Toast.makeText(
                    context,
                    tr("workshop_sync_failed", "同步云端仓库失败：%s").format(err.message ?: ""),
                    Toast.LENGTH_SHORT,
                ).show()
            }
            val elapsed = System.currentTimeMillis() - start
            if (elapsed < 350L) delay(350L - elapsed)
        }
    }
    val refresh = rememberMochiRefreshState(overscroll, listState, onPullRefresh)
    val refreshSpacerHeight by remember(listState) {
        derivedStateOf {
            val info = listState.layoutInfo
            val first = info.visibleItemsInfo.firstOrNull() ?: return@derivedStateOf 0
            val last = info.visibleItemsInfo.lastOrNull { it.key != WorkshopRefreshSpacerKey }
                ?: return@derivedStateOf 0
            if (first.index != 0 || last.index < info.totalItemsCount - 2) return@derivedStateOf 0
            val contentHeight = last.offset + last.size - first.offset
            (info.viewportSize.height - info.beforeContentPadding - info.afterContentPadding -
                contentHeight + 1).coerceAtLeast(0)
        }
    }

    Box(Modifier.fillMaxSize().clipToBounds()) {
    LazyColumn(
        modifier = pageContentModifier().mochiRefreshHold(refresh),
        state = listState,
        overscrollEffect = overscroll,
        contentPadding = PaddingValues(
            start = layout.pageMargin,
            end = layout.pageMargin,
            top = padding.calculateTopPadding() + 6.dp,
            bottom = padding.calculateBottomPadding() + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Capsule Search Bar (matches Stitch design)
        item(key = "workshop_search") {
            WorkshopSearchBar(
                query = searchQuery,
                placeholder = if (tab == 0) {
                    tr("workshop_search_local", "搜索已安装插件、音源或主题")
                } else {
                    tr("workshop_search_cloud", "搜索云端插件、音源适配器或主题")
                },
                onQueryChange = { searchQuery = it },
                onDone = { keyboard?.hide() },
            )
        }

        // Filter Chips Row (matches Stitch design)
        item(key = "workshop_filters") {
            WorkshopFilterChipsRow(
                selected = filter,
                isCloudTab = tab == 1,
                onSelect = { filter = it },
            )
        }

        if (tab == 0) {
            // LOCAL TAB: Minimalist Grouped Checklist
            if (filteredLocal.isEmpty()) {
                item(key = "workshop_local_empty") {
                    SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 26.dp, insideMargin = PaddingValues(20.dp)) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = if (state.installed.isEmpty()) {
                                    tr("workshop_local_empty_title", "尚未安装任何插件")
                                } else {
                                    tr("workshop_filter_empty", "没有匹配的插件")
                                },
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = scheme.onSurface,
                            )
                            Text(
                                text = if (state.installed.isEmpty()) {
                                    tr("workshop_local_empty_desc", "前往云端仓库一键获取第三方音源、音效预设、主题与语言包，或直接导入本地插件包。")
                                } else {
                                    tr("workshop_filter_empty_desc", "尝试切换分类筛选或清空搜索关键词。")
                                },
                                fontSize = 13.sp,
                                color = scheme.onSurfaceVariantSummary,
                            )
                            if (state.installed.isEmpty()) {
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    WorkshopPillButton(
                                        text = tr("workshop_go_cloud", "前往云端仓库"),
                                        primary = true,
                                        onClick = { onSwitchTab(1) },
                                    )
                                    WorkshopPillButton(
                                        text = tr("workshop_import_local", "导入本地插件包"),
                                        primary = false,
                                        onClick = { importPicker.launch(arrayOf("application/json", "text/plain", "*/*")) },
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                val grouped = WorkshopCategory.entries.mapNotNull { cat ->
                    val items = filteredLocal.filter { it.manifest.category == cat }
                    if (items.isEmpty()) null else cat to items
                }
                grouped.forEach { (category, items) ->
                    item(key = "local_group_${category.key}") {
                        SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 26.dp, insideMargin = PaddingValues(0.dp)) {
                            items.forEachIndexed { index, plugin ->
                                val updateEntry = state.hasUpdate(plugin.manifest.id)
                                WorkshopLocalPluginRow(
                                    plugin = plugin,
                                    lang = lang,
                                    hasUpdate = updateEntry != null,
                                    onToggle = { enabled -> store.setPluginEnabled(plugin.manifest.id, enabled) },
                                    onClick = { detailLocalPlugin = plugin },
                                    onBrowseSource = if (plugin.enabled && plugin.manifest.category == WorkshopCategory.SOURCE) {
                                        { sourceExplorerPlugin = plugin }
                                    } else null,
                                )
                                if (index < items.lastIndex) {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(horizontal = 18.dp),
                                        color = scheme.dividerLine.copy(alpha = 0.55f),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        } else {
            // CLOUD REPO TAB: Repo Source Pill + Cloud Plugin List
            item(key = "workshop_repo_card") {
                WorkshopRepoSourceCard(
                    repo = state.activeRepo,
                    pluginCount = state.cloudRepository?.plugins?.size,
                    loading = state.loadingCloud,
                    error = state.cloudError,
                    onSwitchRepo = { showRepoSheet = true },
                    onRetry = { scope.launch { store.refreshCloud() } },
                )
            }

            if (state.loadingCloud && state.cloudRepository == null) {
                item(key = "workshop_cloud_loading") {
                    if (!refresh.isRefreshing) {
                        WorkshopLoading(
                            label = tr("workshop_loading_cloud", "正在连接云端插件仓库…"),
                            modifier = Modifier.padding(top = 36.dp),
                        )
                    }
                }
            } else if (filteredCloud.isEmpty()) {
                item(key = "workshop_cloud_empty") {
                    SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 26.dp, insideMargin = PaddingValues(24.dp)) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = if (state.cloudError != null) {
                                    tr("workshop_cloud_error_title", "无法加载云端仓库")
                                } else {
                                    tr("workshop_filter_empty", "没有匹配的插件")
                                },
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = scheme.onSurface,
                            )
                            Text(
                                text = state.cloudError ?: tr("workshop_filter_empty_desc", "尝试切换分类筛选或清空搜索关键词。"),
                                fontSize = 13.sp,
                                color = scheme.onSurfaceVariantSummary,
                            )
                            if (state.cloudError != null) {
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    WorkshopPillButton(
                                        text = tr("retry", "重试"),
                                        primary = true,
                                        onClick = { scope.launch { store.refreshCloud() } },
                                    )
                                    WorkshopPillButton(
                                        text = tr("workshop_switch_repo", "切换源"),
                                        primary = false,
                                        onClick = { showRepoSheet = true },
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                item(key = "workshop_cloud_list") {
                    SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 26.dp, insideMargin = PaddingValues(0.dp)) {
                        filteredCloud.forEachIndexed { index, entry ->
                            val local = installedById[entry.id]
                            val installing = entry.id in state.installingIds
                            val updatable = local != null && entry.versionCode > local.manifest.versionCode
                            WorkshopCloudPluginRow(
                                entry = entry,
                                lang = lang,
                                installed = local != null,
                                updatable = updatable,
                                installing = installing,
                                onClick = {
                                    if (local != null && !updatable) {
                                        detailLocalPlugin = local
                                    } else {
                                        detailCloudEntry = entry
                                    }
                                },
                                onAction = {
                                    if (local != null && !updatable) {
                                        detailLocalPlugin = local
                                    } else {
                                        scope.launch {
                                            store.installFromCloud(entry)
                                                .onSuccess { installed ->
                                                    Toast.makeText(
                                                        context,
                                                        if (updatable) {
                                                            tr("workshop_update_success", "已更新：%s").format(installed.manifest.localizedName(lang))
                                                        } else {
                                                            tr("workshop_install_success", "已安装并启用：%s").format(installed.manifest.localizedName(lang))
                                                        },
                                                        Toast.LENGTH_SHORT,
                                                    ).show()
                                                }
                                                .onFailure { err ->
                                                    Toast.makeText(
                                                        context,
                                                        tr("workshop_install_failed", "安装失败：%s").format(err.message ?: ""),
                                                        Toast.LENGTH_LONG,
                                                    ).show()
                                                }
                                        }
                                    }
                                },
                            )
                            if (index < filteredCloud.lastIndex) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(horizontal = 18.dp),
                                    color = scheme.dividerLine.copy(alpha = 0.55f),
                                )
                            }
                        }
                    }
                }
            }
        }
        item(key = WorkshopRefreshSpacerKey) {
            Box(Modifier.fillMaxWidth().layout { measurable, constraints ->
                val spacer = measurable.measure(constraints.copy(minHeight = 0, maxHeight = refreshSpacerHeight))
                layout(spacer.width, refreshSpacerHeight) { spacer.place(0, 0) }
            })
        }
    }
    if (refresh.isRefreshing || overscroll.offset.y > 0f) {
        MochiRefreshIndicator(
            refresh,
            Modifier.align(Alignment.TopCenter).padding(top = padding.calculateTopPadding()),
            color = scheme.onSurfaceVariantSummary,
        )
    }
    }

    // Local Plugin Detail & Settings Mochi Sheet
    val activeLocalDetail = detailLocalPlugin?.let { cur ->
        state.installed.firstOrNull { it.manifest.id == cur.manifest.id }
    }
    AuraMochiSheet(
        show = activeLocalDetail != null,
        onDismissRequest = { detailLocalPlugin = null },
    ) {
        activeLocalDetail?.let { plugin ->
            val updateEntry = state.hasUpdate(plugin.manifest.id)
            val installing = plugin.manifest.id in state.installingIds
            WorkshopLocalDetailSheetContent(
                plugin = plugin,
                lang = lang,
                updateEntry = updateEntry,
                installing = installing,
                initialSourceCreds = if (plugin.manifest.category == WorkshopCategory.SOURCE) {
                    store.getSourceCredentials(plugin.manifest.id)
                } else null,
                mountedLocalCount = state.mountedCounts[plugin.manifest.id] ?: 0,
                onSaveSourceCreds = { creds ->
                    store.saveSourceCredentials(plugin.manifest.id, creds)
                    Toast.makeText(context, tr("workshop_source_saved", "已保存音源配置"), Toast.LENGTH_SHORT).show()
                },
                onSyncLocalLibrary = {
                    if (!plugin.enabled) store.setPluginEnabled(plugin.manifest.id, true)
                    store.syncLocalLibrary(plugin.manifest.id)
                },
                onClearLocalLibrary = {
                    store.clearLocalLibraryCache(plugin.manifest.id)
                },
                onApplyAudioPreset = { presetId ->
                    val fullId = "workshop:${plugin.manifest.id}:$presetId"
                    if (!plugin.enabled) store.setPluginEnabled(plugin.manifest.id, true)
                    runCatching { app.effects.select(fullId) }
                    Toast.makeText(context, tr("workshop_preset_applied", "已应用音效预设"), Toast.LENGTH_SHORT).show()
                },
                onClose = { detailLocalPlugin = null },
                onToggle = { store.setPluginEnabled(plugin.manifest.id, it) },
                onUpdate = {
                    if (updateEntry != null) {
                        scope.launch {
                            store.installFromCloud(updateEntry).onSuccess {
                                Toast.makeText(context, tr("workshop_update_success", "已更新：%s").format(it.manifest.localizedName(lang)), Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                },
                onPrimaryTarget = {
                    detailLocalPlugin = null
                    when (plugin.manifest.category) {
                        WorkshopCategory.SOURCE -> sourceExplorerPlugin = plugin
                        WorkshopCategory.AUDIO -> open("audio_effects")
                        WorkshopCategory.THEME -> open("cutout_ring")
                        WorkshopCategory.LYRICS -> open("lyrics_settings")
                        WorkshopCategory.LANGUAGE -> Unit
                    }
                },
                onUninstall = {
                    detailLocalPlugin = null
                    pendingUninstall = plugin
                },
            )
        }
    }

    // Cloud Plugin Detail Sheet
    AuraMochiSheet(
        show = detailCloudEntry != null,
        onDismissRequest = { detailCloudEntry = null },
    ) {
        detailCloudEntry?.let { entry ->
            val local = installedById[entry.id]
            val installing = entry.id in state.installingIds
            val updatable = local != null && entry.versionCode > local.manifest.versionCode
            WorkshopCloudDetailSheetContent(
                entry = entry,
                lang = lang,
                installed = local != null,
                updatable = updatable,
                installing = installing,
                onClose = { detailCloudEntry = null },
                onInstall = {
                    scope.launch {
                        store.installFromCloud(entry)
                            .onSuccess { installed ->
                                detailCloudEntry = null
                                Toast.makeText(
                                    context,
                                    tr("workshop_install_success", "已安装并启用：%s").format(installed.manifest.localizedName(lang)),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                            .onFailure { err ->
                                Toast.makeText(
                                    context,
                                    tr("workshop_install_failed", "安装失败：%s").format(err.message ?: ""),
                                    Toast.LENGTH_LONG,
                                ).show()
                            }
                    }
                },
            )
        }
    }

    // Repository Manager Sheet
    AuraMochiSheet(
        show = showRepoSheet,
        onDismissRequest = { showRepoSheet = false },
    ) {
        WorkshopRepoManagerSheetContent(
            repos = state.repositories,
            activeRepoId = state.activeRepoId,
            onClose = { showRepoSheet = false },
            onSelect = { repo ->
                showRepoSheet = false
                scope.launch { store.refreshCloud(repo.id) }
            },
            onAdd = { name, url ->
                store.addCustomRepository(name, url)
                    .onSuccess { created ->
                        Toast.makeText(context, tr("workshop_repo_added", "已添加仓库源"), Toast.LENGTH_SHORT).show()
                        scope.launch { store.refreshCloud(created.id) }
                    }
                    .onFailure {
                        Toast.makeText(context, tr("workshop_repo_invalid_url", "请输入有效的 https:// 或 http:// 仓库索引地址"), Toast.LENGTH_SHORT).show()
                    }
            },
            onDelete = { repo -> store.removeCustomRepository(repo.id) },
        )
    }

    // Third-Party Audio Source Config & Live Search/Play Explorer Sheet
    AuraMochiSheet(
        show = sourceExplorerPlugin != null,
        onDismissRequest = { sourceExplorerPlugin = null },
        initiallyExpanded = true,
    ) {
        sourceExplorerPlugin?.let { plugin ->
            WorkshopSourceExplorerSheetContent(
                plugin = plugin,
                lang = lang,
                initialCreds = store.getSourceCredentials(plugin.manifest.id),
                onSaveCreds = { creds ->
                    store.saveSourceCredentials(plugin.manifest.id, creds)
                    Toast.makeText(context, tr("workshop_source_saved", "已保存音源配置"), Toast.LENGTH_SHORT).show()
                },
                onPlayTracks = { tracks, index ->
                    val songs = tracks.map { it.toSong(plugin.manifest.id) }
                    model.play(songs, start = index)
                    Toast.makeText(
                        context,
                        tr("workshop_source_playing", "正在播放：%s").format(songs[index].title),
                        Toast.LENGTH_SHORT,
                    ).show()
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
                onClose = { sourceExplorerPlugin = null },
            )
        }
    }

    // Uninstall Confirmation Dialog
    AuraConfirmationDialog(
        show = pendingUninstall != null,
        title = tr("workshop_uninstall", "卸载插件"),
        summary = pendingUninstall?.let {
            tr("workshop_uninstall_confirm", "确定卸载「%s」吗？关联的音效预设、主题或语言叠加将同步还原。").format(it.manifest.localizedName(lang))
        },
        confirmLabel = tr("workshop_uninstall", "卸载插件"),
        onDismissRequest = { pendingUninstall = null },
        destructive = true,
        cancelLabel = tr("cancel", "取消"),
        onConfirm = {
            pendingUninstall?.let { store.uninstallPlugin(it.manifest.id) }
            pendingUninstall = null
        },
    )
}

@Composable
private fun WorkshopSearchBar(
    query: String,
    placeholder: String,
    onQueryChange: (String) -> Unit,
    onDone: () -> Unit,
) {
    val scheme = MiuixTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(scheme.surfaceContainer)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = MiuixIcons.Symbol.Search.toImageVector(),
            contentDescription = null,
            tint = scheme.onSurfaceVariantSummary,
            modifier = Modifier.size(18.dp),
        )
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (query.isEmpty()) {
                Text(
                    text = placeholder,
                    fontSize = 14.sp,
                    color = scheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = TextStyle(color = scheme.onSurface, fontSize = 14.sp),
                cursorBrush = SolidColor(scheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onDone() }),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (query.isNotEmpty()) {
            Icon(
                imageVector = MiuixIcons.Symbol.Clear.toImageVector(),
                contentDescription = tr("clear", "清除"),
                tint = scheme.onSurfaceVariantSummary,
                modifier = Modifier
                    .size(18.dp)
                    .clip(CircleShape)
                    .clickable { onQueryChange("") },
            )
        }
    }
}

@Composable
private fun WorkshopFilterChipsRow(
    selected: WorkshopFilter,
    isCloudTab: Boolean,
    onSelect: (WorkshopFilter) -> Unit,
) {
    val chips = listOf(
        WorkshopFilter.ALL to tr("workshop_filter_all", "全部"),
        WorkshopFilter.ACTIVE_OR_AVAILABLE to if (isCloudTab) {
            tr("workshop_filter_installed", "已安装")
        } else {
            tr("workshop_filter_enabled", "已启用")
        },
        WorkshopFilter.SOURCE to tr("workshop_cat_source", "音源导入"),
        WorkshopFilter.THEME to tr("workshop_cat_theme", "界面主题"),
        WorkshopFilter.AUDIO to tr("workshop_cat_audio", "音效调校"),
        WorkshopFilter.LYRICS to tr("workshop_cat_lyrics", "歌词视觉"),
        WorkshopFilter.LANGUAGE to tr("workshop_cat_language", "语言扩展"),
    )
    val pageMargin = LocalAuraLayout.current.pageMargin
    AuraMochiTheme {
        MochiChipGroup(
            modifier = Modifier.fillMaxWidth().selectableGroup(),
            contentPadding = PaddingValues(0.dp),
            bleed = pageMargin,
        ) {
            chips.forEach { (item, label) ->
                MochiChip(
                    label = label,
                    selected = selected == item,
                    onClick = { onSelect(item) },
                )
            }
        }
    }
}

@Composable
internal fun WorkshopLoading(
    label: String,
    modifier: Modifier = Modifier,
) {
    val colors = MiuixTheme.colorScheme
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = 18.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        MochiActivityIndicator(size = 25.2.dp, color = colors.onSurfaceVariantSummary)
        Text(label, style = MiuixTheme.textStyles.body1, color = colors.onSurface)
    }
}

@Composable
private fun WorkshopLocalPluginRow(
    plugin: InstalledWorkshopPlugin,
    lang: String,
    hasUpdate: Boolean,
    onToggle: (Boolean) -> Unit,
    onClick: () -> Unit,
    onBrowseSource: (() -> Unit)?,
) {
    val scheme = MiuixTheme.colorScheme
    val manifest = plugin.manifest
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = manifest.localizedName(lang),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                WorkshopBadge(
                    text = if (hasUpdate) tr("workshop_updatable", "可更新") else "v${manifest.version}",
                    accent = hasUpdate,
                )
            }
            Text(
                text = manifest.localizedSummary(lang).ifBlank { manifest.localizedDescription(lang) },
                fontSize = 13.sp,
                color = scheme.onSurfaceVariantSummary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (onBrowseSource != null) {
                Spacer(Modifier.height(2.dp))
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(scheme.primary.copy(alpha = 0.14f))
                        .clickable(onClick = onBrowseSource)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = tr("workshop_browse_source", "浏览与播放音源"),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = scheme.primary,
                    )
                }
            }
        }
        Switch(
            checked = plugin.enabled,
            onCheckedChange = onToggle,
        )
    }
}

@Composable
private fun WorkshopRepoSourceCard(
    repo: WorkshopRepoSource,
    pluginCount: Int?,
    loading: Boolean,
    error: String?,
    onSwitchRepo: () -> Unit,
    onRetry: () -> Unit,
) {
    val scheme = MiuixTheme.colorScheme
    SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 26.dp, insideMargin = PaddingValues(16.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(scheme.primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = MiuixIcons.Symbol.CloudFill.toImageVector(),
                    contentDescription = null,
                    tint = scheme.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = repo.name,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val subtitle = when {
                    loading -> tr("workshop_syncing", "正在同步索引…")
                    error != null -> tr("workshop_sync_error_short", "同步失败，点击重试")
                    pluginCount != null -> tr("workshop_repo_plugin_count", "%d 个可用插件 · %s")
                        .format(pluginCount, repo.url.removePrefix("https://").removePrefix("http://").substringBefore('/'))
                    else -> repo.url.removePrefix("https://").removePrefix("http://").substringBefore('/')
                }
                Text(
                    text = subtitle,
                    fontSize = 12.sp,
                    color = if (error != null) scheme.error else scheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (error != null) Modifier.clickable(onClick = onRetry) else Modifier,
                )
            }
            WorkshopPillButton(
                text = tr("workshop_switch_repo", "切换源"),
                primary = false,
                onClick = onSwitchRepo,
            )
        }
    }
}

@Composable
private fun WorkshopCloudPluginRow(
    entry: WorkshopCloudEntry,
    lang: String,
    installed: Boolean,
    updatable: Boolean,
    installing: Boolean,
    onClick: () -> Unit,
    onAction: () -> Unit,
) {
    val scheme = MiuixTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = entry.localizedName(lang),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (entry.verified) {
                    WorkshopBadge(tr("workshop_official", "官方"), accent = true)
                }
            }
            Text(
                text = entry.localizedSummary(lang),
                fontSize = 13.sp,
                color = scheme.onSurfaceVariantSummary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = buildString {
                    append("v${entry.version}")
                    if (entry.sizeBytes > 0L) append(" · ${formatPluginSize(entry.sizeBytes)}")
                    append(" · ${workshopCategoryLabel(entry.category)}")
                    append(" · ${entry.author}")
                },
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = scheme.onSurfaceVariantSummary.copy(alpha = 0.85f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val buttonLabel = when {
            installing -> tr("workshop_installing", "安装中")
            updatable -> tr("workshop_update", "更新")
            installed -> tr("workshop_installed", "已安装")
            else -> tr("workshop_install", "安装")
        }
        WorkshopPillButton(
            text = buttonLabel,
            primary = !installed || updatable,
            enabled = !installing,
            onClick = onAction,
        )
    }
}

@Composable
private fun WorkshopBadge(text: String, accent: Boolean) {
    val scheme = MiuixTheme.colorScheme
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(if (accent) scheme.primary.copy(alpha = 0.16f) else scheme.surfaceContainerHighest)
            .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text(
            text = text,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = if (accent) scheme.primary else scheme.onSurfaceVariantSummary,
        )
    }
}

@Composable
private fun WorkshopPillButton(
    text: String,
    primary: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val scheme = MiuixTheme.colorScheme
    val bg = when {
        !enabled -> scheme.surfaceContainerHighest.copy(alpha = 0.6f)
        primary -> scheme.primary
        else -> scheme.surfaceContainerHighest
    }
    val fg = when {
        !enabled -> scheme.onSurfaceVariantSummary
        primary -> scheme.onPrimary
        else -> scheme.onSurface
    }
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(bg)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = fg,
            maxLines = 1,
        )
    }
}

internal fun workshopCategoryLabel(category: WorkshopCategory): String = when (category) {
    WorkshopCategory.SOURCE -> tr("workshop_cat_source", "音源导入")
    WorkshopCategory.THEME -> tr("workshop_cat_theme", "界面主题")
    WorkshopCategory.AUDIO -> tr("workshop_cat_audio", "音效调校")
    WorkshopCategory.LYRICS -> tr("workshop_cat_lyrics", "歌词视觉")
    WorkshopCategory.LANGUAGE -> tr("workshop_cat_language", "语言扩展")
}

internal fun formatPluginSize(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024f * 1024f))
    bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024f)
    else -> "$bytes B"
}
