// SPDX-License-Identifier: AGPL-3.0-or-later
@file:Suppress("INVISIBLE_REFERENCE", "INVISIBLE_MEMBER")

package btm.m.auraplayer.ui

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import btm.m.auraplayer.data.InstalledWorkshopPlugin
import btm.m.auraplayer.data.WorkshopCategory
import btm.m.auraplayer.data.WorkshopClient
import btm.m.auraplayer.data.WorkshopCloudEntry
import btm.m.auraplayer.data.WorkshopPluginManifest
import btm.m.auraplayer.data.WorkshopRepoSource
import btm.m.auraplayer.data.WorkshopSourceCredentials
import btm.m.auraplayer.data.WorkshopSourceProtocol
import btm.m.auraplayer.data.WorkshopTrackResult
import kotlinx.coroutines.launch
import ui.feice.mochi.basic.MochiActivityIndicator
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.basic.MochiSwitch
import ui.feice.mochi.basic.Text as MochiText
import ui.feice.mochi.icons.MochiIconStyle
import ui.feice.mochi.icons.MochiIonicon
import ui.feice.mochi.theme.MochiTheme

@Composable
internal fun WorkshopLocalDetailSheetContent(
    plugin: InstalledWorkshopPlugin,
    lang: String,
    updateEntry: WorkshopCloudEntry?,
    installing: Boolean,
    initialSourceCreds: WorkshopSourceCredentials?,
    mountedLocalCount: Int = 0,
    onSaveSourceCreds: (WorkshopSourceCredentials) -> Unit,
    onSyncLocalLibrary: (suspend () -> Result<Int>)? = null,
    onClearLocalLibrary: (() -> Unit)? = null,
    onApplyAudioPreset: (String) -> Unit,
    onClose: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onUpdate: () -> Unit,
    onPrimaryTarget: () -> Unit,
    onUninstall: () -> Unit,
) {
    val m = plugin.manifest
    val colors = MochiTheme.colorScheme
    AuraMochiSheetScaffold(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        header = {
            AuraMochiSheetHeader(
                title = m.localizedName(lang),
                onClose = onClose,
                onConfirm = null,
            )
        },
    ) {
        // Group 1: Overview & Metadata
        AuraSheetListCard {
            MochiSheetListRow(
                title = tr("workshop_info_section", "插件信息"),
                subtitle = m.localizedDescription(lang),
                value = "v${m.version}",
            )
            MochiSheetListRow(
                title = tr("workshop_author", "作者"),
                value = m.author,
            )
            MochiSheetListRow(
                title = tr("workshop_plugin_id", "插件 ID"),
                subtitle = m.id,
                value = workshopCategoryLabel(m.category),
            )
            if (m.changelog.isNotBlank()) {
                MochiSheetListRow(
                    title = tr("workshop_changelog", "更新说明"),
                    subtitle = m.changelog,
                )
            }
        }

        // Group 2: Core Plugin Controls (MochiSwitch + Grouped Card)
        AuraSheetListCard {
            MochiSheetListRow(
                title = tr("workshop_enable_plugin", "启用插件"),
                subtitle = workshopCapabilitySubtitle(m),
                onClick = { onToggle(!plugin.enabled) },
                trailing = {
                    MochiSwitch(checked = plugin.enabled, onCheckedChange = onToggle)
                },
            )
            when (m.category) {
                WorkshopCategory.SOURCE -> {
                    MochiSheetListRow(
                        title = tr("workshop_configure_and_browse_source", "配置与浏览音源"),
                        subtitle = tr("workshop_source_global_hint", "启用后可在「云端」页面与「全局搜索 → 工坊音源」中直接使用"),
                        chevron = true,
                        onClick = onPrimaryTarget,
                    )
                }
                WorkshopCategory.AUDIO -> {
                    MochiSheetListRow(
                        title = tr("workshop_open_audio_effects", "前往音效预设库"),
                        chevron = true,
                        onClick = onPrimaryTarget,
                    )
                }
                WorkshopCategory.THEME -> {
                    MochiSheetListRow(
                        title = tr("workshop_open_cutout_ring", "前往挖孔光环设置"),
                        chevron = true,
                        onClick = onPrimaryTarget,
                    )
                }
                WorkshopCategory.LYRICS -> {
                    MochiSheetListRow(
                        title = tr("workshop_open_lyrics_settings", "前往歌词设置"),
                        chevron = true,
                        onClick = onPrimaryTarget,
                    )
                }
                WorkshopCategory.LANGUAGE -> Unit
            }
        }

        // Group 3: Category-specific inline settings (all grouped inside AuraSheetListCard with BlurAnimatedVisibility)
        BlurAnimatedVisibility(
            visible = m.category == WorkshopCategory.AUDIO && m.audioPresets.isNotEmpty(),
            label = "workshop-audio-presets",
        ) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                WorkshopSheetSectionLabel(tr("workshop_presets_section", "包含的音效预设（点击立即应用）"))
                AuraSheetListCard {
                    m.audioPresets.forEach { preset ->
                        MochiSheetListRow(
                            title = preset.name,
                            subtitle = preset.description.ifBlank { null },
                            value = tr("workshop_apply_now", "应用"),
                            onClick = { onApplyAudioPreset(preset.id) },
                        )
                    }
                }
            }
        }

        if (m.category == WorkshopCategory.SOURCE && m.sourcePayload != null && initialSourceCreds != null) {
            val src = m.sourcePayload
            var credsState by remember(m.id) { mutableStateOf(initialSourceCreds) }
            val isQishuiDirect = src.protocol == WorkshopSourceProtocol.QISHUI_BUILTIN

            if (isQishuiDirect) {
                QishuiDirectLoginCard(
                    creds = credsState,
                    onUpdateCreds = { updated ->
                        credsState = updated
                        onSaveSourceCreds(updated)
                    },
                )
            }

            var useCustomApi by remember(m.id) {
                mutableStateOf(!src.supportsBuiltinApi || initialSourceCreds.baseUrl.isNotBlank())
            }
            var baseUrl by remember(m.id) { mutableStateOf(initialSourceCreds.baseUrl.ifBlank { src.defaultBaseUrl }) }
            var username by remember(m.id) { mutableStateOf(initialSourceCreds.username) }
            var password by remember(m.id) { mutableStateOf(initialSourceCreds.password) }
            var token by remember(m.id) { mutableStateOf(initialSourceCreds.token) }
            var rootPath by remember(m.id) { mutableStateOf(initialSourceCreds.rootPath) }
            var nasRootPath by remember(m.id) { mutableStateOf(initialSourceCreds.nasRootPath ?: initialSourceCreds.rootPath) }
            val separateNasRoot = "nasRootPath" in src.authFields
            val isAliyunNas = src.protocol == WorkshopSourceProtocol.ALIYUN_NAS
            val canMountLocal = src.mountAsLocal || isAliyunNas ||
                src.protocol == WorkshopSourceProtocol.WEBDAV ||
                src.protocol == WorkshopSourceProtocol.SUBSONIC
            var syncingLocal by remember(m.id) { mutableStateOf(false) }
            var localSyncStatus by remember(m.id) { mutableStateOf<String?>(null) }
            val detailScope = rememberCoroutineScope()

            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                WorkshopSheetSectionLabel(
                    if (isQishuiDirect) tr("workshop_advanced_custom_api", "高级：自建 API 服务器（可选）")
                    else tr("workshop_source_config_section", "音源连接设置"),
                )
                if (src.supportsBuiltinApi) {
                    AuraSheetListCard {
                        MochiSheetListRow(
                            title = tr("workshop_use_custom_api", "使用自建 API 服务器"),
                            subtitle = if (useCustomApi) {
                                tr("workshop_custom_api_on_sub", "当前使用自定义服务器接口，关闭即可切回官方直连")
                            } else {
                                tr("workshop_qishui_direct_sub", "默认直连官方接口，无需配置服务器地址")
                            },
                            onClick = {
                                useCustomApi = !useCustomApi
                                if (!useCustomApi) {
                                    val next = credsState.copy(baseUrl = "", token = "")
                                    credsState = next
                                    onSaveSourceCreds(next)
                                }
                            },
                            trailing = {
                                MochiSwitch(
                                    checked = useCustomApi,
                                    onCheckedChange = { checked ->
                                        useCustomApi = checked
                                        if (!checked) {
                                            val next = credsState.copy(baseUrl = "", token = "")
                                            credsState = next
                                            onSaveSourceCreds(next)
                                        }
                                    },
                                )
                            },
                        )
                    }
                }
                BlurAnimatedVisibility(
                    visible = useCustomApi,
                    label = "workshop-source-custom-fields",
                ) {
                    AuraSheetListCard(animateHeight = false) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            MochiFormField(
                                value = baseUrl,
                                onValueChange = { baseUrl = it },
                                label = if (isAliyunNas) {
                                    tr("workshop_nas_url_hint", "NAS / OpenList / WebDAV 地址（可选）")
                                } else {
                                    tr("workshop_source_url", "服务器 / 接口地址 (https://...)")
                                },
                                singleLine = true,
                            )
                            if ("username" in src.authFields) {
                                MochiFormField(
                                    value = username,
                                    onValueChange = { username = it },
                                    label = tr("workshop_source_username", "用户名"),
                                    singleLine = true,
                                )
                            }
                            if ("password" in src.authFields) {
                                MochiFormField(
                                    value = password,
                                    onValueChange = { password = it },
                                    label = tr("workshop_source_password", "密码"),
                                    singleLine = true,
                                    secure = true,
                                )
                            }
                            if ("token" in src.authFields) {
                                MochiFormField(
                                    value = token,
                                    onValueChange = { token = it },
                                    label = if (isAliyunNas) {
                                        tr("workshop_aliyun_token_hint", "阿里云盘 OpenAPI Token（可选）")
                                    } else {
                                        tr("workshop_source_token", "访问令牌 (Token / API Key)")
                                    },
                                    singleLine = true,
                                    secure = true,
                                )
                            }
                            if ("rootPath" in src.authFields || isAliyunNas) {
                                MochiFormField(
                                    value = rootPath,
                                    onValueChange = { rootPath = it },
                                    label = if (separateNasRoot) tr("workshop_aliyun_root_id", "阿里云盘文件夹 ID（可选）")
                                        else tr("workshop_root_path_hint", "根目录路径 / 文件夹 ID（可选，默认根目录）"),
                                    singleLine = true,
                                )
                            }
                            if (separateNasRoot) {
                                MochiFormField(
                                    value = nasRootPath,
                                    onValueChange = { nasRootPath = it },
                                    label = tr("workshop_nas_root_path", "NAS 根目录路径（可选）"),
                                    singleLine = true,
                                )
                            }
                            MochiButton(
                                onClick = {
                                    val next = credsState.copy(
                                        baseUrl = baseUrl,
                                        username = username,
                                        password = password,
                                        token = token,
                                        rootPath = rootPath,
                                        nasRootPath = nasRootPath.takeIf { separateNasRoot },
                                    )
                                    credsState = next
                                    onSaveSourceCreds(next)
                                },
                                style = MochiButtonStyle.Filled,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                MochiText(tr("save", "保存"))
                            }
                        }
                    }
                }
                if (canMountLocal && onSyncLocalLibrary != null) {
                    WorkshopSheetSectionLabel(tr("workshop_local_mount_section", "本地音乐库挂载"))
                    AuraSheetListCard(animateHeight = false) {
                        MochiSheetListRow(
                            title = tr("workshop_local_mount_title", "作为本地音乐使用"),
                            subtitle = localSyncStatus ?: if (mountedLocalCount > 0) {
                                tr("workshop_local_mount_count", "已同步 %d 首到本地音乐库（支持歌曲/专辑/歌手/文件夹浏览与搜索）").format(mountedLocalCount)
                            } else {
                                tr("workshop_local_mount_empty", "保存配置后点击同步，音频将直接挂载至「本地」音乐库")
                            },
                            value = if (mountedLocalCount > 0) "$mountedLocalCount" else null,
                        )
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            MochiButton(
                                onClick = {
                                    if (syncingLocal) return@MochiButton
                                    val next = credsState.copy(
                                        baseUrl = baseUrl,
                                        username = username,
                                        password = password,
                                        token = token,
                                        rootPath = rootPath,
                                        nasRootPath = nasRootPath.takeIf { separateNasRoot },
                                    )
                                    credsState = next
                                    onSaveSourceCreds(next)
                                    syncingLocal = true
                                    localSyncStatus = tr("workshop_local_syncing", "正在扫描云盘 / NAS 音频目录…")
                                    detailScope.launch {
                                        onSyncLocalLibrary().onSuccess { count ->
                                            localSyncStatus = tr("workshop_local_sync_done", "同步完成：已挂载 %d 首到本地音乐库").format(count)
                                        }.onFailure { err ->
                                            localSyncStatus = tr("workshop_local_sync_failed", "同步失败：%s").format(err.message ?: "Error")
                                        }
                                        syncingLocal = false
                                    }
                                },
                                enabled = !syncingLocal,
                                style = MochiButtonStyle.Filled,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                MochiText(
                                    if (syncingLocal) tr("workshop_local_syncing_btn", "正在同步…")
                                    else tr("workshop_local_sync_btn", "同步到本地音乐库"),
                                )
                            }
                            if (mountedLocalCount > 0 && onClearLocalLibrary != null) {
                                MochiButton(
                                    onClick = {
                                        onClearLocalLibrary()
                                        localSyncStatus = tr("workshop_local_cleared", "已清空本地挂载缓存")
                                    },
                                    style = MochiButtonStyle.Tonal,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    MochiText(tr("workshop_local_clear_btn", "清空本地挂载缓存"))
                                }
                            }
                        }
                    }
                }
            }
        }

        // Group 4: Actions
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            BlurAnimatedVisibility(visible = updateEntry != null, label = "workshop-update-btn") {
                updateEntry?.let { entry ->
                    MochiButton(
                        onClick = onUpdate,
                        enabled = !installing,
                        style = MochiButtonStyle.Filled,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        MochiText(
                            if (installing) tr("workshop_installing", "安装中")
                            else tr("workshop_update_to", "更新至 v%s").format(entry.version),
                        )
                    }
                }
            }
            MochiButton(
                onClick = onUninstall,
                style = MochiButtonStyle.Tonal,
                modifier = Modifier.fillMaxWidth(),
            ) {
                MochiText(tr("workshop_uninstall", "卸载插件"), color = colors.error)
            }
        }
    }
}

@Composable
internal fun WorkshopCloudDetailSheetContent(
    entry: WorkshopCloudEntry,
    lang: String,
    installed: Boolean,
    updatable: Boolean,
    installing: Boolean,
    onClose: () -> Unit,
    onInstall: () -> Unit,
) {
    AuraMochiSheetScaffold(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        header = {
            AuraMochiSheetHeader(
                title = entry.localizedName(lang),
                onClose = onClose,
                onConfirm = null,
            )
        },
    ) {
        AuraSheetListCard {
            MochiSheetListRow(
                title = tr("workshop_info_section", "插件信息"),
                subtitle = entry.localizedSummary(lang),
                value = "v${entry.version}",
            )
            MochiSheetListRow(
                title = tr("workshop_author", "作者"),
                value = entry.author,
            )
            MochiSheetListRow(
                title = tr("workshop_plugin_id", "插件 ID"),
                subtitle = entry.id,
                value = workshopCategoryLabel(entry.category),
            )
            if (entry.tags.isNotEmpty()) {
                MochiSheetListRow(
                    title = tr("workshop_tags", "标签"),
                    subtitle = entry.tags.joinToString(" · "),
                    value = if (entry.sizeBytes > 0L) formatPluginSize(entry.sizeBytes) else null,
                )
            }
        }

        MochiButton(
            onClick = onInstall,
            enabled = !installing,
            style = MochiButtonStyle.Filled,
            modifier = Modifier.fillMaxWidth(),
        ) {
            MochiText(
                when {
                    installing -> tr("workshop_installing", "安装中")
                    updatable -> tr("workshop_update_to", "更新至 v%s").format(entry.version)
                    installed -> tr("workshop_reinstall", "重新安装")
                    else -> tr("workshop_install_now", "安装并启用")
                },
            )
        }
    }
}

@Composable
internal fun WorkshopRepoManagerSheetContent(
    repos: List<WorkshopRepoSource>,
    activeRepoId: String,
    onClose: () -> Unit,
    onSelect: (WorkshopRepoSource) -> Unit,
    onAdd: (String, String) -> Unit,
    onDelete: (WorkshopRepoSource) -> Unit,
) {
    var customName by remember { mutableStateOf("") }
    var customUrl by remember { mutableStateOf("") }
    var showAddForm by remember { mutableStateOf(false) }

    AuraMochiSheetScaffold(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        header = {
            AuraMochiSheetHeader(
                title = tr("workshop_manage_repos", "仓库源管理"),
                onClose = onClose,
                onConfirm = null,
            )
        },
    ) {
        AuraSheetListCard {
            repos.forEach { repo ->
                val selected = repo.id == activeRepoId
                MochiSheetListRow(
                    title = repo.name,
                    subtitle = repo.description.ifBlank { repo.url },
                    checked = selected,
                    onClick = { onSelect(repo) },
                )
            }
        }

        val customRepos = repos.filterNot { it.official }
        BlurAnimatedVisibility(visible = customRepos.isNotEmpty(), label = "workshop-custom-repo-delete") {
            AuraSheetListCard {
                customRepos.forEach { repo ->
                    MochiSheetListRow(
                        title = "${tr("delete", "删除")} ${repo.name}",
                        destructive = true,
                        onClick = { onDelete(repo) },
                    )
                }
            }
        }

        AuraSheetListCard {
            MochiSheetListRow(
                title = tr("workshop_add_custom_repo", "添加自定义仓库源"),
                subtitle = tr("workshop_repo_url_hint", "registry.json 完整链接 (https://...)"),
                chevron = true,
                onClick = { showAddForm = !showAddForm },
            )
        }
        BlurAnimatedVisibility(visible = showAddForm, label = "workshop-add-repo-form") {
            AuraSheetListCard(animateHeight = false) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    MochiFormField(
                        value = customName,
                        onValueChange = { customName = it },
                        label = tr("workshop_repo_name_hint", "仓库名称（可选）"),
                        singleLine = true,
                    )
                    MochiFormField(
                        value = customUrl,
                        onValueChange = { customUrl = it },
                        label = tr("workshop_repo_url_hint", "registry.json 完整链接 (https://...)"),
                        singleLine = true,
                    )
                    MochiButton(
                        onClick = {
                            if (customUrl.isNotBlank()) {
                                onAdd(customName, customUrl)
                                customName = ""
                                customUrl = ""
                                showAddForm = false
                            }
                        },
                        enabled = customUrl.isNotBlank(),
                        style = MochiButtonStyle.Filled,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        MochiText(tr("workshop_add_and_switch", "添加并切换"))
                    }
                }
            }
        }
    }
}

@Composable
internal fun WorkshopSourceExplorerSheetContent(
    plugin: InstalledWorkshopPlugin,
    lang: String,
    initialCreds: WorkshopSourceCredentials,
    onSaveCreds: (WorkshopSourceCredentials) -> Unit,
    onPlayTracks: (List<WorkshopTrackResult>, Int) -> Unit,
    onEnqueueAll: (List<WorkshopTrackResult>) -> Unit,
    onClose: () -> Unit,
) {
    val source = plugin.manifest.sourcePayload ?: return
    val colors = MochiTheme.colorScheme
    val scope = rememberCoroutineScope()
    val isQishuiDirect = source.protocol == WorkshopSourceProtocol.QISHUI_BUILTIN
    val isAliyunNas = source.protocol == WorkshopSourceProtocol.ALIYUN_NAS
    val separateNasRoot = "nasRootPath" in source.authFields

    var credsState by remember(plugin.manifest.id) { mutableStateOf(initialCreds) }
    var baseUrl by remember(plugin.manifest.id) {
        mutableStateOf(initialCreds.baseUrl.ifBlank { source.defaultBaseUrl })
    }
    var username by remember(plugin.manifest.id) { mutableStateOf(initialCreds.username) }
    var password by remember(plugin.manifest.id) { mutableStateOf(initialCreds.password) }
    var token by remember(plugin.manifest.id) { mutableStateOf(initialCreds.token) }
    var rootPath by remember(plugin.manifest.id) { mutableStateOf(initialCreds.rootPath) }
    var nasRootPath by remember(plugin.manifest.id) { mutableStateOf(initialCreds.nasRootPath ?: initialCreds.rootPath) }
    var query by remember(plugin.manifest.id) { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var searchError by remember { mutableStateOf<String?>(null) }
    var results by remember { mutableStateOf<List<WorkshopTrackResult>>(emptyList()) }
    var showConfig by remember(plugin.manifest.id) {
        mutableStateOf(!source.supportsBuiltinApi && baseUrl.isBlank() && (!isAliyunNas || token.isBlank()))
    }

    fun currentCreds() = credsState.copy(
        baseUrl = baseUrl, username = username, password = password, token = token,
        rootPath = rootPath, nasRootPath = nasRootPath.takeIf { separateNasRoot },
    )
    val canSearch = source.supportsBuiltinApi || baseUrl.isNotBlank() || (isAliyunNas && token.isNotBlank())

    fun runSearch() {
        val creds = currentCreds()
        if (baseUrl.isNotBlank() || !source.supportsBuiltinApi) {
            onSaveCreds(creds)
        }
        searching = true
        searchError = null
        scope.launch {
            runCatching { WorkshopClient.searchSourceTracks(source, creds, query) }
                .onSuccess {
                    results = it
                    searching = false
                }
                .onFailure { err ->
                    searchError = err.message ?: "Request failed"
                    searching = false
                }
        }
    }

    AuraMochiSheetScaffold(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        header = {
            AuraMochiSheetHeader(
                title = plugin.manifest.localizedName(lang),
                onClose = onClose,
                onConfirm = null,
            )
        },
    ) {
        // Direct Login Card for Soda Music (zero server URL needed!)
        if (isQishuiDirect) {
            QishuiDirectLoginCard(
                creds = credsState,
                onUpdateCreds = { updated ->
                    credsState = updated
                    onSaveCreds(updated)
                },
            )
        }

        // Connection Mode & Optional Self-Hosted Config Card (collapsed by default for direct-login sources)
        AuraSheetListCard {
            val modeText = when {
                baseUrl.isNotBlank() -> baseUrl
                source.supportsBuiltinApi && credsState.cookie.isNotBlank() ->
                    tr("workshop_qishui_logged_in_sub", "已直连官方接口（账号：%s）").format(credsState.accountName.ifBlank { "汽水音乐用户" })
                source.supportsBuiltinApi -> tr("workshop_qishui_direct_sub", "默认直连官方接口，无需配置服务器地址")
                else -> tr("workshop_source_not_configured", "尚未配置服务器地址")
            }
            MochiSheetListRow(
                title = if (isQishuiDirect) tr("workshop_advanced_custom_api", "高级：自建 API 服务器（可选）")
                else tr("workshop_edit_config", "连接配置"),
                subtitle = modeText,
                value = if (baseUrl.isNotBlank()) tr("workshop_mode_custom", "自建 API")
                else if (source.supportsBuiltinApi) tr("workshop_mode_builtin", "官方直连")
                else source.protocol.name,
                chevron = true,
                onClick = { showConfig = !showConfig },
            )
        }
        BlurAnimatedVisibility(visible = showConfig, label = "workshop-explorer-config") {
            AuraSheetListCard(animateHeight = false) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    MochiFormField(
                        value = baseUrl,
                        onValueChange = { baseUrl = it },
                        label = tr("workshop_source_url", "服务器 / 接口地址 (https://...)"),
                        singleLine = true,
                    )
                    if ("username" in source.authFields) {
                        MochiFormField(
                            value = username,
                            onValueChange = { username = it },
                            label = tr("workshop_source_username", "用户名"),
                            singleLine = true,
                        )
                    }
                    if ("password" in source.authFields) {
                        MochiFormField(
                            value = password,
                            onValueChange = { password = it },
                            label = tr("workshop_source_password", "密码"),
                            singleLine = true,
                            secure = true,
                        )
                    }
                    if ("token" in source.authFields) {
                        MochiFormField(
                            value = token,
                            onValueChange = { token = it },
                            label = if (isAliyunNas) tr("workshop_aliyun_token_hint", "阿里云盘 OpenAPI Token（可选）")
                                else tr("workshop_source_token", "访问令牌 (Token / API Key)"),
                            singleLine = true,
                            secure = true,
                        )
                    }
                    if ("rootPath" in source.authFields) {
                        MochiFormField(
                            value = rootPath,
                            onValueChange = { rootPath = it },
                            label = if (separateNasRoot) tr("workshop_aliyun_root_id", "阿里云盘文件夹 ID（可选）")
                                else tr("workshop_root_path_hint", "根目录路径 / 文件夹 ID（可选，默认根目录）"),
                            singleLine = true,
                        )
                    }
                    if (separateNasRoot) {
                        MochiFormField(
                            value = nasRootPath,
                            onValueChange = { nasRootPath = it },
                            label = tr("workshop_nas_root_path", "NAS 根目录路径（可选）"),
                            singleLine = true,
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (source.supportsBuiltinApi && baseUrl.isNotBlank()) {
                            MochiButton(
                                onClick = {
                                    baseUrl = ""
                                    token = ""
                                    onSaveCreds(currentCreds())
                                    showConfig = false
                                },
                                style = MochiButtonStyle.Tonal,
                                modifier = Modifier.weight(1f),
                            ) {
                                MochiText(tr("workshop_restore_builtin", "恢复内置"))
                            }
                        }
                        MochiButton(
                            onClick = {
                                onSaveCreds(currentCreds())
                                showConfig = false
                            },
                            style = MochiButtonStyle.Filled,
                            modifier = Modifier.weight(1f),
                        ) {
                            MochiText(tr("save", "保存"))
                        }
                    }
                }
            }
        }

        // Group 2: Search Box inside AuraSheetListCard
        AuraSheetListCard {
            Row(
                modifier = Modifier.fillMaxWidth().padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) {
                    MochiFormField(
                        value = query,
                        onValueChange = { query = it },
                        label = if (source.supportsBuiltinApi) {
                            tr("workshop_qishui_search_hint", "输入歌名、歌手或粘贴汽水分享链接")
                        } else {
                            tr("workshop_source_search_hint", "输入歌名、歌手或留空列出目录")
                        },
                        useLabelAsPlaceholder = true,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { if (canSearch) runSearch() }),
                    )
                }
                MochiButton(
                    onClick = { runSearch() },
                    enabled = !searching && canSearch,
                    style = MochiButtonStyle.Filled,
                ) {
                    MochiText(if (searching) tr("loading", "加载中") else tr("workshop_source_query", "检索"))
                }
            }
        }

        BlurAnimatedVisibility(visible = searching, label = "workshop-explorer-loading") {
            Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MochiActivityIndicator(size = 24.dp, color = colors.onSurfaceVariant)
                MochiText(tr("searching", "正在搜索…"), style = MochiTheme.textStyles.bodyMedium, color = colors.onSurfaceVariant)
            }
        }

        BlurAnimatedVisibility(visible = searchError != null, label = "workshop-explorer-error") {
            AuraSheetListCard {
                MochiSheetListRow(
                    title = tr("workshop_sync_error_short", "请求失败"),
                    subtitle = searchError.orEmpty(),
                    destructive = true,
                )
            }
        }

        BlurAnimatedVisibility(visible = results.isNotEmpty(), label = "workshop-explorer-results") {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    WorkshopSheetSectionLabel(tr("workshop_source_results_count", "共找到 %d 首音轨").format(results.size))
                    MochiButton(
                        onClick = { onEnqueueAll(results) },
                        style = MochiButtonStyle.Tonal,
                    ) {
                        MochiText(tr("workshop_enqueue_all", "全部加入队列"))
                    }
                }
                AuraSheetListCard {
                    results.take(30).forEachIndexed { index, track ->
                        MochiSheetListRow(
                            title = track.title,
                            subtitle = listOf(track.artist, track.album).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { null },
                            trailing = {
                                MochiIonicon("play", style = MochiIconStyle.Filled, tint = colors.primary, size = 18.dp)
                            },
                            onClick = { onPlayTracks(results, index) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QishuiDirectLoginCard(
    creds: WorkshopSourceCredentials,
    onUpdateCreds: (WorkshopSourceCredentials) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val loggedIn = creds.cookie.isNotBlank()

    var showCookieInput by remember { mutableStateOf(false) }
    var cookieDraft by remember(creds.cookie) { mutableStateOf(creds.cookie) }
    var verifyingCookie by remember { mutableStateOf(false) }
    var authError by remember { mutableStateOf<String?>(null) }

    val officialLoginLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val capturedCookie = result.data?.getStringExtra(OfficialLoginActivity.EXTRA_COOKIE).orEmpty()
            if (capturedCookie.isNotBlank()) {
                verifyingCookie = true
                scope.launch {
                    val account = runCatching { WorkshopClient.verifyQishuiCookie(capturedCookie) }.getOrNull()
                    onUpdateCreds(
                        creds.copy(
                            cookie = capturedCookie,
                            accountName = account?.nickname.orEmpty().ifBlank { "汽水音乐用户" },
                            accountId = account?.accountId.orEmpty(),
                        ),
                    )
                    verifyingCookie = false
                }
            }
        }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        WorkshopSheetSectionLabel(tr("workshop_qishui_account_section", "汽水音乐账号登录"))
        AuraSheetListCard {
            if (loggedIn) {
                MochiSheetListRow(
                    title = creds.accountName.ifBlank { tr("workshop_qishui_user", "汽水音乐用户") },
                    subtitle = if (creds.accountId.isNotBlank()) "UID ${creds.accountId}" else tr("workshop_qishui_logged_in", "已登录"),
                    checked = true,
                )
                MochiSheetListRow(
                    title = tr("logout", "退出登录"),
                    destructive = true,
                    onClick = {
                        onUpdateCreds(creds.copy(cookie = "", accountName = "", accountId = ""))
                    },
                )
            } else {
                MochiSheetListRow(
                    title = tr("qishui_official_login", "汽水音乐官方登录"),
                    subtitle = tr("workshop_web_login_sub", "支持手机号验证码、抖音授权与扫码，登录成功自动同步"),
                    value = if (verifyingCookie) tr("loading", "加载中") else null,
                    chevron = true,
                    onClick = {
                        authError = null
                        officialLoginLauncher.launch(
                            OfficialLoginActivity.createIntent(context, clearCookies = false, provider = "qishui"),
                        )
                    },
                )

                MochiSheetListRow(
                    title = tr("workshop_cookie_login", "Cookie 直接登录"),
                    subtitle = tr("workshop_cookie_login_sub", "粘贴 douyin.com / 汽水音乐登录 Cookie"),
                    chevron = true,
                    onClick = { showCookieInput = !showCookieInput },
                )
            }
        }
        BlurAnimatedVisibility(visible = !loggedIn && showCookieInput, label = "qishui-cookie-panel") {
            AuraSheetListCard(animateHeight = false) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    MochiFormField(
                        value = cookieDraft,
                        onValueChange = { cookieDraft = it },
                        label = "Cookie (sessionid=...)",
                        singleLine = false,
                        maxLines = 4,
                    )
                    MochiButton(
                        onClick = {
                            if (cookieDraft.isBlank() || verifyingCookie) return@MochiButton
                            verifyingCookie = true
                            authError = null
                            scope.launch {
                                val account = runCatching { WorkshopClient.verifyQishuiCookie(cookieDraft) }.getOrNull()
                                onUpdateCreds(
                                    creds.copy(
                                        cookie = cookieDraft.trim(),
                                        accountName = account?.nickname.orEmpty().ifBlank { "汽水音乐用户" },
                                        accountId = account?.accountId.orEmpty(),
                                    ),
                                )
                                verifyingCookie = false
                                showCookieInput = false
                            }
                        },
                        enabled = cookieDraft.isNotBlank() && !verifyingCookie,
                        style = MochiButtonStyle.Filled,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        MochiText(if (verifyingCookie) tr("loading", "加载中") else tr("login", "登录"))
                    }
                }
            }
        }
        BlurAnimatedVisibility(visible = authError != null, label = "qishui-auth-err") {
            AuraSheetListCard(animateHeight = false) {
                MochiSheetListRow(
                    title = tr("workshop_sync_error_short", "请求失败"),
                    subtitle = authError.orEmpty(),
                    destructive = true,
                )
            }
        }
    }
}

@Composable
private fun WorkshopSheetSectionLabel(text: String) {
    MochiText(
        text = text,
        style = MochiTheme.textStyles.bodySmall.copy(fontWeight = FontWeight.SemiBold, fontSize = 13.sp),
        color = MochiTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 4.dp),
    )
}

private fun workshopCapabilitySubtitle(manifest: WorkshopPluginManifest): String = when (manifest.category) {
    WorkshopCategory.AUDIO -> tr("workshop_cap_audio_count", "包含 %d 套参量均衡器 / DSP 预设，启用后可在「音效」中选择").format(manifest.audioPresets.size)
    WorkshopCategory.THEME -> tr("workshop_cap_theme_np", "启用后在「正在播放界面 → 界面主题」新增可选项，不自动覆盖当前主题")
    WorkshopCategory.LYRICS -> tr("workshop_cap_lyrics_prompt", "启用后在「歌词主题 / 大模型译词预设」新增可选项，不自动覆盖当前配置")
    WorkshopCategory.LANGUAGE -> tr("workshop_cap_lang_count", "包含 %d 条界面文案，启用后在「外观 → 语言」下拉菜单新增可选项").format(manifest.languagePayload?.strings?.size ?: 0)
    WorkshopCategory.SOURCE -> {
        val src = manifest.sourcePayload
        if (src?.supportsBuiltinApi == true) {
            tr("workshop_builtin_api_ready", "内置免配置 API 已就绪（留空即开即用）")
        } else {
            tr("workshop_cap_source_proto", "• 协议类型：%s").format(src?.protocol?.name ?: "HTTP_JSON")
        }
    }
}
