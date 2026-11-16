# 03. PSD 二进制解析规范与扩展边界

实现位置：`:core:psd/src/main/kotlin/com/bjd/iriscraft/core/psd/`

## 1. 支持的 Adobe PSD/PSB 特性矩阵

| 区块 | 支持范围 | 说明 |
| :--- | :--- | :--- |
| **Header (8BPS)** | PSD (`v1`) 与 PSB (`v2`) | 支持 `8-bit`、`16-bit`（自动高位缩放至 8-bit），支持 RGB / Grayscale / CMYK / Indexed（含调色板）。 |
| **Image Resources** | 分辨率块 `0x03ED` | 自动读取文档内保存的 DPI 信息（默认 300）。 |
| **Layer Records** | 矩形边界、通道、透明度、显隐标志 | 优先解码附加块 `luni`（UTF-16BE 中文图层名），通过 `lsct`/`lsdk` 还原 Photoshop 图层组树形结构（自动逆序为 UI 自上而下顺序）。 |
| **压缩算法** | Raw (`0`)、PackBits RLE (`1`)、ZIP (`2`)、ZIP+水平预测 (`3`) | 纯 Kotlin `Inflater` 与 PackBits 行解码，无原生 C++ SO 库体积负担。 |
| **Merged Image (Section 5)** | 完整读取合并预览像素 | 当 PS 保存时开启“最大化兼容性”，可 100% 还原所有复杂混合与样式。 |

## 2. 流式低内存解码架构（防 OOM）
针对移动端 256MB~512MB 堆限制，`PsdBinaryParser` 采用 **`RandomAccessFile` 索引 + 按需流式逐行下采样**：
1. **`parseMetadata(file)`**：仅读取文件头、调色板、DPI 与图层元数据及各通道文件偏移量，**不把像素字节与所有图层数组同时加载进内存**（解析几十 MB~百 MB PSD 仅占用 < 2MB 内存）。
2. **`decodeMergedComposite` / `decodeLayerRaster`**：通过偏移量直接 `seek` 到目标通道，边解压（Raw / PackBits RLE / ZIP）边按步长隔行采样输出，单层用完立即 `recycle()`。

## 3. 三种导入工作流（A / B / C）

1. **方式 A — 导入合并成品图 (`PsdAndroidDecoder.getMergedPreviewBitmap`)**
   - 直接 `seek` 读取 PSD 末尾的 Section 5 Merged Composite Data（若未保存兼容层则自动回退到流式图层合成）。
2. **方式 B — 图层调控合成 (`PsdAndroidDecoder.composeLayers`)**
   - 保留完整图层列表，允许用户在弹窗中开关任意图层或图层组、调节单层透明度，然后以底向上流式逐层绘制合成为单颗眼珠。
3. **方式 C — 批量拆出多颗眼珠 (`PsdAndroidDecoder.splitIntoIndependentEyes`)**
   - 遍历所有顶层图层组（以及组外独立栅格图层），每次仅流式解码单组所需子图层，按紧致外接矩形（Tight Bounding Box）裁切并保存为独立的透明 PNG `EyeAsset`，一键批量排入画布。

## 3. 已知限制与降级原则
- 脱离 Photoshop 内核后，**调整图层（曲线/色阶/色相饱和度非破坏层）、智能对象矢量滤镜、复杂图层样式（斜面浮雕/外发光）** 无法在方式 B/C 中 100% 像素级复刻；遇到此类重度特效 PSD 时，建议画师使用 **方式 A（勾选 PS 最大化兼容性）**，或在 PS 内栅格化图层组后再用方式 C 拆分。
- 修改或新增混合模式映射时，请统一扩展 `PsdAndroidDecoder.mapBlendMode`。
