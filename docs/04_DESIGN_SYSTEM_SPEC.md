# 04. 多风格 DesignSystem、工作台布局与防卡顿规范

实现位置：`:core:designsystem/src/main/kotlin/com/bjd/iriscraft/core/designsystem/`

## 1. 四套可运行时切换的现代 UI 风格（原味结构差异化）
默认启动风格为 **`UiDesignStyle.CUPERTINO`**（极简果味），4 套风格在顶栏、卡片、控件与底栏形态上各自还原所属设计体系原味：

| 枚举值 | 底层 UI 库 | 顶栏 & 卡片 | 底栏形态与交互 |
| :--- | :--- | :--- | :--- |
| `CUPERTINO` **(默认)** | `io.github.robinpcrd:cupertino` (`3.3.1`) + `Haze` | 居中 iOS 磨砂顶栏 + `12dp` 平白分组卡 | **贴底原生 iOS 磨砂 TabBar**（`0.5dp` 细分割线） |
| `MIUIX` | `top.yukonga.miuix.kmp:miuix` (`0.8.8`) | 左对齐大字澎湃标题 + `22dp` 连续超椭圆 `MiuixCard` | **HyperOS 悬浮白底胶囊**（强回弹弹簧指示器） |
| `LIQUID_GLASS` | `io.github.kyant0:backdrop` (`1.0.6`) + `DampedLiquidTabState` | 悬浮玻璃药丸顶栏 + 对角高光半透明玻璃卡 | **可左右拖拽液滴玻璃底栏**（跟手拉伸形变 + 色散折射） |
| `MATERIAL_EXPRESSIVE` | `androidx.compose.material3` (BOM `2025.12.00`) | 左侧胶囊色条 Expressive 顶栏 + `28dp` 有机色调容器 | **紧凑居中 M3 悬浮药丸工具栏**（高对比 `primaryContainer` 胶囊） |

## 2. 四套实时工作台布局方案 + 自定义主题色板
- **四套工作台布局（`WorkspaceLayoutScheme`）**：支持在设置页实时切换 **经典 / 方案 A（轻盈画室，默认）/ 方案 B / 方案 C**，大幅收窄工具 chrome 面积以最大化 A4 画布可视区；所有布局顶栏均保留单行不换行的「排好」快捷按钮，并将分组权重、同色组绑定、眼珠库、批改大小收敛至 `WorkspaceAssetGroupSheet`。
- **暗房专业模式与自定义主题色板**：`ThemeColorMode` 支持跟随系统 / 大理石浅色 / 暗房专业深色（低反射中性炭灰 `#111215 ~ #141518`，防止干扰虹膜判色），并可叠加 `CustomThemePalette` 自由定制主色与表面色。

## 3. 底栏适配与液态玻璃防卡死契约（`StudioFloatingBottomBar`）
- 页面内容统一通过 `MainShell` 挂载 `Modifier.studioBackdropSource()`，按当前 `UiDesignStyle` 仅启用单个捕获层（`LIQUID_GLASS` 启用 `layerBackdrop`，`CUPERTINO` / `MIUIX` 启用 `hazeSource`）。
- **严禁嵌套自采样**：列表内 `StudioCard` 统一使用轻量渐变与高光描边，禁止在 `studioBackdropSource()` 内部再次调用 `drawBackdrop`；仅外部兄弟节点 `StudioFloatingBottomBar` 可采样底层 `backdrop`，避免 GPU 递归离屏卡死。
- `StudioFloatingBottomBar` 按风格自动切换形态：`CUPERTINO` 采用贴底原生磨砂栏，`MIUIX` / `LIQUID_GLASS` / `MATERIAL_EXPRESSIVE` 采用各自特征的悬浮胶囊/可拖拽液滴底栏；业务页统一预留 `bottomBarInsetPadding` 确保翻页条与底栏按钮零遮挡。

## 4. 差异化物理动效与 120fps 性能优化规范
1. **Compose 编译器强稳定性**：根目录 [`compose_compiler_config.conf`](../compose_compiler_config.conf) 声明模型与 PSD 不可变类型，确保未变化面板跳过重组。
2. **局部快照与 GPU 位移**：
   - `GlassSuspensionController` 以可变状态容器替代频繁切换的布尔 `CompositionLocal`，手势交互时整棵 UI 树零重组。
   - 底栏滑块与分段选择器统一采用 `onSizeChanged` + `graphicsLayer { translationX }`，在 RenderNode 阶段完成位移动画。
3. **120fps 交互画布（`InteractiveSheetCanvas`）**：
   - `zoomAnim` / `panXAnim` / `panYAnim` 仅在 `Canvas {}` 绘制阶段读取，缩放/平移/惯性甩动零重组，并启用视口外图元剔除（Viewport Culling）。
   - 统一 `awaitEachGesture` 仲裁：双指锚定缩放、单指惯性抛滑、双击弹性缩放、单颗拖动微调，以及 **`0.22s` 长按实时让位槽位重排**（配合左上角紧凑胶囊切换 `123序`、`插队 / 互换`、`单对 / 整款`）。
4. **有界图像解码与按需计算**：缩略图统一经 Coil 3 `ImageRequest.Builder.size(...)` 有界解码；`ShowcasePlan` 在打印调参时按需延迟重算。

## 5. 手机与平板自适应规则
- 在 `WorkspaceScreen` 和 `ShowcaseScreen` 中基于 `BoxWithConstraints` 动态判别 `maxWidth >= 760.dp`（不锁死横竖屏）：
  - **大屏/横屏平板**：左素材列表 + 中央交互画布 + 右侧参数检查器（三栏分屏）。
  - **竖屏手机**：紧凑顶栏 + 全屏交互画布 + 底部参数/分组/调序抽屉。
