package com.bjd.iriscraft.core.model

import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max

/**
 * Plain-text diagnosis result explaining why an export failed or why the app crashed.
 */
data class FailureDiagnosisSummary(
    val category: String,
    val plainReason: String,
    val suggestion: String
)

/**
 * Snapshot state shown in Settings & Error Dialogs so users immediately see why crashes/failures occurred
 * without including any image/bitmap/canvas graphics data.
 */
data class DiagnosticsSnapshot(
    val hasCrashRecord: Boolean,
    val hasExportFailure: Boolean,
    val hasUncleanExitDuringExport: Boolean,
    val headlineReason: String,
    val headlineSuggestion: String,
    val eventCount: Int,
    val lastUpdatedText: String?
)

/**
 * Pure-Kotlin / JVM thread-safe runtime & crash diagnostic recorder shared across all modules.
 *
 * Strict privacy & payload rule:
 * - Records ONLY plain UTF-8 text operational traces, memory telemetry, failure diagnoses, and stack traces.
 * - NEVER embeds any Bitmaps, PNG/JPEG bytes, Canvas snapshots, or Base64 graphics data.
 */
object AppRuntimeDiagnostics {

    private const val MAX_MEMORY_EVENTS = 500
    private const val MAX_LOG_FILE_BYTES = 320 * 1024L
    private const val LOG_FILE_NAME = "runtime_diagnostics.txt"
    private const val CRASH_FILE_NAME = "last_crash.txt"
    private const val EXPORT_FAIL_FILE_NAME = "last_export_failure.txt"
    private const val ACTIVE_OP_MARKER_NAME = "active_op.marker"

    private val lock = Any()
    private val events = ArrayDeque<String>(MAX_MEMORY_EVENTS)
    private val timeFormat = ThreadLocal.withInitial {
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    }
    private val fileTimestampFormat = ThreadLocal.withInitial {
        SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
    }

    @Volatile
    private var logsDir: File? = null

    @Volatile
    private var appVersionLabel: String = "unknown"

    @Volatile
    private var deviceLabel: String = "JVM"

    @Volatile
    private var previousHandler: Thread.UncaughtExceptionHandler? = null

    @Volatile
    private var handlerInstalled: Boolean = false

    @Volatile
    private var uncleanExitNotice: String? = null

    @Volatile
    private var lastCrashText: String? = null

    @Volatile
    private var lastExportFailureText: String? = null

    @Volatile
    private var lastCrashDiagnosis: FailureDiagnosisSummary? = null

    @Volatile
    private var lastExportFailureDiagnosis: FailureDiagnosisSummary? = null

    @Volatile
    private var lastUpdatedTimeText: String? = null

    fun init(
        directory: File,
        appVersionName: String,
        appVersionCode: Int,
        deviceSummary: String
    ) {
        synchronized(lock) {
            directory.mkdirs()
            logsDir = directory
            appVersionLabel = "v$appVersionName ($appVersionCode)"
            deviceLabel = deviceSummary.trim().ifEmpty { "Unknown Device" }

            // Restore persisted crash / failure / unclean-termination context from previous session
            val crashFile = File(directory, CRASH_FILE_NAME)
            if (crashFile.exists() && crashFile.length() > 0L) {
                lastCrashText = runCatching { crashFile.readText(Charsets.UTF_8) }.getOrNull()
                lastCrashDiagnosis = lastCrashText?.let { extractPersistedDiagnosis(it) }
            }

            val failFile = File(directory, EXPORT_FAIL_FILE_NAME)
            if (failFile.exists() && failFile.length() > 0L) {
                lastExportFailureText = runCatching { failFile.readText(Charsets.UTF_8) }.getOrNull()
                lastExportFailureDiagnosis = lastExportFailureText?.let { extractPersistedDiagnosis(it) }
            }

            val markerFile = File(directory, ACTIVE_OP_MARKER_NAME)
            if (markerFile.exists() && markerFile.length() > 0L) {
                val markerBody = runCatching { markerFile.readText(Charsets.UTF_8).trim() }.getOrNull().orEmpty()
                markerFile.delete()
                if (markerBody.isNotEmpty()) {
                    val notice = "检测到上次执行[$markerBody]过程中应用突然中止（极可能是导出分辨率过高触发系统低内存强杀或原生层崩溃）"
                    uncleanExitNotice = notice
                    appendEventLocked("WARN", "RECOVERY", notice)
                }
            }

            // Load recent persisted tail lines into in-memory ring buffer so exported logs retain previous session history
            val logFile = File(directory, LOG_FILE_NAME)
            if (logFile.exists() && logFile.length() > 0L && events.isEmpty()) {
                val tailLines = runCatching {
                    logFile.readLines(Charsets.UTF_8).takeLast(MAX_MEMORY_EVENTS / 2)
                }.getOrDefault(emptyList())
                tailLines.forEach { enqueueEventLocked(it) }
            }

            appendEventLocked("INFO", "APP_INIT", "启动完成 | $appVersionLabel | $deviceLabel | ${formatMemoryState()}")
        }
    }

    fun installUncaughtExceptionHandler() {
        synchronized(lock) {
            if (handlerInstalled) return
            val existing = Thread.getDefaultUncaughtExceptionHandler()
            previousHandler = existing
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                runCatching {
                    recordUncaughtCrash(thread.name, throwable)
                }
                existing?.uncaughtException(thread, throwable)
            }
            handlerInstalled = true
        }
    }

    fun logInfo(tag: String, message: String) {
        synchronized(lock) {
            appendEventLocked("INFO", tag, message)
        }
    }

    fun logWarning(tag: String, message: String) {
        synchronized(lock) {
            appendEventLocked("WARN", tag, message)
        }
    }

    fun logError(tag: String, message: String, throwable: Throwable? = null) {
        synchronized(lock) {
            val diag = if (throwable != null) diagnoseThrowable(throwable, message) else null
            val fullLine = if (diag != null) {
                "$message | 原因=${diag.plainReason}"
            } else {
                message
            }
            appendEventLocked("ERROR", tag, fullLine)
            if (throwable != null) {
                val trace = formatStackTrace(throwable, maxLines = 18)
                appendEventLocked("TRACE", tag, trace)
            }
        }
    }

    fun beginOperation(operationName: String, detail: String) {
        synchronized(lock) {
            val markerText = "$operationName | $detail | startedAt=${nowTimestamp()}"
            logsDir?.let { dir ->
                runCatching {
                    File(dir, ACTIVE_OP_MARKER_NAME).writeText(markerText, Charsets.UTF_8)
                }
            }
            appendEventLocked("INFO", "OP_START", "$operationName | $detail | ${formatMemoryState()}")
        }
    }

    fun endOperationSuccess(operationName: String, detail: String) {
        synchronized(lock) {
            clearActiveMarkerLocked()
            appendEventLocked("INFO", "OP_OK", "$operationName | $detail | ${formatMemoryState()}")
        }
    }

    fun recordExportFailure(stage: String, detail: String, throwable: Throwable): FailureDiagnosisSummary {
        synchronized(lock) {
            clearActiveMarkerLocked()
            val diag = diagnoseThrowable(throwable, "$stage: $detail")
            val ts = nowTimestamp()
            val trace = formatStackTrace(throwable, maxLines = 60)
            val record = buildString {
                appendLine("时间: $ts")
                appendLine("阶段: $stage")
                appendLine("上下文: $detail")
                appendLine("诊断分类: ${diag.category}")
                appendLine("失败原因: ${diag.plainReason}")
                appendLine("排查建议: ${diag.suggestion}")
                appendLine("内存状态: ${formatMemoryState()}")
                appendLine("异常堆栈:")
                append(trace)
            }
            lastExportFailureText = record
            lastExportFailureDiagnosis = diag
            logsDir?.let { dir ->
                runCatching {
                    File(dir, EXPORT_FAIL_FILE_NAME).writeText(record, Charsets.UTF_8)
                }
            }
            appendEventLocked("ERROR", "EXPORT_FAIL", "$stage | $detail | ${diag.plainReason}")
            appendEventLocked("TRACE", "EXPORT_FAIL", formatStackTrace(throwable, maxLines = 24))
            return diag
        }
    }

    fun recordUncaughtCrash(threadName: String, throwable: Throwable): FailureDiagnosisSummary {
        synchronized(lock) {
            clearActiveMarkerLocked()
            val diag = diagnoseThrowable(throwable, "线程[$threadName]未捕获异常崩溃")
            val ts = nowTimestamp()
            val trace = formatStackTrace(throwable, maxLines = 80)
            val record = buildString {
                appendLine("时间: $ts")
                appendLine("崩溃线程: $threadName")
                appendLine("版本信息: $appVersionLabel")
                appendLine("设备信息: $deviceLabel")
                appendLine("诊断分类: ${diag.category}")
                appendLine("崩溃原因: ${diag.plainReason}")
                appendLine("解决建议: ${diag.suggestion}")
                appendLine("内存状态: ${formatMemoryState()}")
                appendLine("异常堆栈:")
                append(trace)
            }
            lastCrashText = record
            lastCrashDiagnosis = diag
            logsDir?.let { dir ->
                runCatching {
                    File(dir, CRASH_FILE_NAME).writeText(record, Charsets.UTF_8)
                }
            }
            appendEventLocked("FATAL", "CRASH", "线程=$threadName | ${diag.plainReason}")
            appendEventLocked("TRACE", "CRASH", trace)
            return diag
        }
    }

    fun diagnoseThrowable(t: Throwable, stageContext: String = ""): FailureDiagnosisSummary {
        val chain = generateSequence(t) { it.cause }.toList()
        val root = chain.lastOrNull() ?: t
        val combinedMsg = chain.mapNotNull { it.message?.trim() }.filter { it.isNotEmpty() }.joinToString(" <- ")
        val lower = combinedMsg.lowercase(Locale.US)
        val topLocation = (root.stackTrace.firstOrNull() ?: t.stackTrace.firstOrNull())?.let {
            "${it.fileName ?: it.className.substringAfterLast('.')}:${it.lineNumber}"
        }

        return when {
            chain.any { it is OutOfMemoryError } ||
                lower.contains("out of memory") ||
                lower.contains("oom") ||
                lower.contains("failed to allocate") -> FailureDiagnosisSummary(
                category = "内存溢出 (OutOfMemory)",
                plainReason = buildString {
                    append("渲染或编码高分辨率图像时设备可用内存不足")
                    if (combinedMsg.isNotBlank()) append("（${combinedMsg.take(140)}）")
                },
                suggestion = "建议将导出清晰度降一档（如 600 DPI 或 2400~3600px），或改用「导出精确尺寸 PDF」分段输出。"
            )
            lower.contains("recycled bitmap") || lower.contains("trying to use a recycled") -> FailureDiagnosisSummary(
                category = "PDF/画布位图生命周期异常",
                plainReason = "页面在序列化输出时引用了已被提前释放的位图资源" +
                    (topLocation?.let { "（位置：$it）" } ?: ""),
                suggestion = "此问题多发生在多页 PDF 或高速连续导出时，请升级至最新修复版本或重新生成排版后再导出。"
            )
            chain.any { it.javaClass.name.contains("FileNotFoundException") } ||
                lower.contains("enoent") ||
                lower.contains("no such file") -> FailureDiagnosisSummary(
                category = "源文件或缓存路径丢失",
                plainReason = "需要导出的素材源文件或临时缓存文件已不存在" +
                    (combinedMsg.takeIf { it.isNotBlank() }?.let { "（${it.take(140)}）" } ?: ""),
                suggestion = "请检查素材是否仍在工程中（系统可能清理了长时间未保存的缓存），重新导入素材或再次点导出即可。"
            )
            chain.any { it is SecurityException } ||
                lower.contains("eacces") ||
                lower.contains("eperm") ||
                lower.contains("permission denied") -> FailureDiagnosisSummary(
                category = "存储/文件权限受限",
                plainReason = "系统拒绝访问或写入选定目录" +
                    (combinedMsg.takeIf { it.isNotBlank() }?.let { "（${it.take(120)}）" } ?: ""),
                suggestion = "建议使用「一键存入系统相册 / 下载目录」，或在文件选择器中改选「Download / Pictures」等公开目录。"
            )
            lower.contains("enospc") ||
                lower.contains("no space left") ||
                lower.contains("png 编码写入失败") -> FailureDiagnosisSummary(
                category = "磁盘写入或存储空间异常",
                plainReason = "磁盘写入失败或可用空间不足" +
                    (combinedMsg.takeIf { it.isNotBlank() }?.let { "（${it.take(120)}）" } ?: ""),
                suggestion = "请确认手机剩余存储空间充足（建议留出 500MB 以上），并尝试更换保存位置。"
            )
            chain.any { it.javaClass.name.contains("ActivityNotFoundException") } ||
                lower.contains("fileprovider") ||
                lower.contains("fileuriexposed") -> FailureDiagnosisSummary(
                category = "系统分享组件调用失败",
                plainReason = "系统未找到可用接收应用或路径授权被系统拦截" +
                    (combinedMsg.takeIf { it.isNotBlank() }?.let { "（${it.take(120)}）" } ?: ""),
                suggestion = "可直接使用「一键存入相册」或「选择导出路径（保存到本地目录）」，再去微信/QQ相册选择发送。"
            )
            chain.any { it is NullPointerException } -> FailureDiagnosisSummary(
                category = "空指针异常 (NullPointerException)",
                plainReason = "底层图像解码或状态读取返回空值" +
                    (topLocation?.let { "（位置：$it）" } ?: "") +
                    (combinedMsg.takeIf { it.isNotBlank() }?.let { "：$it" } ?: ""),
                suggestion = "建议检查当前选中的图片/PSD 是否完整未损坏，并将本日志导出发送给开发者排查对应代码行。"
            )
            else -> {
                val typeName = t.javaClass.simpleName.ifBlank { "Exception" }
                FailureDiagnosisSummary(
                    category = "运行异常 ($typeName)",
                    plainReason = buildString {
                        if (stageContext.isNotBlank()) append("[$stageContext] ")
                        append(combinedMsg.ifBlank { "发生未预期错误 ($typeName)" })
                        if (topLocation != null) append(" @ $topLocation")
                    },
                    suggestion = "请将本纯文本日志导出发送给开发者，结合异常堆栈可快速定位原因。"
                )
            }
        }
    }

    fun getSnapshot(): DiagnosticsSnapshot = synchronized(lock) {
        val hasCrash = !lastCrashText.isNullOrBlank()
        val hasFail = !lastExportFailureText.isNullOrBlank()
        val hasUnclean = !uncleanExitNotice.isNullOrBlank()

        val (headlineReason, headlineSuggestion) = when {
            lastCrashDiagnosis != null -> lastCrashDiagnosis!!.plainReason to lastCrashDiagnosis!!.suggestion
            hasUnclean -> uncleanExitNotice!! to "下次导出建议适当降低清晰度（如 600 DPI）或改用「导出 PDF」。"
            lastExportFailureDiagnosis != null -> lastExportFailureDiagnosis!!.plainReason to lastExportFailureDiagnosis!!.suggestion
            else -> "目前运行正常，暂未检测到崩溃或导出失败记录" to "如群友遇到闪退或导出没反应，可随时在此导出纯文本运行日志发送给开发者。"
        }

        DiagnosticsSnapshot(
            hasCrashRecord = hasCrash,
            hasExportFailure = hasFail,
            hasUncleanExitDuringExport = hasUnclean,
            headlineReason = headlineReason,
            headlineSuggestion = headlineSuggestion,
            eventCount = events.size,
            lastUpdatedText = lastUpdatedTimeText
        )
    }

    /**
     * Builds a pure UTF-8 text report containing ONLY operational logs, diagnoses, and stack traces.
     * Strictly contains ZERO images, bitmaps, or canvas graphics data.
     */
    fun buildPlainTextReport(extraMemorySummary: String? = null): String = synchronized(lock) {
        val now = nowTimestamp()
        buildString {
            appendLine("================================================================")
            appendLine("璃瞳 · LumiIris 纯文本错误与运行诊断日志")
            appendLine("说明：本日志仅包含纯文本运行轨迹、内存指标与报错堆栈，绝不含任何图片、画布或素材图形数据。")
            appendLine("================================================================")
            appendLine("生成时间: $now")
            appendLine("应用版本: $appVersionLabel")
            appendLine("设备环境: $deviceLabel")
            appendLine("内存状态: ${formatMemoryState()}")
            if (!extraMemorySummary.isNullOrBlank()) {
                appendLine("系统内存: $extraMemorySummary")
            }
            logsDir?.let { dir ->
                val freeMb = dir.usableSpace / (1024L * 1024L)
                appendLine("可用存储空间: ${freeMb} MB")
            }
            appendLine()

            appendLine("【一、崩溃与导出失败诊断结论】")
            var hasIssue = false
            lastCrashDiagnosis?.let { diag ->
                hasIssue = true
                appendLine("• 发现未捕获崩溃记录 [${diag.category}]")
                appendLine("  崩溃原因: ${diag.plainReason}")
                appendLine("  解决建议: ${diag.suggestion}")
            }
            uncleanExitNotice?.let { notice ->
                hasIssue = true
                appendLine("• 发现导出中途异常中断")
                appendLine("  中断原因: $notice")
                appendLine("  解决建议: 降低导出 DPI（如 600 DPI / 2400~3600px）或改用「导出 PDF」。")
            }
            lastExportFailureDiagnosis?.let { diag ->
                hasIssue = true
                appendLine("• 最近一次导出失败 [${diag.category}]")
                appendLine("  失败原因: ${diag.plainReason}")
                appendLine("  解决建议: ${diag.suggestion}")
            }
            if (!hasIssue) {
                appendLine("• 暂未记录到未捕获崩溃或导出报错；下方附带最近运行轨迹供排查参考。")
            }
            appendLine()

            if (!lastCrashText.isNullOrBlank()) {
                appendLine("【二、最近一次应用崩溃完整详情】")
                appendLine(lastCrashText!!.trimEnd())
                appendLine()
            }

            if (!lastExportFailureText.isNullOrBlank()) {
                appendLine("【三、最近一次导出失败完整详情】")
                appendLine(lastExportFailureText!!.trimEnd())
                appendLine()
            }

            appendLine("【四、近期纯文本运行日志轨迹（共 ${events.size} 条）】")
            if (events.isEmpty()) {
                appendLine("(暂无记录)")
            } else {
                for (line in events) {
                    appendLine(line)
                }
            }
        }
    }

    fun exportReportToTextFile(
        outputDir: File? = logsDir,
        extraMemorySummary: String? = null
    ): File {
        val targetDir = (outputDir ?: File(System.getProperty("java.io.tmpdir"), "lumiiris_logs")).apply {
            mkdirs()
        }
        val stamp = fileTimestampFormat.get()?.format(Date()) ?: System.currentTimeMillis().toString()
        val outFile = File(targetDir, "LumiIris_ErrorLog_$stamp.txt")
        val content = buildPlainTextReport(extraMemorySummary = extraMemorySummary)
        outFile.writeText(content, Charsets.UTF_8)
        return outFile
    }

    fun clearRecordedErrors() {
        synchronized(lock) {
            uncleanExitNotice = null
            lastCrashText = null
            lastExportFailureText = null
            lastCrashDiagnosis = null
            lastExportFailureDiagnosis = null
            logsDir?.let { dir ->
                runCatching { File(dir, CRASH_FILE_NAME).delete() }
                runCatching { File(dir, EXPORT_FAIL_FILE_NAME).delete() }
                runCatching { File(dir, ACTIVE_OP_MARKER_NAME).delete() }
            }
            appendEventLocked("INFO", "DIAG_CLEAR", "用户清空了历史错误/崩溃摘要记录")
        }
    }

    /** Strips user folder tree, leaving only file name + extension + existence telemetry. */
    fun sanitizeFileRef(path: String?): String {
        if (path.isNullOrBlank()) return "<none>"
        val f = File(path)
        return "${f.name}(exists=${f.exists()},bytes=${if (f.exists()) f.length() else 0})"
    }

    internal fun resetForTesting() {
        synchronized(lock) {
            events.clear()
            logsDir = null
            uncleanExitNotice = null
            lastCrashText = null
            lastExportFailureText = null
            lastCrashDiagnosis = null
            lastExportFailureDiagnosis = null
            lastUpdatedTimeText = null
        }
    }

    private fun clearActiveMarkerLocked() {
        logsDir?.let { dir ->
            runCatching { File(dir, ACTIVE_OP_MARKER_NAME).delete() }
        }
    }

    private fun appendEventLocked(level: String, tag: String, message: String) {
        val ts = nowTimestamp()
        lastUpdatedTimeText = ts
        val sanitized = message.replace('\r', ' ').replace('\n', ' ').trim()
        val line = "$ts [$level/$tag] $sanitized"
        enqueueEventLocked(line)
        logsDir?.let { dir ->
            runCatching {
                val logFile = File(dir, LOG_FILE_NAME)
                if (logFile.exists() && logFile.length() > MAX_LOG_FILE_BYTES) {
                    val keepTail = logFile.readLines(Charsets.UTF_8).takeLast(MAX_MEMORY_EVENTS / 2)
                    logFile.writeText(keepTail.joinToString("\n", postfix = "\n"), Charsets.UTF_8)
                }
                logFile.appendText(line + "\n", Charsets.UTF_8)
            }
        }
    }

    private fun enqueueEventLocked(line: String) {
        if (events.size >= MAX_MEMORY_EVENTS) {
            events.removeFirst()
        }
        events.addLast(line)
    }

    private fun extractPersistedDiagnosis(text: String): FailureDiagnosisSummary? {
        var cat = "异常记录"
        var reason = ""
        var suggestion = ""
        for (rawLine in text.lineSequence()) {
            when {
                rawLine.startsWith("诊断分类: ") -> cat = rawLine.removePrefix("诊断分类: ").trim()
                rawLine.startsWith("崩溃原因: ") -> reason = rawLine.removePrefix("崩溃原因: ").trim()
                rawLine.startsWith("失败原因: ") -> reason = rawLine.removePrefix("失败原因: ").trim()
                rawLine.startsWith("解决建议: ") -> suggestion = rawLine.removePrefix("解决建议: ").trim()
                rawLine.startsWith("排查建议: ") -> suggestion = rawLine.removePrefix("排查建议: ").trim()
            }
        }
        return if (reason.isNotBlank()) {
            FailureDiagnosisSummary(
                category = cat,
                plainReason = reason,
                suggestion = suggestion.ifBlank { "可将日志导出发送给开发者协助排查。" }
            )
        } else null
    }

    private fun formatStackTrace(throwable: Throwable, maxLines: Int): String {
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        return sw.toString().lineSequence().take(maxLines).joinToString("\n")
    }

    private fun formatMemoryState(): String {
        val rt = Runtime.getRuntime()
        val usedMb = max(0L, rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L)
        val maxMb = max(1L, rt.maxMemory() / (1024L * 1024L))
        return "JavaHeap=${usedMb}/${maxMb}MB"
    }

    private fun nowTimestamp(): String = timeFormat.get()?.format(Date()) ?: System.currentTimeMillis().toString()
}
