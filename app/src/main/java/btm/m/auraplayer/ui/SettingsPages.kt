package btm.m.auraplayer.ui

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import btm.m.auraplayer.AuraViewModel
import btm.m.auraplayer.data.BottomNavigationTab
import btm.m.auraplayer.data.CloudAccount
import btm.m.auraplayer.data.HomeBannerTarget
import btm.m.auraplayer.data.LibraryFilter
import btm.m.auraplayer.data.NAVIGATION_OFFSET_DP_RANGE
import btm.m.auraplayer.data.SettingsIconFamily
import btm.m.auraplayer.data.SettingsIconStyle
import btm.m.auraplayer.data.WorkshopCategory
import btm.m.auraplayer.data.homeContentSources
import btm.m.auraplayer.data.stripParentheticalSuffix
import btm.m.auraplayer.ui.navigation.NavigationMaterialSettings
import btm.m.auraplayer.ui.navigation.NavigationStyle
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Audio
import top.yukonga.miuix.kmp.icon.symbol.Camera1
import top.yukonga.miuix.kmp.icon.symbol.CloudFill
import top.yukonga.miuix.kmp.icon.symbol.Financial
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.icon.symbol.MyDevice
import top.yukonga.miuix.kmp.icon.symbol.PptNotes
import top.yukonga.miuix.kmp.icon.symbol.RearScreen
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.icon.symbol.SharedMembers
import top.yukonga.miuix.kmp.icon.symbol.Sidebar
import top.yukonga.miuix.kmp.icon.symbol.SoundWave
import top.yukonga.miuix.kmp.icon.symbol.Theme
import top.yukonga.miuix.kmp.icon.symbol.Update
import top.yukonga.miuix.kmp.icon.symbol.WeatherForecastPlay
import top.yukonga.miuix.kmp.icon.symbol.Widget
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.basic.Text as MochiText
import ui.feice.mochi.icons.MochiIconStyle
import ui.feice.mochi.icons.MochiIonicon
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.theme.MochiTheme
import kotlin.math.roundToInt

@Composable
fun SettingsPage(
    model: AuraViewModel,
    padding: PaddingValues,
    open: (String) -> Unit,
    searchQuery: String = "",
    searchExpanded: Boolean = false,
    onDismissSearch: () -> Unit = {},
) {
    val value = model.settings.value
    val widgetState by model.app.desktopWidget.state.collectAsState()
    val llmState by model.app.llmTranslation.state.collectAsState()
    val cutoutRingState by model.app.cutoutRing.state.collectAsState()
    val rearScreenSupported = remember { btm.m.auraplayer.rear.RearScreenDevice.isSupported() }
    val filtering = searchQuery.isNotBlank()
    val searchActive = filtering || searchExpanded
    val listState = rememberLazyListState()
    val keyboard = LocalSoftwareKeyboardController.current
    val highlightController = LocalSettingsHighlight.current
    LaunchedEffect(searchQuery) { listState.scrollToItem(0) }
    if (!filtering) {
        HandleSettingsHighlightScroll(listState) { targetId ->
            when (targetId) {
                "appearance_settings" -> 0
                else -> null
            }
        }
    }

    val matchedByCategory = if (filtering) {
        val entries = buildSettingsSearchEntries(
            settings = value,
            widgetState = widgetState,
            llmState = llmState,
            cutoutRingState = cutoutRingState,
            rearScreenSupported = rearScreenSupported,
        )
        val matched = filterSettingsSearchEntries(entries, searchQuery)
        SettingsSearchCategory.entries.mapNotNull { category ->
            val items = matched.filter { it.category == category }
            if (items.isEmpty()) null else category to items
        }
    } else {
        emptyList()
    }

    LazyColumn(
        pageContentModifier().let { if (searchActive) it.imePadding() else it },
        state = listState,
        contentPadding = padding,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (filtering) {
            if (matchedByCategory.isEmpty()) {
                item(key = "settings_search_empty") {
                    SeamlessCard(
                        Modifier.fillMaxWidth(),
                        cornerRadius = 26.dp,
                        insideMargin = PaddingValues(horizontal = 24.dp, vertical = 32.dp),
                    ) {
                        Column(
                            Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = MiuixIcons.Symbol.Search.toImageVector(),
                                contentDescription = null,
                                modifier = Modifier.size(36.dp),
                                tint = MiuixTheme.colorScheme.primary,
                            )
                            Text(
                                text = tr("settings_search_empty_title", "未找到相关设置"),
                                style = MiuixTheme.textStyles.title3,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center,
                            )
                            Text(
                                text = tr("settings_search_empty_summary", "试试更换关键词，例如“主题”“歌词”“音频”"),
                                style = MiuixTheme.textStyles.body2,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            } else {
                matchedByCategory.forEach { (category, entries) ->
                    item(key = "settings_search_group_${category.name}") {
                        Group(settingsSearchCategoryTitle(category)) {
                            entries.forEach { entry ->
                                Preference(
                                    title = entry.title,
                                    summary = formatSettingsSearchSummary(entry),
                                ) {
                                    keyboard?.hide()
                                    when (val target = entry.target) {
                                        is SettingsSearchTarget.Inline -> {
                                            highlightController?.request(entry.id)
                                            onDismissSearch()
                                        }
                                        is SettingsSearchTarget.Route -> {
                                            highlightController?.request(entry.id)
                                            open(target.route)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            return@LazyColumn
        }
        val iconStyle = value.settingsIconStyle
        val useMochiIcons = value.settingsIconFamily == SettingsIconFamily.IOS
        val dynamicColor = value.dynamicColorEnabled
        fun iconSlot(icon: ImageVector?, color: Color, mochiIcon: String? = null): (@Composable () -> Unit)? =
            if (iconStyle == SettingsIconStyle.NONE) {
                null
            } else {
                {
                    SettingsEntryIcon(
                        icon = icon,
                        mochiIcon = mochiIcon.takeIf { useMochiIcons || icon == null },
                        tint = color,
                        style = iconStyle,
                        dynamicColorEnabled = dynamicColor,
                    )
                }
            }
        val hyperBlue = Color(0xFF3480FC)
        val hyperGreen = Color(0xFF1CCC38)
        val hyperPurple = Color(0xFF7464FC)
        val hyperRed = Color(0xFFFC3430)
        val hyperYellow = Color(0xFFFCB810)
        val hyperGray = Color(0xFF8C9CAC)
        item {
            SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 26.dp, insideMargin = PaddingValues(0.dp)) {
                SettingsHighlightItem("appearance_settings") {
                    Preference(
                        title = tr("appearance", "外观"),
                        startAction = iconSlot(MiuixIcons.Symbol.Theme.toImageVector(), hyperPurple, "color-palette"),
                    ) { open("appearance_settings") }
                }
            }
        }
        item {
            SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 26.dp, insideMargin = PaddingValues(0.dp)) {
                BlurAnimatedVisibility(visible = !value.cloudDisabled, label = "cloud-settings-entry") {
                    Preference(
                        title = tr("cloud", "云端"),
                        startAction = iconSlot(MiuixIcons.Symbol.CloudFill.toImageVector(), hyperBlue, "cloud"),
                    ) { open("cloud_settings") }
                }
                Preference(
                    title = tr("local", "本地"),
                    startAction = iconSlot(MiuixIcons.Symbol.MyDevice.toImageVector(), hyperGreen, "phone-portrait"),
                ) { open("local_settings") }
                Preference(
                    title = tr("category_search_title", "搜索"),
                    startAction = iconSlot(MiuixIcons.Symbol.Search.toImageVector(), hyperYellow, "search-circle"),
                ) { open("search_settings") }
                Preference(
                    title = tr("home_sidebar", "首页侧边栏"),
                    startAction = iconSlot(MiuixIcons.Symbol.Sidebar.toImageVector(), hyperPurple, "journal"),
                ) { open("home_sidebar_settings") }
                Preference(
                    title = tr("artist_and_album", "艺术家与专辑"),
                    startAction = iconSlot(MiuixIcons.Symbol.SharedMembers.toImageVector(), hyperRed, "people-circle"),
                ) { open("artist_album_settings") }
            }
        }
        item {
            SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 26.dp, insideMargin = PaddingValues(0.dp)) {
                Preference(
                    title = tr("now_playing_page", "正在播放界面"),
                    startAction = iconSlot(MiuixIcons.Symbol.WeatherForecastPlay.toImageVector(), hyperPurple, "play-circle"),
                ) { open("now_playing_settings") }
                Preference(
                    title = tr("lyrics", "歌词"),
                    startAction = iconSlot(MiuixIcons.Symbol.PptNotes.toImageVector(), hyperBlue, "text"),
                ) { open("lyrics_settings") }
                Preference(
                    title = tr("audio_settings", "音频"),
                    startAction = iconSlot(MiuixIcons.Symbol.Audio.toImageVector(), hyperRed, "musical-notes"),
                ) { open("audio_settings") }
                Preference(
                    title = tr("audio_effects", "音效"),
                    startAction = iconSlot(MiuixIcons.Symbol.SoundWave.toImageVector(), hyperGreen, "volume-medium"),
                ) { open("audio_effects") }
            }
        }
        item {
            SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 26.dp, insideMargin = PaddingValues(0.dp)) {
                Preference(
                    title = tr("desktop_widgets", "桌面小部件"),
                    startAction = iconSlot(MiuixIcons.Symbol.Widget.toImageVector(), hyperBlue, "copy"),
                ) { open("desktop_widget_settings") }
                Preference(
                    title = tr("cutout_ring", "挖孔光环"),
                    startAction = iconSlot(MiuixIcons.Symbol.Camera1.toImageVector(), hyperYellow, "disc"),
                ) { open("cutout_ring") }
                Preference(
                    title = tr("aura_workshop", "Aura 工坊"),
                    startAction = iconSlot(null, hyperPurple, "extension-puzzle"),
                ) { open("aura_workshop") }
                if (rearScreenSupported) {
                    Preference(
                        title = tr("rear_screen", "背屏"),
                        startAction = iconSlot(MiuixIcons.Symbol.RearScreen.toImageVector(), hyperGreen),
                    ) { open("rear_screen") }
                }
            }
        }
        item {
            SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 26.dp, insideMargin = PaddingValues(0.dp)) {
                Preference(
                    title = tr("other", "其他"),
                    startAction = iconSlot(null, hyperGray, "ellipsis-horizontal-circle"),
                ) { open("other_settings") }
                Preference(
                    title = tr("software_update", "软件更新"),
                    startAction = iconSlot(MiuixIcons.Symbol.Update.toImageVector(), hyperBlue, "arrow-up-circle"),
                ) { open("software_update") }
                Preference(
                    title = tr("about", "关于"),
                    startAction = iconSlot(MiuixIcons.Symbol.Info.toImageVector(), hyperGray, "information-circle"),
                ) { open("about") }
                Preference(
                    title = tr("donate", "捐赠"),
                    startAction = iconSlot(MiuixIcons.Symbol.Financial.toImageVector(), hyperYellow, "wallet"),
                ) { open("donate") }
            }
        }
    }
}

@Composable
private fun SettingsEntryIcon(
    icon: ImageVector?,
    mochiIcon: String?,
    tint: Color,
    style: SettingsIconStyle,
    dynamicColorEnabled: Boolean,
) {
    val scheme = MiuixTheme.colorScheme
    val dark = scheme.surface.luminance() < 0.5f
    val accent = if (dynamicColorEnabled) scheme.primary else tint
    val glyphOnFilled = if (dynamicColorEnabled && accent.luminance() > 0.62f) scheme.onPrimary else Color.White

    @Composable
    fun Glyph(size: Dp, color: Color) {
        if (mochiIcon != null) {
            MochiIonicon(mochiIcon, style = MochiIconStyle.Filled, tint = color, size = size)
        } else if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(size), tint = color)
        }
    }

    @Composable
    fun FilledBadge(shape: Shape) {
        Box(
            modifier = Modifier
                .padding(end = 4.dp)
                .size(29.dp)
                .clip(shape)
                .background(accent),
            contentAlignment = Alignment.Center,
        ) {
            Glyph(18.dp, glyphOnFilled)
        }
    }

    when (style) {
        SettingsIconStyle.NONE -> Unit
        SettingsIconStyle.ELEMENT -> {
            Box(
                modifier = Modifier
                    .padding(end = 4.dp)
                    .size(28.dp),
                contentAlignment = Alignment.Center,
            ) {
                Glyph(22.dp, accent)
            }
        }
        SettingsIconStyle.ROUNDED -> FilledBadge(RoundedCornerShape(9.dp))
        SettingsIconStyle.CIRCLE -> FilledBadge(CircleShape)
        SettingsIconStyle.HOLLOW -> {
            val badgeShape = RoundedCornerShape(9.dp)
            Box(
                modifier = Modifier
                    .padding(end = 4.dp)
                    .size(29.dp)
                    .clip(badgeShape)
                    .background(accent.copy(alpha = if (dark) 0.16f else 0.10f))
                    .border(width = 1.dp, color = accent.copy(alpha = 0.55f), shape = badgeShape),
                contentAlignment = Alignment.Center,
            ) {
                Glyph(18.dp, accent)
            }
        }
    }
}

@Composable
internal fun InlineSettingControl(key: InlineSettingKey, model: AuraViewModel) {
    val value = model.settings.value
    val highlightId = when (key) {
        InlineSettingKey.SETTINGS_ICON_FAMILY -> "settings_icon_family"
        InlineSettingKey.SETTINGS_ICON_STYLE -> "settings_icon_style"
        InlineSettingKey.NAVIGATION_STYLE -> "navigation_style"
        InlineSettingKey.NAV_VERTICAL_OFFSET -> "nav_vertical_offset"
        InlineSettingKey.NAVIGATION_LABELS -> "navigation_labels"
        InlineSettingKey.PREDICTIVE_BACK -> "predictive_back"
        InlineSettingKey.BACK_MAXIMUM -> "back_maximum"
        InlineSettingKey.ADAPT_IRREGULAR_COVERS -> "adapt_irregular_covers"
        InlineSettingKey.BOTTOM_NAVIGATION_CONTENT -> "bottom_navigation_content"
        InlineSettingKey.DISABLE_CLOUD -> "disable_cloud"
        InlineSettingKey.SELECT_LANGUAGE -> "select_language"
    }
    SettingsHighlightItem(highlightId) {
        when (key) {
            InlineSettingKey.SETTINGS_ICON_FAMILY -> {
                GlassDropdownPreference(
                    tr("settings_icon_family", "设置首页图标风格"),
                    listOf(tr("settings_icon_family_hyper_os", "HyperOS"), tr("settings_icon_family_ios", "iOS")),
                    value.settingsIconFamily.ordinal,
                    backdrop = LocalToolbarBackdrop.current,
                ) { index -> model.updateSettings { it.copy(settingsIconFamily = SettingsIconFamily.entries[index]) } }
            }
            InlineSettingKey.SETTINGS_ICON_STYLE -> {
                GlassDropdownPreference(
                    tr("settings_icon_style", "设置首页图标样式"),
                    listOf(
                        tr("settings_icon_style_none", "不显示"),
                        tr("settings_icon_style_element", "元素"),
                        tr("settings_icon_style_rounded", "圆角"),
                        tr("settings_icon_style_circle", "圆形"),
                        tr("settings_icon_style_hollow", "镂空"),
                    ),
                    value.settingsIconStyle.ordinal,
                    backdrop = LocalToolbarBackdrop.current,
                ) { index -> model.updateSettings { it.copy(settingsIconStyle = SettingsIconStyle.entries[index]) } }
            }
            InlineSettingKey.NAVIGATION_STYLE -> {
                val navOptions = listOf(
                    NavigationStyle.HYPER_OS_FLOATING to tr("nav_hyper", "HyperOS 悬浮导航栏"),
                    NavigationStyle.SOFT_GLASS to tr("nav_soft_glass", "柔光玻璃导航栏"),
                    NavigationStyle.HYPER_OS to tr("nav_hyper_glass", "HyperOS 底部导航栏"),
                    NavigationStyle.HARMONY_OS_FLOATING to tr("nav_harmony", "HarmonyOS 悬浮导航栏"),
                    NavigationStyle.LIQUID_GLASS to tr("nav_liquid", "液态玻璃导航栏"),
                    NavigationStyle.MATERIAL to tr("nav_material", "Material 导航栏"),
                    NavigationStyle.ONE to tr("nav_one", "One UI 导航栏"),
                )
                val navigation = NavigationStyle.fromPreference(value.navigation)
                GlassDropdownPreference(
                    tr("navigation_style", "底部导航栏样式"),
                    navOptions.map { it.second },
                    navOptions.indexOfFirst { it.first == navigation },
                    backdrop = LocalToolbarBackdrop.current,
                ) { index ->
                    model.updateSettings { it.copy(navigation = navOptions[index].first.preferenceValue) }
                }
            }
            InlineSettingKey.NAV_VERTICAL_OFFSET -> {
                SliderPreference(
                    tr("nav_vertical_offset", "底部导航栏垂直偏移"),
                    value.navigationOffsetDp.toFloat(),
                    NAVIGATION_OFFSET_DP_RANGE.first.toFloat()..NAVIGATION_OFFSET_DP_RANGE.last.toFloat(),
                    "${value.navigationOffsetDp} dp",
                    steps = NAVIGATION_OFFSET_DP_RANGE.last - NAVIGATION_OFFSET_DP_RANGE.first - 1,
                    defaultValue = 0f,
                    centerValue = 0f,
                ) { offset ->
                    model.updateSettings { it.copy(navigationOffsetDp = offset.roundToInt()) }
                }
            }
            InlineSettingKey.NAVIGATION_LABELS -> {
                GlassDropdownPreference(
                    tr("navigation_labels", "底部导航栏标签显示方式"),
                    listOf(tr("icons_and_text", "图标和文本"), tr("icons_only", "仅图标"), tr("text_only", "仅文本")),
                    listOf("icon_and_text", "icon_only", "text_only").indexOf(value.labels).coerceAtLeast(0),
                    backdrop = LocalToolbarBackdrop.current,
                ) { index ->
                    model.updateSettings { it.copy(labels = listOf("icon_and_text", "icon_only", "text_only")[index]) }
                }
            }
            InlineSettingKey.PREDICTIVE_BACK -> {
                SwitchPreference(
                    tr("predictive_back", "预测性返回动画"),
                    checked = value.predictive,
                    onCheckedChange = { checked -> model.updateSettings { it.copy(predictive = checked) } },
                )
            }
            InlineSettingKey.BACK_MAXIMUM -> {
                SliderPreference(
                    tr("back_maximum", "预测性返回动画最大进度"),
                    value.maxBackProgress,
                    .1f..1f,
                    "${(value.maxBackProgress * 100).roundToInt()}%",
                    value.predictive,
                    steps = 89,
                    defaultValue = .9f,
                ) { progress -> model.updateSettings { it.copy(maxBackProgress = progress) } }
            }
            InlineSettingKey.ADAPT_IRREGULAR_COVERS -> {
                SwitchPreference(
                    title = tr("adapt_irregular_covers", "适配不规则封面"),
                    summary = tr("adapt_irregular_covers_summary", "非 1:1 比例的封面将按原图比例自适应容器尺寸，不再强制裁剪为正方形"),
                    checked = value.adaptIrregularCovers,
                    onCheckedChange = { checked -> model.updateSettings { it.copy(adaptIrregularCovers = checked) } },
                )
            }
            InlineSettingKey.BOTTOM_NAVIGATION_CONTENT -> {
                val tabs = BottomNavigationTab.entries
                val tabLabels = tabs.map { bottomNavigationTabLabel(it) }
                val selectedTabs = tabs.filter { it in value.bottomNavigationTabs }
                GlassMultiSelectDropdownPreference(
                    title = tr("bottom_navigation_content", "底部导航栏内容"),
                    items = tabLabels,
                    selectedIndices = selectedTabs.mapTo(mutableSetOf()) { it.ordinal },
                    summaryText = selectedTabs.joinToString(" / ") { tabLabels[it.ordinal] },
                    backdrop = LocalToolbarBackdrop.current,
                    requireSelection = true,
                ) { index ->
                    val tab = tabs[index]
                    val current = model.settings.value.bottomNavigationTabs
                    val next = if (tab in current) current - tab else current + tab
                    if (next.isNotEmpty()) model.updateSettings { it.copy(bottomNavigationTabs = next) }
                }
            }
            InlineSettingKey.DISABLE_CLOUD -> {
                SwitchPreference(
                    tr("disable_cloud", "关闭所有云端功能"),
                    tr("disable_cloud_summary", "开启后隐藏并关闭网易云音乐、QQ音乐等所有云端功能，成为纯本地播放器"),
                    checked = value.cloudDisabled,
                    onCheckedChange = { checked -> model.updateSettings { it.copy(cloudDisabled = checked) } },
                )
            }
            InlineSettingKey.SELECT_LANGUAGE -> AppLanguagePreference(model)
        }
    }
}

@Composable
internal fun AppLanguagePreference(model: AuraViewModel) {
    val currentLanguage = model.settings.value.language
    val workshopStore = model.app.workshop
    val workshopState by workshopStore.state.collectAsState()
    val enabledLanguagePlugins = remember(workshopState.installed) {
        workshopState.installed.filter { it.enabled && it.manifest.category == WorkshopCategory.LANGUAGE }
    }
    val selectedPluginId = workshopState.selectedLanguagePluginId
    val builtInLanguages = listOf(
        "zh" to tr("chinese", "简体中文"),
        "en" to tr("english", "English"),
        "ja" to tr("japanese", "日本語"),
    )
    val items = buildList {
        builtInLanguages.forEach { add(it.second) }
        enabledLanguagePlugins.forEach { plugin ->
            add(stripParentheticalSuffix(plugin.manifest.localizedName(I18n.language)))
        }
    }
    val selectedIndex = if (selectedPluginId != null) {
        val pluginIndex = enabledLanguagePlugins.indexOfFirst { it.manifest.id == selectedPluginId }
        if (pluginIndex >= 0) builtInLanguages.size + pluginIndex else {
            builtInLanguages.indexOfFirst { it.first == currentLanguage }.coerceAtLeast(0)
        }
    } else {
        builtInLanguages.indexOfFirst { it.first == currentLanguage }.coerceAtLeast(0)
    }
    GlassDropdownPreference(
        title = tr("select_language", "语言"),
        items = items,
        selectedIndex = selectedIndex,
        backdrop = LocalToolbarBackdrop.current,
    ) { index ->
        if (index < builtInLanguages.size) {
            val language = builtInLanguages[index].first
            workshopStore.selectLanguagePlugin(null)
            model.updateSettings { it.copy(language = language) }
            I18n.language = model.settings.value.language
        } else {
            val plugin = enabledLanguagePlugins.getOrNull(index - builtInLanguages.size) ?: return@GlassDropdownPreference
            workshopStore.selectLanguagePlugin(plugin.manifest.id)
        }
    }
}

@Composable
internal fun BlacklistSheet(model: AuraViewModel, close: () -> Unit) {
    var folders by remember { mutableStateOf(model.settings.value.blacklist) }
    var confirmClear by remember { mutableStateOf(false) }
    var folderError by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val id = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrDefault("")
        val path = id.substringAfter(':', "")
        val volume = id.substringBefore(':').let { if (it == "primary") "external_primary" else it.lowercase() }
        folderError = path.isBlank() || uri.authority != "com.android.externalstorage.documents"
        if (!folderError) {
            folders = folders + ("$volume:" + LibraryFilter.normalize(path))
        }
    }

    AuraInputSheet(
        show = true,
        title = tr("blacklist", "黑名单"),
        summary = tr("blacklist_summary", "媒体库中将会隐藏黑名单文件夹中的内容"),
        onDismissRequest = close,
        onConfirm = {
            model.updateSettings { it.copy(blacklist = folders) }
            close()
        },
        confirmLabel = tr("save", "保存"),
        dismissEnabled = !confirmClear,
        confirmEnabled = !confirmClear,
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MochiButton(
                onClick = { picker.launch(null) },
                modifier = Modifier.weight(1f),
                style = MochiButtonStyle.Tonal,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
            ) { MochiText(tr("add", "添加")) }
            MochiButton(
                onClick = { confirmClear = true },
                modifier = Modifier.weight(1f),
                enabled = folders.isNotEmpty(),
                style = MochiButtonStyle.Tonal,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
            ) { MochiText(tr("clear", "清空")) }
        }
        if (folderError) {
            MochiText(
                tr("unsupported_folder", "请选择手机或存储卡中的音乐文件夹"),
                color = MochiTheme.colorScheme.error,
                style = MochiTheme.textStyles.bodyMedium,
            )
        }
        if (folders.isEmpty()) {
            MochiText(
                tr("blacklist_empty", "尚未添加文件夹"),
                color = MochiTheme.colorScheme.onSurfaceVariant,
                style = MochiTheme.textStyles.bodyMedium,
            )
        } else {
            AuraSheetListCard {
                for (folder in folders.sorted()) key(folder) {
                    val volume = folder.substringBefore(':', "")
                    val storage = if (volume == "external_primary") tr("internal_storage", "内部存储") else tr("storage_card", "存储卡")
                    MochiSheetListRow(
                        title = folder.substringAfter(':', folder),
                        subtitle = storage,
                        trailing = {
                            MochiButton(
                                onClick = { folders = folders - folder },
                                style = MochiButtonStyle.Text,
                                minHeight = 40.dp,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            ) { MochiText(tr("remove", "移除")) }
                        },
                    )
                }
            }
        }
        AuraConfirmationDialog(
            show = confirmClear,
            title = tr("clear_blacklist", "清空黑名单？"),
            summary = tr("clear_blacklist_summary", "保存后，这些文件夹中的音乐将重新出现在媒体库"),
            confirmLabel = tr("clear", "清空"),
            onDismissRequest = { confirmClear = false },
            destructive = true,
        ) {
            folders = emptySet()
        }
    }
}

@Composable
fun ThemePage(model: AuraViewModel, padding: PaddingValues) {
    val value = model.settings.value
    DisposableEffect(Unit) { onDispose { model.settings.previewColor = null } }
    val colorIds = listOf("system", "cover") + colorPresets.map { it.first } + "custom"
    val colorNames = listOf(tr("follow_system", "跟随系统"), tr("follow_cover", "跟随封面")) + colorPresets.map { tr("color_${it.first}", it.second) } + tr("custom", "自定义")
    val listState = rememberLazyListState()
    HandleSettingsHighlightScroll(listState) { targetId ->
        when (targetId) {
            "theme_interface_style", "disable_advanced_material" -> 0
            "color_extraction_mode" -> 1
            else -> null
        }
    }
    LazyColumn(pageContentModifier(), state = listState, contentPadding = padding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Group(tr("theme", "主题")) {
                val styleOptions = listOf(tr("style_hyper", "Hyper"), tr("style_material", "Material"), tr("style_one", "One"))
                val styleValues = listOf("hyper", "material", "one")
                SettingsHighlightItem("theme_interface_style") {
                    GlassDropdownPreference(tr("interface_style", "界面风格"), styleOptions,
                        styleValues.indexOf(value.uiStyle).coerceAtLeast(0), backdrop = LocalToolbarBackdrop.current) { index ->
                        model.updateSettings { it.copy(uiStyle = styleValues[index]) }
                    }
                }
                SettingsHighlightItem("disable_advanced_material") {
                    SwitchPreference(
                        tr("disable_advanced_material", "关闭高级材质"),
                        tr("disable_advanced_material_summary", "开启后，玻璃、流光等高级材质（包括关于界面）自动回退为纯色"),
                        value.disableAdvancedMaterial,
                    ) { checked -> model.updateSettings { it.copy(disableAdvancedMaterial = checked) } }
                }
            }
        }
        item {
            Group(tr("colors", "颜色")) {
                val extractionModes = listOf(
                    btm.m.auraplayer.data.ColorExtractionMode.OFF,
                    btm.m.auraplayer.data.ColorExtractionMode.OKLAB,
                    btm.m.auraplayer.data.ColorExtractionMode.MONET,
                )
                val extractionLabels = listOf(
                    tr("color_extraction_off", "关闭"),
                    tr("color_extraction_oklab", "Oklab 颜色"),
                    tr("color_extraction_monet", "Monet 颜色"),
                )
                SettingsHighlightItem("color_extraction_mode") {
                    GlassDropdownPreference(
                        tr("color_extraction_mode", "取色模式"),
                        extractionLabels,
                        extractionModes.indexOf(value.colorExtractionMode).coerceAtLeast(0),
                        backdrop = LocalToolbarBackdrop.current,
                    ) { index ->
                        val nextMode = extractionModes[index]
                        if (nextMode == btm.m.auraplayer.data.ColorExtractionMode.OFF) {
                            model.settings.previewColor = null
                        }
                        model.updateSettings { it.copy(colorExtractionMode = nextMode) }
                    }
                }
                AnimatedVisibility(value.dynamicColorEnabled,
                    enter = fadeIn(tween(180)) + scaleIn(tween(180), initialScale = .96f),
                    exit = fadeOut(tween(140)) + scaleOut(tween(140), targetScale = .96f)) {
                    Column {
                        GlassDropdownPreference(tr("color_theme", "颜色主题"), colorNames, colorIds.indexOf(value.color).coerceAtLeast(0), backdrop = LocalToolbarBackdrop.current) { index ->
                            model.settings.previewColor = null
                            model.updateSettings { it.copy(color = colorIds[index]) }
                        }
                        GlassDropdownPreference(tr("palette", "调色盘"), listOf(tr("palette_tonal", "柔和彩调"), tr("palette_neutral", "中性"), tr("palette_vibrant", "鲜艳"),
                            tr("palette_expressive", "丰富表现"), tr("palette_rainbow", "彩虹"), tr("palette_fruit", "水果沙拉"), tr("palette_mono", "单色"), tr("palette_fidelity", "保真"), tr("palette_content", "内容")),
                            value.palette.coerceIn(0, 8), backdrop = LocalToolbarBackdrop.current) { index -> model.updateSettings { it.copy(palette = index) } }
                        AnimatedVisibility(value.colorExtractionMode == btm.m.auraplayer.data.ColorExtractionMode.MONET,
                            enter = fadeIn(tween(180)) + scaleIn(tween(180), initialScale = .96f),
                            exit = fadeOut(tween(140)) + scaleOut(tween(140), targetScale = .96f)) {
                            GlassDropdownPreference(tr("color_spec", "色彩规范"), listOf(tr("spec_2021", "经典（2021）"), tr("spec_2025", "丰富表现（2025）")),
                                value.colorSpec.coerceIn(0, 1), backdrop = LocalToolbarBackdrop.current) { index -> model.updateSettings { it.copy(colorSpec = index) } }
                        }
                        AnimatedVisibility(value.color == "custom",
                            enter = fadeIn(tween(180)) + scaleIn(tween(180), initialScale = .96f),
                            exit = fadeOut(tween(140)) + scaleOut(tween(140), targetScale = .96f)) {
                            ThemeSeedColorPreference(tr("choose_color", "选择颜色"), model.settings.previewColor ?: value.customColor,
                                onPreviewColor = { model.settings.previewColor = it },
                                onDismissPreview = { model.settings.previewColor = null },
                                onColorChange = { color -> model.updateSettings { it.copy(customColor = color, color = "custom") } })
                        }
                    }
                }
            }
        }
        if (value.colorExtractionMode == btm.m.auraplayer.data.ColorExtractionMode.MONET && value.colorSpec == 1) item {
            SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 26.dp, insideMargin = PaddingValues(16.dp)) {
                Text(tr("spec_summary", "2025 规范适用于柔和彩调、中性、鲜艳和丰富表现，其余调色盘使用 2021 规范。"), style = MiuixTheme.textStyles.body2)
            }
        }
    }

}

private class NeteaseCloudSectionState(
    endpointState: MutableState<String>,
    countryState: MutableState<String>,
    phoneState: MutableState<String>,
    captchaState: MutableState<String>,
    advancedState: MutableState<Boolean>,
    val launchOfficialLogin: () -> Unit,
) {
    var endpoint by endpointState
    var country by countryState
    var phone by phoneState
    var captcha by captchaState
    var advanced by advancedState
}

@Composable
private fun rememberNeteaseCloudSectionState(model: AuraViewModel): NeteaseCloudSectionState {
    val context = LocalContext.current
    val endpoint = rememberSaveable { mutableStateOf(model.app.endpoint) }
    val country = rememberSaveable { mutableStateOf("86") }
    val phone = rememberSaveable { mutableStateOf("") }
    // Verification codes are transient and never persisted.
    val captcha = remember { mutableStateOf("") }
    val advanced = rememberSaveable { mutableStateOf(false) }
    val officialLoginLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            val cookie = result.data?.getStringExtra(OfficialLoginActivity.EXTRA_COOKIE).orEmpty()
            if (cookie.isNotBlank()) model.completeOfficialLogin(cookie)
        }
    }
    return remember(model, context, officialLoginLauncher) {
        NeteaseCloudSectionState(
            endpointState = endpoint,
            countryState = country,
            phoneState = phone,
            captchaState = captcha,
            advancedState = advanced,
            launchOfficialLogin = {
                if (model.app.endpoint.isNotBlank()) model.useOfficialService()
                officialLoginLauncher.launch(OfficialLoginActivity.createIntent(context, clearCookies = false))
            },
        )
    }
}

private class QqCloudSectionState(
    endpointState: MutableState<String>,
    uinState: MutableState<String>,
    cookieState: MutableState<String>,
    advancedState: MutableState<Boolean>,
    val launchOfficialLogin: (clearCookies: Boolean) -> Unit,
) {
    var endpoint by endpointState
    var uin by uinState
    var cookie by cookieState
    var advanced by advancedState
}

@Composable
private fun rememberQqCloudSectionState(model: AuraViewModel): QqCloudSectionState {
    val context = LocalContext.current
    val endpoint = rememberSaveable { mutableStateOf(model.app.qqEndpoint) }
    val uin = rememberSaveable { mutableStateOf(model.app.qqUin) }
    val cookie = remember { mutableStateOf(model.app.qqCookie) }
    val advanced = rememberSaveable { mutableStateOf(model.app.qqEndpoint.isNotBlank()) }
    val qqAccount = model.qqAccount
    LaunchedEffect(qqAccount, model.app.qqCookie, model.app.qqUin) {
        cookie.value = model.app.qqCookie
        uin.value = model.app.qqUin
    }
    val officialLoginLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            val sessionCookie = result.data?.getStringExtra(OfficialLoginActivity.EXTRA_COOKIE).orEmpty()
            if (sessionCookie.isNotBlank()) {
                cookie.value = sessionCookie
                model.completeQqOfficialLogin(sessionCookie)
            }
        }
    }
    return remember(model, context, officialLoginLauncher) {
        QqCloudSectionState(
            endpointState = endpoint,
            uinState = uin,
            cookieState = cookie,
            advancedState = advanced,
            launchOfficialLogin = { clearCookies ->
                if (!clearCookies && model.app.qqEndpoint.isNotBlank()) {
                    model.useQqOfficialService()
                    endpoint.value = ""
                }
                officialLoginLauncher.launch(OfficialLoginActivity.createIntent(context, clearCookies = clearCookies, provider = "qq"))
            },
        )
    }
}

/** 云端设置二级页面，按「通用 / 网易云音乐 / QQ音乐」分页承载全部云端相关配置。 */
@Composable
fun CloudSettingsPage(
    model: AuraViewModel,
    padding: PaddingValues,
    selectedTab: Int,
    open: (String) -> Unit,
) {
    val context = LocalContext.current
    val neteaseState = rememberNeteaseCloudSectionState(model)
    val qqState = rememberQqCloudSectionState(model)
    val workshopStore = model.app.workshop
    val workshopState by workshopStore.state.collectAsState()
    val lang = I18n.language
    val enabledWorkshopSources = remember(workshopState.installed) {
        workshopState.installed.filter {
            it.enabled && it.manifest.category == btm.m.auraplayer.data.WorkshopCategory.SOURCE && it.manifest.sourcePayload != null
        }
    }
    var activeSourceSheet by remember { mutableStateOf<btm.m.auraplayer.data.InstalledWorkshopPlugin?>(null) }
    val kugouLogins = rememberKugouLoginLaunchers(model)
    val kugouPaste = rememberKugouPasteLoginState()
    val kugouSms = rememberKugouSmsLoginState()

    LazyColumn(pageContentModifier(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (selectedTab) {
            0 -> cloudGeneralItems(model, open)
            1 -> neteaseCloudItems(model, context, neteaseState, open, includeCachePreference = false)
            2 -> qqCloudItems(model, context, qqState, open)
            3 -> kugouCloudItems(
                model = model,
                logins = kugouLogins,
                onOpenBrowser = {
                    runCatching {
                        context.startActivity(
                            android.content.Intent(
                                android.content.Intent.ACTION_VIEW,
                                android.net.Uri.parse("https://www.kugou.com/"),
                            ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                },
                onPasteCookie = kugouPaste::open,
                onSmsLogin = kugouSms::open,
            )
            else -> {
                val plugin = enabledWorkshopSources.getOrNull(selectedTab - 4)
                if (plugin != null) {
                    val src = plugin.manifest.sourcePayload
                    val isQishui = src?.protocol == btm.m.auraplayer.data.WorkshopSourceProtocol.QISHUI_BUILTIN
                    val creds = workshopStore.getSourceCredentials(plugin.manifest.id)
                    val loggedIn = creds.cookie.isNotBlank()
                    val modeSummary = when {
                        creds.baseUrl.isNotBlank() -> creds.baseUrl
                        src?.supportsBuiltinApi == true && loggedIn ->
                            tr("workshop_qishui_logged_in_sub", "已直连官方接口（账号：%s）").format(creds.accountName.ifBlank { "汽水音乐用户" })
                        src?.supportsBuiltinApi == true -> tr("workshop_qishui_direct_sub", "默认直连官方接口，无需配置服务器地址")
                        else -> tr("workshop_source_not_configured", "尚未配置服务器地址")
                    }
                    if (isQishui) {
                        item(key = "workshop_cloud_account_${plugin.manifest.id}") {
                            Group(tr("account", "账号")) {
                                Preference(
                                    title = if (loggedIn) {
                                        creds.accountName.ifBlank { tr("workshop_qishui_user", "汽水音乐用户") }
                                    } else {
                                        tr("qishui_official_login", "汽水音乐官方登录")
                                    },
                                    summary = if (loggedIn) {
                                        if (creds.accountId.isNotBlank()) "UID ${creds.accountId}" else tr("workshop_qishui_logged_in", "已登录")
                                    } else {
                                        tr("workshop_web_login_sub", "支持手机号验证码、抖音授权与扫码，登录成功自动同步")
                                    },
                                ) { activeSourceSheet = plugin }
                            }
                        }
                    }
                    item(key = "workshop_cloud_src_main_${plugin.manifest.id}") {
                        val workshopTargetKey = "workshop:${plugin.manifest.id}"
                        val settingsVal = model.settings.value
                        Group(plugin.manifest.localizedName(lang)) {
                            SwitchPreference(
                                title = tr("workshop_enable_plugin", "启用插件"),
                                summary = plugin.manifest.localizedSummary(lang),
                                checked = plugin.enabled,
                                onCheckedChange = { workshopStore.setPluginEnabled(plugin.manifest.id, it) },
                            )
                            SwitchPreference(
                                title = tr("home_content", "首页内容"),
                                summary = if (settingsVal.homeContent == workshopTargetKey) {
                                    tr("workshop_set_as_home_on", "当前已接管首页（包含横幅、排序、日推、单曲、歌单与榜单）")
                                } else {
                                    tr("workshop_set_as_home_off", "开启后将首页内容切换为此音源")
                                },
                                checked = settingsVal.homeContent == workshopTargetKey,
                                onCheckedChange = { checked ->
                                    model.updateSettings {
                                        it.copy(homeContent = if (checked) workshopTargetKey else "local")
                                    }
                                },
                            )
                            SwitchPreference(
                                title = tr("cloud_source", "云端内容显示"),
                                summary = if (settingsVal.cloudSource == workshopTargetKey) {
                                    tr("workshop_set_as_cloud_on", "当前云端页仅显示此音源")
                                } else {
                                    tr("workshop_set_as_cloud_off", "开启后将云端页面切换为此音源")
                                },
                                checked = settingsVal.cloudSource == workshopTargetKey,
                                onCheckedChange = { checked ->
                                    model.updateSettings {
                                        it.copy(cloudSource = if (checked) workshopTargetKey else "all")
                                    }
                                },
                            )
                            Preference(
                                title = tr("workshop_configure_and_browse_source", "配置与浏览音源"),
                                summary = modeSummary,
                            ) { activeSourceSheet = plugin }
                        }
                    }
                    item(key = "workshop_cloud_banner_${plugin.manifest.id}") {
                        Group(tr("home_banner_settings", "首页横幅")) {
                            HomeBannerSettings(model, HomeBannerTarget.NETEASE)
                        }
                    }
                    item(key = "workshop_cloud_home_order_${plugin.manifest.id}") {
                        SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 26.dp, insideMargin = PaddingValues(0.dp)) {
                            Preference(tr("home_section_order", "首页排序")) { open("home_order:netease") }
                        }
                    }
                    item(key = "workshop_cloud_plugin_info_${plugin.manifest.id}") {
                        SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 26.dp, insideMargin = PaddingValues(0.dp)) {
                            Preference(
                                title = tr("aura_workshop", "Aura 工坊"),
                                summary = "v${plugin.manifest.version} · ${plugin.manifest.author}",
                            ) { open("aura_workshop") }
                        }
                    }
                }
            }
        }
    }

    AuraMochiSheet(
        show = activeSourceSheet != null,
        onDismissRequest = { activeSourceSheet = null },
        initiallyExpanded = true,
    ) {
        activeSourceSheet?.let { plugin ->
            WorkshopSourceExplorerSheetContent(
                plugin = plugin,
                lang = lang,
                initialCreds = workshopStore.getSourceCredentials(plugin.manifest.id),
                onSaveCreds = { creds ->
                    workshopStore.saveSourceCredentials(plugin.manifest.id, creds)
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
                onClose = { activeSourceSheet = null },
            )
        }
    }
    KugouPasteLoginSheet(model, kugouPaste)
    KugouSmsLoginSheet(model, kugouSms)
}

private fun LazyListScope.cloudGeneralItems(model: AuraViewModel, open: (String) -> Unit) {
    item(key = "cloud_general_display") {
        val value = model.settings.value
        val wsState by model.app.workshop.state.collectAsState()
        val lang = I18n.language
        val enabledWorkshopSources = remember(wsState.installed) {
            wsState.installed.filter {
                it.enabled && it.manifest.category == btm.m.auraplayer.data.WorkshopCategory.SOURCE && it.manifest.sourcePayload != null
            }
        }
        Group(tr("cloud_general_display", "内容与显示")) {
            val cloudSources = listOf("netease", "qq", "kugou", "all") + enabledWorkshopSources.map { "workshop:${it.manifest.id}" }
            val cloudSourceLabels = listOf(
                tr("netease", "网易云音乐"),
                tr("qq_music", "QQ音乐"),
                tr("kugou_concept", "酷狗概念版"),
                tr("cloud_source_all", "全部显示"),
            ) + enabledWorkshopSources.map { it.manifest.localizedName(lang) }
            GlassDropdownPreference(
                tr("cloud_source", "云端内容显示"),
                cloudSourceLabels,
                cloudSources.indexOf(value.cloudSource).coerceAtLeast(0),
                backdrop = LocalToolbarBackdrop.current,
            ) { index ->
                model.updateSettings { it.copy(cloudSource = cloudSources[index]) }
            }
            val searchSources = listOf("netease", "qq", "kugou")
            GlassDropdownPreference(
                tr("cloud_search_source", "云端搜索内容"),
                listOf(tr("netease", "网易云音乐"), tr("qq_music", "QQ音乐"), tr("kugou_concept", "酷狗概念版")),
                searchSources.indexOf(value.cloudSearchSource).coerceAtLeast(0),
                backdrop = LocalToolbarBackdrop.current,
            ) { index ->
                model.updateSettings { it.copy(cloudSearchSource = searchSources[index]) }
            }
            val dynamicHomeSources = homeContentSources + enabledWorkshopSources.map { "workshop:${it.manifest.id}" }
            val dynamicHomeLabels = listOf(
                tr("home_content_local", "本地"),
                tr("netease", "网易云音乐"),
                tr("qq_music", "QQ音乐"),
                tr("kugou_concept", "酷狗概念版"),
            ) + enabledWorkshopSources.map { it.manifest.localizedName(lang) }
            GlassDropdownPreference(
                tr("home_content", "首页内容"),
                dynamicHomeLabels,
                dynamicHomeSources.indexOf(value.homeContent).coerceAtLeast(0),
                backdrop = LocalToolbarBackdrop.current,
            ) { index ->
                model.updateSettings { it.copy(homeContent = dynamicHomeSources[index]) }
            }
            SwitchPreference(
                title = tr("cloud_show_vip_level", "显示账号 VIP 等级"),
                summary = tr("cloud_show_vip_level_summary", "在云端页面显示黑胶 VIP / SVIP / 绿钻标识，关闭则显示 UID"),
                checked = value.cloudShowVipLevel,
                onCheckedChange = { enabled -> model.updateSettings { it.copy(cloudShowVipLevel = enabled) } },
            )
        }
    }
    item(key = "cloud_general_cache") {
        Group(tr("cache_and_traffic", "流量与缓存")) {
            val cellularOptions = listOf(
                btm.m.auraplayer.playback.StreamQuality.STANDARD,
                btm.m.auraplayer.playback.StreamQuality.HIGHER,
                btm.m.auraplayer.playback.StreamQuality.HIGH,
                btm.m.auraplayer.playback.StreamQuality.LOSSLESS,
                null,
            )
            val cellularLabels = listOf(
                tr("quality_standard", "标准"),
                tr("quality_higher", "较高"),
                tr("quality_high", "极高"),
                tr("quality_lossless", "无损"),
                tr("cellular_quality_follow", "跟随默认音质"),
            )
            GlassDropdownPreference(
                title = tr("cellular_quality", "移动网络音质"),
                items = cellularLabels,
                selectedIndex = cellularOptions.indexOf(model.cellularQuality).coerceAtLeast(0),
                backdrop = LocalToolbarBackdrop.current,
            ) { index ->
                model.changeCellularQuality(cellularOptions[index])
            }
            SwitchPreference(
                title = tr("wifi_only_motion_cover", "仅在 Wi-Fi 下加载动态封面"),
                summary = tr("wifi_only_motion_cover_summary", "避免使用移动数据时下载大体积动态封面视频"),
                checked = model.wifiOnlyMotionCover,
                onCheckedChange = model::changeWifiOnlyMotionCover,
            )
            val cacheOptions = btm.m.auraplayer.playback.PlaybackPreferences.AUDIO_CACHE_LIMIT_OPTIONS_MB
            val cacheLabels = cacheOptions.map { mb -> if (mb >= 1024) "${mb / 1024} GB" else "$mb MB" }
            GlassDropdownPreference(
                title = tr("audio_cache_limit", "音频缓存上限"),
                items = cacheLabels,
                selectedIndex = cacheOptions.indexOf(model.audioCacheMaxMb).coerceAtLeast(2),
                backdrop = LocalToolbarBackdrop.current,
            ) { index ->
                model.changeAudioCacheMaxMb(cacheOptions[index])
            }
            CloudCachePreference(model)
        }
    }
}

private fun LazyListScope.neteaseCloudItems(
    model: AuraViewModel,
    context: android.content.Context,
    state: NeteaseCloudSectionState,
    open: (String) -> Unit,
    includeCachePreference: Boolean,
) {
    val account = model.account
    if (account == null) item(key = "netease_official_login") {
        SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 26.dp, insideMargin = PaddingValues(0.dp)) {
            Preference(tr("official_login", "网易云音乐官方登录"), tr("official_login_summary", "直接登录，无需配置服务器或 API 地址")) {
                state.launchOfficialLogin()
            }
            if (model.savedAccounts.isNotEmpty()) {
                Preference(tr("switch_user", "切换账号")) { open("switch_user") }
            }
        }
    }
    item(key = "netease_account_or_phone") {
        if (account != null) Group(tr("account", "账号")) {
            Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                Artwork(account.avatar, Modifier.size(60.dp), circular = true)
                Column(Modifier.padding(start = 16.dp)) { Text(account.nickname); Text("UID ${account.userId}", style = MiuixTheme.textStyles.body2) }
            }
            Preference(tr("switch_user", "切换账号")) { open("switch_user") }
        } else if (model.app.endpoint.isNotBlank()) Group(tr("phone_login", "手机号验证码登录")) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                AuraTextField(state.country, { state.country = it.filter(Char::isDigit).take(4) }, label = tr("country_code", "国际区号"), singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), modifier = Modifier.fillMaxWidth())
                AuraTextField(state.phone, { state.phone = it.filter(Char::isDigit).take(20) }, label = tr("phone", "手机号"), singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), modifier = Modifier.fillMaxWidth())
                GlassDialogButton({ model.sendCaptcha(state.phone, state.country) }, Modifier.fillMaxWidth(),
                    enabled = model.smsRemaining == 0 && !model.cloudBusy && state.phone.length >= 5 && state.country.isNotBlank() && model.app.endpoint.isNotBlank()) {
                    Text(if (model.smsRemaining > 0) "${model.smsRemaining}s" else tr("send_captcha", "获取验证码"))
                }
                AuraTextField(state.captcha, { state.captcha = it.filter(Char::isDigit).take(8) }, label = tr("captcha", "验证码"), singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth())
                GlassDialogButton({ model.login(state.phone, state.country, state.captcha); state.captcha = "" }, Modifier.fillMaxWidth(),
                    enabled = !model.cloudBusy && state.phone.length >= 5 && state.captcha.length >= 4 && state.country.isNotBlank() && model.app.endpoint.isNotBlank(),
                    colors = ButtonDefaults.buttonColorsPrimary()) { Text(if (model.cloudBusy) tr("connecting", "正在连接…") else tr("login", "登录")) }
            }
        }
    }
    item(key = "netease_features") {
        SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 26.dp, insideMargin = PaddingValues(0.dp)) {
            val neteaseQualityOptions = listOf(
                btm.m.auraplayer.playback.StreamQuality.STANDARD,
                btm.m.auraplayer.playback.StreamQuality.HIGHER,
                btm.m.auraplayer.playback.StreamQuality.HIGH,
                btm.m.auraplayer.playback.StreamQuality.LOSSLESS,
                btm.m.auraplayer.playback.StreamQuality.SPATIAL,
                btm.m.auraplayer.playback.StreamQuality.SURROUND,
                btm.m.auraplayer.playback.StreamQuality.VIVID,
                btm.m.auraplayer.playback.StreamQuality.MASTER,
            )
            val neteaseQualityLabels = listOf(
                tr("quality_standard", "标准"),
                tr("quality_higher", "较高"),
                tr("quality_high", "极高"),
                tr("quality_lossless", "无损"),
                tr("quality_spatial", "高清臻音"),
                tr("quality_surround", "沉浸环绕声"),
                tr("quality_vivid", "臻音全景声"),
                tr("quality_master", "超清母带"),
            )
            GlassDropdownPreference(
                title = tr("default_playback_quality", "默认播放音质"),
                items = neteaseQualityLabels,
                selectedIndex = neteaseQualityOptions.indexOf(model.neteaseQuality).coerceAtLeast(0),
                backdrop = LocalToolbarBackdrop.current,
            ) { index ->
                model.changeNeteaseQuality(neteaseQualityOptions[index])
            }
            Preference(tr("downloaded_music", "已下载的音乐"), onClick = { open("downloads") })
            if (includeCachePreference) CloudCachePreference(model)
            SwitchPreference(tr("heartbeat_mode", "心动模式"), checked = model.settings.value.heartbeatEnabled,
                onCheckedChange = { enabled -> model.updateSettings { it.copy(heartbeatEnabled = enabled) } })
            SwitchPreference(
                title = tr("netease_scrobble", "同步听歌数据至网易云音乐"),
                summary = tr("netease_scrobble_summary", "播放网易云歌曲时自动上报官方听歌记录，计入最近播放、听歌排行与年度报告"),
                checked = model.settings.value.neteaseScrobbleEnabled,
                onCheckedChange = { enabled -> model.updateSettings { it.copy(neteaseScrobbleEnabled = enabled) } },
            )
            SwitchPreference(
                title = tr("show_vip_badge", "显示 VIP 歌曲标识"),
                checked = model.settings.value.neteaseShowVipBadge,
                onCheckedChange = { enabled -> model.updateSettings { it.copy(neteaseShowVipBadge = enabled) } },
            )
            SwitchPreference(
                title = tr("netease_show_cloud_upload", "本地歌曲显示上传到音乐云盘选项"),
                checked = model.showLocalCloudUpload,
                enabled = model.cloudEnabled,
                onCheckedChange = { enabled -> model.updateSettings { it.copy(neteaseShowCloudUpload = enabled) } },
            )
        }
    }
    item(key = "netease_banner") {
        Group(tr("home_banner_settings", "首页横幅")) {
            HomeBannerSettings(model, HomeBannerTarget.NETEASE)
        }
    }
    item(key = "netease_home_order") {
        SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 26.dp, insideMargin = PaddingValues(0.dp)) {
            Preference(tr("home_section_order", "首页排序")) { open("home_order:netease") }
        }
    }
    item(key = "netease_advanced_toggle") {
        SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 26.dp, insideMargin = PaddingValues(0.dp)) {
            Preference(tr("advanced_connection", "高级连接设置"), tr("advanced_connection_summary", "可选：使用自建 API 服务")) { state.advanced = !state.advanced }
        }
    }
    if (state.advanced) item(key = "netease_connection") {
        Group(tr("connection", "连接")) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (model.app.endpoint.isNotBlank()) Preference(tr("use_official", "使用网易云官方连接")) {
                    model.useOfficialService(); state.endpoint = ""; state.advanced = false
                }
                AuraTextField(state.endpoint, { state.endpoint = it }, label = tr("api_address", "网易云 API 服务地址"), singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth())
                GlassDialogButton({ model.configureApi(state.endpoint) }, Modifier.fillMaxWidth(), enabled = state.endpoint.isNotBlank() && !model.cloudBusy) { Text(tr("save_address", "保存服务地址")) }
                Preference(tr("api_project", "查看 API 开源项目与部署说明")) { openUrl(context, "https://github.com/NeteaseCloudMusicApiEnhanced/api-enhanced") }
            }
        }
    }
    if (model.loginMessage.isNotBlank()) item(key = "netease_message") {
        Text(model.loginMessage, color = MiuixTheme.colorScheme.primary, modifier = Modifier.padding(16.dp))
    }
}

private fun LazyListScope.qqCloudItems(
    model: AuraViewModel,
    context: android.content.Context,
    state: QqCloudSectionState,
    open: (String) -> Unit,
) {
    val qqAccount = model.qqAccount
    if (qqAccount == null) item(key = "qq_official_login") {
        SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 26.dp, insideMargin = PaddingValues(0.dp)) {
            Preference(tr("qq_official_login", "QQ音乐官方登录"), tr("qq_official_login_summary", "直接登录，无需配置服务器或 API 地址")) {
                state.launchOfficialLogin(false)
            }
            if (model.savedQqAccounts.isNotEmpty()) Preference(tr("switch_user", "切换账号")) { open("qq_switch_user") }
        }
    }
    if (qqAccount != null) item(key = "qq_account") {
        Group(tr("account", "账号")) {
            Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                Artwork(qqAccountAvatar(qqAccount), Modifier.size(60.dp), circular = true)
                Column(Modifier.padding(start = 16.dp)) {
                    Text(qqAccount.nickname)
                    if (qqAccount.userId > 0L) Text("QQ ${qqAccount.userId}", style = MiuixTheme.textStyles.body2)
                }
            }
            Preference(tr("switch_user", "切换账号")) { open("qq_switch_user") }
            Preference(tr("qq_relogin", "重新登录")) {
                state.launchOfficialLogin(true)
            }
            Preference(tr("logout", "退出登录")) {
                state.cookie = ""
                model.logoutQq()
            }
        }
    }
    item(key = "qq_features") {
        SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 26.dp, insideMargin = PaddingValues(0.dp)) {
            val qqQualityOptions = listOf(
                btm.m.auraplayer.playback.StreamQuality.STANDARD,
                btm.m.auraplayer.playback.StreamQuality.HIGH,
                btm.m.auraplayer.playback.StreamQuality.LOSSLESS,
                btm.m.auraplayer.playback.StreamQuality.HIRES,
                btm.m.auraplayer.playback.StreamQuality.SPATIAL,
                btm.m.auraplayer.playback.StreamQuality.VIVID,
                btm.m.auraplayer.playback.StreamQuality.MASTER,
            )
            val qqQualityLabels = listOf(
                tr("quality_standard", "标准"),
                tr("qq_quality_high", "HQ 高品质"),
                tr("qq_quality_lossless", "SQ 无损品质"),
                tr("quality_hires", "Hi-Res"),
                tr("qq_quality_spatial", "臻品音质"),
                tr("qq_quality_vivid", "臻品全景声"),
                tr("qq_quality_master", "臻品母带"),
            )
            GlassDropdownPreference(
                title = tr("default_playback_quality", "默认播放音质"),
                items = qqQualityLabels,
                selectedIndex = qqQualityOptions.indexOf(model.qqQuality).coerceAtLeast(0),
                backdrop = LocalToolbarBackdrop.current,
            ) { index ->
                model.changeQqQuality(qqQualityOptions[index])
            }
            SwitchPreference(
                title = tr("show_vip_badge", "显示 VIP 歌曲标识"),
                checked = model.settings.value.qqShowVipBadge,
                onCheckedChange = { enabled -> model.updateSettings { it.copy(qqShowVipBadge = enabled) } },
            )
        }
    }
    item(key = "qq_banner") {
        Group(tr("home_banner_settings", "首页横幅")) {
            HomeBannerSettings(model, HomeBannerTarget.QQ)
        }
    }
    item(key = "qq_home_order") {
        SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 26.dp, insideMargin = PaddingValues(0.dp)) {
            Preference(tr("home_section_order", "首页排序")) { open("home_order:qq") }
        }
    }
    item(key = "qq_advanced_toggle") {
        SeamlessCard(Modifier.fillMaxWidth(), cornerRadius = 26.dp, insideMargin = PaddingValues(0.dp)) {
            Preference(tr("advanced_connection", "高级连接设置"), tr("advanced_connection_summary", "可选：使用自建 API 服务")) { state.advanced = !state.advanced }
        }
    }
    if (state.advanced) item(key = "qq_connection") {
        Group(tr("connection", "连接")) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (model.app.qqEndpoint.isNotBlank()) Preference(tr("qq_use_official", "使用QQ音乐官方连接")) {
                    model.useQqOfficialService(); state.endpoint = ""; state.advanced = false
                }
                AuraTextField(state.endpoint, { state.endpoint = it }, label = tr("qq_api_address", "QQ音乐 API 服务地址（可选）"), singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth())
                AuraTextField(state.uin, { state.uin = it.filter(Char::isDigit).take(12) }, label = tr("qq_number", "QQ 号（用于读取歌单）"), singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                AuraTextField(state.cookie, { state.cookie = it }, label = tr("qq_cookie", "y.qq.com Cookie（可选，用于 VIP 歌曲）"), singleLine = true,
                    modifier = Modifier.fillMaxWidth())
                GlassDialogButton({ model.configureQq(state.endpoint, state.uin, state.cookie) }, Modifier.fillMaxWidth(),
                    enabled = state.endpoint.isNotBlank() && !model.qqBusy,
                    colors = ButtonDefaults.buttonColorsPrimary()) { Text(tr("save_address", "保存服务地址")) }
                Preference(tr("api_project", "查看 API 开源项目与部署说明")) { openUrl(context, "https://github.com/jsososo/QQMusicApi") }
            }
        }
    }
    if (model.qqMessage.isNotBlank()) item(key = "qq_message") {
        Text(model.qqMessage, color = MiuixTheme.colorScheme.primary, modifier = Modifier.padding(16.dp))
    }
}

@Composable
fun LoginPage(model: AuraViewModel, padding: PaddingValues, open: (String) -> Unit) {
    val context = LocalContext.current
    val state = rememberNeteaseCloudSectionState(model)
    LazyColumn(pageContentModifier(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        neteaseCloudItems(model, context, state, open, includeCachePreference = true)
    }
}

/** QQ Music secondary page: mirrors NetEase LoginPage with official WebView login and optional self-hosted QQMusicApi. */
@Composable
fun QqMusicPage(model: AuraViewModel, padding: PaddingValues, open: (String) -> Unit) {
    val context = LocalContext.current
    val state = rememberQqCloudSectionState(model)
    LazyColumn(pageContentModifier(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        qqCloudItems(model, context, state, open)
    }
}

internal fun resolveQqAvatar(userId: Long, avatar: String): String =
    avatar.ifBlank { if (userId > 0L) "https://q.qlogo.cn/g?b=qq&nk=$userId&s=640" else "" }

internal fun qqAccountAvatar(account: CloudAccount?): String =
    account?.let { resolveQqAvatar(it.userId, it.avatar) }.orEmpty()

fun openUrl(context: android.content.Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
}
