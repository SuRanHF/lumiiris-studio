package com.bjd.iriscraft.core.image

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Persists exported PNG/PDF files either into a user-selected SAF destination URI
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
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }

            val uri = resolver.insert(collection, values)
                ?: error("系统媒体库创建目标文件失败")

            try {
                resolver.openOutputStream(uri)?.use { out ->
                    sourceFile.inputStream().use { input ->
                        input.copyTo(out)
                    }
                } ?: error("无法写入目标文件流")

                val done = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                resolver.update(uri, done, null, null)
            } catch (t: Throwable) {
                resolver.delete(uri, null, null)
                throw t
            }

            if (isImage) {
                "系统相册 ($relPath/$displayName)"
            } else {
                "下载目录 ($relPath/$displayName)"
            }
        }
    }

    suspend fun writeToUri(
        context: Context,
        sourceFile: File,
        targetUri: Uri
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.openOutputStream(targetUri, "w")?.use { out ->
                sourceFile.inputStream().use { input ->
                    input.copyTo(out)
                }
                out.flush()
            } ?: error("无法打开所选导出路径")
            Unit
        }
    }
}
