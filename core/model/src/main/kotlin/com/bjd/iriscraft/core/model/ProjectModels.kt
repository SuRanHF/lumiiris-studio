package com.bjd.iriscraft.core.model

import kotlinx.serialization.Serializable

/**
 * Runtime switchable modern UI design systems.
 * Default is [CUPERTINO] per project requirement.
 */
@Serializable
enum class UiDesignStyle(
    val displayName: String,
    val subtitle: String
) {
    CUPERTINO("Cupertino 极简果味", "居中苹果顶栏、分组平白列表与贴底磨砂 TabBar（默认）"),
    MIUIX("Miuix 澎湃风格", "大字澎湃标题、连续超椭圆白卡与强回弹悬浮胶囊"),
    LIQUID_GLASS("Liquid Glass 液态玻璃", "可拖拽弹性液滴玻璃底栏、色散折射与悬浮玻璃顶栏"),
    MATERIAL_EXPRESSIVE("Material 3 Expressive", "壁纸莫奈动态取色、28dp 有机大圆角与药丸工具栏")
}

@Serializable
enum class ThemeColorMode(val displayName: String) {
    SYSTEM("跟随系统"),
    LIGHT("明亮工作室"),
    PRO_DARK("暗房专业模式")
}

@Serializable
data class AppPreferencesModel(
    val uiStyle: UiDesignStyle = UiDesignStyle.CUPERTINO,
    val colorMode: ThemeColorMode = ThemeColorMode.SYSTEM,
    val serverBaseUrl: String = "https://github.com/SuRanHF/lumiiris-releases",
    val autoCheckUpdateOnLaunch: Boolean = true,
    val enableBackgroundNoticeSync: Boolean = true,
    val lastSeenNoticeVersion: Int = 0,
    val dismissedNoticeIds: Set<String> = emptySet()
)

@Serializable
data class LayoutPresetTemplate(
    val id: String,
    val name: String,
    val description: String = "",
    val createdAtEpochMs: Long,
    val config: LayoutConfig
)

@Serializable
data class IrisProject(
    val id: String,
    val name: String,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
    val config: LayoutConfig = LayoutConfig(),
    val assets: List<EyeAsset> = emptyList(),
    val plan: LayoutPlan = LayoutPlan()
)
