package btm.m.auraplayer.playback

import android.content.Context

enum class StreamQuality(val level: String) { STANDARD("standard"), HIGHER("higher"), HIGH("exhigh"), LOSSLESS("lossless"), HIRES("hires"), SPATIAL("jyeffect"), SURROUND("sky"), DOLBY("dolby"), VIVID("vivid"), MASTER("jymaster") }
enum class LyricTranslationSource { LLM, NETWORK }

internal const val DEFAULT_PLAYBACK_SPEED = 1f
internal val PLAYBACK_SPEED_RANGE = .01f..5f
internal val PLAYBACK_SPEED_PRESETS = listOf(.5f, .75f, DEFAULT_PLAYBACK_SPEED, 1.5f, 2f, 3f)

/** Kept separate from appearance/library preferences; shared with the playback service. */
class PlaybackPreferences(context: Context) {
    companion object {
        const val CELLULAR_QUALITY_FOLLOW = "follow"
        const val DEFAULT_AUDIO_CACHE_MAX_MB = 2048
        val AUDIO_CACHE_LIMIT_OPTIONS_MB = listOf(512, 1024, 2048, 4096, 8192)
    }

    private val prefs = context.getSharedPreferences("aura.playback", Context.MODE_PRIVATE)
    private val bootCount = android.provider.Settings.Global.getInt(context.contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1)
    var quality: StreamQuality
        get() = StreamQuality.entries.firstOrNull { it.level == prefs.getString("quality", "standard") } ?: StreamQuality.STANDARD
        set(value) { prefs.edit().putString("quality", value.level).apply() }
    var neteaseQuality: StreamQuality
        get() {
            val raw = prefs.getString("netease_quality", null) ?: prefs.getString("quality", StreamQuality.STANDARD.level)
            return StreamQuality.entries.firstOrNull { it.level == raw } ?: StreamQuality.STANDARD
        }
        set(value) { prefs.edit().putString("netease_quality", value.level).putString("quality", value.level).apply() }
    var qqQuality: StreamQuality
        get() = StreamQuality.entries.firstOrNull { it.level == prefs.getString("qq_quality", StreamQuality.STANDARD.level) }
            ?: StreamQuality.STANDARD
        set(value) { prefs.edit().putString("qq_quality", value.level).apply() }
    var kugouQuality: StreamQuality
        get() = StreamQuality.entries.firstOrNull { it.level == prefs.getString("kugou_quality", StreamQuality.STANDARD.level) }
            ?: StreamQuality.STANDARD
        set(value) { prefs.edit().putString("kugou_quality", value.level).apply() }

    fun defaultQualityFor(isQq: Boolean): StreamQuality = if (isQq) qqQuality else neteaseQuality
    fun defaultQualityFor(provider: String): StreamQuality = when (provider) {
        "qq" -> qqQuality
        "kugou" -> kugouQuality
        else -> neteaseQuality
    }
    /** Maximum stream quality allowed on metered (cellular) networks; null means follow [quality]. */
    var cellularQuality: StreamQuality?
        get() {
            val raw = prefs.getString("cellular_quality", StreamQuality.STANDARD.level)
            if (raw == CELLULAR_QUALITY_FOLLOW) return null
            return StreamQuality.entries.firstOrNull { it.level == raw } ?: StreamQuality.STANDARD
        }
        set(value) {
            prefs.edit().putString("cellular_quality", value?.level ?: CELLULAR_QUALITY_FOLLOW).apply()
        }
    var wifiOnlyMotionCover: Boolean
        get() = prefs.getBoolean("wifi_only_motion_cover", true)
        set(value) { prefs.edit().putBoolean("wifi_only_motion_cover", value).apply() }
    var audioCacheMaxMb: Int
        get() = prefs.getInt("audio_cache_max_mb", DEFAULT_AUDIO_CACHE_MAX_MB).coerceIn(512, 8192)
        set(value) { prefs.edit().putInt("audio_cache_max_mb", value.coerceIn(512, 8192)).apply() }

    fun effectiveQuality(requested: StreamQuality, metered: Boolean): StreamQuality {
        if (!metered) return requested
        val cap = cellularQuality ?: return requested
        return if (requested.ordinal <= cap.ordinal) requested else cap
    }
    var translation: Boolean
        get() = prefs.getBoolean("translation", true)
        set(value) { prefs.edit().putBoolean("translation", value).apply() }
    var translationSource: LyricTranslationSource
        get() = LyricTranslationSource.entries.firstOrNull { it.name == prefs.getString("translation_source", "LLM") }
            ?: LyricTranslationSource.LLM
        set(value) { prefs.edit().putString("translation_source", value.name).apply() }
    var pronunciation: Boolean
        get() = prefs.getBoolean("pronunciation", true)
        set(value) { prefs.edit().putBoolean("pronunciation", value).apply() }
    internal var bluetoothLyricsEnabled: Boolean
        get() = prefs.getBoolean("bluetooth_lyrics_enabled", false)
        set(value) { prefs.edit().putBoolean("bluetooth_lyrics_enabled", value).apply() }
    val speed: Float
        get() = prefs.getFloat("speed", DEFAULT_PLAYBACK_SPEED)
            .takeIf { it in PLAYBACK_SPEED_RANGE } ?: DEFAULT_PLAYBACK_SPEED
    internal val customSpeed: Float
        get() = prefs.getFloat("custom_speed", DEFAULT_PLAYBACK_SPEED)
            .takeIf { it in PLAYBACK_SPEED_RANGE } ?: DEFAULT_PLAYBACK_SPEED
    internal val usesCustomSpeed: Boolean
        get() = prefs.getBoolean("use_custom_speed", speed !in PLAYBACK_SPEED_PRESETS)

    internal fun setSpeed(value: Float, custom: Boolean) {
        prefs.edit().putFloat("speed", value).putBoolean("use_custom_speed", custom).apply {
            if (custom) putFloat("custom_speed", value)
        }.apply()
    }
    var sleepDeadline: Long
        get() = if (prefs.getInt("sleepBootCount", -2) == bootCount) prefs.getLong("sleepDeadline", 0L) else 0L
        set(value) { prefs.edit().putLong("sleepDeadline", value).putInt("sleepBootCount", bootCount).apply() }
    var sleepMinutes: Int
        get() = prefs.getInt("sleepMinutes", 0)
        set(value) { prefs.edit().putInt("sleepMinutes", value).apply() }
}


data class StreamInfo(val level: String, val codec: String, val bitrate: Int, val sampleRate: Int, val bits: Int = 0, val isTrial: Boolean = false)
data class CloudQuality(val quality: StreamQuality, val audio: AudioDetails)
data class DownloadSource(val url: String, val codec: String, val quality: StreamQuality)
object PlaybackStreams {
    val records = java.util.concurrent.ConcurrentHashMap<Long, StreamInfo>()
    val qqRecords = java.util.concurrent.ConcurrentHashMap<String, StreamInfo>()
    val kugouRecords = java.util.concurrent.ConcurrentHashMap<String, StreamInfo>()
    val kugouQualities = java.util.concurrent.ConcurrentHashMap<String, List<CloudQuality>>()

    fun forSong(song: btm.m.auraplayer.data.Song): StreamInfo? {
        if (song.provider == btm.m.auraplayer.data.PROVIDER_QQ) {
            val mid = song.uri.substringAfter("aura://qqmusic/", "").substringBefore('?').trim('/')
            return if (mid.isNotEmpty()) qqRecords[mid] else null
        }
        if (song.provider == btm.m.auraplayer.feature.kugou.PROVIDER_KUGOU) {
            val hash = song.uri.substringAfter("aura://kugou/", "").substringBefore('?').trim('/')
            return if (hash.isNotEmpty()) kugouRecords[hash] else null
        }
        return if (song.cloud) records[song.id] else null
    }
}
