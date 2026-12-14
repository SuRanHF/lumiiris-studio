# 06. 发布通道、热更新与远端推送接入指南

## 1. 开源单仓发布体系（当前默认架构）
自 `v2.1.9` 起，**璃瞳 · LumiIris Studio** 采用「正式版开源主仓库合一 + 测试版独立仓库」双通道结构：

| 通道 | 托管仓库 | 作用与拉取链路 |
| :--- | :--- | :--- |
| **官方正式版（默认）** | [`SuRanHF/lumiiris-studio`](https://github.com/SuRanHF/lumiiris-studio) | 源码、GitHub Releases（APK）、根目录 `version.json` / `notices.json` / `resources.json` 合一托管；App 优先经 **jsDelivr CDN** 国内加速拉取，自动回退 GitHub Raw / Releases API 与备用加速/网盘直链。 |
| **内部测试版** | [`SuRanHF/lumiiris-test-releases`](https://github.com/SuRanHF/lumiiris-test-releases) | 独立托管高频日常预览构建与预发布（Pre-release），避免刷屏打扰开源主仓库 Star/Watch 用户；支持 Gitee → jsDelivr → GitHub 回退。 |

### 发布新正式版标准流程
1. 在 `app/build.gradle.kts` 同步递增 `versionCode`（+1）与 `versionName`（常规迭代 +0.01）。
2. 运行全量 6 模块单元测试并编译 `:app:assembleRelease`，计算 APK 精确字节数与小写 SHA-256。
3. 更新仓库根目录的 `version.json`、`notices.json` 与 `README.md` 版本徽章，提交并推送至 `master`。
4. 在 `SuRanHF/lumiiris-studio` 创建对应 Tag 的 GitHub Release（标记 `Latest`）并上传签名 `LumiIris-vX.Y.Z.apk`。
5. 触发 jsDelivr 缓存刷新（`https://purge.jsdelivr.net/gh/SuRanHF/lumiiris-studio@master/version.json` 与 `notices.json`）并验证 APK 直链 `HEAD HTTP 200` 与 `Content-Length` 精确一致。

## 2. 应用内通知与后台定时同步机制
1. **App 内公告与素材包同步（`InAppPushAndResourceManager`）**：
   - 启动时自动检查版本更新并拉取最新公告列表；高优启动公告自动弹窗（关闭后持久化 `dismissedNoticeIds` 防打扰）。
2. **后台轮询系统通知桥接（`PushSyncWorker` + `SystemNotificationHelper`）**：
   - 已创建 3 个 Android 通知渠道（`iriscraft_updates`、`iriscraft_notices`、`iriscraft_resources`），兼容 Android 13+ `POST_NOTIFICATIONS` 动态权限。
   - 通过 `WorkManager` 每 6 小时在联网状态下同步公告，发现未读 `HIGH` / `URGENT` 公告即发送真实系统状态栏通知。

## 3. 可选：接入阿里云移动推送 (EMAS) / 厂商通道
如需替换轮询为真机实时推送，可按 `SystemPushProvider` SPI 扩展，**不要把私有 SDK 密钥硬编码进开源主构建**：
1. 在 `gradle/libs.versions.toml` 与 `:core:push/build.gradle.kts` 按需引入推送 SDK 依赖。
2. 在 `:core:push/SystemPushManager.kt` 实现 `SystemPushProvider` 并通过 `local.properties` / `BuildConfig` 注入密钥。
3. 推送回调直接复用 `SystemNotificationHelper.showSystemNotification(...)` 即可。

## 4. APK 自更新签名注意事项
- 新版本 APK 必须与已安装版本使用**同一签名证书（Keystore）**且 `versionCode` 严格递增，否则 Android 系统安装器会报签名冲突无法覆盖升级。
- `app/src/main/AndroidManifest.xml` 已声明 `REQUEST_INSTALL_PACKAGES` 与 `${applicationId}.fileprovider`；首次安装未授权限时 `UpdateManager` 会自动跳转系统授权页。
- 开源社区二次编译分发时，请修改 `applicationId` 并配置独立签名与独立更新源，避免与官方包冲突。
