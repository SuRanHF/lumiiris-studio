# 02. 排版引擎算法与数学契约

实现位置：`:core:layout/src/main/kotlin/com/bjd/iriscraft/core/layout/`

## 1. 坐标系与物理单位换算
- 内部计算与持久化模型一律使用 **毫米（mm）**，原点 `(0, 0)` 为当前纸张左上角。
- `PlacedEyeItem` 存储的 `(centerXMm, centerYMm)` 为**眼珠圆心**坐标；用户手动拖拽微调位移独立保存在 `(manualOffsetXMm, manualOffsetYMm)` 中，便于随时单独清零或重排。
- 单位换算公式（`UnitConverter`）：
  - `px = (mm / 25.4) * dpi`
  - `pt = (mm / 25.4) * 72.0`（用于 `PdfDocument` 锁定 100% 打印物理尺寸）

## 2. 光学折射放大补偿（Optical Compensation）
玻璃半球 / 透明滴胶盖在平面虹膜纸上会产生凸透镜放大效应，导致成品视觉偏大：
- 参数：`OpticalCompensationConfig(enabled, magnificationFactor)`
- 实际打印物理尺寸公式：
  $$\text{printedSizeMm} = \frac{\text{targetSizeMm}}{\text{magnificationFactor}}$$
- 示例：目标娃眼尺寸 `14.0 mm`，折射放大率 `1.08x`，实际打印排版的物理尺寸为 `14.0 / 1.08 = 12.96 mm`，辅助标注文字依然向用户标示成品规格 `14mm`。

## 3. 排列模式、辅助件与权重算法

### 3.1 成对模式（PAIR）与单颗模式（SINGLE）
- **SINGLE 模式**：最小排布单元尺寸为 `(printedW, printedH)`。
- **PAIR 模式**：最小排布单元为左右一对，宽度为 `2 * printedW + pairInnerGapMm`，左眼 `isRightEyeInPair = false`，右眼 `isRightEyeInPair = true` 且 `mirrorHorizontal = asset.mirrorHorizontal xor config.pairRightEyeMirror`。
- **同心眼底垫片（Eye Base）与安全留白**：支持按全局或分组独立配置同心眼底外圈直径与底色，并受安全边距护栏约束；支持 50mm 实寸防缩印校验尺、裁切圆框/十字准星/出血位与可拖拽分区标注（`zoneLabel`）。

### 3.2 标准网格（GRID） vs 错位蜂窝（HONEYCOMB）
- **GRID**：行步进为 `printedH + verticalGapMm + labelExtraH`，列步进为 `unitW + horizontalGapMm`。
- **HONEYCOMB**：
  - 奇数行在水平方向向右错位半个步距：`(unitW + horizontalGapMm) * 0.5`。
  - 圆形单颗模式（`SINGLE` 且 `|printedW - printedH| < 0.2mm`）按六边形紧密圆堆积约束计算最小安全行距：
    $$D_{min} = d + \min(gap_x, gap_y), \quad \Delta y_{hex} = \sqrt{\max(0, D_{min}^2 - (\frac{step_x}{2})^2)}$$
    保证相邻两行眼珠边缘间距严格不小于设定值，同时省纸约 15%~20%。

### 3.3 导入分组、铺满权重与外环同色系排版（1:1 对齐 PC EXE）
1. **设计组键优先级（`AssetReorderPlanner.designGroupKey`）**：严格遵循 **`importGroupId` 优先于 `psdGroupId`**，确保单张多眼大图拆分出的所有对眼稳归同一导入组，不会拆碎为几十个独立分组。
2. **双层独立铺满权重**：单款权重（`effectiveLayoutWeight`）与整组权重（`effectiveGroupLayoutWeight`）独立叠加，铺满整页时按权重比例动态分配占位数。
3. **跨组同色同直径并组（`mergeGroupsLinkedByColorFamily`）**：在 `GROUPED_BLOCKS` 与 `TOP_BOTTOM` 模式下，当两个同直径（误差 `<= 0.25mm`）分组共享同一 `colorFamilyId` 且未同时各自拥有 `>= 2` 款成员时，自动并入同色簇；同色系内部使用紧凑间距，不同色系之间自动留出清晰色系宽过道（同时支持按列成簇与按行成簇 `buildClusterRowGroupedItems`）。
4. **多款混排（`MIXED_BATCH`）与自动分页**：按 `colorFamilyId@diameter` 聚合交错入队并执行货架式装箱，兼容同页内 `12mm + 14mm + 16mm` 混排；超出纸张高度时按 `autoMultiPage` 自动新建后续 `LayoutPage` 或记录 `overflowCount`。

## 4. 画布槽位实时重排与快速批量出图
- **WYSIWYG 槽位重排（`CanvasSlotReorderEngine`）**：锁定当前网格锚点坐标，支持 `SWAP`（互换）/ `INSERT`（顺移插队）与 `SINGLE_UNIT`（单对）/ `WHOLE_STYLE`（整款块级移动，向后拖落目标整款之后、向前拖落目标整款之前，严防劈裂目标款），提供实时让位预览与多页跨页重排。
- **123 编号快速调序**：通过 `AssetReorderPlanner` 与 `OrderQuickSortSheet` 支持按分组或按全部款式点选互换、点选插队与依次点排，并同步更新画布、色卡与批量出图顺序。
- **极速多尺寸批量队列（`QuickBatchExportPlanner`）**：按预设尺寸队列（如 `10mm / 12mm / 14mm / 16mm / 18mm`）自动派生多份独立 `LayoutPlan` 批量导出 PNG / PDF / 分层 PSD。
