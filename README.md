# 璃瞳 · LumiIris Studio

[![Android CI](https://github.com/SuRanHF/lumiiris-studio/actions/workflows/android-ci.yml/badge.svg)](https://github.com/SuRanHF/lumiiris-studio/actions/workflows/android-ci.yml)
[![Version](https://img.shields.io/badge/release-v2.1.11-4F46E5.svg)](https://github.com/SuRanHF/lumiiris-studio/releases/latest)
[![Platform](https://img.shields.io/badge/Android-10%2B%20(API%2029%2B)-3DDC84.svg)](https://developer.android.com)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.4%20%2B%20Compose-7F52FF.svg)](https://kotlinlang.org)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)

专为 **BJD 娃娘、眼珠画师与手作工坊** 打造的开源 Android 眼珠排版与生产工具。采用 **Kotlin + Jetpack Compose 多模块架构**，原生适配手机竖屏与平板横屏，覆盖 **1:1 真实物理毫米打印排版、智能多眼拆图与同色系归组、专业分层 PSD 读写、展示色卡生成与 2.5D 娃头试戴室** 全流程。

---

## 下载与体验

- **官方正式版（推荐）**：直接在本仓库 [Releases (Latest)](https://github.com/SuRanHF/lumiiris-studio/releases/latest) 下载签名构建 APK（包体约 `24.8 MB`，支持应用内检查更新与 jsDelivr CDN 国内加速）
- **持续测试版（Rolling Beta）**：直接在本仓库 [Pre-release (`beta-latest`)](https://github.com/SuRanHF/lumiiris-studio/releases/tag/beta-latest) 体验 `dev` 分支最新预览构建（应用内开发者模式切「测试版(dev)」即可直接在线更新）

---

## 核心功能一览

### 1. 真实物理尺寸打印生产引擎
- **精准毫米级排版**：全链路以 **毫米（mm）** 为内部规范单位，支持 A4 / A5 / A3 / B5 / 6寸相纸 / 刻字机贴纸 / 自定义画布，`mm / cm / px` 自由切换，眼珠直径支持至 `100mm`。
- **BJD 专业光学与裁切辅助**：内置 **玻璃/滴胶半球折射放大补偿**（`printedSizeMm = targetSizeMm / magnificationFactor`）、同心眼底垫片、外径与虹膜参考环、裁切圆框（实/虚线）、圆心准星、出血位、底部校色条、**50mm 实寸防缩印校验尺**与可拖拽分区标注文字。
- **多样排布与铺满权重**：支持标准网格、错位蜂窝省纸排法、单颗/左右成对、分区色块、上下分区与多尺寸混排；支持 **单款（±0.5×）与整组铺满权重** 独立叠加、20 步撤销/重做与自动分页。

### 2. 多眼自动拆图、导入分组与外环同色系聚合
- **PNG/大图智能拆对**：支持 PNG（透明/白底一键去背）、JPG、WebP、BMP、HEIC；自动识别整版多眼画作并配对左右眼（外围洪水填充保护眼球内部白高光不被拆裂）。
- **外环虹膜 LAB/HSV 同色系识别**：纯 Kotlin 颜色指纹算法在拆图阶段自动识别纵向 2×2（素眼+桃心同色变体）与横向相邻同色对，自动聚拢重排并打上「色组 1 / 色组 2…」色标。
- **色系排版与手动管理**：支持同直径跨组同色并组、分区色块/上下分区同色紧贴 + 异色宽过道、混排模式按同色系聚合；分组面板支持多选「绑同色组」与点击色标「解绑此款 / 拆开整组」。
- **常驻眼珠库**：常用眼珠套系一键存入本地常驻库，后续无需重复翻找 PSD/PNG 直接调入工作台。

### 3. 画布长按拖拽调序 & 「123 调序」编号板
- **画布实时让位拖拽**：在 A4 画布上 `0.22s` 长按眼珠即可拖放调序，顶栏支持一键切换 **「插队 / 互换」** 与 **「单对 / 整款」**（整款拖拽不劈裂目标款并实时高亮全部落位与 `×N` 份数徽标）。
- **「123 调序」编号快速重排板**：4 列缩略图编号卡片（支持「按分组 / 按全部款式」切换），支持点选互换（如 `1 2 3 4` 秒变 `3 2 1 4`）、点选插队、依次点排、置顶与一键反转。

### 4. 纯 Kotlin PSD 读写与极速批量出图
- **深度 Adobe `8BPS` PSD 解析与导出**：纯 Kotlin 实现二进制解析与多层写出，支持合并成品图、图层显隐与透明度合成、广色域/CMYK 色彩还原、多图层组批量拆入，并支持导出 **RGB/8 与真 CMYK/8 可编辑分层 PSD**。
- **全格式高效交付**：支持最高 **2400 DPI** PNG（内置 Photoshop 级重采样）、**1:1 防缩放物理尺寸 PDF**（严格按 `1 inch = 72 pt` 换算）、无线打印、多尺寸队列 **极速批量出图**、左右眼独立分图、自定义导出文件名模板与 `.lumiiris` 完整工程包互通。

### 5. 展示色卡模式 & 2.5D 娃头试戴室
- **展示色卡**：九宫格色卡 / 色号图鉴 / 电商长详情图，自由调整圆角、阴影、编号直径角标与防盗水印；支持单款调色（H/S/L/对比度）与一稿多色裂变（4~12 配色衍生）。
- **2.5D 娃头试戴室**：导入娃头照片即可自动/微调精确眼眶抠图，实时叠加试戴任意眼珠，支持视线追踪角度与上眼睑投影渲染。

### 6. 四套工作台布局 × 四大现代设计语言
- **四套实时工作台布局**：支持 **经典 / 方案 A / 方案 B / 方案 C** 自由切换，兼顾极致画布占比与顺手操作，全方案配备顶栏一键「排好」。
- **四大视觉体系**：默认 **Cupertino 极简果味**，可在设置中实时切换 **Miuix**、**Liquid Glass（Backdrop + Haze）**、**Material 3 Expressive**，并支持自定义主题色板与大理石浅色 / 暗房深色模式。

---

## 多模块架构

项目采用严格的单向依赖多模块结构（详见 [docs/01_ARCHITECTURE.md](docs/01_ARCHITECTURE.md) 与 [AGENTS.md](AGENTS.md)）：

```text
├── app/                   # 应用壳层、AppContainer 装配、导航与主入口
├── core/
│   ├── model/             # 纯 Kotlin JVM 领域模型、毫米换算、外环虹膜色彩核心、文件名模板
│   ├── layout/            # 纯 Kotlin JVM 打印排版、同色系聚类、画布槽位重排、色卡与批量队列引擎
│   ├── psd/               # 纯 Kotlin Adobe PSD/PSB 二进制读写器、多眼自动拆图与 Android Bitmap 桥接
│   ├── image/             # 图像导入、色彩矩阵、白底抠图、娃头眼眶抠图、重采样与 PNG/PDF/PSD 导出
│   ├── network/           # OkHttp 客户端、多源更新拉取与 DataStore 偏好设置
│   ├── update/            # 版本检查、SHA-256 校验、APK 下载与 FileProvider 安装
│   ├── push/              # App 内公告同步、素材下发、WorkManager 桥接与 SystemPushProvider SPI
│   ├── project/           # 工程草稿、.lumiiris 工程包与常驻眼珠库持久化
│   └── designsystem/      # 四大 UI 设计体系适配门面（Cupertino / Miuix / LiquidGlass / M3E）
├── feature/
│   ├── workspace/         # 排版工作台、四套布局方案、拖拽调序、123 调序板与 2.5D 娃头试戴室
│   ├── showcase/          # 展示色卡编辑与实时预览
│   └── settings/          # 视觉风格与布局切换、自定义色板、更新源、存储与工程管理
├── docs/                  # 架构规范、排版数学模型、PSD 解析规范、接口契约文档
└── server-reference/      # 可选的 Python FastAPI + Nginx 自建更新与公告参考服务端
```

---

## 本地构建与测试

### 环境要求
- **JDK**：Java 17 或 Java 21（Android Studio 内置 JBR 即可）
- **Android SDK**：`compileSdk = 36`，`targetSdk = 35`，`minSdk = 29`（Android 10+）

### 常用命令

```bash
# 1. 运行全部核心模块单元测试（覆盖排版引擎、颜色分组、PSD 读写、图像导出、工程包与网络）
./gradlew :core:model:test :core:layout:test :core:psd:testDebugUnitTest :core:image:testDebugUnitTest :core:project:testDebugUnitTest :core:network:testDebugUnitTest

# 2. 编译 Debug 安装包
./gradlew :app:assembleDebug

# 3. 编译 R8 压缩裁剪后的 Release 安装包
./gradlew :app:assembleRelease
```

> **签名提示**：为方便开源社区零配置直接克隆编译，`app/build.gradle.kts` 默认使用本机 Debug 签名配置，仓库内不含任何私有发布密钥。如需分发自有独立签名包，请在本地配置专属 `signingConfigs`（不要将 `.jks` / `.keystore` / `key.properties` 提交至版本库）。

---

## 延伸技术文档

- [01 架构设计与依赖规范](docs/01_ARCHITECTURE.md)
- [02 排版引擎与数学模型](docs/02_LAYOUT_ENGINE_SPEC.md)
- [03 PSD 二进制解析与模式 A/B/C](docs/03_PSD_PARSER_SPEC.md)
- [04 多风格 DesignSystem 与底栏适配](docs/04_DESIGN_SYSTEM_SPEC.md)
- [05 远端更新与公告 HTTP 接口契约](docs/05_API_SPEC.md)
- [06 远端推送与热更新接入指南](docs/06_PUSH_AND_UPDATE_GUIDE.md)
- [参考服务端部署说明](server-reference/README.md)
- [参与贡献指南](CONTRIBUTING.md)

---

## 开源协议（License）

本项目依据 **[GNU General Public License v3.0 (GPL-3.0)](LICENSE)** 开源发布。

- **你可以**：自由学习、使用、修改源码、二次开发与分发。
- **你必须**：保留原作者版权声明；任何基于本项目修改、换皮或二次分发的衍生作品，**必须同样以 GPL-3.0 协议完整公开源代码**，禁止闭源打包分发或闭源商业售卖。
- **补充许可说明（GPL-3.0 第 7 条）**：作为 GPL-3.0 的附加许可，允许将本程序源码与 Android 平台组件及 Google ML Kit SDK（`com.google.mlkit:face-detection`）链接编译并随应用分发。
- **品牌与发布源说明**：`璃瞳 · LumiIris Studio` 官方安装包仅由本仓库作者在本仓库 [Releases](https://github.com/SuRanHF/lumiiris-studio/releases) 发布；二次修改分发时请使用独立的应用名称与包名（`applicationId`），避免与官方更新渠道混淆。
