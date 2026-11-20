package com.bjd.iriscraft.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class TryOnSubMode(val displayName: String) {
    BASE_AND_STEM("底座 & 眼柄"),
    DOLL_HEAD_TRY_ON("入头试戴")
}

@Serializable
enum class EyeBaseStyle(val displayName: String, val subtitle: String) {
    DOME_WITH_STEM("带柄半球底座", "高弧度半球白瓷底座 + 背侧立体圆柱眼柄与带柄瞳片折弯贴合示意"),
    FLAT_CABOCHON("无柄平底眼片", "薄边玻璃贴片 + 平底托盘包边倒角"),
    ANIME_OVAL("二次元椭圆底座", "纵向椭圆动漫眼基底 + 背部扁柄定位柱")
}

@Serializable
enum class ScleraTone(
    val displayName: String,
    val centerColorArgb: Int,
    val midColorArgb: Int,
    val rimShadowArgb: Int
) {
    PORCELAIN_WHITE("冷白瓷", 0xFFFFFFFF.toInt(), 0xFFF5F8FC.toInt(), 0xFFC5D1E0.toInt()),
    CREAM_IVORY("暖奶白", 0xFFFFFEF9.toInt(), 0xFFFAF3E6.toInt(), 0xFFD9C9B2.toInt()),
    SOFT_PEACH("浅肤白", 0xFFFFFAF6.toInt(), 0xFFFCECE2.toInt(), 0xFFDDBCA8.toInt())
}

@Serializable
enum class CatchlightStyle(val displayName: String) {
    NONE("无高光"),
    WINDOW_SOFT("窗边柔光"),
    RING_LIGHT("环形补光"),
    STAR_SPARKLE("星芒双点")
}

@Serializable
enum class EyeAdjustTarget(val displayName: String) {
    BOTH("双眼联动"),
    LEFT_ONLY("仅调左眼"),
    RIGHT_ONLY("仅调右眼")
}

@Serializable
data class EyeSocketAnchorBox(
    val centerX: Float = 0.32f,
    val centerY: Float = 0.49f,
    val halfWidth: Float = 0.115f,
    val halfHeight: Float = 0.070f,
    val tiltDeg: Float = 0f,
    val upperArch: Float = 0.20f,
    val lowerArch: Float = 0.12f,
    val featherRatio: Float = 0.05f
)

@Serializable
enum class BuiltinHeadPreset(
    val displayName: String,
    val subtitle: String,
    val interpupillaryMm: Float,
    val leftBox: EyeSocketAnchorBox,
    val rightBox: EyeSocketAnchorBox
) {
    SWEET_ALMOND(
        displayName = "三分甜美圆杏眼",
        subtitle = "眼裂饱满圆润 · 适合 14~16mm",
        interpupillaryMm = 32f,
        leftBox = EyeSocketAnchorBox(0.32f, 0.49f, 0.115f, 0.072f, -2f, 0.22f, 0.14f),
        rightBox = EyeSocketAnchorBox(0.68f, 0.49f, 0.115f, 0.072f, 2f, 0.22f, 0.14f)
    ),
    COOL_PHOENIX(
        displayName = "三分清冷丹凤眼",
        subtitle = "眼尾微挑狭长 · 适合 12~14mm",
        interpupillaryMm = 33f,
        leftBox = EyeSocketAnchorBox(0.315f, 0.49f, 0.122f, 0.054f, -8f, 0.16f, 0.08f),
        rightBox = EyeSocketAnchorBox(0.685f, 0.49f, 0.122f, 0.054f, 8f, 0.16f, 0.08f)
    ),
    DROOPY_PUPPY(
        displayName = "四分无辜下垂眼",
        subtitle = "眼尾微垂幼态 · 适合 14~16mm",
        interpupillaryMm = 29f,
        leftBox = EyeSocketAnchorBox(0.325f, 0.50f, 0.112f, 0.074f, 6f, 0.20f, 0.18f),
        rightBox = EyeSocketAnchorBox(0.675f, 0.50f, 0.112f, 0.074f, -6f, 0.20f, 0.18f)
    ),
    ANIME_MDD(
        displayName = "二次元大眼眶 (MDD/DD)",
        subtitle = "纵向大开口动漫眼眶 · 适合 18~22mm",
        interpupillaryMm = 34f,
        leftBox = EyeSocketAnchorBox(0.31f, 0.49f, 0.125f, 0.098f, -1f, 0.26f, 0.20f),
        rightBox = EyeSocketAnchorBox(0.69f, 0.49f, 0.125f, 0.098f, 1f, 0.26f, 0.20f)
    )
}

@Serializable
enum class SocketCutoutToolMode(val displayName: String) {
    ADJUST_EYES("调整眼珠"),
    SMART_BRUSH("涂抹自动识别"),
    BRUSH_ERASER("手动橡皮擦"),
    BRUSH_RESTORE("恢复眼皮"),
    ANCHOR_OVAL("四点框微调")
}

@Serializable
data class NormalizedPoint(
    val x: Float,
    val y: Float
)

@Serializable
data class SavedDollHeadProfile(
    val id: String,
    val name: String,
    val photoPath: String,
    val brushMaskPath: String? = null,
    val baseAiMaskPath: String? = null,
    val useAnchorBoxes: Boolean = false,
    val hasDetectedLeftSocket: Boolean = false,
    val hasDetectedRightSocket: Boolean = false,
    val leftSocket: EyeSocketAnchorBox = BuiltinHeadPreset.SWEET_ALMOND.leftBox,
    val rightSocket: EyeSocketAnchorBox = BuiltinHeadPreset.SWEET_ALMOND.rightBox,
    val leftEyeContour: List<NormalizedPoint> = emptyList(),
    val rightEyeContour: List<NormalizedPoint> = emptyList(),
    val socketExpandRatio: Float = 0.0f,
    val socketFeatherRatio: Float = 0.04f,
    val autoDetectMethod: String = "",
    val referenceInterpupillaryMm: Float = 32f
)

@Serializable
data class TryOnConfig(
    val subMode: TryOnSubMode = TryOnSubMode.BASE_AND_STEM,
    val baseStyle: EyeBaseStyle = EyeBaseStyle.DOME_WITH_STEM,
    val scleraTone: ScleraTone = ScleraTone.PORCELAIN_WHITE,
    val catchlightStyle: CatchlightStyle = CatchlightStyle.NONE,
    val catchlightIntensity: Float = 0.80f,
    val lightAngleDeg: Float = -38f,
    val lightElevation: Float = 0.55f,
    val domeRefractionFactor: Float = 1.08f,
    val showPaperStemFoldGuide: Boolean = true,
    val showScleraBacking: Boolean = true,
    val previewDiameterMm: Float = 14.0f,
    val previewIrisRatio: Float = 0.54f,
    val gazeX: Float = 0f,
    val gazeY: Float = 0f,
    val eyeAdjustTarget: EyeAdjustTarget = EyeAdjustTarget.BOTH,
    val eyeScaleMultiplier: Float = 1.0f,
    val leftEyeOffsetX: Float = 0f,
    val leftEyeOffsetY: Float = 0f,
    val rightEyeOffsetX: Float = 0f,
    val rightEyeOffsetY: Float = 0f,
    val leftEyeScale: Float = 1.0f,
    val rightEyeScale: Float = 1.0f,
    val convergence: Float = 0.05f,
    val interEyeOffsetRatio: Float = 0f,
    val leftEyeRotationDeg: Float = 0f,
    val rightEyeRotationDeg: Float = 0f,
    val eyelidShadowIntensity: Float = 0.70f,
    val skinToneArgb: Int = 0xFFFFEFE6.toInt(),
    val builtinHeadPreset: BuiltinHeadPreset = BuiltinHeadPreset.SWEET_ALMOND,
    val activeCustomHeadId: String? = null,
    val cutoutToolMode: SocketCutoutToolMode = SocketCutoutToolMode.ADJUST_EYES,
    val brushRadiusNorm: Float = 0.032f
)
