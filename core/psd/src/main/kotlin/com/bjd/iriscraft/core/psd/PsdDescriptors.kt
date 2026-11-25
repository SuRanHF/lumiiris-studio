package com.bjd.iriscraft.core.psd

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure-Kotlin parser for Adobe Photoshop big-endian ActionDescriptor structures
 * (`Objc`, `VlLs`, `UntF`, `TEXT`, `doub`, `long`, `comp`, `bool`, `enum`, `tdta`, etc.).
 *
 * Used by `'SoCo'`, `'GdFl'`, `'lfx2'`, `'lmfx'`, `'CgEd'`, `'vibA'`, `'expA'`, `'phfl'`,
 * `'blwh'`, `'grdm'`, and similar Photoshop Additional Layer Information blocks.
 */
internal sealed class PsdDescriptorValue {
    data class ObjectValue(
        val name: String,
        val classId: String,
        val items: Map<String, PsdDescriptorValue>
    ) : PsdDescriptorValue() {
        fun getDouble(vararg keys: String): Double? {
            for (k in keys) {
                when (val v = items[k]) {
                    is DoubleValue -> return v.value
                    is UnitDoubleValue -> return v.value
                    is LongValue -> return v.value.toDouble()
                    else -> Unit
                }
            }
            return null
        }

        fun getUnitDouble(vararg keys: String): UnitDoubleValue? {
            for (k in keys) {
                val v = items[k]
                if (v is UnitDoubleValue) return v
            }
            return null
        }

        fun getInt(vararg keys: String): Int? {
            for (k in keys) {
                when (val v = items[k]) {
                    is LongValue -> return v.value
                    is DoubleValue -> return v.value.roundToInt()
                    is UnitDoubleValue -> return v.value.roundToInt()
                    else -> Unit
                }
            }
            return null
        }

        fun getBoolean(vararg keys: String): Boolean? {
            for (k in keys) {
                val v = items[k]
                if (v is BoolValue) return v.value
            }
            return null
        }

        fun getString(vararg keys: String): String? {
            for (k in keys) {
                val v = items[k]
                if (v is TextValue) return v.text
            }
            return null
        }

        fun getEnum(vararg keys: String): EnumValue? {
            for (k in keys) {
                val v = items[k]
                if (v is EnumValue) return v
            }
            return null
        }

        fun getObject(vararg keys: String): ObjectValue? {
            for (k in keys) {
                val v = items[k]
                if (v is ObjectValue) return v
            }
            return null
        }

        fun getList(vararg keys: String): List<PsdDescriptorValue>? {
            for (k in keys) {
                val v = items[k]
                if (v is ListValue) return v.items
            }
            return null
        }

        fun getRawData(vararg keys: String): ByteArray? {
            for (k in keys) {
                val v = items[k]
                if (v is RawDataValue) return v.bytes
            }
            return null
        }
    }

    data class ListValue(val items: List<PsdDescriptorValue>) : PsdDescriptorValue()
    data class DoubleValue(val value: Double) : PsdDescriptorValue()
    data class UnitDoubleValue(val unit: String, val value: Double) : PsdDescriptorValue()
    data class TextValue(val text: String) : PsdDescriptorValue()
    data class EnumValue(val typeId: String, val value: String) : PsdDescriptorValue()
    data class LongValue(val value: Int) : PsdDescriptorValue()
    data class CompValue(val value: Long) : PsdDescriptorValue()
    data class BoolValue(val value: Boolean) : PsdDescriptorValue()
    data class ClassValue(val name: String, val classId: String) : PsdDescriptorValue()
    data class RawDataValue(val bytes: ByteArray) : PsdDescriptorValue()
    object UnknownValue : PsdDescriptorValue()
}

internal object PsdDescriptorParser {

    /**
     * Parses a Photoshop descriptor starting with a 4-byte descriptor version (usually 16),
     * or returns null if malformed / truncated.
     */
    fun parseVersionedDescriptor(bytes: ByteArray, offset: Int = 0): PsdDescriptorValue.ObjectValue? {
        if (offset + 4 > bytes.size) return null
        val reader = ByteReader(bytes, offset)
        val version = reader.readInt32()
        if (version !in 1..64) {
            val fallback = ByteReader(bytes, offset)
            return runCatching { readDescriptor(fallback) }.getOrNull()
        }
        return runCatching { readDescriptor(reader) }.getOrNull()
    }

    fun parseDescriptor(bytes: ByteArray, offset: Int = 0): PsdDescriptorValue.ObjectValue? {
        val reader = ByteReader(bytes, offset)
        return runCatching { readDescriptor(reader) }.getOrNull()
    }

    /**
     * Resolves a Photoshop Descriptor color object (`Clr ` with class `'RGBC'`, `'CMYC'`,
     * `'HSBC'`, `'Grsc'`, `'LbCl'`, or `'BkCl'`) into an sRGB 0x00RRGGBB integer using the
     * document's [colorConverter].
     */
    fun resolveColorToSrgbInt(
        colorObj: PsdDescriptorValue.ObjectValue?,
        colorConverter: PsdColorConverter?
    ): Int? {
        if (colorObj == null) return null
        val conv = colorConverter
        return when (colorObj.classId) {
            "RGBC" -> {
                val r = (colorObj.getDouble("Rd  ", "red ") ?: 0.0).roundToInt().coerceIn(0, 255)
                val g = (colorObj.getDouble("Grn ", "green") ?: 0.0).roundToInt().coerceIn(0, 255)
                val b = (colorObj.getDouble("Bl  ", "blue") ?: 0.0).roundToInt().coerceIn(0, 255)
                if (conv != null && conv.colorMode == PsdColorMode.RGB && !conv.isIdentitySrgb) {
                    conv.convertRgbBytesToSrgbInt(r, g, b)
                } else {
                    (r shl 16) or (g shl 8) or b
                }
            }
            "CMYC" -> {
                val c = ((colorObj.getDouble("Cyn ") ?: 0.0) / 100.0).toFloat().coerceIn(0f, 1f)
                val m = ((colorObj.getDouble("Mgnt") ?: 0.0) / 100.0).toFloat().coerceIn(0f, 1f)
                val y = ((colorObj.getDouble("Ylw ") ?: 0.0) / 100.0).toFloat().coerceIn(0f, 1f)
                val k = ((colorObj.getDouble("Blck") ?: 0.0) / 100.0).toFloat().coerceIn(0f, 1f)
                if (conv != null && conv.colorMode == PsdColorMode.CMYK) {
                    conv.convertInkFractionsToSrgbInt(c, m, y, k)
                } else {
                    PsdColorConverter.fallbackCoatedCmykInkToSrgbInt(c, m, y, k)
                }
            }
            "HSBC" -> {
                val h = (((colorObj.getDouble("H   ") ?: 0.0) % 360.0 + 360.0) % 360.0).toFloat()
                val s = ((colorObj.getDouble("Strt") ?: 0.0) / 100.0).toFloat().coerceIn(0f, 1f)
                val v = ((colorObj.getDouble("Brgh") ?: 0.0) / 100.0).toFloat().coerceIn(0f, 1f)
                hsbToSrgbInt(h, s, v)
            }
            "Grsc" -> {
                // Photoshop Grsc stores black ink percentage: 0% = White (255), 100% = Black (0)
                val inkPct = (colorObj.getDouble("Gry ") ?: 0.0).coerceIn(0.0, 100.0)
                val grayByte = ((100.0 - inkPct) / 100.0 * 255.0).roundToInt().coerceIn(0, 255)
                if (conv != null && conv.colorMode == PsdColorMode.GRAYSCALE) {
                    conv.convertGrayByteToSrgbInt(grayByte)
                } else {
                    (grayByte shl 16) or (grayByte shl 8) or grayByte
                }
            }
            "LbCl" -> {
                val l = (colorObj.getDouble("Lmnc") ?: 0.0).toFloat()
                val a = (colorObj.getDouble("A   ") ?: 0.0).toFloat()
                val b = (colorObj.getDouble("B   ") ?: 0.0).toFloat()
                PsdColorConverter.cieLabD50ToSrgbInt(l, a, b)
            }
            else -> {
                val r = colorObj.getDouble("Rd  ")
                val g = colorObj.getDouble("Grn ")
                val b = colorObj.getDouble("Bl  ")
                if (r != null && g != null && b != null) {
                    ((r.roundToInt().coerceIn(0, 255) shl 16) or
                        (g.roundToInt().coerceIn(0, 255) shl 8) or
                        b.roundToInt().coerceIn(0, 255))
                } else {
                    null
                }
            }
        }
    }

    private fun hsbToSrgbInt(hDeg: Float, s: Float, v: Float): Int {
        val c = v * s
        val x = c * (1f - abs((hDeg / 60f) % 2f - 1f))
        val m = v - c
        val (rf, gf, bf) = when {
            hDeg < 60f -> Triple(c, x, 0f)
            hDeg < 120f -> Triple(x, c, 0f)
            hDeg < 180f -> Triple(0f, c, x)
            hDeg < 240f -> Triple(0f, x, c)
            hDeg < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val r = ((rf + m) * 255f).roundToInt().coerceIn(0, 255)
        val g = ((gf + m) * 255f).roundToInt().coerceIn(0, 255)
        val b = ((bf + m) * 255f).roundToInt().coerceIn(0, 255)
        return (r shl 16) or (g shl 8) or b
    }

    private fun readDescriptor(r: ByteReader): PsdDescriptorValue.ObjectValue {
        val name = r.readUnicodeString()
        val classId = r.readIdString()
        val count = r.readInt32().coerceIn(0, 4096)
        val items = LinkedHashMap<String, PsdDescriptorValue>(count)
        for (i in 0 until count) {
            if (!r.hasRemaining(4)) break
            val key = r.readIdString()
            val value = readTypedValue(r)
            items[key] = value
        }
        return PsdDescriptorValue.ObjectValue(name, classId, items)
    }

    private fun readTypedValue(r: ByteReader): PsdDescriptorValue {
        val type = r.readFourCc()
        return when (type) {
            "obj " -> {
                val count = r.readInt32().coerceIn(0, 512)
                for (i in 0 until count) {
                    val refType = r.readFourCc()
                    skipReference(r, refType)
                }
                PsdDescriptorValue.UnknownValue
            }
            "Objc", "GlbO" -> readDescriptor(r)
            "VlLs" -> {
                val count = r.readInt32().coerceIn(0, 8192)
                val list = ArrayList<PsdDescriptorValue>(count)
                for (i in 0 until count) {
                    if (!r.hasRemaining(4)) break
                    list += readTypedValue(r)
                }
                PsdDescriptorValue.ListValue(list)
            }
            "doub" -> PsdDescriptorValue.DoubleValue(r.readDouble())
            "UntF" -> {
                val unit = r.readFourCc()
                val value = r.readDouble()
                PsdDescriptorValue.UnitDoubleValue(unit, value)
            }
            "TEXT" -> PsdDescriptorValue.TextValue(r.readUnicodeString())
            "enum" -> {
                val typeId = r.readIdString()
                val enumVal = r.readIdString()
                PsdDescriptorValue.EnumValue(typeId, enumVal)
            }
            "long" -> PsdDescriptorValue.LongValue(r.readInt32())
            "comp" -> PsdDescriptorValue.CompValue(r.readInt64())
            "bool" -> PsdDescriptorValue.BoolValue(r.readUByte() != 0)
            "type", "GlbC" -> {
                val name = r.readUnicodeString()
                val classId = r.readIdString()
                PsdDescriptorValue.ClassValue(name, classId)
            }
            "alis", "tdta" -> {
                val len = r.readInt32().coerceAtLeast(0)
                PsdDescriptorValue.RawDataValue(r.readBytes(len))
            }
            "ObAr" -> {
                r.readInt32() // version
                r.readUnicodeString() // name
                r.readIdString() // classId
                val listCount = r.readInt32().coerceIn(0, 4096)
                for (i in 0 until listCount) {
                    if (!r.hasRemaining(4)) break
                    r.readIdString() // key
                    val unitType = r.readFourCc() // 'UnFl' or similar
                    if (unitType == "UnFl") {
                        r.readFourCc() // unit
                        val len = r.readInt32().coerceIn(0, 100000)
                        r.skip(len * 8)
                    } else {
                        break
                    }
                }
                PsdDescriptorValue.UnknownValue
            }
            else -> throw IllegalArgumentException("Unsupported descriptor OSType: '$type'")
        }
    }

    private fun skipReference(r: ByteReader, refType: String) {
        when (refType) {
            "prop" -> {
                r.readUnicodeString()
                r.readIdString()
                r.readIdString()
            }
            "Clss" -> {
                r.readUnicodeString()
                r.readIdString()
            }
            "Enmr" -> {
                r.readUnicodeString()
                r.readIdString()
                r.readIdString()
                r.readIdString()
            }
            "rele" -> {
                r.readUnicodeString()
                r.readIdString()
                r.readInt32()
            }
            "Idnt", "indx" -> {
                r.readInt32()
            }
            "name" -> {
                r.readUnicodeString()
                r.readIdString()
                r.readUnicodeString()
            }
            else -> throw IllegalArgumentException("Unsupported descriptor ref type: '$refType'")
        }
    }

    private class ByteReader(private val data: ByteArray, start: Int = 0) {
        private var pos: Int = start

        fun hasRemaining(count: Int): Boolean = pos + count <= data.size

        fun skip(count: Int) {
            pos = min(data.size, pos + max(0, count))
        }

        fun readUByte(): Int {
            if (pos >= data.size) throw IndexOutOfBoundsException("EOF")
            return data[pos++].toInt() and 0xFF
        }

        fun readInt32(): Int {
            if (pos + 4 > data.size) throw IndexOutOfBoundsException("EOF int32")
            val v = ByteBuffer.wrap(data, pos, 4).order(ByteOrder.BIG_ENDIAN).int
            pos += 4
            return v
        }

        fun readInt64(): Long {
            if (pos + 8 > data.size) throw IndexOutOfBoundsException("EOF int64")
            val v = ByteBuffer.wrap(data, pos, 8).order(ByteOrder.BIG_ENDIAN).long
            pos += 8
            return v
        }

        fun readDouble(): Double {
            if (pos + 8 > data.size) throw IndexOutOfBoundsException("EOF double")
            val v = ByteBuffer.wrap(data, pos, 8).order(ByteOrder.BIG_ENDIAN).double
            pos += 8
            return v
        }

        fun readFourCc(): String {
            if (pos + 4 > data.size) throw IndexOutOfBoundsException("EOF fourcc")
            val s = String(data, pos, 4, Charsets.ISO_8859_1)
            pos += 4
            return s
        }

        fun readBytes(len: Int): ByteArray {
            val safe = len.coerceIn(0, data.size - pos)
            val out = data.copyOfRange(pos, pos + safe)
            pos += safe
            return out
        }

        fun readIdString(): String {
            val len = readInt32()
            val actual = if (len == 0) 4 else len
            if (actual < 0 || pos + actual > data.size) {
                throw IndexOutOfBoundsException("EOF id string len=$actual")
            }
            val s = String(data, pos, actual, Charsets.ISO_8859_1)
            pos += actual
            return s
        }

        fun readUnicodeString(): String {
            val charCount = readInt32().coerceIn(0, 65535)
            val byteLen = charCount * 2
            if (pos + byteLen > data.size) {
                throw IndexOutOfBoundsException("EOF unicode string chars=$charCount")
            }
            val raw = String(data, pos, byteLen, Charsets.UTF_16BE)
            pos += byteLen
            return raw.trimEnd('\u0000')
        }
    }
}
