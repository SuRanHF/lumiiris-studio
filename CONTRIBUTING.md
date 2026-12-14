# 参与贡献（Contributing to LumiIris Studio）

感谢你关注 **璃瞳 · LumiIris Studio**！欢迎任何围绕 BJD 眼珠排版算法、PSD 解析、色彩还原、试戴室与 UI 体验的 Issue 与 Pull Request。

## 开源协议须知

本项目采用 **GNU General Public License v3.0 (GPL-3.0)** 开源协议。提交 PR 即表示你同意你的贡献以同一 GPL-3.0 协议向社区发布。

## 开发环境要求

- **Android Studio**：建议最新版（自带 JBR 21）
- **JDK**：Java 17 或 Java 21
- **Android SDK**：`compileSdk = 36`、`targetSdk = 35`、`minSdk = 29`（Android 10+）

## 架构与代码规范

在修改代码前，请先阅读仓库根目录的 [AGENTS.md](AGENTS.md) 与 [docs/01_ARCHITECTURE.md](docs/01_ARCHITECTURE.md)，确保遵循以下核心不变量：

1. **严格模块边界**：
   - `:core:model` 与 `:core:layout` 保持纯 Kotlin JVM（禁止引入任何 Android SDK 依赖），确保核心排版算法可直接脱离真机运行 JUnit 单测。
   - `:core:psd` 中的二进制解析器与写入器保持纯 Kotlin，Android `Bitmap` 桥接仅放在 `PsdAndroidDecoder` / `PsdAndroidExporter`。
2. **物理尺寸单位不变量**：所有排版计算与持久化字段一律以 **毫米（mm）** 为内部规范单位，禁止把屏幕 `dp` 或预览 `px` 存入 `LayoutConfig` / `PlacedEyeItem`。
3. **PDF 防缩放原则**：打印用 PDF 坐标与尺寸必须通过 `UnitConverter.mmToPt()`（`1 inch = 72 pt`）换算，确保打印店 100% 实寸输出。
4. **多风格组件门面**：新增基础 UI 控件请优先在 `:core:designsystem` 的 `StudioPrimitives.kt` 扩展，统一适配 Cupertino / Miuix / Liquid Glass / Material 3 Expressive。

## 提交前本地验证

请在提交 PR 前至少确保以下测试与编译全部通过：

```bash
# 运行全部核心模块单元测试
./gradlew :core:model:test :core:layout:test :core:psd:testDebugUnitTest :core:image:testDebugUnitTest :core:project:testDebugUnitTest :core:network:testDebugUnitTest

# 验证 Debug APK 编译
./gradlew :app:assembleDebug
```

## 问题反馈（Issue）

提交 Bug 反馈时，欢迎附上：
- 手机型号、Android 系统版本与 App 版本号
- 复现步骤（如导入格式 PNG/PSD、纸张尺寸、眼珠尺寸、排版模式）
- 应用内「设置 → 导出纯文本诊断日志」生成的脱敏错误日志（不含任何个人素材图片）
