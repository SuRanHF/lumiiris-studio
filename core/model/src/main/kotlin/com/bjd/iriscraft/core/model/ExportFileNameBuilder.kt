package com.bjd.iriscraft.core.model

import kotlinx.serialization.Serializable
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.round

@Serializable
data class ExportNamingConfig(
    val template: String = ExportFileNameBuilder.DEFAULT_TEMPLATE,
    val customBaseName: String = "",
    val exportTag: String = ""
)

/**
 * 1:1 port of PC LumiIris v1.3.6 ExportFileNameBuilder.
 * Builds deterministic, filesystem-safe export filenames from group names, eye diameters,
 * craft/preset tags, eye base size, color mode, DPI, and date.
 * Example: group "星海" + 13mm + tag "水贴" -> "星海-13-水贴".
 */
object ExportFileNameBuilder {
    const val DEFAULT_TEMPLATE = "{group}-{size}-{tag}"

    private val tokenRegex = Regex("""\{([^{}]+)\}""")
    private val multiDashRegex = Regex("""-{2,}""")
    private val multiUnderscoreRegex = Regex("""_{2,}""")
    private val multiSpaceRegex = Regex("""\s{2,}""")
    private val reservedNames = setOf(
        "CON", "PRN", "AUX", "NUL",
        "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
        "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9"
    )

    fun buildBaseName(
        naming: ExportNamingConfig?,
        assets: List<EyeAsset>,
        config: LayoutConfig,
        projectName: String = "",
        activePresetName: String? = null,
        pageIndexZeroBased: Int? = null,
        totalPages: Int = 1,
        isShowcase: Boolean = false,
        nowEpochMs: Long = System.currentTimeMillis()
    ): String {
        val eff = naming ?: ExportNamingConfig()
        val template = eff.template.trim().ifEmpty { DEFAULT_TEMPLATE }
        val activeAssets = assets.filter { it.enabled }.ifEmpty { assets }

        val groupToken = resolveGroupToken(eff.customBaseName, activeAssets, projectName)
        val sizeToken = resolveSizeToken(activeAssets)
        val baseToken = resolveEyeBaseToken(activeAssets, config.eyeBase)
        val tagToken = eff.exportTag.trim()
        val presetToken = activePresetName?.trim().orEmpty()
        val colorToken = if (config.colorMode == OutputColorMode.CMYK) "CMYK" else "RGB"
        val dpiToken = "${config.dpi.coerceAtLeast(72)}dpi"
        val dateToken = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(nowEpochMs))

        val replaced = tokenRegex.replace(template) { m ->
            when (m.groupValues[1].trim().lowercase(Locale.ROOT)) {
                "group", "组名", "name" -> groupToken
                "size", "尺寸", "mm" -> sizeToken
                "tag", "标签", "后缀", "工艺" -> tagToken
                "preset", "预设", "预设名" -> presetToken
                "base", "眼底" -> baseToken
                "color", "色彩" -> colorToken
                "dpi" -> dpiToken
                "date", "日期" -> dateToken
                else -> m.value
            }
        }

        var cleaned = cleanupSeparators(replaced)
        if (isShowcase) {
            cleaned = if (cleaned.isEmpty()) "LumiIris-色卡" else "$cleaned-色卡"
        }
        if (!isShowcase && totalPages > 1 && pageIndexZeroBased != null && pageIndexZeroBased >= 0) {
            cleaned = if (cleaned.isEmpty()) "LumiIris-P${pageIndexZeroBased + 1}" else "$cleaned-P${pageIndexZeroBased + 1}"
        }
        return sanitizeFileName(cleaned, fallback = if (isShowcase) "LumiIris-色卡" else "LumiIris")
    }

    fun sanitizeFileName(raw: String?, fallback: String = "LumiIris"): String {
        if (raw.isNullOrBlank()) return fallback
        val sb = StringBuilder(raw.length)
        for (ch in raw.trim()) {
            val isBad = ch.code < 32 || ch in "\\/:*?\"<>|"
            sb.append(if (isBad) '-' else ch)
        }
        var cleaned = cleanupSeparators(sb.toString()).trim('.', ' ', '-', '_')
        if (cleaned.length > 100) {
            cleaned = cleaned.substring(0, 100).trim('.', ' ', '-', '_')
        }
        if (cleaned.isBlank()) return fallback
        if (cleaned.uppercase(Locale.ROOT) in reservedNames) {
            cleaned = "${cleaned}_file"
        }
        return cleaned
    }

    private fun resolveGroupToken(customBaseName: String?, activeAssets: List<EyeAsset>, projectName: String): String {
        if (!customBaseName.isNullOrBlank()) return customBaseName.trim()
        val distinctGroups = LinkedHashSet<String>()
        for (a in activeAssets) {
            val g = a.effectiveImportGroupName.trim()
            if (g.isNotEmpty()) distinctGroups.add(g)
        }
        val list = distinctGroups.toMutableList()
        if (list.size > 1) list.removeAll { it == "默认素材组" }
        return when (list.size) {
            1 -> {
                val only = list[0]
                if (only == "默认素材组" && projectName.isNotBlank() && !projectName.startsWith("新建排版工程")) {
                    projectName.trim()
                } else only
            }
            2 -> "${list[0]}+${list[1]}"
            in 3..Int.MAX_VALUE -> "${list[0]}+${list[1]}等${list.size}组"
            else -> projectName.trim().ifEmpty { "LumiIris" }
        }
    }

    private fun resolveSizeToken(activeAssets: List<EyeAsset>): String {
        if (activeAssets.isEmpty()) return ""
        val sizes = activeAssets
            .map { round(it.nominalDiameterMm * 10f) / 10f }
            .distinct()
            .sorted()
            .map(::formatCleanMm)
        return when {
            sizes.isEmpty() -> ""
            sizes.size <= 4 -> sizes.joinToString("+")
            else -> "${sizes.first()}-${sizes.last()}混"
        }
    }

    private fun resolveEyeBaseToken(activeAssets: List<EyeAsset>, globalBase: EyeBaseConfig): String {
        val activeBases = activeAssets
            .filter { it.isEyeBaseActive(globalBase) }
            .map { round(it.effectiveEyeBaseDiameterMm(globalBase) * 10f) / 10f }
            .distinct()
            .sorted()
            .map { "底${formatCleanMm(it)}" }
        return when {
            activeBases.isEmpty() -> ""
            activeBases.size <= 2 -> activeBases.joinToString("+")
            else -> "${activeBases.first()}等底"
        }
    }

    private fun formatCleanMm(v: Float): String {
        val r = round(v)
        return if (abs(v - r) < 0.05f) r.toInt().toString() else "%.1f".format(Locale.US, v)
    }

    private fun cleanupSeparators(input: String): String {
        var s = input.trim()
        s = multiSpaceRegex.replace(s, " ")
        s = s.replace(" - ", "-").replace("- ", "-").replace(" -", "-")
        s = multiDashRegex.replace(s, "-")
        s = multiUnderscoreRegex.replace(s, "_")
        return s.trim('-', '_', ' ', '.')
    }
}
