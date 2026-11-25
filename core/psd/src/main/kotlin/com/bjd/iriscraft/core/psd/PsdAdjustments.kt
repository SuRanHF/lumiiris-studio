package com.bjd.iriscraft.core.psd

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * User / Vector mask bounding and rendering parameters extracted from Layer Mask record.
 */
data class PsdLayerMaskMeta(
    val top: Int,
    val left: Int,
    val bottom: Int,
    val right: Int,
    val defaultColor: Int, // 0 or 255 outside bounds
    val relativeToLayer: Boolean,
    val disabled: Boolean,
    val inverted: Boolean,
    val hasParams: Boolean = false,
    val density: Int = 255, // 0..255
    val featherPx: Double = 0.0,
    val realTop: Int? = null,
    val realLeft: Int? = null,
    val realBottom: Int? = null,
    val realRight: Int? = null,
    val realDefaultColor: Int? = null,
    val realFlags: Int? = null
)

data class GradientColorStop(
    val location: Float, // 0f..1f
    val midpoint: Float, // 0.05f..0.95f
    val colorSrgb: Int   // 0x00RRGGBB
)

data class GradientOpacityStop(
    val location: Float, // 0f..1f
    val midpoint: Float, // 0.05f..0.95f
    val opacity: Float   // 0f..1f
)

data class PsdGradientSpec(
    val name: String = "Gradient",
    val style: String = "Lnr ", // Lnr , Rdl , Angl, Rflc, Dmnd
    val angleDeg: Double = 90.0,
    val scalePct: Double = 100.0,
    val reverse: Boolean = false,
    val alignWithLayer: Boolean = true,
    val offsetXPct: Double = 0.0,
    val offsetYPct: Double = 0.0,
    val colorStops: List<GradientColorStop>,
    val transparencyStops: List<GradientOpacityStop>
) {
    /** Evaluates ARGB 32-bit pixel at normalized gradient parameter [rawT] in [0, 1]. */
    fun evaluate(rawT: Float): Int {
        var t = rawT.coerceIn(0f, 1f)
        if (reverse) t = 1f - t

        val rgb = evaluateColor(t)
        val alpha = (evaluateOpacity(t) * 255f).roundToInt().coerceIn(0, 255)
        return (alpha shl 24) or (rgb and 0x00FFFFFF)
    }

    private fun evaluateColor(t: Float): Int {
        if (colorStops.isEmpty()) return 0x000000
        if (colorStops.size == 1 || t <= colorStops.first().location) return colorStops.first().colorSrgb
        if (t >= colorStops.last().location) return colorStops.last().colorSrgb

        for (i in 0 until colorStops.lastIndex) {
            val a = colorStops[i]
            val b = colorStops[i + 1]
            if (t <= b.location) {
                val span = (b.location - a.location).coerceAtLeast(1e-6f)
                val local = ((t - a.location) / span).coerceIn(0f, 1f)
                val eased = applyMidpoint(local, a.midpoint)
                val ar = (a.colorSrgb ushr 16) and 0xFF
                val ag = (a.colorSrgb ushr 8) and 0xFF
                val ab = a.colorSrgb and 0xFF
                val br = (b.colorSrgb ushr 16) and 0xFF
                val bg = (b.colorSrgb ushr 8) and 0xFF
                val bb = b.colorSrgb and 0xFF
                val r = (ar + (br - ar) * eased).roundToInt().coerceIn(0, 255)
                val g = (ag + (bg - ag) * eased).roundToInt().coerceIn(0, 255)
                val bl = (ab + (bb - ab) * eased).roundToInt().coerceIn(0, 255)
                return (r shl 16) or (g shl 8) or bl
            }
        }
        return colorStops.last().colorSrgb
    }

    private fun evaluateOpacity(t: Float): Float {
        if (transparencyStops.isEmpty()) return 1f
        if (transparencyStops.size == 1 || t <= transparencyStops.first().location) {
            return transparencyStops.first().opacity
        }
        if (t >= transparencyStops.last().location) {
            return transparencyStops.last().opacity
        }
        for (i in 0 until transparencyStops.lastIndex) {
            val a = transparencyStops[i]
            val b = transparencyStops[i + 1]
            if (t <= b.location) {
                val span = (b.location - a.location).coerceAtLeast(1e-6f)
                val local = ((t - a.location) / span).coerceIn(0f, 1f)
                val eased = applyMidpoint(local, a.midpoint)
                return (a.opacity + (b.opacity - a.opacity) * eased).coerceIn(0f, 1f)
            }
        }
        return transparencyStops.last().opacity
    }

    private fun applyMidpoint(t: Float, midpoint: Float): Float {
        val m = midpoint.coerceIn(0.05f, 0.95f)
        return if (t <= m) {
            0.5f * (t / m)
        } else {
            0.5f + 0.5f * ((t - m) / (1f - m))
        }
    }

    /** Computes gradient parameter t at canvas coordinate (px, py) within box (left, top, width, height). */
    fun computeParameterAt(
        px: Float,
        py: Float,
        boxLeft: Float,
        boxTop: Float,
        boxWidth: Float,
        boxHeight: Float
    ): Float {
        val w = boxWidth.coerceAtLeast(1f)
        val h = boxHeight.coerceAtLeast(1f)
        val cx = boxLeft + w * 0.5f + (offsetXPct / 100.0).toFloat() * w
        val cy = boxTop + h * 0.5f + (offsetYPct / 100.0).toFloat() * h
        val scale = (scalePct / 100.0).toFloat().coerceAtLeast(0.05f)

        val rad = (-angleDeg * PI / 180.0).toFloat()
        val dx = cos(rad)
        val dy = sin(rad)
        val rx = px - cx
        val ry = py - cy

        return when (style) {
            "Rdl " -> {
                val radius = max(w, h) * 0.5f * scale
                (hypot(rx, ry) / radius).coerceIn(0f, 1f)
            }
            "Angl" -> {
                val a = atan2(ry, rx) - rad
                val norm = ((a / (2f * PI.toFloat())) % 1f + 1f) % 1f
                norm
            }
            "Rflc" -> {
                val halfExtent = (abs(dx) * w + abs(dy) * h) * 0.5f * scale
                val proj = abs(rx * dx + ry * dy)
                (proj / halfExtent.coerceAtLeast(1f)).coerceIn(0f, 1f)
            }
            "Dmnd" -> {
                val radius = max(w, h) * 0.5f * scale
                val ux = abs(rx * dx + ry * dy)
                val uy = abs(-rx * dy + ry * dx)
                ((ux + uy) / radius).coerceIn(0f, 1f)
            }
            else -> { // Lnr
                val halfExtent = (abs(dx) * w + abs(dy) * h) * 0.5f * scale
                val proj = rx * dx + ry * dy
                (0.5f + proj / (2f * halfExtent.coerceAtLeast(1f))).coerceIn(0f, 1f)
            }
        }
    }
}

data class SolidOverlayEffect(
    val blendKey: String,
    val opacity: Float,
    val colorSrgb: Int
)

data class GradientOverlayEffect(
    val blendKey: String,
    val opacity: Float,
    val gradient: PsdGradientSpec
)

data class ShadowGlowEffect(
    val blendKey: String,
    val opacity: Float,
    val colorSrgb: Int,
    val angleDeg: Double,
    val useGlobalAngle: Boolean,
    val distancePx: Float,
    val chokeOrSpreadPct: Float,
    val sizePx: Float,
    val layerKnocksOut: Boolean = true,
    val innerGlowFromCenter: Boolean = false
)

data class StrokeEffect(
    val blendKey: String,
    val opacity: Float,
    val colorSrgb: Int,
    val gradient: PsdGradientSpec? = null,
    val sizePx: Float,
    val position: String = "OutF" // InsF, CtrF, OutF
)

data class PsdLayerEffects(
    val masterEnabled: Boolean = true,
    val scale: Float = 1f,
    val globalAngleDeg: Double = 120.0,
    val solidFill: SolidOverlayEffect? = null,
    val gradientFill: GradientOverlayEffect? = null,
    val dropShadow: ShadowGlowEffect? = null,
    val innerShadow: ShadowGlowEffect? = null,
    val outerGlow: ShadowGlowEffect? = null,
    val innerGlow: ShadowGlowEffect? = null,
    val stroke: StrokeEffect? = null
)

data class LevelsChannelRecord(
    val inFloor: Int,
    val inCeil: Int,
    val outFloor: Int,
    val outCeil: Int,
    val gammaTimes100: Int
) {
    fun buildLut(): IntArray {
        val lut = IntArray(256)
        val inSpan = (inCeil - inFloor).coerceAtLeast(1).toFloat()
        val outSpan = (outCeil - outFloor).toFloat()
        val gamma = (gammaTimes100 / 100f).coerceIn(0.1f, 9.99f)
        val invGamma = 1f / gamma
        for (i in 0..255) {
            val norm = ((i - inFloor) / inSpan).coerceIn(0f, 1f)
            val corrected = if (gammaTimes100 == 100) norm else norm.pow(invGamma)
            lut[i] = (outFloor + corrected * outSpan).roundToInt().coerceIn(0, 255)
        }
        return lut
    }
}

data class HslTriplet(
    val hue: Int,        // -180..180 (or 0..360 for colorize)
    val saturation: Int, // -100..100 (or 0..100 for colorize)
    val lightness: Int   // -100..100
)

data class HslRange(
    val falloffLeft: Int,
    val coreLeft: Int,
    val coreRight: Int,
    val falloffRight: Int,
    val adjustment: HslTriplet
)

data class SelectiveColorPlate(
    val cyanDelta: Int,    // -100..100
    val magentaDelta: Int, // -100..100
    val yellowDelta: Int,  // -100..100
    val blackDelta: Int    // -100..100
)

sealed class PsdAdjustmentSpec {
    data class SolidColorFill(val colorSrgb: Int) : PsdAdjustmentSpec()
    data class GradientFill(val gradient: PsdGradientSpec) : PsdAdjustmentSpec()
    object Invert : PsdAdjustmentSpec()
    data class Posterize(val levels: Int) : PsdAdjustmentSpec()
    data class Threshold(val level: Int) : PsdAdjustmentSpec()

    data class BrightnessContrast(
        val brightness: Int,
        val contrast: Int,
        val useLegacy: Boolean,
        val meanValue: Int = 128
    ) : PsdAdjustmentSpec() {
        val lut: IntArray = buildLut()

        private fun buildLut(): IntArray {
            val out = IntArray(256)
            if (useLegacy) {
                val c = contrast.coerceIn(-100, 100)
                val slope = if (c >= 0) {
                    255.0 / max(1.0, 255.0 - c * 2.55)
                } else {
                    (255.0 + c * 2.55) / 255.0
                }
                val bShift = brightness * 1.275 // legacy -100..100 or -150..150 approx
                for (i in 0..255) {
                    val v = (i - meanValue) * slope + meanValue + bShift
                    out[i] = v.roundToInt().coerceIn(0, 255)
                }
            } else {
                // Modern Photoshop CS3+ Brightness/Contrast (smooth highlights/shadows roll-off)
                val bNorm = (brightness.coerceIn(-150, 150) / 150.0) * 0.45
                val cNorm = contrast.coerceIn(-50, 100) / 100.0
                for (i in 0..255) {
                    var x = i / 255.0
                    // Smooth brightness bend centered at 0.5
                    if (bNorm >= 0.0) {
                        x += bNorm * (1.0 - x) * (x + 0.35).coerceAtMost(1.0)
                    } else {
                        x += bNorm * x * ((1.0 - x) + 0.35).coerceAtMost(1.0)
                    }
                    x = x.coerceIn(0.0, 1.0)
                    // Smooth S-curve contrast around 0.5
                    if (cNorm >= 0.0) {
                        val p = x.coerceIn(0.0, 1.0)
                        val sCurve = p * p * (3.0 - 2.0 * p)
                        x = p + (sCurve - p) * (cNorm * 0.92)
                    } else {
                        x = 0.5 + (x - 0.5) * (1.0 + cNorm * 0.5)
                    }
                    out[i] = (x * 255.0).roundToInt().coerceIn(0, 255)
                }
            }
            return out
        }
    }

    data class Levels(val records: List<LevelsChannelRecord>) : PsdAdjustmentSpec() {
        val masterLut: IntArray = records.getOrNull(0)?.buildLut() ?: IntArray(256) { it }
        val ch1Lut: IntArray = records.getOrNull(1)?.buildLut() ?: IntArray(256) { it }
        val ch2Lut: IntArray = records.getOrNull(2)?.buildLut() ?: IntArray(256) { it }
        val ch3Lut: IntArray = records.getOrNull(3)?.buildLut() ?: IntArray(256) { it }
    }

    data class Curves(val channelLuts: Map<Int, IntArray>) : PsdAdjustmentSpec() {
        val masterLut: IntArray = channelLuts[0] ?: IntArray(256) { it }
        val ch1Lut: IntArray = channelLuts[1] ?: IntArray(256) { it }
        val ch2Lut: IntArray = channelLuts[2] ?: IntArray(256) { it }
        val ch3Lut: IntArray = channelLuts[3] ?: IntArray(256) { it }
    }

    data class HueSaturation(
        val isColorize: Boolean,
        val colorizeHue: Int,
        val colorizeSat: Int,
        val colorizeLight: Int,
        val master: HslTriplet,
        val ranges: List<HslRange>
    ) : PsdAdjustmentSpec()

    data class ColorBalance(
        val shadows: IntArray,    // [CR, MG, YB] -100..100
        val midtones: IntArray,
        val highlights: IntArray,
        val preserveLuminosity: Boolean
    ) : PsdAdjustmentSpec()

    data class SelectiveColor(
        val isAbsolute: Boolean,
        val plates: List<SelectiveColorPlate> // 9 plates: Reds, Yellows, Greens, Cyans, Blues, Magentas, Whites, Neutrals, Blacks
    ) : PsdAdjustmentSpec()

    data class Vibrance(val vibrance: Int, val saturation: Int) : PsdAdjustmentSpec()

    data class Exposure(
        val exposure: Float,
        val offset: Float,
        val gamma: Float
    ) : PsdAdjustmentSpec() {
        val lut: IntArray = buildLut()

        private fun buildLut(): IntArray {
            val out = IntArray(256)
            val expMult = 2.0.pow(exposure.toDouble())
            val invGamma = 1.0 / gamma.coerceIn(0.01f, 9.99f).toDouble()
            for (i in 0..255) {
                val lin = PsdColorConverter.srgbByteToLinear(i).toDouble()
                var adjusted = lin * expMult + offset.toDouble()
                if (adjusted < 0.0) adjusted = 0.0
                if (invGamma != 1.0 && adjusted > 0.0) {
                    adjusted = adjusted.pow(invGamma)
                }
                out[i] = PsdColorConverter.linearToSrgbByte(adjusted.toFloat())
            }
            return out
        }
    }

    data class PhotoFilter(
        val colorSrgb: Int,
        val density: Float, // 0f..1f
        val preserveLuminosity: Boolean
    ) : PsdAdjustmentSpec()

    data class BlackAndWhite(
        val reds: Int,
        val yellows: Int,
        val greens: Int,
        val cyans: Int,
        val blues: Int,
        val magentas: Int,
        val useTint: Boolean,
        val tintColorSrgb: Int
    ) : PsdAdjustmentSpec()

    data class GradientMap(
        val gradient: PsdGradientSpec,
        val reverse: Boolean
    ) : PsdAdjustmentSpec()
}

data class PsdLayerExtras(
    val clipping: Boolean = false,
    val fillOpacity: Float = 1f,
    val blendClippedAsGroup: Boolean = true,
    val blendInteriorEffects: Boolean = false,
    val sectionDividerBlendKey: String? = null,
    val maskMeta: PsdLayerMaskMeta? = null,
    val adjustment: PsdAdjustmentSpec? = null,
    val effects: PsdLayerEffects? = null
)

internal object PsdAdjustmentParser {

    fun parseGradientFromDescriptor(
        gradObj: PsdDescriptorValue.ObjectValue?,
        parentObj: PsdDescriptorValue.ObjectValue?,
        colorConverter: PsdColorConverter?
    ): PsdGradientSpec? {
        if (gradObj == null) return null
        val name = gradObj.getString("Nm  ") ?: "Gradient"
        val rawColorStops = gradObj.getList("Clrs").orEmpty()
        val colorStops = rawColorStops.mapNotNull { item ->
            val obj = item as? PsdDescriptorValue.ObjectValue ?: return@mapNotNull null
            val loc = ((obj.getInt("Lctn") ?: 0) / 4096f).coerceIn(0f, 1f)
            val mid = ((obj.getInt("Mdpn") ?: 50) / 100f).coerceIn(0.05f, 0.95f)
            val type = obj.getEnum("Type")?.value
            val srgb = when (type) {
                "BckC" -> 0xFFFFFF
                "FrgC" -> 0x000000
                else -> PsdDescriptorParser.resolveColorToSrgbInt(obj.getObject("Clr "), colorConverter) ?: 0x000000
            }
            GradientColorStop(loc, mid, srgb)
        }.sortedBy { it.location }

        val rawAlphaStops = gradObj.getList("Trns").orEmpty()
        val alphaStops = rawAlphaStops.mapNotNull { item ->
            val obj = item as? PsdDescriptorValue.ObjectValue ?: return@mapNotNull null
            val loc = ((obj.getInt("Lctn") ?: 0) / 4096f).coerceIn(0f, 1f)
            val mid = ((obj.getInt("Mdpn") ?: 50) / 100f).coerceIn(0.05f, 0.95f)
            val op = ((obj.getDouble("Opct") ?: 100.0) / 100.0).toFloat().coerceIn(0f, 1f)
            GradientOpacityStop(loc, mid, op)
        }.sortedBy { it.location }

        val style = parentObj?.getEnum("Type")?.value ?: "Lnr "
        val angle = parentObj?.getDouble("Angl") ?: 90.0
        val scale = parentObj?.getDouble("Scl ") ?: 100.0
        val reverse = parentObj?.getBoolean("Rvrs") ?: false
        val align = parentObj?.getBoolean("Algn") ?: true
        val offset = parentObj?.getObject("Ofst")
        val offX = offset?.getDouble("Hrzn") ?: 0.0
        val offY = offset?.getDouble("Vrtc") ?: 0.0

        return PsdGradientSpec(
            name = name,
            style = style,
            angleDeg = angle,
            scalePct = scale,
            reverse = reverse,
            alignWithLayer = align,
            offsetXPct = offX,
            offsetYPct = offY,
            colorStops = colorStops.ifEmpty {
                listOf(GradientColorStop(0f, 0.5f, 0x000000), GradientColorStop(1f, 0.5f, 0xFFFFFF))
            },
            transparencyStops = alphaStops.ifEmpty {
                listOf(GradientOpacityStop(0f, 0.5f, 1f), GradientOpacityStop(1f, 0.5f, 1f))
            }
        )
    }

    fun parseLayerEffects(
        key: String,
        bytes: ByteArray,
        colorConverter: PsdColorConverter?
    ): PsdLayerEffects? {
        if (bytes.size < 16) return null
        // lfx2 & lmfx: 4B version (0), 4B descriptor version (16), then Descriptor
        val descOffset = if (bytes.size >= 8) {
            val v0 = ByteBuffer.wrap(bytes, 0, 4).order(ByteOrder.BIG_ENDIAN).int
            val v1 = ByteBuffer.wrap(bytes, 4, 4).order(ByteOrder.BIG_ENDIAN).int
            if (v0 in 0..4 && v1 in 1..64) 8 else 4
        } else 4
        val root = PsdDescriptorParser.parseDescriptor(bytes, descOffset) ?: return null
        val masterEnabled = root.getBoolean("masterFXSwitch") ?: true
        val scale = ((root.getDouble("Scl ") ?: 100.0) / 100.0).toFloat().coerceIn(0.05f, 10f)
        val globalAngle = root.getDouble("gagl") ?: 120.0

        fun isFxEnabled(fx: PsdDescriptorValue.ObjectValue?): Boolean {
            if (fx == null) return false
            val present = fx.getBoolean("present") ?: true
            val enabled = fx.getBoolean("enab") ?: true
            return present && enabled
        }

        fun extractBlend(fx: PsdDescriptorValue.ObjectValue): String {
            val md = fx.getEnum("Md  ")?.value ?: "norm"
            return normalizeDescriptorBlendEnum(md)
        }

        val soFiObj = root.getObject("SoFi")
        val solidFill = if (isFxEnabled(soFiObj)) {
            val clr = PsdDescriptorParser.resolveColorToSrgbInt(soFiObj!!.getObject("Clr "), colorConverter) ?: 0x000000
            val op = ((soFiObj.getDouble("Opct") ?: 100.0) / 100.0).toFloat().coerceIn(0f, 1f)
            SolidOverlayEffect(extractBlend(soFiObj), op, clr)
        } else null

        val grFlObj = root.getObject("GrFl")
        val gradFill = if (isFxEnabled(grFlObj)) {
            val grad = parseGradientFromDescriptor(grFlObj!!.getObject("Grad"), grFlObj, colorConverter)
            if (grad != null) {
                val op = ((grFlObj.getDouble("Opct") ?: 100.0) / 100.0).toFloat().coerceIn(0f, 1f)
                GradientOverlayEffect(extractBlend(grFlObj), op, grad)
            } else null
        } else null

        fun parseShadow(obj: PsdDescriptorValue.ObjectValue?, defaultBlend: String, defaultColor: Int): ShadowGlowEffect? {
            if (!isFxEnabled(obj)) return null
            val clr = PsdDescriptorParser.resolveColorToSrgbInt(obj!!.getObject("Clr "), colorConverter) ?: defaultColor
            val op = ((obj.getDouble("Opct") ?: 75.0) / 100.0).toFloat().coerceIn(0f, 1f)
            val useGlobal = obj.getBoolean("uglg") ?: true
            val angle = if (useGlobal) globalAngle else (obj.getDouble("lagl") ?: globalAngle)
            val dist = (obj.getDouble("Dstn") ?: 0.0).toFloat().coerceAtLeast(0f) * scale
            val spread = (obj.getDouble("Ckmt") ?: 0.0).toFloat().coerceIn(0f, 100f)
            val size = (obj.getDouble("blur") ?: 5.0).toFloat().coerceAtLeast(0f) * scale
            val knocksOut = obj.getBoolean("layerConceals") ?: true
            val fromCenter = obj.getEnum("glwS")?.value == "SrcC"
            val blend = obj.getEnum("Md  ")?.value?.let { normalizeDescriptorBlendEnum(it) } ?: defaultBlend
            return ShadowGlowEffect(blend, op, clr, angle, useGlobal, dist, spread, size, knocksOut, fromCenter)
        }

        val dropShadow = parseShadow(root.getObject("DrSh"), "mul ", 0x000000)
        val innerShadow = parseShadow(root.getObject("IrSh"), "mul ", 0x000000)
        val outerGlow = parseShadow(root.getObject("OrGl"), "scrn", 0xFFFFBE)
        val innerGlow = parseShadow(root.getObject("IrGl"), "scrn", 0xFFFFBE)

        val frFxObj = root.getObject("FrFX")
        val stroke = if (isFxEnabled(frFxObj)) {
            val op = ((frFxObj!!.getDouble("Opct") ?: 100.0) / 100.0).toFloat().coerceIn(0f, 1f)
            val sz = ((frFxObj.getDouble("Sz  ") ?: 1.0).toFloat() * scale).coerceAtLeast(0f)
            val pos = frFxObj.getEnum("Styl")?.value ?: "OutF"
            val clr = PsdDescriptorParser.resolveColorToSrgbInt(frFxObj.getObject("Clr "), colorConverter) ?: 0x000000
            val grad = parseGradientFromDescriptor(frFxObj.getObject("Grad"), frFxObj, colorConverter)
            StrokeEffect(extractBlend(frFxObj), op, clr, grad, sz, pos)
        } else null

        if (solidFill == null && gradFill == null && dropShadow == null &&
            innerShadow == null && outerGlow == null && innerGlow == null && stroke == null
        ) {
            return null
        }

        return PsdLayerEffects(
            masterEnabled = masterEnabled,
            scale = scale,
            globalAngleDeg = globalAngle,
            solidFill = solidFill,
            gradientFill = gradFill,
            dropShadow = dropShadow,
            innerShadow = innerShadow,
            outerGlow = outerGlow,
            innerGlow = innerGlow,
            stroke = stroke
        )
    }

    fun normalizeDescriptorBlendEnum(enumVal: String): String = when (enumVal) {
        "Nrml" -> "norm"
        "Dslv" -> "diss"
        "Drkn" -> "dark"
        "Mltp" -> "mul "
        "CBrn" -> "idiv"
        "linearBurn" -> "lbrn"
        "darkerColor" -> "dkCl"
        "Lghn" -> "lite"
        "Scrn" -> "scrn"
        "CDdg" -> "div "
        "linearDodge" -> "lddg"
        "lighterColor" -> "lgCl"
        "Ovrl" -> "over"
        "SftL" -> "sLit"
        "HrdL" -> "hLit"
        "vividLight" -> "vLit"
        "linearLight" -> "lLit"
        "pinLight" -> "pLit"
        "hardMix" -> "hMix"
        "Dfrn" -> "diff"
        "Xcls" -> "smud"
        "blendSubtraction" -> "fsub"
        "blendDivide" -> "fdiv"
        "H   " -> "hue "
        "Strt" -> "sat "
        "Clr " -> "colr"
        "Lmns" -> "lum "
        else -> enumVal.take(4).padEnd(4, ' ')
    }

    fun parseAdjustmentBlock(
        key: String,
        bytes: ByteArray,
        colorConverter: PsdColorConverter?
    ): PsdAdjustmentSpec? = when (key) {
        "SoCo" -> {
            val desc = PsdDescriptorParser.parseVersionedDescriptor(bytes) ?: return null
            val clr = PsdDescriptorParser.resolveColorToSrgbInt(desc.getObject("Clr "), colorConverter) ?: 0x000000
            PsdAdjustmentSpec.SolidColorFill(clr)
        }
        "GdFl" -> {
            val desc = PsdDescriptorParser.parseVersionedDescriptor(bytes) ?: return null
            val grad = parseGradientFromDescriptor(desc.getObject("Grad"), desc, colorConverter) ?: return null
            PsdAdjustmentSpec.GradientFill(grad)
        }
        "nvrt" -> PsdAdjustmentSpec.Invert
        "post" -> {
            val levels = if (bytes.size >= 2) readInt16(bytes, 0).coerceIn(2, 255) else 4
            PsdAdjustmentSpec.Posterize(levels)
        }
        "thrs" -> {
            val level = if (bytes.size >= 2) readInt16(bytes, 0).coerceIn(0, 255) else 128
            PsdAdjustmentSpec.Threshold(level)
        }
        "brit" -> {
            if (bytes.size < 4) return null
            val brightness = readInt16(bytes, 0)
            val contrast = readInt16(bytes, 2)
            val mean = if (bytes.size >= 6) readInt16(bytes, 4) else 128
            PsdAdjustmentSpec.BrightnessContrast(brightness, contrast, useLegacy = true, meanValue = mean)
        }
        "CgEd" -> {
            val desc = PsdDescriptorParser.parseVersionedDescriptor(bytes) ?: return null
            val b = desc.getInt("Brgh") ?: 0
            val c = desc.getInt("Cntr") ?: 0
            val legacy = desc.getBoolean("useLegacy") ?: false
            PsdAdjustmentSpec.BrightnessContrast(b, c, useLegacy = legacy)
        }
        "levl" -> parseLevels(bytes)
        "curv" -> parseCurves(bytes)
        "hue2" -> parseHue2(bytes)
        "hue " -> parseHueLegacy(bytes)
        "blnc" -> parseColorBalance(bytes)
        "selc" -> parseSelectiveColor(bytes)
        "vibA" -> {
            val desc = PsdDescriptorParser.parseVersionedDescriptor(bytes) ?: return null
            val vib = desc.getInt("vibrance") ?: 0
            val sat = desc.getInt("Strt") ?: 0
            PsdAdjustmentSpec.Vibrance(vib, sat)
        }
        "expA" -> {
            if (bytes.size >= 14) {
                val bb = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
                bb.short // version
                val exp = bb.float
                val off = bb.float
                val gam = bb.float
                PsdAdjustmentSpec.Exposure(exp, off, gam)
            } else null
        }
        "phfl" -> parsePhotoFilter(bytes, colorConverter)
        "blwh" -> {
            val desc = PsdDescriptorParser.parseVersionedDescriptor(bytes) ?: return null
            val useTint = desc.getBoolean("useTint") ?: false
            val tint = PsdDescriptorParser.resolveColorToSrgbInt(desc.getObject("tintColor"), colorConverter) ?: 0xE1D2B8
            PsdAdjustmentSpec.BlackAndWhite(
                reds = desc.getInt("Rd  ") ?: 40,
                yellows = desc.getInt("Yllw") ?: 60,
                greens = desc.getInt("Grn ") ?: 40,
                cyans = desc.getInt("Cyn ") ?: 60,
                blues = desc.getInt("Bl  ") ?: 20,
                magentas = desc.getInt("Mgnt") ?: 80,
                useTint = useTint,
                tintColorSrgb = tint
            )
        }
        "grdm" -> parseGradientMap(bytes, colorConverter)
        else -> null
    }

    private fun parseLevels(bytes: ByteArray): PsdAdjustmentSpec.Levels? {
        if (bytes.size < 2 + 5 * 10) return null
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        val version = bb.short.toInt() and 0xFFFF
        if (version < 1) return null
        val records = ArrayList<LevelsChannelRecord>(5)
        for (i in 0 until 5) {
            if (bb.remaining() < 10) break
            val inFloor = bb.short.toInt() and 0xFFFF
            val inCeil = bb.short.toInt() and 0xFFFF
            val outFloor = bb.short.toInt() and 0xFFFF
            val outCeil = bb.short.toInt() and 0xFFFF
            val gamma = (bb.short.toInt() and 0xFFFF).coerceIn(10, 999)
            records += LevelsChannelRecord(inFloor, inCeil, outFloor, outCeil, gamma)
        }
        return if (records.isNotEmpty()) PsdAdjustmentSpec.Levels(records) else null
    }

    private fun parseCurves(bytes: ByteArray): PsdAdjustmentSpec.Curves? {
        if (bytes.size < 7) return null
        val isMap = (bytes[0].toInt() and 0xFF) != 0
        val version = readUInt16(bytes, 1)
        val countOrMask = ByteBuffer.wrap(bytes, 3, 4).order(ByteOrder.BIG_ENDIAN).int
        var pos = 7
        val luts = LinkedHashMap<Int, IntArray>()

        if (version == 4) {
            val count = countOrMask.coerceIn(0, 32)
            for (i in 0 until count) {
                if (pos + 2 > bytes.size) break
                val chIndex = readUInt16(bytes, pos)
                pos += 2
                if (isMap) {
                    if (pos + 256 > bytes.size) break
                    val lut = IntArray(256) { bytes[pos + it].toInt() and 0xFF }
                    luts[chIndex] = lut
                    pos += 256
                } else {
                    if (pos + 2 > bytes.size) break
                    val ptCount = readUInt16(bytes, pos).coerceIn(0, 64)
                    pos += 2
                    val pts = ArrayList<Pair<Int, Int>>(ptCount)
                    for (p in 0 until ptCount) {
                        if (pos + 4 > bytes.size) break
                        val outV = readUInt16(bytes, pos).coerceIn(0, 255)
                        val inV = readUInt16(bytes, pos + 2).coerceIn(0, 255)
                        pos += 4
                        pts += inV to outV
                    }
                    luts[chIndex] = buildCurveSplineLut(pts)
                }
            }
        } else {
            // Version 1 uses bitmask in countOrMask
            for (chIndex in 0 until 32) {
                if ((countOrMask and (1 shl chIndex)) == 0) continue
                if (isMap) {
                    if (pos + 256 > bytes.size) break
                    luts[chIndex] = IntArray(256) { bytes[pos + it].toInt() and 0xFF }
                    pos += 256
                } else {
                    if (pos + 2 > bytes.size) break
                    val ptCount = readUInt16(bytes, pos).coerceIn(0, 64)
                    pos += 2
                    val pts = ArrayList<Pair<Int, Int>>(ptCount)
                    for (p in 0 until ptCount) {
                        if (pos + 4 > bytes.size) break
                        val outV = readUInt16(bytes, pos).coerceIn(0, 255)
                        val inV = readUInt16(bytes, pos + 2).coerceIn(0, 255)
                        pos += 4
                        pts += inV to outV
                    }
                    luts[chIndex] = buildCurveSplineLut(pts)
                }
            }
            // Check optional trailing 'Crv ' extra block (stores version 4 curves cleanly)
            if (pos + 10 <= bytes.size &&
                bytes[pos] == 'C'.code.toByte() &&
                bytes[pos + 1] == 'r'.code.toByte() &&
                bytes[pos + 2] == 'v'.code.toByte() &&
                bytes[pos + 3] == ' '.code.toByte()
            ) {
                pos += 4
                val extraVer = readUInt16(bytes, pos)
                pos += 2
                if (extraVer == 4 && pos + 4 <= bytes.size) {
                    val count = ByteBuffer.wrap(bytes, pos, 4).order(ByteOrder.BIG_ENDIAN).int.coerceIn(0, 32)
                    pos += 4
                    for (i in 0 until count) {
                        if (pos + 4 > bytes.size) break
                        val chIndex = readUInt16(bytes, pos)
                        val ptCount = readUInt16(bytes, pos + 2).coerceIn(0, 64)
                        pos += 4
                        val pts = ArrayList<Pair<Int, Int>>(ptCount)
                        for (p in 0 until ptCount) {
                            if (pos + 4 > bytes.size) break
                            val outV = readUInt16(bytes, pos).coerceIn(0, 255)
                            val inV = readUInt16(bytes, pos + 2).coerceIn(0, 255)
                            pos += 4
                            pts += inV to outV
                        }
                        if (pts.size >= 2) {
                            luts[chIndex] = buildCurveSplineLut(pts)
                        }
                    }
                }
            }
        }
        return if (luts.isNotEmpty()) PsdAdjustmentSpec.Curves(luts) else null
    }

    /**
     * Monotone cubic Hermite spline interpolation (Fritsch-Carlson), preventing overshoot
     * artifacts and matching Photoshop curve behavior tightly.
     */
    internal fun buildCurveSplineLut(rawPoints: List<Pair<Int, Int>>): IntArray {
        val sorted = rawPoints.sortedBy { it.first }
        val pts = ArrayList<Pair<Double, Double>>(sorted.size)
        for (p in sorted) {
            if (pts.isEmpty() || p.first.toDouble() > pts.last().first) {
                pts += p.first.toDouble() to p.second.toDouble()
            } else {
                pts[pts.lastIndex] = p.first.toDouble() to p.second.toDouble()
            }
        }
        if (pts.isEmpty()) return IntArray(256) { it }
        if (pts.size == 1) return IntArray(256) { pts[0].second.roundToInt().coerceIn(0, 255) }

        val n = pts.size
        val dx = DoubleArray(n - 1)
        val dy = DoubleArray(n - 1)
        val m = DoubleArray(n - 1)
        for (i in 0 until n - 1) {
            dx[i] = max(1e-6, pts[i + 1].first - pts[i].first)
            dy[i] = pts[i + 1].second - pts[i].second
            m[i] = dy[i] / dx[i]
        }

        val c1 = DoubleArray(n)
        c1[0] = m[0]
        c1[n - 1] = m[n - 2]
        for (i in 1 until n - 1) {
            if (m[i - 1] * m[i] <= 0.0) {
                c1[i] = 0.0
            } else {
                val w1 = 2.0 * dx[i] + dx[i - 1]
                val w2 = dx[i] + 2.0 * dx[i - 1]
                c1[i] = (w1 + w2) / (w1 / m[i - 1] + w2 / m[i])
            }
        }

        val lut = IntArray(256)
        var seg = 0
        for (xInt in 0..255) {
            val x = xInt.toDouble()
            val y = when {
                x <= pts[0].first -> pts[0].second
                x >= pts[n - 1].first -> pts[n - 1].second
                else -> {
                    while (seg < n - 2 && x > pts[seg + 1].first) seg++
                    val h = dx[seg]
                    val t = ((x - pts[seg].first) / h).coerceIn(0.0, 1.0)
                    val t2 = t * t
                    val t3 = t2 * t
                    val h00 = 2 * t3 - 3 * t2 + 1
                    val h10 = t3 - 2 * t2 + t
                    val h01 = -2 * t3 + 3 * t2
                    val h11 = t3 - t2
                    h00 * pts[seg].second + h10 * h * c1[seg] + h01 * pts[seg + 1].second + h11 * h * c1[seg + 1]
                }
            }
            lut[xInt] = y.roundToInt().coerceIn(0, 255)
        }
        return lut
    }

    private fun parseHue2(bytes: ByteArray): PsdAdjustmentSpec.HueSaturation? {
        if (bytes.size < 16) return null
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        val version = bb.short.toInt() and 0xFFFF
        if (version < 2) return null
        val colorize = (bb.get().toInt() and 0xFF) != 0
        bb.get() // pad
        val cH = bb.short.toInt()
        val cS = bb.short.toInt()
        val cL = bb.short.toInt()
        val mH = bb.short.toInt()
        val mS = bb.short.toInt()
        val mL = bb.short.toInt()

        val ranges = ArrayList<HslRange>(6)
        for (i in 0 until 6) {
            if (bb.remaining() < 14) break
            val r0 = bb.short.toInt()
            val r1 = bb.short.toInt()
            val r2 = bb.short.toInt()
            val r3 = bb.short.toInt()
            val h = bb.short.toInt()
            val s = bb.short.toInt()
            val l = bb.short.toInt()
            ranges += HslRange(r0, r1, r2, r3, HslTriplet(h, s, l))
        }
        return PsdAdjustmentSpec.HueSaturation(
            isColorize = colorize,
            colorizeHue = cH,
            colorizeSat = cS,
            colorizeLight = cL,
            master = HslTriplet(mH, mS, mL),
            ranges = ranges
        )
    }

    private fun parseHueLegacy(bytes: ByteArray): PsdAdjustmentSpec.HueSaturation? {
        if (bytes.size < 10) return null
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        val version = bb.short.toInt() and 0xFFFF
        if (version < 1) return null
        val colorize = (bb.get().toInt() and 0xFF) != 0
        bb.get()
        val cH = bb.short.toInt()
        val cS = bb.short.toInt()
        val cL = bb.short.toInt()
        val mH = if (bb.remaining() >= 2) bb.short.toInt() else 0
        val mS = if (bb.remaining() >= 2) bb.short.toInt() else 0
        val mL = if (bb.remaining() >= 2) bb.short.toInt() else 0
        val ranges = ArrayList<HslRange>(6)
        val centers = intArrayOf(0, 60, 120, 180, 240, 300)
        for (i in 0 until 6) {
            if (bb.remaining() < 6) break
            val h = bb.short.toInt()
            val s = bb.short.toInt()
            val l = bb.short.toInt()
            val c = centers[i]
            ranges += HslRange((c + 315) % 360, (c + 345) % 360, (c + 15) % 360, (c + 45) % 360, HslTriplet(h, s, l))
        }
        return PsdAdjustmentSpec.HueSaturation(colorize, cH, cS, cL, HslTriplet(mH, mS, mL), ranges)
    }

    private fun parseColorBalance(bytes: ByteArray): PsdAdjustmentSpec.ColorBalance? {
        if (bytes.size < 20) return null
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        val shadows = IntArray(3) { bb.short.toInt() }
        val midtones = IntArray(3) { bb.short.toInt() }
        val highlights = IntArray(3) { bb.short.toInt() }
        val preserveLum = bb.short.toInt() != 0
        return PsdAdjustmentSpec.ColorBalance(shadows, midtones, highlights, preserveLum)
    }

    private fun parseSelectiveColor(bytes: ByteArray): PsdAdjustmentSpec.SelectiveColor? {
        if (bytes.size < 4 + 80) return null
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        bb.short // version (1)
        val method = bb.short.toInt() // 0=Relative, 1=Absolute
        // Record 0 is reserved and ignored; records 1..9 are Reds..Blacks
        val plates = ArrayList<SelectiveColorPlate>(9)
        for (i in 0 until 10) {
            val c = bb.short.toInt()
            val m = bb.short.toInt()
            val y = bb.short.toInt()
            val k = bb.short.toInt()
            if (i >= 1) {
                plates += SelectiveColorPlate(c, m, y, k)
            }
        }
        return PsdAdjustmentSpec.SelectiveColor(isAbsolute = (method == 1), plates = plates)
    }

    private fun parsePhotoFilter(
        bytes: ByteArray,
        colorConverter: PsdColorConverter?
    ): PsdAdjustmentSpec.PhotoFilter? {
        if (bytes.size < 14) return null
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        val version = bb.short.toInt() and 0xFFFF
        val colorSrgb = if (version == 3 && bytes.size >= 19) {
            val l = bb.int / 100.0f
            val a = bb.int / 100.0f
            val b = bb.int / 100.0f
            PsdColorConverter.cieLabD50ToSrgbInt(l, a, b)
        } else if (version == 2 && bytes.size >= 17) {
            val cs = bb.short.toInt() and 0xFFFF
            val c0 = bb.short.toInt() and 0xFFFF
            val c1 = bb.short.toInt() and 0xFFFF
            val c2 = bb.short.toInt() and 0xFFFF
            val c3 = bb.short.toInt() and 0xFFFF
            when (cs) {
                7 -> { // Lab
                    val l = c0 / 100.0f
                    val a = (c1 - 12800) / 100.0f
                    val b = (c2 - 12800) / 100.0f
                    PsdColorConverter.cieLabD50ToSrgbInt(l, a, b)
                }
                2 -> { // CMYK
                    val c = c0 / 65535f
                    val m = c1 / 65535f
                    val y = c2 / 65535f
                    val k = c3 / 65535f
                    colorConverter?.convertInkFractionsToSrgbInt(c, m, y, k)
                        ?: PsdColorConverter.fallbackCoatedCmykInkToSrgbInt(c, m, y, k)
                }
                else -> { // RGB 0..65535
                    ((c0 ushr 8) shl 16) or ((c1 ushr 8) shl 8) or (c2 ushr 8)
                }
            }
        } else {
            return null
        }
        if (bb.remaining() < 5) return null
        val density = (bb.int / 100.0f).coerceIn(0f, 1f)
        val preserveLum = bb.get().toInt() != 0
        return PsdAdjustmentSpec.PhotoFilter(colorSrgb, density, preserveLum)
    }

    private fun parseGradientMap(
        bytes: ByteArray,
        colorConverter: PsdColorConverter?
    ): PsdAdjustmentSpec.GradientMap? {
        if (bytes.size < 16) return null
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        val version = bb.short.toInt() and 0xFFFF
        if (version != 1 && version != 3) return null
        val reversed = (bb.get().toInt() and 0xFF) != 0
        bb.get() // dithered
        // Name: Pascal-like 2B length or Unicode UTF-16BE string (`nameLenChars`)
        if (bb.remaining() < 4) return null
        val nameChars = bb.int.coerceIn(0, 1024)
        val nameBytes = nameChars * 2
        if (bb.remaining() < nameBytes + 2) return null
        bb.position(bb.position() + nameBytes)
        val stopCount = bb.short.toInt().coerceIn(0, 64)
        val colorStops = ArrayList<GradientColorStop>(stopCount)
        for (i in 0 until stopCount) {
            if (bb.remaining() < 20) break
            val loc = (bb.int / 4096f).coerceIn(0f, 1f)
            val mid = (bb.int / 100f).coerceIn(0.05f, 0.95f)
            val colorSpace = bb.short.toInt() and 0xFFFF
            val c0 = bb.short.toInt() and 0xFFFF
            val c1 = bb.short.toInt() and 0xFFFF
            val c2 = bb.short.toInt() and 0xFFFF
            val c3 = bb.short.toInt() and 0xFFFF
            val colorType = bb.short.toInt() and 0xFFFF
            val srgb = when {
                colorType == 1 -> 0x000000
                colorType == 2 -> 0xFFFFFF
                colorSpace == 2 -> colorConverter?.convertInkFractionsToSrgbInt(
                    c0 / 65535f, c1 / 65535f, c2 / 65535f, c3 / 65535f
                ) ?: PsdColorConverter.fallbackCoatedCmykInkToSrgbInt(
                    c0 / 65535f, c1 / 65535f, c2 / 65535f, c3 / 65535f
                )
                else -> (((c0 * 255 + 32768) / 65535).coerceIn(0, 255) shl 16) or
                    (((c1 * 255 + 32768) / 65535).coerceIn(0, 255) shl 8) or
                    ((c2 * 255 + 32768) / 65535).coerceIn(0, 255)
            }
            colorStops += GradientColorStop(loc, mid, srgb)
        }
        val tStops = ArrayList<GradientOpacityStop>()
        if (bb.remaining() >= 2) {
            val tCount = bb.short.toInt().coerceIn(0, 64)
            for (i in 0 until tCount) {
                if (bb.remaining() < 10) break
                val loc = (bb.int / 4096f).coerceIn(0f, 1f)
                val mid = (bb.int / 100f).coerceIn(0.05f, 0.95f)
                val op = ((bb.short.toInt() and 0xFFFF) / 255f).coerceIn(0f, 1f)
                tStops += GradientOpacityStop(loc, mid, op)
            }
        }
        val spec = PsdGradientSpec(
            colorStops = colorStops.sortedBy { it.location }.ifEmpty {
                listOf(GradientColorStop(0f, 0.5f, 0x000000), GradientColorStop(1f, 0.5f, 0xFFFFFF))
            },
            transparencyStops = tStops.sortedBy { it.location }.ifEmpty {
                listOf(GradientOpacityStop(0f, 0.5f, 1f), GradientOpacityStop(1f, 0.5f, 1f))
            }
        )
        return PsdAdjustmentSpec.GradientMap(spec, reversed)
    }

    private fun readInt16(bytes: ByteArray, offset: Int): Int {
        return (((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)).toShort().toInt()
    }

    private fun readUInt16(bytes: ByteArray, offset: Int): Int {
        return ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)
    }
}

internal object PsdAdjustmentEngine {

    /**
     * Applies [spec] to a non-premultiplied sRGB triplet (r, g, b in 0..255) and returns 0x00RRGGBB.
     */
    fun applyAdjustment(spec: PsdAdjustmentSpec, r: Int, g: Int, b: Int): Int = when (spec) {
        is PsdAdjustmentSpec.Invert -> ((255 - r) shl 16) or ((255 - g) shl 8) or (255 - b)
        is PsdAdjustmentSpec.Posterize -> {
            val n = spec.levels.coerceIn(2, 255)
            val nr = ((r * n / 256) * 255 / (n - 1)).coerceIn(0, 255)
            val ng = ((g * n / 256) * 255 / (n - 1)).coerceIn(0, 255)
            val nb = ((b * n / 256) * 255 / (n - 1)).coerceIn(0, 255)
            (nr shl 16) or (ng shl 8) or nb
        }
        is PsdAdjustmentSpec.Threshold -> {
            val luma = (r * 77 + g * 150 + b * 29) shr 8
            if (luma >= spec.level) 0xFFFFFF else 0x000000
        }
        is PsdAdjustmentSpec.BrightnessContrast -> {
            val lut = spec.lut
            (lut[r] shl 16) or (lut[g] shl 8) or lut[b]
        }
        is PsdAdjustmentSpec.Levels -> {
            val nr = spec.masterLut[spec.ch1Lut[r]]
            val ng = spec.masterLut[spec.ch2Lut[g]]
            val nb = spec.masterLut[spec.ch3Lut[b]]
            (nr shl 16) or (ng shl 8) or nb
        }
        is PsdAdjustmentSpec.Curves -> {
            val nr = spec.masterLut[spec.ch1Lut[r]]
            val ng = spec.masterLut[spec.ch2Lut[g]]
            val nb = spec.masterLut[spec.ch3Lut[b]]
            (nr shl 16) or (ng shl 8) or nb
        }
        is PsdAdjustmentSpec.Exposure -> {
            val lut = spec.lut
            (lut[r] shl 16) or (lut[g] shl 8) or lut[b]
        }
        is PsdAdjustmentSpec.HueSaturation -> applyHueSaturation(spec, r, g, b)
        is PsdAdjustmentSpec.ColorBalance -> applyColorBalance(spec, r, g, b)
        is PsdAdjustmentSpec.SelectiveColor -> applySelectiveColor(spec, r, g, b)
        is PsdAdjustmentSpec.Vibrance -> applyVibrance(spec, r, g, b)
        is PsdAdjustmentSpec.PhotoFilter -> applyPhotoFilter(spec, r, g, b)
        is PsdAdjustmentSpec.BlackAndWhite -> applyBlackAndWhite(spec, r, g, b)
        is PsdAdjustmentSpec.GradientMap -> {
            val lum = ((0.299f * r + 0.587f * g + 0.114f * b) / 255f).coerceIn(0f, 1f)
            val t = if (spec.reverse) 1f - lum else lum
            spec.gradient.evaluate(t) and 0x00FFFFFF
        }
        is PsdAdjustmentSpec.SolidColorFill -> spec.colorSrgb and 0x00FFFFFF
        is PsdAdjustmentSpec.GradientFill -> (r shl 16) or (g shl 8) or b
    }

    private fun applyHueSaturation(spec: PsdAdjustmentSpec.HueSaturation, r: Int, g: Int, b: Int): Int {
        var rf = r / 255f
        var gf = g / 255f
        var bf = b / 255f
        val (hDeg, s, l) = rgbToHsl(rf, gf, bf)

        if (spec.isColorize) {
            val targetH = ((spec.colorizeHue % 360) + 360) % 360
            val targetS = (spec.colorizeSat / 100f).coerceIn(0f, 1f)
            var outL = l
            val lShift = spec.colorizeLight / 100f
            outL = if (lShift >= 0f) outL + (1f - outL) * lShift else outL * (1f + lShift)
            return hslToSrgbInt(targetH.toFloat(), targetS, outL.coerceIn(0f, 1f))
        }

        var dH = spec.master.hue.toFloat()
        var dS = spec.master.saturation / 100f
        var dL = spec.master.lightness / 100f

        if (s > 1e-4f) {
            for (range in spec.ranges) {
                val adj = range.adjustment
                if (adj.hue == 0 && adj.saturation == 0 && adj.lightness == 0) continue
                val w = computeHueRangeWeight(hDeg, range.falloffLeft.toFloat(), range.coreLeft.toFloat(), range.coreRight.toFloat(), range.falloffRight.toFloat())
                if (w > 0f) {
                    dH += adj.hue * w
                    dS += (adj.saturation / 100f) * w
                    dL += (adj.lightness / 100f) * w
                }
            }
        }

        val outH = ((hDeg + dH) % 360f + 360f) % 360f
        val outS = if (dS >= 0f) {
            // Photoshop positive saturation scales toward 1 smoothly via s / (1 - dS) capped at 1, or blend
            if (dS >= 0.999f) if (s > 0f) 1f else 0f else (s / (1f - dS * 0.85f)).coerceIn(0f, 1f)
        } else {
            (s * (1f + dS)).coerceIn(0f, 1f)
        }
        var (nr, ng, nb) = hslToRgbFloat(outH, outS, l)
        val lClamped = dL.coerceIn(-1f, 1f)
        if (lClamped > 0f) {
            nr += (1f - nr) * lClamped
            ng += (1f - ng) * lClamped
            nb += (1f - nb) * lClamped
        } else if (lClamped < 0f) {
            val scale = 1f + lClamped
            nr *= scale
            ng *= scale
            nb *= scale
        }
        return ((nr * 255f).roundToInt().coerceIn(0, 255) shl 16) or
            ((ng * 255f).roundToInt().coerceIn(0, 255) shl 8) or
            (nb * 255f).roundToInt().coerceIn(0, 255)
    }

    private fun computeHueRangeWeight(h: Float, fLeft: Float, cLeft: Float, cRight: Float, fRight: Float): Float {
        // Handle circular 360-degree hue intervals
        fun inInterval(x: Float, a: Float, b: Float): Boolean {
            val span = ((b - a) % 360f + 360f) % 360f
            val dist = ((x - a) % 360f + 360f) % 360f
            return dist <= span
        }
        if (inInterval(h, cLeft, cRight)) return 1f
        if (inInterval(h, fLeft, cLeft)) {
            val span = ((cLeft - fLeft) % 360f + 360f) % 360f
            val dist = ((h - fLeft) % 360f + 360f) % 360f
            return if (span <= 1e-4f) 1f else (dist / span).coerceIn(0f, 1f)
        }
        if (inInterval(h, cRight, fRight)) {
            val span = ((fRight - cRight) % 360f + 360f) % 360f
            val dist = ((h - cRight) % 360f + 360f) % 360f
            return if (span <= 1e-4f) 1f else (1f - dist / span).coerceIn(0f, 1f)
        }
        return 0f
    }

    private fun applyColorBalance(spec: PsdAdjustmentSpec.ColorBalance, r: Int, g: Int, b: Int): Int {
        val rf = r / 255f
        val gf = g / 255f
        val bf = b / 255f
        val lum = (max(rf, max(gf, bf)) + min(rf, min(gf, bf))) * 0.5f

        val a = 0.25f
        val bW = 0.333f
        val scale = 0.7f
        val wShadows = ((lum - bW) / -a + 0.5f).coerceIn(0f, 1f) * scale
        val wMidtones = (((lum - bW) / a + 0.5f).coerceIn(0f, 1f) * ((lum + bW - 1f) / -a + 0.5f).coerceIn(0f, 1f)) * scale
        val wHighlights = ((lum + bW - 1f) / a + 0.5f).coerceIn(0f, 1f) * scale

        fun shift(v: Float, chIdx: Int): Float {
            val d = (spec.shadows[chIdx] * wShadows + spec.midtones[chIdx] * wMidtones + spec.highlights[chIdx] * wHighlights) / 100f
            return (v + d * 0.45f).coerceIn(0f, 1f)
        }

        var nr = shift(rf, 0)
        var ng = shift(gf, 1)
        var nb = shift(bf, 2)

        if (spec.preserveLuminosity) {
            val targetL = 0.299f * rf + 0.587f * gf + 0.114f * bf
            val (pr, pg, pb) = setLumClip(nr, ng, nb, targetL)
            nr = pr
            ng = pg
            nb = pb
        }
        return ((nr * 255f).roundToInt().coerceIn(0, 255) shl 16) or
            ((ng * 255f).roundToInt().coerceIn(0, 255) shl 8) or
            (nb * 255f).roundToInt().coerceIn(0, 255)
    }

    private fun applySelectiveColor(spec: PsdAdjustmentSpec.SelectiveColor, r: Int, g: Int, b: Int): Int {
        val rf = r / 255f
        val gf = g / 255f
        val bf = b / 255f
        val maxC = max(rf, max(gf, bf))
        val minC = min(rf, min(gf, bf))
        val midC = rf + gf + bf - maxC - minC

        // Weights for the 9 Selective Color plates: [R, Y, G, C, B, M, W, N, K]
        val w = FloatArray(9)
        val primary = maxC - midC
        val secondary = midC - minC

        if (primary > 0f) {
            when (maxC) {
                rf -> w[0] = primary // Reds
                gf -> w[2] = primary // Greens
                else -> w[4] = primary // Blues
            }
        }
        if (secondary > 0f) {
            when (minC) {
                bf -> w[1] = secondary // Yellows
                rf -> w[3] = secondary // Cyans
                else -> w[5] = secondary // Magentas
            }
        }
        w[6] = ((minC - 0.5f) * 2f).coerceIn(0f, 1f) // Whites
        w[8] = ((0.5f - maxC) * 2f).coerceIn(0f, 1f) // Blacks
        w[7] = (1f - abs(maxC - 0.5f) - abs(minC - 0.5f)).coerceIn(0f, 1f) // Neutrals

        var dR = 0f
        var dG = 0f
        var dB = 0f
        val cOld = 1f - rf
        val mOld = 1f - gf
        val yOld = 1f - bf
        val kOld = 1f - maxC

        val count = min(9, spec.plates.size)
        for (i in 0 until count) {
            val weight = w[i]
            if (weight <= 1e-5f) continue
            val p = spec.plates[i]
            if (p.cyanDelta == 0 && p.magentaDelta == 0 && p.yellowDelta == 0 && p.blackDelta == 0) continue

            val dc = p.cyanDelta / 100f
            val dm = p.magentaDelta / 100f
            val dy = p.yellowDelta / 100f
            val dk = p.blackDelta / 100f

            if (spec.isAbsolute) {
                dR -= (dc + dk * (1f - cOld)) * weight
                dG -= (dm + dk * (1f - mOld)) * weight
                dB -= (dy + dk * (1f - yOld)) * weight
            } else {
                val rc = if (dc >= 0f) dc * cOld else dc * cOld
                val rm = if (dm >= 0f) dm * mOld else dm * mOld
                val ry = if (dy >= 0f) dy * yOld else dy * yOld
                val rk = dk * kOld
                dR -= (rc + rk) * weight
                dG -= (rm + rk) * weight
                dB -= (ry + rk) * weight
            }
        }

        val nr = ((rf + dR).coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        val ng = ((gf + dG).coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        val nb = ((bf + dB).coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        return (nr shl 16) or (ng shl 8) or nb
    }

    private fun applyVibrance(spec: PsdAdjustmentSpec.Vibrance, r: Int, g: Int, b: Int): Int {
        var rf = r / 255f
        var gf = g / 255f
        var bf = b / 255f

        val maxC = max(rf, max(gf, bf))
        val minC = min(rf, min(gf, bf))

        if (spec.vibrance != 0) {
            val satSpan = maxC - minC
            val amt = (spec.vibrance / 100f) * (1f - satSpan)
            // Subtle skin-tone attenuation (r > g > b) matching Photoshop Vibrance
            val skinFactor = if (rf > gf && gf > bf) 0.65f else 1f
            val lum = 0.299f * rf + 0.587f * gf + 0.114f * bf
            val vGain = (1f + amt * skinFactor * 0.85f).coerceAtLeast(0f)
            rf = (lum + (rf - lum) * vGain).coerceIn(0f, 1f)
            gf = (lum + (gf - lum) * vGain).coerceIn(0f, 1f)
            bf = (lum + (bf - lum) * vGain).coerceIn(0f, 1f)
        }

        if (spec.saturation != 0) {
            val (h, s, l) = rgbToHsl(rf, gf, bf)
            val dS = spec.saturation / 100f
            val newS = if (dS >= 0f) (s / (1f - dS * 0.8f).coerceAtLeast(0.05f)).coerceIn(0f, 1f) else (s * (1f + dS)).coerceIn(0f, 1f)
            val (nr, ng, nb) = hslToRgbFloat(h, newS, l)
            rf = nr
            gf = ng
            bf = nb
        }

        return ((rf * 255f).roundToInt().coerceIn(0, 255) shl 16) or
            ((gf * 255f).roundToInt().coerceIn(0, 255) shl 8) or
            (bf * 255f).roundToInt().coerceIn(0, 255)
    }

    private fun applyPhotoFilter(spec: PsdAdjustmentSpec.PhotoFilter, r: Int, g: Int, b: Int): Int {
        val rf = r / 255f
        val gf = g / 255f
        val bf = b / 255f
        val fr = ((spec.colorSrgb ushr 16) and 0xFF) / 255f
        val fg = ((spec.colorSrgb ushr 8) and 0xFF) / 255f
        val fb = (spec.colorSrgb and 0xFF) / 255f
        val d = spec.density.coerceIn(0f, 1f)

        var nr = rf * (1f - d + d * fr)
        var ng = gf * (1f - d + d * fg)
        var nb = bf * (1f - d + d * fb)

        if (spec.preserveLuminosity) {
            val targetL = 0.299f * rf + 0.587f * gf + 0.114f * bf
            val (pr, pg, pb) = setLumClip(nr, ng, nb, targetL)
            nr = pr
            ng = pg
            nb = pb
        }
        return ((nr * 255f).roundToInt().coerceIn(0, 255) shl 16) or
            ((ng * 255f).roundToInt().coerceIn(0, 255) shl 8) or
            (nb * 255f).roundToInt().coerceIn(0, 255)
    }

    private fun applyBlackAndWhite(spec: PsdAdjustmentSpec.BlackAndWhite, r: Int, g: Int, b: Int): Int {
        val rf = r / 255f
        val gf = g / 255f
        val bf = b / 255f
        val maxC = max(rf, max(gf, bf))
        val minC = min(rf, min(gf, bf))
        val midC = rf + gf + bf - maxC - minC

        val wPrimary = when (maxC) {
            rf -> spec.reds / 100f
            gf -> spec.greens / 100f
            else -> spec.blues / 100f
        }
        val wSecondary = when (minC) {
            bf -> spec.yellows / 100f
            rf -> spec.cyans / 100f
            else -> spec.magentas / 100f
        }
        val gray = (minC + (midC - minC) * wSecondary + (maxC - midC) * wPrimary).coerceIn(0f, 1f)

        if (!spec.useTint) {
            val v = (gray * 255f).roundToInt().coerceIn(0, 255)
            return (v shl 16) or (v shl 8) or v
        }

        val tr = ((spec.tintColorSrgb ushr 16) and 0xFF) / 255f
        val tg = ((spec.tintColorSrgb ushr 8) and 0xFF) / 255f
        val tb = (spec.tintColorSrgb and 0xFF) / 255f
        val (pr, pg, pb) = setLumClip(tr, tg, tb, gray)
        return ((pr * 255f).roundToInt().coerceIn(0, 255) shl 16) or
            ((pg * 255f).roundToInt().coerceIn(0, 255) shl 8) or
            (pb * 255f).roundToInt().coerceIn(0, 255)
    }

    internal fun rgbToHsl(r: Float, g: Float, b: Float): Triple<Float, Float, Float> {
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val l = (maxC + minC) * 0.5f
        val d = maxC - minC
        if (d < 1e-6f) return Triple(0f, 0f, l)
        val s = if (l > 0.5f) d / (2f - maxC - minC) else d / (maxC + minC)
        var h = when (maxC) {
            r -> (g - b) / d + (if (g < b) 6f else 0f)
            g -> (b - r) / d + 2f
            else -> (r - g) / d + 4f
        }
        h *= 60f
        return Triple(h, s.coerceIn(0f, 1f), l.coerceIn(0f, 1f))
    }

    internal fun hslToRgbFloat(hDeg: Float, s: Float, l: Float): Triple<Float, Float, Float> {
        if (s <= 1e-5f) return Triple(l, l, l)
        val h = ((hDeg % 360f) + 360f) % 360f / 360f
        val q = if (l < 0.5f) l * (1f + s) else l + s - l * s
        val p = 2f * l - q
        fun hueToChannel(tRaw: Float): Float {
            var t = tRaw
            if (t < 0f) t += 1f
            if (t > 1f) t -= 1f
            return when {
                t < 1f / 6f -> p + (q - p) * 6f * t
                t < 0.5f -> q
                t < 2f / 3f -> p + (q - p) * (2f / 3f - t) * 6f
                else -> p
            }
        }
        return Triple(hueToChannel(h + 1f / 3f), hueToChannel(h), hueToChannel(h - 1f / 3f))
    }

    private fun hslToSrgbInt(hDeg: Float, s: Float, l: Float): Int {
        val (r, g, b) = hslToRgbFloat(hDeg, s, l)
        return ((r * 255f).roundToInt().coerceIn(0, 255) shl 16) or
            ((g * 255f).roundToInt().coerceIn(0, 255) shl 8) or
            (b * 255f).roundToInt().coerceIn(0, 255)
    }

    /** Adobe PDF/PSD SetLum + ClipColor (BT.601 luminosity coefficients 0.3, 0.59, 0.11). */
    internal fun setLumClip(r: Float, g: Float, b: Float, targetL: Float): Triple<Float, Float, Float> {
        val curL = 0.3f * r + 0.59f * g + 0.11f * b
        val d = targetL - curL
        var nr = r + d
        var ng = g + d
        var nb = b + d
        val l = 0.3f * nr + 0.59f * ng + 0.11f * nb
        val n = min(nr, min(ng, nb))
        val x = max(nr, max(ng, nb))
        if (n < 0f && (l - n) > 1e-6f) {
            nr = l + (nr - l) * l / (l - n)
            ng = l + (ng - l) * l / (l - n)
            nb = l + (nb - l) * l / (l - n)
        }
        if (x > 1f && (x - l) > 1e-6f) {
            nr = l + (nr - l) * (1f - l) / (x - l)
            ng = l + (ng - l) * (1f - l) / (x - l)
            nb = l + (nb - l) * (1f - l) / (x - l)
        }
        return Triple(nr.coerceIn(0f, 1f), ng.coerceIn(0f, 1f), nb.coerceIn(0f, 1f))
    }
}
