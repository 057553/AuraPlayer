// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.data

import android.content.Context
import android.os.Build
import android.os.Process
import btm.m.auraplayer.BuildConfig
import btm.m.auraplayer.lyrics.LlmRawOutputExportFormat
import btm.m.auraplayer.lyrics.LlmRawOutputExporter
import btm.m.auraplayer.lyrics.LlmRawOutputHistoryStore
import btm.m.auraplayer.rear.RearPrivilegeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

enum class AppLogLevel(val code: Char, val priority: Int) {
    VERBOSE('V', 2),
    DEBUG('D', 3),
    INFO('I', 4),
    WARN('W', 5),
    ERROR('E', 6),
    ASSERT('F', 7),
    ;

    companion object {
        fun fromChar(ch: Char): AppLogLevel = when (ch.uppercaseChar()) {
            'V' -> VERBOSE
            'D' -> DEBUG
            'I' -> INFO
            'W' -> WARN
            'E' -> ERROR
            'F', 'A' -> ASSERT
            else -> INFO
        }
    }
}

data class AppLogEntry(
    val id: Int,
    val timestamp: String,
    val pid: Int,
    val tid: Int,
    val level: AppLogLevel,
    val tag: String,
    val message: String,
    val rawLine: String,
)

data class CrashLogRecord(
    val file: File,
    val fileName: String,
    val timestampMs: Long,
    val summary: String,
    val sizeBytes: Long,
)

enum class LogExportItem {
    APP_LOGCAT,
    CRASH_REPORTS,
    DEVICE_AND_APP_INFO,
    PERFORMANCE_SNAPSHOT,
    PLAYBACK_AUDIO_STATE,
    SETTINGS_SUMMARY,
    LLM_RAW_HISTORY,
}

data class LogExportOptions(
    val items: Set<LogExportItem> = defaultRecommendedItems(),
    val redactSensitive: Boolean = true,
    val filteredLogcatOnly: Boolean = false,
) {
    companion object {
        fun defaultRecommendedItems(): Set<LogExportItem> = linkedSetOf(
            LogExportItem.APP_LOGCAT,
            LogExportItem.CRASH_REPORTS,
            LogExportItem.DEVICE_AND_APP_INFO,
            LogExportItem.PERFORMANCE_SNAPSHOT,
            LogExportItem.PLAYBACK_AUDIO_STATE,
        )

        fun logsOnlyItems(): Set<LogExportItem> = linkedSetOf(
            LogExportItem.APP_LOGCAT,
            LogExportItem.CRASH_REPORTS,
        )

        fun allItems(): Set<LogExportItem> = LogExportItem.entries.toCollection(LinkedHashSet())
    }
}

data class LogExportContext(
    val allLogEntries: List<AppLogEntry>,
    val filteredLogEntries: List<AppLogEntry>,
    val crashRecords: List<CrashLogRecord>,
    val privilegeState: RearPrivilegeState,
    val uiSummary: String,
    val audioPipelineSummary: String,
    val playbackStateDetails: String,
    val settingsSummary: String,
)

object AppLogManager {
    private const val LOG_ROOT_DIR = "aura-logs"
    private const val CRASH_DIR = "crashes"
    private const val SHARE_DIR = "log-share"
    private const val MAX_CRASH_FILES = 20
    private const val DEFAULT_MAX_LINES = 1500

    private val THREADTIME_REGEX = Regex(
        """^(\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2}\.\d{3})\s+(\d+)\s+(\d+)\s+([VDIWEFA])\s+(.+?)\s*:\s?(.*)$""",
    )

    private val AURA_TAG_PREFIXES = listOf(
        "Aura",
        "UsbAudio",
        "UsbExclusive",
        "UsbStreaming",
        "HyperIsland",
        "Lyricon",
        "Netease",
        "QqMusic",
        "RearScreen",
        "ExoPlayer",
        "Media3",
        "AudioTrack",
        "AudioFlinger",
        "FFmpeg",
        "Ffmpeg",
        "AndroidRuntime",
        "FATAL",
    )

    @Volatile
    private var crashHandlerInstalled = false

    fun installCrashHandler(context: Context) {
        if (crashHandlerInstalled) return
        synchronized(this) {
            if (crashHandlerInstalled) return
            val appContext = context.applicationContext
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                runCatching { writeCrashReport(appContext, thread, throwable) }
                previous?.uncaughtException(thread, throwable)
            }
            crashHandlerInstalled = true
        }
    }

    private fun crashDir(context: Context): File =
        context.applicationContext.filesDir.resolve(LOG_ROOT_DIR).resolve(CRASH_DIR)

    fun shareDir(context: Context): File =
        context.applicationContext.cacheDir.resolve(SHARE_DIR).apply { mkdirs() }

    private fun writeCrashReport(context: Context, thread: Thread, throwable: Throwable) {
        val dir = crashDir(context)
        if (!dir.exists()) dir.mkdirs()
        val now = Date()
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(now)
        val file = dir.resolve("crash_$stamp.log")
        val stack = StringWriter().also { sw ->
            throwable.printStackTrace(PrintWriter(sw))
        }.toString()
        val content = buildString {
            appendLine("=== Aura Player Crash Report ===")
            appendLine("Time: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.US).format(now)}")
            appendLine("Version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · ${BuildConfig.BUILD_DATE}")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
            appendLine("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            appendLine("ABIs: ${Build.SUPPORTED_ABIS.joinToString(", ")}")
            appendLine("Thread: ${thread.name} (id=${thread.id})")
            appendLine("Exception: ${throwable.javaClass.name}: ${throwable.message.orEmpty()}")
            appendLine()
            append(stack)
        }
        file.writeText(content, Charsets.UTF_8)
        pruneOldCrashFiles(dir)
    }

    private fun pruneOldCrashFiles(dir: File) {
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".log") }
            ?.sortedByDescending { it.lastModified() }
            ?: return
        if (files.size > MAX_CRASH_FILES) {
            files.drop(MAX_CRASH_FILES).forEach { runCatching { it.delete() } }
        }
    }

    suspend fun listCrashReports(context: Context): List<CrashLogRecord> = withContext(Dispatchers.IO) {
        val dir = crashDir(context)
        if (!dir.isDirectory) return@withContext emptyList()
        dir.listFiles { f -> f.isFile && f.name.endsWith(".log") }
            ?.sortedByDescending { it.lastModified() }
            ?.map { file ->
                val summary = runCatching {
                    file.bufferedReader(Charsets.UTF_8).useLines { lines ->
                        lines.firstOrNull { it.startsWith("Exception:") }
                            ?.removePrefix("Exception:")
                            ?.trim()
                            ?.ifBlank { null }
                            ?: lines.firstOrNull { it.isNotBlank() }
                            ?: file.name
                    }
                }.getOrDefault(file.name)
                CrashLogRecord(
                    file = file,
                    fileName = file.name,
                    timestampMs = file.lastModified(),
                    summary = summary,
                    sizeBytes = file.length(),
                )
            }
            .orEmpty()
    }

    suspend fun readCrashReport(record: CrashLogRecord): String = withContext(Dispatchers.IO) {
        runCatching { record.file.readText(Charsets.UTF_8) }.getOrDefault("")
    }

    suspend fun deleteCrashReport(record: CrashLogRecord): Boolean = withContext(Dispatchers.IO) {
        runCatching { record.file.delete() }.getOrDefault(false)
    }

    suspend fun clearCrashReports(context: Context): Int = withContext(Dispatchers.IO) {
        val dir = crashDir(context)
        if (!dir.isDirectory) return@withContext 0
        var removed = 0
        dir.listFiles { f -> f.isFile && f.name.endsWith(".log") }?.forEach { file ->
            if (runCatching { file.delete() }.getOrDefault(false)) removed++
        }
        removed
    }

    suspend fun collectLogcat(maxLines: Int = DEFAULT_MAX_LINES): List<AppLogEntry> = withContext(Dispatchers.IO) {
        val pid = Process.myPid().toString()
        val lines = runCatching {
            val process = ProcessBuilder(
                "logcat",
                "-d",
                "-v",
                "threadtime",
                "--pid=$pid",
                "-t",
                maxLines.coerceIn(100, 5000).toString(),
            ).redirectErrorStream(true).start()
            val collected = mutableListOf<String>()
            BufferedReader(InputStreamReader(process.inputStream, Charsets.UTF_8)).use { reader ->
                var line = reader.readLine()
                while (line != null) {
                    collected.add(line)
                    line = reader.readLine()
                }
            }
            process.waitFor()
            collected
        }.getOrElse { emptyList() }
        parseLogcatLines(lines)
    }

    suspend fun clearLogcatBuffer(): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val process = ProcessBuilder("logcat", "-c").redirectErrorStream(true).start()
            process.waitFor() == 0
        }.getOrDefault(false)
    }

    internal fun parseLogcatLines(lines: List<String>): List<AppLogEntry> {
        val result = ArrayList<AppLogEntry>(lines.size)
        var nextId = 1
        for (raw in lines) {
            if (raw.isBlank() || raw.startsWith("--------- beginning of")) continue
            val match = THREADTIME_REGEX.matchEntire(raw)
            if (match != null) {
                val ts = match.groupValues[1]
                val pid = match.groupValues[2].toIntOrNull() ?: 0
                val tid = match.groupValues[3].toIntOrNull() ?: 0
                val level = AppLogLevel.fromChar(match.groupValues[4].firstOrNull() ?: 'I')
                val tag = match.groupValues[5].trim()
                val message = match.groupValues[6]
                result.add(
                    AppLogEntry(
                        id = nextId++,
                        timestamp = ts,
                        pid = pid,
                        tid = tid,
                        level = level,
                        tag = tag,
                        message = message,
                        rawLine = raw,
                    ),
                )
            } else if (result.isNotEmpty()) {
                val prev = result[result.lastIndex]
                result[result.lastIndex] = prev.copy(
                    message = if (prev.message.isEmpty()) raw else "${prev.message}\n$raw",
                    rawLine = "${prev.rawLine}\n$raw",
                )
            } else {
                result.add(
                    AppLogEntry(
                        id = nextId++,
                        timestamp = "",
                        pid = Process.myPid(),
                        tid = 0,
                        level = AppLogLevel.INFO,
                        tag = "logcat",
                        message = raw,
                        rawLine = raw,
                    ),
                )
            }
        }
        return result
    }

    fun isAuraRelatedTag(tag: String): Boolean {
        if (tag.isBlank()) return false
        return AURA_TAG_PREFIXES.any { prefix ->
            tag.contains(prefix, ignoreCase = true)
        }
    }

    fun filterEntries(
        entries: List<AppLogEntry>,
        minLevel: AppLogLevel?,
        query: String,
        auraTagsOnly: Boolean,
        pinnedTag: String?,
    ): List<AppLogEntry> {
        val trimmedQuery = query.trim()
        val pinned = pinnedTag?.trim()?.takeIf { it.isNotEmpty() }
        return entries.filter { entry ->
            if (minLevel != null && entry.level.priority < minLevel.priority) return@filter false
            if (auraTagsOnly && !isAuraRelatedTag(entry.tag)) return@filter false
            if (pinned != null && !entry.tag.equals(pinned, ignoreCase = true)) return@filter false
            if (trimmedQuery.isNotEmpty()) {
                val matched = entry.tag.contains(trimmedQuery, ignoreCase = true) ||
                    entry.message.contains(trimmedQuery, ignoreCase = true) ||
                    entry.timestamp.contains(trimmedQuery, ignoreCase = true)
                if (!matched) return@filter false
            }
            true
        }
    }

    fun formatEntriesAsText(entries: List<AppLogEntry>, redact: Boolean): String {
        val raw = entries.joinToString("\n") { it.rawLine }
        return if (redact) redactSensitiveText(raw) else raw
    }

    internal fun redactSensitiveText(text: String): String {
        if (text.isEmpty()) return text
        var out = text
        // Redact Bearer tokens and Authorization headers.
        out = out.replace(Regex("""(?i)(Authorization\s*[:=]\s*Bearer\s+)[^\s,;'"}\]]+"""), "$1[REDACTED]")
        out = out.replace(Regex("""(?i)(Bearer\s+)[A-Za-z0-9._\-]{12,}"""), "$1[REDACTED]")
        // Redact common cookie / session / token key-value pairs.
        out = out.replace(
            Regex("""(?i)\b(MUSIC_U|qm_keyst|qqmusic_key|__csrf|cookie|set-cookie|api[_-]?key|access[_-]?token|refresh[_-]?token|secret|password|passwd|token)\s*([:=])\s*([^\s;,&'"}\]]+)"""),
            "$1$2[REDACTED]",
        )
        // Redact OpenAI / Anthropic / Gemini style keys.
        out = out.replace(Regex("""\b(sk-[A-Za-z0-9_\-]{12,}|AIza[0-9A-Za-z_\-]{20,})\b"""), "[REDACTED_KEY]")
        // Redact email addresses.
        out = out.replace(Regex("""\b[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}\b"""), "[REDACTED_EMAIL]")
        return out
    }

    fun suggestedZipFileName(now: Date = Date()): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(now)
        return "AuraPlayer_Logs_$stamp.zip"
    }

    fun suggestedTxtFileName(now: Date = Date()): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(now)
        return "AuraPlayer_Logcat_$stamp.txt"
    }

    suspend fun writeExportZip(
        context: Context,
        options: LogExportOptions,
        exportContext: LogExportContext,
        output: OutputStream,
    ) = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val redact = options.redactSensitive
        fun maybeRedact(input: String): String = if (redact) redactSensitiveText(input) else input

        val includedEntries = mutableListOf<String>()
        val now = Date()
        val isoTime = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(now)

        ZipOutputStream(output.buffered()).use { zip ->
            fun addTextEntry(path: String, content: String) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
                includedEntries.add(path)
            }

            if (LogExportItem.APP_LOGCAT in options.items) {
                val targetEntries = if (options.filteredLogcatOnly) {
                    exportContext.filteredLogEntries
                } else {
                    exportContext.allLogEntries
                }
                val header = buildString {
                    appendLine("# Aura Player Logcat Export")
                    appendLine("# Exported: $isoTime")
                    appendLine("# Scope: ${if (options.filteredLogcatOnly) "Filtered" else "Full"} (${targetEntries.size} entries)")
                    appendLine("# Redacted: $redact")
                    appendLine()
                }
                val body = formatEntriesAsText(targetEntries, redact)
                addTextEntry("logs/app-logcat.txt", header + body + "\n")
            }

            if (LogExportItem.CRASH_REPORTS in options.items && exportContext.crashRecords.isNotEmpty()) {
                for (record in exportContext.crashRecords) {
                    val content = runCatching { record.file.readText(Charsets.UTF_8) }.getOrDefault("")
                    if (content.isNotEmpty()) {
                        addTextEntry("crashes/${record.fileName}", maybeRedact(content))
                    }
                }
            }

            if (LogExportItem.DEVICE_AND_APP_INFO in options.items) {
                val deviceInfo = buildDeviceInfoText(appContext, exportContext.privilegeState, exportContext.uiSummary, isoTime)
                addTextEntry("device-info.txt", maybeRedact(deviceInfo))
            }

            if (LogExportItem.PERFORMANCE_SNAPSHOT in options.items) {
                val cpuSampler = ProcessCpuSampler()
                val refreshRate = runCatching { appContext.display?.refreshRate ?: 60f }.getOrDefault(60f)
                val perfSnapshot = PerformanceMonitorCollector.collectStandard(
                    context = appContext,
                    fps = 0f,
                    frameTimeMs = 0f,
                    refreshRateHz = refreshRate,
                    jankFrames = 0,
                    totalFrames = 0,
                    cpuSampler = cpuSampler,
                )
                val diskCache = PerformanceMonitorCollector.collectDiskCache(appContext)
                val report = PerformanceMonitorCollector.buildDiagnosticReport(
                    snapshot = perfSnapshot,
                    diskCache = diskCache,
                    privileged = null,
                    privilegeState = exportContext.privilegeState,
                    audioPipelineSummary = exportContext.audioPipelineSummary,
                    uiSummary = exportContext.uiSummary,
                )
                addTextEntry("performance-snapshot.txt", maybeRedact(report) + "\n")
            }

            if (LogExportItem.PLAYBACK_AUDIO_STATE in options.items) {
                addTextEntry("audio-playback-state.txt", maybeRedact(exportContext.playbackStateDetails) + "\n")
            }

            if (LogExportItem.SETTINGS_SUMMARY in options.items) {
                addTextEntry("settings-summary.txt", maybeRedact(exportContext.settingsSummary) + "\n")
            }

            if (LogExportItem.LLM_RAW_HISTORY in options.items) {
                val records = runCatching { LlmRawOutputHistoryStore.list(appContext.cacheDir) }.getOrDefault(emptyList())
                val usedNames = hashSetOf<String>()
                for (record in records) {
                    val baseName = LlmRawOutputExporter.suggestedFileName(record, LlmRawOutputExportFormat.JSON)
                    var candidate = baseName
                    var suffix = 2
                    while (!usedNames.add(candidate)) {
                        candidate = "${baseName.removeSuffix(".json")}_$suffix.json"
                        suffix++
                    }
                    val payload = LlmRawOutputExporter.export(record, LlmRawOutputExportFormat.JSON)
                    addTextEntry("llm-raw-history/$candidate", maybeRedact(payload))
                }
            }

            val manifest = buildString {
                appendLine("Aura Player Diagnostic Log Bundle")
                appendLine("Exported At: $isoTime")
                appendLine("App Version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · ${BuildConfig.BUILD_DATE}")
                appendLine("Sensitive Data Redacted: $redact")
                appendLine("Filtered Logcat Only: ${options.filteredLogcatOnly}")
                appendLine("Selected Categories: ${options.items.joinToString(", ") { it.name }}")
                appendLine()
                appendLine("Included Files (${includedEntries.size}):")
                includedEntries.forEach { appendLine(" - $it") }
            }
            addTextEntry("README.txt", manifest)
        }
    }

    private fun buildDeviceInfoText(
        context: Context,
        privilegeState: RearPrivilegeState,
        uiSummary: String,
        exportedAt: String,
    ): String = buildString {
        val dm = context.resources.displayMetrics
        appendLine("Aura Player Environment & Device Info")
        appendLine("Exported At: $exportedAt")
        appendLine("Package: ${context.packageName}")
        appendLine("Version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        appendLine("Build Date: ${BuildConfig.BUILD_DATE}")
        appendLine("Manufacturer: ${Build.MANUFACTURER}")
        appendLine("Brand: ${Build.BRAND}")
        appendLine("Model: ${Build.MODEL} (${Build.DEVICE})")
        appendLine("Product: ${Build.PRODUCT}")
        appendLine("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
        appendLine("Security Patch: ${Build.VERSION.SECURITY_PATCH}")
        appendLine("ABIs: ${Build.SUPPORTED_ABIS.joinToString(", ")}")
        appendLine("Screen: ${dm.widthPixels}x${dm.heightPixels} (${dm.densityDpi} dpi)")
        appendLine("Locale: ${Locale.getDefault().toLanguageTag()}")
        appendLine("Privilege: ${privilegeState.name}")
        appendLine("UI Pipeline: $uiSummary")
        appendLine("PID: ${Process.myPid()}")
    }
}
