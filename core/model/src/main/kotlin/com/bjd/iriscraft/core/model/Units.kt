package com.bjd.iriscraft.core.model

import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

/**
 * Physical & pixel unit types supported across the studio UI and layout engine.
 * Canonical storage inside [LayoutConfig] and [PlacedEyeItem] is always millimeters (mm)
 * so print output never loses physical scale across DPI changes.
 */
@Serializable
enum class UnitType(val suffix: String, val displayName: String) {
    MM("mm", "毫米 (mm)"),
    CM("cm", "厘米 (cm)"),
    INCH("in", "英寸 (in)"),
    PX("px", "像素 (px)");
}

object UnitConverter {
    private const val MM_PER_INCH = 25.4f

    fun toMm(value: Float, unit: UnitType, dpi: Int): Float = when (unit) {
        UnitType.MM -> value
        UnitType.CM -> value * 10f
        UnitType.INCH -> value * MM_PER_INCH
        UnitType.PX -> if (dpi <= 0) value else (value / dpi.toFloat()) * MM_PER_INCH
    }

    fun fromMm(mm: Float, unit: UnitType, dpi: Int): Float = when (unit) {
        UnitType.MM -> mm
        UnitType.CM -> mm / 10f
        UnitType.INCH -> mm / MM_PER_INCH
        UnitType.PX -> (mm / MM_PER_INCH) * dpi.toFloat()
    }

    fun mmToPx(mm: Float, dpi: Int): Int = ((mm / MM_PER_INCH) * dpi.toFloat()).roundToInt()

    fun mmToPxFloat(mm: Float, dpi: Int): Float = (mm / MM_PER_INCH) * dpi.toFloat()

    /**
     * Converts millimeters to PostScript points (1 inch = 72 pt) for exact-scale PDF generation.
     */
    fun mmToPt(mm: Float): Float = (mm / MM_PER_INCH) * 72f

    fun formatValue(mm: Float, unit: UnitType, dpi: Int): String {
        val v = fromMm(mm, unit, dpi)
        return when (unit) {
            UnitType.PX -> "${v.roundToInt()} ${unit.suffix}"
            UnitType.MM -> "${"%.1f".format(v)} ${unit.suffix}"
            UnitType.CM -> "${"%.2f".format(v)} ${unit.suffix}"
            UnitType.INCH -> "${"%.2f".format(v)} ${unit.suffix}"
        }
    }
}
