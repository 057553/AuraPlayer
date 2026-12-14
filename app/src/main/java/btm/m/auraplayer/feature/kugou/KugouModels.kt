package btm.m.auraplayer.feature.kugou

import btm.m.auraplayer.data.CloudPlaylist
import btm.m.auraplayer.data.Song
import btm.m.auraplayer.data.SongArtist
import btm.m.auraplayer.playback.CloudQuality
import btm.m.auraplayer.playback.AudioDetails
import btm.m.auraplayer.playback.StreamQuality
import org.json.JSONArray
import org.json.JSONObject

const val PROVIDER_KUGOU = "kugou"

val Song.isKugou: Boolean get() = cloud && provider == PROVIDER_KUGOU

/** `aura://kugou/<hash>?album_audio_id=…` → hash. */
fun Song.kugouHash(): String = uri.substringAfter("aura://kugou/", "").substringBefore('?').substringBefore('/').trim()

fun Song.kugouAlbumAudioId(): Long =
    uri.substringAfter("album_audio_id=", "").substringBefore('&').toLongOrNull() ?: 0L

internal object KugouJson {

    /**
     * Nickname-shaped text: KuGou sometimes hands back the name as a hex dump of its UTF-16 units
     * (`"006b0067006f..."`, occasionally with a NUL or U+FFFD shoved in front of each group), and
     * sometimes as `\uXXXX` escapes. Normalise both, then strip control characters.
     */
    fun name(item: JSONObject, vararg keys: String): String {
        val raw = str(item, *keys)
        if (raw.isEmpty()) return ""
        val stripped = buildString(raw.length) {
            raw.forEach { char -> if (char.code >= 0x20 && char != '\uFFFD') append(char) }
        }
        val text = unescape(stripped).trim()
        if (text.length >= 8 && text.length % 4 == 0 && text.all { it in "0123456789abcdefABCDEF" }) {
            val decoded = buildString(text.length / 4) {
                var i = 0
                while (i < text.length) {
                    append(text.substring(i, i + 4).toInt(16).toChar())
                    i += 4
                }
            }
            if (decoded.all { it.code in 0x20..0xFFFF }) return decoded.trim()
        }
        return text
    }

    fun str(item: JSONObject, vararg keys: String): String {
        for (key in keys) {
            val value = item.opt(key)
            if (value == null || value == JSONObject.NULL) continue
            val text = value.toString().trim()
            if (text.isNotEmpty() && text != "null" && text != "0") return unescape(text)
        }
        return ""
    }

    /**
     * Some profile fields arrive already escaped (`\u006b\u0067\u006f…`), so the nickname renders as
     * literal backslash sequences. Decode one pass, leaving real backslashes alone.
     */
    fun unescape(text: String): String {
        if (!text.contains("\\u") && !text.contains("\\U")) return text
        val out = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            if (text[i] == '\\' && i + 5 < text.length && (text[i + 1] == 'u' || text[i + 1] == 'U')) {
                val code = text.substring(i + 2, i + 6).toIntOrNull(16)
                if (code != null) {
                    out.append(code.toChar())
                    i += 6
                    continue
                }
            }
            out.append(text[i])
            i++
        }
        return out.toString()
    }

    fun long(item: JSONObject, vararg keys: String): Long {
        for (key in keys) {
            val value = item.opt(key) ?: continue
            val number = when (value) {
                is Number -> value.toLong()
                is String -> value.toLongOrNull()
                else -> null
            }
            if (number != null && number != 0L) return number
        }
        return 0L
    }

    fun obj(item: JSONObject, vararg keys: String): JSONObject? {
        for (key in keys) item.optJSONObject(key)?.let { return it }
        return null
    }

    /** KuGou nests song arrays under different names per endpoint; all of them are lists of objects. */
    fun array(root: JSONObject, vararg keys: String): JSONArray? {
        for (key in keys) root.optJSONArray(key)?.let { return it }
        val data = root.optJSONObject("data")
        if (data != null) for (key in keys) data.optJSONArray(key)?.let { return it }
        return null
    }

    fun dataArray(root: JSONObject): JSONArray? =
        root.optJSONArray("data") ?: root.optJSONObject("data")?.optJSONArray("lists")

    fun cover(raw: String): String {
        if (raw.isBlank()) return ""
        var url = raw.replace("{size}", "480").replace("\\/", "/")
        if (url.startsWith("http://")) url = "https://" + url.removePrefix("http://")
        return url
    }
}

/**
 * Maps one KuGou song object to Aura's [Song].
 *
 * `album_audio_id` is the modern handle the tracker wants next to the hash, so it doubles as the
 * stable id and travels in the uri. `timelength` is milliseconds on every endpoint observed, but a
 * `< 10000` value is treated as seconds because a few legacy lists still answer in seconds.
 */
internal fun parseKugouSong(item: JSONObject): Song? {
    val hash = KugouJson.str(item, "hash", "FileHash", "filehash").lowercase()
    if (hash.isBlank()) return null
    val title = KugouJson.str(item, "songname", "SongName", "filename", "audio_name", "name")
        .ifBlank { "未知歌曲" }
    val artist = KugouJson.str(item, "singername", "SingerName", "author_name", "singer")
    val album = KugouJson.str(item, "albumname", "AlbumName", "album_name")
    val albumAudioId = KugouJson.long(item, "album_audio_id", "AlbumAudioID", "mixsongid", "EMixSongID")
    val audioId = KugouJson.long(item, "audio_id", "Audioid", "audioId")
    val rawDuration = KugouJson.long(item, "timelength", "Duration", "duration", "timeLength")
    val duration = when {
        rawDuration <= 0L -> 0L
        rawDuration < 10_000L -> rawDuration * 1000L
        else -> rawDuration
    }
    val artwork = KugouJson.cover(
        KugouJson.str(item, "img", "Image", "image", "album_img", "cover")
            .ifBlank { KugouJson.obj(item, "trans_param")?.let { KugouJson.str(it, "union_cover", "cover") }.orEmpty() },
    )
    val albumId = KugouJson.long(item, "album_id", "AlbumID", "albumid")
    val artistId = KugouJson.long(item, "author_id", "AuthorId", "singerid")
    val payType = KugouJson.long(item, "pay_type", "PayType", "privilege", "Privilege")
    val vip = KugouJson.long(item, "is_vip", "vip") > 0L || payType > 0L
    val id = albumAudioId.takeIf { it > 0L } ?: audioId.takeIf { it > 0L } ?: hash.hashCode().toLong()
    val artists = artist.split('/', '、', '&')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .map { SongArtist(0L, it) }
    return Song(
        id = id,
        title = title,
        artist = artist.ifBlank { "未知歌手" },
        album = album,
        albumId = albumId,
        artistId = artistId,
        duration = duration,
        uri = "aura://kugou/$hash?album_audio_id=$albumAudioId",
        artwork = artwork,
        cloud = true,
        provider = PROVIDER_KUGOU,
        artists = artists,
        vip = vip,
        albumRemoteId = albumId.takeIf { it > 0L }?.toString().orEmpty(),
    )
}

internal fun parseKugouSongs(array: JSONArray?): List<Song> {
    if (array == null) return emptyList()
    val seen = HashSet<String>()
    return buildList {
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val song = parseKugouSong(item) ?: continue
            if (seen.add(song.uri)) add(song)
        }
    }
}

/**
 * Playlists carry `global_collection_id` (a string) plus a numeric `specialid`; the string is what
 * the track endpoint wants, so it is kept in `remoteId` while `id` stays the stable numeric key.
 */
internal fun parseKugouPlaylists(array: JSONArray?, providerFallback: List<Song> = emptyList()): List<CloudPlaylist> {
    if (array == null) return emptyList()
    return buildList {
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val globalId = KugouJson.str(item, "global_collection_id", "global_collection_id_str", "gcid")
            val name = KugouJson.str(item, "name", "listname", "specialname", "title")
            if (name.isBlank() && globalId.isBlank()) continue
            val numeric = KugouJson.long(item, "specialid", "listid", "id", "dissid")
            val id = numeric.takeIf { it > 0L } ?: globalId.hashCode().toLong().let { if (it == 0L) 1L else kotlin.math.abs(it) }
            val count = KugouJson.long(item, "count", "songcount", "song_count", "total").toInt()
            val artwork = KugouJson.cover(
                KugouJson.str(item, "imgurl", "pic", "cover", "image", "list_pic")
                    .ifBlank { providerFallback.firstOrNull()?.artwork.orEmpty() },
            )
            add(CloudPlaylist(id, name.ifBlank { "酷狗歌单" }, count, artwork, provider = PROVIDER_KUGOU, remoteId = globalId))
        }
    }
}

/**
 * Stream qualities in KuGou's own vocabulary. `priv_url` answers with every tier the account may
 * use, so the request asks for the full ladder and the response is picked by preference.
 */
internal object KugouQuality {
    private val ORDER = listOf(
        StreamQuality.MASTER,
        StreamQuality.VIVID,
        StreamQuality.SPATIAL,
        StreamQuality.HIRES,
        StreamQuality.LOSSLESS,
        StreamQuality.HIGH,
        StreamQuality.HIGHER,
        StreamQuality.STANDARD,
    )

    /** Tiers the tracker is asked for; the server returns only those the token may have. */
    val REQUEST = listOf("128", "320", "flac", "high", "viper_atmos", "viper_tape", "viper_clear", "super")

    fun requestFor(level: String): String = when (level) {
        "jymaster", "vivid" -> "super"
        "jyeffect", "sky" -> "viper_atmos"
        "dolby" -> "viper_clear"
        "hires" -> "high"
        "lossless" -> "flac"
        "exhigh" -> "320"
        else -> "128"
    }

    fun qualityFor(raw: String?): StreamQuality = when (raw?.lowercase()) {
        "super", "viper_tape", "viper_clear", "viper_atmos", "flac_24bit", "master" -> StreamQuality.MASTER
        "high", "hires", "flac_hi" -> StreamQuality.HIRES
        "flac", "ape" -> StreamQuality.LOSSLESS
        "320", "320k", "hq" -> StreamQuality.HIGH
        "192", "192k" -> StreamQuality.HIGHER
        else -> StreamQuality.STANDARD
    }

    fun codecFor(quality: StreamQuality): String = when (quality) {
        StreamQuality.LOSSLESS, StreamQuality.HIRES, StreamQuality.MASTER -> "FLAC"
        StreamQuality.HIGHER -> "OGG"
        else -> "MP3"
    }

    fun bitrateFor(quality: StreamQuality): Int = when (quality) {
        StreamQuality.MASTER, StreamQuality.HIRES, StreamQuality.LOSSLESS -> 999_000
        StreamQuality.HIGH -> 320_000
        StreamQuality.HIGHER -> 192_000
        else -> 128_000
    }

    fun best(urls: List<Pair<String, String>>): Pair<String, String>? = urls.minByOrNull { (quality, _) ->
        ORDER.indexOf(qualityFor(quality)).takeIf { it >= 0 } ?: ORDER.size
    }

    fun cloudQualities(available: List<String>): List<CloudQuality> = available.mapNotNull { raw ->
        val quality = qualityFor(raw)
        CloudQuality(quality, AudioDetails(codecFor(quality), 0, 0, bitrateFor(quality)))
    }.distinctBy { it.quality }
}
