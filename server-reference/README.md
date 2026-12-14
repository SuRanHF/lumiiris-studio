# 自建更新与公告参考服务端部署说明（可选）

> **提示**：开源主仓库 [`SuRanHF/lumiiris-studio`](https://github.com/SuRanHF/lumiiris-studio) 默认使用零后端的 GitHub + jsDelivr CDN 静态清单更新。如果你希望部署自有服务器（如阿里云 ECS / OSS 或内网服务），可使用本目录提供的两种零门槛方案配合 App 的「检查更新 + 远端公告 + 素材包下发」运行。

## 方式一：Python FastAPI（适合需要动态扩写接口 / 管理后台）
```bash
cd server-reference
python -m venv .venv
source .venv/bin/activate
pip install -r requirements.txt
uvicorn app:app --host 0.0.0.0 --port 8080
```
- 放行服务器安全组 TCP `8080` 端口（或前置 Nginx 反向代理配 HTTPS `443`）。
- 打包新的签名 `.apk` 后放入 `server-reference/uploads/`，使用 `sha256sum LumiIris-v2.1.9.apk` 算出哈希并更新 `data/version.json` 即可。

## 方式二：纯静态 Nginx / 对象存储 OSS（最省资源，无需运行 Python）
直接把 `data/*.json` 与 `uploads/*` 上传到服务器目录 `/var/www/lumiiris`（或 OSS Bucket），参考 `nginx.conf.example` 配置路由即可。
