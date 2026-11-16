# 阿里云参考服务端部署说明

这里提供 **两种零门槛部署方式**，任选一种放上你的阿里云 ECS 或 OSS 即可配合 App 的「检查更新 + 远端公告 + 素材包下发」运行：

## 方式一：Python FastAPI（适合需要动态扩写接口/管理后台）
```bash
cd server-reference
python -m venv .venv
source .venv/bin/activate
pip install -r requirements.txt
uvicorn app:app --host 0.0.0.0 --port 8080
```
- 放行阿里云安全组 TCP `8080` 端口（或前置 Nginx 反向代理配 HTTPS `443`）。
- 打包新的签名 `.apk` 后放入 `server-reference/uploads/`，使用 `sha256sum IrisCraft-v1.1.0.apk` 算出哈希并更新 `data/version.json` 即可。

## 方式二：纯静态 Nginx / 阿里云 OSS（最省资源，无需运行 Python）
直接把 `data/*.json` 与 `uploads/*` 上传到服务器目录 `/var/www/iriscraft`，参考 `nginx.conf.example` 配置路由即可。
