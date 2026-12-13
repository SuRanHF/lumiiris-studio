package com.bjd.iriscraft.core.layout

import com.bjd.iriscraft.core.model.EyeAsset
import com.bjd.iriscraft.core.model.LayoutPage
import com.bjd.iriscraft.core.model.LayoutPlan
import com.bjd.iriscraft.core.model.PlacedEyeItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CanvasSlotReorderEngineTest {

    private fun pairItems(
        pairId: String,
        assetId: String,
        pageIndex: Int,
        anchorX: Float,
        anchorY: Float
    ): List<PlacedEyeItem> = listOf(
        PlacedEyeItem(
            instanceId = "${pairId}_L",
            assetId = assetId,
            pairGroupId = pairId,
            isRightEyeInPair = false,
            pageIndex = pageIndex,
            centerXMm = anchorX - 7.5f,
            centerYMm = anchorY,
            printedWidthMm = 14f,
            printedHeightMm = 14f,
            targetWidthMm = 14f,
            targetHeightMm = 14f
        ),
        PlacedEyeItem(
            instanceId = "${pairId}_R",
            assetId = assetId,
            pairGroupId = pairId,
            isRightEyeInPair = true,
            pageIndex = pageIndex,
            centerXMm = anchorX + 7.5f,
            centerYMm = anchorY,
            printedWidthMm = 14f,
            printedHeightMm = 14f,
            targetWidthMm = 14f,
            targetHeightMm = 14f
        )
    )

    private fun asset(id: String) = EyeAsset(
        id = id,
        name = "款$id",
        code = "#$id",
        localBitmapPath = "/tmp/$id.png",
        targetWidthMm = 14f,
        targetHeightMm = 14f
    )

    @Test
    fun `single slot swap exchanges only two pairs while all other pairs remain at exact coordinates`() {
        val page0 = LayoutPage(
            pageIndex = 0,
            widthMm = 210f,
            heightMm = 297f,
            items = pairItems("p1", "A", 0, 30f, 30f) +
                pairItems("p2", "B", 0, 70f, 30f) +
                pairItems("p3", "C", 0, 110f, 30f) +
                pairItems("p4", "D", 0, 150f, 30f)
        )
        val plan = LayoutPlan(pages = listOf(page0))
        val assets = listOf(asset("A"), asset("B"), asset("C"), asset("D"))

        val res = CanvasSlotReorderEngine.applyReorder(
            plan = plan,
            assets = assets,
            sourceUnitKey = "pair:p1",
            targetUnitKey = "pair:p3",
            actionMode = CanvasDragActionMode.SWAP,
            scopeMode = CanvasDragScopeMode.SINGLE_SLOT
        )
        assertTrue(res.changed)

        val units = CanvasSlotReorderEngine.extractPageUnits(res.plan.pages[0])
        assertEquals(listOf("C", "B", "A", "D"), units.map { it.assetId })
        // Fixed grid anchors must remain exact
        assertEquals(listOf(30f, 70f, 110f, 150f), units.map { it.anchorXMm })
        // Unrelated pairs B and D didn't change instanceId or coordinates
        assertEquals("pair:p2", units[1].unitKey)
        assertEquals("pair:p4", units[3].unitKey)
    }

    @Test
    fun `single slot insert shifts only slots between source and target and supports cross-page insert`() {
        val page0 = LayoutPage(
            pageIndex = 0,
            widthMm = 210f,
            heightMm = 297f,
            items = pairItems("p1", "A", 0, 30f, 30f) +
                pairItems("p2", "B", 0, 70f, 30f) +
                pairItems("p3", "C", 0, 110f, 30f)
        )
        val page1 = LayoutPage(
            pageIndex = 1,
            widthMm = 210f,
            heightMm = 297f,
            items = pairItems("p4", "D", 1, 30f, 30f) +
                pairItems("p5", "E", 1, 70f, 30f)
        )
        val plan = LayoutPlan(pages = listOf(page0, page1))
        val assets = listOf(asset("A"), asset("B"), asset("C"), asset("D"), asset("E"))

        // Cross-page insert: move A from page 0 slot 0 onto D at page 1 slot 0
        val res = CanvasSlotReorderEngine.applyReorder(
            plan = plan,
            assets = assets,
            sourceUnitKey = "pair:p1",
            targetUnitKey = "pair:p4",
            actionMode = CanvasDragActionMode.INSERT,
            scopeMode = CanvasDragScopeMode.SINGLE_SLOT
        )
        assertTrue(res.changed)

        val p0Units = CanvasSlotReorderEngine.extractPageUnits(res.plan.pages[0])
        val p1Units = CanvasSlotReorderEngine.extractPageUnits(res.plan.pages[1])
        assertEquals(listOf("B", "C", "D"), p0Units.map { it.assetId })
        assertEquals(listOf("A", "E"), p1Units.map { it.assetId })
        assertEquals(1, p1Units[0].items.first().pageIndex)
        assertEquals(30f, p1Units[0].anchorXMm, 0.01f)
    }

    @Test
    fun `whole style insert and swap move all copies of style on fixed grid without altering total count`() {
        val page0 = LayoutPage(
            pageIndex = 0,
            widthMm = 210f,
            heightMm = 297f,
            items = pairItems("p1", "A", 0, 30f, 30f) +
                pairItems("p2", "A", 0, 70f, 30f) +
                pairItems("p3", "B", 0, 110f, 30f) +
                pairItems("p4", "C", 0, 150f, 30f) +
                pairItems("p5", "C", 0, 190f, 30f)
        )
        val plan = LayoutPlan(pages = listOf(page0))
        val assets = listOf(asset("A"), asset("B"), asset("C"))

        // Equal-count WHOLE_STYLE SWAP (2x A <-> 2x C): B stays completely untouched in slot 2!
        val swapped = CanvasSlotReorderEngine.applyReorder(
            plan = plan,
            assets = assets,
            sourceUnitKey = "pair:p1",
            targetUnitKey = "pair:p4",
            actionMode = CanvasDragActionMode.SWAP,
            scopeMode = CanvasDragScopeMode.WHOLE_STYLE
        )
        assertTrue(swapped.changed)
        assertEquals(
            listOf("C", "C", "B", "A", "A"),
            CanvasSlotReorderEngine.extractPageUnits(swapped.plan.pages[0]).map { it.assetId }
        )

        // WHOLE_STYLE INSERT: move 2x A onto first slot of 2x C -> NEVER splits C! Lands after last C: [B, C, C, A, A]
        val insertedPastC = CanvasSlotReorderEngine.applyReorder(
            plan = plan,
            assets = assets,
            sourceUnitKey = "pair:p1",
            targetUnitKey = "pair:p4",
            actionMode = CanvasDragActionMode.INSERT,
            scopeMode = CanvasDragScopeMode.WHOLE_STYLE
        )
        assertTrue(insertedPastC.changed)
        assertEquals(
            listOf("B", "C", "C", "A", "A"),
            CanvasSlotReorderEngine.extractPageUnits(insertedPastC.plan.pages[0]).map { it.assetId }
        )

        // Dragging backward: move 2x C onto second slot of 2x A -> NEVER splits A! Lands before first A: [C, C, A, A, B]
        val insertedBack = CanvasSlotReorderEngine.applyReorder(
            plan = plan,
            assets = assets,
            sourceUnitKey = "pair:p5",
            targetUnitKey = "pair:p2",
            actionMode = CanvasDragActionMode.INSERT,
            scopeMode = CanvasDragScopeMode.WHOLE_STYLE
        )
        assertTrue(insertedBack.changed)
        assertEquals(
            listOf("C", "C", "A", "A", "B"),
            CanvasSlotReorderEngine.extractPageUnits(insertedBack.plan.pages[0]).map { it.assetId }
        )
        assertEquals(5, CanvasSlotReorderEngine.extractPageUnits(insertedBack.plan.pages[0]).size)
    }

    @Test
    fun `live single-page insert preview shifts intermediate slots and returns all vacated drop slots`() {
        val page0 = LayoutPage(
            pageIndex = 0,
            widthMm = 210f,
            heightMm = 297f,
            items = pairItems("p1", "A", 0, 30f, 30f) +
                pairItems("p2", "B", 0, 70f, 30f) +
                pairItems("p3", "C", 0, 110f, 30f)
        )
        val units = CanvasSlotReorderEngine.extractPageUnits(page0)
        val preview = CanvasSlotReorderEngine.buildSinglePagePreview(
            pageUnits = units,
            sourceUnitKey = "pair:p1",
            sourceAssetId = "A",
            targetUnitKey = "pair:p3",
            actionMode = CanvasDragActionMode.INSERT,
            scopeMode = CanvasDragScopeMode.SINGLE_SLOT
        )
        assertEquals(listOf("pair:p3"), preview.dropSlots.map { it.unitKey })
        assertEquals(1, preview.liftedCount)
        // B shifted to slot 0 (30mm), C shifted to slot 1 (70mm), A is lifted (hidden from sheet)
        val bItems = preview.items.filter { it.assetId == "B" }
        val cItems = preview.items.filter { it.assetId == "C" }
        assertEquals(2, bItems.size)
        assertEquals(2, cItems.size)
        assertEquals(30f, (bItems[0].centerXMm + bItems[1].centerXMm) * 0.5f, 0.01f)
        assertEquals(70f, (cItems[0].centerXMm + cItems[1].centerXMm) * 0.5f, 0.01f)

        // Multi-copy WHOLE_STYLE preview returns ALL vacated drop slots cleanly
        val multiPage = LayoutPage(
            pageIndex = 0,
            widthMm = 210f,
            heightMm = 297f,
            items = pairItems("p1", "A", 0, 30f, 30f) +
                pairItems("p2", "A", 0, 70f, 30f) +
                pairItems("p3", "B", 0, 110f, 30f) +
                pairItems("p4", "B", 0, 150f, 30f)
        )
        val multiUnits = CanvasSlotReorderEngine.extractPageUnits(multiPage)
        val wholePreview = CanvasSlotReorderEngine.buildSinglePagePreview(
            pageUnits = multiUnits,
            sourceUnitKey = "pair:p1",
            sourceAssetId = "A",
            targetUnitKey = "pair:p3",
            actionMode = CanvasDragActionMode.INSERT,
            scopeMode = CanvasDragScopeMode.WHOLE_STYLE
        )
        assertEquals(2, wholePreview.liftedCount)
        assertEquals(listOf("pair:p3", "pair:p4"), wholePreview.dropSlots.map { it.unitKey })
    }
}
