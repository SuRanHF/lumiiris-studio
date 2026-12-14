# 03. PSD 二进制读写规范与多眼自动拆分引擎

实现位置：`:core:psd/src/main/kotlin/com/bjd/iriscraft/core/psd/`

## 1. 支持的 Adobe PSD/PSB 特性矩阵

| 区块 | 支持范围 | 说明 |
| :--- | :--- | :--- |
| **Header (`8BPS`)** | PSD (`v1`) 与 PSB (`v2`) | 支持 `8-bit`、`16-bit`（高位缩放至 8-bit），支持 RGB / Grayscale / CMYK / Indexed（含调色板）。 |
| **Image Resources** | 分辨率块 `0x03ED` & ICC 色彩配置文件 `0x040F` | 自动读取文档内物理 DPI（默认 300）与内嵌 ICC 色彩配置，兼容 Mac/iPad 广色域（Display P3）与 CMYK 还原。 |
| **Layer Records** | 矩形边界、通道、透明度、混合模式、显隐标志 | 优先解码 `luni`（UTF-16BE 中文图层名），通过 `lsct` / `lsdk` 还原 Photoshop 图层组树形结构（自动逆序为自上而下顺序）。 |
| **压缩算法** | Raw (`0`)、PackBits RLE (`1`)、ZIP (`2`)、ZIP+水平预测 (`3`) | 纯 Kotlin 实现，无原生 C++ `.so` 体积负担。 |
| **Merged Image (Section 5)** | 完整读取合并预览像素 | 当 PS 保存时开启「最大化兼容性」，可 100% 还原所有调整图层与复杂图层样式。 |
| **分层写出（`PsdDocumentWriter`）** | **RGB/8 & 真 CMYK/8 多层 PSD 导出** | 纯 Kotlin 写入标准 `8BPS` 头、DPI 资源块、可编辑分层（底色层 / 眼底垫片层 / 眼珠图案层 / 裁切辅助层）及合并预览图，Photoshop 打开可直接二次调色微调。 |

## 2. 流式低内存解码架构（防 OOM）
针对移动端堆内存限制，`PsdBinaryParser` 采用 **`RandomAccessFile` 索引 + 按需流式逐行下采样**：
1. **`parseMetadata(file)`**：仅读取文件头、调色板、DPI、ICC 与图层通道偏移量，不把全图层像素加载进内存（几十 MB ~ 百 MB PSD 解析阶段仅占 < 2MB 内存）。
2. **`decodeMergedComposite` / `decodeLayerRaster`**：通过偏移量直接 `seek` 到目标通道，边解压边按步长采样输出，单层用完立即回收。

## 3. 三种 PSD 导入工作流（A / B / C）
1. **方式 A — 导入合并成品图（`PsdAndroidDecoder.getMergedPreviewBitmap`）**：直接读取 Section 5 合并成品层（缺失时自动回退到流式图层合成）。
2. **方式 B — 图层调控合成（`PsdAndroidDecoder.composeLayers`）**：保留完整图层树，支持弹窗开关任意图层/组与调节透明度后流式合成。
3. **方式 C — 批量拆出多颗眼珠（`PsdAndroidDecoder.splitIntoIndependentEyes`）**：逐一遍历顶层图层组与独立栅格图层，按紧致外接矩形裁切并导出为独立透明 PNG `EyeAsset` 批量入版。

## 4. 多眼自动拆分与外环同色系自动归组（`EyeAutoSplitAnalyzer`）
针对画师常在单张 PNG 或 PSD 中绘制多对眼珠（1 对、2×2、多行整版画作）的场景，纯 Kotlin JVM 引擎 `EyeAutoSplitAnalyzer` 与 `:core:model/OuterIrisColorCore` 1:1 复刻 PC 端算法：
1. **外围洪水填充防拆裂掩码**：基于边缘背景估计与外围 Flood Fill 生成前景掩码，严格保护眼球内部白色高光不被误判为背景拆裂；配合边缘碎片门控、离群尺寸清理与漏配补齐，保证左右眼比例一致不歪斜变形。
2. **拓扑识别与智能去重（`EyeSheetTopology`）**：自动识别 `ONE_PAIR_SYMMETRIC` / `ONE_PAIR_ASYMMETRIC` / `TWO_PAIRS_IDENTICAL` / `TWO_PAIRS_DISTINCT` / `MULTI_EYE_GRID`，在均匀同款整版中自动跳过重复项。
3. **外环虹膜 LAB/HSV 同色系识别与聚拢（`analyzeAndGroupPairColorFamilies`）**：
   - 提取每颗眼珠外环虹膜色彩指纹（`OuterIrisFingerprint`），排除中央瞳孔与高光干扰。
   - **Pass 1**：识别纵向相邻 2×2 变体块（例如同一底色的素眼 + 桃心眼）。
   - **Pass 2**：识别横向相邻同色对并按色系聚拢重排，输出 `pairColorFamilyIndices` 与 `pairSwatchArgbs`，入版时直接自动绑定「色组 1 / 色组 2…」色标，无需手工二次归组。

## 5. 已知限制与降级原则
- 脱离 Photoshop 内核后，**非破坏性调整图层、智能对象矢量滤镜、复杂图层样式（斜面浮雕/外发光）** 在方式 B/C 中无法 100% 像素级复刻；遇到重度特效 PSD 时建议使用 **方式 A（开启 PS 最大化兼容性）**，或在 PS 内栅格化图层组后再用方式 C 拆分。
- 修改或新增混合模式映射时，请统一扩展 `PsdAndroidDecoder.mapBlendMode`。
