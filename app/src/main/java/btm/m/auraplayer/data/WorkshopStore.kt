// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.data

import android.content.Context
import btm.m.auraplayer.AuraApplication
import btm.m.auraplayer.playback.LyricTheme
import btm.m.auraplayer.playback.NowPlayingCodec
import btm.m.auraplayer.ui.I18n
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class WorkshopState(
    val installed: List<InstalledWorkshopPlugin> = emptyList(),
    val repositories: List<WorkshopRepoSource> = emptyList(),
    val activeRepoId: String = WORKSHOP_OFFICIAL_REPO_ID,
    val cloudRepository: WorkshopCloudRepository? = null,
    val activeRegistryUrl: String = WORKSHOP_OFFICIAL_GITHUB_RAW,
    val loadingCloud: Boolean = false,
    val cloudError: String? = null,
    val installingIds: Set<String> = emptySet(),
    val lastSyncedAt: Long = 0L,
    val selectedThemePluginId: String? = null,
    val selectedLyricsPluginId: String? = null,
    val selectedLanguagePluginId: String? = null,
    val localLibraryRevision: Long = 0L,
    val mountedCounts: Map<String, Int> = emptyMap(),
    val sourceConfigRevisions: Map<String, Long> = emptyMap(),
) {
    val activeRepo: WorkshopRepoSource
        get() = repositories.firstOrNull { it.id == activeRepoId }
            ?: repositories.firstOrNull()
            ?: WorkshopStore.defaultOfficialRepos().first()

    fun updatableCount(): Int {
        val cloudById = cloudRepository?.plugins?.associateBy { it.id }.orEmpty()
        return installed.count { local ->
            val remote = cloudById[local.manifest.id]
            remote != null && remote.versionCode > local.manifest.versionCode
        }
    }

    fun hasUpdate(pluginId: String): WorkshopCloudEntry? {
        val local = installed.firstOrNull { it.manifest.id == pluginId } ?: return null
        val remote = cloudRepository?.plugins?.firstOrNull { it.id == pluginId } ?: return null
        return remote.takeIf { it.versionCode > local.manifest.versionCode }
    }
}

class WorkshopStore(private val context: Context) {
    private val prefs = context.getSharedPreferences("aura.workshop.v1", Context.MODE_PRIVATE)
    private val sourcePrefs = context.getSharedPreferences("aura.workshop.sources.v1", Context.MODE_PRIVATE)
    private val pluginDir = File(context.noBackupFilesDir, "workshop/plugins").apply { mkdirs() }
    private val localLibraryDir = File(context.noBackupFilesDir, "workshop/local_library").apply { mkdirs() }

    private val mutable = MutableStateFlow(loadInitialState())
    val state: StateFlow<WorkshopState> = mutable.asStateFlow()

    private val app: AuraApplication?
        get() = context.applicationContext as? AuraApplication

    companion object {
        fun defaultOfficialRepos(): List<WorkshopRepoSource> = listOf(
            WorkshopRepoSource(
                id = WORKSHOP_OFFICIAL_REPO_ID,
                name = "Aura 官方插件仓库",
                url = WORKSHOP_OFFICIAL_GITHUB_RAW,
                fallbackUrl = WORKSHOP_OFFICIAL_JSDELIVR,
                official = true,
                description = "GitHub ColdP/Aura-Workshop（自动回退 jsDelivr CDN）",
            ),
            WorkshopRepoSource(
                id = "official-aura-workshop-cdn",
                name = "Aura 官方仓库 · jsDelivr",
                url = WORKSHOP_OFFICIAL_JSDELIVR,
                fallbackUrl = WORKSHOP_OFFICIAL_GITHUB_RAW,
                official = true,
                description = "国内加速节点，自动回退 GitHub Raw",
            ),
        )
    }

    fun reapplyRuntimeOverlays() {
        syncLanguageOverlay()
        syncAudioPresets()
    }

    suspend fun refreshCloud(repoId: String = mutable.value.activeRepoId): Result<WorkshopCloudRepository> {
        val repo = mutable.value.repositories.firstOrNull { it.id == repoId } ?: mutable.value.activeRepo
        mutable.value = mutable.value.copy(loadingCloud = true, cloudError = null, activeRepoId = repo.id)
        prefs.edit().putString("activeRepoId", repo.id).apply()
        return runCatching {
            val (cloudRepo, usedUrl) = WorkshopClient.fetchRegistry(repo)
            mutable.value = mutable.value.copy(
                cloudRepository = cloudRepo,
                activeRegistryUrl = usedUrl,
                loadingCloud = false,
                cloudError = null,
                lastSyncedAt = System.currentTimeMillis(),
            )
            cloudRepo
        }.onFailure { err ->
            mutable.value = mutable.value.copy(
                loadingCloud = false,
                cloudError = err.message ?: "Network error",
            )
        }
    }

    suspend fun installFromCloud(entry: WorkshopCloudEntry): Result<InstalledWorkshopPlugin> {
        val current = mutable.value
        mutable.value = current.copy(installingIds = current.installingIds + entry.id)
        return runCatching {
            val raw = WorkshopClient.fetchPluginManifest(
                repo = current.activeRepo,
                activeRegistryUrl = current.activeRegistryUrl,
                manifestPath = entry.manifestPath,
            )
            installRawManifest(raw, sourceRepoId = current.activeRepo.id, autoEnable = true).getOrThrow()
        }.also {
            mutable.value = mutable.value.copy(installingIds = mutable.value.installingIds - entry.id)
        }
    }

    fun installRawManifest(
        rawJson: String,
        sourceRepoId: String = "local-import",
        autoEnable: Boolean = false,
    ): Result<InstalledWorkshopPlugin> = runCatching {
        val manifest = WorkshopCodec.parseManifest(rawJson)
        val existing = mutable.value.installed.firstOrNull { it.manifest.id == manifest.id }
        val shouldEnable = existing?.enabled ?: autoEnable
        val installed = InstalledWorkshopPlugin(
            manifest = manifest,
            enabled = shouldEnable,
            installedAt = System.currentTimeMillis(),
            sourceRepoId = sourceRepoId,
            rawJson = rawJson,
        )
        writePluginFile(manifest.id, rawJson)
        val updated = mutable.value.installed.filterNot { it.manifest.id == manifest.id } + installed
        mutable.value = mutable.value.copy(installed = updated.sortedBy { it.manifest.name.lowercase() })
        persistIndex()
        if (shouldEnable) {
            onPluginEnabled(installed, isUpdate = existing != null)
        }
        installed
    }

    fun setPluginEnabled(pluginId: String, enabled: Boolean) {
        val target = mutable.value.installed.firstOrNull { it.manifest.id == pluginId } ?: return
        if (target.enabled == enabled) return
        val updatedList = mutable.value.installed.map { item ->
            if (item.manifest.id == pluginId) item.copy(enabled = enabled) else item
        }
        mutable.value = mutable.value.copy(installed = updatedList)
        persistIndex()
        val updatedTarget = updatedList.first { it.manifest.id == pluginId }
        if (enabled) {
            onPluginEnabled(updatedTarget, isUpdate = false)
        } else {
            onPluginDisabled(updatedTarget)
        }
    }

    fun selectLanguagePlugin(pluginId: String?) {
        val validId = pluginId?.takeIf { id ->
            mutable.value.installed.any {
                it.manifest.id == id && it.enabled && it.manifest.category == WorkshopCategory.LANGUAGE
            }
        }
        if (mutable.value.selectedLanguagePluginId == validId) {
            syncLanguageOverlay()
            return
        }
        mutable.value = mutable.value.copy(selectedLanguagePluginId = validId)
        persistSelectedId("selectedLanguagePluginId", validId)
        syncLanguageOverlay()
    }

    fun disableAllLanguagePlugins() {
        selectLanguagePlugin(null)
    }

    fun selectThemePlugin(pluginId: String?, restoreSnapshot: Boolean = true) {
        val target = pluginId?.let { id ->
            mutable.value.installed.firstOrNull {
                it.manifest.id == id && it.enabled && it.manifest.category == WorkshopCategory.THEME
            }
        }
        val nextId = target?.manifest?.id
        mutable.value = mutable.value.copy(selectedThemePluginId = nextId)
        persistSelectedId("selectedThemePluginId", nextId)
        if (target != null) {
            applyThemePayload(target.manifest.themePayload)
        } else if (restoreSnapshot) {
            restoreThemeSnapshot()
        } else {
            clearThemeSnapshot()
        }
    }

    fun selectLyricsPlugin(pluginId: String?, restoreSnapshot: Boolean = true) {
        val target = pluginId?.let { id ->
            mutable.value.installed.firstOrNull {
                it.manifest.id == id && it.enabled && it.manifest.category == WorkshopCategory.LYRICS
            }
        }
        val nextId = target?.manifest?.id
        mutable.value = mutable.value.copy(selectedLyricsPluginId = nextId)
        persistSelectedId("selectedLyricsPluginId", nextId)
        if (target != null) {
            applyLyricsPayload(target.manifest.lyricsPayload)
        } else if (restoreSnapshot) {
            restoreLyricsSnapshot()
        } else {
            clearLyricsSnapshot()
        }
    }

    fun uninstallPlugin(pluginId: String) {
        val target = mutable.value.installed.firstOrNull { it.manifest.id == pluginId } ?: return
        val wasEnabled = target.enabled
        val updatedList = mutable.value.installed.filterNot { it.manifest.id == pluginId }
        mutable.value = mutable.value.copy(
            installed = updatedList,
            mountedCounts = mutable.value.mountedCounts - pluginId,
        )
        pluginFile(pluginId).delete()
        localLibraryFile(pluginId).delete()
        persistIndex()
        if (wasEnabled) {
            onPluginDisabled(target)
        }
    }

    fun selectRepository(repoId: String) {
        if (mutable.value.repositories.none { it.id == repoId }) return
        mutable.value = mutable.value.copy(activeRepoId = repoId)
        prefs.edit().putString("activeRepoId", repoId).apply()
    }

    fun addCustomRepository(name: String, url: String): Result<WorkshopRepoSource> = runCatching {
        val trimmedUrl = url.trim()
        require(trimmedUrl.startsWith("https://", ignoreCase = true) || trimmedUrl.startsWith("http://", ignoreCase = true)) {
            "INVALID_REPO_URL"
        }
        val cleanName = name.trim().ifBlank { trimmedUrl.removePrefix("https://").removePrefix("http://").substringBefore('/') }
        val repo = WorkshopRepoSource(
            id = "custom-${System.currentTimeMillis()}",
            name = cleanName.take(60),
            url = trimmedUrl,
            official = false,
            description = trimmedUrl,
        )
        val updated = mutable.value.repositories + repo
        mutable.value = mutable.value.copy(repositories = updated, activeRepoId = repo.id)
        persistCustomRepos(updated)
        prefs.edit().putString("activeRepoId", repo.id).apply()
        repo
    }

    fun removeCustomRepository(repoId: String) {
        val target = mutable.value.repositories.firstOrNull { it.id == repoId } ?: return
        if (target.official) return
        val updated = mutable.value.repositories.filterNot { it.id == repoId }
        val nextActive = if (mutable.value.activeRepoId == repoId) WORKSHOP_OFFICIAL_REPO_ID else mutable.value.activeRepoId
        mutable.value = mutable.value.copy(repositories = updated, activeRepoId = nextActive)
        persistCustomRepos(updated)
        prefs.edit().putString("activeRepoId", nextActive).apply()
    }

    fun getSourceCredentials(pluginId: String): WorkshopSourceCredentials {
        val raw = sourcePrefs.getString(pluginId, null) ?: return WorkshopSourceCredentials()
        return runCatching {
            val j = JSONObject(raw)
            WorkshopSourceCredentials(
                baseUrl = j.optString("baseUrl", ""),
                username = j.optString("username", ""),
                password = j.optString("password", ""),
                token = j.optString("token", ""),
                cookie = j.optString("cookie", ""),
                accountName = j.optString("accountName", ""),
                accountId = j.optString("accountId", ""),
                rootPath = j.optString("rootPath", ""),
                nasRootPath = if (j.has("nasRootPath") && !j.isNull("nasRootPath")) j.optString("nasRootPath") else null,
            )
        }.getOrDefault(WorkshopSourceCredentials())
    }

    internal fun getSourcePayload(pluginId: String): WorkshopSourcePayload? =
        state.value.installed.firstOrNull { it.manifest.id == pluginId }?.manifest?.sourcePayload

    internal fun sourceCacheScope(pluginId: String): String {
        val creds = getSourceCredentials(pluginId)
        val origin = getSourcePayload(pluginId)?.defaultBaseUrl.orEmpty()
        return CloudMetadataCache.digest(
            listOf(origin, creds.baseUrl, creds.username, creds.password, creds.token, creds.cookie).joinToString("\u0000")
        ).take(24)
    }

    fun saveSourceCredentials(pluginId: String, creds: WorkshopSourceCredentials) {
        val j = JSONObject()
            .put("baseUrl", creds.baseUrl.trim())
            .put("username", creds.username.trim())
            .put("password", creds.password)
            .put("token", creds.token.trim())
            .put("cookie", creds.cookie.trim())
            .put("accountName", creds.accountName.trim())
            .put("accountId", creds.accountId.trim())
            .put("rootPath", creds.rootPath.trim())
            .put("nasRootPath", creds.nasRootPath?.trim())
        sourcePrefs.edit().putString(pluginId, j.toString()).apply()
        mutable.update {
            val revisions = it.sourceConfigRevisions
            it.copy(sourceConfigRevisions = revisions + (pluginId to ((revisions[pluginId] ?: 0L) + 1)))
        }
    }

    suspend fun syncLocalLibrary(pluginId: String): Result<Int> = runCatching {
        val plugin = mutable.value.installed.firstOrNull { it.manifest.id == pluginId }
            ?: throw IllegalStateException("PLUGIN_NOT_FOUND")
        val source = plugin.manifest.sourcePayload ?: throw IllegalStateException("NOT_A_SOURCE_PLUGIN")
        val creds = getSourceCredentials(pluginId)
        val songs = WorkshopClient.syncLocalLibrarySongs(pluginId, source, creds)
        writeLocalLibraryCache(pluginId, songs)
        mutable.value = mutable.value.copy(
            mountedCounts = mutable.value.mountedCounts + (pluginId to songs.size),
            localLibraryRevision = mutable.value.localLibraryRevision + 1L,
        )
        songs.size
    }

    fun clearLocalLibraryCache(pluginId: String) {
        localLibraryFile(pluginId).delete()
        mutable.value = mutable.value.copy(
            mountedCounts = mutable.value.mountedCounts - pluginId,
            localLibraryRevision = mutable.value.localLibraryRevision + 1L,
        )
    }

    fun loadMountedLocalSongs(): List<Song> {
        val enabledIds = mutable.value.installed
            .filter { it.enabled && it.manifest.category == WorkshopCategory.SOURCE }
            .map { it.manifest.id }
        if (enabledIds.isEmpty()) return emptyList()
        val result = ArrayList<Song>()
        for (id in enabledIds) {
            result.addAll(readLocalLibraryCache(id))
        }
        return result.distinctBy { it.uri }
    }

    private fun onPluginEnabled(plugin: InstalledWorkshopPlugin, isUpdate: Boolean) {
        // Enabling a plugin only registers it as a selectable option in Aura settings;
        // it never silently overwrites the user's current theme, lyrics, language, or home source.
        // Only re-apply if the user has already explicitly selected this plugin and it is being updated.
        when (plugin.manifest.category) {
            WorkshopCategory.AUDIO -> syncAudioPresets()
            WorkshopCategory.THEME -> {
                if (isUpdate && mutable.value.selectedThemePluginId == plugin.manifest.id) {
                    applyThemePayload(plugin.manifest.themePayload)
                }
            }
            WorkshopCategory.LYRICS -> {
                if (isUpdate && mutable.value.selectedLyricsPluginId == plugin.manifest.id) {
                    applyLyricsPayload(plugin.manifest.lyricsPayload)
                }
            }
            WorkshopCategory.LANGUAGE -> {
                if (isUpdate && mutable.value.selectedLanguagePluginId == plugin.manifest.id) {
                    syncLanguageOverlay()
                }
            }
            WorkshopCategory.SOURCE -> {
                if (localLibraryFile(plugin.manifest.id).exists()) {
                    mutable.value = mutable.value.copy(localLibraryRevision = mutable.value.localLibraryRevision + 1L)
                }
            }
        }
    }

    private fun onPluginDisabled(plugin: InstalledWorkshopPlugin) {
        when (plugin.manifest.category) {
            WorkshopCategory.AUDIO -> syncAudioPresets()
            WorkshopCategory.THEME -> {
                if (mutable.value.selectedThemePluginId == plugin.manifest.id) {
                    selectThemePlugin(null, restoreSnapshot = true)
                }
            }
            WorkshopCategory.LYRICS -> {
                if (mutable.value.selectedLyricsPluginId == plugin.manifest.id) {
                    selectLyricsPlugin(null, restoreSnapshot = true)
                }
            }
            WorkshopCategory.LANGUAGE -> {
                if (mutable.value.selectedLanguagePluginId == plugin.manifest.id) {
                    selectLanguagePlugin(null)
                }
            }
            WorkshopCategory.SOURCE -> {
                mutable.value = mutable.value.copy(localLibraryRevision = mutable.value.localLibraryRevision + 1L)
            }
        }
    }

    private fun persistSelectedId(key: String, id: String?) {
        prefs.edit().apply {
            if (id.isNullOrBlank()) remove(key) else putString(key, id)
        }.apply()
    }

    private fun syncAudioPresets() {
        val effects = app?.effects ?: return
        val desired = mutable.value.installed
            .filter { it.enabled && it.manifest.category == WorkshopCategory.AUDIO }
            .flatMap { plugin -> plugin.manifest.audioPresets.map { it.toDspPreset(plugin.manifest.id) } }
        val currentImported = effects.state.value.imported
        val existingWorkshopIds = currentImported.filter { it.id.startsWith(WORKSHOP_DSP_PREFIX) }.map { it.id }.toSet()
        val desiredIds = desired.map { it.id }.toSet()
        // Remove disabled/uninstalled workshop presets
        for (oldId in existingWorkshopIds - desiredIds) {
            effects.delete(oldId)
        }
        // Add or refresh enabled workshop presets
        for (preset in desired) {
            if (effects.state.value.imported.any { it.id == preset.id }) {
                effects.delete(preset.id)
            }
            if (effects.state.value.imported.size < 100) {
                val previousSelected = effects.state.value.selected
                runCatching { effects.importPreset(preset) }
                // Keep user's current selection undisturbed during background sync if they already had one
                if (previousSelected != preset.id && effects.state.value.presets.any { it.id == previousSelected }) {
                    runCatching { effects.select(previousSelected) }
                }
            }
        }
    }

    private fun applyThemePayload(payload: WorkshopThemePayload?) {
        val host = app ?: return
        if (payload == null) return
        if (!prefs.contains("snapshot.theme.nowPlaying")) {
            prefs.edit()
                .putString("snapshot.theme.nowPlaying", NowPlayingCodec.encode(host.nowPlaying.state.value))
                .putString("snapshot.theme.cutoutRing", CutoutRingCodec.encode(host.cutoutRing.state.value))
                .apply()
        }
        payload.nowPlaying?.let { spec ->
            host.nowPlaying.update { cfg ->
                var next = cfg
                spec.playerTheme?.let { next = next.copy(theme = it) }
                spec.playerColorTheme?.let { next = next.withColorTheme(it, next.theme) }
                spec.glowProgressStyle?.let { next = next.copy(glowProgress = it) }
                spec.lyricTheme?.let { next = next.copy(lyricTheme = it) }
                if (spec.weatherEnabled != null || spec.weatherStyle != null || spec.weatherDensity != null || spec.weatherOpacity != null) {
                    next = next.copy(
                        weatherSettings = next.weatherSettings.copy(
                            enabled = spec.weatherEnabled ?: next.weatherSettings.enabled,
                            style = spec.weatherStyle ?: next.weatherSettings.style,
                            density = spec.weatherDensity ?: next.weatherSettings.density,
                            opacity = spec.weatherOpacity ?: next.weatherSettings.opacity,
                        ).normalized(),
                    )
                }
                next
            }
        }
        payload.cutoutRing?.let { ring ->
            host.cutoutRing.update { cfg ->
                cfg.copy(
                    colorMode = ring.colorMode ?: cfg.colorMode,
                    customColor = ring.customColor ?: cfg.customColor,
                    strokeWidthDp = ring.strokeWidthDp ?: cfg.strokeWidthDp,
                    opacityPercent = ring.opacityPercent ?: cfg.opacityPercent,
                    glowEnabled = ring.glowEnabled ?: cfg.glowEnabled,
                )
            }
        }
    }

    private fun restoreThemeSnapshot() {
        val host = app ?: return
        val npRaw = prefs.getString("snapshot.theme.nowPlaying", null)
        val ringRaw = prefs.getString("snapshot.theme.cutoutRing", null)
        if (npRaw != null) {
            val restored = NowPlayingCodec.decode(npRaw)
            host.nowPlaying.update { restored }
        }
        if (ringRaw != null) {
            val restoredRing = CutoutRingCodec.decode(ringRaw)
            host.cutoutRing.update { restoredRing }
        }
        clearThemeSnapshot()
    }

    private fun clearThemeSnapshot() {
        prefs.edit().remove("snapshot.theme.nowPlaying").remove("snapshot.theme.cutoutRing").apply()
    }

    private fun applyLyricsPayload(payload: WorkshopLyricsPayload?) {
        val host = app ?: return
        if (payload == null) return
        if (!prefs.contains("snapshot.lyrics.prompt")) {
            prefs.edit()
                .putString("snapshot.lyrics.prompt", host.llmTranslation.current.customStylePrompt)
                .putString("snapshot.lyrics.theme", host.nowPlaying.state.value.lyricTheme.name)
                .apply()
        }
        payload.translationStylePrompt?.let { prompt ->
            host.llmTranslation.update { it.copy(customStylePrompt = prompt) }
        }
        payload.lyricTheme?.let { theme ->
            host.nowPlaying.update { it.copy(lyricTheme = theme) }
        }
    }

    private fun restoreLyricsSnapshot() {
        val host = app ?: return
        if (prefs.contains("snapshot.lyrics.prompt")) {
            val prevPrompt = prefs.getString("snapshot.lyrics.prompt", "").orEmpty()
            host.llmTranslation.update { it.copy(customStylePrompt = prevPrompt) }
        }
        prefs.getString("snapshot.lyrics.theme", null)?.let { rawTheme ->
            LyricTheme.entries.firstOrNull { it.name == rawTheme }?.let { prevTheme ->
                host.nowPlaying.update { it.copy(lyricTheme = prevTheme) }
            }
        }
        clearLyricsSnapshot()
    }

    private fun clearLyricsSnapshot() {
        prefs.edit().remove("snapshot.lyrics.prompt").remove("snapshot.lyrics.theme").apply()
    }

    private fun syncLanguageOverlay() {
        val selectedId = mutable.value.selectedLanguagePluginId
        val active = selectedId?.let { id ->
            mutable.value.installed.firstOrNull {
                it.manifest.id == id && it.enabled && it.manifest.category == WorkshopCategory.LANGUAGE
            }
        }
        I18n.setWorkshopOverlay(active?.manifest?.languagePayload?.strings.orEmpty())
    }

    private fun loadInitialState(): WorkshopState {
        val repos = defaultOfficialRepos() + loadCustomRepos()
        val activeRepoId = prefs.getString("activeRepoId", WORKSHOP_OFFICIAL_REPO_ID)
            ?.takeIf { id -> repos.any { it.id == id } }
            ?: WORKSHOP_OFFICIAL_REPO_ID
        val indexRaw = prefs.getString("installedIndex", "[]").orEmpty()
        val installed = runCatching {
            val arr = JSONArray(indexRaw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim()
                    if (id.isEmpty()) continue
                    val file = pluginFile(id)
                    if (!file.exists()) continue
                    val rawJson = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: continue
                    val manifest = runCatching { WorkshopCodec.parseManifest(rawJson) }.getOrNull() ?: continue
                    add(
                        InstalledWorkshopPlugin(
                            manifest = manifest,
                            enabled = obj.optBoolean("enabled", false),
                            installedAt = obj.optLong("installedAt", 0L),
                            sourceRepoId = obj.optString("sourceRepoId", WORKSHOP_OFFICIAL_REPO_ID),
                            rawJson = rawJson,
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
        val selectedTheme = prefs.getString("selectedThemePluginId", null)?.takeIf { id ->
            installed.any { it.manifest.id == id && it.enabled && it.manifest.category == WorkshopCategory.THEME }
        }
        val selectedLyrics = prefs.getString("selectedLyricsPluginId", null)?.takeIf { id ->
            installed.any { it.manifest.id == id && it.enabled && it.manifest.category == WorkshopCategory.LYRICS }
        }
        val selectedLanguage = prefs.getString("selectedLanguagePluginId", null)?.takeIf { id ->
            installed.any { it.manifest.id == id && it.enabled && it.manifest.category == WorkshopCategory.LANGUAGE }
        }
        val mountedCounts = buildMap {
            for (item in installed) {
                if (item.manifest.category == WorkshopCategory.SOURCE) {
                    val count = readLocalLibraryCache(item.manifest.id).size
                    if (count > 0) put(item.manifest.id, count)
                }
            }
        }
        return WorkshopState(
            installed = installed,
            repositories = repos,
            activeRepoId = activeRepoId,
            selectedThemePluginId = selectedTheme,
            selectedLyricsPluginId = selectedLyrics,
            selectedLanguagePluginId = selectedLanguage,
            mountedCounts = mountedCounts,
        )
    }

    private fun persistIndex() {
        val arr = JSONArray()
        for (p in mutable.value.installed) {
            arr.put(
                JSONObject()
                    .put("id", p.manifest.id)
                    .put("enabled", p.enabled)
                    .put("installedAt", p.installedAt)
                    .put("sourceRepoId", p.sourceRepoId),
            )
        }
        prefs.edit().putString("installedIndex", arr.toString()).apply()
    }

    private fun loadCustomRepos(): List<WorkshopRepoSource> {
        val raw = prefs.getString("customRepos", "[]").orEmpty()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id").trim()
                    val name = o.optString("name").trim()
                    val url = o.optString("url").trim()
                    if (id.isNotEmpty() && url.isNotEmpty()) {
                        add(WorkshopRepoSource(id, name.ifBlank { url }, url, official = false, description = url))
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun persistCustomRepos(repos: List<WorkshopRepoSource>) {
        val arr = JSONArray()
        for (r in repos.filterNot { it.official }) {
            arr.put(JSONObject().put("id", r.id).put("name", r.name).put("url", r.url))
        }
        prefs.edit().putString("customRepos", arr.toString()).apply()
    }

    private fun pluginFile(pluginId: String): File = File(pluginDir, "${pluginId.replace('/', '_')}.json")

    private fun localLibraryFile(pluginId: String): File = File(localLibraryDir, "${pluginId.replace('/', '_')}.json")

    private fun writeLocalLibraryCache(pluginId: String, songs: List<Song>) {
        val arr = JSONArray()
        for (s in songs) {
            arr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("title", s.title)
                    .put("artist", s.artist)
                    .put("album", s.album)
                    .put("duration", s.duration)
                    .put("uri", s.uri)
                    .put("artwork", s.artwork)
                    .put("relativePath", s.relativePath)
                    .put("added", s.added)
                    .put("volume", s.volume)
                    .put("provider", s.provider)
                    .put("fileName", s.fileName),
            )
        }
        localLibraryFile(pluginId).writeText(arr.toString(), Charsets.UTF_8)
    }

    private fun readLocalLibraryCache(pluginId: String): List<Song> {
        val file = localLibraryFile(pluginId)
        if (!file.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val uri = o.optString("uri").trim()
                    if (uri.isEmpty()) continue
                    add(
                        Song(
                            id = o.optLong("id", 0L),
                            title = o.optString("title", ""),
                            artist = o.optString("artist", ""),
                            album = o.optString("album", ""),
                            duration = o.optLong("duration", 0L),
                            uri = uri,
                            artwork = o.optString("artwork", ""),
                            relativePath = o.optString("relativePath", ""),
                            added = o.optLong("added", 0L),
                            cloud = false,
                            volume = o.optString("volume", "workshop:$pluginId"),
                            provider = o.optString("provider", "workshop:$pluginId"),
                            fileName = o.optString("fileName", ""),
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun writePluginFile(pluginId: String, rawJson: String) {
        pluginFile(pluginId).writeText(rawJson, Charsets.UTF_8)
    }
}
