package com.bjd.iriscraft.core.psd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File

class PsdColorVariantAnalyzerTest {

    private val parser = PsdBinaryParser()
    private val analyzer = PsdColorVariantAnalyzer(parser)

    @Test
    fun `detects stacked red blue green colorway layers in folder while excluding highlight and sclera`() {
        val bytes = buildMultiColorEyePsd()
        val tmp = File.createTempFile("multicolor_", ".psd")
        try {
            tmp.writeBytes(bytes)
            val doc = parser.parseMetadata(tmp)
            val analysis = analyzer.analyze(tmp, doc)

            assertEquals("虹膜配色", analysis.parentGroupName)
            assertEquals(3, analysis.variants.size)
            val names = analysis.variants.map { it.name }.toSet()
            assertTrue(names.contains("樱花粉"))
            assertTrue(names.contains("冰海蓝"))
            assertTrue(names.contains("翡翠绿"))

            val bgIds = PsdLayerClassifier.findBackgroundLayerIds(doc)
            val bgNames = doc.layersTopToBottom.filter { it.node.id in bgIds }.map { it.node.name }.toSet()
            assertTrue(bgNames.contains("白底"))
            assertEquals(1, bgNames.size)
        } finally {
            tmp.delete()
        }
    }

    private fun buildMultiColorEyePsd(): ByteArray {
        val w = 32
        val h = 32
        val baos = ByteArrayOutputStream()
        val dos = DataOutputStream(baos)

        dos.writeBytes("8BPS")
        dos.writeShort(1)
        dos.write(ByteArray(6))
        dos.writeShort(4)
        dos.writeInt(h)
        dos.writeInt(w)
        dos.writeShort(8)
        dos.writeShort(3)
        dos.writeInt(0)
        dos.writeInt(0)

        // Bottom-to-top in PSD records:
        // 0: Sclera base ("白底", full 32x32 white)
        // 1: Group close ("</Layer group>", lsct=3)
        // 2: "翡翠绿" (16x16 at 8..24, green, hidden flag)
        // 3: "冰海蓝" (16x16 at 8..24, blue, hidden flag)
        // 4: "樱花粉" (16x16 at 8..24, rose, visible flag)
        // 5: Group open ("虹膜配色", lsct=1)
        // 6: "高光" (white highlight at 10..14)
        val layerInfo = ByteArrayOutputStream()
        val lOut = DataOutputStream(layerInfo)
        lOut.writeShort(7)

        val fullLen = 2 + w * h
        val eyeLen = 2 + 16 * 16
        val hlLen = 2 + 4 * 4

        writeLayerRec(lOut, 0, 0, h, w, chLen = fullLen, name = "白底", hidden = false, lsct = null)
        writeLayerRec(lOut, 0, 0, 0, 0, chLen = 2, name = "</Layer group>", hidden = false, lsct = 3)
        writeLayerRec(lOut, 8, 8, 24, 24, chLen = eyeLen, name = "翡翠绿", hidden = true, lsct = null)
        writeLayerRec(lOut, 8, 8, 24, 24, chLen = eyeLen, name = "冰海蓝", hidden = true, lsct = null)
        writeLayerRec(lOut, 8, 8, 24, 24, chLen = eyeLen, name = "樱花粉", hidden = false, lsct = null)
        writeLayerRec(lOut, 0, 0, 0, 0, chLen = 2, name = "虹膜配色", hidden = false, lsct = 1)
        writeLayerRec(lOut, 10, 10, 14, 14, chLen = hlLen, name = "高光", hidden = false, lsct = null)

        // Channel pixel blocks match record order
        writeSolidRgbaChannels(lOut, w, h, 255, 255, 255, 255) // 白底
        repeat(4) { lOut.writeShort(0) }                         // </Layer group>
        writeSolidRgbaChannels(lOut, 16, 16, 30, 195, 110, 255) // 翡翠绿
        writeSolidRgbaChannels(lOut, 16, 16, 35, 130, 245, 255) // 冰海蓝
        writeSolidRgbaChannels(lOut, 16, 16, 240, 80, 145, 255) // 樱花粉
        repeat(4) { lOut.writeShort(0) }                         // 虹膜配色
        writeSolidRgbaChannels(lOut, 4, 4, 255, 255, 255, 255)  // 高光

        val layerBytes = layerInfo.toByteArray()
        dos.writeInt(4 + layerBytes.size)
        dos.writeInt(layerBytes.size)
        dos.write(layerBytes)

        // Minimal merged composite
        dos.writeShort(0)
        repeat(4) { repeat(w * h) { dos.writeByte(255) } }
        dos.flush()
        return baos.toByteArray()
    }

    private fun writeSolidRgbaChannels(out: DataOutputStream, w: Int, h: Int, r: Int, g: Int, b: Int, a: Int) {
        val vals = intArrayOf(r, g, b, a)
        for (v in vals) {
            out.writeShort(0)
            repeat(w * h) { out.writeByte(v) }
        }
    }

    private fun writeLayerRec(
        out: DataOutputStream,
        top: Int,
        left: Int,
        bottom: Int,
        right: Int,
        chLen: Int,
        name: String,
        hidden: Boolean,
        lsct: Int?
    ) {
        out.writeInt(top); out.writeInt(left); out.writeInt(bottom); out.writeInt(right)
        val channels = listOf(0, 1, 2, -1)
        out.writeShort(channels.size)
        for (ch in channels) {
            out.writeShort(ch)
            out.writeInt(chLen)
        }
        out.writeBytes("8BIM")
        out.writeBytes("norm")
        out.writeByte(255)
        out.writeByte(0)
        out.writeByte(if (hidden) 0x02 else 0x00)
        out.writeByte(0)

        val extra = ByteArrayOutputStream()
        val eOut = DataOutputStream(extra)
        eOut.writeInt(0); eOut.writeInt(0)
        val ascii = "layer".toByteArray(Charsets.US_ASCII)
        eOut.writeByte(ascii.size); eOut.write(ascii)
        val pad = (4 - ((1 + ascii.size) % 4)) % 4
        eOut.write(ByteArray(pad))

        val utf16 = name.toByteArray(Charsets.UTF_16BE)
        val luniLen = 4 + utf16.size
        eOut.writeBytes("8BIM"); eOut.writeBytes("luni")
        eOut.writeInt(luniLen); eOut.writeInt(name.length); eOut.write(utf16)
        if (luniLen % 2 != 0) eOut.writeByte(0)

        if (lsct != null) {
            eOut.writeBytes("8BIM"); eOut.writeBytes("lsct")
            eOut.writeInt(4); eOut.writeInt(lsct)
        }
        val extraBytes = extra.toByteArray()
        out.writeInt(extraBytes.size)
        out.write(extraBytes)
    }
}
