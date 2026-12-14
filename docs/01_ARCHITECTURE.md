# 01. 系统架构与多模块规范

## 1. 分层与模块职责

```mermaid
flowchart TD
    APP[":app (MainActivity / AppContainer)"]
    F_WS[":feature:workspace"]
    F_SC[":feature:showcase"]
    F_ST[":feature:settings"]
    DS[":core:designsystem"]
    M[":core:model"]
    L[":core:layout"]
    P[":core:psd"]
    I[":core:image"]
    N[":core:network"]
    U[":core:update"]
    PU[":core:push"]
    PR[":core:project"]

    APP --> F_WS & F_SC & F_ST & DS & U & PU & N & PR
    F_WS --> DS & M & L & P & I & PR
    F_SC --> DS & M & F_WS
    F_ST --> DS & M & N & U & PU & PR
    L --> M
    P --> M
    I --> M
    N --> M
    U --> M & N
    PU --> M & N
    PR --> M
    DS --> M
```

| 模块 | 运行时类型 | 核心职责 |
| :--- | :--- | :--- |
| `:core:model` | 纯 Kotlin JVM | 领域模型、毫米换算（`UnitConverter`）、外环虹膜色彩核心（`OuterIrisColorCore`）、导出文件名模板（`ExportFileNameBuilder`）、脱敏运行诊断（`AppRuntimeDiagnostics`） |
| `:core:layout` | 纯 Kotlin JVM | 打印排版引擎（`DefaultPrintLayoutEngine`）、色系聚合与过道规划、设计组重排（`AssetReorderPlanner`）、画布实时槽位重排（`CanvasSlotReorderEngine`）、极速多尺寸批量队列（`QuickBatchExportPlanner`）、展示色卡引擎（`ShowcaseLayoutEngine`） |
| `:core:psd` | Android Library（核心纯 Kotlin） | Adobe `8BPS` PSD/PSB 二进制流式解析（`PsdBinaryParser`）、RGB/8 & 真 CMYK/8 多层写出（`PsdDocumentWriter`）、多眼自动拆图与外环同色系聚类（`EyeAutoSplitAnalyzer`）及 Android `Bitmap` 桥接（`PsdAndroidDecoder` / `PsdAndroidExporter`） |
| `:core:image` | Android Library | 图像导入与原图比例协调、白底抠图、色彩矩阵、Photoshop 级重采样（`PhotoshopResampler`）、娃头精确眼眶抠图（`DollHeadSocketAnalyzer`）、高光叠加、PNG/PDF/分层 PSD/PrintManager 导出（`SheetExporter`） |
| `:core:network` | Android Library | `RemoteApiClient`（开源主仓库 jsDelivr CDN / GitHub Raw / Releases API / Gitee / 自建 REST API 多源更新与公告拉取）与 `AppPreferencesStore`（DataStore 偏好持久化） |
| `:core:update` | Android Library | 版本比对、APK 下载、SHA-256 强制校验与 `FileProvider` 系统安装唤起 |
| `:core:push` | Android Library | App 内公告与素材包同步（`InAppPushAndResourceManager`）、`WorkManager` 后台轮询通知桥接与 `SystemPushProvider` SPI |
| `:core:project` | Android Library | 工程草稿自动落盘、`.lumiiris` 完整可携工程包读写、常驻眼珠库（`EyeLibraryRepository`）与缓存空间统计 |
| `:core:designsystem` | Android Library | 四大视觉风格（Cupertino / Miuix / Liquid Glass / Material 3 Expressive）与自定义主题色板门面（`StudioPrimitives` / `StudioFloatingBottomBar`） |
| `:feature:workspace` | Android Library | 打印排版工作台、四套布局方案实时切换、分组管理与同色组面板、画布长按拖拽调序、`123 调序` 编号板、极速批量出图与 2.5D 娃头试戴室（`TryOnStudioRenderer`） |
| `:feature:showcase` | Android Library | 展示色卡编辑、防盗水印与实时预览 |
| `:feature:settings` | Android Library | 视觉风格与工作台布局切换、自定义色板、更新源/通道切换、存储与工程管理、脱敏错误日志导出 |

## 2. 依赖注入方案（无注解处理器负担）
项目采用显式构造函数注入 + `:app/IrisCraftApp.kt` 中的 `AppContainer` 单例容器，而不强绑定 Hilt/KSP，原因如下：
1. 升级 Kotlin / Compose Compiler 时无需等待 KAPT/KSP 注解处理器适配。
2. `:core:model` 与 `:core:layout` 保持纯 Kotlin JVM 模块，单测可脱离 Android 模拟器秒级运行。
3. 未来若需迁移 Koin / Metro，仅替换 `AppContainer` 装配点即可，业务类构造函数零改动。

## 3. 线程与内存保护策略
- **PSD 流式解码**：`PsdBinaryParser` 基于 `RandomAccessFile` 索引按需解码通道，避免 50MB+ 多层 PSD 整文件读入堆内存触发 OOM。
- **Canvas 实时预览缩略缓存**：`InteractiveSheetCanvas` 将素材按展示分辨率有界缓存，缩放、平移与 0.22s 长按槽位拖拽维持 60~120fps 流畅度。
- **高分辨率 PNG/PDF/PSD 导出保护**：`SheetExporter` 支持最高 `2400 DPI` 导出与低内存分档降清保护，遇到超大幅面自动降档并在结果中明确告知实际 DPI/像素尺寸；打印店交付优先推荐使用 **1:1 物理毫米矢量坐标 PDF** 或 **可编辑分层 PSD**。
