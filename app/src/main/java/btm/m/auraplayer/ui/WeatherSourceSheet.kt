package btm.m.auraplayer.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.location.LocationManager
import android.os.CancellationSignal
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.KeyboardType
import btm.m.auraplayer.data.*
import kotlinx.coroutines.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.Text as MochiText
import ui.feice.mochi.theme.MochiTheme
import kotlin.coroutines.resume

@SuppressLint("MissingPermission")
private suspend fun approximatePlace(context: Context): WeatherPlace? = withTimeoutOrNull(12_000L) {
    val manager = context.getSystemService(LocationManager::class.java) ?: return@withTimeoutOrNull null
    val provider = listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER)
        .firstOrNull { manager.isProviderEnabled(it) } ?: return@withTimeoutOrNull null
    suspendCancellableCoroutine { continuation ->
        val cancel = CancellationSignal()
        continuation.invokeOnCancellation { cancel.cancel() }
        manager.getCurrentLocation(provider, cancel, context.mainExecutor) { location ->
            continuation.resume(location?.let { WeatherPlace.of(it.latitude, it.longitude) })
        }
    }
}

internal fun WeatherPlace.display() = name.ifBlank { "$latitude, $longitude" }

@Composable
private fun WeatherNote(text: String) {
    MochiText(text, style = MochiTheme.textStyles.bodyMedium, color = MochiTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 12.dp))
}

@Composable
internal fun WeatherLocationPage(repository: WeatherRepository, source: WeatherSource, update: (WeatherSource) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var cities by remember { mutableStateOf(emptyList<WeatherPlace>()) }
    var error by remember { mutableStateOf("") }
    val failed = tr("weather_location_error", "无法定位，请开启定位权限或搜索城市")
    val pick: (WeatherPlace?) -> Unit = { place ->
        update(source.copy(place = place))
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) error = failed
        else scope.launch {
            busy = true
            try {
                val place = approximatePlace(context)
                if (place == null) error = failed else pick(place)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = failed
            } finally {
                busy = false
            }
        }
    }
    AuraSheetListCard {
        MochiSheetListRow(tr("weather_locate", "使用大致位置"), enabled = !busy,
            subtitle = tr("weather_privacy", "仅定位一次。天气服务会收到保留两位小数的经纬度。"),
            onClick = { permission.launch(Manifest.permission.ACCESS_COARSE_LOCATION) })
    }
    AuraSheetListCard {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            MochiFormField(query, { query = it.take(100); cities = emptyList(); error = "" },
                label = tr("weather_city", "城市或纬度, 经度"), singleLine = true, enabled = !busy)
            val pair = query.replace('，', ',').split(',').map { it.trim().toDoubleOrNull() }
            val coords = if (pair.size == 2) WeatherPlace.of(pair[0] ?: Double.NaN, pair[1] ?: Double.NaN) else null
            MochiButton(modifier = Modifier.fillMaxWidth(), enabled = !busy && query.isNotBlank(), onClick = {
                if (coords != null) pick(coords)
                else if (pair.size == 2 && pair.any { it != null }) error = tr("weather_bad_coords", "请检查纬度和经度范围")
                else scope.launch {
                    busy = true
                    error = ""
                    try {
                        cities = repository.search(source, query, I18n.language)
                        if (cities.isEmpty()) error = tr("weather_no_city", "未找到城市，请换个名称")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        error = tr("weather_search_error", "搜索失败，可输入坐标或更换城市接口")
                    } finally {
                        busy = false
                    }
                }
            }) {
                MochiText(when {
                    busy -> tr("loading", "加载中…")
                    coords != null -> tr("weather_use_coords", "使用坐标")
                    else -> tr("weather_find", "搜索城市")
                })
            }
        }
    }
    if (error.isNotEmpty()) WeatherNote(error)
    if (cities.isNotEmpty()) AuraSheetListCard {
        cities.forEach { city ->
            MochiSheetListRow(city.display(), enabled = !busy, checked = source.place == city, onClick = { pick(city) })
        }
    }
    if (source.place != null) AuraSheetListCard {
        MochiSheetListRow(tr("weather_remove", "清除地点并切换到分时"), destructive = true,
            enabled = !busy, onClick = { pick(null) })
    }
}

@Composable
internal fun WeatherSourcePage(source: WeatherSource, update: (WeatherSource) -> Unit) {
    val uri = LocalUriHandler.current
    val choices = listOf(tr("weather_public", "公共"), tr("weather_personal", "个人密钥"), tr("custom", "自定义"))
    val initial = when {
        source.search != CITY_SEARCH -> 2
        source.forecast == CUSTOMER_FORECAST -> 1
        source.forecast == PUBLIC_FORECAST && source.key.isEmpty() -> 0
        else -> 2
    }
    var mode by remember { mutableIntStateOf(initial) }
    val forms = remember {
        mutableStateListOf(WeatherSource(source.place), WeatherSource(source.place, CUSTOMER_FORECAST),
            WeatherSource(source.place)).apply { set(initial, source) }
    }
    val form = forms[mode]
    AuraSheetListCard {
        choices.forEachIndexed { index, label ->
            MochiSheetListRow(label, checked = index == mode, onClick = { mode = index })
        }
    }
    if (mode == 0) WeatherNote(tr("weather_terms", "公共接口供非商业使用。播放页显示时每 30 分钟更新，受服务配额限制。"))
    if (mode == 2) WeatherNote(tr("weather_protocol", "使用兼容 Open-Meteo 的 HTTPS 完整接口地址，不含查询参数。密钥仅发送至天气接口。"))
    if (mode != 0) AuraSheetListCard {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (mode == 2) {
                MochiFormField(form.forecast, { forms[mode] = form.copy(forecast = it.trim(), key = "") },
                    label = tr("weather_endpoint", "天气接口"), singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                MochiFormField(form.search, { forms[mode] = form.copy(search = it.trim()) },
                    label = tr("weather_city_endpoint", "城市接口"), singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            }
            MochiFormField(form.key, { forms[mode] = form.copy(key = it.trim()) },
                label = if (mode == 1) tr("weather_key", "Open-Meteo 密钥") else tr("weather_optional", "密钥（可选）"),
                secure = true, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
        }
    }
    if (!form.valid && mode == 2) WeatherNote(tr("weather_invalid_url", "请输入有效的 HTTPS 接口地址，去掉查询参数和片段"))
    MochiButton(modifier = Modifier.fillMaxWidth(), enabled = form.valid, onClick = { update(form) }) {
        MochiText(tr("weather_apply", "使用此数据源"))
    }
    AuraSheetListCard {
        MochiSheetListRow(tr("weather_credits", "天气数据由 Open-Meteo 提供"), chevron = true,
            onClick = { runCatching { uri.openUri("https://open-meteo.com/") } })
        MochiSheetListRow(tr("weather_geonames", "城市数据来自 GeoNames"), chevron = true,
            onClick = { runCatching { uri.openUri("https://www.geonames.org/") } })
    }
}
