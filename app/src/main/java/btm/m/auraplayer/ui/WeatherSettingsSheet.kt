package btm.m.auraplayer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import btm.m.auraplayer.AuraApplication
import btm.m.auraplayer.data.*
import btm.m.auraplayer.playback.*
import btm.m.auraplayer.ui.player.CatalogNowPlayingBackground
import btm.m.auraplayer.ui.player.CustomWeatherOverlay
import btm.m.auraplayer.ui.player.rainContact
import btm.m.auraplayer.ui.player.rememberCatalogPlayerThemeTokens
import btm.m.auraplayer.ui.player.rememberWeatherScene
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.theme.MiuixTheme
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.basic.MochiSlider
import ui.feice.mochi.basic.Text as MochiText
import ui.feice.mochi.navigation.MochiNavDefaults
import ui.feice.mochi.navigation.MochiNavHost
import ui.feice.mochi.navigation.rememberMochiNavigator
import ui.feice.mochi.shape.MochiRoundedRectangle
import ui.feice.mochi.theme.MochiTheme
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.abs
import kotlin.math.roundToInt

private const val Home = "weather"
private const val Styles = "weather-style"
private const val Rules = "weather-rules"
private const val Conditions = "weather-conditions"
private const val Tuning = "weather-tuning"
private const val Location = "weather-location"
private const val Source = "weather-source"

internal fun WeatherStyle.label() = when (this) {
    WeatherStyle.RAIN -> tr("player_effect_rain", "降雨")
    WeatherStyle.SNOW -> tr("player_effect_snow", "降雪")
    WeatherStyle.SLEET -> tr("player_weather_sleet", "雨夹雪")
    WeatherStyle.DRIZZLE -> tr("weather_drizzle", "细雨")
    WeatherStyle.STORM -> tr("weather_storm", "风暴")
    WeatherStyle.MIST -> tr("weather_mist", "薄雾")
    WeatherStyle.CLOUD -> tr("weather_cloud", "流云")
    WeatherStyle.SUN -> tr("weather_sun", "日光")
    WeatherStyle.STARS -> tr("weather_stars", "星光")
    WeatherStyle.OFF -> tr("player_effect_none", "不显示")
}

internal fun WeatherMode.label() = when (this) {
    WeatherMode.MANUAL -> tr("weather_manual", "手动")
    WeatherMode.CLOCK -> tr("weather_clock", "分时")
    WeatherMode.LIVE -> tr("weather_live", "实况")
}

private fun DayPart.label() = when (this) {
    DayPart.DAWN -> tr("weather_dawn", "清晨")
    DayPart.DAY -> tr("weather_day", "白天")
    DayPart.DUSK -> tr("weather_dusk", "傍晚")
    DayPart.NIGHT -> tr("weather_night", "夜间")
}

private fun Sky.label() = when (this) {
    Sky.CLEAR -> tr("weather_clear", "晴天")
    Sky.CLOUD -> tr("weather_cloudy", "多云")
    Sky.FOG -> tr("weather_fog", "雾天")
    Sky.STORM -> tr("weather_thunder", "雷雨")
    else -> style.label()
}

private fun pageTitle(route: String) = when (route) {
    Styles -> tr("weather_effect", "天气样式")
    Rules -> tr("weather_rules", "分时样式")
    Conditions -> tr("weather_condition", "天气状况")
    Tuning -> tr("weather_tuning", "效果微调")
    Location -> tr("weather_place", "天气地点")
    Source -> tr("weather_source", "天气数据源")
    else -> tr("player_effect_weather", "天气")
}

@Composable
private fun WeatherPreview(artwork: String, config: NowPlayingConfig, settings: WeatherSettings, active: Boolean, part: DayPart) {
    val dark = config.resolveDarkTheme(MiuixTheme.colorScheme.surface.luminance() < .5f)
    Box(Modifier.fillMaxWidth().heightIn(min = 132.dp, max = 210.dp).aspectRatio(2.1f)
        .clip(MochiRoundedRectangle(26.dp))) {
        CatalogNowPlayingBackground(artwork, config, fallbackDarkSurface = dark, forceHeroSurface = dark,
            modifier = Modifier.matchParentSize(), previewFullBackground = true)
        val surface = rememberCatalogPlayerThemeTokens(artwork, config, dark, dark).surface
        val scene = rememberWeatherScene(settings, active, dark, part, surface)
        CustomWeatherOverlay(scene)
        Artwork(
            uri = artwork,
            modifier = Modifier.align(Alignment.Center).fillMaxHeight(.72f).aspectRatio(1f)
                .rainContact(corner = 12.dp, cover = true, scene = scene),
            cornerRadius = 12.dp,
        )
        CustomWeatherOverlay(scene, foreground = true)
    }
}


@Composable
internal fun WeatherSettingsSheet(
    show: Boolean,
    config: NowPlayingConfig,
    artwork: String,
    onDismiss: () -> Unit,
    onConfirm: (WeatherSettings) -> Unit,
) {
    val navigator = rememberMochiNavigator(Home)
    var saving by remember { mutableStateOf(false) }
    AuraMochiSheet(
        show = show, onDismissRequest = onDismiss, initiallyExpanded = true,
        navigator = navigator, expandForChild = navigator.canPop, dismissEnabled = !saving,
        onDismissFinished = { navigator.popTo(0) },
    ) {
        val repository = (LocalContext.current.applicationContext as AuraApplication).weather
        val scope = rememberCoroutineScope()
        var draft by remember { mutableStateOf(config.weatherSettings.copy(enabled = true)) }
        var source by remember { mutableStateOf<WeatherSource?>(null) }
        var result by remember(source, draft.mode) { mutableStateOf<WeatherResult?>(null) }
        var refresh by remember(source, draft.mode) { mutableIntStateOf(0) }
        var saveFailed by remember { mutableStateOf(false) }
        val live = draft.mode == WeatherMode.LIVE
        LaunchedEffect(live) { if (live && source == null) source = repository.load() }
        LaunchedEffect(live, source, refresh) {
            result = null
            val selected = source ?: return@LaunchedEffect
            if (live && selected.place != null && selected.valid) result = repository.fetch(selected, refresh > 0)
        }
        val selected = source
        val report = result?.report.takeIf { live }
        val part = DayPart.at(ZonedDateTime.now(report?.zone ?: ZoneId.systemDefault()).hour)
        val style = if (draft.mode == WeatherMode.MANUAL) draft.style else draft.effect(part, report?.sky)
        var condition by remember { mutableStateOf(Sky.CLEAR) }
        var period by remember { mutableStateOf(part) }
        val sky = condition.takeIf { live }
        val manual = draft.mode == WeatherMode.MANUAL
        val surface = LocalAuraSheetBackground.current
        val save: () -> Unit = {
            saving = true
            scope.launch {
                try {
                    if (selected != null && selected != repository.source.value) repository.save(selected)
                    onConfirm(draft)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    saveFailed = true
                } finally {
                    saving = false
                }
            }
        }
        MochiNavHost(navigator, modifier = Modifier.fillMaxSize(),
            spec = MochiNavDefaults.spec(pushBackdrop = surface), windowGlass = false,
        ) { page ->
            val back: () -> Unit = { if (navigator.current == page && !saving) navigator.pop() }
            val push: (String) -> Unit = { if (navigator.current == page && !saving) navigator.push(it) }
            val editingRule = !manual && (page == Styles || page == Rules)
            val previewStyle = if (editingRule) draft.effect(period, sky) else style
            AuraMochiSheetScaffold(
                modifier = Modifier.fillMaxSize().background(surface),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                header = {
                    AuraMochiSheetHeader(
                        title = pageTitle(page), onClose = onDismiss, onBack = back.takeUnless { page == Home },
                        onConfirm = save.takeIf { page == Home }, closeEnabled = !saving,
                        confirmEnabled = !saving && (!live || (selected?.place != null && selected.valid)),
                    )
                },
            ) {
                if (page == Home || page == Rules || page == Styles || page == Tuning) {
                    WeatherPreview(artwork, config, draft.copy(style = previewStyle), show && navigator.current == page,
                        if (editingRule) period else part)
                }
                when (page) {
                    Home -> {
                        if (saveFailed) MochiText(tr("weather_save_error", "无法保存天气设置，请重试"))
                        AuraSheetListCard {
                            WeatherMode.entries.forEach { mode ->
                                MochiSheetListRow(mode.label(), checked = draft.mode == mode,
                                    onClick = { draft = draft.copy(mode = mode) })
                            }
                        }
                        if (live && selected != null) {
                            LiveWeatherCard(selected, result, push) { refresh++ }
                        }
                        AuraSheetListCard {
                            val target = if (manual) Styles else Rules
                            MochiSheetListRow(pageTitle(target), chevron = true,
                                value = if (manual) style.label() else part.label() + " · " + style.label(),
                                onClick = {
                                    period = part
                                    condition = report?.sky ?: Sky.CLEAR
                                    push(target)
                                })
                            MochiSheetListRow(pageTitle(Tuning), chevron = true,
                                onClick = { push(Tuning) })
                        }
                    }
                    Styles -> AuraSheetListCard {
                        WeatherStyle.entries.forEach { effect ->
                            if (!manual || effect != WeatherStyle.OFF) {
                                MochiSheetListRow(effect.label(), checked = effect == previewStyle,
                                    onClick = {
                                        if (manual) draft = draft.copy(style = effect)
                                        else {
                                            val key = period.ruleKey(sky)
                                            val rules = if (effect == period.defaultFor(sky)) draft.rules - key
                                                else draft.rules + (key to effect)
                                            draft = draft.copy(rules = rules)
                                        }
                                    })
                            }
                        }
                    }
                    Rules -> {
                        if (live) AuraSheetListCard {
                            MochiSheetListRow(pageTitle(Conditions), value = condition.label(), chevron = true,
                                onClick = { push(Conditions) })
                        }
                        AuraSheetListCard {
                            DayPart.entries.forEach { slot ->
                                val effect = draft.effect(slot, sky)
                                MochiSheetListRow(slot.label(), subtitle = slot.hours,
                                    // Mochi aligns value with the title when a subtitle is present.
                                    trailing = {
                                        MochiText(
                                            effect.label(),
                                            modifier = Modifier.widthIn(max = 168.dp),
                                            style = MochiTheme.textStyles.subhead,
                                            color = MochiTheme.colorScheme.onSurfaceVariant,
                                        )
                                    },
                                    chevron = true,
                                    onClick = { period = slot; push(Styles) })
                            }
                        }
                        val keys = DayPart.entries.map { it.ruleKey(sky) }.toSet()
                        ResetWeatherButton(keys.any { it in draft.rules }) { draft = draft.copy(rules = draft.rules - keys) }
                    }
                    Conditions -> AuraSheetListCard {
                        Sky.entries.forEach { item ->
                            MochiSheetListRow(item.label(), checked = item == condition,
                                onClick = { condition = item; back() })
                        }
                    }
                    Tuning -> WeatherTuning(draft) { draft = it }
                    Location -> if (selected != null) WeatherLocationPage(repository, selected) {
                        if (navigator.current == Location) {
                            source = it
                            if (it.place == null) draft = draft.copy(mode = WeatherMode.CLOCK)
                            back()
                        }
                    }
                    Source -> if (selected != null) WeatherSourcePage(selected) { source = it; back() }
                }
            }
        }
    }
}

@Composable
private fun LiveWeatherCard(selected: WeatherSource, result: WeatherResult?, push: (String) -> Unit, refresh: () -> Unit) {
    val report = result?.report
    AuraSheetListCard {
        MochiSheetListRow(pageTitle(Location), subtitle = selected.place?.display() ?: tr("weather_choose", "选择城市或使用大致位置"),
            chevron = true, onClick = { push(Location) })
        if (selected.place != null) {
            val status = when (result?.failure) {
                WeatherFailure.LIMIT -> tr("weather_limit", "请求已达上限，可更换数据源")
                WeatherFailure.AUTH -> tr("weather_auth", "请检查数据源和密钥")
                WeatherFailure.NETWORK -> tr("weather_network", "天气暂时不可用")
                null -> null
            }
            val summary = listOfNotNull(report?.sky?.label(), report?.temperature?.let { "$it °C" }, status,
                if (status == null) null else if (report == null) tr("weather_fallback", "使用分时样式")
                else tr("weather_cached", "使用上次实况")).joinToString(" · ")
            MochiSheetListRow(tr("weather_current", "当前天气"), subtitle = summary.ifBlank { null },
                loading = result == null,
                value = if (report == null && result != null && result.failure != WeatherFailure.LIMIT) tr("refresh", "刷新") else null,
                enabled = result != null && result.failure != WeatherFailure.LIMIT,
                onClick = refresh)
        }
        val official = selected.forecast == PUBLIC_FORECAST || selected.forecast == CUSTOMER_FORECAST
        MochiSheetListRow(pageTitle(Source), value = if (official) tr("weather_brand", "Open-Meteo") else tr("custom", "自定义"),
            chevron = true, onClick = { push(Source) })
    }
}


@Composable
private fun ResetWeatherButton(enabled: Boolean, reset: () -> Unit) {
    MochiButton(onClick = reset, enabled = enabled, modifier = Modifier.fillMaxWidth(), style = MochiButtonStyle.Tonal) {
        MochiText(tr("restore_default_parameters", "恢复默认参数"))
    }
}

@Composable
private fun WeatherTuning(settings: WeatherSettings, change: (WeatherSettings) -> Unit) {
    val defaults = WeatherSettings()
    AuraSheetListCard {
        WeatherSlider(tr("player_weather_density", "密度"), settings.density, 20..300) {
            change(settings.copy(density = it))
        }
        WeatherSlider(tr("weather_motion", "动效速度"), settings.speed, 25..200) {
            change(settings.copy(speed = it))
        }
        val windText = when {
            settings.wind < 0 -> "← ${abs(settings.wind)}%"
            settings.wind > 0 -> "${settings.wind}% →"
            else -> tr("player_weather_calm", "无风")
        }
        WeatherSlider(tr("player_weather_wind", "风向与风力"), settings.wind, -100..100, windText) {
            change(settings.copy(wind = it))
        }
        WeatherSlider(tr("weather_scale", "大小"), settings.size, 50..200) {
            change(settings.copy(size = it))
        }
        WeatherSlider(tr("player_weather_opacity", "不透明度"), settings.opacity, 10..100) {
            change(settings.copy(opacity = it))
        }
    }
    val reset = defaults.copy(enabled = settings.enabled, mode = settings.mode, style = settings.style, rules = settings.rules)
    ResetWeatherButton(settings != reset) { change(reset) }
}

@Composable
private fun WeatherSlider(title: String, value: Int, range: IntRange, text: String = "$value%", onChange: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            MochiText(title, modifier = Modifier.weight(1f), style = MochiTheme.textStyles.body)
            MochiText(text, style = MochiTheme.textStyles.bodyMedium, color = MochiTheme.colorScheme.onSurfaceVariant)
        }
        MochiSlider(value = value.toFloat(), onValueChange = { onChange(it.roundToInt()) },
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = title },
            valueRange = range.first.toFloat()..range.last.toFloat())
    }
}
