# 02. 排版引擎算法与数学契约

实现位置：`:core:layout/src/main/kotlin/com/bjd/iriscraft/core/layout/`

## 1. 坐标系与物理单位换算
- 内部计算与模型字段统一使用 **毫米（mm）**，原点 `(0, 0)` 为当前纸张左上角。
- `PlacedEyeItem` 存储的 `(centerXMm, centerYMm)` 为**眼珠圆心**坐标；用户手动拖拽微调的位移独立保存在 `(manualOffsetXMm, manualOffsetYMm)` 中，便于随时单独清零或重排。
- 单位换算公式（`UnitConverter`）：
  - `px = (mm / 25.4) * dpi`
  - `pt = (mm / 25.4) * 72.0`（用于 `PdfDocument` 锁定打印物理尺寸）

## 2. 光学折射放大补偿（Optical Compensation）
玻璃半球 / 透明滴胶盖在平面虹膜纸上会产生凸透镜放大效应，导致实际装好后视觉虹膜偏大。
- 参数：`OpticalCompensationConfig(enabled, magnificationFactor)`
- 实际打印物理尺寸公式：
  $$\text{printedSizeMm} = \frac{\text{targetSizeMm}}{\text{magnificationFactor}}$$
- 示例：目标娃眼尺寸为 `14.0 mm`，设置折射放大率为 `1.08x`，则实际打印排版的物理尺寸为 `14.0 / 1.08 = 12.96 mm`，而在辅助标注文字上依然标注给用户的目标规格 `14mm`。

## 3. 排列算法明细

### 3.1 成对模式（PAIR）与单颗模式（SINGLE）
- **SINGLE 模式**：最小排布单元尺寸为 `(printedW, printedH)`。
- **PAIR 模式**：最小排布单元为左右一对，宽度为 `2 * printedW + pairInnerGapMm`，左眼 `isRightEyeInPair = false`，右眼 `isRightEyeInPair = true` 且 `mirrorHorizontal = asset.mirrorHorizontal xor config.pairRightEyeMirror`。

### 3.2 标准网格（GRID） vs 错位蜂窝（HONEYCOMB）
- **GRID**：行步进为 `printedH + verticalGapMm + labelExtraH`，列步进为 `unitW + horizontalGapMm`。
- **HONEYCOMB**：
  - 奇数行在水平方向向右错位半个步距：`(unitW + horizontalGapMm) * 0.5`。
  - 对于圆形单颗模式（`SINGLE` 且 `|printedW - printedH| < 0.2mm`），引擎使用六边形紧密圆堆积约束计算最小安全行距：
    $$D_{min} = d + \min(gap_x, gap_y), \quad \Delta y_{hex} = \sqrt{\max(0, D_{min}^2 - (\frac{step_x}{2})^2)}$$
    保证任何相邻两行眼珠圆形边缘间距严格不小于设定间距，同时比正交网格多排约 15%~20%。

### 3.3 多款混排（MIXED_BATCH）与多页溢出策略
1. 按各素材 `desiredCount` 展开单元队列，按单元高度降序进行货架式（Shelf Packing）装箱，兼容同页内 `12mm + 14mm + 16mm` 混排。
2. 当 `cursorY + unitH + labelExtraH > maxY` 时：
   - 若 `autoMultiPage == true`：自动新建 `LayoutPage(pageIndex + 1)` 继续排版。
   - 若 `autoMultiPage == false`：停止排布并在 `LayoutStatistics.overflowCount` 记录未排入的组数。

## 4. 扩展示例（AI 协作指引）
若需新增“按尺寸自动分组不跨行”或“MaxRects 异形矩形装箱”策略，请实现 `PrintLayoutEngine` 接口并在 `WorkspaceViewModel` 注入对应策略类，切勿直接修改 `LayoutConfig` 已有字段语义。
