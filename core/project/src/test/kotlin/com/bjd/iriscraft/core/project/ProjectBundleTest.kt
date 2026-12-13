package com.bjd.iriscraft.core.project

import com.bjd.iriscraft.core.model.EyeAsset
import com.bjd.iriscraft.core.model.IrisProject
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ProjectBundleTest {

    @Test
    fun exportAndImportPortableLumiirisProjectBundle_preservesAssetsAndRemapsPaths() = runBlocking {
        val tempRoot = Files.createTempDirectory("proj_bundle_test_").toFile()
        try {
            val repo = ProjectRepository(File(tempRoot, "files").apply { mkdirs() })
            val srcDir = File(tempRoot, "src").apply { mkdirs() }
            val eyeFile = File(srcDir, "eye_orig.png").apply { writeBytes(byteArrayOf(1, 2, 3, 4, 5, 6)) }
            val iccFile = File(srcDir, "cmyk.icc").apply { writeBytes(ByteArray(128) { 42 }) }

            val project = IrisProject(
                id = "proj_src",
                name = "测试工程包",
                createdAtEpochMs = 1000L,
                updatedAtEpochMs = 2000L,
                assets = listOf(
                    EyeAsset(
                        id = "a1",
                        name = "星海",
                        localBitmapPath = eyeFile.absolutePath,
                        sourceIccProfilePath = iccFile.absolutePath
                    )
                )
            )

            val bundleZip = File(tempRoot, "test_out.lumiiris")
            repo.exportProjectBundle(project, bundleZip)
            assertTrue(bundleZip.exists() && bundleZip.length() > 0L)

            // Delete originals to verify imported bundle is 100% self-contained
            eyeFile.delete()
            iccFile.delete()

            val imported = repo.importProjectBundle(bundleZip)
            assertEquals("测试工程包", imported.name)
            assertEquals(1, imported.assets.size)
            val restoredEye = File(imported.assets[0].localBitmapPath)
            val restoredIcc = imported.assets[0].sourceIccProfilePath?.let { File(it) }
            assertTrue(restoredEye.exists())
            assertEquals(6L, restoredEye.length())
            assertNotNull(restoredIcc)
            assertTrue(restoredIcc!!.exists())
            assertEquals(128L, restoredIcc.length())
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
