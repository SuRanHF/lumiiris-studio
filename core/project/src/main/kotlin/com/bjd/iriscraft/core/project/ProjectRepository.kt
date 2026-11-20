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
