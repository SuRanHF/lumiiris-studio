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

## 2. 依赖注入方案（无注解处理器负担）
项目刻意采用显式构造函数注入 + `:app/IrisCraftApp.kt` 中的 `AppContainer` 单例容器，而不强绑定 Hilt/KSP，原因如下：
1. 跨 AI 协同时无需关心 KAPT/KSP 与 Kotlin 新版本插件的字节码兼容问题。
2. `:core:model` 与 `:core:layout` 保持纯 JVM 模块，单元测试秒级运行。
3. 若未来项目规模扩大需要换用 Koin 或 Metro，仅需替换 `AppContainer` 绑定点，业务类构造函数零改动。

## 3. 线程与内存保护策略
- **PSD 解码**：`PsdAndroidDecoder` 在 `Dispatchers.IO` 解码并通过 `maxOutputDimension`（工作台预览导入默认 `1800px`，解析器上限 `2048px`）限制单颗素材最大尺寸，避免导入 50MB+ 多层 PSD 时触发 OOM。
- **Canvas 实时预览缩略缓存**：`InteractiveSheetCanvas` 将处理后的每款素材下采样至最长边 `512px` 缓存于 Compose 状态表内，确保双指缩放与单颗拖动维持 60fps 流畅度。
- **高分辨率 PNG 导出安全上限**：`SheetExporter.exportPrintPng` 设置 36MP（约 144MB ARGB_8888）保护阈值；超大幅面（如 A3 @ 600 DPI）会自动按比例等比微调导出 DPI，并在 UI 推荐优先导出 **多页矢量坐标 PDF**（PDF 内嵌单颗素材，无整页巨型画布内存开销）。
