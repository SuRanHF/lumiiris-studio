package com.bjd.iriscraft.core.project

import com.bjd.iriscraft.core.model.EyeAsset
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class EyeLibraryRepositoryTest {

    @Test
    fun saveRenameMaterializeAndDelete_keepsLibraryIsolatedFromWorkspaceFiles() = runBlocking {
        val tempRoot = Files.createTempDirectory("eye_lib_test_").toFile()
        try {
            val sourceDir = File(tempRoot, "workspace_src").apply { mkdirs() }
            val libraryDir = File(tempRoot, "eye_library")
            val targetWorkspaceDir = File(tempRoot, "workspace_target").apply { mkdirs() }

            val srcLeft = File(sourceDir, "eye1_L.png").apply { writeBytes(byteArrayOf(1, 2, 3, 4, 5)) }
            val srcRight = File(sourceDir, "eye1_R.png").apply { writeBytes(byteArrayOf(6, 7, 8, 9)) }
            val srcSecond = File(sourceDir, "eye2_L.png").apply { writeBytes(byteArrayOf(10, 11, 12)) }

            val asset1 = EyeAsset(
                id = "ws_1",
                name = "星海蓝",
                code = "#01",
                localBitmapPath = srcLeft.absolutePath,
                pairedRightBitmapPath = srcRight.absolutePath,
                targetWidthMm = 14f,
                targetHeightMm = 14f,
                sourceDpi = 600f,
                layoutWeight = 1.5f
            )
            val asset2 = EyeAsset(
                id = "ws_2",
                name = "樱花粉",
                code = "#02",
                localBitmapPath = srcSecond.absolutePath,
                targetWidthMm = 12f,
                targetHeightMm = 12f
            )

            val repo = EyeLibraryRepository(libraryDir)
            val saved = repo.saveGroupFromAssets("春季限定眼片", listOf(asset1, asset2))
            assertEquals("春季限定眼片", saved.name)
            assertEquals(2, saved.items.size)
            assertTrue(repo.computeLibraryBytes() > 0L)

            // Deleting original workspace source files must NOT affect library copies
            srcLeft.delete()
            srcRight.delete()
            srcSecond.delete()
            assertTrue(File(saved.items[0].localBitmapPath).exists())
            assertTrue(File(saved.items[0].pairedRightBitmapPath!!).exists())
            assertTrue(File(saved.items[1].localBitmapPath).exists())

            // Rename group updates both group name and item metadata
            assertTrue(repo.renameGroup(saved.id, "常驻畅销款"))
            val listed = repo.listGroups()
            assertEquals(1, listed.size)
            assertEquals("常驻畅销款", listed.single().name)
            assertTrue(listed.single().items.all { it.importGroupName == "常驻畅销款" })

            // Materialize single item into target workspace produces independent copy
            val firstItemId = listed.single().items.first().id
            val imported = repo.materializeAssetsIntoProject(
                group = listed.single(),
                itemIds = setOf(firstItemId),
                targetProjectAssetDir = targetWorkspaceDir,
                assignedImportGroupId = "igrp_ws_new",
                assignedImportGroupName = "常驻畅销款"
            )
            assertEquals(1, imported.size)
            val importedEye = imported.single()
            assertNotEquals(listed.single().items.first().localBitmapPath, importedEye.localBitmapPath)
            assertTrue(File(importedEye.localBitmapPath).exists())
            assertTrue(File(importedEye.pairedRightBitmapPath!!).exists())
            assertEquals(600f, importedEye.sourceDpi, 0.01f)
            assertEquals(1.5f, importedEye.layoutWeight, 0.01f)

            // Deleting item from library removes its library files without touching materialized workspace files
            assertTrue(repo.deleteItemFromGroup(saved.id, firstItemId))
            assertEquals(1, repo.listGroups().single().items.size)
            assertTrue(File(importedEye.localBitmapPath).exists())

            // Deleting last remaining item automatically removes empty group
            val secondItemId = repo.listGroups().single().items.single().id
            assertTrue(repo.deleteItemFromGroup(saved.id, secondItemId))
            assertTrue(repo.listGroups().isEmpty())
            assertFalse(File(libraryDir, "groups/${saved.id}").exists())
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
