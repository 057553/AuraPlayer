// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.ui

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import btm.m.auraplayer.data.ArchiveAlbumStat
import btm.m.auraplayer.data.ArchiveSongStat
import btm.m.auraplayer.data.DEFAULT_HDR_PEAK_GAIN
import btm.m.auraplayer.data.HDR_PEAK_GAIN_RANGE
import btm.m.auraplayer.data.HdrCoverCurve
import btm.m.auraplayer.data.HdrCoverGain
import btm.m.auraplayer.data.HomeSidebarConfig
import btm.m.auraplayer.data.ListenTimeSlot
import btm.m.auraplayer.data.ListeningArchiveSnapshot
import btm.m.auraplayer.data.encodeGainmapJpeg
import btm.m.auraplayer.data.withHdrCoverGain
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.materialkolor.hct.Hct
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import top.yukonga.miuix.kmp.basic.ColorPalette
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Album1
import top.yukonga.miuix.kmp.icon.symbol.Music1
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.basic.MochiSlider
import ui.feice.mochi.basic.MochiSwitch
import ui.feice.mochi.basic.Text as MochiText
import ui.feice.mochi.theme.MochiTheme
import java.io.OutputStream
import kotlin.math.min
import kotlin.math.roundToInt

private const val POSTER_MAX_EXPORT_EDGE = 4096
private const val POSTER_HDR_PREVIEW_EDGE = 640
private val posterHdrCurve = HdrCoverCurve(shoulder = 0.18f, white = 0.85f)

private enum class SidebarPosterQuality(val width: Int) {
    VERY_LOW(360),
    LOW(540),
    STANDARD(1080),
    HIGH(1440),
    ULTRA(2160),
}

private enum class SidebarPosterFormat(val widthToHeight: Float?) {
    CONTENT(null),
    STORY(9f / 16f),
    PORTRAIT(4f / 5f),
    LANDSCAPE(16f / 9f),
}

private enum class SidebarPosterLayout {
    AUTO,
    STACKED,
    COLUMNS,
}

private enum class SidebarPosterTheme {
    APP,
    MIDNIGHT,
    FOG,
    FOREST,
    GRAPHITE,
    GLACIER,
    DUSK,
    IRIS,
    DUNE,
}

private enum class SidebarPosterSection {
    USER_INFO,
    SCOPE_TAGS,
    DURATION,
    HEATMAP,
    TOP_SONGS,
    TOP_ALBUMS,
}

private fun SidebarPosterTheme.label(): String = when (this) {
    SidebarPosterTheme.APP -> tr("sidebar_poster_theme_app", "跟随应用")
    SidebarPosterTheme.MIDNIGHT -> tr("sidebar_poster_theme_midnight", "午夜蓝")
    SidebarPosterTheme.FOG -> tr("sidebar_poster_theme_fog", "雾白")
    SidebarPosterTheme.FOREST -> tr("sidebar_poster_theme_forest", "森林绿")
    SidebarPosterTheme.GRAPHITE -> tr("sidebar_poster_theme_graphite", "石墨黑")
    SidebarPosterTheme.GLACIER -> tr("sidebar_poster_theme_glacier", "冰川青")
    SidebarPosterTheme.DUSK -> tr("sidebar_poster_theme_dusk", "晚霞珊瑚")
    SidebarPosterTheme.IRIS -> tr("sidebar_poster_theme_iris", "鸢尾紫")
    SidebarPosterTheme.DUNE -> tr("sidebar_poster_theme_dune", "沙丘金")
}

private fun SidebarPosterFormat.label(): String = when (this) {
    SidebarPosterFormat.CONTENT -> tr("sidebar_poster_format_content", "随内容")
    SidebarPosterFormat.STORY -> "9:16"
    SidebarPosterFormat.PORTRAIT -> "4:5"
    SidebarPosterFormat.LANDSCAPE -> "16:9"
}

private fun SidebarPosterLayout.label(): String = when (this) {
    SidebarPosterLayout.AUTO -> tr("sidebar_poster_layout_auto", "自动")
    SidebarPosterLayout.STACKED -> tr("sidebar_poster_layout_stacked", "单列")
    SidebarPosterLayout.COLUMNS -> tr("sidebar_poster_layout_columns", "双列")
}

@Composable
private fun sidebarPosterSectionLabel(section: SidebarPosterSection): String = when (section) {
    SidebarPosterSection.USER_INFO -> tr("sidebar_poster_item_user", "头像与昵称")
    SidebarPosterSection.SCOPE_TAGS -> tr("sidebar_poster_item_scope", "周期与来源")
    SidebarPosterSection.DURATION -> tr("sidebar_listening_duration", "听歌时长")
    SidebarPosterSection.HEATMAP -> tr("sidebar_heatmap_title", "听歌热力图")
    SidebarPosterSection.TOP_SONGS -> tr("sidebar_top_songs", "常听单曲")
    SidebarPosterSection.TOP_ALBUMS -> tr("sidebar_top_albums", "常听专辑")
}

private fun defaultPosterSections(config: HomeSidebarConfig): Set<SidebarPosterSection> = buildSet {
    add(SidebarPosterSection.USER_INFO)
    add(SidebarPosterSection.SCOPE_TAGS)
    if (config.showDurationCard) add(SidebarPosterSection.DURATION)
    if (config.showHeatmap) add(SidebarPosterSection.HEATMAP)
    if (config.showTopSongs) add(SidebarPosterSection.TOP_SONGS)
    if (config.showTopAlbums) add(SidebarPosterSection.TOP_ALBUMS)
}

@Composable
private fun sidebarPosterQualityLabel(quality: SidebarPosterQuality): String = when (quality) {
    SidebarPosterQuality.VERY_LOW -> tr("share_quality_very_low", "极低")
    SidebarPosterQuality.LOW -> tr("share_quality_low", "低")
    SidebarPosterQuality.STANDARD -> tr("sidebar_poster_quality_standard", "标准")
    SidebarPosterQuality.HIGH -> tr("share_quality_high", "高")
    SidebarPosterQuality.ULTRA -> tr("share_quality_ultra", "极高")
}

private data class SidebarPosterPalette(
    val isDark: Boolean,
    val advancedMaterial: Boolean,
    val showBorder: Boolean,
    val cardCorner: Dp,
    val bgTop: Color,
    val bgBottom: Color,
    val glowPrimary: Color,
    val glowSecondary: Color,
    val glowTertiary: Color,
    val cardBg: Color,
    val cardBgElevated: Color,
    val cardBorder: Color,
    val divider: Color,
    val titleColor: Color,
    val bodyColor: Color,
    val mutedColor: Color,
    val accent: Color,
    val pillBg: Color,
    val pillText: Color,
    val heatmapBase: Color,
)

private data class PosterThemeColors(
    val background: Color,
    val edge: Color,
    val card: Color,
    val accent: Color,
    val ink: Color,
    val muted: Color,
    val corner: Dp,
    val showBorder: Boolean = true,
    val showGlow: Boolean = false,
)

private val midnightPosterColors = PosterThemeColors(
    Color(0xFF101D34), Color(0xFF223557), Color(0xFF192842),
    Color(0xFFA5D0FF), Color(0xFFEEF5FF), Color(0xFFB2C3DB), 18.dp,
)
private val fogPosterColors = PosterThemeColors(
    Color(0xFFF1F4F7), Color(0xFFDDE5EC), Color(0xFFFBFCFD),
    Color(0xFF34577C), Color(0xFF182636), Color(0xFF506479), 8.dp,
)
private val forestPosterColors = PosterThemeColors(
    Color(0xFF132C28), Color(0xFF27483B), Color(0xFF1C3B33),
    Color(0xFFAEE7BA), Color(0xFFEAF7EE), Color(0xFFB8D1C2), 13.dp,
)
private val graphitePosterColors = PosterThemeColors(
    Color(0xFF171819), Color(0xFF171819), Color(0xFF222528),
    Color(0xFFE0E5E9), Color(0xFFF5F6F7), Color(0xFFBAC2C9), 5.dp,
)
private val glacierPosterColors = PosterThemeColors(
    Color(0xFFE4F5F6), Color(0xFFCAE7EA), Color(0xFFF5FFFF),
    Color(0xFF005D67), Color(0xFF153338), Color(0xFF426267), 24.dp,
    showBorder = false,
)
private val duskPosterColors = PosterThemeColors(
    Color(0xFF4A1C2C), Color(0xFF6A2B3D), Color(0xFF57283A),
    Color(0xFFFFB39D), Color(0xFFFFF1E9), Color(0xFFECC0C0), 18.dp,
    showGlow = true,
)
private val irisPosterColors = PosterThemeColors(
    Color(0xFFEEE9FB), Color(0xFFD9CEF4), Color(0xFFF7F3FF),
    Color(0xFF553A9B), Color(0xFF2A2146), Color(0xFF5D507C), 20.dp,
)
private val dunePosterColors = PosterThemeColors(
    Color(0xFFFCF0D9), Color(0xFFF0DEAC), Color(0xFFFFF8EA),
    Color(0xFF76530A), Color(0xFF38290F), Color(0xFF665333), 12.dp,
)

private fun SidebarPosterPalette.withSeed(seedColor: Int): SidebarPosterPalette {
    val seed = Hct.fromInt(seedColor)
    // Preserve each role's perceptual lightness and opacity, including the base theme's dark mode.
    fun tint(color: Color, strength: Double): Color {
        if (color.alpha == 0f) return color
        val tone = Hct.fromInt(color.toArgb()).tone
        return Color(Hct.from(seed.hue, seed.chroma * strength, tone).toInt()).copy(alpha = color.alpha)
    }

    return copy(
        bgTop = tint(bgTop, 0.36),
        bgBottom = tint(bgBottom, 0.36),
        glowPrimary = tint(glowPrimary, 1.0),
        glowSecondary = tint(glowSecondary, 0.72),
        glowTertiary = tint(glowTertiary, 0.54),
        cardBg = tint(cardBg, 0.24),
        cardBgElevated = tint(cardBgElevated, 0.38),
        cardBorder = tint(cardBorder, 0.46),
        divider = tint(divider, 0.40),
        titleColor = tint(titleColor, 0.10),
        bodyColor = tint(bodyColor, 0.10),
        mutedColor = tint(mutedColor, 0.18),
        accent = tint(accent, 1.0),
        pillBg = tint(pillBg, 0.45),
        pillText = tint(pillText, 0.84),
        heatmapBase = tint(heatmapBase, 0.38),
    )
}

@Composable
private fun rememberSidebarPosterPalette(
    config: HomeSidebarConfig,
    theme: SidebarPosterTheme,
): SidebarPosterPalette {
    if (theme != SidebarPosterTheme.APP) {
        return remember(theme) {
            val colors = when (theme) {
                SidebarPosterTheme.MIDNIGHT -> midnightPosterColors
                SidebarPosterTheme.FOG -> fogPosterColors
                SidebarPosterTheme.FOREST -> forestPosterColors
                SidebarPosterTheme.GRAPHITE -> graphitePosterColors
                SidebarPosterTheme.GLACIER -> glacierPosterColors
                SidebarPosterTheme.DUSK -> duskPosterColors
                SidebarPosterTheme.IRIS -> irisPosterColors
                SidebarPosterTheme.DUNE -> dunePosterColors
                SidebarPosterTheme.APP -> error("Expected a preset poster theme")
            }
            val card = colors.card
            val accent = colors.accent
            SidebarPosterPalette(
                isDark = colors.background.luminance() < 0.5f,
                advancedMaterial = colors.showGlow,
                showBorder = colors.showBorder,
                cardCorner = colors.corner,
                bgTop = colors.background,
                bgBottom = colors.edge,
                glowPrimary = accent.copy(alpha = if (colors.showGlow) 0.24f else 0f),
                glowSecondary = Color.Transparent,
                glowTertiary = Color.Transparent,
                cardBg = card,
                cardBgElevated = lerp(card, accent, 0.14f),
                cardBorder = lerp(card, accent, 0.36f),
                divider = lerp(card, accent, 0.27f),
                titleColor = colors.ink,
                bodyColor = colors.ink,
                mutedColor = colors.muted,
                accent = accent,
                pillBg = lerp(card, accent, 0.18f),
                pillText = accent,
                heatmapBase = lerp(card, accent, 0.14f),
            )
        }
    }

    val uiStyle = LocalAppUiStyle.current
    val colorStyle = LocalAuraColorStyle.current
    val advancedMaterial = LocalAdvancedMaterialEnabled.current
    val miuixScheme = MiuixTheme.colorScheme
    val isDark = miuixScheme.surface.luminance() < 0.5f

    return when (uiStyle) {
        AppUiStyle.MATERIAL -> {
            val exp = rememberActiveExpressiveScheme()
            val bgTop = if (advancedMaterial) {
                lerp(exp.surface, exp.primaryContainer, if (isDark) 0.18f else 0.14f)
            } else {
                exp.surface
            }
            val bgBottom = if (advancedMaterial) {
                lerp(exp.surfaceContainerLowest, exp.tertiaryContainer, if (isDark) 0.14f else 0.12f)
            } else {
                exp.surfaceContainerLow
            }
            SidebarPosterPalette(
                isDark = isDark,
                advancedMaterial = advancedMaterial,
                showBorder = config.showBorder,
                cardCorner = 22.dp,
                bgTop = bgTop,
                bgBottom = bgBottom,
                glowPrimary = exp.primary.copy(alpha = if (isDark) 0.24f else 0.18f),
                glowSecondary = exp.tertiary.copy(alpha = if (isDark) 0.18f else 0.14f),
                glowTertiary = exp.secondary.copy(alpha = if (isDark) 0.16f else 0.12f),
                cardBg = exp.surfaceContainer.copy(alpha = if (advancedMaterial) (if (isDark) 0.72f else 0.80f) else 1f),
                cardBgElevated = exp.surfaceContainerHigh.copy(alpha = if (advancedMaterial) (if (isDark) 0.82f else 0.88f) else 1f),
                cardBorder = exp.outlineVariant.copy(alpha = if (isDark) 0.34f else 0.24f),
                divider = exp.outlineVariant.copy(alpha = if (isDark) 0.28f else 0.22f),
                titleColor = exp.onSurface,
                bodyColor = exp.onSurface,
                mutedColor = exp.onSurfaceVariant,
                accent = exp.primary,
                pillBg = exp.secondaryContainer.copy(alpha = if (advancedMaterial) 0.85f else 1f),
                pillText = exp.onSecondaryContainer,
                heatmapBase = exp.surfaceContainerHighest.copy(alpha = if (isDark) 0.88f else 0.92f),
            )
        }
        AppUiStyle.ONE -> {
            val one = rememberActiveOneUiPalette()
            val bg = Color(one.background)
            val card = Color(one.card)
            val cardAlt = Color(one.cardAlt)
            val accent = Color(one.accent)
            val accentDeep = Color(one.accentDeep)
            val bgTop = if (advancedMaterial) lerp(bg, accent, if (isDark) 0.12f else 0.08f) else bg
            val bgBottom = if (advancedMaterial) lerp(bg, accentDeep, if (isDark) 0.08f else 0.05f) else bg
            SidebarPosterPalette(
                isDark = isDark,
                advancedMaterial = advancedMaterial,
                showBorder = config.showBorder,
                cardCorner = 24.dp,
                bgTop = bgTop,
                bgBottom = bgBottom,
                glowPrimary = accent.copy(alpha = if (isDark) 0.22f else 0.15f),
                glowSecondary = accentDeep.copy(alpha = if (isDark) 0.16f else 0.11f),
                glowTertiary = Color(one.chip).copy(alpha = if (isDark) 0.20f else 0.16f),
                cardBg = card.copy(alpha = if (advancedMaterial) (if (isDark) 0.76f else 0.86f) else 1f),
                cardBgElevated = cardAlt.copy(alpha = if (advancedMaterial) (if (isDark) 0.86f else 0.92f) else 1f),
                cardBorder = Color(one.divider).copy(alpha = if (isDark) 0.48f else 0.36f),
                divider = Color(one.divider).copy(alpha = 0.55f),
                titleColor = Color(one.text),
                bodyColor = Color(one.text),
                mutedColor = Color(one.subText),
                accent = accentDeep,
                pillBg = Color(one.chip).copy(alpha = if (advancedMaterial) 0.88f else 1f),
                pillText = Color(one.onChip),
                heatmapBase = cardAlt,
            )
        }
        AppUiStyle.HYPER -> {
            val neutralHyper = !colorStyle.isDynamicEnabled
            val baseSurface = if (isDark) miuixScheme.surfaceContainer else miuixScheme.surface
            val accent = miuixScheme.primary
            val secondaryAccent = if (neutralHyper) {
                if (isDark) Color(0xFF7B8596) else Color(0xFF8E99AB)
            } else {
                miuixScheme.secondaryContainer
            }
            val bgTop = if (advancedMaterial) {
                lerp(baseSurface, accent, if (neutralHyper) (if (isDark) 0.08f else 0.05f) else (if (isDark) 0.18f else 0.12f))
            } else {
                baseSurface
            }
            val bgBottom = if (advancedMaterial) {
                lerp(
                    if (isDark) Color(0xFF0D0E12) else Color(0xFFF3F5F8),
                    accent,
                    if (neutralHyper) (if (isDark) 0.04f else 0.03f) else (if (isDark) 0.10f else 0.06f),
                )
            } else {
                if (isDark) miuixScheme.surface else miuixScheme.surfaceContainer
            }
            val cardCorner = if (config.followScreenCorner) 20.dp else config.cornerRadiusDp.coerceIn(14, 26).dp
            SidebarPosterPalette(
                isDark = isDark,
                advancedMaterial = advancedMaterial,
                showBorder = config.showBorder,
                cardCorner = cardCorner,
                bgTop = bgTop,
                bgBottom = bgBottom,
                glowPrimary = accent.copy(alpha = if (neutralHyper) (if (isDark) 0.14f else 0.10f) else (if (isDark) 0.28f else 0.20f)),
                glowSecondary = secondaryAccent.copy(alpha = if (isDark) 0.20f else 0.16f),
                glowTertiary = lerp(accent, Color.White, 0.35f).copy(alpha = if (isDark) 0.12f else 0.16f),
                cardBg = miuixScheme.surfaceContainer.copy(alpha = if (advancedMaterial) (if (isDark) 0.62f else 0.78f) else 0.98f),
                cardBgElevated = miuixScheme.surfaceContainerHigh.copy(alpha = if (advancedMaterial) (if (isDark) 0.78f else 0.88f) else 1f),
                cardBorder = miuixScheme.outline.copy(alpha = if (isDark) 0.28f else 0.16f),
                divider = miuixScheme.outline.copy(alpha = if (isDark) 0.20f else 0.12f),
                titleColor = miuixScheme.onSurface,
                bodyColor = miuixScheme.onSurface,
                mutedColor = miuixScheme.onSurfaceVariantSummary,
                accent = accent,
                pillBg = when {
                    neutralHyper -> miuixScheme.onSurface.copy(alpha = if (isDark) 0.12f else 0.08f)
                    isDark -> miuixScheme.secondaryContainer.copy(alpha = 0.86f)
                    else -> accent.copy(alpha = 0.14f)
                },
                pillText = when {
                    neutralHyper -> miuixScheme.onSurface
                    isDark -> miuixScheme.onSecondaryContainer
                    else -> accent
                },
                heatmapBase = miuixScheme.surfaceContainerHigh.copy(alpha = if (isDark) 0.85f else 0.90f),
            )
        }
    }
}

private fun sanitizePosterUserName(rawName: String): String {
    val trimmed = rawName.trim()
    if (trimmed.isBlank()) return ""
    if (trimmed.contains("aura player", ignoreCase = true) || trimmed.equals("aura", ignoreCase = true)) {
        return ""
    }
    return trimmed
}

private fun posterTimeSlotLabel(slot: ListenTimeSlot): String = when (slot) {
    ListenTimeSlot.MORNING -> tr("slot_morning", "清晨")
    ListenTimeSlot.AFTERNOON -> tr("slot_afternoon", "午后")
    ListenTimeSlot.EVENING -> tr("slot_evening", "傍晚")
    ListenTimeSlot.LATE_NIGHT -> tr("slot_late_night", "深夜")
    ListenTimeSlot.NONE -> "—"
}

@Composable
internal fun HomeSidebarPosterSheet(
    show: Boolean,
    snapshot: ListeningArchiveSnapshot,
    config: HomeSidebarConfig,
    cloudDisabled: Boolean,
    avatarUri: String,
    rawDisplayName: String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val posterLayer = rememberGraphicsLayer()

    var selectedQuality by remember { mutableStateOf(SidebarPosterQuality.STANDARD) }
    var theme by remember { mutableStateOf(SidebarPosterTheme.APP) }
    var useCustomColors by remember { mutableStateOf(false) }
    var customSeed by remember { mutableStateOf<Int?>(null) }
    var format by remember { mutableStateOf(SidebarPosterFormat.CONTENT) }
    var layout by remember { mutableStateOf(SidebarPosterLayout.AUTO) }
    var selectedSections by remember(config) { mutableStateOf(defaultPosterSections(config)) }
    var songLimit by remember { mutableStateOf(Int.MAX_VALUE) }
    var albumLimit by remember { mutableStateOf(Int.MAX_VALUE) }
    var showArtwork by remember { mutableStateOf(true) }
    var exportUltraHdr by remember(show) { mutableStateOf(false) }
    var hdrPeakGain by remember(show) { mutableStateOf(DEFAULT_HDR_PEAK_GAIN) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var busy by remember { mutableStateOf(false) }
    val canExportHdr = Build.VERSION.SDK_INT >= 34
    val requestHdrPreview = LocalHdrCoverPreview.current
    val exportHdrGain = if (exportUltraHdr && canExportHdr) HdrCoverGain(posterHdrCurve, hdrPeakGain) else null
    val previewGain = exportHdrGain.takeIf { show && requestHdrPreview != null }

    if (requestHdrPreview != null && previewGain != null) {
        LaunchedEffect(requestHdrPreview, previewGain.peakGain) {
            requestHdrPreview(previewGain.peakGain.takeIf { it > 1f })
        }
        DisposableEffect(requestHdrPreview) {
            onDispose { requestHdrPreview(null) }
        }
    }

    val expressive = if (LocalAppUiStyle.current == AppUiStyle.MATERIAL) rememberActiveExpressiveScheme() else null
    val isDark = MiuixTheme.colorScheme.surface.luminance() < 0.5f

    val safeDisplayName = remember(rawDisplayName) { sanitizePosterUserName(rawDisplayName) }
    val sourcesSummary = remember(snapshot.sources, cloudDisabled) {
        formatListeningSourcesSummary(snapshot.sources, cloudDisabled)
    }
    val periodLabel = archivePeriodLabel(snapshot.period)
    val displaySongs = remember(selectedSections, snapshot.topSongs, songLimit) {
        if (SidebarPosterSection.TOP_SONGS in selectedSections) snapshot.topSongs.take(songLimit) else emptyList()
    }
    val displayAlbums = remember(selectedSections, snapshot.topAlbums, albumLimit) {
        if (SidebarPosterSection.TOP_ALBUMS in selectedSections) snapshot.topAlbums.take(albumLimit) else emptyList()
    }
    val showDuration = SidebarPosterSection.DURATION in selectedSections
    val showHeatmap = SidebarPosterSection.HEATMAP in selectedSections
    val hasPairedSections = (showDuration && showHeatmap) ||
        (displaySongs.isNotEmpty() && displayAlbums.isNotEmpty())
    val twoColumns = hasPairedSections && when (layout) {
        SidebarPosterLayout.AUTO -> format == SidebarPosterFormat.LANDSCAPE ||
            (displaySongs.isNotEmpty() && displayAlbums.isNotEmpty() && displaySongs.size + displayAlbums.size >= 8)
        SidebarPosterLayout.STACKED -> false
        SidebarPosterLayout.COLUMNS -> true
    }
    val virtualWidth = when {
        format == SidebarPosterFormat.LANDSCAPE -> 576
        twoColumns -> 504
        else -> 360
    }

    val includeAvatar = SidebarPosterSection.USER_INFO in selectedSections
    val artworkUrls = remember(includeAvatar, avatarUri, showArtwork, displaySongs, displayAlbums) {
        buildSet {
            if (includeAvatar && avatarUri.isNotBlank()) add(avatarUri)
            if (showArtwork) {
                displaySongs.mapTo(this) { it.song.artwork }
                displayAlbums.mapTo(this) { it.artwork }
                remove("")
            }
        }.filter(String::isNotBlank)
    }
    // Software images can be embedded in a GraphicsLayer capture.
    var loadedImages by remember(show, artworkUrls) { mutableStateOf<Map<String, ImageBitmap>?>(null) }

    LaunchedEffect(show, artworkUrls) {
        if (!show || artworkUrls.isEmpty()) return@LaunchedEffect
        val loader = SingletonImageLoader.get(context)
        loadedImages = artworkUrls.map { url ->
            async(Dispatchers.IO) {
                val bitmap = withTimeoutOrNull(5_000L) {
                    try {
                        val request = ImageRequest.Builder(context)
                            .data(url)
                            .size(320)
                            .allowHardware(false)
                            .build()
                        (loader.execute(request) as? SuccessResult)?.image?.toBitmap()?.asImageBitmap()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    }
                }
                bitmap?.let { url to it }
            }
        }.awaitAll().filterNotNull().toMap()
    }

    val exportSize = if (canvasSize == IntSize.Zero) IntSize.Zero else posterExportSize(canvasSize, selectedQuality)
    val canExport = !busy && exportSize != IntSize.Zero && (artworkUrls.isEmpty() || loadedImages != null)

    fun performAction(share: Boolean) {
        if (busy || !canExport || posterLayer.size != exportSize) return
        busy = true
        scope.launch {
            try {
                val bitmap = posterLayer.captureSoftwarePoster()
                try {
                    val image = SidebarPosterImage(bitmap, exportHdrGain)
                    if (share) {
                        shareSidebarPosterBitmap(context, image)
                        onDismiss()
                    } else {
                        val saved = saveSidebarPosterToGallery(context, image)
                        Toast.makeText(
                            context,
                            if (saved) tr("sidebar_poster_saved", "海报已保存到相册")
                            else tr("sidebar_poster_save_failed", "保存海报失败，请重试"),
                            Toast.LENGTH_LONG,
                        ).show()
                        if (saved) onDismiss()
                    }
                } finally {
                    bitmap.recycle()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Toast.makeText(
                    context,
                    if (share) tr("sidebar_poster_share_failed", "无法打开分享面板，请重试")
                    else tr("sidebar_poster_save_failed", "保存海报失败，请重试"),
                    Toast.LENGTH_LONG,
                ).show()
            } finally {
                busy = false
            }
        }
    }

    AuraActionSheet(
        show = show,
        onDismissRequest = { if (!busy) onDismiss() },
        title = tr("sidebar_generate_poster", "生成海报"),
        containerColor = expressive?.surfaceContainerLow ?: Color.Unspecified,
        dismissEnabled = !busy,
        initiallyExpanded = true,
        contentPadding = PaddingValues(start = 16.dp, top = 6.dp, end = 16.dp, bottom = 16.dp),
        showCloseButton = true,
        enableDropdownNavigation = true,
        compactControls = true,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val previewFrameBorder = expressive?.outlineVariant
                ?: MiuixTheme.colorScheme.outline.copy(alpha = if (isDark) 0.30f else 0.16f)
            val frameShape = RoundedCornerShape(14.dp)
            val images = loadedImages.orEmpty()
            val basePalette = rememberSidebarPosterPalette(config, theme)
            val appliedSeed = customSeed.takeIf { useCustomColors }
            val palette = remember(basePalette, appliedSeed) {
                appliedSeed?.let(basePalette::withSeed) ?: basePalette
            }
            val hdrContentKey = if (previewGain != null) {
                remember(
                    snapshot, palette, format, virtualWidth, twoColumns, selectedSections, images, avatarUri,
                    safeDisplayName, periodLabel, sourcesSummary, displaySongs, displayAlbums, showArtwork, I18n.language,
                ) { Any() }
            } else {
                null
            }
            PosterVirtualPreviewHost(
                posterLayer = posterLayer,
                virtualWidth = virtualWidth,
                format = format,
                quality = selectedQuality,
                background = Brush.verticalGradient(listOf(palette.bgTop, palette.bgBottom)),
                hdrContentKey = hdrContentKey,
                hdrGain = previewGain,
                onCanvasSizeChanged = { canvasSize = it },
                modifier = Modifier
                    .heightIn(max = 288.dp)
                    .clip(frameShape)
                    .border(1.dp, previewFrameBorder, frameShape),
            ) {
                ListeningArchivePosterCanvas(
                    snapshot = snapshot,
                    palette = palette,
                    selectedSections = selectedSections,
                    twoColumns = twoColumns,
                    periodLabel = periodLabel,
                    sourcesSummary = sourcesSummary,
                    avatarBitmap = images[avatarUri],
                    displayName = safeDisplayName,
                    displaySongs = displaySongs,
                    displayAlbums = displayAlbums,
                    artworkMap = images,
                    showArtwork = showArtwork,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                MochiButton(
                    onClick = { performAction(share = true) },
                    modifier = Modifier.weight(1f),
                    enabled = canExport,
                    style = MochiButtonStyle.Tonal,
                ) {
                    MochiText(tr("share", "分享"))
                }
                MochiButton(
                    onClick = { performAction(share = false) },
                    modifier = Modifier.weight(1f),
                    enabled = canExport,
                ) {
                    MochiText(tr("save", "保存"))
                }
            }

            AuraSheetListCard {
                val themeTitle = tr("sidebar_poster_theme", "海报主题")
                MochiSheetPageLink(
                    title = themeTitle,
                    enabled = !busy,
                    anchor = { open, available ->
                        MochiSheetListRow(
                            title = themeTitle,
                            value = theme.label(),
                            chevron = true,
                            enabled = available,
                            onClick = open,
                        )
                    },
                ) {
                    AuraSheetListCard {
                        for (option in SidebarPosterTheme.entries) {
                            MochiSheetListRow(
                                title = option.label(),
                                checked = option == theme,
                                onClick = { theme = option },
                            )
                        }
                    }
                    AuraSheetListCard {
                        MochiSheetListRow(
                            title = tr("sidebar_poster_theme_custom", "自定义颜色"),
                            trailing = {
                                MochiSwitch(useCustomColors, { enabled ->
                                    if (enabled && customSeed == null) {
                                        customSeed = basePalette.accent.toArgb() or 0xFF000000.toInt()
                                    }
                                    useCustomColors = enabled
                                })
                            },
                        )
                    }
                    if (useCustomColors) {
                        PosterSeedPaletteCard(
                            seed = customSeed ?: basePalette.accent.toArgb(),
                            onSeedChange = { customSeed = it },
                        )
                    }
                }
                val formats = SidebarPosterFormat.entries
                MochiSheetChoice(
                    title = tr("sidebar_poster_format", "画幅"),
                    items = formats.map { it.label() },
                    selectedIndex = format.ordinal,
                    enabled = !busy,
                ) { format = formats[it] }
                val layouts = SidebarPosterLayout.entries
                MochiSheetChoice(
                    title = tr("sidebar_poster_layout", "布局"),
                    items = layouts.map { it.label() },
                    selectedIndex = layout.ordinal,
                    enabled = !busy,
                ) { layout = layouts[it] }
                val qualities = SidebarPosterQuality.entries
                val qualityLabels = qualities.map { quality ->
                    val label = sidebarPosterQualityLabel(quality)
                    if (canvasSize == IntSize.Zero) {
                        label
                    } else {
                        val size = posterExportSize(canvasSize, quality)
                        "$label (${size.width} × ${size.height})"
                    }
                }
                MochiSheetChoice(
                    title = tr("sidebar_poster_quality", "清晰度"),
                    items = qualityLabels,
                    selectedIndex = selectedQuality.ordinal,
                    enabled = !busy,
                ) { selectedQuality = qualities[it] }
            }

            AuraSheetListCard {
                val allSections = SidebarPosterSection.entries
                val sectionsTitle = tr("sidebar_poster_sections", "显示项目")
                val sectionsSummary = if (selectedSections.size == allSections.size) {
                    tr("sidebar_poster_sections_all", "全部显示")
                } else {
                    tr("sidebar_poster_sections_count", "已选 %d 项").format(selectedSections.size)
                }
                MochiSheetDropdown(
                    items = allSections.map { section ->
                        val selected = section in selectedSections
                        DropdownItem(
                            text = sidebarPosterSectionLabel(section),
                            selected = selected,
                            enabled = !selected || selectedSections.size > 1,
                            onClick = {
                                selectedSections = if (selected) selectedSections - section else selectedSections + section
                            },
                        )
                    },
                    title = sectionsTitle,
                    enabled = !busy,
                    dismissOnSelection = false,
                ) { toggle, available ->
                    MochiSheetListRow(
                        title = sectionsTitle,
                        value = sectionsSummary,
                        chevron = true,
                        enabled = available,
                        onClick = toggle,
                    )
                }
                if (displaySongs.isNotEmpty() && snapshot.topSongs.size > 1) {
                    PosterRankingLimitChoice(
                        title = tr("sidebar_poster_song_count", "单曲数量"),
                        availableCount = snapshot.topSongs.size,
                        selectedLimit = songLimit,
                        enabled = !busy,
                    ) { songLimit = it }
                }
                if (displayAlbums.isNotEmpty() && snapshot.topAlbums.size > 1) {
                    PosterRankingLimitChoice(
                        title = tr("sidebar_poster_album_count", "专辑数量"),
                        availableCount = snapshot.topAlbums.size,
                        selectedLimit = albumLimit,
                        enabled = !busy,
                    ) { albumLimit = it }
                }
                if (displaySongs.isNotEmpty() || displayAlbums.isNotEmpty()) {
                    MochiSheetListRow(
                        title = tr("sidebar_poster_show_artwork", "显示封面"),
                        enabled = !busy,
                        trailing = { MochiSwitch(showArtwork, { showArtwork = it }, enabled = !busy) },
                    )
                }
                MochiSheetListRow(
                    title = tr("sidebar_poster_export_ultra_hdr", "导出 Ultra HDR 图片"),
                    subtitle = when {
                        !canExportHdr -> tr("sidebar_poster_hdr_android_version", "导出 Ultra HDR 需要 Android 14 或更高版本。")
                        exportUltraHdr && requestHdrPreview == null ->
                            tr("hdr_cover_preview_sdr_display", "当前屏幕只能预览 SDR 效果。")
                        else -> null
                    },
                    enabled = !busy && canExportHdr,
                    trailing = { MochiSwitch(exportUltraHdr, { exportUltraHdr = it }, enabled = !busy && canExportHdr) },
                )
                if (exportUltraHdr) {
                    PosterHdrGainSlider(hdrPeakGain, enabled = !busy) { hdrPeakGain = it }
                }
            }
        }
    }
}

@Composable
private fun PosterHdrGainSlider(value: Float, enabled: Boolean, onChange: (Float) -> Unit) {
    val label = tr("sidebar_poster_hdr_peak_gain", "HDR 峰值增益")
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MochiText(label, modifier = Modifier.weight(1f), style = MochiTheme.textStyles.bodyMedium)
            MochiText(
                "%.2f×".format(value),
                style = MochiTheme.textStyles.bodyMedium,
                color = MochiTheme.colorScheme.onSurfaceVariant,
            )
        }
        MochiSlider(
            value = value,
            onValueChange = onChange,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
            valueRange = HDR_PEAK_GAIN_RANGE,
            steps = 59,
            enabled = enabled,
        )
    }
}

@Composable
private fun PosterSeedPaletteCard(
    seed: Int,
    onSeedChange: (Int) -> Unit,
) {
    var hex by remember { mutableStateOf(posterSeedHex(seed)) }
    val parsedSeed = parsePosterSeedHex(hex)
    AuraSheetListCard {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ColorPalette(
                color = Color(seed),
                onColorChanged = { color ->
                    val newSeed = color.toArgb() or 0xFF000000.toInt()
                    hex = posterSeedHex(newSeed)
                    onSeedChange(newSeed)
                },
                modifier = Modifier.fillMaxWidth(),
                showPreview = false,
            )
            MochiFormField(
                value = hex,
                onValueChange = { value ->
                    hex = value
                    parsePosterSeedHex(value)?.let(onSeedChange)
                },
                label = tr("sidebar_poster_seed_hex", "十六进制色值"),
                singleLine = true,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
            )
            if (parsedSeed == null) {
                MochiText(
                    text = tr("sidebar_poster_seed_hex_hint", "请输入 6 位十六进制色值，例如 #34577C"),
                    color = MochiTheme.colorScheme.error,
                    style = MochiTheme.textStyles.bodyMedium,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
    }
}

private fun posterSeedHex(color: Int): String =
    "#" + (color and 0x00FFFFFF).toString(16).padStart(6, '0').uppercase()

private fun parsePosterSeedHex(value: String): Int? {
    val hex = value.trim().removePrefix("#")
    if (hex.length != 6 || hex.any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) return null
    return hex.toInt(16) or 0xFF000000.toInt()
}

@Composable
private fun PosterRankingLimitChoice(
    title: String,
    availableCount: Int,
    selectedLimit: Int,
    enabled: Boolean,
    onSelect: (Int) -> Unit,
) {
    val limits = (1 until availableCount).toList() + Int.MAX_VALUE
    MochiSheetChoice(
        title = title,
        items = limits.map { if (it == Int.MAX_VALUE) tr("all", "全部") else it.toString() },
        selectedIndex = if (selectedLimit < availableCount) selectedLimit - 1 else limits.lastIndex,
        enabled = enabled,
    ) { onSelect(limits[it]) }
}

private fun posterExportSize(canvasSize: IntSize, quality: SidebarPosterQuality): IntSize {
    val scale = min(
        quality.width.toFloat() / canvasSize.width,
        POSTER_MAX_EXPORT_EDGE.toFloat() / canvasSize.height,
    )
    return IntSize(
        (canvasSize.width * scale).roundToInt().coerceAtLeast(1),
        (canvasSize.height * scale).roundToInt().coerceAtLeast(1),
    )
}

@Composable
private fun PosterVirtualPreviewHost(
    posterLayer: GraphicsLayer,
    virtualWidth: Int,
    format: SidebarPosterFormat,
    quality: SidebarPosterQuality,
    background: Brush,
    hdrContentKey: Any?,
    hdrGain: HdrCoverGain?,
    onCanvasSizeChanged: (IntSize) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val previewLayer = if (hdrContentKey != null) rememberGraphicsLayer() else null
    val recordedPreview = remember { MutableStateFlow<Any?>(null) }
    var previewSource by remember(hdrContentKey) { mutableStateOf<Bitmap?>(null) }
    var hdrPreview by remember(previewSource) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(previewLayer, hdrContentKey) {
        if (previewLayer == null || hdrContentKey == null) return@LaunchedEffect
        try {
            recordedPreview.first { it === hdrContentKey }
            previewSource = previewLayer.captureSoftwarePoster()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            previewSource = null
        }
    }
    LaunchedEffect(previewSource, hdrGain) {
        val source = previewSource
        if (Build.VERSION.SDK_INT >= 34 && source != null && hdrGain != null && hdrGain.peakGain > 1f) {
            // Keep the previous preview while sampling rapid slider changes.
            delay(48)
            try {
                hdrPreview = withContext(Dispatchers.Default) {
                    source.withHdrCoverGain(hdrGain)?.asImageBitmap()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                hdrPreview = null
            }
        } else {
            hdrPreview = null
        }
    }
    Layout(
        modifier = modifier,
        content = {
            // Poster typography and measurements are independent of screen density and font scale.
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                Layout(
                    modifier = Modifier
                        .onSizeChanged(onCanvasSizeChanged)
                        .drawWithContent {
                            val output = posterExportSize(
                                IntSize(size.width.roundToInt(), size.height.roundToInt()),
                                quality,
                            )
                            val scaleX = output.width / size.width
                            val scaleY = output.height / size.height
                            posterLayer.record(size = output) {
                                scale(scaleX, scaleY, pivot = Offset.Zero) {
                                    this@drawWithContent.drawContent()
                                }
                            }
                            if (previewLayer != null && recordedPreview.value !== hdrContentKey) {
                                val sampleScale = POSTER_HDR_PREVIEW_EDGE.toFloat() / maxOf(output.width, output.height)
                                val sample = IntSize(
                                    (output.width * sampleScale).roundToInt().coerceAtLeast(1),
                                    (output.height * sampleScale).roundToInt().coerceAtLeast(1),
                                )
                                previewLayer.record(size = sample) {
                                    scale(
                                        sample.width.toFloat() / output.width,
                                        sample.height.toFloat() / output.height,
                                        pivot = Offset.Zero,
                                    ) {
                                        drawLayer(posterLayer)
                                    }
                                }
                                recordedPreview.value = hdrContentKey
                            }
                            val hdrImage = hdrPreview.takeIf { hdrGain != null && hdrGain.peakGain > 1f }
                            if (hdrImage != null) {
                                drawImage(
                                    image = hdrImage,
                                    dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                                    filterQuality = FilterQuality.Medium,
                                )
                            } else {
                                scale(1f / scaleX, 1f / scaleY, pivot = Offset.Zero) {
                                    drawLayer(posterLayer)
                                }
                            }
                        }
                        .background(background),
                    content = content,
                ) { measurables, constraints ->
                    val width = constraints.maxWidth
                    val poster = measurables.single().measure(Constraints.fixedWidth(width))
                    val height = format.widthToHeight?.let { (width / it).roundToInt() } ?: poster.height
                    val fit = min(1f, height.toFloat() / poster.height)
                    layout(width, height) {
                        poster.placeRelativeWithLayer(
                            ((width - poster.width * fit) / 2f).roundToInt(),
                            ((height - poster.height * fit) / 2f).roundToInt(),
                        ) {
                            scaleX = fit
                            scaleY = fit
                            transformOrigin = TransformOrigin(0f, 0f)
                        }
                    }
                }
            }
        },
    ) { measurables, constraints ->
        val poster = measurables.single().measure(Constraints.fixedWidth(virtualWidth))
        val scale = min(constraints.maxWidth.toFloat() / poster.width, constraints.maxHeight.toFloat() / poster.height)
        val previewWidth = (poster.width * scale).roundToInt().coerceIn(constraints.minWidth, constraints.maxWidth)
        val previewHeight = (poster.height * scale).roundToInt().coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(previewWidth, previewHeight) {
            poster.placeRelativeWithLayer(0, 0) {
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin(0f, 0f)
            }
        }
    }
}

@Composable
private fun ListeningArchivePosterCanvas(
    snapshot: ListeningArchiveSnapshot,
    palette: SidebarPosterPalette,
    selectedSections: Set<SidebarPosterSection>,
    twoColumns: Boolean,
    periodLabel: String,
    sourcesSummary: String,
    avatarBitmap: ImageBitmap?,
    displayName: String,
    displaySongs: List<ArchiveSongStat>,
    displayAlbums: List<ArchiveAlbumStat>,
    artworkMap: Map<String, ImageBitmap>,
    showArtwork: Boolean,
) {
    val showUserInfo = SidebarPosterSection.USER_INFO in selectedSections
    val showScopeTags = SidebarPosterSection.SCOPE_TAGS in selectedSections
    val showDuration = SidebarPosterSection.DURATION in selectedSections
    val showHeatmap = SidebarPosterSection.HEATMAP in selectedSections

    Box(Modifier.fillMaxWidth()) {
        if (palette.advancedMaterial) {
            Canvas(modifier = Modifier.matchParentSize()) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(palette.glowPrimary, Color.Transparent),
                        center = Offset(size.width * 0.18f, size.height * 0.14f),
                        radius = size.width * 0.85f,
                    ),
                    radius = size.width * 0.85f,
                    center = Offset(size.width * 0.18f, size.height * 0.14f),
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(palette.glowSecondary, Color.Transparent),
                        center = Offset(size.width * 0.88f, size.height * 0.48f),
                        radius = size.width * 0.78f,
                    ),
                    radius = size.width * 0.78f,
                    center = Offset(size.width * 0.88f, size.height * 0.48f),
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(palette.glowTertiary, Color.Transparent),
                        center = Offset(size.width * 0.30f, size.height * 0.88f),
                        radius = size.width * 0.72f,
                    ),
                    radius = size.width * 0.72f,
                    center = Offset(size.width * 0.30f, size.height * 0.88f),
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (showUserInfo || showScopeTags) {
                PosterHeaderSection(
                    palette = palette,
                    showUserInfo = showUserInfo,
                    showScopeTags = showScopeTags,
                    avatarBitmap = avatarBitmap,
                    displayName = displayName,
                    periodLabel = periodLabel,
                    sourcesSummary = sourcesSummary,
                    dateLabel = snapshot.dateLabel,
                )
            }

            val duration: (@Composable () -> Unit)? = if (showDuration) {
                { PosterDurationCard(palette, snapshot) }
            } else {
                null
            }
            val heatmap: (@Composable () -> Unit)? = if (showHeatmap) {
                { PosterHeatmapCard(palette, snapshot.heatmapLevels) }
            } else {
                null
            }
            val songs: (@Composable () -> Unit)? = if (displaySongs.isNotEmpty()) {
                { PosterTopSongsCard(palette, displaySongs, artworkMap, showArtwork) }
            } else {
                null
            }
            val albums: (@Composable () -> Unit)? = if (displayAlbums.isNotEmpty()) {
                { PosterTopAlbumsSection(palette, displayAlbums, artworkMap, showArtwork) }
            } else {
                null
            }
            PosterSectionPair(twoColumns, duration, heatmap)
            PosterSectionPair(twoColumns, songs, albums)
            val rankingsSelected = SidebarPosterSection.TOP_SONGS in selectedSections ||
                SidebarPosterSection.TOP_ALBUMS in selectedSections
            if (duration == null && heatmap == null && songs == null && albums == null &&
                (snapshot.isEmpty || rankingsSelected)
            ) {
                PosterEmptyCard(palette)
            }
        }
    }
}

@Composable
private fun PosterSectionPair(
    twoColumns: Boolean,
    first: (@Composable () -> Unit)?,
    second: (@Composable () -> Unit)?,
) {
    if (twoColumns && first != null && second != null) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.weight(1f)) { first() }
            Box(Modifier.weight(1f)) { second() }
        }
    } else {
        first?.invoke()
        second?.invoke()
    }
}

private fun Modifier.posterCardSurface(palette: SidebarPosterPalette): Modifier {
    val shape = RoundedCornerShape(palette.cardCorner)
    val base = this
        .clip(shape)
        .background(palette.cardBg, shape)
    return if (palette.showBorder) {
        if (palette.advancedMaterial) {
            base.border(
                width = 1.dp,
                brush = Brush.verticalGradient(
                    0f to Color.White.copy(alpha = if (palette.isDark) 0.22f else 0.72f),
                    0.5f to palette.cardBorder,
                    1f to palette.cardBorder.copy(alpha = palette.cardBorder.alpha * 0.7f),
                ),
                shape = shape,
            )
        } else {
            base.border(1.dp, palette.cardBorder, shape)
        }
    } else {
        base
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PosterHeaderSection(
    palette: SidebarPosterPalette,
    showUserInfo: Boolean,
    showScopeTags: Boolean,
    avatarBitmap: ImageBitmap?,
    displayName: String,
    periodLabel: String,
    sourcesSummary: String,
    dateLabel: String,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (showUserInfo) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(palette.cardBgElevated)
                        .border(1.dp, palette.cardBorder, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (avatarBitmap != null) {
                        Image(
                            bitmap = avatarBitmap,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Image(
                            imageVector = MiuixIcons.Symbol.Music1.toImageVector(),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            colorFilter = ColorFilter.tint(palette.accent),
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = tr("listening_archive", "听歌档案"),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.titleColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val subtitle = if (displayName.isNotBlank()) {
                        "$displayName · ${tr("sidebar_subtitle_personal", "个人聆听记录")}"
                    } else {
                        tr("sidebar_subtitle_personal", "个人聆听记录")
                    }
                    Text(
                        text = subtitle,
                        fontSize = 11.5.sp,
                        color = palette.mutedColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        if (showScopeTags) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                PosterTagPill(
                    text = periodLabel,
                    bg = palette.pillBg,
                    fg = palette.pillText,
                )
                PosterTagPill(
                    text = sourcesSummary,
                    bg = palette.cardBgElevated,
                    fg = palette.mutedColor,
                )
                Text(
                    text = dateLabel,
                    style = TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontFeatureSettings = "tnum",
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = palette.mutedColor,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun PosterTagPill(
    text: String,
    bg: Color,
    fg: Color,
) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(bg)
            .padding(horizontal = 9.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PosterDurationCard(
    palette: SidebarPosterPalette,
    snapshot: ListeningArchiveSnapshot,
) {
    val totalMinutes = (snapshot.totalDurationSec / 60L).coerceAtLeast(0L)
    val hours = totalMinutes / 60
    val mins = totalMinutes % 60

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .posterCardSurface(palette)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Text(
            text = tr("sidebar_listening_duration", "听歌时长"),
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
            color = palette.mutedColor,
        )
        Row(
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (hours > 0) {
                Text(
                    text = hours.toString(),
                    style = TextStyle(
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Bold,
                        fontFeatureSettings = "tnum",
                        color = palette.titleColor,
                        lineHeight = 30.sp,
                    ),
                )
                Text(
                    text = tr("sidebar_unit_hours", "小时"),
                    fontSize = 11.sp,
                    color = palette.mutedColor,
                    modifier = Modifier.padding(bottom = 3.dp),
                )
            }
            Text(
                text = if (hours == 0L && mins == 0L && snapshot.totalDurationSec > 0L) "<1" else mins.toString(),
                style = TextStyle(
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    fontFeatureSettings = "tnum",
                    color = palette.titleColor,
                    lineHeight = 30.sp,
                ),
            )
            Text(
                text = tr("sidebar_unit_minutes", "分钟"),
                fontSize = 11.sp,
                color = palette.mutedColor,
                modifier = Modifier.padding(bottom = 3.dp),
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.8.dp)
                .background(palette.divider),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PosterMetricItem(
                value = snapshot.totalPlayCount.toString(),
                label = tr("sidebar_metric_plays", "播放次数"),
                valueColor = palette.titleColor,
                labelColor = palette.mutedColor,
                modifier = Modifier.weight(1f),
            )
            PosterMetricItem(
                value = snapshot.uniqueTrackCount.toString(),
                label = tr("sidebar_metric_tracks", "收听曲目"),
                valueColor = palette.titleColor,
                labelColor = palette.mutedColor,
                modifier = Modifier.weight(1f),
            )
            PosterMetricItem(
                value = posterTimeSlotLabel(snapshot.peakTimeSlot),
                label = tr("sidebar_metric_peak_slot", "常听时段"),
                valueColor = palette.accent,
                labelColor = palette.mutedColor,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun PosterMetricItem(
    value: String,
    label: String,
    valueColor: Color,
    labelColor: Color,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Text(
            text = value,
            style = TextStyle(
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                fontFeatureSettings = "tnum",
                color = valueColor,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = label,
            fontSize = 10.sp,
            color = labelColor,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PosterHeatmapCard(
    palette: SidebarPosterPalette,
    levels: List<Int>,
) {
    fun levelColor(level: Int): Color = when (level.coerceIn(0, 4)) {
        0 -> palette.heatmapBase
        1 -> lerp(palette.heatmapBase, palette.accent, 0.26f)
        2 -> lerp(palette.heatmapBase, palette.accent, 0.50f)
        3 -> lerp(palette.heatmapBase, palette.accent, 0.74f)
        else -> palette.accent
    }

    val normalized = if (levels.size >= 30) levels.takeLast(30) else List(30 - levels.size) { 0 } + levels

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .posterCardSurface(palette)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.Start),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = tr("sidebar_heatmap_title", "听歌热力图"),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.titleColor,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = tr("sidebar_heatmap_less", "少"),
                    fontSize = 9.5.sp,
                    color = palette.mutedColor,
                )
                for (lvl in 1..4) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(levelColor(lvl)),
                    )
                }
                Text(
                    text = tr("sidebar_heatmap_more", "多"),
                    fontSize = 9.5.sp,
                    color = palette.mutedColor,
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (row in 0 until 3) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    for (col in 0 until 10) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(16.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(levelColor(normalized[row * 10 + col])),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PosterTopSongsCard(
    palette: SidebarPosterPalette,
    songs: List<ArchiveSongStat>,
    artworkMap: Map<String, ImageBitmap>,
    showArtwork: Boolean,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .posterCardSurface(palette)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Text(
            text = tr("sidebar_top_songs", "常听单曲"),
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = palette.titleColor,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
        songs.forEachIndexed { index, stat ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                Text(
                    text = "${index + 1}",
                    style = TextStyle(
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        fontFeatureSettings = "tnum",
                        color = if (index == 0) palette.accent else palette.mutedColor,
                    ),
                    modifier = Modifier.width(14.dp),
                    textAlign = TextAlign.Center,
                )
                if (showArtwork) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .background(palette.cardBgElevated),
                        contentAlignment = Alignment.Center,
                    ) {
                        val bmp = artworkMap[stat.song.artwork]
                        if (bmp != null) {
                            Image(
                                bitmap = bmp,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Image(
                                imageVector = MiuixIcons.Symbol.Music1.toImageVector(),
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                colorFilter = ColorFilter.tint(palette.mutedColor),
                            )
                        }
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stat.song.title.ifBlank { tr("unknown_song", "未知歌曲") },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.bodyColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (stat.song.artist.isNotBlank()) {
                        Text(
                            text = stat.song.artist,
                            fontSize = 10.sp,
                            color = palette.mutedColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Text(
                    text = tr("sidebar_play_count_times", "%d 次").format(stat.playCount),
                    style = TextStyle(
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        fontFeatureSettings = "tnum",
                        color = palette.mutedColor,
                    ),
                    maxLines = 1,
                )
            }
            if (index < songs.lastIndex) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 23.dp)
                        .height(0.6.dp)
                        .background(palette.divider),
                )
            }
        }
    }
}

@Composable
private fun PosterTopAlbumsSection(
    palette: SidebarPosterPalette,
    albums: List<ArchiveAlbumStat>,
    artworkMap: Map<String, ImageBitmap>,
    showArtwork: Boolean,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .posterCardSurface(palette)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = tr("sidebar_top_albums", "常听专辑"),
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = palette.titleColor,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
        albums.chunked(3).forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                row.forEach { album ->
                    PosterAlbumTile(palette, album, artworkMap[album.artwork], showArtwork, Modifier.weight(1f))
                }
                repeat(3 - row.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun PosterAlbumTile(
    palette: SidebarPosterPalette,
    album: ArchiveAlbumStat,
    artwork: ImageBitmap?,
    showArtwork: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (showArtwork) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.cardBgElevated),
                contentAlignment = Alignment.Center,
            ) {
                if (artwork != null) {
                    Image(
                        bitmap = artwork,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Image(
                        imageVector = MiuixIcons.Symbol.Album1.toImageVector(),
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                        colorFilter = ColorFilter.tint(palette.mutedColor),
                    )
                }
            }
        }
        Text(
            text = album.title,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = palette.bodyColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = tr("sidebar_play_count_times", "%d 次").format(album.playCount),
            style = TextStyle(
                fontSize = 9.5.sp,
                fontFeatureSettings = "tnum",
                color = palette.mutedColor,
            ),
            maxLines = 1,
        )
    }
}

@Composable
private fun PosterEmptyCard(
    palette: SidebarPosterPalette,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .posterCardSurface(palette)
            .padding(horizontal = 16.dp, vertical = 22.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = tr("sidebar_empty_period", "当前时段暂无听歌记录，开始播放后将自动统计"),
            fontSize = 11.5.sp,
            color = palette.mutedColor,
            textAlign = TextAlign.Center,
        )
    }
}

private suspend fun GraphicsLayer.captureSoftwarePoster(): Bitmap {
    val captured = toImageBitmap().asAndroidBitmap()
    if (captured.config != Bitmap.Config.HARDWARE) return captured
    return try {
        withContext(Dispatchers.Default) { checkNotNull(captured.copy(Bitmap.Config.ARGB_8888, false)) }
    } finally {
        captured.recycle()
    }
}

private class SidebarPosterImage(
    private val bitmap: Bitmap,
    private val hdrGain: HdrCoverGain?,
) {
    val extension = if (hdrGain != null) "jpg" else "png"
    val mimeType = if (hdrGain != null) "image/jpeg" else "image/png"

    fun writeTo(output: OutputStream) {
        if (hdrGain != null) {
            output.write(bitmap.encodeGainmapJpeg(hdrGain))
        } else {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
        }
    }
}

private suspend fun saveSidebarPosterToGallery(context: Context, image: SidebarPosterImage): Boolean =
    withContext(Dispatchers.IO) {
        val fileName = "ListeningArchive_${System.currentTimeMillis()}.${image.extension}"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, image.mimeType)
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@withContext false
        try {
            resolver.openOutputStream(uri)?.use(image::writeTo) ?: error("Null output stream")
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            true
        } catch (_: Exception) {
            resolver.delete(uri, null, null)
            false
        }
    }

private suspend fun shareSidebarPosterBitmap(context: Context, image: SidebarPosterImage) {
    val file = withContext(Dispatchers.IO) {
        val dir = context.cacheDir.resolve("poster-share").apply { mkdirs() }
        dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 7L * 86400000 }?.forEach { it.delete() }
        dir.resolve("ListeningArchive_${System.currentTimeMillis()}.${image.extension}").apply {
            try {
                outputStream().use(image::writeTo)
            } catch (error: Exception) {
                delete()
                throw error
            }
        }
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.preset-files", file)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = image.mimeType
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        clipData = ClipData.newRawUri("Listening Archive", uri)
    }
    context.startActivity(Intent.createChooser(intent, tr("sidebar_poster_share_title", "分享听歌海报")))
}
