package Akari.NCM.player.core

import Akari.NCM.player.BuildConfig
import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

enum class LogLevel(val priority: Int, val label: String) {
    VERBOSE(2, "VERBOSE"),
    DEBUG(3, "DEBUG"),
    INFO(4, "INFO"),
    WARN(5, "WARN"),
    ERROR(6, "ERROR");

    companion object {
        fun fromString(value: String): LogLevel {
            return entries.find { it.name.equals(value, ignoreCase = true) || it.label.equals(value, ignoreCase = true) } ?: ERROR
        }
    }
}

object AppLogger {
    private const val PREFS_NAME = "app_logger_prefs"
    private const val KEY_LOG_LEVEL = "log_level"
    private const val KEY_MAX_FILE_SIZE_KB = "max_file_size_kb"
    private const val DEFAULT_MAX_SIZE_KB = 1024L
    private const val LOG_FILE_NAME = "app_log.txt"

    @OptIn(ExperimentalCoroutinesApi::class)
    private val scope = CoroutineScope(Dispatchers.IO.limitedParallelism(1) + SupervisorJob())
    private var logDir: File? = null
    private var logFile: File? = null
    private var crashHandlerInstalled = false

    private val defaultLogLevel: LogLevel
        get() = if (BuildConfig.DEBUG) LogLevel.DEBUG else LogLevel.WARN

    private val _currentLevel = MutableStateFlow(defaultLogLevel)
    val currentLevel: StateFlow<LogLevel> = _currentLevel.asStateFlow()

    private val _maxFileSizeKb = MutableStateFlow(DEFAULT_MAX_SIZE_KB)
    val maxFileSizeKb: StateFlow<Long> = _maxFileSizeKb.asStateFlow()

    private val timeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault())
    private val pendingLines = ConcurrentLinkedQueue<String>()
    private val drainScheduled = AtomicBoolean(false)
    private var bufferedWriter: BufferedWriter? = null
    private var bufferedFile: File? = null
    private var currentFileBytes: Long = 0L

    fun init(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val fallbackLevel = defaultLogLevel.name
        val levelStr = prefs.getString(KEY_LOG_LEVEL, fallbackLevel) ?: fallbackLevel
        _currentLevel.value = LogLevel.fromString(levelStr)
        _maxFileSizeKb.value = prefs.getLong(KEY_MAX_FILE_SIZE_KB, DEFAULT_MAX_SIZE_KB)

        val dir = File(context.filesDir, "logs")
        if (!dir.exists()) {
            dir.mkdirs()
        }
        logDir = dir
        logFile = File(dir, LOG_FILE_NAME)

        if (!crashHandlerInstalled) {
            crashHandlerInstalled = true
            val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                e("CrashHandler", "Uncaught exception in thread '${thread.name}': ${throwable.message}", throwable)
                flush()
                defaultHandler?.uncaughtException(thread, throwable)
            }
        }
    }

    fun flush() {
        drainPendingLinesSync(forceFlush = true)
        runBlocking {
            val children = scope.coroutineContext[Job]?.children?.toList().orEmpty()
            children.forEach { it.join() }
        }
        drainPendingLinesSync(forceFlush = true)
    }

    fun setLogLevel(context: Context, level: LogLevel) {
        _currentLevel.value = level
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LOG_LEVEL, level.name)
            .apply()
    }

    fun setMaxFileSizeKb(context: Context, sizeKb: Long) {
        val validSize = if (sizeKb < 64L) 64L else sizeKb
        _maxFileSizeKb.value = validSize
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_MAX_FILE_SIZE_KB, validSize)
            .apply()
        flush()
        checkAndRotateLogFile()
    }

    fun v(tag: String, message: String, throwable: Throwable? = null): Int {
        log(LogLevel.VERBOSE, tag, message, throwable)
        return 0
    }

    fun d(tag: String, message: String, throwable: Throwable? = null): Int {
        log(LogLevel.DEBUG, tag, message, throwable)
        return 0
    }

    fun i(tag: String, message: String, throwable: Throwable? = null): Int {
        log(LogLevel.INFO, tag, message, throwable)
        return 0
    }

    fun w(tag: String, message: String, throwable: Throwable? = null): Int {
        log(LogLevel.WARN, tag, message, throwable)
        return 0
    }

    fun w(tag: String, throwable: Throwable): Int {
        return w(tag, throwable.message ?: "", throwable)
    }

    fun e(tag: String, message: String, throwable: Throwable? = null): Int {
        log(LogLevel.ERROR, tag, message, throwable)
        return 0
    }

    fun log(level: LogLevel, tag: String, message: String, throwable: Throwable? = null) {
        runCatching {
            when (level) {
                LogLevel.VERBOSE -> Log.v(tag, message, throwable)
                LogLevel.DEBUG -> Log.d(tag, message, throwable)
                LogLevel.INFO -> Log.i(tag, message, throwable)
                LogLevel.WARN -> Log.w(tag, message, throwable)
                LogLevel.ERROR -> Log.e(tag, message, throwable)
            }
        }

        if (level.priority < _currentLevel.value.priority) {
            return
        }

        val timestamp = synchronized(timeFormat) { timeFormat.format(Date()) }
        val stackTrace = throwable?.let {
            "\n" + runCatching { Log.getStackTraceString(it) }.getOrElse { it.stackTraceToString() }
        } ?: ""
        val line = "[$timestamp] [${level.label}] [$tag]: $message$stackTrace\n"

        pendingLines.add(line)
        val urgentFlush = level.priority >= LogLevel.ERROR.priority
        if (drainScheduled.compareAndSet(false, true)) {
            scope.launch {
                try {
                    drainPendingLinesSync(forceFlush = urgentFlush)
                } finally {
                    drainScheduled.set(false)
                    if (pendingLines.isNotEmpty() && drainScheduled.compareAndSet(false, true)) {
                        scope.launch {
                            try {
                                drainPendingLinesSync(forceFlush = true)
                            } finally {
                                drainScheduled.set(false)
                            }
                        }
                    }
                }
            }
        }
    }

    @Synchronized
    private fun closeWriterLocked() {
        runCatching { bufferedWriter?.flush() }
        runCatching { bufferedWriter?.close() }
        bufferedWriter = null
        bufferedFile = null
    }

    @Synchronized
    private fun ensureWriterLocked(file: File): BufferedWriter {
        if (bufferedWriter != null && bufferedFile == file && file.exists()) {
            return bufferedWriter!!
        }
        closeWriterLocked()
        if (!file.exists()) {
            file.parentFile?.mkdirs()
            file.createNewFile()
        }
        currentFileBytes = file.length()
        val writer = BufferedWriter(FileWriter(file, true), 8192)
        bufferedWriter = writer
        bufferedFile = file
        return writer
    }

    @Synchronized
    private fun drainPendingLinesSync(forceFlush: Boolean) {
        val file = logFile ?: return
        var wroteAny = false
        try {
            val maxBytes = _maxFileSizeKb.value * 1024L
            while (true) {
                val line = pendingLines.poll() ?: break
                val lineBytes = line.toByteArray(Charsets.UTF_8).size
                if (bufferedWriter == null || bufferedFile != file || !file.exists()) {
                    ensureWriterLocked(file)
                }
                if (currentFileBytes + lineBytes > maxBytes) {
                    rotateFile(file)
                }
                val writer = ensureWriterLocked(file)
                writer.write(line)
                currentFileBytes += lineBytes
                wroteAny = true
            }
            if (wroteAny || forceFlush) {
                bufferedWriter?.flush()
            }
        } catch (e: Exception) {
            closeWriterLocked()
            Log.e("AppLogger", "Failed to write log batch: ${e.message}")
        }
    }

    @Synchronized
    private fun checkAndRotateLogFile() {
        val file = logFile ?: return
        if (file.exists() && file.length() > _maxFileSizeKb.value * 1024L) {
            rotateFile(file)
        }
    }

    private fun rotateFile(file: File) {
        try {
            closeWriterLocked()
            val oldBackup = File(file.parentFile, "app_log.1.txt")
            if (oldBackup.exists()) {
                oldBackup.delete()
            }
            file.renameTo(oldBackup)
            file.createNewFile()
            currentFileBytes = 0L
        } catch (e: Exception) {
            Log.e("AppLogger", "Failed to rotate log file: ${e.message}")
        }
    }

    fun getLogContent(): String {
        flush()
        return readLogContentInternal()
    }

    @Synchronized
    private fun readLogContentInternal(): String {
        val file = logFile
        if (file == null || !file.exists()) return "暂无日志记录"
        val oldBackup = File(file.parentFile, "app_log.1.txt")
        val sb = StringBuilder()
        if (oldBackup.exists()) {
            try {
                sb.append(oldBackup.readText())
            } catch (e: Exception) {
                Log.e("AppLogger", "Failed to read backup log: ${e.message}")
            }
        }
        try {
            sb.append(file.readText())
        } catch (e: Exception) {
            Log.e("AppLogger", "Failed to read current log: ${e.message}")
        }
        return if (sb.isEmpty()) "暂无日志记录" else sb.toString()
    }

    fun clearLogs() {
        flush()
        synchronized(this) {
            closeWriterLocked()
            pendingLines.clear()
            currentFileBytes = 0L
            val dir = logDir ?: return
            dir.listFiles()?.forEach { it.delete() }
            logFile = File(dir, LOG_FILE_NAME)
        }
    }

    internal fun buildExportHeader(context: Context): String {
        val versionName = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull().orEmpty().ifBlank { BuildConfig.VERSION_NAME }
        val branch = BuildConfig.GIT_BRANCH.trim().ifBlank { "unknown" }
        val refType = BuildConfig.GIT_REF_TYPE.trim().ifBlank { "branch" }
        val buildChannel = BuildConfig.BUILD_CHANNEL.trim().ifBlank { "local" }
        val releaseTag = BuildConfig.BUILD_RELEASE_TAG.trim()
        val commitSha = BuildConfig.GIT_COMMIT_SHA.trim().ifBlank { "unknown" }
        val runNumber = BuildConfig.GITHUB_RUN_NUMBER.trim()
        val exportTime = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())

        return buildString {
            appendLine("=== Ame Player Build Info ===")
            appendLine("Package: ${context.packageName}")
            appendLine("Version: $versionName (${BuildConfig.VERSION_CODE})")
            appendLine(
                if (releaseTag.isNotBlank()) "Build Channel: $buildChannel ($releaseTag)"
                else "Build Channel: $buildChannel"
            )
            appendLine("Build Branch: $branch ($refType)")
            appendLine("Commit SHA: $commitSha")
            if (runNumber.isNotBlank()) {
                appendLine("Build Run: #$runNumber")
            }
            appendLine("Export Time: $exportTime")
            appendLine("=============================")
            appendLine()
        }
    }

    fun exportToFormat(context: Context, format: ExportFormat): File? {
        val dir = File(context.cacheDir, "logs")
        if (!dir.exists()) {
            dir.mkdirs()
        }
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
        val content = getLogContent()
        val plainHeader = buildExportHeader(context)
        val versionName = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull().orEmpty().ifBlank { BuildConfig.VERSION_NAME }
        val branch = BuildConfig.GIT_BRANCH.trim().ifBlank { "unknown" }
        val refType = BuildConfig.GIT_REF_TYPE.trim().ifBlank { "branch" }
        val buildChannel = BuildConfig.BUILD_CHANNEL.trim().ifBlank { "local" }
        val releaseTag = BuildConfig.BUILD_RELEASE_TAG.trim()
        val commitSha = BuildConfig.GIT_COMMIT_SHA.trim().ifBlank { "unknown" }
        val runNumber = BuildConfig.GITHUB_RUN_NUMBER.trim()

        return when (format) {
            ExportFormat.LOG -> {
                val outFile = File(dir, "ame_player_log_$timestamp.log")
                outFile.writeText(plainHeader + content)
                outFile
            }
            ExportFormat.MD -> {
                val outFile = File(dir, "ame_player_log_$timestamp.md")
                val mdContent = buildString {
                    appendLine("# Ame Player 运行日志")
                    appendLine()
                    appendLine("- 安装包版本: $versionName (${BuildConfig.VERSION_CODE})")
                    appendLine(
                        if (releaseTag.isNotBlank()) "- 构建通道: $buildChannel ($releaseTag)"
                        else "- 构建通道: $buildChannel"
                    )
                    appendLine("- 提交分支: $branch ($refType)")
                    appendLine("- 提交 SHA: $commitSha")
                    if (runNumber.isNotBlank()) {
                        appendLine("- 构建编号: #$runNumber")
                    }
                    appendLine("- 包名: ${context.packageName}")
                    appendLine("- 导出时间: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())}")
                    appendLine("- 当前设置等级: ${_currentLevel.value.label}")
                    appendLine("- 大小限制: ${_maxFileSizeKb.value} KB")
                    appendLine()
                    appendLine("## 日志内容")
                    appendLine()
                    appendLine("```log")
                    appendLine(content)
                    appendLine("```")
                }
                outFile.writeText(mdContent)
                outFile
            }
            ExportFormat.ZIP -> {
                val outFile = File(dir, "ame_player_log_$timestamp.zip")
                val logText = plainHeader + content
                try {
                    ZipOutputStream(FileOutputStream(outFile)).use { zos ->
                        val entry = ZipEntry("ame_player_log_$timestamp.log")
                        zos.putNextEntry(entry)
                        zos.write(logText.toByteArray(Charsets.UTF_8))
                        zos.closeEntry()
                    }
                    outFile
                } catch (e: Exception) {
                    Log.e("AppLogger", "Failed to export zip log: ${e.message}")
                    null
                }
            }
        }
    }

    enum class ExportFormat(val extension: String, val mimeType: String) {
        LOG("log", "text/plain"),
        MD("md", "text/markdown"),
        ZIP("zip", "application/zip")
    }
}