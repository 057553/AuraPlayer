// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.ui

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import btm.m.auraplayer.AuraViewModel
import btm.m.auraplayer.audio.AudioDecoderMode
import btm.m.auraplayer.audio.SoundStyle
import btm.m.auraplayer.data.AppLogEntry
import btm.m.auraplayer.data.AppLogLevel
import btm.m.auraplayer.data.AppLogManager
import btm.m.auraplayer.data.CrashLogRecord
import btm.m.auraplayer.data.LogExportContext
import btm.m.auraplayer.data.LogExportItem
import btm.m.auraplayer.data.LogExportOptions
import btm.m.auraplayer.data.PerformanceMonitorCollector
import btm.m.auraplayer.lyrics.LlmRawOutputHistoryStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Delete
import top.yukonga.miuix.kmp.icon.symbol.Download
import top.yukonga.miuix.kmp.icon.symbol.Notes
import top.yukonga.miuix.kmp.icon.symbol.Refresh
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.basic.MochiCheckbox
import ui.feice.mochi.basic.MochiChip
import ui.feice.mochi.basic.MochiSwitch
import ui.feice.mochi.basic.Text as MochiText
import ui.feice.mochi.theme.MochiTheme
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val TAB_LIVE_LOGS = 0
private const val TAB_CRASH_LOGS = 1
private const val AUTO_REFRESH_INTERVAL_MS = 2000L

@Composable
internal fun AppLogPage(
    model: AuraViewModel,
    back: () -> Unit,
    isActive: Boolean = true,
) {
    val context = LocalContext.current
    val app = model.app
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current

    val privilege by app.rearPrivilege.state.collectAsState()
    val effectsState by app.effects.state.collectAsState()
    val nowPlayingState by app.nowPlaying.state.collectAsState()
    val settings = model.settings.value
    val uiStyle = LocalAppUiStyle.current
    val advancedMaterial = LocalAdvancedMaterialEnabled.current
    val runtimeShaderSupported = remember { isRuntimeShaderSupported() }

    var activeTab by rememberSaveable { mutableIntStateOf(TAB_LIVE_LOGS) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    var minLevelOrdinal by rememberSaveable { mutableIntStateOf(-1) }
    var auraTagsOnly by rememberSaveable { mutableStateOf(false) }
    var autoRefresh by rememberSaveable { mutableStateOf(false) }
    var newestFirst by rememberSaveable { mutableStateOf(true) }
    var pinnedTag by rememberSaveable { mutableStateOf<String?>(null) }

    var refreshTick by remember { mutableIntStateOf(0) }
    var loadingLogs by remember { mutableStateOf(false) }
    var logEntries by remember { mutableStateOf<List<AppLogEntry>>(emptyList()) }
    var crashRecords by remember { mutableStateOf<List<CrashLogRecord>>(emptyList()) }
    val llmHistoryCount by produceState(0, refreshTick) {
        value = withContext(Dispatchers.IO) {
            runCatching { LlmRawOutputHistoryStore.list(context.cacheDir).size }.getOrDefault(0)
        }
    }

    var selectedLogEntry by remember { mutableStateOf<AppLogEntry?>(null) }
    var selectedCrashRecord by remember { mutableStateOf<CrashLogRecord?>(null) }
    var selectedCrashContent by remember { mutableStateOf("") }
    var loadingCrashContent by remember { mutableStateOf(false) }
    var pendingDeleteCrash by remember { mutableStateOf<CrashLogRecord?>(null) }
    var confirmClearCrashes by remember { mutableStateOf(false) }
    var confirmClearBuffer by remember { mutableStateOf(false) }

    var exportSheetOpen by remember { mutableStateOf(false) }
    var exportOptions by remember { mutableStateOf(LogExportOptions()) }
    var exporting by remember { mutableStateOf(false) }

    LaunchedEffect(isActive, refreshTick) {
        if (!isActive) return@LaunchedEffect
        loadingLogs = true
        val logs = AppLogManager.collectLogcat()
        val crashes = AppLogManager.listCrashReports(context)
        logEntries = logs
        crashRecords = crashes
        loadingLogs = false
    }

    LaunchedEffect(isActive, autoRefresh, activeTab) {
        if (!isActive || !autoRefresh || activeTab != TAB_LIVE_LOGS) return@LaunchedEffect
        while (true) {
            delay(AUTO_REFRESH_INTERVAL_MS)
            logEntries = AppLogManager.collectLogcat()
        }
    }

    LaunchedEffect(selectedCrashRecord) {
        val record = selectedCrashRecord
        if (record == null) {
            selectedCrashContent = ""
            loadingCrashContent = false
        } else {
            loadingCrashContent = true
            selectedCrashContent = AppLogManager.readCrashReport(record)
            loadingCrashContent = false
        }
    }

    val minLevel = remember(minLevelOrdinal) {
        AppLogLevel.entries.getOrNull(minLevelOrdinal)
    }

    val filteredLogs = remember(logEntries, minLevel, searchQuery, auraTagsOnly, pinnedTag, newestFirst) {
        val list = AppLogManager.filterEntries(
            entries = logEntries,
            minLevel = minLevel,
            query = searchQuery,
            auraTagsOnly = auraTagsOnly,
            pinnedTag = pinnedTag,
        )
        if (newestFirst) list.asReversed() else list
    }

    val filteredCrashes = remember(crashRecords, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) crashRecords
        else crashRecords.filter {
            it.fileName.contains(q, ignoreCase = true) || it.summary.contains(q, ignoreCase = true)
        }
    }

    val hasActiveFilter = minLevel != null || searchQuery.isNotBlank() || auraTagsOnly || !pinnedTag.isNullOrBlank()
    val errorCount = remember(logEntries) {
        logEntries.count { it.level == AppLogLevel.ERROR || it.level == AppLogLevel.ASSERT }
    }
    val warnCount = remember(logEntries) {
        logEntries.count { it.level == AppLogLevel.WARN }
    }

    val uiSummaryText = remember(uiStyle, settings.appGlassMaterial, advancedMaterial, runtimeShaderSupported) {
        val styleLabel = when (uiStyle) {
            AppUiStyle.HYPER -> "Hyper"
            AppUiStyle.MATERIAL -> "Material"
            AppUiStyle.ONE -> "One"
        }
        buildString {
            append("$styleLabel · ${settings.appGlassMaterial.name} · ")
            append(if (advancedMaterial) "AdvancedMaterial=ON" else "AdvancedMaterial=OFF")
            if (runtimeShaderSupported) append(" · AGSL")
        }
    }

    fun buildExportContext(): LogExportContext {
        val song = model.current
        val audioDetails = when {
            song == null -> null
            !song.cloud -> model.localAudioDetails
            model.streamInfo != null -> {
                val info = model.streamInfo!!
                btm.m.auraplayer.playback.AudioDetails(
                    codec = info.codec,
                    sampleRate = info.sampleRate,
                    bits = info.bits,
                    bitrate = info.bitrate,
                )
            }
            model.audioFormat != null -> btm.m.auraplayer.playback.AudioDetails().withFormat(model.audioFormat)
            else -> null
        }
        val decoderLabel = when (effectsState.decoderMode) {
            AudioDecoderMode.FFMPEG_FIRST -> "FFMPEG_FIRST"
            AudioDecoderMode.SYSTEM_FIRST -> "SYSTEM_FIRST"
            AudioDecoderMode.SYSTEM_ONLY -> "SYSTEM_ONLY"
        }
        val dspMode = if (effectsState.config.bypass && effectsState.style == SoundStyle.ORIGINAL) "Bypass" else "Active"
        val audioPipelineSummary = buildString {
            append(if (song == null) "Idle" else if (model.playing) "Playing" else "Paused")
            append(" | Decoder=$decoderLabel | DSP=$dspMode(${effectsState.current.name.ifBlank { effectsState.selected }})")
            if (effectsState.usbExclusive) append(" | USBExclusive=${effectsState.usbBufferMs}ms")
        }
        val playbackDetails = buildString {
            appendLine("Aura Player Audio & Playback State")
            appendLine("Playing: ${model.playing}")
            appendLine("Queue Size: ${model.queue.size}")
            if (song != null) {
                appendLine("Current Track: ${song.title} - ${song.artist}")
                appendLine("Album: ${song.album}")
                appendLine("Source: ${if (song.cloud) "Cloud (${song.provider.ifBlank { "netease" }})" else "Local"}")
                appendLine("Duration: ${song.duration} ms")
            } else {
                appendLine("Current Track: None")
            }
            if (audioDetails != null) {
                appendLine("Codec: ${audioDetails.codec}")
                appendLine("Sample Rate: ${audioDetails.sampleRate} Hz")
                appendLine("Bit Depth: ${audioDetails.bits}-bit")
                appendLine("Bitrate: ${audioDetails.bitrate} bps")
            }
            appendLine("Decoder Mode: $decoderLabel")
            appendLine("DSP Bypass: ${effectsState.config.bypass}")
            appendLine("Sound Style: ${effectsState.style.name}")
            appendLine("Selected Preset: ${effectsState.current.name.ifBlank { effectsState.selected }}")
            appendLine("Anti-Clipping: ${effectsState.antiClipping}")
            appendLine("USB Exclusive: ${effectsState.usbExclusive} (buffer=${effectsState.usbBufferMs}ms)")
        }.trimEnd()

        val settingsSummary = buildString {
            appendLine("Aura Player Settings Summary (Sanitized)")
            appendLine("Language: ${settings.language.ifBlank { "system" }}")
            appendLine("UI Style: ${uiStyle.name}")
            appendLine("Glass Material: ${settings.appGlassMaterial.name}")
            appendLine("Dynamic Color: ${settings.dynamicColorEnabled}")
            appendLine("Launcher Icon Mode: ${settings.launcherIconMode.name}")
            appendLine("Haptic Strength: ${settings.hapticStrength.name}")
            appendLine("Prefer Embedded Lyrics: ${nowPlayingState.preferEmbeddedLyrics}")
            appendLine("Prefer Lyric Library: ${nowPlayingState.preferLyricLibrary}")
            appendLine("Floating Lyrics Enabled: ${app.floatingLyrics.state.value.enabled}")
            appendLine("Hyper Island Lyrics Enabled: ${app.hyperIslandLyrics.state.value.enabled}")
            appendLine("Cutout Ring Enabled: ${app.cutoutRing.state.value.enabled}")
            appendLine("Rear Screen Theme: ${app.rearScreen.state.value.theme.name}")
            appendLine("Privilege State: ${privilege.name}")
        }.trimEnd()

        val chronologicalFiltered = if (newestFirst) filteredLogs.asReversed() else filteredLogs
        return LogExportContext(
            allLogEntries = logEntries,
            filteredLogEntries = chronologicalFiltered,
            crashRecords = crashRecords,
            privilegeState = privilege,
            uiSummary = uiSummaryText,
            audioPipelineSummary = audioPipelineSummary,
            playbackStateDetails = playbackDetails,
            settingsSummary = settingsSummary,
        )
    }

    val zipSaver = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        exporting = true
        val snapshotOptions = exportOptions
        val exportContext = buildExportContext()
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        AppLogManager.writeExportZip(context, snapshotOptions, exportContext, out)
                    } ?: error("Cannot open output stream")
                }.isSuccess
            }
            exporting = false
            if (ok) {
                exportSheetOpen = false
                Toast.makeText(context, tr("app_logs_export_zip_done", "日志压缩包已导出"), Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, tr("app_logs_export_failed", "日志导出失败，请重试"), Toast.LENGTH_SHORT).show()
            }
        }
    }

    val txtSaver = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        exporting = true
        val chronological = if (newestFirst) filteredLogs.asReversed() else filteredLogs
        val redact = exportOptions.redactSensitive
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val payload = AppLogManager.formatEntriesAsText(chronological, redact)
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(payload.toByteArray(Charsets.UTF_8))
                    } ?: error("Cannot open output stream")
                }.isSuccess
            }
            exporting = false
            Toast.makeText(
                context,
                if (ok) tr("app_logs_export_txt_done", "文本日志已导出")
                else tr("app_logs_export_failed", "日志导出失败，请重试"),
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    fun shareZipBundle() {
        if (exporting) return
        exporting = true
        val snapshotOptions = exportOptions
        val exportContext = buildExportContext()
        scope.launch {
            val sharedFile = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = AppLogManager.shareDir(context)
                    dir.listFiles()?.forEach { old -> runCatching { old.delete() } }
                    val file = File(dir, AppLogManager.suggestedZipFileName())
                    FileOutputStream(file).use { out ->
                        AppLogManager.writeExportZip(context, snapshotOptions, exportContext, out)
                    }
                    file
                }.getOrNull()
            }
            exporting = false
            if (sharedFile != null) {
                exportSheetOpen = false
                shareLogZipFile(context, sharedFile)
            } else {
                Toast.makeText(context, tr("app_logs_export_failed", "日志导出失败，请重试"), Toast.LENGTH_SHORT).show()
            }
        }
    }

    BackHandler(enabled = searchExpanded || searchQuery.isNotEmpty()) {
        searchExpanded = false
        searchQuery = ""
        keyboard?.hide()
    }

    val crashTabLabel = if (crashRecords.isEmpty()) {
        tr("app_logs_tab_crashes", "崩溃记录")
    } else {
        "${tr("app_logs_tab_crashes", "崩溃记录")} (${crashRecords.size})"
    }

    AppPage(
        title = tr("app_logs", "运行日志"),
        onBack = back,
        actions = {
            MochiToolbarMenu(
                companion = ToolbarAction(
                    icon = MiuixIcons.Symbol.Download.toImageVector(),
                    label = tr("app_logs_export_zip", "导出日志"),
                    onClick = { exportSheetOpen = true },
                ),
                actions = buildList {
                    add(
                        ToolbarMenuItem(
                            label = tr("refresh", "刷新"),
                            icon = MiuixIcons.Symbol.Refresh.toImageVector(),
                            onClick = { refreshTick++ },
                        ),
                    )
                    add(
                        ToolbarMenuItem(
                            label = tr("app_logs_auto_refresh", "实时自动刷新"),
                            checked = autoRefresh,
                            onClick = { autoRefresh = !autoRefresh },
                        ),
                    )
                    add(
                        ToolbarMenuItem(
                            label = tr("app_logs_newest_first", "最新日志置顶"),
                            checked = newestFirst,
                            onClick = { newestFirst = !newestFirst },
                        ),
                    )
                    add(
                        ToolbarMenuItem(
                            label = tr("app_logs_copy_visible", "复制当前日志"),
                            icon = MiuixIcons.Symbol.Notes.toImageVector(),
                            onClick = {
                                val list = if (newestFirst) filteredLogs.asReversed() else filteredLogs
                                if (list.isEmpty()) {
                                    Toast.makeText(context, tr("app_logs_empty_copy", "当前没有可复制的日志"), Toast.LENGTH_SHORT).show()
                                } else {
                                    val text = AppLogManager.formatEntriesAsText(list, exportOptions.redactSensitive)
                                    copyToClipboard(context, "Aura Player Logs", text)
                                    Toast.makeText(context, tr("copied", "已复制"), Toast.LENGTH_SHORT).show()
                                }
                            },
                        ),
                    )
                    add(
                        ToolbarMenuItem(
                            label = tr("app_logs_export_txt", "导出纯文本 (.txt)"),
                            icon = MiuixIcons.Symbol.Download.toImageVector(),
                            onClick = { txtSaver.launch(AppLogManager.suggestedTxtFileName()) },
                        ),
                    )
                    add(
                        ToolbarMenuItem(
                            label = tr("app_logs_clear_buffer", "清空日志缓冲区"),
                            icon = MiuixIcons.Symbol.Delete.toImageVector(),
                            onClick = { confirmClearBuffer = true },
                        ),
                    )
                },
            )
        },
        header = {
            Column(Modifier.fillMaxWidth()) {
                SoftGlassHeaderTabs(
                    tabs = listOf(
                        tr("app_logs_tab_live", "实时日志"),
                        crashTabLabel,
                    ),
                    selected = activeTab,
                    onSelected = { activeTab = it },
                )
                PlaylistHeaderSearchBar(
                    query = searchQuery,
                    expanded = searchExpanded,
                    onQueryChange = { searchQuery = it },
                    onExpandedChange = { expanded ->
                        searchExpanded = expanded
                        if (!expanded) searchQuery = ""
                    },
                    onSearch = { keyboard?.hide() },
                    placeholder = if (activeTab == TAB_LIVE_LOGS) {
                        tr("app_logs_search_hint", "搜索日志内容、标签或时间")
                    } else {
                        tr("app_logs_crash_search_hint", "搜索崩溃异常或文件名")
                    },
                )
            }
        },
    ) { padding, scroll ->
        val chromeSpace = if (model.current != null) {
            104 + settings.navigationOffsetDp.coerceAtLeast(0)
        } else 28
        val contentPadding = PaddingValues(
            start = LocalAuraLayout.current.pageMargin,
            top = padding.calculateTopPadding() + 4.dp,
            end = LocalAuraLayout.current.pageMargin,
            bottom = padding.calculateBottomPadding() + chromeSpace.dp,
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize().nestedScroll(scroll.nestedScrollConnection),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (activeTab == TAB_LIVE_LOGS) {
                item("log_overview") {
                    LogOverviewCard(
                        totalCount = logEntries.size,
                        filteredCount = filteredLogs.size,
                        errorCount = errorCount,
                        warnCount = warnCount,
                        autoRefresh = autoRefresh,
                        loading = loadingLogs,
                        onOpenExport = { exportSheetOpen = true },
                    )
                }

                item("log_filters") {
                    AuraMochiTheme {
                        LazyRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            item("lvl_all") {
                                MochiChip(
                                    label = tr("app_logs_level_all", "全部级别"),
                                    selected = minLevel == null,
                                    onClick = { minLevelOrdinal = -1 },
                                )
                            }
                            item("lvl_debug") {
                                MochiChip(
                                    label = "Debug+",
                                    selected = minLevel == AppLogLevel.DEBUG,
                                    onClick = { minLevelOrdinal = AppLogLevel.DEBUG.ordinal },
                                )
                            }
                            item("lvl_info") {
                                MochiChip(
                                    label = "Info+",
                                    selected = minLevel == AppLogLevel.INFO,
                                    onClick = { minLevelOrdinal = AppLogLevel.INFO.ordinal },
                                )
                            }
                            item("lvl_warn") {
                                MochiChip(
                                    label = "Warn+",
                                    selected = minLevel == AppLogLevel.WARN,
                                    onClick = { minLevelOrdinal = AppLogLevel.WARN.ordinal },
                                )
                            }
                            item("lvl_error") {
                                MochiChip(
                                    label = "Error",
                                    selected = minLevel == AppLogLevel.ERROR,
                                    onClick = { minLevelOrdinal = AppLogLevel.ERROR.ordinal },
                                )
                            }
                            item("filter_aura") {
                                MochiChip(
                                    label = tr("app_logs_only_aura", "仅 Aura 模块"),
                                    selected = auraTagsOnly,
                                    onClick = { auraTagsOnly = !auraTagsOnly },
                                )
                            }
                            pinnedTag?.let { tag ->
                                item("pinned_tag") {
                                    MochiChip(
                                        label = "${tr("app_logs_tag_prefix", "标签")}: $tag ×",
                                        selected = true,
                                        onClick = { pinnedTag = null },
                                    )
                                }
                            }
                        }
                    }
                }

                if (filteredLogs.isEmpty()) {
                    item("logs_empty") {
                        SeamlessCard(
                            modifier = Modifier.fillMaxWidth(),
                            cornerRadius = 26.dp,
                            insideMargin = PaddingValues(horizontal = 20.dp, vertical = 22.dp),
                        ) {
                            Text(
                                text = when {
                                    loadingLogs -> tr("app_logs_loading", "正在读取进程日志…")
                                    hasActiveFilter && logEntries.isNotEmpty() -> tr("app_logs_no_match", "没有符合当前筛选条件的日志")
                                    else -> tr("app_logs_empty", "暂无可显示的运行日志")
                                },
                                style = MiuixTheme.textStyles.body2,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }
                    }
                } else {
                    items(filteredLogs, key = AppLogEntry::id) { entry ->
                        LogEntryCard(entry = entry) {
                            selectedLogEntry = entry
                        }
                    }
                }
            } else {
                item("crash_summary") {
                    val totalCrashBytes = remember(crashRecords) { crashRecords.sumOf { it.sizeBytes } }
                    SeamlessCard(
                        modifier = Modifier.fillMaxWidth(),
                        cornerRadius = 26.dp,
                        insideMargin = PaddingValues(0.dp),
                    ) {
                        val summary = if (crashRecords.isEmpty()) {
                            tr("app_logs_crash_empty_summary", "应用运行稳定，暂未捕获到未处理异常")
                        } else {
                            tr("app_logs_crash_count_summary", "已记录 %d 份崩溃日志 · %s · 点击清空")
                                .format(crashRecords.size, PerformanceMonitorCollector.formatBytes(totalCrashBytes))
                        }
                        Preference(
                            title = tr("app_logs_crash_storage", "本地崩溃记录"),
                            summary = summary,
                            enabled = crashRecords.isNotEmpty(),
                        ) {
                            confirmClearCrashes = true
                        }
                    }
                }

                if (filteredCrashes.isEmpty()) {
                    item("crash_empty") {
                        SeamlessCard(
                            modifier = Modifier.fillMaxWidth(),
                            cornerRadius = 26.dp,
                            insideMargin = PaddingValues(horizontal = 20.dp, vertical = 22.dp),
                        ) {
                            Text(
                                text = if (searchQuery.isNotBlank() && crashRecords.isNotEmpty()) {
                                    tr("app_logs_crash_no_match", "没有匹配的崩溃记录")
                                } else {
                                    tr("app_logs_crash_empty", "暂无崩溃记录")
                                },
                                style = MiuixTheme.textStyles.body2,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }
                    }
                } else {
                    items(filteredCrashes, key = CrashLogRecord::fileName) { record ->
                        CrashRecordCard(record = record) {
                            selectedCrashRecord = record
                        }
                    }
                }
            }
        }
    }

    // Mochi Sheet: Export ZIP with selectable contents
    LogExportSheet(
        show = exportSheetOpen,
        options = exportOptions,
        onOptionsChange = { exportOptions = it },
        totalLogCount = logEntries.size,
        filteredLogCount = filteredLogs.size,
        hasActiveFilter = hasActiveFilter,
        crashRecords = crashRecords,
        llmHistoryCount = llmHistoryCount,
        exporting = exporting,
        onDismiss = { exportSheetOpen = false },
        onSaveZip = {
            zipSaver.launch(AppLogManager.suggestedZipFileName())
        },
        onShareZip = ::shareZipBundle,
    )

    // Mochi Sheet: Inspect single log entry
    selectedLogEntry?.let { entry ->
        val levelName = entry.level.name
        val meta = listOf(
            entry.timestamp,
            levelName,
            "PID ${entry.pid} / TID ${entry.tid}",
        ).filter { it.isNotBlank() }.joinToString(" · ")
        AuraActionSheet(
            show = true,
            showCloseButton = true,
            title = entry.tag.ifBlank { "logcat" },
            summary = meta,
            initiallyExpanded = false,
            onDismissRequest = { selectedLogEntry = null },
        ) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(MochiTheme.colorScheme.surfaceVariant)
                        .padding(12.dp),
                ) {
                    SelectionContainer {
                        MochiText(
                            text = entry.message.ifBlank { entry.rawLine },
                            style = MochiTheme.textStyles.bodyMedium.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                            ),
                            color = MochiTheme.colorScheme.onSurface,
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MochiButton(
                        onClick = {
                            pinnedTag = entry.tag
                            selectedLogEntry = null
                        },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                        style = MochiButtonStyle.Tonal,
                    ) { MochiText(tr("app_logs_filter_by_tag", "仅看此标签")) }
                    MochiButton(
                        onClick = {
                            val text = if (exportOptions.redactSensitive) {
                                AppLogManager.redactSensitiveText(entry.rawLine)
                            } else {
                                entry.rawLine
                            }
                            copyToClipboard(context, entry.tag, text)
                            Toast.makeText(context, tr("copied", "已复制"), Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                        style = MochiButtonStyle.Filled,
                    ) { MochiText(tr("copy", "复制")) }
                }
            }
        }
    }

    // Mochi Sheet: Inspect crash report
    selectedCrashRecord?.let { record ->
        val stamp = remember(record.timestampMs) {
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(record.timestampMs))
        }
        AuraActionSheet(
            show = true,
            showCloseButton = true,
            title = record.fileName,
            summary = "$stamp · ${PerformanceMonitorCollector.formatBytes(record.sizeBytes)}",
            initiallyExpanded = true,
            onDismissRequest = { selectedCrashRecord = null },
        ) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(MochiTheme.colorScheme.surfaceVariant)
                        .padding(12.dp),
                ) {
                    SelectionContainer {
                        MochiText(
                            text = if (loadingCrashContent) {
                                tr("loading", "加载中…")
                            } else {
                                selectedCrashContent.ifBlank { record.summary }
                            },
                            style = MochiTheme.textStyles.bodyMedium.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.5.sp,
                                lineHeight = 17.sp,
                            ),
                            color = MochiTheme.colorScheme.onSurface,
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MochiButton(
                        onClick = {
                            pendingDeleteCrash = record
                            selectedCrashRecord = null
                        },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                        style = MochiButtonStyle.Tonal,
                    ) { MochiText(tr("delete", "删除"), color = MochiTheme.colorScheme.error) }
                    MochiButton(
                        onClick = {
                            val text = if (exportOptions.redactSensitive) {
                                AppLogManager.redactSensitiveText(selectedCrashContent)
                            } else {
                                selectedCrashContent
                            }
                            copyToClipboard(context, record.fileName, text)
                            Toast.makeText(context, tr("copied", "已复制"), Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                        style = MochiButtonStyle.Filled,
                    ) { MochiText(tr("copy", "复制")) }
                }
            }
        }
    }

    AuraConfirmationDialog(
        show = confirmClearBuffer,
        title = tr("app_logs_clear_buffer", "清空日志缓冲区"),
        summary = tr("app_logs_clear_buffer_summary", "将清空当前进程的 logcat 缓冲区并重新采样，不会删除已保存的崩溃记录。"),
        onDismissRequest = { confirmClearBuffer = false },
        confirmLabel = tr("clear", "清空"),
        destructive = true,
        onConfirm = {
            confirmClearBuffer = false
            scope.launch {
                AppLogManager.clearLogcatBuffer()
                refreshTick++
                Toast.makeText(context, tr("app_logs_buffer_cleared", "日志缓冲区已清空"), Toast.LENGTH_SHORT).show()
            }
        },
    )

    AuraConfirmationDialog(
        show = confirmClearCrashes,
        title = tr("app_logs_clear_crashes_title", "清空全部崩溃记录"),
        summary = tr("app_logs_clear_crashes_summary", "确定删除全部 %d 份本地崩溃日志吗？此操作无法撤销。").format(crashRecords.size),
        onDismissRequest = { confirmClearCrashes = false },
        confirmLabel = tr("clear", "清空"),
        destructive = true,
        onConfirm = {
            confirmClearCrashes = false
            scope.launch {
                AppLogManager.clearCrashReports(context)
                refreshTick++
                Toast.makeText(context, tr("app_logs_crashes_cleared", "已清空崩溃记录"), Toast.LENGTH_SHORT).show()
            }
        },
    )

    pendingDeleteCrash?.let { record ->
        AuraConfirmationDialog(
            show = true,
            title = tr("confirm_delete", "确认删除"),
            summary = tr("app_logs_delete_crash_confirm", "确定删除崩溃日志「%s」吗？").format(record.fileName),
            onDismissRequest = { pendingDeleteCrash = null },
            confirmLabel = tr("delete", "删除"),
            destructive = true,
            onConfirm = {
                pendingDeleteCrash = null
                scope.launch {
                    AppLogManager.deleteCrashReport(record)
                    refreshTick++
                }
            },
        )
    }
}

@Composable
private fun LogOverviewCard(
    totalCount: Int,
    filteredCount: Int,
    errorCount: Int,
    warnCount: Int,
    autoRefresh: Boolean,
    loading: Boolean,
    onOpenExport: () -> Unit,
) {
    val primary = MiuixTheme.colorScheme.primary
    val secondary = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val errorColor = Color(0xFFD32F2F)
    val warnColor = Color(0xFFD97706)

    SeamlessCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 26.dp,
        insideMargin = PaddingValues(16.dp),
        showIndication = true,
        onClick = onOpenExport,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(if (autoRefresh) primary else secondary.copy(alpha = 0.45f)),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = when {
                        loading && totalCount == 0 -> tr("app_logs_loading", "正在读取进程日志…")
                        autoRefresh -> tr("app_logs_status_live", "实时跟踪中")
                        else -> tr("app_logs_status_snapshot", "进程日志快照")
                    },
                    style = MiuixTheme.textStyles.body1,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                text = tr("app_logs_export_zip_cta", "导出 ZIP"),
                style = MiuixTheme.textStyles.footnote1,
                fontWeight = FontWeight.SemiBold,
                color = primary,
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (filteredCount == totalCount) {
                    tr("app_logs_count_total", "%d 条日志").format(totalCount)
                } else {
                    tr("app_logs_count_filtered", "显示 %d / %d 条").format(filteredCount, totalCount)
                },
                style = MiuixTheme.textStyles.footnote1,
                color = secondary,
            )
            if (errorCount > 0) {
                Text(
                    text = tr("app_logs_error_count", "错误 %d").format(errorCount),
                    style = MiuixTheme.textStyles.footnote1,
                    fontWeight = FontWeight.Medium,
                    color = errorColor,
                )
            }
            if (warnCount > 0) {
                Text(
                    text = tr("app_logs_warn_count", "警告 %d").format(warnCount),
                    style = MiuixTheme.textStyles.footnote1,
                    fontWeight = FontWeight.Medium,
                    color = warnColor,
                )
            }
        }
    }
}

@Composable
private fun LogEntryCard(
    entry: AppLogEntry,
    onClick: () -> Unit,
) {
    val accentColor = when (entry.level) {
        AppLogLevel.ERROR, AppLogLevel.ASSERT -> Color(0xFFD32F2F)
        AppLogLevel.WARN -> Color(0xFFD97706)
        AppLogLevel.INFO -> MiuixTheme.colorScheme.primary
        AppLogLevel.DEBUG, AppLogLevel.VERBOSE -> MiuixTheme.colorScheme.onSurfaceVariantSummary
    }
    val shortTime = remember(entry.timestamp) {
        entry.timestamp.substringAfter(' ', entry.timestamp)
    }

    SeamlessCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 22.dp,
        insideMargin = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        showIndication = true,
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = entry.level.code.toString(),
                style = MiuixTheme.textStyles.footnote1.copy(
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                ),
                color = accentColor,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = entry.tag.ifBlank { "logcat" },
                modifier = Modifier.weight(1f),
                style = MiuixTheme.textStyles.body2,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = shortTime,
                style = MiuixTheme.textStyles.footnote1.copy(fontFamily = FontFamily.Monospace),
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 1,
            )
        }
        if (entry.message.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = entry.message,
                style = MiuixTheme.textStyles.body2.copy(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                ),
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun CrashRecordCard(
    record: CrashLogRecord,
    onClick: () -> Unit,
) {
    val stamp = remember(record.timestampMs) {
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(record.timestampMs))
    }
    SeamlessCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 24.dp,
        insideMargin = PaddingValues(16.dp),
        showIndication = true,
        onClick = onClick,
    ) {
        Text(
            text = record.summary,
            style = MiuixTheme.textStyles.body1,
            fontWeight = FontWeight.SemiBold,
            color = Color(0xFFD32F2F),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "$stamp · ${record.fileName} · ${PerformanceMonitorCollector.formatBytes(record.sizeBytes)}",
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun LogExportSheet(
    show: Boolean,
    options: LogExportOptions,
    onOptionsChange: (LogExportOptions) -> Unit,
    totalLogCount: Int,
    filteredLogCount: Int,
    hasActiveFilter: Boolean,
    crashRecords: List<CrashLogRecord>,
    llmHistoryCount: Int,
    exporting: Boolean,
    onDismiss: () -> Unit,
    onSaveZip: () -> Unit,
    onShareZip: () -> Unit,
) {
    AuraMochiSheet(
        show = show,
        onDismissRequest = onDismiss,
        dismissEnabled = !exporting,
        initiallyExpanded = true,
    ) {
        val surface = LocalAuraSheetBackground.current
        val availableItems = remember(crashRecords.size, llmHistoryCount) {
            buildSet {
                add(LogExportItem.APP_LOGCAT)
                if (crashRecords.isNotEmpty()) add(LogExportItem.CRASH_REPORTS)
                add(LogExportItem.DEVICE_AND_APP_INFO)
                add(LogExportItem.PERFORMANCE_SNAPSHOT)
                add(LogExportItem.PLAYBACK_AUDIO_STATE)
                add(LogExportItem.SETTINGS_SUMMARY)
                if (llmHistoryCount > 0) add(LogExportItem.LLM_RAW_HISTORY)
            }
        }
        val effectiveSelected = options.items intersect availableItems
        val canExport = effectiveSelected.isNotEmpty() && !exporting

        val recommendedSet = remember(availableItems) {
            LogExportOptions.defaultRecommendedItems() intersect availableItems
        }
        val logsOnlySet = remember(availableItems) {
            LogExportOptions.logsOnlyItems() intersect availableItems
        }

        fun toggleItem(item: LogExportItem) {
            if (item !in availableItems || exporting) return
            val next = if (item in options.items) options.items - item else options.items + item
            onOptionsChange(options.copy(items = next))
        }

        AuraMochiSheetScaffold(
            modifier = Modifier.fillMaxSize().background(surface),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            header = {
                AuraMochiSheetHeader(
                    title = tr("app_logs_export_sheet_title", "导出日志压缩包"),
                    onClose = onDismiss,
                    onConfirm = null,
                    closeEnabled = !exporting,
                )
            },
        ) {
            MochiText(
                text = tr("app_logs_export_sheet_summary", "选择要打包进 ZIP 的诊断内容，便于排查播放、界面或崩溃问题"),
                style = MochiTheme.textStyles.bodyMedium,
                color = MochiTheme.colorScheme.onSurfaceVariant,
            )

            // Quick preset selection chips
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item("preset_recommended") {
                    MochiChip(
                        label = tr("app_logs_preset_recommended", "推荐诊断包"),
                        selected = effectiveSelected == recommendedSet,
                        enabled = !exporting,
                        onClick = { onOptionsChange(options.copy(items = recommendedSet)) },
                    )
                }
                item("preset_all") {
                    MochiChip(
                        label = tr("select_all", "全选"),
                        selected = effectiveSelected == availableItems,
                        enabled = !exporting,
                        onClick = { onOptionsChange(options.copy(items = availableItems)) },
                    )
                }
                item("preset_logs_only") {
                    MochiChip(
                        label = tr("app_logs_preset_logs_only", "仅日志"),
                        selected = effectiveSelected == logsOnlySet,
                        enabled = !exporting,
                        onClick = { onOptionsChange(options.copy(items = logsOnlySet)) },
                    )
                }
            }

            // Selectable ZIP contents
            AuraSheetListCard {
                val logcatLines = if (options.filteredLogcatOnly && hasActiveFilter) filteredLogCount else totalLogCount
                ExportContentRow(
                    title = tr("app_logs_item_logcat", "应用运行日志"),
                    subtitle = tr("app_logs_item_logcat_sub", "logs/app-logcat.txt · %d 条记录").format(logcatLines),
                    checked = LogExportItem.APP_LOGCAT in effectiveSelected,
                    enabled = !exporting,
                    onClick = { toggleItem(LogExportItem.APP_LOGCAT) },
                )

                val crashAvailable = crashRecords.isNotEmpty()
                val crashBytes = crashRecords.sumOf { it.sizeBytes }
                ExportContentRow(
                    title = tr("app_logs_item_crashes", "崩溃日志"),
                    subtitle = if (crashAvailable) {
                        tr("app_logs_item_crashes_sub", "crashes/ · %d 份 · %s")
                            .format(crashRecords.size, PerformanceMonitorCollector.formatBytes(crashBytes))
                    } else {
                        tr("app_logs_item_crashes_empty", "暂无崩溃记录")
                    },
                    checked = LogExportItem.CRASH_REPORTS in effectiveSelected,
                    enabled = crashAvailable && !exporting,
                    onClick = { toggleItem(LogExportItem.CRASH_REPORTS) },
                )

                ExportContentRow(
                    title = tr("app_logs_item_device", "设备与应用环境"),
                    subtitle = tr("app_logs_item_device_sub", "版本、系统、机型、屏幕与渲染管线信息"),
                    checked = LogExportItem.DEVICE_AND_APP_INFO in effectiveSelected,
                    enabled = !exporting,
                    onClick = { toggleItem(LogExportItem.DEVICE_AND_APP_INFO) },
                )

                ExportContentRow(
                    title = tr("app_logs_item_performance", "性能与内存快照"),
                    subtitle = tr("app_logs_item_performance_sub", "内存占用、磁盘缓存、CPU 与电量状态"),
                    checked = LogExportItem.PERFORMANCE_SNAPSHOT in effectiveSelected,
                    enabled = !exporting,
                    onClick = { toggleItem(LogExportItem.PERFORMANCE_SNAPSHOT) },
                )

                ExportContentRow(
                    title = tr("app_logs_item_audio", "音频与播放管线状态"),
                    subtitle = tr("app_logs_item_audio_sub", "当前音轨参数、解码器、DSP 与 USB 独占状态"),
                    checked = LogExportItem.PLAYBACK_AUDIO_STATE in effectiveSelected,
                    enabled = !exporting,
                    onClick = { toggleItem(LogExportItem.PLAYBACK_AUDIO_STATE) },
                )

                ExportContentRow(
                    title = tr("app_logs_item_settings", "配置摘要"),
                    subtitle = tr("app_logs_item_settings_sub", "界面、歌词与音频功能开关（不含账号与密钥）"),
                    checked = LogExportItem.SETTINGS_SUMMARY in effectiveSelected,
                    enabled = !exporting,
                    onClick = { toggleItem(LogExportItem.SETTINGS_SUMMARY) },
                )

                val llmAvailable = llmHistoryCount > 0
                ExportContentRow(
                    title = tr("app_logs_item_llm_history", "大模型翻译历史输出"),
                    subtitle = if (llmAvailable) {
                        tr("app_logs_item_llm_history_sub", "llm-raw-history/ · %d 条记录").format(llmHistoryCount)
                    } else {
                        tr("app_logs_item_llm_history_empty", "暂无翻译历史输出记录")
                    },
                    checked = LogExportItem.LLM_RAW_HISTORY in effectiveSelected,
                    enabled = llmAvailable && !exporting,
                    onClick = { toggleItem(LogExportItem.LLM_RAW_HISTORY) },
                )
            }

            // Export options
            AuraSheetListCard {
                MochiSheetListRow(
                    title = tr("app_logs_redact_sensitive", "敏感信息自动脱敏"),
                    subtitle = tr("app_logs_redact_sensitive_sub", "自动隐藏 Cookie、Token、API 密钥与邮箱地址"),
                    enabled = !exporting,
                    onClick = { onOptionsChange(options.copy(redactSensitive = !options.redactSensitive)) },
                    trailing = {
                        MochiSwitch(
                            checked = options.redactSensitive,
                            onCheckedChange = { onOptionsChange(options.copy(redactSensitive = it)) },
                            enabled = !exporting,
                        )
                    },
                )
                if (hasActiveFilter && LogExportItem.APP_LOGCAT in effectiveSelected) {
                    MochiSheetListRow(
                        title = tr("app_logs_export_filtered_only", "仅包含当前筛选结果"),
                        subtitle = tr("app_logs_export_filtered_only_sub", "仅导出符合当前搜索与级别条件的 %d 条日志").format(filteredLogCount),
                        enabled = !exporting,
                        onClick = { onOptionsChange(options.copy(filteredLogcatOnly = !options.filteredLogcatOnly)) },
                        trailing = {
                            MochiSwitch(
                                checked = options.filteredLogcatOnly,
                                onCheckedChange = { onOptionsChange(options.copy(filteredLogcatOnly = it)) },
                                enabled = !exporting,
                            )
                        },
                    )
                }
            }

            // Action buttons
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                MochiButton(
                    onClick = onSaveZip,
                    enabled = canExport,
                    modifier = Modifier.fillMaxWidth(),
                    style = MochiButtonStyle.Filled,
                ) {
                    MochiText(
                        if (exporting) {
                            tr("app_logs_exporting", "正在打包 ZIP…")
                        } else {
                            tr("app_logs_save_zip", "保存 ZIP 到本地（已选 %d 项）").format(effectiveSelected.size)
                        },
                    )
                }
                MochiButton(
                    onClick = onShareZip,
                    enabled = canExport,
                    modifier = Modifier.fillMaxWidth(),
                    style = MochiButtonStyle.Tonal,
                ) {
                    MochiText(tr("app_logs_share_zip", "直接分享 ZIP 压缩包"))
                }
            }
        }
    }
}

@Composable
private fun ExportContentRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    MochiSheetListRow(
        title = title,
        subtitle = subtitle,
        modifier = Modifier.semantics { toggleableState = ToggleableState(checked) },
        enabled = enabled,
        onClick = onClick,
        trailing = {
            MochiCheckbox(
                checked = checked,
                onCheckedChange = null,
                enabled = enabled,
            )
        },
    )
}

private fun shareLogZipFile(context: Context, file: File) {
    runCatching {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.preset-files", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, tr("app_logs_share_zip", "直接分享 ZIP 压缩包")))
    }.onFailure {
        Toast.makeText(context, tr("app_logs_export_failed", "日志导出失败，请重试"), Toast.LENGTH_SHORT).show()
    }
}
