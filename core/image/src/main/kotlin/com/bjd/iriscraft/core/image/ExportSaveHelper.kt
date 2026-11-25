package com.bjd.iriscraft.core.image

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import com.bjd.iriscraft.core.model.AppRuntimeDiagnostics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream

/**
 * Persists exported PNG/PDF/text files either into a user-selected SAF destination URI
 * or directly into public device storage folders (Pictures/LumiIris or Download/LumiIris).
 */
object ExportSaveHelper {

    suspend fun saveToSystemLibrary(
        context: Context,
        sourceFile: File,
        mimeType: String,
        displayName: String = sourceFile.name
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            if (!sourceFile.exists() || sourceFile.length() <= 0L) {
                error("待保存的缓存文件不存在或为空 (${sourceFile.name})，请重新生成后再保存")
            }
            val safeName = displayName.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { sourceFile.name }
            val resolver = context.contentResolver
            val isImage = mimeType.startsWith("image/")
            val collection = if (isImage) {
                MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            }
            val relPath = if (isImage) {
                "${Environment.DIRECTORY_PICTURES}/LumiIris"
            } else {
                "${Environment.DIRECTORY_DOWNLOADS}/LumiIris"
            }

            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, safeName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }

            val uri = resolver.insert(collection, values)
                ?: error("系统媒体库创建目标文件失败（存储权限受限或系统媒体服务不可用）")

            try {
                val copiedBytes = resolver.openOutputStream(uri)?.use { out ->
                    sourceFile.inputStream().use { input ->
                        input.copyTo(out)
                    }.also { out.flush() }
                } ?: error("无法打开系统媒体库写入流")

                if (copiedBytes <= 0L) {
                    error("写入系统目录字节数为 0，可能剩余空间不足")
                }

                val done = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                resolver.update(uri, done, null, null)
            } catch (t: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                AppRuntimeDiagnostics.recordExportFailure(
                    stage = "保存到系统目录",
                    detail = "mime=$mimeType, name=$safeName, srcBytes=${sourceFile.length()}",
                    throwable = t
                )
                throw t
            }

            AppRuntimeDiagnostics.logInfo(
                "SAVE_LIBRARY",
                "保存成功: $relPath/$safeName (${sourceFile.length()} bytes)"
            )
            if (isImage) {
                "系统相册 ($relPath/$safeName)"
            } else {
                "下载目录 ($relPath/$safeName)"
            }
        }
    }

    suspend fun writeToUri(
        context: Context,
        sourceFile: File,
        targetUri: Uri
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (!sourceFile.exists() || sourceFile.length() <= 0L) {
                error("待保存的缓存文件不存在或为空 (${sourceFile.name})，请重新导出")
            }
            val stream = openSafOutputStream(context, targetUri)
                ?: error("无法打开所选导出路径（目标应用未授权写入）")
            val copiedBytes = stream.use { out ->
                sourceFile.inputStream().use { input ->
                    input.copyTo(out)
                }.also { out.flush() }
            }
            if (copiedBytes <= 0L) {
                error("文件写入失败（写入 0 字节，请检查剩余空间或改选其他文件夹）")
            }
            AppRuntimeDiagnostics.logInfo(
                "SAVE_SAF",
                "SAF 保存成功: ${sourceFile.name} -> $copiedBytes bytes"
            )
            Unit
        }.onFailure { err ->
            AppRuntimeDiagnostics.recordExportFailure(
                stage = "保存至本地选定目录 (SAF)",
                detail = "src=${sourceFile.name}, bytes=${sourceFile.length()}",
                throwable = err
            )
        }
    }

    private fun openSafOutputStream(context: Context, targetUri: Uri): OutputStream? {
        val resolver = context.contentResolver
        val attempts = listOf("wt", "w", null)
        var lastError: Throwable? = null
        for (mode in attempts) {
            try {
                val stream = if (mode != null) resolver.openOutputStream(targetUri, mode) else resolver.openOutputStream(targetUri)
                if (stream != null) return stream
            } catch (t: Throwable) {
                lastError = t
            }
        }
        if (lastError != null) throw lastError
        return null
    }
}
