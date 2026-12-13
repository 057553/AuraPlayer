package btm.m.auraplayer.ui.player

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import btm.m.auraplayer.AuraViewModel
import btm.m.auraplayer.AuraApplication
import btm.m.auraplayer.data.creditedArtists
import btm.m.auraplayer.data.isQq
import btm.m.auraplayer.data.netease
import btm.m.auraplayer.data.workshopPluginId
import btm.m.auraplayer.lyrics.*
import btm.m.auraplayer.playback.*
import btm.m.auraplayer.ui.*
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Album2
import top.yukonga.miuix.kmp.icon.symbol.AppRecording
import top.yukonga.miuix.kmp.icon.symbol.ContactsCircle
import top.yukonga.miuix.kmp.icon.symbol.EditSubtitle
import top.yukonga.miuix.kmp.icon.symbol.File
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.icon.symbol.Merge
import top.yukonga.miuix.kmp.icon.symbol.SearchDevice
import top.yukonga.miuix.kmp.icon.symbol.Timer
import top.yukonga.miuix.kmp.icon.symbol.VolumeUp
import top.yukonga.miuix.kmp.symbol.toImageVector
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.basic.Text as MochiText
import java.util.Locale
import kotlin.math.roundToInt

@Composable
internal fun PlayerActionsSheet(
    model: AuraViewModel,
    show: Boolean,
    appearance: NowPlayingConfig,
    dismiss: () -> Unit,
    openPage: (String) -> Unit,
    closePlayer: () -> Unit,
    onBusy: (Boolean) -> Unit,
    expressive: PlayerExpressiveColors? = null,
) {
    val effectiveExpressive = expressive ?: if (LocalAppUiStyle.current == AppUiStyle.MATERIAL) {
        LocalAuraExpressiveScheme.current?.toPlayerExpressiveColors()
    } else null
    val song = model.current ?: return
    val effects = (LocalContext.current.applicationContext as AuraApplication).effects
    val effectsState by effects.state.collectAsState()
    // Both menus include the actual stream when the catalogue has not arrived yet.
    val levels = model.qualityDetails.ifEmpty { streamQuality(model.streamInfo)?.let(::listOf).orEmpty() }
    var artists by remember(song.key) { mutableStateOf(song.creditedArtists()) }
    var audioInfoOpen by remember(song.key) { mutableStateOf(false) }
    LaunchedEffect(show, song.key) { if (show) artists = model.resolveSongArtists(song) }
    LaunchedEffect(show, song.key) { if (show && song.cloud) model.refreshQualities() }
    LaunchedEffect(show) { onBusy(show); if (!show) audioInfoOpen = false }
    DisposableEffect(Unit) { onDispose { onBusy(false) } }
    AuraActionSheet(
        show = show,
        onDismissRequest = dismiss,
        dismissEnabled = !audioInfoOpen && !model.downloadBusy,
        initiallyExpanded = true,
        contentPadding = PaddingValues(top = 20.dp, bottom = 12.dp),
        spaceShortContent = true,
        containerColor = effectiveExpressive?.surfaceContainerLow ?: Color.Unspecified,
        enableDropdownNavigation = true,
        compactControls = true,
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SheetSongHeader(song, effectiveExpressive)
            SheetActionCard(effectiveExpressive) {
                if (song.cloud) {
                    if (song.netease) {
                        SongDownloadPreference(model, song, show, expressive = effectiveExpressive)
                    }
                    val current = model.streamInfo?.let { stream -> levels.firstOrNull { it.quality.level == stream.level } }
                        ?: levels.firstOrNull { it.quality == model.quality }
                    val summary = current?.let { cloudQualityText(it, model.streamInfo?.takeIf { s -> s.level == it.quality.level }, model.audioFormat, song.isQq) }
                        ?: model.streamInfo?.let { stream -> StreamQuality.entries.firstOrNull { it.level == stream.level }?.let { cloudQualityText(CloudQuality(it, AudioDetails()), stream, model.audioFormat, song.isQq) } }
                        ?: if (model.qualityLoading) tr("loading", "加载中…") else qualityName(model.quality, song.isQq)
                    SheetDropdown(MiuixIcons.Symbol.AppRecording.toImageVector(), tr("select_quality", "选择音质"), summary,
                        DropdownEntry(buildList {
                            if (model.qualityError) add(DropdownItem(tr("quality_retry", "获取音质失败，点击重试"), onClick = model::refreshQualities))
                            addAll(qualityDropdownItems(levels, current?.quality ?: model.quality, { cloudQualityText(it, isQq = song.isQq) }) { model.selectQuality(it.quality) })
                            if (isEmpty()) add(DropdownItem(if (model.qualityLoading) tr("loading", "加载中…") else tr("quality_unavailable", "此歌曲暂无可用音质"), enabled = false))
                        }), expressive = effectiveExpressive)
                }
                SheetActionRow(MiuixIcons.Symbol.VolumeUp.toImageVector(), tr("audio_effects", "音效"), presetName(effectsState.current),
                    expressive = effectiveExpressive) { dismiss(); closePlayer(); openPage("audio_effects") }
            }
            fun openCollectionFromSheet(launch: () -> Unit) {
                dismiss()
                val beforeId = model.activeCollectionId
                launch()
                closePlayer()
                val afterId = model.activeCollectionId
                if (afterId > 0L && (afterId != beforeId || model.collection != null)) {
                    openPage("collection:$afterId")
                }
            }
            SheetActionCard(effectiveExpressive) {
                SheetActionRow(MiuixIcons.Symbol.Album2.toImageVector(), tr("album", "专辑"), song.album, !song.cloud || song.albumId > 0,
                    expressive = effectiveExpressive) {
                    openCollectionFromSheet { model.openSongAlbum(song) }
                }
                if (artists.size > 1) {
                    SheetDropdown(MiuixIcons.Symbol.ContactsCircle.toImageVector(), tr("artist", "艺术家"), song.artist,
                        DropdownEntry(artists.map { artist ->
                            DropdownItem(artist.name, enabled = !song.cloud || artist.id > 0,
                                icon = { modifier -> Artwork(artist.artwork, modifier.size(30.dp), circular = true) },
                                onClick = { openCollectionFromSheet { model.openSongArtist(song, artist) } })
                        }), expressive = effectiveExpressive)
                } else SheetActionRow(MiuixIcons.Symbol.ContactsCircle.toImageVector(), tr("artist", "艺术家"), song.artist, !song.cloud || song.artistId > 0,
                    expressive = effectiveExpressive) {
                    openCollectionFromSheet { model.openSongArtist(song) }
                }
                if (song.cloud) {
                    SheetActionRow(
                        MiuixIcons.Symbol.Merge.toImageVector(),
                        tr("production_team", "制作团队"),
                        expressive = effectiveExpressive,
                    ) {
                        model.rememberSongForCredits(song)
                        dismiss()
                        closePlayer()
                        openPage(songCreditsRoute(song))
                    }
                } else {
                    if (song.workshopPluginId == null) {
                        SheetActionRow(MiuixIcons.Symbol.File.toImageVector(), tr("tag_editor", "标签编辑器"),
                            expressive = effectiveExpressive) {
                            dismiss(); closePlayer(); openPage(tagEditorRoute(song))
                        }
                    }
                    SheetActionRow(MiuixIcons.Symbol.Info.toImageVector(), tr("audio_info", "音频信息"),
                        expressive = effectiveExpressive) {
                        audioInfoOpen = true
                    }
                }
            }
            SheetActionCard(effectiveExpressive) {
                val timerEnd = model.sleepTimerEnd
                val timerRunning = model.sleepRemaining > 0
                val albumEnd = tr("sleep_timer_album_end", "当前专辑播完")
                val queueEnd = tr("sleep_timer_queue_end", "当前队列播完")
                SheetDropdown(
                    icon = MiuixIcons.Symbol.Timer.toImageVector(),
                    title = tr("sleep_timer", "定时关闭"),
                    summary = when (timerEnd) {
                        SleepTimerEnd.ALBUM -> albumEnd
                        SleepTimerEnd.QUEUE -> queueEnd
                        null -> if (timerRunning) timerText(model.sleepRemaining) else tr("timer_off", "未开启")
                    },
                    entry = DropdownEntry(buildList {
                        add(DropdownItem(tr("cancel_timer", "取消定时关闭"),
                            selected = !timerRunning && timerEnd == null, onClick = { model.setSleepTimer(0) }))
                        add(DropdownItem(albumEnd, selected = timerEnd == SleepTimerEnd.ALBUM,
                            onClick = { model.setSleepTimerEnd(SleepTimerEnd.ALBUM) }))
                        add(DropdownItem(queueEnd, selected = timerEnd == SleepTimerEnd.QUEUE,
                            onClick = { model.setSleepTimerEnd(SleepTimerEnd.QUEUE) }))
                        for (minutes in listOf(5, 10, 15, 30, 45, 60, 90, 120)) {
                            add(DropdownItem("$minutes ${tr("minutes", "分钟")}",
                                selected = timerRunning && model.playbackPreferences.sleepMinutes == minutes,
                                onClick = { model.setSleepTimer(minutes) }))
                        }
                    }),
                    expressive = effectiveExpressive,
                )
                SheetMultiplierPage(
                    icon = MiuixIcons.Symbol.SearchDevice.toImageVector(),
                    title = tr("playback_speed", "倍速播放"),
                    summary = if (model.usesCustomPlaybackSpeed) multiplierText(model.playbackSpeed) else speedText(model.playbackSpeed),
                    expressive = effectiveExpressive,
                ) {
                    AuraSheetListCard {
                        for (speed in PLAYBACK_SPEED_PRESETS) {
                            MochiSheetListRow(
                                title = speedText(speed),
                                checked = !model.usesCustomPlaybackSpeed && speed == model.playbackSpeed,
                                onClick = { model.changePlaybackSpeed(speed, custom = false) },
                            )
                        }
                        MochiSheetListRow(
                            title = tr("custom", "自定义"),
                            checked = model.usesCustomPlaybackSpeed,
                            onClick = model::selectCustomPlaybackSpeed,
                        )
                    }
                    BlurAnimatedVisibility(model.usesCustomPlaybackSpeed, label = "custom-playback-speed") {
                        var draft by remember(model.playbackSpeed) { mutableFloatStateOf(model.playbackSpeed) }
                        SheetMultiplierCard(
                            title = tr("playback_speed", "倍速播放"),
                            value = draft,
                            range = PLAYBACK_SPEED_RANGE,
                            defaultValue = DEFAULT_PLAYBACK_SPEED,
                            onChange = { draft = it },
                            onChangeFinished = { model.changePlaybackSpeed(draft, custom = true) },
                            onReset = { model.changePlaybackSpeed(DEFAULT_PLAYBACK_SPEED, custom = true) },
                        )
                    }
                }
                if (appearance.lyricSizeInMoreSheet) {
                    SheetMultiplierPage(
                        icon = MiuixIcons.Symbol.EditSubtitle.toImageVector(),
                        title = tr("lyrics_size", "歌词大小"),
                        summary = if (model.usesCustomLyricScale) multiplierText(model.customLyricScale) else lyricSizeLabel(model.lyricSize),
                        expressive = effectiveExpressive,
                    ) {
                        SheetLyricSizePreview(model.playerLyricScale, appearance, effectiveExpressive)
                        AuraSheetListCard {
                            for (size in LyricSize.entries) {
                                MochiSheetListRow(
                                    title = lyricSizeLabel(size),
                                    checked = !model.usesCustomLyricScale && size == model.lyricSize,
                                    onClick = { model.changeLyricSize(size) },
                                )
                            }
                            MochiSheetListRow(
                                title = tr("custom", "自定义"),
                                checked = model.usesCustomLyricScale,
                                onClick = { model.changeCustomLyricScale(model.customLyricScale) },
                            )
                        }
                        BlurAnimatedVisibility(model.usesCustomLyricScale, label = "custom-lyric-size") {
                            SheetMultiplierCard(
                                title = tr("lyrics_size", "歌词大小"),
                                value = model.customLyricScale,
                                range = CUSTOM_LYRIC_SCALE_RANGE,
                                defaultValue = DEFAULT_CUSTOM_LYRIC_SCALE,
                                onChange = model::changeCustomLyricScale,
                                onChangeFinished = {},
                                onReset = { model.changeCustomLyricScale(DEFAULT_CUSTOM_LYRIC_SCALE) },
                            )
                        }
                    }
                }
                MochiSheetListRow(
                    title = tr("view_lyrics", "查看歌词"),
                    leading = { ui.feice.mochi.icons.MochiIonicon("reader", style = ui.feice.mochi.icons.MochiIconStyle.Filled, tint = ui.feice.mochi.theme.MochiTheme.colorScheme.onSurface) },
                    onClick = {
                        model.rememberSongForLyrics(song)
                        dismiss()
                        closePlayer()
                        openPage(btm.m.auraplayer.ui.lyricReaderRoute(song))
                    },
                )
            }
        }
    }
    if (!song.cloud) {
        AudioInfoDialog(
            song = song,
            show = show && audioInfoOpen,
            playingFormat = model.audioFormat.takeIf { model.current?.key == song.key },
            onDismissRequest = { audioInfoOpen = false },
        )
    }

}

@Composable
private fun SheetMultiplierPage(
    icon: ImageVector,
    title: String,
    summary: String,
    expressive: PlayerExpressiveColors?,
    content: @Composable () -> Unit,
) {
    MochiSheetPageLink(
        title = title,
        enabled = true,
        anchor = { onClick, enabled ->
            SheetActionRow(icon, title, summary, enabled = enabled, expressive = expressive, onClick = onClick)
        },
    ) { content() }
}

@Composable
private fun SheetMultiplierCard(
    title: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    defaultValue: Float,
    onChange: (Float) -> Unit,
    onChangeFinished: () -> Unit,
    onReset: () -> Unit,
) {
    AuraSheetListCard {
        Column(Modifier.fillMaxWidth().padding(bottom = 14.dp)) {
            EditableSliderPreference(
                title = title,
                value = value,
                valueText = multiplierText(value),
                valueRange = range,
                steps = 0,
                defaultValue = defaultValue,
                onValueChange = { onChange((it * 100f).roundToInt() / 100f) },
                onValueChangeFinished = onChangeFinished,
            )
            MochiButton(
                onClick = onReset,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                style = MochiButtonStyle.Tonal,
            ) { MochiText(tr("恢复默认数值", "恢复默认数值")) }
        }
    }
}

@Composable
private fun SheetLyricSizePreview(
    scale: Float,
    appearance: NowPlayingConfig,
    expressive: PlayerExpressiveColors?,
) {
    val previewScale = scale * .8f
    val mainScale = previewScale * lyricScaleMultiplier(appearance.mainLyricScalePercent)
    val secondaryScale = previewScale * lyricScaleMultiplier(appearance.bgLyricScalePercent)
    val foreground = expressive?.onSurface ?: sheetForeground()
    val spec = lyricThemeSpec(appearance.lyricTheme)
    AuraSheetListCard {
        Column(
            Modifier.fillMaxWidth()
                .height(168.dp)
                .verticalScroll(rememberScrollState())
                .horizontalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp, androidx.compose.ui.Alignment.CenterVertically),
        ) {
            if (mainScale > 0f) {
                MochiText(
                    tr("lyric_size_preview_original", "「こんな歌あったね」って\n出会いを数えられるように"),
                    color = foreground,
                    style = TextStyle(
                        fontSize = (PLAYER_MAIN_LYRIC_SP * mainScale).sp,
                        lineHeight = (PLAYER_MAIN_LYRIC_SP * mainScale * 1.2f).sp,
                        fontWeight = FontWeight(spec.mainWeight),
                    ),
                )
            }
            if (secondaryScale > 0f) {
                val size = PLAYER_SECONDARY_LYRIC_SP * secondaryScale
                val pronunciation = tr("lyric_size_preview_pronunciation", "“Konna uta atta ne” tte,\ndeai o kazoerareru yō ni")
                val translation = tr("lyric_size_preview_translation", "愿我们能说着「有过这样一首歌呢」\n细数每一次相遇")
                MochiText(
                    text = "$pronunciation\n$translation",
                    color = foreground.copy(alpha = .75f),
                    style = TextStyle(
                        fontSize = size.sp,
                        lineHeight = (size * 1.25f).sp,
                        fontWeight = FontWeight(spec.subWeight),
                    ),
                )
            }
        }
    }
}

internal fun qualityDropdownItems(
    levels: List<CloudQuality>,
    selected: StreamQuality,
    label: (CloudQuality) -> String,
    onSelected: (CloudQuality) -> Unit,
): List<DropdownItem> = levels.map { level ->
    DropdownItem(label(level), selected = level.quality == selected, onClick = { onSelected(level) })
}

internal fun cloudQualityText(value: CloudQuality, stream: StreamInfo? = null, format: androidx.media3.common.Format? = null, isQq: Boolean = false): String {
    var audio = value.audio
    if (stream != null) audio = audio.copy(codec = stream.codec.ifBlank { audio.codec }, sampleRate = stream.sampleRate.takeIf { it > 0 } ?: audio.sampleRate,
        bitrate = stream.bitrate.takeIf { it > 0 } ?: audio.bitrate, bits = stream.bits.takeIf { it > 0 } ?: audio.bits).withFormat(format)
    return buildList {
        add(qualityName(value.quality, isQq)); if (audio.codec.isNotBlank()) add(audio.codec.uppercase())
        val specs = buildList {
            if (audio.sampleRate > 0) add("${java.text.DecimalFormat("0.###").format(audio.sampleRate / 1000.0)} ${tr("khz", "kHz")}")
            if (audio.bits > 0) add("${audio.bits}-${tr("bit", "bit")}")
            if (audio.bitrate > 0) add("${audio.bitrate / 1000}${tr("kbps", "kb/s")}")
        }
        if (specs.isNotEmpty()) add(specs.joinToString(" / "))
    }.joinToString(" · ")
}

internal fun cloudDownloadText(value: CloudQuality, song: btm.m.auraplayer.data.Song): String {
    val bytes = if (value.audio.bitrate > 0 && song.duration > 0)
        value.audio.bitrate.toLong() * song.duration / 1000L / 8L else 0L
    val size = if (bytes > 0) String.format(Locale.US, "%.1f MB", bytes / (1024f * 1024f)) else "—"
    return "${qualityName(value.quality)} · $size"
}
private fun timerText(ms: Long) = "${(ms + 999) / 60_000}:${((ms + 999) / 1000 % 60).toString().padStart(2, '0')}"
private fun speedText(speed: Float) = speed.toString().removeSuffix(".0") + "×"
private fun multiplierText(value: Float) = String.format(Locale.US, "%.2f×", value)
