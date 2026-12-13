package com.bjd.iriscraft.core.project

import android.content.Context
import com.bjd.iriscraft.core.model.IrisProject
import com.bjd.iriscraft.core.model.LayoutPresetTemplate
import com.bjd.iriscraft.core.model.SavedDollHeadProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class AppStorageUsage(
    val psdTempBytes: Long,
    val updateApkBytes: Long,
    val exportCacheBytes: Long,
    val projectAssetsBytes: Long,
    val eyeLibraryBytes: Long = 0L
) {
    val totalCacheBytes: Long get() = psdTempBytes + updateApkBytes + exportCacheBytes
    val totalPersistentBytes: Long get() = projectAssetsBytes + eyeLibraryBytes
}

class ProjectRepository(private val rootFilesDir: File) {

    constructor(context: Context) : this(context.filesDir)

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
    }

    private val projectsDir: File get() = File(rootFilesDir, "projects").apply { mkdirs() }
    private val presetsDir: File get() = File(rootFilesDir, "presets").apply { mkdirs() }

    fun getProjectAssetDir(projectId: String): File =
        File(projectsDir, "$projectId/assets").apply { mkdirs() }

    suspend fun saveProject(project: IrisProject): File = withContext(Dispatchers.IO) {
        val dir = File(projectsDir, project.id).apply { mkdirs() }
        val file = File(dir, "project.json")
        val updated = project.copy(updatedAtEpochMs = System.currentTimeMillis())
        file.writeText(json.encodeToString(updated))
        file
    }

    suspend fun listProjects(): List<IrisProject> = withContext(Dispatchers.IO) {
        projectsDir.listFiles()
            ?.filter { it.isDirectory }
            ?.mapNotNull { dir ->
                val f = File(dir, "project.json")
                if (!f.exists()) null
                else runCatching { json.decodeFromString<IrisProject>(f.readText()) }.getOrNull()
            }
            ?.sortedByDescending { it.updatedAtEpochMs }
            .orEmpty()
    }

    suspend fun deleteProject(projectId: String): Boolean = withContext(Dispatchers.IO) {
        File(projectsDir, projectId).deleteRecursively()
    }

    suspend fun renameProject(projectId: String, newName: String): Boolean = withContext(Dispatchers.IO) {
        val clean = newName.trim()
        if (clean.isEmpty()) return@withContext false
        val file = File(projectsDir, "$projectId/project.json")
        if (!file.exists()) return@withContext false
        val current = runCatching { json.decodeFromString<IrisProject>(file.readText()) }.getOrNull()
            ?: return@withContext false
        val updated = current.copy(name = clean, updatedAtEpochMs = System.currentTimeMillis())
        file.writeText(json.encodeToString(updated))
        true
    }

    suspend fun computeStorageUsage(cacheDir: File): AppStorageUsage = withContext(Dispatchers.IO) {
        AppStorageUsage(
            psdTempBytes = dirBytes(File(cacheDir, "psd_imports")),
            updateApkBytes = dirBytes(File(cacheDir, "updates")),
            exportCacheBytes = dirBytes(File(cacheDir, "exports")),
            projectAssetsBytes = dirBytes(projectsDir),
            eyeLibraryBytes = dirBytes(File(rootFilesDir, "eye_library"))
        )
    }

    suspend fun pruneStaleCaches(
        cacheDir: File,
        currentVersionName: String,
        aggressive: Boolean = false
    ): Long = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        var freed = 0L

        fun sweepDir(dir: File, maxAgeMs: Long, extraFilter: (File) -> Boolean = { false }) {
            if (!dir.exists() || !dir.isDirectory) return
            dir.listFiles()?.forEach { child ->
                if (child.isFile) {
                    val expired = maxAgeMs in 1 until (now - child.lastModified())
                    if (aggressive || expired || extraFilter(child)) {
                        val len = child.length()
                        if (child.delete()) freed += len
                    }
                } else if (child.isDirectory && aggressive) {
                    val len = dirBytes(child)
                    if (child.deleteRecursively()) freed += len
                }
            }
        }

        sweepDir(File(cacheDir, "psd_imports"), maxAgeMs = 2L * 3600L * 1000L)
        sweepDir(File(cacheDir, "exports"), maxAgeMs = 2L * 3600L * 1000L)
        val currentApkPrefix = "LumiIris-v$currentVersionName.apk"
        sweepDir(File(cacheDir, "updates"), maxAgeMs = 24L * 3600L * 1000L) { f ->
            f.name == currentApkPrefix
        }
        freed
    }

    private fun dirBytes(dir: File): Long {
        if (!dir.exists()) return 0L
        if (dir.isFile) return dir.length()
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    suspend fun savePreset(template: LayoutPresetTemplate): File = withContext(Dispatchers.IO) {
        val file = File(presetsDir, "${template.id}.json")
        file.writeText(json.encodeToString(template))
        file
    }

    suspend fun listPresets(): List<LayoutPresetTemplate> = withContext(Dispatchers.IO) {
        presetsDir.listFiles { f -> f.extension == "json" }
            ?.mapNotNull { f ->
                runCatching { json.decodeFromString<LayoutPresetTemplate>(f.readText()) }.getOrNull()
            }
            ?.sortedByDescending { it.createdAtEpochMs }
            .orEmpty()
    }

    suspend fun deletePreset(templateId: String): Boolean = withContext(Dispatchers.IO) {
        File(presetsDir, "$templateId.json").delete()
    }

    fun getDollHeadDir(): File = File(rootFilesDir, "doll_heads").apply { mkdirs() }

    suspend fun listDollHeads(): List<SavedDollHeadProfile> = withContext(Dispatchers.IO) {
        val file = File(getDollHeadDir(), "profiles.json")
        if (!file.exists()) return@withContext emptyList()
        runCatching { json.decodeFromString<List<SavedDollHeadProfile>>(file.readText()) }
            .getOrDefault(emptyList())
    }

    suspend fun saveDollHeads(profiles: List<SavedDollHeadProfile>) = withContext(Dispatchers.IO) {
        val file = File(getDollHeadDir(), "profiles.json")
        file.writeText(json.encodeToString(profiles))
    }

    /**
     * PC v1.3.6 parity: exports a portable `.lumiiris` ZIP bundle containing `project.json`
     * and all referenced asset bitmaps / paired right eyes / ICC profiles with relative paths.
     */
    suspend fun exportProjectBundle(project: IrisProject, outputZipFile: File): File = withContext(Dispatchers.IO) {
        outputZipFile.parentFile?.mkdirs()
        val pathToEntry = LinkedHashMap<String, String>()
        var seq = 0

        fun registerFile(absPath: String?, prefix: String): String? {
            if (absPath.isNullOrBlank()) return null
            val f = File(absPath)
            if (!f.exists() || !f.isFile) return null
            return pathToEntry.getOrPut(f.absolutePath) {
                val ext = f.extension.ifBlank { "bin" }
                "assets/${prefix}_${++seq}.$ext"
            }
        }

        val portableAssets = project.assets.map { a ->
            a.copy(
                localBitmapPath = registerFile(a.localBitmapPath, "eye") ?: a.localBitmapPath,
                pairedRightBitmapPath = registerFile(a.pairedRightBitmapPath, "eyeR"),
                sourceIccProfilePath = registerFile(a.sourceIccProfilePath, "icc"),
                psdSourcePath = null
            )
        }
        val portableProject = project.copy(assets = portableAssets)

        ZipOutputStream(FileOutputStream(outputZipFile)).use { zos ->
            zos.putNextEntry(ZipEntry("project.json"))
            zos.write(json.encodeToString(portableProject).toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            for ((absPath, entryName) in pathToEntry) {
                val src = File(absPath)
                if (!src.exists()) continue
                zos.putNextEntry(ZipEntry(entryName))
                FileInputStream(src).use { it.copyTo(zos) }
                zos.closeEntry()
            }
        }
        outputZipFile
    }

    /**
     * Imports a portable `.lumiiris` ZIP bundle into local projects storage, unpacking every
     * embedded asset into a fresh project directory and remapping all bitmap/ICC paths cleanly.
     */
    suspend fun importProjectBundle(bundleZipFile: File): IrisProject = withContext(Dispatchers.IO) {
        val newId = "proj_${UUID.randomUUID().toString().replace("-", "").take(10)}"
        val projDir = File(projectsDir, newId).apply { mkdirs() }
        val assetsDir = File(projDir, "assets").apply { mkdirs() }

        var rawProjectJson: String? = null
        val entryToLocalPath = HashMap<String, String>()

        ZipInputStream(FileInputStream(bundleZipFile)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val name = entry.name.replace('\\', '/').trimStart('/')
                if (!entry.isDirectory && !name.contains("..")) {
                    if (name == "project.json") {
                        rawProjectJson = zis.readBytes().toString(Charsets.UTF_8)
                    } else if (name.startsWith("assets/")) {
                        val safeFile = File(assetsDir, File(name).name)
                        FileOutputStream(safeFile).use { zis.copyTo(it) }
                        entryToLocalPath[name] = safeFile.absolutePath
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        val decoded = rawProjectJson?.let { json.decodeFromString<IrisProject>(it) }
            ?: error("工程包缺少有效的 project.json")

        val restoredAssets = decoded.assets.map { a ->
            a.copy(
                localBitmapPath = entryToLocalPath[a.localBitmapPath] ?: a.localBitmapPath,
                pairedRightBitmapPath = a.pairedRightBitmapPath?.let { entryToLocalPath[it] ?: it },
                sourceIccProfilePath = a.sourceIccProfilePath?.let { entryToLocalPath[it] ?: it }
            )
        }
        val imported = decoded.copy(
            id = newId,
            updatedAtEpochMs = System.currentTimeMillis(),
            assets = restoredAssets
        )
        saveProject(imported)
        imported
    }
}
