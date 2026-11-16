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
    val defaultIrisRatio: Float
)

object BjdEyePresets {
    val all: List<BjdEyeStandardPreset> = listOf(
        BjdEyeStandardPreset(6f, "6mm", "12分 / 超小头 / 动物", 0.56f),
        BjdEyeStandardPreset(8f, "8mm", "OB11 / GSC / 12分", 0.55f),
        BjdEyeStandardPreset(10f, "10mm", "OB11大瞳 / 8分 / 6分小头", 0.54f),
        BjdEyeStandardPreset(12f, "12mm", "6分 / 4分小虹膜", 0.52f),
        BjdEyeStandardPreset(14f, "14mm", "4分主流 / 3分小虹膜", 0.52f),
        BjdEyeStandardPreset(16f, "16mm", "3分主流 / 4分大瞳", 0.50f),
        BjdEyeStandardPreset(18f, "18mm", "3分大眼 / 70+叔体", 0.48f),
        BjdEyeStandardPreset(20f, "20mm", "MDD / DD / 大眼二分", 0.55f),
        BjdEyeStandardPreset(22f, "22mm", "DD / BJD大头特型", 0.56f),
        BjdEyeStandardPreset(24f, "24mm", "三分大娃 / 特大定制", 0.55f)
    )
}
