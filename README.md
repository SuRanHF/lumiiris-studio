# 瞳排工坊 (IrisCraft Studio) — BJD 眼珠排版 Android 应用

专为 BJD 娃娘与眼珠手作师打造的 **高自由度眼珠排版与展示图工具**，采用 **Kotlin + Jetpack Compose 多模块架构**，原生支持手机竖屏与平板横屏自适应工作台。

## 核心能力总览
1. **双工作模式一键切换**：
   - **打印生产模式**：支持 A4/A5/A3/B5/6寸相纸/刻字机贴纸/自定义画布、`mm/cm/px` 自由切换、标准网格 vs **错位蜂窝省纸排法**、单颗与**左右成对**模式（可设成对内距与右眼镜像）、横纵宽距调节、自动分页开关、排后单颗拖拽微调与替换。
   - **展示色卡模式**：九宫格色卡 / 色号图鉴表 / 电商长详情图，自由调节圆角、阴影、款号/直径角标与防盗水印。
2. **BJD 专业辅助与修图**：
   - 内置 6mm~24mm 常见娃眼规格预设（附 OB11/6分/4分/3分参考）、外径与虹膜占比双参考环、**玻璃/滴胶折射放大补偿**、裁切圆框（实/虚线）、圆心十字准星、出血位、底部校色测试条。
   - **一稿多色裂变**：单张眼珠调色（H/S/L/对比度）+ 一键衍生 4~12 个配色并自动入版。
   - **素材前处理**：白底一键透明去背、自动圆形裁切、6 款内置高光/美瞳外圈叠加（并支持远端扩展下载）。
3. **全格式与深度 PSD 解析**：
   - 支持 PNG（含透明通道）/ JPG / WebP / BMP / HEIC。
   - 纯 Kotlin 实现 Adobe `8BPS` 二进制解析器，支持 **模式 A（合并成品图）**、**模式 B（图层显隐与透明度调控合成）**、**模式 C（将多图层组 PSD 一键拆分为多颗独立眼珠批量导入）**。
4. **多种现代 UI 风格随时切换 + 悬浮底栏**：
   - 默认 **Cupertino 极简果味**，可在设置里实时切换 **Miuix 澎湃风**、**Liquid Glass 液态玻璃（Backdrop + Haze）**、**Material 3 Expressive**，全部统一使用**悬浮胶囊底栏**，并支持浅色/暗房专业深色模式。
5. **阿里云远端更新与推送体系**：
   - 应用内检查更新 + SHA-256 校验 + APK 自动下载拉起系统安装。
   - App 内公告与远端高光素材包下发 + WorkManager 后台轮询通知栏提醒 + 预留 `SystemPushProvider` SPI 方便后续无缝接阿里云移动推送（EMAS）。

## 目录结构
```text
├── app/                # 应用入口、AppContainer、MainActivity、悬浮导航壳
├── core/
│   ├── model/          # 纯 Kotlin 领域模型、单位换算、纸张与娃眼预设
│   ├── layout/         # PrintLayoutEngine & ShowcaseLayoutEngine（含单测）
│   ├── psd/            # Adobe PSD/PSB 二进制解析器 & 图层合成/拆组（含单测）
│   ├── image/          # 图像导入、色彩矩阵、去白底、高光、PNG/PDF/Print 导出
│   ├── network/        # OkHttp HTTP 客户端与 DataStore 偏好设置
│   ├── update/         # 版本检查、SHA-256 校验、FileProvider APK 自更新
│   ├── push/           # App 内通知、资源同步、WorkManager 桥接、Push SPI
│   ├── project/        # 工程草稿与参数预设持久化
│   └── designsystem/   # 多风格 UI 适配层（Cupertino/Miuix/LiquidGlass/M3E）
├── feature/
│   ├── workspace/      # 排版工作台（平板三栏 / 手机紧凑自适应）
│   ├── showcase/       # 展示色卡编辑与实时预览
│   └── settings/       # 风格切换、阿里云配置、更新与推送中心
├── docs/               # 完整架构文档、算法说明与 HTTP 接口契约
└── server-reference/   # 可直接部署到阿里云的 Python FastAPI & Nginx 参考服务端
```

详细接口约定、算法细节与服务端部署方法，请查看 [`docs/`](docs/) 与 [`server-reference/README.md`](server-reference/README.md)。
