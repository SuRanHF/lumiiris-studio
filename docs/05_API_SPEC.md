# 05. 阿里云服务端 HTTP 接口契约 (`API_SPEC`)

实现客户端：`:core:network/RemoteApiClient.kt`
服务端参考实现：`server-reference/app.py`（或纯静态 Nginx `server-reference/nginx.conf.example`）

客户端在「风格与推送」设置中配置 `serverBaseUrl`（例如 `https://api.yourdomain.com` 或 `http://<阿里云ECS公网IP>:8080`），所有接口均为标准 `GET` + `application/json`（UTF-8），**既可用 Python/Node/Go 动态提供，也可直接把三个 JSON 文件丢进阿里云 OSS + CDN 零后端运行**。

---

## 1. 检查应用更新接口
- **Endpoint**: `GET {baseUrl}/api/v1/app/version`
- **响应体 (`AppVersionInfo`)**:
```json
{
  "versionCode": 2,
  "versionName": "1.1.0",
  "minSupportedVersionCode": 1,
  "forceUpdate": false,
  "changelog": "1. 优化 14mm 错位蜂窝算法\n2. 新增 3 款玻璃高光预设",
  "apkUrl": "https://your-bucket.oss-cn-hangzhou.aliyuncs.com/releases/IrisCraft-v1.1.0.apk",
  "sha256": "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
  "fileSizeBytes": 18452310,
  "publishedAt": "2026-11-16T22:00:00+08:00"
}
```
- **字段规则**：
  - `versionCode`：严格整数，客户端对比 `BuildConfig.VERSION_CODE`，大于本地即提示更新。
  - `forceUpdate` 或 `localVersionCode < minSupportedVersionCode`：均触发强制更新弹窗（隐藏“稍后”按钮）。
  - `sha256`：小写/大写十六进制均可，留空 `""` 时跳过校验，非空时客户端下载完成强制校验一致性。

---

## 2. 远端公告 / App 内推送接口
- **Endpoint**: `GET {baseUrl}/api/v1/notices`
- **响应体 (`NoticesResponseEnvelope`)**:
```json
{
  "notices": [
    {
      "id": "notice_20261116_01",
      "title": "新版本及高光素材包已上线",
      "body": "可在【风格与推送】页一键同步全新水润星星高光叠加图。",
      "priority": "HIGH",
      "actionLabel": "我知道了",
      "actionUrl": null,
      "showAsModalOnStartup": true,
      "publishedAt": "2026-11-16T20:00:00+08:00",
      "expiresAt": null
    }
  ]
}
```
- **字段规则**：
  - `priority`：`LOW` | `NORMAL` | `HIGH` | `URGENT`。后台 `PushSyncWorker` 轮询到尚未被用户关闭且级别为 `HIGH` / `URGENT` 的公告时，自动触发系统通知栏提醒。
  - `showAsModalOnStartup`：为 `true` 时在用户下次打开 App 时弹出居中公告弹窗，用户关闭后记录 `id` 到本地 `dismissedNoticeIds` 不再重复弹窗。

---

## 3. 远端素材包 / 高光模板下发接口
- **Endpoint**: `GET {baseUrl}/api/v1/resources`
- **响应体 (`ResourcesResponseEnvelope`)**:
```json
{
  "resources": [
    {
      "id": "starry_glow_pack_01",
      "name": "碎钻流光高光叠加层",
      "type": "HIGHLIGHT_OVERLAY",
      "description": "透明通道 1024px PNG，适合 12~18mm BJD 眼珠叠加预览",
      "version": 1,
      "downloadUrl": "https://your-bucket.oss-cn-hangzhou.aliyuncs.com/overlays/starry_glow.png",
      "previewUrl": null,
      "sha256": "",
      "fileSizeBytes": 245760
    }
  ]
}
```
- **字段规则**：
  - `type`：`HIGHLIGHT_OVERLAY`（下载至 `filesDir/remote_overlays/{id}.png`，立即自动出现在眼珠编辑弹窗的“叠加高光/美瞳模板”下拉列表中）或 `TEMPLATE`（排版参数预设 JSON）。
