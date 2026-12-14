package btm.m.auraplayer

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.util.Log
import btm.m.auraplayer.data.*
import btm.m.auraplayer.ui.I18n
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import okio.Path.Companion.toOkioPath

class AuraApplication : Application(), SingletonImageLoader.Factory {
    internal val globalMaterial by lazy { btm.m.auraplayer.ui.GlobalMaterialStore(this) }
    internal val hdrCoverDatabase by lazy { HdrCoverDatabase(this) }

    internal val localArtworkThumbnailCache by lazy {
        DiskCache.Builder()
            .directory(noBackupFilesDir.resolve(LocalArtworkThumbnail.CACHE_DIRECTORY).toOkioPath())
            .maxSizeBytes(128L * 1024 * 1024)
            .build()
    }
    lateinit var nowPlaying: btm.m.auraplayer.playback.NowPlayingSettings; private set
    internal val weather by lazy { WeatherRepository(this) }
    lateinit var rearScreen: btm.m.auraplayer.rear.RearScreenSettings; private set
    lateinit var llmTranslation: btm.m.auraplayer.lyrics.LlmTranslationSettings; private set
    lateinit var rearPrivilege: btm.m.auraplayer.rear.RearScreenPrivilegeManager; private set
    lateinit var effects: btm.m.auraplayer.audio.EffectsStore; private set
    lateinit var auraSing: btm.m.auraplayer.sing.AuraSingEngine; private set
    lateinit var auraMix: btm.m.auraplayer.auramix.AuraMixSettings; private set
    lateinit var settings: AuraSettings; private set
    lateinit var cutoutRing: CutoutRingSettings; private set
    lateinit var desktopWidget: DesktopWidgetSettings; private set
    lateinit var workshop: WorkshopStore; private set
    lateinit var cutoutRingController: btm.m.auraplayer.ui.CutoutRingOverlayController; private set
    lateinit var lyricLibrary: btm.m.auraplayer.lyrics.LyricLibraryStore; private set
    lateinit var lyricsRepository: btm.m.auraplayer.lyrics.LyricsRepository; private set
    lateinit var floatingLyrics: FloatingLyricsSettings; private set
    lateinit var floatingLyricsController: btm.m.auraplayer.ui.FloatingLyricsOverlayController; private set
    lateinit var hyperIslandLyrics: HyperIslandLyricsSettings; private set
    lateinit var lyriconProviderController: btm.m.auraplayer.playback.LyriconProviderController; private set
    lateinit var hyperIslandLyricsController: btm.m.auraplayer.playback.HyperIslandLyricsController; private set
    internal lateinit var navigationMaterial: btm.m.auraplayer.ui.navigation.NavigationMaterialStore; private set
    lateinit var history: LibraryHistory; private set
    lateinit var lyricBookmarks: LyricBookmarkStore; private set
    lateinit var neteaseListenStore: NeteaseListenStore; private set
    lateinit var listeningProfileStore: ListeningProfileStore; private set
    lateinit var session: SecureSession; private set
    lateinit var api: NeteaseApi; private set
    lateinit var qq: QqMusicApi; private set
    lateinit var kugouDevice: btm.m.auraplayer.feature.kugou.KugouDeviceStore; private set
    lateinit var kugouClient: btm.m.auraplayer.feature.kugou.KugouApi; private set
    @Volatile var kugouAccountsState: btm.m.auraplayer.feature.kugou.KugouAccountsState =
        btm.m.auraplayer.feature.kugou.KugouAccountsState(); private set
    @Volatile var kugouToken: String = ""; private set
    @Volatile var qqEndpoint: String = ""; private set
    @Volatile var qqUin: String = ""; private set
    @Volatile var qqCookie: String = ""; private set
    @Volatile var qqAccountsState: MultiAccountState = MultiAccountState(); private set
    @Volatile var accountsState: MultiAccountState = MultiAccountState(); private set
    @Volatile var cookie: String = ""; private set
    @Volatile var endpoint: String = ""; private set
    override fun onCreate() {
        super.onCreate()
        AppLogManager.installCrashHandler(this)
        settings = AuraSettings(this)
        applyLauncherIconMode(settings.value.launcherIconMode, resources.configuration)
        navigationMaterial = btm.m.auraplayer.ui.navigation.NavigationMaterialStore(this)
        nowPlaying = btm.m.auraplayer.playback.NowPlayingSettings(this)
        rearScreen = btm.m.auraplayer.rear.RearScreenSettings(this)
        llmTranslation = btm.m.auraplayer.lyrics.LlmTranslationSettings(this)
        rearPrivilege = btm.m.auraplayer.rear.RearScreenPrivilegeManager(this)
        effects = btm.m.auraplayer.audio.EffectsStore(this)
        effects.registerProcessUsbMonitor()
        auraSing = btm.m.auraplayer.sing.AuraSingEngine(this)
        auraMix = btm.m.auraplayer.auramix.AuraMixSettings(this)
        history = LibraryHistory(this)
        lyricBookmarks = LyricBookmarkStore(this)
        neteaseListenStore = NeteaseListenStore(this)
        listeningProfileStore = ListeningProfileStore(this)
        session = SecureSession(this)
        accountsState = MultiAccountStateCodec.decode(session.read())
        cookie = accountsState.activeCookie
        endpoint = getSharedPreferences("aura.cloud", MODE_PRIVATE).getString("endpoint", "").orEmpty()
        val sharedMetadataCache = CloudMetadataCache(cacheDir.resolve("cloud-metadata"))
        api = NeteaseApi({ endpoint }, { cookie }, metadataCache = sharedMetadataCache)
        getSharedPreferences("aura.cloud", MODE_PRIVATE).let {
            qqEndpoint = it.getString("qqEndpoint", "").orEmpty(); qqUin = it.getString("qqUin", "").orEmpty()
        }
        val qqPrefs = getSharedPreferences("aura.cloud", MODE_PRIVATE)
        val legacyQq = qqPrefs.getLong("qqUserId", 0L).takeIf { it > 0L }?.let { id ->
            CloudAccount(id, qqPrefs.getString("qqNickname", "").orEmpty().ifBlank { "QQ $id" },
                qqPrefs.getString("qqAvatar", "").orEmpty())
        }
        qqAccountsState = MultiAccountStateCodec.migrateLegacyAccount(MultiAccountStateCodec.decode(session.readQq()), legacyQq)
        qqCookie = qqAccountsState.activeCookie
        qqAccountsState.activeAccount?.let { qqUin = it.userId.toString() }
        session.saveQq(MultiAccountStateCodec.encode(qqAccountsState))
        qqPrefs.edit().remove("qqUserId").remove("qqNickname").remove("qqAvatar").apply()
        qq = QqMusicApi({ qqEndpoint }, { qqUin }, { qqCookie }, metadataCache = sharedMetadataCache)
        kugouDevice = btm.m.auraplayer.feature.kugou.KugouDeviceStore(this)
        kugouAccountsState = btm.m.auraplayer.feature.kugou.KugouSessionCodec.decode(session.readKugou())
        kugouToken = kugouAccountsState.activeToken
        kugouClient = btm.m.auraplayer.feature.kugou.KugouApi(
            token = { kugouToken },
            account = { kugouAccountsState.activeAccount },
            device = { kugouDevice.device() },
            client = CloudHttpClient.api,
        )
        I18n.initialize(this, settings.value.language)
        cutoutRing = CutoutRingSettings(this)
        desktopWidget = DesktopWidgetSettings(this)
        workshop = WorkshopStore(this)
        workshop.reapplyRuntimeOverlays()
        cutoutRingController = btm.m.auraplayer.ui.CutoutRingOverlayController(this, cutoutRing)
        lyricLibrary = btm.m.auraplayer.lyrics.LyricLibraryStore(this)
        lyricsRepository = btm.m.auraplayer.lyrics.LyricsRepository(
            context = this,
            llmConfigProvider = { llmTranslation.current },
            llmApiKeyProvider = { llmTranslation.apiKeyFor() },
            preferEmbeddedLyricsProvider = { nowPlaying.state.value.preferEmbeddedLyrics },
            lyricLibraryProvider = { lyricLibrary },
            preferLyricLibraryProvider = { nowPlaying.state.value.preferLyricLibrary },
            workshopLyricsProvider = { song ->
                song.workshopPluginId?.let { id ->
                    workshop.getSourcePayload(id)?.let { source ->
                        WorkshopClient.sourceLyricsBlocking(source, workshop.getSourceCredentials(id), song)
                    }
                }
            },
            kugouLyricsProvider = { song ->
                if (kugouToken.isBlank()) null
                else runCatching {
                    kotlinx.coroutines.runBlocking {
                        kugouClient.lyrics(song.uri.substringAfter("aura://kugou/", "").substringBefore('?'))
                    }
                }.getOrNull()
            },
        )
        floatingLyrics = FloatingLyricsSettings(this)
        floatingLyricsController = btm.m.auraplayer.ui.FloatingLyricsOverlayController(this, floatingLyrics)
        hyperIslandLyrics = HyperIslandLyricsSettings(this)
        lyriconProviderController = btm.m.auraplayer.playback.LyriconProviderController(this)
        hyperIslandLyricsController = btm.m.auraplayer.playback.HyperIslandLyricsController(this, hyperIslandLyrics)
        btm.m.auraplayer.download.MusicDownloads.resume(this)
        if (btm.m.auraplayer.widget.WidgetUpdateCoordinator.hasActiveWidgets(this)) {
            btm.m.auraplayer.widget.WidgetUpdateCoordinator.requestUpdate(this)
        }
    }
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (settings.value.launcherIconMode == LauncherIconMode.SYSTEM) {
            applyLauncherIconMode(LauncherIconMode.SYSTEM, newConfig)
        }
        cutoutRingController.onConfigurationChanged()
        floatingLyricsController.onConfigurationChanged()
        if (btm.m.auraplayer.widget.WidgetUpdateCoordinator.hasActiveWidgets(this)) {
            btm.m.auraplayer.widget.WidgetUpdateCoordinator.requestUpdate(this)
        }
    }

    internal fun setLauncherIconMode(mode: LauncherIconMode): Boolean {
        if (!applyLauncherIconMode(mode, resources.configuration)) return false
        settings.update { it.copy(launcherIconMode = mode) }
        return true
    }

    private fun applyLauncherIconMode(mode: LauncherIconMode, configuration: Configuration): Boolean {
        val systemDark = configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val useDarkIcon = mode.usesDarkIcon(systemDark)
        val enabled = PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        val disabled = PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        // Give the launcher the same fixed icon for both manual and system-driven selection.
        val aliases = listOf(
            "LauncherLight" to if (useDarkIcon) disabled else enabled,
            "LauncherDark" to if (useDarkIcon) enabled else disabled,
        )
        return runCatching {
            val pm = packageManager
            val changes = aliases.mapNotNull { (alias, state) ->
                val component = ComponentName(packageName, "${MainActivity::class.java.packageName}.$alias")
                if (pm.getComponentEnabledSetting(component) == state) null
                else PackageManager.ComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
            }
            if (changes.isNotEmpty()) pm.setComponentEnabledSettings(changes)
        }.onFailure { Log.w("AuraLauncherIcon", "Could not apply launcher icon mode $mode", it) }.isSuccess
    }

    override fun newImageLoader(context: Context): ImageLoader = ImageLoader.Builder(context)
        .components {
            add(CloudImageResizeInterceptor())
            add(OkHttpNetworkFetcherFactory(callFactory = { CloudHttpClient.media }))
            add(LocalAudioArtworkFetcher.Factory(context))
            add(LocalArtworkThumbnail.Factory { localArtworkThumbnailCache })
        }
        .memoryCache { MemoryCache.Builder().maxSizePercent(context, .15).build() }
        .diskCache { DiskCache.Builder().directory(cacheDir.resolve("artwork").toOkioPath()).maxSizeBytes(256L * 1024 * 1024).build() }
        .build()
    private fun persistAccounts(next: MultiAccountState) {
        accountsState = next
        cookie = next.activeCookie
        val encoded = MultiAccountStateCodec.encode(next)
        if (encoded.isEmpty()) session.clear() else session.save(encoded)
    }
    fun savedAccounts(): List<StoredCloudAccount> = accountsState.accounts
    fun activeStoredAccount(): StoredCloudAccount? = accountsState.activeAccount
    fun neteaseAudioCacheScope(): String {
        activeStoredAccount()?.userId?.takeIf { it > 0L }?.let { return "u$it" }
        val activeCookie = cookie.trim()
        return if (activeCookie.isNotEmpty()) "c${CloudMetadataCache.digest(activeCookie).take(12)}" else "guest"
    }
    fun qqAudioCacheScope(): String {
        activeStoredQqAccount()?.userId?.takeIf { it > 0L }?.let { return "q$it" }
        val uin = qqUin.trim()
        if (uin.isNotEmpty() && uin != "0") return "q$uin"
        val activeCookie = qqCookie.trim()
        return if (activeCookie.isNotEmpty()) "c${CloudMetadataCache.digest(activeCookie).take(12)}" else "guest"
    }
    fun saveAccountSession(user: CloudAccount, cookieValue: String) =
        persistAccounts(MultiAccountStateCodec.upsertAndActivate(accountsState, user, cookieValue))
    fun switchAccount(userId: Long): StoredCloudAccount? {
        persistAccounts(MultiAccountStateCodec.switchActive(accountsState, userId))
        return accountsState.activeAccount
    }
    fun removeAccount(userId: Long): StoredCloudAccount? {
        persistAccounts(MultiAccountStateCodec.removeAccount(accountsState, userId))
        return accountsState.activeAccount
    }
    fun saveCookie(value: String) {
        persistAccounts(MultiAccountState(legacyCookie = value.trim()))
    }
    fun clearCookie() {
        persistAccounts(MultiAccountStateCodec.deactivateActive(accountsState))
    }
    fun useOfficialService() {
        if (endpoint.isNotBlank()) clearCookie()
        endpoint = ""
        getSharedPreferences("aura.cloud", MODE_PRIVATE).edit().remove("endpoint").apply()
    }
    /** Saves the self-hosted QQMusicApi address, QQ number and optional y.qq.com cookie. A blank endpoint uses official QQ endpoints. */
    fun saveQq(endpointValue: String, uin: String, cookieValue: String) {
        val normalized = endpointValue.trim().takeIf { it.isNotEmpty() }?.let { NeteaseApi.normalizeEndpoint(it) }.orEmpty()
        qqEndpoint = normalized
        persistQqAccounts(qqAccountsState.copy(activeUserId = 0L, legacyCookie = cookieValue.trim()))
        qqUin = QqSession.normalizeUin(uin).ifEmpty { QqSession(qqCookie).uin() }
        getSharedPreferences("aura.cloud", MODE_PRIVATE).edit()
            .putString("qqEndpoint", qqEndpoint).putString("qqUin", qqUin).apply()
    }
    fun useQqOfficialService() {
        if (qqEndpoint.isNotBlank()) clearQqSession()
        qqEndpoint = ""
        getSharedPreferences("aura.cloud", MODE_PRIVATE).edit().remove("qqEndpoint").apply()
    }
    fun saveQqAccount(user: CloudAccount, cookieValue: String) {
        persistQqAccounts(MultiAccountStateCodec.upsertAndActivate(qqAccountsState, user, cookieValue))
    }
    private fun persistQqAccounts(next: MultiAccountState) {
        qqAccountsState = next
        qqCookie = next.activeCookie
        qqUin = next.activeAccount?.userId?.toString() ?: QqSession(qqCookie).uin()
        session.saveQq(MultiAccountStateCodec.encode(next))
        getSharedPreferences("aura.cloud", MODE_PRIVATE).edit().putString("qqUin", qqUin).apply()
    }
    fun savedQqAccounts(): List<StoredCloudAccount> = qqAccountsState.accounts
    fun activeStoredQqAccount(): StoredCloudAccount? = qqAccountsState.activeAccount
    fun savedQqAccount(): CloudAccount? = qqAccountsState.activeAccount?.toAccount()
    fun switchQqAccount(userId: Long): StoredCloudAccount? {
        persistQqAccounts(MultiAccountStateCodec.switchActive(qqAccountsState, userId))
        return qqAccountsState.activeAccount
    }
    fun removeQqAccount(userId: Long): StoredCloudAccount? {
        persistQqAccounts(MultiAccountStateCodec.removeAccount(qqAccountsState, userId))
        return qqAccountsState.activeAccount
    }
    fun clearQqSession() = persistQqAccounts(MultiAccountStateCodec.deactivateActive(qqAccountsState))

    // ---- KuGou Concept Edition: same account lifecycle as NetEase and QQ ----
    fun savedKugouAccounts(): List<btm.m.auraplayer.feature.kugou.KugouAccount> = kugouAccountsState.accounts
    fun activeStoredKugouAccount(): btm.m.auraplayer.feature.kugou.KugouAccount? = kugouAccountsState.activeAccount
    fun saveKugouAccount(account: btm.m.auraplayer.feature.kugou.KugouAccount) =
        persistKugou(btm.m.auraplayer.feature.kugou.KugouSessionCodec.upsertAndActivate(kugouAccountsState, account))
    fun updateKugouAccount(account: btm.m.auraplayer.feature.kugou.KugouAccount) =
        persistKugou(btm.m.auraplayer.feature.kugou.KugouSessionCodec.upsertAndActivate(kugouAccountsState, account))
    fun switchKugouAccount(userId: Long): btm.m.auraplayer.feature.kugou.KugouAccount? {
        persistKugou(btm.m.auraplayer.feature.kugou.KugouSessionCodec.switchActive(kugouAccountsState, userId))
        return kugouAccountsState.activeAccount
    }
    fun removeKugouAccount(userId: Long): btm.m.auraplayer.feature.kugou.KugouAccount? {
        persistKugou(btm.m.auraplayer.feature.kugou.KugouSessionCodec.removeAccount(kugouAccountsState, userId))
        return kugouAccountsState.activeAccount
    }
    fun clearKugouSession() = persistKugou(btm.m.auraplayer.feature.kugou.KugouSessionCodec.deactivateActive(kugouAccountsState))
    fun kugouAudioCacheScope(): String {
        activeStoredKugouAccount()?.userId?.takeIf { it > 0L }?.let { return "k$it" }
        return "guest"
    }
    private fun persistKugou(next: btm.m.auraplayer.feature.kugou.KugouAccountsState) {
        kugouAccountsState = next
        kugouToken = next.activeToken
        val encoded = btm.m.auraplayer.feature.kugou.KugouSessionCodec.encode(next)
        if (encoded.isEmpty()) session.clearKugou() else session.saveKugou(encoded)
    }
    fun saveEndpoint(value: String) {
        val normalized = NeteaseApi.normalizeEndpoint(value)
        if (endpoint != normalized) clearCookie()
        endpoint = normalized
        getSharedPreferences("aura.cloud", MODE_PRIVATE).edit().putString("endpoint", normalized).apply()
    }
}
