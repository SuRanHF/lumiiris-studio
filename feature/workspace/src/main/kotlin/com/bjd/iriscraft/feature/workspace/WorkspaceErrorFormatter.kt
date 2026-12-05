package com.bjd.iriscraft.feature.workspace

import android.app.ActivityManager
import android.content.Context
import java.io.FileNotFoundException
import java.io.IOException

/**
 * Formats user-facing export/IO failure messages and collects lightweight runtime memory summaries.
 */
internal object WorkspaceErrorFormatter {

    fun formatExportFailureReason(err: Throwable): String {
        val root = generateSequence(err) { it.cause }.lastOrNull() ?: err
        val directMsg = err.message?.trim().takeIf { !it.isNullOrEmpty() }
        val rootMsg = root.message?.trim().takeIf { !it.isNullOrEmpty() }
        return when {
            err is OutOfMemoryError || root is OutOfMemoryError -> {
                val detail = rootMsg ?: directMsg
                if (detail != null) "设备内存不足 ($detail)，请降低 DPI 或改用「导出 PDF」"
                else "设备可用内存不足 (OutOfMemoryError)，请降低 DPI 或改用「导出 PDF」"
            }
            err is NullPointerException || root is NullPointerException -> {
                val loc = root.stackTrace.firstOrNull()?.let {
                    "${it.fileName ?: it.className.substringAfterLast('.')}:${it.lineNumber}"
                }
                val msg = directMsg ?: rootMsg
                when {
                    msg != null -> "图像处理空指针 ($msg)"
                    loc != null -> "底层位图分配或读取返回空值 (NullPointerException @ $loc)"
                    else -> "底层位图分配或读取返回空值 (NullPointerException)"
                }
            }
            err is FileNotFoundException || root is FileNotFoundException -> {
                val msg = rootMsg ?: directMsg ?: "缓存源文件已被系统清理或不存在"
                "文件未找到 ($msg)"
            }
            err is IOException || root is IOException -> {
                val msg = directMsg ?: rootMsg ?: err::class.java.simpleName
                "文件读写失败 ($msg)"
            }
            else -> {
                val typeName = err::class.java.simpleName.ifBlank { "Exception" }
                val msg = directMsg ?: rootMsg
                if (msg != null) "$msg ($typeName)" else "未知系统异常 ($typeName)"
            }
        }
    }

    fun buildSystemMemorySummary(appContext: Context): String? = runCatching {
        val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return@runCatching null
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        "avail=${mi.availMem / (1024L * 1024L)}MB / total=${mi.totalMem / (1024L * 1024L)}MB, lowMemory=${mi.lowMemory}"
    }.getOrNull()
}
