from pathlib import Path
from fastapi import FastAPI, HTTPException
from fastapi.responses import FileResponse
import json

app = FastAPI(title="IrisCraft Aliyun Remote Server", version="1.0.0")

BASE_DIR = Path(__file__).resolve().parent
DATA_DIR = BASE_DIR / "data"
UPLOADS_DIR = BASE_DIR / "uploads"
UPLOADS_DIR.mkdir(exist_ok=True)


def read_json(filename: str) -> dict:
    path = DATA_DIR / filename
    if not path.exists():
        raise HTTPException(status_code=404, detail=f"Missing data file: {filename}")
    return json.loads(path.read_text(encoding="utf-8"))


@app.get("/health")
def health():
    return {"status": "ok"}


@app.get("/api/v1/app/version")
def get_latest_version():
    return read_json("version.json")


@app.get("/api/v1/notices")
def get_notices():
    return read_json("notices.json")


@app.get("/api/v1/resources")
def get_resources():
    return read_json("resources.json")


@app.get("/files/{file_path:path}")
def download_static_file(file_path: str):
    target = (UPLOADS_DIR / file_path).resolve()
    if not str(target).startswith(str(UPLOADS_DIR.resolve())) or not target.is_file():
        raise HTTPException(status_code=404, detail="File not found")
    return FileResponse(target)
