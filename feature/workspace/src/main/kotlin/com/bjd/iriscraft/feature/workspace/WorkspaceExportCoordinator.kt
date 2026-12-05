package com.bjd.iriscraft.feature.workspace

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import com.bjd.iriscraft.core.image.ExportSaveHelper
import com.bjd.iriscraft.core.model.AppRuntimeDiagnostics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Coordinates system gallery/SAF export persistence and plain-text runtime diagnostic log sharing/saving.
 */
internal class WorkspaceExportCoordinator(
    private val appContext: Context
) {

    suspend fun saveExportToSystemLibrary(feedback: ExportResultFeedback): Result<String> =
        ExportSaveHelper.saveToSystemLibrary(
            context = appContext,
            sourceFile = feedback.file,
            mimeType = feedback.mimeType,
            displayName = feedback.file.name
        )

    suspend fun saveExportToCustomUri(feedback: ExportResultFeedback, targetUri: Uri): Result<Unit> =
        ExportSaveHelper.writeToUri(
            context = appContext,
            sourceFile = feedback.file,
            targetUri = targetUri
        )

    fun prepareErrorLogTextFile(): File {
        val logDir = File(appContext.cacheDir, "exports").apply { mkdirs() }
        return AppRuntimeDiagnostics.exportReportToTextFile(
            outputDir = logDir,
            extraMemorySummary = WorkspaceErrorFormatter.buildSystemMemorySummary(appContext)
        )
    }

    fun copyErrorLogToClipboard(): Result<Unit> = runCatching {
        val report = AppRuntimeDiagnostics.buildPlainTextReport(
            extraMemorySummary = WorkspaceErrorFormatter.buildSystemMemorySummary(appContext)
        )
        val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("璃瞳运行与错误诊断日志", report))
        Unit
    }.map { }

    suspend fun saveErrorLogToDownloads(): Result<String> = runCatching {
        val txtFile = withContext(Dispatchers.IO) { prepareErrorLogTextFile() }
        ExportSaveHelper.saveToSystemLibrary(
            context = appContext,
            sourceFile = txtFile,
            mimeType = "text/plain",
            displayName = txtFile.name
        ).getOrThrow()
    }
}
