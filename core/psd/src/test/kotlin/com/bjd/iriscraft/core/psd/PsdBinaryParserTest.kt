package com.bjd.iriscraft.core.psd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File

class PsdBinaryParserTest {

    private val parser = PsdBinaryParser()

    @Test
    fun `parses synthetic RGB PSD streaming with Unicode luni layer name and group lsct`() {
        val bytes = buildSyntheticPsd(
            width = 4,
            height = 4,
            unicodeLayerName = "蓝星瞳 14mm"
        )
        val tmpFile = File.createTempFile("test_iris_", ".psd")
        try {
            tmpFile.writeBytes(bytes)
            val doc = parser.parseMetadata(tmpFile)

            assertEquals(4, doc.header.width)
            assertEquals(4, doc.header.height)
            assertEquals(PsdColorMode.RGB, doc.header.colorMode)
            assertTrue(doc.hasMergedImage)

            val merged = parser.decodeMergedComposite(tmpFile, doc)
            assertNotNull(merged)
            val nonNullMerged = requireNotNull(merged)
            assertEquals(4, nonNullMerged.width)
            assertEquals(4, nonNullMerged.height)

            assertEquals(2, doc.layersTopToBottom.size)
            val folder = doc.layersTopToBottom[0]
            val child = doc.layersTopToBottom[1]
            assertTrue(folder.node.isGroup)
            assertEquals("系列组", folder.node.name)
            assertEquals("蓝星瞳 14mm", child.node.name)
            assertEquals(folder.node.id, child.node.parentGroupId)

            val raster = parser.decodeLayerRaster(tmpFile, doc, child)
            assertNotNull(raster)
            assertEquals(0xFFFF0A14.toInt(), requireNotNull(raster).argbPixels[0])
        } finally {
            tmpFile.delete()
        }
    }

    private fun buildSyntheticPsd(width: Int, height: Int, unicodeLayerName: String): ByteArray {
        val baos = ByteArrayOutputStream()
        val dos = DataOutputStream(baos)

        dos.writeBytes("8BPS")
        dos.writeShort(1)
        dos.write(ByteArray(6))
        dos.writeShort(4)
        dos.writeInt(height)
        dos.writeInt(width)
        dos.writeShort(8)
        dos.writeShort(3)

        dos.writeInt(0) // Color mode
        dos.writeInt(0) // Image resources

        val layerInfo = ByteArrayOutputStream()
        val lOut = DataOutputStream(layerInfo)
        lOut.writeShort(3)

        writeLayerRecord(lOut, 0, 0, 0, 0, channels = listOf(0, 1, 2, -1), chLen = 2, name = "</Layer group>", lsctType = 3)
        val chBytes = 2 + width * height
        writeLayerRecord(lOut, 0, 0, height, width, channels = listOf(0, 1, 2, -1), chLen = chBytes, name = unicodeLayerName, lsctType = null)
        writeLayerRecord(lOut, 0, 0, 0, 0, channels = listOf(0, 1, 2, -1), chLen = 2, name = "系列组", lsctType = 1)

        repeat(4) { lOut.writeShort(0) }
        val channelValues = intArrayOf(255, 10, 20, 255)
        for (v in channelValues) {
            lOut.writeShort(0)
            repeat(width * height) { lOut.writeByte(v) }
        }
        repeat(4) { lOut.writeShort(0) }

        val layerInfoBytes = layerInfo.toByteArray()
        dos.writeInt(4 + layerInfoBytes.size)
        dos.writeInt(layerInfoBytes.size)
        dos.write(layerInfoBytes)

        dos.writeShort(0)
        for (v in channelValues) {
            repeat(width * height) { dos.writeByte(v) }
        }

        dos.flush()
        return baos.toByteArray()
    }

    private fun writeLayerRecord(
        out: DataOutputStream,
        top: Int,
        left: Int,
        bottom: Int,
        right: Int,
        channels: List<Int>,
        chLen: Int,
        name: String,
        lsctType: Int?
    ) {
        out.writeInt(top)
        out.writeInt(left)
        out.writeInt(bottom)
        out.writeInt(right)
        out.writeShort(channels.size)
        for (ch in channels) {
            out.writeShort(ch)
            out.writeInt(chLen)
        }
        out.writeBytes("8BIM")
        out.writeBytes("norm")
        out.writeByte(255)
        out.writeByte(0)
        out.writeByte(0)
        out.writeByte(0)

        val extra = ByteArrayOutputStream()
        val eOut = DataOutputStream(extra)
        eOut.writeInt(0)
        eOut.writeInt(0)
        val ascii = "layer".toByteArray(Charsets.US_ASCII)
        eOut.writeByte(ascii.size)
        eOut.write(ascii)
        val pad = (4 - ((1 + ascii.size) % 4)) % 4
        eOut.write(ByteArray(pad))

        val utf16 = name.toByteArray(Charsets.UTF_16BE)
        val luniLen = 4 + utf16.size
        eOut.writeBytes("8BIM")
        eOut.writeBytes("luni")
        eOut.writeInt(luniLen)
        eOut.writeInt(name.length)
        eOut.write(utf16)
        if (luniLen % 2 != 0) eOut.writeByte(0)

        if (lsctType != null) {
            eOut.writeBytes("8BIM")
            eOut.writeBytes("lsct")
            eOut.writeInt(4)
            eOut.writeInt(lsctType)
        }

        val extraBytes = extra.toByteArray()
        out.writeInt(extraBytes.size)
        out.write(extraBytes)
    }
}
