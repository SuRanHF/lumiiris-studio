package com.bjd.iriscraft.core.model

import kotlinx.serialization.Serializable

/**
 * Standard print paper and BJD doll-eye sticker sheet presets.
 */
@Serializable
data class PaperPreset(
    val id: String,
    val name: String,
    val widthMm: Float,
    val heightMm: Float,
    val category: String = "标准纸张"
)

object PaperPresets {
    val A4 = PaperPreset("a4", "A4 (210×297mm)", 210f, 297f, "国际标准")
    val A5 = PaperPreset("a5", "A5 (148×210mm)", 148f, 210f, "国际标准")
    val A3 = PaperPreset("a3", "A3 (297×420mm)", 297f, 420f, "国际标准")
    val B5 = PaperPreset("b5", "B5 (176×250mm)", 176f, 250f, "国际标准")
    val LETTER = PaperPreset("letter", "Letter (215.9×279.4mm)", 215.9f, 279.4f, "北美标准")
    val LEGAL = PaperPreset("legal", "Legal (215.9×355.6mm)", 215.9f, 355.6f, "北美标准")
    val PHOTO_4R = PaperPreset("4r", "6寸 / 4R 相纸 (102×152mm)", 102f, 152f, "相纸尺寸")
    val PHOTO_3R = PaperPreset("3r", "5寸 / 3R 相纸 (89×127mm)", 89f, 127f, "相纸尺寸")
    val PHOTO_5R = PaperPreset("5r", "7寸 / 5R 相纸 (127×178mm)", 127f, 178f, "相纸尺寸")
    val PHOTO_8R = PaperPreset("8r", "10寸 / 8R 相纸 (203×254mm)", 203f, 254f, "相纸尺寸")
    val POSTCARD = PaperPreset("postcard", "明信片 / 硫酸纸小张 (100×148mm)", 100f, 148f, "手作小张")
    val SQUARE_200 = PaperPreset("sq200", "方形贴纸 200×200mm", 200f, 200f, "手作小张")
    val CRICUT_MAT = PaperPreset("cricut", "刻字机贴纸版 (215×279mm)", 215f, 279f, "手作小张")
    val CUSTOM = PaperPreset("custom", "自定义尺寸", 210f, 297f, "自定义")

    val all: List<PaperPreset> = listOf(
        A4, A5, A3, B5,
        PHOTO_4R, PHOTO_3R, PHOTO_5R, PHOTO_8R,
        POSTCARD, SQUARE_200, CRICUT_MAT,
        LETTER, LEGAL, CUSTOM
    )

    fun byId(id: String): PaperPreset = all.firstOrNull { it.id == id } ?: A4
}

/**
 * Common BJD doll eye outer diameters and typical iris proportions.
 */
@Serializable
data class BjdEyeStandardPreset(
    val diameterMm: Float,
    val label: String,
    val scaleHint: String,
    val defaultIrisRatio: Float,
    val baseDiameterMm: Float? = null
)

object BjdEyePresets {
    const val SECTION_LABEL = "眼柄上下高度(眼底大小) 注意：仅供参考。"

    private val shankToBaseDiameterMap: Map<Int, Int> = mapOf(
        5 to 8,
        6 to 10,
        7 to 12,
        8 to 14,
        9 to 16,
        12 to 18,
        13 to 20,
        15 to 22
    )

    val all: List<BjdEyeStandardPreset> = (3..18).map { mm ->
        val baseMm = shankToBaseDiameterMap[mm]
        val label = if (baseMm != null) "${mm}mm(${baseMm}mm)" else "${mm}mm"
        val hint = when (mm) {
            in 3..5 -> "超微眼柄 / 12分精细"
            in 6..9 -> "OB11 / GSC / 8分眼柄"
            in 10..12 -> "6分 / 4分常规眼柄"
            else -> "4分主流 / 3分大瞳眼柄"
        }
        val irisRatio = when {
            mm <= 6 -> 0.56f
            mm <= 10 -> 0.54f
            mm <= 13 -> 0.52f
            else -> 0.50f
        }
        BjdEyeStandardPreset(
            diameterMm = mm.toFloat(),
            label = label,
            scaleHint = hint,
            defaultIrisRatio = irisRatio,
            baseDiameterMm = baseMm?.toFloat()
        )
    }
}
