# 05. 应用更新、公告与远端资源接口契约 (`API_SPEC`)

实现客户端：`:core:network/RemoteApiClient.kt`
自建参考服务端（可选）：`server-reference/app.py`（Python FastAPI）或 `server-reference/nginx.conf.example`（纯静态 Nginx / OSS）

## 1. 支持的三类更新源模式
客户端在底部 **「设置」→ 开发者模式** 中配置 `serverBaseUrl`，`RemoteApiClient` 按地址类型自动路由：

1. **开源主仓库单仓双分支模式（官方默认，推荐）**
   - 官方正式版默认指向开源主仓库 `master` 分支：`https://github.com/SuRanHF/lumiiris-studio`
   - 滚动测试版默认指向开源主仓库 `dev` 分支：`https://github.com/SuRanHF/lumiiris-studio/tree/dev`
   - 拉取优先级：**jsDelivr CDN**（`https://cdn.jsdelivr.net/gh/{owner}/{repo}@{branch}/{file}`）→ **GitHub Raw**（`https://raw.githubusercontent.com/{owner}/{repo}/{branch}/{file}`）→ **GitHub Releases API**（正式版 `/releases/latest`，测试版 `/releases/tags/beta-latest`）。
   - 老版本（`v2.0.12 ~ v2.1.9`）保存的旧源 `lumiiris-releases` / `lumiiris-test-releases` 在升级后由 `RemoteApiClient.migrateLegacyServerUrl()` 自动迁移至主仓库对应分支。
2. **自定义 Gitee / GitHub 镜像仓库模式**
   - 也支持任意自定义 Gitee / GitHub 仓库地址。
3. **自建 HTTP REST API / 静态 JSON 模式（可选）**
   - 直接填入静态 `.json` 地址，或自建域名/公网 IP（如 `https://api.yourdomain.com`），按下方 REST 路径请求 `GET` + `application/json`（UTF-8）。

---

## 2. 检查应用更新清单（`version.json` / `GET {baseUrl}/api/v1/app/version`）
```json
{
  "versionCode": 42,
  "versionName": "2.1.9",
  "minSupportedVersionCode": 1,
  "forceUpdate": false,
  "changelog": "璃瞳 LumiIris v2.1.9 正式版更新说明...",
  "apkUrl": "https://github.com/SuRanHF/lumiiris-studio/releases/download/v2.1.9/LumiIris-v2.1.9.apk",
  "fallbackApkUrl": "https://ghfast.top/https://github.com/SuRanHF/lumiiris-studio/releases/download/v2.1.9/LumiIris-v2.1.9.apk",
  "externalPageUrl": "https://cloud.189.cn/web/share?code=NRfquinUjm6r",
  "accessCode": "9tv6",
  "sha256": "098a0f35a93914ca7266c2de65c74c94e0d070027e9da19f7008b2a243ae8e01",
  "fileSizeBytes": 25972570,
  "publishedAt": "2026-12-14T15:50:00+08:00"
}
```
- **字段规则**：
  - `versionCode`：严格递增整数，大于本地 `BuildConfig.VERSION_CODE` 时触发更新提示。
  - `forceUpdate` 或 `localVersionCode < minSupportedVersionCode`：触发强制更新弹窗。
  - `apkUrl` / `fallbackApkUrl`：主下载直链与国内加速镜像直链；下载流自动校验 APK ZIP 魔数（`PK`）防止劫持 HTML 页误装。
  - `externalPageUrl` / `accessCode`：可选网盘备用下载页与访问码。
  - `sha256`：非空时下载完成强制校验 SHA-256，不一致自动删除并报错。

---

## 3. 远端公告 / App 内推送清单（`notices.json` / `GET {baseUrl}/api/v1/notices`）
```json
{
  "notices": [
    {
      "id": "release_219",
      "title": "璃瞳 v2.1.9 正式版上线",
      "body": "可在【设置 → 立即检查更新】升级至最新正式版。",
      "priority": "HIGH",
      "actionLabel": "我知道了",
      "actionUrl": null,
      "showAsModalOnStartup": true,
      "publishedAt": "2026-12-14T15:50:00+08:00",
      "expiresAt": null
    }
  ]
}
```
- **字段规则**：
  - `priority`：`LOW` | `NORMAL` | `HIGH` | `URGENT`。后台 `PushSyncWorker` 轮询到未关闭的 `HIGH` / `URGENT` 公告时自动发送系统通知栏提醒。
  - `showAsModalOnStartup`：为 `true` 时在启动后弹出居中公告，用户关闭后记录 `id` 至 `dismissedNoticeIds` 避免重复弹窗。

---

## 4. 远端素材包 / 高光模板清单（`resources.json` / `GET {baseUrl}/api/v1/resources`）
```json
{
  "resources": [
    {
      "id": "starry_glow_pack_01",
      "name": "碎钻流光高光叠加层",
      "type": "HIGHLIGHT_OVERLAY",
      "description": "透明通道 1024px PNG，适合 12~18mm BJD 眼珠叠加预览",
      "version": 1,
      "downloadUrl": "https://example.com/overlays/starry_glow.png",
      "previewUrl": null,
      "sha256": "",
      "fileSizeBytes": 245760
    }
  ]
}
```
- **字段规则**：
  - `type`：`HIGHLIGHT_OVERLAY`（下载至 `filesDir/remote_overlays/{id}.png`，自动出现在眼珠编辑弹窗高光列表中）或 `TEMPLATE`（排版参数预设 JSON）。
