package com.bjd.iriscraft.core.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AppRuntimeDiagnosticsTest {

    @get:Rule
    val tmpDir = TemporaryFolder()

    @Before
    fun setup() {
        AppRuntimeDiagnostics.resetForTesting()
    }

    @Test
    fun exportsPureTextReportWithCrashAndFailureReasonsAndNoGraphics() {
        val logDir = tmpDir.newFolder("logs")
        AppRuntimeDiagnostics.init(
            directory = logDir,
            appVersionName = "2.0.9",
            appVersionCode = 29,
            deviceSummary = "TestPhone Android 14"
        )

        AppRuntimeDiagnostics.logInfo("IMPORT", "sanitized=${AppRuntimeDiagnostics.sanitizeFileRef("/private/user/photo/iris_blue.png")}")
        AppRuntimeDiagnostics.recordExportFailure(
            stage = "导出打印 PNG",
            detail = "dpi=1200, paper=210.0x297.0mm",
            throwable = OutOfMemoryError("Failed to allocate a 556920012 byte allocation")
        )
        AppRuntimeDiagnostics.recordUncaughtCrash(
            threadName = "DefaultDispatcher-worker-1",
            throwable = IllegalStateException("Canvas: trying to use a recycled bitmap android.graphics.Bitmap@1234")
        )

        val snap = AppRuntimeDiagnostics.getSnapshot()
        assertTrue(snap.hasCrashRecord)
        assertTrue(snap.hasExportFailure)
        assertTrue(snap.headlineReason.contains("释放") || snap.headlineReason.contains("位图"))

        val exportFile = AppRuntimeDiagnostics.exportReportToTextFile(tmpDir.newFolder("exports"))
        assertTrue(exportFile.exists() && exportFile.length() > 200L)
        assertTrue(exportFile.name.endsWith(".txt"))

        val text = exportFile.readText(Charsets.UTF_8)
        assertTrue(text.contains("绝不含任何图片、画布或素材图形数据"))
        assertTrue(text.contains("内存溢出 (OutOfMemory)"))
        assertTrue(text.contains("PDF/画布位图生命周期异常"))
        assertTrue(text.contains("iris_blue.png"))
        assertFalse("Log must strip private parent folders", text.contains("/private/user/photo"))
        assertFalse("Log must never embed image data URIs", text.contains("data:image"))
    }

    @Test
    fun detectsUncleanTerminationMidExportOnRestart() {
        val logDir = tmpDir.newFolder("logs_crash_sim")
        AppRuntimeDiagnostics.init(
            directory = logDir,
            appVersionName = "2.0.9",
            appVersionCode = 29,
            deviceSummary = "TestPhone"
        )
        AppRuntimeDiagnostics.beginOperation("EXPORT_PRINT_PNG", "dpi=1200, paper=210.0x297.0mm")
        // Simulate process killed natively without calling endOperationSuccess/recordExportFailure
        AppRuntimeDiagnostics.resetForTesting()

        // Re-initialize on next app launch from the same persisted directory
        AppRuntimeDiagnostics.init(
            directory = logDir,
            appVersionName = "2.0.9",
            appVersionCode = 29,
            deviceSummary = "TestPhone"
        )
        val snap = AppRuntimeDiagnostics.getSnapshot()
        assertTrue(snap.hasUncleanExitDuringExport)
        assertTrue(snap.headlineReason.contains("EXPORT_PRINT_PNG"))
        assertTrue(snap.headlineReason.contains("dpi=1200"))

        val report = AppRuntimeDiagnostics.buildPlainTextReport()
        assertTrue(report.contains("导出中途异常中断"))

        AppRuntimeDiagnostics.clearRecordedErrors()
        val afterClear = AppRuntimeDiagnostics.getSnapshot()
        assertFalse(afterClear.hasCrashRecord)
        assertFalse(afterClear.hasExportFailure)
        assertFalse(afterClear.hasUncleanExitDuringExport)
    }

    @Test
    fun safeExportFileHandlesMissingParentGracefully() {
        val logDir = File(tmpDir.root, "nested/diag_logs")
        AppRuntimeDiagnostics.init(logDir, "2.0.9", 29, "JVM")
        val out = AppRuntimeDiagnostics.exportReportToTextFile(File(tmpDir.root, "nested/exports"))
        assertTrue(out.exists() && out.readText(Charsets.UTF_8).contains("璃瞳"))
    }
}
