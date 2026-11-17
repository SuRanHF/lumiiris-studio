# AGENTS.md — 璃瞳 (LumiIris Studio) AI 协作总指南

> 本文件专为后续接入本仓库的 AI 编程助手与工程师编写，明确模块边界、不可破坏的架构契约与编译命令。

## 1. 核心目标与硬件/系统基准
- **应用名称与包名**：桌面展示名称 `璃瞳`（应用内 `璃瞳 · LumiIris`），包名 `applicationId = "com.lumiiris.studio"`。
- **版本号递增铁律**：每次代码修改、功能更新或重新打包发布前，必须在 `app/build.gradle.kts` 同步递增 `versionCode`（+1）与 `versionName`；常规小版本更新与修复仅递增 **+0.01**（例如 `1.9.0` -> `1.9.1`），仅在用户明确说明大版本更新时才跳跃升级次/主版本号。
- **产品定位**：BJD 眼珠排版 Android 应用，同时支持 **打印生产模式（真实毫米物理尺寸 + DPI + 裁切辅助）** 与 **展示色卡模式（九宫格/图鉴/长详情图 + 水印）**。
- **最低系统要求**：`minSdk = 29`（Android 10），`targetSdk = 35`，`compileSdk = 36`。
- **默认 UI 风格**：`UiDesignStyle.CUPERTINO`（默认极简果味，可在设置中实时切换为 `MIUIX`、`LIQUID_GLASS`、`MATERIAL_EXPRESSIVE`，并叠加大理石浅色/暗房深色主题）。
- **强制 UI 约束**：各风格采用各自原生代表性的底栏与结构（`CUPERTINO` 默认使用 iOS 贴底磨砂栏，`MIUIX` / `LIQUID_GLASS` / `MATERIAL_EXPRESSIVE` 使用各自特征的悬浮胶囊/可拖拽液滴底栏），统一通过 `StudioFloatingBottomBar` 适配提供。

## 2. 多模块依赖原则（Strict Module Graph）
- `:core:model`（纯 Kotlin JVM，禁止引入 Android SDK 依赖）
- `:core:layout` -> `:core:model`（纯 Kotlin JVM，可脱离真机直接跑 JUnit 算法单测）
- `:core:psd` -> `:core:model`（`PsdBinaryParser` 保持纯 Kotlin 二进制读取；Android Bitmap 转换封装在 `PsdAndroidDecoder`）
- `:core:image` -> `:core:model`（图像导入、色彩矩阵、白底抠图、高光叠加、PNG/PDF/PrintManager 导出）
- `:core:network` -> `:core:model`（OkHttp + kotlinx.serialization + DataStore）
- `:core:update` -> `:core:model`, `:core:network`（版本检查、APK 下载、SHA-256 校验、FileProvider 安装）
- `:core:push` -> `:core:model`, `:core:network`（App 内公告与素材包同步、WorkManager 通知桥接、`SystemPushProvider` SPI）
- `:core:project` -> `:core:model`（工程草稿与参数预设 JSON 持久化）
- `:core:designsystem` -> `:core:model`（多风格主题包装与组件门面，屏蔽三方 UI 库差异）
- `:feature:*` -> `:core:*`（禁止 `feature` 之间产生循环依赖，仅允许 `:feature:showcase` 共享 `:feature:workspace` 的状态契约或后续拆至 `:core:state`）
- `:app` -> 汇总装配 `AppContainer` 与导航壳层

## 3. 关键架构不变量（Invariants — 修改前必读）
1. **物理单位不变量**：所有持久化与排版计算一律以 **毫米（mm）** 为规范内部单位，禁止直接把屏幕 `dp` 或预览 `px` 存入 `LayoutConfig` 或 `PlacedEyeItem`。
2. **光学补偿公式**：`printedSizeMm = targetSizeMm / magnificationFactor`。其中 `targetSizeMm` 是娃娘期望的成品娃眼尺寸，打印缩印后再经过玻璃半球折射放大还原为目标尺寸。
3. **PDF 防缩放导出**：导出打印用 PDF 必须使用 `UnitConverter.mmToPt()`（`1 inch = 72 pt`），确保打印店与无线打印机按 100% 原比例输出。
4. **UI 库不造轮子原则**：新增表单、滑块、开关、颜色选择、模糊效果等组件时，优先在 `:core:designsystem/StudioPrimitives.kt` 扩展适配层，分别委托给 `Cupertino`、`Miuix`、`Material 3`、`Backdrop/Haze`、`colorpicker-compose`，不要在 `:feature:*` 直接写重复组件。
5. **跨端/无 SDK 时的推送信条**：不要在没有真机密钥的情况下把阿里云 EMAS 私有 SDK 硬编码进主构建导致无法编译；第三方推送必须实现 `SystemPushProvider` 接口并做好配置开关判断。

## 4. 验证命令
- **JDK 要求**：使用 Java 17 或 Java 21（Android Studio 内置 JBR 为 `21.0.6`）。
- **纯逻辑单元测试**：`./gradlew :core:layout:test :core:psd:testDebugUnitTest`
- **完整编译 Debug APK**：`./gradlew :app:assembleDebug`

## 5. 延伸文档索引
- [架构设计与依赖规范](docs/01_ARCHITECTURE.md)
- [排版引擎与数学模型](docs/02_LAYOUT_ENGINE_SPEC.md)
- [PSD 二进制解析与模式 A/B/C](docs/03_PSD_PARSER_SPEC.md)
- [多风格 DesignSystem 与悬浮底栏](docs/04_DESIGN_SYSTEM_SPEC.md)
- [阿里云服务端 HTTP 接口契约](docs/05_API_SPEC.md)
- [远端推送与热更新接入指南](docs/06_PUSH_AND_UPDATE_GUIDE.md)
