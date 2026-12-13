package com.bjd.iriscraft.core.layout

import com.bjd.iriscraft.core.model.EyeAsset
import com.bjd.iriscraft.core.model.FillStrategy
import com.bjd.iriscraft.core.model.LayoutConfig
import com.bjd.iriscraft.core.model.MultiColorOrderMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AssetReorderPlannerTest {

    private fun asset(
        id: String,
        name: String = id,
        groupId: String = "g1",
        groupName: String = "第1组",
        colorFamilyId: String? = null
    ) = EyeAsset(
        id = id,
        name = name,
        code = "#$id",
        localBitmapPath = "/tmp/$id.png",
        targetWidthMm = 14f,
        targetHeightMm = 14f,
        importGroupId = groupId,
        importGroupName = groupName,
        colorFamilyId = colorFamilyId,
        colorFamilyName = colorFamilyId?.let { "色系$it" }
    )

    @Test
    fun `same group swap and insert before or after reorder accurately`() {
        val list = listOf(asset("a"), asset("b"), asset("c"), asset("d"))

        val swapped = AssetReorderPlanner.reorder(list, "a", "c", CanvasReorderDropAction.SWAP)
        assertTrue(swapped.changed)
        assertFalse(swapped.movedWholeGroup)
        assertEquals(listOf("c", "b", "a", "d"), swapped.assets.map { it.id })

        val before = AssetReorderPlanner.reorder(list, "d", "b", CanvasReorderDropAction.INSERT_BEFORE)
        assertTrue(before.changed)
        assertEquals(listOf("a", "d", "b", "c"), before.assets.map { it.id })

        val after = AssetReorderPlanner.reorder(list, "a", "c", CanvasReorderDropAction.INSERT_AFTER)
        assertTrue(after.changed)
        assertEquals(listOf("b", "c", "a", "d"), after.assets.map { it.id })

        // No-op when inserting immediately before the next neighbor where it already sits
        val noOp = AssetReorderPlanner.reorder(list, "a", "b", CanvasReorderDropAction.INSERT_BEFORE)
        assertFalse(noOp.changed)
    }

    @Test
    fun `cross group drag swaps or inserts entire group band and updates engine layout order`() {
        val list = listOf(
            asset("g1_a", "蓝A", groupId = "g1", groupName = "蓝色组"),
            asset("g1_b", "蓝B", groupId = "g1", groupName = "蓝色组"),
            asset("g2_a", "粉A", groupId = "g2", groupName = "粉色组"),
            asset("g3_a", "紫A", groupId = "g3", groupName = "紫色组"),
            asset("g3_b", "紫B", groupId = "g3", groupName = "紫色组")
        )

        val swappedGroups = AssetReorderPlanner.reorder(list, "g1_b", "g3_a", CanvasReorderDropAction.SWAP)
        assertTrue(swappedGroups.changed)
        assertTrue(swappedGroups.movedWholeGroup)
        assertEquals(
            listOf("g3_a", "g3_b", "g2_a", "g1_a", "g1_b"),
            swappedGroups.assets.map { it.id }
        )

        val insertedGroup = AssetReorderPlanner.reorder(list, "g3_a", "g2_a", CanvasReorderDropAction.INSERT_BEFORE)
        assertTrue(insertedGroup.changed)
        assertEquals(
            listOf("g1_a", "g1_b", "g3_a", "g3_b", "g2_a"),
            insertedGroup.assets.map { it.id }
        )

        // Verify DefaultPrintLayoutEngine puts g3 above g1 after swapping
        val engine = DefaultPrintLayoutEngine()
        val cfg = LayoutConfig(
            fillStrategy = FillStrategy.AUTO_FILL_SINGLE,
            multiColorOrderMode = MultiColorOrderMode.GROUPED_BLOCKS
        )
        val plan = engine.generatePlan(swappedGroups.assets, cfg, swappedGroups.assets.first().id)
        val items = plan.pages.first().items
        val minYG3 = items.filter { it.assetId.startsWith("g3_") }.minOf { it.centerYMm }
        val minYG1 = items.filter { it.assetId.startsWith("g1_") }.minOf { it.centerYMm }
        assertTrue("Expected g3 band ($minYG3) above g1 band ($minYG1)", minYG3 < minYG1)
    }

    @Test
    fun `same group reorder clears color family lock only when color family would override manual order`() {
        val list = listOf(
            asset("blue1", "蓝1", colorFamilyId = "cf_blue"),
            asset("blue2", "蓝2", colorFamilyId = "cf_blue"),
            asset("pink1", "粉1", colorFamilyId = "cf_pink")
        )

        // Swapping inside the same color family keeps color family intact
        val withinFamily = AssetReorderPlanner.reorder(list, "blue1", "blue2", CanvasReorderDropAction.SWAP)
        assertTrue(withinFamily.changed)
        assertFalse(withinFamily.clearedColorFamilyLock)
        assertEquals("cf_blue", withinFamily.assets[0].colorFamilyId)

        // Inserting pink1 between blue1 and blue2 conflicts with color-family grouping -> auto-releases lock
        val splitFamily = AssetReorderPlanner.reorder(list, "pink1", "blue2", CanvasReorderDropAction.INSERT_BEFORE)
        assertTrue(splitFamily.changed)
        assertTrue(splitFamily.clearedColorFamilyLock)
        assertEquals(listOf("blue1", "pink1", "blue2"), splitFamily.assets.map { it.id })
        assertTrue(splitFamily.assets.all { it.colorFamilyId == null })
        assertNull(splitFamily.assets[0].colorFamilyName)
    }

    @Test
    fun `explicit 1-2-3-4 to 3-2-1-4 group order and asset order apply cleanly`() {
        val list = listOf(
            asset("a1", groupId = "g1", groupName = "组1"),
            asset("a2", groupId = "g1", groupName = "组1"),
            asset("b1", groupId = "g2", groupName = "组2"),
            asset("c1", groupId = "g3", groupName = "组3"),
            asset("d1", groupId = "g4", groupName = "组4")
        )
        val reorderedGroups = AssetReorderPlanner.applyGroupKeyOrder(
            list,
            listOf("imp:g3", "imp:g2", "imp:g1", "imp:g4")
        )
        assertEquals(listOf("c1", "b1", "a1", "a2", "d1"), reorderedGroups.map { it.id })

        val reorderedItems = AssetReorderPlanner.applyAssetIdOrder(
            list,
            listOf("d1", "b1", "c1", "a2", "a1")
        )
        assertEquals(listOf("d1", "b1", "c1", "a2", "a1"), reorderedItems.map { it.id })
    }
}
