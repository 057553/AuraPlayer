// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.data

import btm.m.auraplayer.audio.DspConfig
import btm.m.auraplayer.audio.DspPreset
import btm.m.auraplayer.audio.PresetCodec
import btm.m.auraplayer.playback.GlowProgressStyle
import btm.m.auraplayer.playback.LyricTheme
import btm.m.auraplayer.playback.PlayerColorTheme
import btm.m.auraplayer.playback.PlayerTheme
import btm.m.auraplayer.playback.WeatherStyle
import org.json.JSONArray
import org.json.JSONObject

enum class WorkshopCategory(val key: String) {
    SOURCE("SOURCE"),
    THEME("THEME"),
    AUDIO("AUDIO"),
    LYRICS("LYRICS"),
    LANGUAGE("LANGUAGE"),
    ;

    companion object {
        fun fromKey(raw: String?): WorkshopCategory =
            entries.firstOrNull { it.key.equals(raw?.trim(), ignoreCase = true) } ?: AUDIO
    }
}

enum class WorkshopSourceProtocol {
    SUBSONIC,
    WEBDAV,
    HTTP_JSON,
    QISHUI_BUILTIN,
    ALIYUN_NAS,
    ;

    companion object {
        fun fromKey(raw: String?): WorkshopSourceProtocol =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: HTTP_JSON
    }
}

data class WorkshopLocalizedText(
    val name: String? = null,
    val summary: String? = null,
    val description: String? = null,
)

data class WorkshopRepoSource(
    val id: String,
    val name: String,
    val url: String,
    val fallbackUrl: String = "",
    val official: Boolean = false,
    val description: String = "",
)

data class WorkshopCloudRepository(
    val id: String,
    val name: String,
    val description: String,
    val homepage: String,
    val maintainer: String,
    val updatedAt: String,
    val plugins: List<WorkshopCloudEntry>,
)

data class WorkshopCloudEntry(
    val id: String,
    val name: String,
    val summary: String,
    val category: WorkshopCategory,
    val version: String,
    val versionCode: Int,
    val author: String,
    val verified: Boolean,
    val sizeBytes: Long,
    val tags: List<String>,
    val manifestPath: String,
    val i18n: Map<String, WorkshopLocalizedText> = emptyMap(),
) {
    fun localizedName(lang: String): String = stripParentheticalSuffix(i18n[lang]?.name?.takeIf { it.isNotBlank() } ?: name)
    fun localizedSummary(lang: String): String = i18n[lang]?.summary?.takeIf { it.isNotBlank() } ?: summary
}

data class WorkshopAudioPresetSpec(
    val id: String,
    val name: String,
    val description: String,
    val config: DspConfig,
) {
    fun toDspPreset(pluginId: String): DspPreset = DspPreset(
        id = "$WORKSHOP_DSP_PREFIX$pluginId:$id",
        name = name,
        description = description,
        config = config,
    )
}

data class WorkshopNowPlayingThemeSpec(
    val playerTheme: PlayerTheme? = null,
    val playerColorTheme: PlayerColorTheme? = null,
    val glowProgressStyle: GlowProgressStyle? = null,
    val lyricTheme: LyricTheme? = null,
    val weatherEnabled: Boolean? = null,
    val weatherStyle: WeatherStyle? = null,
    val weatherDensity: Int? = null,
    val weatherOpacity: Int? = null,
)

data class WorkshopCutoutRingThemeSpec(
    val colorMode: CutoutRingColorMode? = null,
    val customColor: Int? = null,
    val strokeWidthDp: Float? = null,
    val opacityPercent: Int? = null,
    val glowEnabled: Boolean? = null,
)

data class WorkshopThemePayload(
    val nowPlaying: WorkshopNowPlayingThemeSpec? = null,
    val cutoutRing: WorkshopCutoutRingThemeSpec? = null,
)

data class WorkshopLyricsPayload(
    val translationStylePrompt: String? = null,
    val lyricTheme: LyricTheme? = null,
)

data class WorkshopLanguagePayload(
    val locale: String,
    val strings: Map<String, String>,
)

data class WorkshopSourceEndpoints(
    val searchPath: String = "",
    val pagedSearchPath: String = "",
    val streamPath: String = "",
    val coverArtPath: String = "",
    val homePath: String = "",
    val chartsPath: String = "",
    val streamUrlTemplate: String = "",
    val resultPath: String = "",
    val fieldMap: Map<String, String> = emptyMap(),
    val supportedExtensions: List<String> = listOf("flac", "mp3", "m4a", "aac", "ogg", "opus", "wav"),
)

internal data class WorkshopSearchPage(
    val tracks: List<WorkshopTrackResult>,
    val nextOffset: Int? = null,
)

data class WorkshopFeedSection(
    val id: String,
    val title: String,
    val tracks: List<WorkshopTrackResult>,
)

data class WorkshopPlaylistResult(
    val id: String,
    val title: String,
    val subtitle: String,
    val artworkUrl: String,
    val tracks: List<WorkshopTrackResult>,
)

data class WorkshopHomeContent(
    val dailyTracks: List<WorkshopTrackResult> = emptyList(),
    val singleTracks: List<WorkshopTrackResult> = emptyList(),
    val playlists: List<WorkshopPlaylistResult> = emptyList(),
    val charts: List<WorkshopFeedSection> = emptyList(),
)

data class WorkshopSourcePayload(
    val providerId: String,
    val protocol: WorkshopSourceProtocol,
    val displayName: String,
    val defaultBaseUrl: String,
    val capabilities: List<String>,
    val authType: String,
    val authHeaderName: String,
    val authFields: List<String>,
    val endpoints: WorkshopSourceEndpoints,
    val supportsBuiltinApi: Boolean = false,
    val mountAsLocal: Boolean = false,
)

data class WorkshopSourceCredentials(
    val baseUrl: String = "",
    val username: String = "",
    val password: String = "",
    val token: String = "",
    val cookie: String = "",
    val accountName: String = "",
    val accountId: String = "",
    val rootPath: String = "",
    val nasRootPath: String? = null,
)

data class WorkshopTrackResult(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val streamUrl: String,
    val artworkUrl: String = "",
) {
    fun toSong(pluginId: String): Song {
        val stableId = (pluginId + ":" + id).hashCode().toLong() and 0x7FFFFFFFL
        val address = android.net.Uri.parse(streamUrl)
        val uri = if (address.scheme == "aura" && address.host == "workshop" && address.lastPathSegment != pluginId) {
            address.buildUpon().path("/$pluginId").build().toString()
        } else streamUrl
        return Song(
            id = if (stableId == 0L) 1L else stableId,
            title = title.ifBlank { id },
            artist = artist.ifBlank { "Unknown" },
            album = album,
            duration = durationMs.coerceAtLeast(0L),
            uri = uri,
            artwork = artworkUrl,
            cloud = false,
            provider = "workshop:$pluginId",
            fileName = title,
        )
    }
}

internal val Song.workshopPluginId: String?
    get() = provider.takeIf { it.startsWith("workshop:") }?.removePrefix("workshop:")?.takeIf(String::isNotBlank)
        ?: android.net.Uri.parse(uri).takeIf { it.scheme == "aura" && it.host == "workshop" }?.pathSegments?.firstOrNull()

data class WorkshopPluginManifest(
    val schemaVersion: Int,
    val id: String,
    val name: String,
    val summary: String,
    val description: String,
    val category: WorkshopCategory,
    val version: String,
    val versionCode: Int,
    val minAppVersion: String,
    val author: String,
    val license: String,
    val homepage: String,
    val changelog: String,
    val tags: List<String>,
    val i18n: Map<String, WorkshopLocalizedText>,
    val audioPresets: List<WorkshopAudioPresetSpec> = emptyList(),
    val themePayload: WorkshopThemePayload? = null,
    val lyricsPayload: WorkshopLyricsPayload? = null,
    val languagePayload: WorkshopLanguagePayload? = null,
    val sourcePayload: WorkshopSourcePayload? = null,
) {
    fun localizedName(lang: String): String = stripParentheticalSuffix(i18n[lang]?.name?.takeIf { it.isNotBlank() } ?: name)
    fun localizedSummary(lang: String): String = i18n[lang]?.summary?.takeIf { it.isNotBlank() } ?: summary
    fun localizedDescription(lang: String): String = i18n[lang]?.description?.takeIf { it.isNotBlank() } ?: description.ifBlank { summary }
}

data class InstalledWorkshopPlugin(
    val manifest: WorkshopPluginManifest,
    val enabled: Boolean,
    val installedAt: Long,
    val sourceRepoId: String,
    val rawJson: String,
)

private val PARENTHETICAL_SUFFIX_REGEX = Regex("\\s*[(\uff08][^)\uff09]*[)\uff09]\\s*$")

internal fun stripParentheticalSuffix(raw: String): String =
    raw.replace(PARENTHETICAL_SUFFIX_REGEX, "").trim().ifBlank { raw.trim() }

internal const val WORKSHOP_DSP_PREFIX = "workshop:"
internal const val WORKSHOP_MAX_MANIFEST_BYTES = 1024 * 1024
internal const val WORKSHOP_OFFICIAL_REPO_ID = "official-aura-workshop"
internal const val WORKSHOP_OFFICIAL_GITHUB_RAW =
    "https://raw.githubusercontent.com/ColdP/Aura-Workshop/main/registry.json"
internal const val WORKSHOP_OFFICIAL_JSDELIVR =
    "https://cdn.jsdelivr.net/gh/ColdP/Aura-Workshop@main/registry.json"

internal object WorkshopCodec {
    private val ID_REGEX = Regex("^[a-z0-9._-]{3,64}$")

    fun parseRegistry(raw: String): WorkshopCloudRepository {
        val j = JSONObject(raw)
        require(j.optInt("schemaVersion", 0) == 1) { "UNSUPPORTED_SCHEMA" }
        val repo = j.optJSONObject("repository") ?: JSONObject()
        val arr = j.optJSONArray("plugins") ?: JSONArray()
        val plugins = buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val id = item.optString("id").trim()
                if (!ID_REGEX.matches(id)) continue
                val manifestPath = item.optString("manifestPath").trim()
                if (manifestPath.isBlank()) continue
                add(
                    WorkshopCloudEntry(
                        id = id,
                        name = item.optString("name", id).trim().ifBlank { id },
                        summary = item.optString("summary", "").trim(),
                        category = WorkshopCategory.fromKey(item.optString("category")),
                        version = item.optString("version", "1.0.0").trim().ifBlank { "1.0.0" },
                        versionCode = item.optInt("versionCode", 1).coerceAtLeast(1),
                        author = item.optString("author", "Community").trim().ifBlank { "Community" },
                        verified = item.optBoolean("verified", false),
                        sizeBytes = item.optLong("sizeBytes", 0L).coerceAtLeast(0L),
                        tags = parseStringList(item.optJSONArray("tags")),
                        manifestPath = manifestPath,
                        i18n = parseI18n(item.optJSONObject("i18n")),
                    ),
                )
            }
        }
        return WorkshopCloudRepository(
            id = repo.optString("id", "custom-repo").trim().ifBlank { "custom-repo" },
            name = repo.optString("name", "Aura Workshop").trim().ifBlank { "Aura Workshop" },
            description = repo.optString("description", "").trim(),
            homepage = repo.optString("homepage", "").trim(),
            maintainer = repo.optString("maintainer", "").trim(),
            updatedAt = repo.optString("updatedAt", "").trim(),
            plugins = plugins,
        )
    }

    fun parseManifest(raw: String): WorkshopPluginManifest {
        require(raw.toByteArray(Charsets.UTF_8).size <= WORKSHOP_MAX_MANIFEST_BYTES) { "PLUGIN_TOO_LARGE" }
        val j = JSONObject(raw)
        val schemaVersion = j.optInt("schemaVersion", 0)
        require(schemaVersion == 1) { "UNSUPPORTED_SCHEMA" }
        val id = j.getString("id").trim()
        require(ID_REGEX.matches(id)) { "INVALID_PLUGIN_ID" }
        val name = j.getString("name").trim()
        require(name.isNotBlank() && name.length <= 80) { "INVALID_PLUGIN_NAME" }
        val category = WorkshopCategory.fromKey(j.getString("category"))
        val version = j.optString("version", "1.0.0").trim().ifBlank { "1.0.0" }
        val versionCode = j.optInt("versionCode", 1).coerceAtLeast(1)
        val payload = j.optJSONObject("payload") ?: JSONObject()

        val audioPresets = if (category == WorkshopCategory.AUDIO) {
            parseAudioPresets(payload)
        } else {
            emptyList()
        }
        val themePayload = if (category == WorkshopCategory.THEME) {
            parseThemePayload(payload)
        } else {
            null
        }
        val lyricsPayload = if (category == WorkshopCategory.LYRICS) {
            parseLyricsPayload(payload)
        } else {
            null
        }
        val languagePayload = if (category == WorkshopCategory.LANGUAGE) {
            parseLanguagePayload(payload)
        } else {
            null
        }
        val sourcePayload = if (category == WorkshopCategory.SOURCE) {
            parseSourcePayload(payload, id, name)
        } else {
            null
        }

        return WorkshopPluginManifest(
            schemaVersion = schemaVersion,
            id = id,
            name = name,
            summary = j.optString("summary", "").trim().take(160),
            description = j.optString("description", "").trim().take(2000),
            category = category,
            version = version,
            versionCode = versionCode,
            minAppVersion = j.optString("minAppVersion", "1.0.0").trim(),
            author = j.optString("author", "Community").trim().ifBlank { "Community" },
            license = j.optString("license", "").trim(),
            homepage = j.optString("homepage", "").trim(),
            changelog = j.optString("changelog", "").trim().take(1000),
            tags = parseStringList(j.optJSONArray("tags")),
            i18n = parseI18n(j.optJSONObject("i18n")),
            audioPresets = audioPresets,
            themePayload = themePayload,
            lyricsPayload = lyricsPayload,
            languagePayload = languagePayload,
            sourcePayload = sourcePayload,
        )
    }

    private fun parseAudioPresets(payload: JSONObject): List<WorkshopAudioPresetSpec> {
        val arr = payload.optJSONArray("presets") ?: throw IllegalArgumentException("MISSING_AUDIO_PRESETS")
        require(arr.length() in 1..8) { "INVALID_PRESET_COUNT" }
        return List(arr.length()) { i ->
            val p = arr.getJSONObject(i)
            val pid = p.optString("id").trim().ifBlank { "preset_${i + 1}" }
            val pname = p.getString("name").trim()
            require(pname.isNotBlank() && pname.length <= 80) { "INVALID_PRESET_NAME" }
            val pdesc = p.optString("description", "").trim().take(240)
            val dsp = PresetCodec.readConfig(p.getJSONObject("dsp"))
            WorkshopAudioPresetSpec(pid, pname, pdesc, dsp)
        }
    }

    private fun parseThemePayload(payload: JSONObject): WorkshopThemePayload {
        val np = payload.optJSONObject("nowPlaying")?.let { obj ->
            WorkshopNowPlayingThemeSpec(
                playerTheme = obj.optString("playerTheme").takeIf { it.isNotBlank() }?.let { raw ->
                    PlayerTheme.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
                },
                playerColorTheme = obj.optString("playerColorTheme").takeIf { it.isNotBlank() }?.let { raw ->
                    PlayerColorTheme.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
                },
                glowProgressStyle = obj.optString("glowProgressStyle").takeIf { it.isNotBlank() }?.let { raw ->
                    GlowProgressStyle.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
                },
                lyricTheme = obj.optString("lyricTheme").takeIf { it.isNotBlank() }?.let { raw ->
                    LyricTheme.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
                },
                weatherEnabled = if (obj.has("weatherEnabled")) obj.optBoolean("weatherEnabled") else null,
                weatherStyle = obj.optString("weatherStyle").takeIf { it.isNotBlank() }?.let { raw ->
                    WeatherStyle.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
                },
                weatherDensity = if (obj.has("weatherDensity")) obj.optInt("weatherDensity").coerceIn(20, 300) else null,
                weatherOpacity = if (obj.has("weatherOpacity")) obj.optInt("weatherOpacity").coerceIn(10, 100) else null,
            )
        }
        val ring = payload.optJSONObject("cutoutRing")?.let { obj ->
            WorkshopCutoutRingThemeSpec(
                colorMode = obj.optString("colorMode").takeIf { it.isNotBlank() }?.let { raw ->
                    CutoutRingColorMode.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
                },
                customColor = parseColorInt(obj.opt("customColor")),
                strokeWidthDp = if (obj.has("strokeWidthDp")) obj.optDouble("strokeWidthDp").toFloat() else null,
                opacityPercent = if (obj.has("opacityPercent")) obj.optInt("opacityPercent") else null,
                glowEnabled = if (obj.has("glowEnabled")) obj.optBoolean("glowEnabled") else null,
            )
        }
        require(np != null || ring != null) { "EMPTY_THEME_PAYLOAD" }
        return WorkshopThemePayload(nowPlaying = np, cutoutRing = ring)
    }

    private fun parseLyricsPayload(payload: JSONObject): WorkshopLyricsPayload {
        val prompt = payload.optString("translationStylePrompt").trim().take(1000).ifBlank { null }
        val theme = payload.optString("lyricTheme").takeIf { it.isNotBlank() }?.let { raw ->
            LyricTheme.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
        }
        require(prompt != null || theme != null) { "EMPTY_LYRICS_PAYLOAD" }
        return WorkshopLyricsPayload(translationStylePrompt = prompt, lyricTheme = theme)
    }

    private fun parseLanguagePayload(payload: JSONObject): WorkshopLanguagePayload {
        val locale = payload.optString("locale", "custom").trim().ifBlank { "custom" }
        val obj = payload.optJSONObject("strings") ?: throw IllegalArgumentException("MISSING_LANGUAGE_STRINGS")
        val map = LinkedHashMap<String, String>()
        val keys = obj.keys()
        while (keys.hasNext() && map.size < 10000) {
            val k = keys.next().trim()
            if (k.isNotEmpty()) {
                map[k] = obj.optString(k, "")
            }
        }
        require(map.isNotEmpty()) { "EMPTY_LANGUAGE_STRINGS" }
        return WorkshopLanguagePayload(locale = locale, strings = map)
    }

    private fun parseSourcePayload(payload: JSONObject, pluginId: String, fallbackName: String): WorkshopSourcePayload {
        val src = payload.optJSONObject("source") ?: throw IllegalArgumentException("MISSING_SOURCE_PAYLOAD")
        val auth = src.optJSONObject("auth") ?: JSONObject()
        val ep = src.optJSONObject("endpoints") ?: JSONObject()
        val fieldMapObj = ep.optJSONObject("fieldMap")
        val fieldMap = buildMap {
            if (fieldMapObj != null) {
                val keys = fieldMapObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    put(k, fieldMapObj.optString(k))
                }
            }
        }
        val exts = parseStringList(ep.optJSONArray("supportedExtensions"))
            .map { it.lowercase().removePrefix(".") }
            .ifEmpty { listOf("flac", "mp3", "m4a", "aac", "ogg", "opus", "wav") }

        val rawProto = WorkshopSourceProtocol.fromKey(src.optString("protocol"))
        val proto = if (pluginId == "aura.source.qishui-music") WorkshopSourceProtocol.QISHUI_BUILTIN else rawProto
        val capabilities = parseStringList(src.optJSONArray("capabilities")).ifEmpty { listOf("search", "stream") }
        val mountAsLocal = src.optBoolean("mountAsLocal", false) ||
            capabilities.any { it.equals("local_library", ignoreCase = true) } ||
            proto == WorkshopSourceProtocol.ALIYUN_NAS
        return WorkshopSourcePayload(
            providerId = src.optString("providerId", pluginId).trim().ifBlank { pluginId },
            protocol = proto,
            displayName = src.optString("displayName", fallbackName).trim().ifBlank { fallbackName },
            defaultBaseUrl = src.optString("baseUrl", "").trim(),
            capabilities = capabilities,
            authType = auth.optString("type", "NONE").trim().uppercase(),
            authHeaderName = auth.optString("headerName", "Authorization").trim().ifBlank { "Authorization" },
            authFields = parseStringList(src.optJSONArray("fields")).ifEmpty { listOf("baseUrl") },
            endpoints = WorkshopSourceEndpoints(
                searchPath = ep.optString("searchPath", "").trim(),
                pagedSearchPath = ep.optString("pagedSearchPath", "").trim().takeIf { "{offset}" in it }.orEmpty(),
                streamPath = ep.optString("streamPath", "").trim(),
                coverArtPath = ep.optString("coverArtPath", "").trim(),
                homePath = ep.optString("homePath", "").trim(),
                chartsPath = ep.optString("chartsPath", "").trim(),
                streamUrlTemplate = ep.optString("streamUrlTemplate", "").trim(),
                resultPath = ep.optString("resultPath", "").trim(),
                fieldMap = fieldMap,
                supportedExtensions = exts,
            ),
            supportsBuiltinApi = src.optBoolean("builtinApi", proto == WorkshopSourceProtocol.QISHUI_BUILTIN) ||
                proto == WorkshopSourceProtocol.QISHUI_BUILTIN,
            mountAsLocal = mountAsLocal,
        )
    }

    private fun parseColorInt(raw: Any?): Int? = when (raw) {
        is Number -> raw.toInt() or 0xFF000000.toInt()
        is String -> {
            val cleaned = raw.trim().removePrefix("#")
            runCatching {
                when (cleaned.length) {
                    6 -> (0xFF000000L or cleaned.toLong(16)).toInt()
                    8 -> cleaned.toLong(16).toInt()
                    else -> null
                }
            }.getOrNull()
        }
        else -> null
    }

    private fun parseStringList(array: JSONArray?): List<String> {
        if (array == null) return emptyList()
        return buildList(array.length()) {
            for (i in 0 until array.length()) {
                val s = array.optString(i, "").trim()
                if (s.isNotEmpty()) add(s)
            }
        }
    }

    private fun parseI18n(obj: JSONObject?): Map<String, WorkshopLocalizedText> {
        if (obj == null) return emptyMap()
        val map = LinkedHashMap<String, WorkshopLocalizedText>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val lang = keys.next().trim()
            val entry = obj.optJSONObject(lang) ?: continue
            map[lang] = WorkshopLocalizedText(
                name = entry.optString("name").trim().ifBlank { null },
                summary = entry.optString("summary").trim().ifBlank { null },
                description = entry.optString("description").trim().ifBlank { null },
            )
        }
        return map
    }
}
