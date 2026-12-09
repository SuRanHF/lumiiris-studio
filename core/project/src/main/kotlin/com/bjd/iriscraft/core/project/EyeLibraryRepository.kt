package com.bjd.iriscraft.core.project

import android.content.Context
import com.bjd.iriscraft.core.model.EyeAsset
import com.bjd.iriscraft.core.model.EyeLibraryGroup
import com.bjd.iriscraft.core.model.EyeLibraryIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * Independent persistent storage for the user's reusable Eye Library (`filesDir/eye_library/`).
 *
 * Isolation guarantees:
 * - Stored outside `cacheDir` and outside `filesDir/projects/`, so clearing temporary caches
 *   or deleting/clearing workspace projects never touches the Eye Library.
 * - Both saving into the library and materializing back into a workspace perform full file copies
 *   (including paired right-eye bitmaps), keeping library entries and workspace items decoupled.
 */
class EyeLibraryRepository internal constructor(
    private val libraryRootDir: File
) {
    constructor(context: Context) : this(File(context.filesDir, "eye_library"))

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
    }

    private val ioMutex = Mutex()
    private val indexFile: File get() = File(libraryRootDir, "index.json")
    private val groupsDir: File get() = File(libraryRootDir, "groups")

    suspend fun listGroups(): List<EyeLibraryGroup> = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            readIndexLocked().groups.sortedByDescending { it.updatedAtEpochMs }
        }
    }

    suspend fun saveGroupFromAssets(
        groupName: String,
        sourceAssets: List<EyeAsset>
    ): EyeLibraryGroup = withContext(Dispatchers.IO) {
        require(sourceAssets.isNotEmpty()) { "至少需要 1 款眼珠素材才能存入眼珠库" }
        val cleanName = groupName.trim().ifBlank {
            sourceAssets.first().effectiveImportGroupName.ifBlank { "未命名眼珠组" }
        }
        ioMutex.withLock {
            val now = System.currentTimeMillis()
            val groupId = "elib_${UUID.randomUUID().toString().replace("-", "").take(12)}"
            val groupDir = File(groupsDir, groupId).apply { mkdirs() }

            val storedItems = copyAssetsIntoLibraryDir(
                sourceAssets = sourceAssets,
                destDir = groupDir,
                groupId = groupId,
                groupName = cleanName
            )
            require(storedItems.isNotEmpty()) { "未找到可复制的眼珠位图文件，存入眼珠库失败" }

            val newGroup = EyeLibraryGroup(
                id = groupId,
                name = cleanName,
                createdAtEpochMs = now,
                updatedAtEpochMs = now,
                items = storedItems
            )
            val current = readIndexLocked()
            writeIndexLocked(current.copy(groups = listOf(newGroup) + current.groups))
            newGroup
        }
    }

    suspend fun appendAssetsToGroup(
        groupId: String,
        sourceAssets: List<EyeAsset>
    ): EyeLibraryGroup? = withContext(Dispatchers.IO) {
        if (sourceAssets.isEmpty()) return@withContext null
        ioMutex.withLock {
            val current = readIndexLocked()
            val target = current.groups.firstOrNull { it.id == groupId } ?: return@withContext null
            val groupDir = File(groupsDir, groupId).apply { mkdirs() }
            val appended = copyAssetsIntoLibraryDir(
                sourceAssets = sourceAssets,
                destDir = groupDir,
                groupId = target.id,
                groupName = target.name
            )
            if (appended.isEmpty()) return@withContext target
            val updatedGroup = target.copy(
                updatedAtEpochMs = System.currentTimeMillis(),
                items = target.items + appended
            )
            writeIndexLocked(
                current.copy(
                    groups = current.groups.map { if (it.id == groupId) updatedGroup else it }
                )
            )
            updatedGroup
        }
    }

    suspend fun renameGroup(groupId: String, newName: String): Boolean = withContext(Dispatchers.IO) {
        val clean = newName.trim()
        if (clean.isEmpty()) return@withContext false
        ioMutex.withLock {
            val current = readIndexLocked()
            if (current.groups.none { it.id == groupId }) return@withContext false
            val now = System.currentTimeMillis()
            val updated = current.groups.map { grp ->
                if (grp.id != groupId) {
                    grp
                } else {
                    grp.copy(
                        name = clean,
                        updatedAtEpochMs = now,
                        items = grp.items.map { item -> item.copy(importGroupName = clean) }
                    )
                }
            }
            writeIndexLocked(current.copy(groups = updated))
            true
        }
    }

    suspend fun deleteGroup(groupId: String): Boolean = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            val current = readIndexLocked()
            val existed = current.groups.any { it.id == groupId }
            if (existed) {
                writeIndexLocked(current.copy(groups = current.groups.filterNot { it.id == groupId }))
            }
            val dir = File(groupsDir, groupId)
            val deletedDir = if (dir.exists()) dir.deleteRecursively() else false
            existed || deletedDir
        }
    }

    suspend fun deleteItemFromGroup(groupId: String, itemId: String): Boolean = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            val current = readIndexLocked()
            val target = current.groups.firstOrNull { it.id == groupId } ?: return@withContext false
            val item = target.items.firstOrNull { it.id == itemId } ?: return@withContext false
            runCatching { File(item.localBitmapPath).takeIf { it.exists() }?.delete() }
            item.pairedRightBitmapPath?.let { rightPath ->
                runCatching { File(rightPath).takeIf { it.exists() }?.delete() }
            }
            val remaining = target.items.filterNot { it.id == itemId }
            val nextGroups = if (remaining.isEmpty()) {
                runCatching { File(groupsDir, groupId).deleteRecursively() }
                current.groups.filterNot { it.id == groupId }
            } else {
                val now = System.currentTimeMillis()
                current.groups.map { grp ->
                    if (grp.id == groupId) grp.copy(updatedAtEpochMs = now, items = remaining) else grp
                }
            }
            writeIndexLocked(current.copy(groups = nextGroups))
            true
        }
    }

    /**
     * Copies selected items (or all items if [itemIds] is null) from a library group into
     * [targetProjectAssetDir] as completely independent workspace copies.
     */
    suspend fun materializeAssetsIntoProject(
        group: EyeLibraryGroup,
        itemIds: Set<String>?,
        targetProjectAssetDir: File,
        assignedImportGroupId: String,
        assignedImportGroupName: String = group.name
    ): List<EyeAsset> = withContext(Dispatchers.IO) {
        targetProjectAssetDir.mkdirs()
        val chosen = if (itemIds == null) group.items else group.items.filter { it.id in itemIds }
        val result = ArrayList<EyeAsset>(chosen.size)
        for (item in chosen) {
            val srcLeft = File(item.localBitmapPath)
            if (!srcLeft.exists() || !srcLeft.isFile) continue
            val newId = "eye_${UUID.randomUUID().toString().replace("-", "").take(10)}"
            val extL = srcLeft.extension.ifBlank { "png" }
            val dstLeft = File(targetProjectAssetDir, "${newId}_L.$extL")
            srcLeft.copyTo(dstLeft, overwrite = true)

            val dstRightPath = item.pairedRightBitmapPath?.let { rightPath ->
                val srcRight = File(rightPath)
                if (srcRight.exists() && srcRight.isFile) {
                    val extR = srcRight.extension.ifBlank { "png" }
                    val dstRight = File(targetProjectAssetDir, "${newId}_R.$extR")
                    srcRight.copyTo(dstRight, overwrite = true)
                    dstRight.absolutePath
                } else {
                    null
                }
            }

            result += item.copy(
                id = newId,
                localBitmapPath = dstLeft.absolutePath,
                pairedRightBitmapPath = dstRightPath,
                psdSourcePath = null,
                importGroupId = assignedImportGroupId,
                importGroupName = assignedImportGroupName,
                enabled = true
            )
        }
        result
    }

    suspend fun computeLibraryBytes(): Long = withContext(Dispatchers.IO) {
        if (!libraryRootDir.exists()) return@withContext 0L
        libraryRootDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    private fun copyAssetsIntoLibraryDir(
        sourceAssets: List<EyeAsset>,
        destDir: File,
        groupId: String,
        groupName: String
    ): List<EyeAsset> {
        val out = ArrayList<EyeAsset>(sourceAssets.size)
        for (asset in sourceAssets) {
            val srcLeft = File(asset.localBitmapPath)
            if (!srcLeft.exists() || !srcLeft.isFile) continue
            val itemId = "libitem_${UUID.randomUUID().toString().replace("-", "").take(10)}"
            val extL = srcLeft.extension.ifBlank { "png" }
            val dstLeft = File(destDir, "${itemId}_L.$extL")
            srcLeft.copyTo(dstLeft, overwrite = true)

            val dstRightPath = asset.pairedRightBitmapPath?.let { rightPath ->
                val srcRight = File(rightPath)
                if (srcRight.exists() && srcRight.isFile) {
                    val extR = srcRight.extension.ifBlank { "png" }
                    val dstRight = File(destDir, "${itemId}_R.$extR")
                    srcRight.copyTo(dstRight, overwrite = true)
                    dstRight.absolutePath
                } else {
                    null
                }
            }

            out += asset.copy(
                id = itemId,
                localBitmapPath = dstLeft.absolutePath,
                pairedRightBitmapPath = dstRightPath,
                psdSourcePath = null,
                importGroupId = groupId,
                importGroupName = groupName,
                enabled = true
            )
        }
        return out
    }

    private fun readIndexLocked(): EyeLibraryIndex {
        val file = indexFile
        if (!file.exists()) return EyeLibraryIndex()
        return runCatching { json.decodeFromString<EyeLibraryIndex>(file.readText()) }
            .getOrDefault(EyeLibraryIndex())
    }

    private fun writeIndexLocked(index: EyeLibraryIndex) {
        libraryRootDir.mkdirs()
        val target = indexFile
        val tmp = File(libraryRootDir, "index.json.tmp")
        tmp.writeText(json.encodeToString(index))
        if (target.exists() && !tmp.renameTo(target)) {
            target.writeText(tmp.readText())
            tmp.delete()
        } else if (!target.exists()) {
            if (!tmp.renameTo(target)) {
                target.writeText(tmp.readText())
                tmp.delete()
            }
        }
    }
}
