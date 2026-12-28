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
enum class WorkspaceLayoutScheme(
    val displayName: String,
    val shortName: String,
    val subtitle: String
) {
    CLASSIC("经典原版 (v2.1.0)", "经典", "双行完整眼珠卡片条 + 底部悬浮参数栏"),
    CANVAS_FIRST("方案A · 极简画布优先", "方案A", "极简单行顶栏 + 单层5键工具坞，最大化 A4 画布"),
    LIGHT_STUDIO("方案B · 轻量分舱工坊", "方案B", "单行圆形头像条 + 底部微控与实时快调浮层"),
    DARKROOM_PRO("方案C · 暗房精密仪", "方案C", "等宽毫米/DPI 状态标尺 + 底部零弹窗精密控制台")
}

@Serializable
enum class EmptyHomeStyle(
    val displayName: String,
    val shortName: String,
    val subtitle: String
) {
    WORKBENCH("起步工作台（方案 2）", "起步台", "快捷规格入口、眼珠库与最近草稿，导入后切入画布"),
    MINIMAL_CANVAS("极简三层画布（方案 4）", "极简画布", "合并顶栏与冗余条，纯净纸面 + 底部聚合胶囊")
}

@Serializable
data class CustomThemePalette(
    val id: String,
    val name: String,
    val accentHex: String,
    val stageLightHex: String? = null,
    val stageDarkHex: String? = null
) {
    companion object {
        val curatedPresets: List<CustomThemePalette> = listOf(
            CustomThemePalette("pal_iris_blue", "星海靛蓝", "#2563EB"),
            CustomThemePalette("pal_sakura", "樱雾粉莓", "#DB2777"),
            CustomThemePalette("pal_mint", "薄荷青瓷", "#0D9488"),
            CustomThemePalette("pal_violet", "紫罗兰晶", "#7C3AED"),
            CustomThemePalette("pal_amber", "琥珀暖金", "#D97706"),
            CustomThemePalette("pal_crimson", "酒红丝绒", "#BE123C")
        )
    }
}

@Serializable
data class AppPreferencesModel(
    val uiStyle: UiDesignStyle = UiDesignStyle.CUPERTINO,
    val colorMode: ThemeColorMode = ThemeColorMode.SYSTEM,
    val workspaceLayoutScheme: WorkspaceLayoutScheme = WorkspaceLayoutScheme.LIGHT_STUDIO,
    val emptyHomeStyle: EmptyHomeStyle = EmptyHomeStyle.WORKBENCH,
    val customPaletteEnabled: Boolean = false,
    val activeCustomPalette: CustomThemePalette? = null,
    val importOriginalSizeByDefault: Boolean = false,
    val exportNaming: ExportNamingConfig = ExportNamingConfig(),
    val lastQuickBatchFormat: QuickBatchExportFormat = QuickBatchExportFormat.PSD,
    val lastQuickBatchJobs: List<QuickBatchJobItem> = emptyList(),
    val savedQuickBatchPresets: List<QuickBatchExportPreset> = emptyList(),
    val serverBaseUrl: String = "https://github.com/SuRanHF/lumiiris-studio",
    val autoCheckUpdateOnLaunch: Boolean = true,
    val enableBackgroundNoticeSync: Boolean = true,
    val lastSeenNoticeVersion: Int = 0,
    val dismissedNoticeIds: Set<String> = emptySet(),
    val hasCompletedOnboarding: Boolean = false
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
