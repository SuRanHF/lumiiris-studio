# 06. 远端推送与检查更新接入指南

## 1. 当前已完整落地的两级机制
1. **App 内推送与远端资源同步 (`InAppPushAndResourceManager`)**
   - 启动时自动检查更新与拉取最新公告列表。
   - 高优启动公告自动弹窗（用户点击关闭后持久化防打扰）；设置页可随时浏览全部公告与一键下载远端高光 PNG 素材。
2. **后台定时轮询系统通知桥接 (`PushSyncWorker` + `SystemNotificationHelper`)**
   - 已创建 3 个 Android 通知渠道（`iriscraft_updates`、`iriscraft_notices`、`iriscraft_resources`）并兼容 Android 13+ `POST_NOTIFICATIONS` 动态权限申请。
   - 在尚未开通第三方厂商推送控制台之前，通过 `WorkManager` 每 6 小时连接网络同步 `/api/v1/notices`，发现未读高优消息即主动发送真实手机状态栏通知。

## 2. 后续开通阿里云移动推送 (EMAS) / 厂商通道接入步骤
当你在阿里云控制台开通 **EMAS 移动推送**（并按需申请小米/华为/OPPO/vivo 厂商通道）后，按以下 3 步无痛接入：
1. 在 `gradle/libs.versions.toml` 与 `:core:push/build.gradle.kts` 添加阿里云 Maven 仓库与 `com.aliyun.ams:alicloud-android-push` 依赖（以及对应厂商辅助通道依赖）。
2. 在 `:core:push/SystemPushManager.kt` 的 `AliyunEmasPushAdapter` 中补全 `PushServiceFactory.init(context)`、`register(...)` 与 `bindAccount(...)`，并传入真实 `appKey` / `appSecret`（建议置于 `local.properties` / `BuildConfig` 注入，勿明文提交 Git）。
3. 编写 `MessageReceiver` 继承阿里云 `com.alibaba.sdk.android.push.MessageReceiver`，收到推送回调后直接调用 `SystemNotificationHelper.showSystemNotification(...)` 或转发给事件总线即可与现有通知渠道完全复用。

## 3. APK 自更新注意事项
- 阿里云上架更新包后，务必保持新版本 APK 与手机当前已安装版本使用**同一签名证书（Keystore）**且 `versionCode` 严格递增，否则 Android 系统安装器会提示签名冲突无法覆盖安装。
- `app/src/main/AndroidManifest.xml` 中已配置 `REQUEST_INSTALL_PACKAGES` 权限与 `FileProvider`（`${applicationId}.fileprovider`）。首次安装时若用户未开启“允许安装未知应用”，`UpdateManager` 会自动跳转至系统授权页面。
- 生产环境建议为阿里云服务器配置 HTTPS（Nginx + Let's Encrypt 或阿里云免费 SSL 证书），随后可将 `AndroidManifest.xml` 中的 `android:usesCleartextTraffic="true"` 改为 `false`。
