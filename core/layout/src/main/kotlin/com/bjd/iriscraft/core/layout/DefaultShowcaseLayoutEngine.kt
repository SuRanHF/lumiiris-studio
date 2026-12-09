package com.bjd.iriscraft.core.layout

import com.bjd.iriscraft.core.model.EyeAsset
import com.bjd.iriscraft.core.model.LayoutConfig
import com.bjd.iriscraft.core.model.ShowcaseCardItem
import com.bjd.iriscraft.core.model.ShowcasePlan
import com.bjd.iriscraft.core.model.ShowcaseTemplateStyle
import kotlin.math.ceil
import kotlin.math.roundToInt

class DefaultShowcaseLayoutEngine : ShowcaseLayoutEngine {

    override fun generateShowcase(assets: List<EyeAsset>, config: LayoutConfig): ShowcasePlan {
        val activeAssets = assets.filter { it.enabled }
        val sc = config.showcaseConfig
        val exportW = sc.exportWidthPx.coerceIn(1200, 6000)

        if (activeAssets.isEmpty()) {
            return ShowcasePlan(
                widthPx = exportW,
                heightPx = (exportW * 1.2f).roundToInt(),
                columns = sc.columns.coerceAtLeast(1),
                rows = 1,
                cards = emptyList()
            )
        }

        val cols = when (sc.templateStyle) {
            ShowcaseTemplateStyle.GRID_CARD -> sc.columns.coerceIn(1, 6)
            ShowcaseTemplateStyle.COLOR_CHART -> sc.columns.coerceIn(2, 5)
            ShowcaseTemplateStyle.DETAIL_LONG -> 1
        }

        val rows = ceil(activeAssets.size.toDouble() / cols).toInt().coerceAtLeast(1)
        val eb = config.eyeBase
        val cards = activeAssets.mapIndexed { index, asset ->
            val dimMm = asset.nominalDiameterMm
            val dimStr = if (kotlin.math.abs(dimMm - dimMm.roundToInt()) < 0.05f) {
                "${dimMm.roundToInt()}mm"
            } else {
                "${"%.1f".format(dimMm)}mm"
            }
            val fullSizeLabel = if (asset.isEyeBaseActive(eb)) {
                val baseMm = asset.effectiveEyeBaseDiameterMm(eb)
                val baseStr = if (kotlin.math.abs(baseMm - baseMm.roundToInt()) < 0.05f) {
                    "${baseMm.roundToInt()}mm"
                } else {
                    "${"%.1f".format(baseMm)}mm"
                }
                if (kotlin.math.abs(baseMm - dimMm) >= 0.05f) "$dimStr / 底$baseStr" else dimStr
            } else dimStr
            ShowcaseCardItem(
                assetId = asset.id,
                name = asset.name,
                code = asset.code.ifBlank { "#${index + 1}" },
                sizeLabel = fullSizeLabel,
                col = index % cols,
                row = index / cols
            )
        }

        val headerPx = (exportW * 0.14f).roundToInt()
        val footerPx = (exportW * 0.08f).roundToInt()
        val paddingPx = (exportW * 0.04f).roundToInt()
        val gapPx = (exportW * 0.025f).roundToInt()
        val cardW = ((exportW - paddingPx * 2 - gapPx * (cols - 1)) / cols.toFloat()).coerceAtLeast(120f)
        val cardH = when (sc.templateStyle) {
            ShowcaseTemplateStyle.DETAIL_LONG -> cardW * 0.56f
            ShowcaseTemplateStyle.COLOR_CHART -> cardW * 1.26f
            ShowcaseTemplateStyle.GRID_CARD -> cardW * 1.18f
        }
        val totalH = (headerPx + footerPx + paddingPx * 2 + rows * cardH + (rows - 1) * gapPx).roundToInt()

        return ShowcasePlan(
            widthPx = exportW,
            heightPx = totalH.coerceAtLeast(600),
            columns = cols,
            rows = rows,
            cards = cards
        )
    }
}
