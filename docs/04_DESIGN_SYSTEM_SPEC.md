# 04. 多风格 DesignSystem、原味底栏与防卡顿规范

实现位置：`:core:designsystem/src/main/kotlin/com/bjd/iriscraft/core/designsystem/`

## 1. 四套可运行时切换的现代 UI 风格（原味结构差异化）
默认启动风格为 **`UiDesignStyle.CUPERTINO`**（极简果味），4 套风格在顶栏、卡片、组件与底栏形态上各自还原所属设计体系原味：

| 枚举值 | 底层 UI 库 | 顶栏 & 卡片 | 底栏形态与交互 |
| :--- | :--- | :--- | :--- |
| `CUPERTINO` **(默认)** | `io.github.robinpcrd:cupertino` (`3.3.1`) + `Haze` | 居中 iOS 磨砂顶栏 + `12dp` 平白分组卡 | **贴底原生 iOS 磨砂 TabBar**（`0.5dp` 苹果发丝分割线） |
| `MIUIX` | `top.yukonga.miuix.kmp:miuix` (`0.8.8`) | 左对齐大字澎湃标题 + `22dp` 连续超椭圆 `MiuixCard` | **HyperOS 悬浮白底胶囊**（强回弹弹簧指示器） |
| `LIQUID_GLASS` | `io.github.kyant0:backdrop` (`1.0.6`) + `DampedLiquidTabState` | 悬浮玻璃药丸顶栏 + 对角高光半透明玻璃卡 | **仿 `LiquidBottomTabs` 可左右拖拽液滴玻璃底栏**（跟手拉伸形变 + `chromaticAberration` 色散折射） |
| `MATERIAL_EXPRESSIVE` | `androidx.compose.material3` (BOM `2025.12.00`) | 左侧胶囊色条 Expressive 顶栏 + `28dp` 有机色调容器 | **紧凑居中 M3 悬浮药丸工具栏**（高对比 `primaryContainer` 胶囊） |

## 2. 暗房专业模式（Pro Darkroom）
`ThemeColorMode` 支持 **跟随系统 / 明亮工作室 / 暗房专业模式**。
在 `PRO_DARK` 模式下，4 套风格全部自动映射为低反射中性炭灰底色（`#111215 ~ #141518`），避免炫彩强饱和背景干扰画师判断 BJD 眼珠虹膜与高光颜色。

## 3. 悬浮底栏与液态玻璃防卡死契约 (`StudioFloatingBottomBar`)
- 所有页面内容统一通过 `MainShell` 挂载 `Modifier.studioBackdropSource()`，并根据当前 `UiDesignStyle` 仅启用所需的单个捕获层（`LIQUID_GLASS` 启用 `layerBackdrop`，`CUPERTINO`/`MIUIX` 启用 `hazeSource`）。
- **严禁嵌套自采样**：滚动列表内的 `StudioCard` 统一使用轻量渐变与高光描边，禁止在 `studioBackdropSource()` 内部再次调用 `drawBackdrop`；只有外部兄弟节点的 `StudioFloatingBottomBar` 可以采样底层 `backdrop` 并叠加折射透镜效果，确保 60~120fps 不卡死。
- `StudioFloatingBottomBar` 脱离屏幕底边悬浮放置（带 `navigationBarsPadding()` + `12dp` 边距 + `30dp` 胶囊圆角与投影），业务页必须保留 `bottomBarInsetPadding` 避免可点击按钮被悬浮底栏遮挡。

## 4. 差异化物理动效规范 (`StudioMotion`)
- **Cupertino**：高阻尼流畅滑动指示器（`dampingRatio = 0.88f`）与轻阻尼横向推进转场。
- **Miuix**：澎湃高回弹弹簧（`dampingRatio = 0.66f`）与选中图标弹跳放大。
- **Material Expressive**：能量波形弹簧（`dampingRatio = 0.64f`）与缩放渐变转场。
- **Liquid Glass**：粘滞流体弹簧（`dampingRatio = 0.78f`）+ 玻璃边缘高光微光流动动画。

## 5. 手机与平板自适应规则
- 在 `WorkspaceScreen` 和 `ShowcaseScreen` 中采用 `BoxWithConstraints` 动态判别 `maxWidth >= 760.dp`（不锁死横竖屏）：
  - **大屏/横屏平板**：左素材列表 + 中央交互画布 + 右侧参数检查器（三栏分屏）。
  - **竖屏手机**：顶部紧凑操作条 + 横向素材胶囊条 + 中央全屏画布 + 底部悬浮参数抽屉触发条。
