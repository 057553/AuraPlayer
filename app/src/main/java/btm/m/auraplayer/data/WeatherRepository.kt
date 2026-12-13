package btm.m.auraplayer.data

import android.content.Context
import android.os.SystemClock
import btm.m.auraplayer.playback.Sky
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlin.math.round

internal const val PUBLIC_FORECAST = "https://api.open-meteo.com/v1/forecast"
internal const val CUSTOMER_FORECAST = "https://customer-api.open-meteo.com/v1/forecast"
internal const val CITY_SEARCH = "https://geocoding-api.open-meteo.com/v1/search"

internal data class WeatherPlace(val name: String, val latitude: Double, val longitude: Double) {
    companion object {
        fun of(lat: Double, lon: Double, name: String = ""): WeatherPlace? {
            if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
            return WeatherPlace(name.take(100), round(lat * 100) / 100, round(lon * 100) / 100)
        }
    }
}

internal fun weatherEndpoint(text: String): HttpUrl? = text.trim().toHttpUrlOrNull()?.takeIf {
    it.isHttps && it.username.isEmpty() && it.password.isEmpty() && it.query == null && it.fragment == null
}

internal data class WeatherSource(
    val place: WeatherPlace? = null,
    val forecast: String = PUBLIC_FORECAST,
    val search: String = CITY_SEARCH,
    val key: String = "",
) {
    val valid get() = weatherEndpoint(forecast) != null && weatherEndpoint(search) != null &&
        (forecast != CUSTOMER_FORECAST || key.isNotBlank())

    fun encode() = JSONObject().apply {
        put("forecast", forecast); put("search", search); put("key", key)
        place?.let { put("name", it.name); put("lat", it.latitude); put("lon", it.longitude) }
    }.toString()

    companion object {
        fun decode(raw: String): WeatherSource = runCatching {
            val j = JSONObject(raw)
            WeatherSource(WeatherPlace.of(j.optDouble("lat"), j.optDouble("lon"), j.optString("name")),
                j.getString("forecast"), j.getString("search"), j.optString("key"))
        }.getOrDefault(WeatherSource())
    }
}

internal data class WeatherReport(val sky: Sky, val zone: ZoneId, val temperature: Double?)
internal enum class WeatherFailure { NETWORK, LIMIT, AUTH }
internal data class WeatherResult(val report: WeatherReport?, val failure: WeatherFailure? = null)
private class WeatherRequestError(val reason: WeatherFailure) : Exception()

internal fun parseWeather(json: JSONObject): WeatherReport {
    val current = json.getJSONObject("current")
    return WeatherReport(requireNotNull(Sky.fromCode(current.getInt("weather_code"))),
        ZoneId.of(json.getString("timezone")), current.optDouble("temperature_2m").takeIf { it.isFinite() })
}

internal class WeatherRepository(context: Context) {
    private val storage = SecureSession(context, "aura.weather.source", "aura.weather")
    private val client = OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build()
    private val lock = Mutex()
    private val state = MutableStateFlow<WeatherSource?>(null)
    val source = state.asStateFlow()

    suspend fun load(): WeatherSource = withContext(Dispatchers.IO) {
        lock.withLock { state.value ?: WeatherSource.decode(storage.readKey("source")).also { state.value = it } }
    }

    suspend fun save(source: WeatherSource) = withContext(Dispatchers.IO) {
        require(source.valid)
        lock.withLock {
            storage.saveKey("source", source.encode())
            state.value = source
        }
    }

    private fun get(url: HttpUrl): JSONObject {
        val request = Request.Builder().url(url).build()
        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw WeatherRequestError(when (response.code) {
                429 -> WeatherFailure.LIMIT
                401, 403 -> WeatherFailure.AUTH
                else -> WeatherFailure.NETWORK
            })
            JSONObject(response.peekBody(256 * 1024L).string())
        }
    }

    suspend fun search(source: WeatherSource, query: String, language: String) = withContext(Dispatchers.IO) {
        val url = requireNotNull(weatherEndpoint(source.search)).newBuilder()
            .addQueryParameter("name", query.trim()).addQueryParameter("count", "5")
            .addQueryParameter("language", language).addQueryParameter("format", "json").build()
        val items = get(url).optJSONArray("results")
        List(items?.length()?.coerceAtMost(5) ?: 0) { index ->
            val city = items!!.getJSONObject(index)
            val name = listOf("name", "admin1", "country").map { city.optString(it) }
                .filter { it.isNotBlank() }.distinct().joinToString(" · ")
            WeatherPlace.of(city.optDouble("latitude"), city.optDouble("longitude"), name)
        }.filterNotNull()
    }

    private val requests = Mutex()
    private var cachedSource: WeatherSource? = null
    private var cached = WeatherResult(null)
    private var lastSuccess = 0L
    private var retryAt = 0L

    // Main and rear players share one request. Never reuse a report for a different location or host.
    suspend fun fetch(source: WeatherSource, force: Boolean = false): WeatherResult = withContext(Dispatchers.IO) {
        requests.withLock {
            val place = requireNotNull(source.place)
            val now = SystemClock.elapsedRealtime()
            if (source != cachedSource) {
                cachedSource = source
                cached = WeatherResult(null)
                retryAt = 0
            }
            if (now < retryAt && (!force || cached.failure == WeatherFailure.LIMIT)) return@withLock cached
            val url = requireNotNull(weatherEndpoint(source.forecast)).newBuilder()
                .addQueryParameter("latitude", place.latitude.toString())
                .addQueryParameter("longitude", place.longitude.toString())
                .addQueryParameter("current", "temperature_2m,weather_code").addQueryParameter("timezone", "auto")
            if (source.key.isNotBlank()) url.addQueryParameter("apikey", source.key)
            cached = try {
                val report = parseWeather(get(url.build()))
                lastSuccess = now
                retryAt = now + 30 * 60_000L
                WeatherResult(report)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val failure = (e as? WeatherRequestError)?.reason ?: WeatherFailure.NETWORK
                retryAt = now + (if (failure == WeatherFailure.LIMIT) 60 else 5) * 60_000L
                WeatherResult(cached.report?.takeIf { now - lastSuccess < 3 * 3600_000L }, failure)
            }
            cached
        }
    }
}
