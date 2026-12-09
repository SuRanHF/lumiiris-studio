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

class ProjectRepository(private val context: Context) {

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
    }

    private val projectsDir: File get() = File(context.filesDir, "projects").apply { mkdirs() }
    private val presetsDir: File get() = File(context.filesDir, "presets").apply { mkdirs() }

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
            eyeLibraryBytes = dirBytes(File(context.filesDir, "eye_library"))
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

    fun getDollHeadDir(): File = File(context.filesDir, "doll_heads").apply { mkdirs() }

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
}
