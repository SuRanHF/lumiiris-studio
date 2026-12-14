# AGENTS.md — 璃瞳 (LumiIris Studio) AI 协作总指南

> 本文件专为后续接入本仓库的 AI 编程助手与开源贡献者编写，明确模块边界、不可破坏的架构契约、开源发布通道与验证命令。

## 1. 核心目标、开源协议与系统基准
- **应用名称与包名**：桌面展示名称 `璃瞳`（应用内 `璃瞳 · LumiIris`），包名 `applicationId = "com.lumiiris.studio"`。
- **开源协议**：本项目以 **[GNU General Public License v3.0 (GPL-3.0)](LICENSE)** 开源发布。
- **版本号递增铁律**：每次代码修改、功能更新或重新打包发布前，必须在 `app/build.gradle.kts` 同步递增 `versionCode`（+1）与 `versionName`；常规小版本更新与修复仅递增 **+0.01**（例如 `2.1.8` -> `2.1.9`），仅在用户明确说明大版本更新时才跳跃升级次/主版本号。（纯文档/CI 修改不打包发布 APK 时无需递增。）
- **发布通道约定（开源单仓双分支全自动发版）**：
  - **官方正式版（默认）**：托管在开源主仓库 `SuRanHF/lumiiris-studio` `master` 分支（推送 `vX.Y.Z` Tag 或手动触发 `.github/workflows/release-apk.yml` `official` 自动跑单测、云端签名编译、发布 Latest Release、更新 `master` 分支 `version.json`/`notices.json` 并刷新 jsDelivr CDN）。
  - **滚动测试版（dev）**：托管在同一主仓库 `dev` 分支（推送 `vX.Y.Z-beta.N` / `test-*` Tag 或手动触发 `release-apk.yml` `beta`，自动覆盖更新唯一滚动预发布 `beta-latest` 并更新 `dev` 分支 `version.json`/`notices.json`，既方便远程手机在线更新又不刷屏主仓库 Releases）。
- **产品定位**：BJD 眼珠排版与生产 Android 应用，覆盖 **打印生产模式（真实毫米物理尺寸 + 最高 2400 DPI + 裁切/同心眼底/色系过道辅助）**、**展示色卡模式（九宫格/图鉴/长详情图 + 水印）** 与 **2.5D 娃头试戴室**。
- **最低系统要求**：`minSdk = 29`（Android 10），`targetSdk = 35`，`compileSdk = 36`。
- **默认 UI 风格与布局**：默认 `UiDesignStyle.CUPERTINO` + `WorkspaceLayoutScheme.LIGHT_STUDIO`，可在设置中实时切换 `MIUIX`、`LIQUID_GLASS`、`MATERIAL_EXPRESSIVE`、四套工作台布局、自定义主题色板以及浅色/暗房深色主题。
- **强制 UI 约束**：各风格采用各自原生代表性的底栏与结构（`CUPERTINO` 默认使用 iOS 贴底磨砂栏，`MIUIX` / `LIQUID_GLASS` / `MATERIAL_EXPRESSIVE` 使用各自特征的悬浮胶囊/可拖拽液滴底栏），统一通过 `StudioFloatingBottomBar` 适配提供。

## 2. 多模块依赖原则（Strict Module Graph）
- `:core:model`（纯 Kotlin JVM，禁止引入 Android SDK 依赖；含领域模型、`UnitConverter`、`OuterIrisColorCore`、`ExportFileNameBuilder`、`AppRuntimeDiagnostics`）
- `:core:layout` -> `:core:model`（纯 Kotlin JVM，可脱离真机直接跑 JUnit 算法单测；含 `DefaultPrintLayoutEngine`、`AssetReorderPlanner`、`CanvasSlotReorderEngine`、`QuickBatchExportPlanner`、`ShowcaseLayoutEngine`）
- `:core:psd` -> `:core:model`（`PsdBinaryParser`、`PsdDocumentWriter`、`EyeAutoSplitAnalyzer` 保持纯 Kotlin 二进制与算法实现；Android Bitmap 转换封装在 `PsdAndroidDecoder` / `PsdAndroidExporter`）
- `:core:image` -> `:core:model`（图像导入、色彩矩阵、白底抠图、娃头眼眶抠图、Photoshop 级重采样、高光叠加、PNG/PDF/分层 PSD/PrintManager 导出）
- `:core:network` -> `:core:model`（OkHttp + kotlinx.serialization + DataStore，多源静态清单/Releases/REST API 拉取）
- `:core:update` -> `:core:model`, `:core:network`（版本检查、APK 下载、SHA-256 校验、FileProvider 安装）
- `:core:push` -> `:core:model`, `:core:network`（App 内公告与素材包同步、WorkManager 通知桥接、`SystemPushProvider` SPI）
- `:core:project` -> `:core:model`（工程草稿、`.lumiiris` 工程包、常驻眼珠库 `EyeLibraryRepository` 与缓存统计）
- `:core:designsystem` -> `:core:model`（多风格主题与自定义色板门面，屏蔽三方 UI 库差异）
- `:feature:*` -> `:core:*`（禁止 `feature` 之间产生循环依赖，仅允许 `:feature:showcase` 共享 `:feature:workspace` 的状态契约或后续拆至 `:core:state`）
- `:app` -> 汇总装配 `AppContainer` 与导航壳层

## 3. 关键架构不变量（Invariants — 修改前必读）
1. **物理单位不变量**：所有持久化与排版计算一律以 **毫米（mm）** 为规范内部单位，禁止直接把屏幕 `dp` 或预览 `px` 存入 `LayoutConfig` 或 `PlacedEyeItem`。
2. **光学补偿公式**：`printedSizeMm = targetSizeMm / magnificationFactor`。其中 `targetSizeMm` 是娃娘期望的成品娃眼尺寸，打印缩印后再经过玻璃半球折射放大还原为目标尺寸。
3. **PDF 防缩放导出**：导出打印用 PDF 必须使用 `UnitConverter.mmToPt()`（`1 inch = 72 pt`），确保打印店与无线打印机按 100% 原比例输出。
4. **导入分组与色系不变量（PC EXE 1:1 对齐）**：`AssetReorderPlanner.designGroupKey` 必须坚持 `importGroupId` 优先于 `psdGroupId`；单张多眼拆图共用同一 `psdGroupId`，避免 1 份导入被拆碎成多个分组。
5. **UI 库不造轮子原则**：新增表单、滑块、开关、颜色选择、模糊效果等组件时，优先在 `:core:designsystem/StudioPrimitives.kt` 扩展适配层，分别委托给 `Cupertino`、`Miuix`、`Material 3`、`Backdrop/Haze`、`colorpicker-compose`，不要在 `:feature:*` 直接写重复组件。
6. **开源洁癖与推送信条**：严禁将签名密钥（`.jks` / `.keystore` / `key.properties`）、个人网盘 Session 或私有推送 SDK 密钥提交进版本库；第三方推送必须实现 `SystemPushProvider` 接口并做好配置开关判断。

## 4. 验证命令与 CI
- **JDK 要求**：使用 Java 17 或 Java 21（Android Studio 内置 JBR 为 `21.0.6`，GitHub Actions CI 使用 Temurin 21）。
- **全量核心模块单元测试**：
  ```bash
  ./gradlew :core:model:test :core:layout:test :core:psd:testDebugUnitTest :core:image:testDebugUnitTest :core:project:testDebugUnitTest :core:network:testDebugUnitTest
  ```
- **编译 Debug / Release APK**：
  ```bash
  ./gradlew :app:assembleDebug
  ./gradlew :app:assembleRelease
  ```
- **自动化 CI**：[`.github/workflows/android-ci.yml`](.github/workflows/android-ci.yml) 会在每次 `push` 与 `pull_request` 时自动运行全量 6 模块单元测试并校验 `:app:assembleDebug` 编译。

## 5. 延伸文档索引
- [架构设计与依赖规范](docs/01_ARCHITECTURE.md)
- [排版引擎与数学模型](docs/02_LAYOUT_ENGINE_SPEC.md)
- [PSD 二进制读写与多眼拆图规范](docs/03_PSD_PARSER_SPEC.md)
- [多风格 DesignSystem 与工作台布局规范](docs/04_DESIGN_SYSTEM_SPEC.md)
- [应用更新、公告与远端资源接口契约](docs/05_API_SPEC.md)
- [发布通道、热更新与远端推送接入指南](docs/06_PUSH_AND_UPDATE_GUIDE.md)
