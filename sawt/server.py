"""FastAPI Web UI + REST API + OpenAI Whisper-compatible endpoint for Sawt Studio."""

from __future__ import annotations

import argparse
import os
import shutil
import tempfile
import threading
import time
import urllib.parse
import uuid
import webbrowser
from pathlib import Path
from typing import Any

from fastapi import FastAPI, File, Form, HTTPException, UploadFile
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import FileResponse, HTMLResponse, PlainTextResponse, Response
from fastapi.staticfiles import StaticFiles

from sawt import __version__
from sawt.engine import ENGINE
from sawt.formatters import to_json, to_srt, to_txt, to_vtt
from sawt.models import (
    SUPPORTED_LANGUAGES,
    check_cached_models,
    detect_hardware,
    resolve_model_spec,
)

ROOT_DIR = Path(__file__).resolve().parent.parent
WEB_DIR = ROOT_DIR / "web"
UPLOAD_DIR = Path(tempfile.gettempdir()) / "sawt_studio_uploads"
UPLOAD_DIR.mkdir(parents=True, exist_ok=True)

app = FastAPI(title="Sawt Studio — Cohere Transcribe 2.0", version=__version__)
app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_methods=["*"],
    allow_headers=["*"],
)

if WEB_DIR.exists():
    app.mount("/static", StaticFiles(directory=str(WEB_DIR)), name="static")

_JOBS_LOCK = threading.Lock()
_JOBS: dict[str, dict[str, Any]] = {}
_MODEL_LOAD_STATE: dict[str, Any] = {
    "status": "idle",
    "model": None,
    "message_ar": "",
    "message_en": "",
    "error": None,
}


def _safe_filename(name: str, fallback: str = "audio.wav") -> str:
    base = Path(name or fallback).name
    cleaned = "".join(ch if ch.isalnum() or ch in "._- " else "_" for ch in base).strip()
    return cleaned or fallback


def _run_job(job_id: str) -> None:
    with _JOBS_LOCK:
        job = _JOBS.get(job_id)
        if not job:
            return
        job["status"] = "running"
        job["progress"] = 2.0
        audio_path = job["audio_path"]
        params = job["params"]

    def on_progress(pct: float, msg_ar: str, msg_en: str, partial_text: str) -> None:
        with _JOBS_LOCK:
            j = _JOBS.get(job_id)
            if j:
                j["progress"] = pct
                j["stage_ar"] = msg_ar
                j["stage_en"] = msg_en
                if partial_text:
                    j["partial_text"] = partial_text

    try:
        result = ENGINE.transcribe_file(
            file_path=audio_path,
            model_key=params["model"],
            language=params["language"],
            mode=params["mode"],
            word_timestamps=params["word_timestamps"],
            engine=params["engine"],
            gguf_url=params["gguf_url"],
            on_progress=on_progress,
        )
        with _JOBS_LOCK:
            j = _JOBS.get(job_id)
            if j:
                j["status"] = "completed"
                j["progress"] = 100.0
                j["result"] = result
                j["finished_at"] = time.time()
    except Exception as exc:
        with _JOBS_LOCK:
            j = _JOBS.get(job_id)
            if j:
                j["status"] = "failed"
                j["error"] = str(exc)
                j["finished_at"] = time.time()


@app.get("/", response_class=HTMLResponse)
def index() -> HTMLResponse:
    index_file = WEB_DIR / "index.html"
    if not index_file.exists():
        raise HTTPException(status_code=404, detail="Web UI assets not found.")
    return HTMLResponse(index_file.read_text(encoding="utf-8"))


@app.get("/assets/{file_path:path}")
def serve_web_asset(file_path: str) -> FileResponse:
    assets_root = (WEB_DIR / "assets").resolve()
    try:
        target = (assets_root / file_path).resolve()
    except (ValueError, OSError):
        raise HTTPException(status_code=404, detail="Asset not found.") from None
    if not target.is_relative_to(assets_root) or not target.is_file():
        raise HTTPException(status_code=404, detail="Asset not found.")
    return FileResponse(target)


@app.get("/sample/{file_path:path}")
def serve_sample_asset(file_path: str) -> FileResponse:
    sample_root = (WEB_DIR / "sample").resolve()
    try:
        target = (sample_root / file_path).resolve()
    except (ValueError, OSError):
        raise HTTPException(status_code=404, detail="Sample not found.") from None
    if not target.is_relative_to(sample_root) or not target.is_file():
        raise HTTPException(status_code=404, detail="Sample not found.")
    return FileResponse(target)


@app.get("/brand/{file_path:path}")
def serve_brand_asset(file_path: str) -> FileResponse:
    brand_root = (WEB_DIR / "brand").resolve()
    try:
        target = (brand_root / file_path).resolve()
    except (ValueError, OSError):
        raise HTTPException(status_code=404, detail="Brand asset not found.") from None
    if not target.is_relative_to(brand_root) or not target.is_file():
        raise HTTPException(status_code=404, detail="Brand asset not found.")
    return FileResponse(target)


@app.get("/api/system")
def get_system_info() -> dict[str, Any]:
    return {
        "version": __version__,
        "hardware": detect_hardware(),
        "engine": ENGINE.status,
        "model_load_state": dict(_MODEL_LOAD_STATE),
        "models": check_cached_models(),
        "languages": SUPPORTED_LANGUAGES,
    }


@app.post("/api/models/load")
def preload_model(model: str = Form("nano")) -> dict[str, Any]:
    spec = resolve_model_spec(model)
    if ENGINE.status["loaded_model"] == spec.id:
        return {"status": "ready", "model": spec.id}
    if _MODEL_LOAD_STATE["status"] == "loading":
        return {"status": "loading", "model": _MODEL_LOAD_STATE["model"]}

    _MODEL_LOAD_STATE.update(
        {
            "status": "loading",
            "model": spec.id,
            "message_ar": f"جاري تنزيل/تحميل {spec.name_ar}...",
            "message_en": f"Downloading/loading {spec.name_en}...",
            "error": None,
        }
    )

    def worker() -> None:
        try:
            ENGINE.load_model(spec.id)
            _MODEL_LOAD_STATE.update(
                {
                    "status": "ready",
                    "model": spec.id,
                    "message_ar": "النموذج جاهز للعمل!",
                    "message_en": "Model ready!",
                    "error": None,
                }
            )
        except Exception as exc:
            _MODEL_LOAD_STATE.update(
                {
                    "status": "error",
                    "model": spec.id,
                    "message_ar": "تعذر تحميل النموذج",
                    "message_en": "Failed to load model",
                    "error": str(exc),
                }
            )

    threading.Thread(target=worker, daemon=True).start()
    return {"status": "loading", "model": spec.id}


@app.post("/api/transcribe")
async def start_transcription(
    file: UploadFile = File(...),
    model: str = Form("nano"),
    language: str = Form("auto"),
    mode: str = Form("verbatim"),
    word_timestamps: bool = Form(True),
    engine: str = Form("transformers"),
    gguf_url: str = Form("http://127.0.0.1:8080"),
) -> dict[str, Any]:
    job_id = uuid.uuid4().hex[:12]
    orig_name = _safe_filename(file.filename or "recording.webm")
    suffix = Path(orig_name).suffix or ".wav"
    dest = UPLOAD_DIR / f"{job_id}{suffix}"

    with open(dest, "wb") as out:
        while True:
            chunk = await file.read(1024 * 1024)
            if not chunk:
                break
            out.write(chunk)

    spec = resolve_model_spec(model)
    job = {
        "id": job_id,
        "filename": orig_name,
        "audio_path": str(dest),
        "status": "queued",
        "progress": 0.0,
        "stage_ar": "في قائمة الانتظار...",
        "stage_en": "Queued...",
        "partial_text": "",
        "error": None,
        "result": None,
        "created_at": time.time(),
        "finished_at": None,
        "params": {
            "model": spec.id,
            "language": language,
            "mode": mode,
            "word_timestamps": word_timestamps,
            "engine": engine,
            "gguf_url": gguf_url,
        },
    }
    with _JOBS_LOCK:
        _JOBS[job_id] = job

    threading.Thread(target=_run_job, args=(job_id,), daemon=True).start()
    return {"id": job_id, "status": "queued", "filename": orig_name}


@app.get("/api/jobs")
def list_jobs() -> list[dict[str, Any]]:
    with _JOBS_LOCK:
        items = []
        for j in sorted(_JOBS.values(), key=lambda x: x["created_at"], reverse=True):
            item = {k: v for k, v in j.items() if k != "audio_path"}
            item["duration_sec"] = j["result"]["duration_sec"] if j["result"] else None
            item["preview"] = j["result"]["text"][:100] if j["result"] else j["partial_text"][:100]
            items.append(item)
        return items


@app.get("/api/jobs/{job_id}")
def get_job(job_id: str) -> dict[str, Any]:
    with _JOBS_LOCK:
        j = _JOBS.get(job_id)
        if not j:
            raise HTTPException(status_code=404, detail="Job not found.")
        return {k: v for k, v in j.items() if k != "audio_path"}


@app.get("/api/jobs/{job_id}/audio")
def get_job_audio(job_id: str) -> FileResponse:
    with _JOBS_LOCK:
        j = _JOBS.get(job_id)
        if not j or not os.path.exists(j["audio_path"]):
            raise HTTPException(status_code=404, detail="Audio file not found.")
        path = j["audio_path"]
        fname = j["filename"]
    return FileResponse(path, filename=fname)


@app.get("/api/jobs/{job_id}/export/{fmt}")
def export_job(job_id: str, fmt: str) -> Response:
    with _JOBS_LOCK:
        j = _JOBS.get(job_id)
        if not j or not j.get("result"):
            raise HTTPException(status_code=404, detail="Completed transcription not found.")
        res = j["result"]
        stem = Path(j["filename"]).stem

    fmt_low = fmt.lower()
    if fmt_low == "txt":
        body, mime, ext = to_txt(res), "text/plain; charset=utf-8", "txt"
    elif fmt_low == "srt":
        body, mime, ext = to_srt(res), "application/x-subrip; charset=utf-8", "srt"
    elif fmt_low == "vtt":
        body, mime, ext = to_vtt(res), "text/vtt; charset=utf-8", "vtt"
    elif fmt_low == "json":
        body, mime, ext = to_json(res), "application/json; charset=utf-8", "json"
    else:
        raise HTTPException(status_code=400, detail="Unsupported format. Use txt, srt, vtt, or json.")

    encoded_name = urllib.parse.quote(f"{stem}.{ext}")
    return Response(
        content=body.encode("utf-8"),
        media_type=mime,
        headers={"Content-Disposition": f"attachment; filename*=UTF-8''{encoded_name}"},
    )


@app.delete("/api/jobs/{job_id}")
def delete_job(job_id: str) -> dict[str, str]:
    with _JOBS_LOCK:
        j = _JOBS.pop(job_id, None)
    if not j:
        raise HTTPException(status_code=404, detail="Job not found.")
    try:
        if os.path.exists(j["audio_path"]):
            os.remove(j["audio_path"])
    except OSError:
        pass
    return {"deleted": job_id}


# --- OpenAI Whisper-Compatible Endpoint (/v1/audio/transcriptions) ---
@app.post("/v1/audio/transcriptions")
async def openai_transcriptions(
    file: UploadFile = File(...),
    model: str = Form("nano"),
    language: str = Form("auto"),
    response_format: str = Form("json"),
    prompt: str | None = Form(None),
) -> Any:
    """Drop-in OpenAI Whisper API compatible endpoint."""
    _ = prompt  # Cohere Transcribe 2.0 does not use free-form text prompts
    suffix = Path(file.filename or "audio.wav").suffix or ".wav"
    with tempfile.NamedTemporaryFile(suffix=suffix, delete=False) as tmp:
        tmp_path = tmp.name
        shutil.copyfileobj(file.file, tmp)

    try:
        want_ts = response_format in ("srt", "vtt", "verbose_json")
        result = ENGINE.transcribe_file(
            file_path=tmp_path,
            model_key=model,
            language=language or "auto",
            word_timestamps=want_ts,
        )
    finally:
        try:
            os.remove(tmp_path)
        except OSError:
            pass

    fmt = (response_format or "json").lower()
    if fmt == "text":
        return PlainTextResponse(result["text"])
    if fmt == "srt":
        return PlainTextResponse(to_srt(result), media_type="application/x-subrip; charset=utf-8")
    if fmt == "vtt":
        return PlainTextResponse(to_vtt(result), media_type="text/vtt; charset=utf-8")
    if fmt == "verbose_json":
        return {
            "task": "transcribe",
            "language": result["language"],
            "duration": result["duration_sec"],
            "text": result["text"],
            "segments": result["cues"],
            "words": result["words"],
        }
    return {"text": result["text"]}


def run_cli() -> None:
    import uvicorn

    parser = argparse.ArgumentParser(description="Launch Sawt Studio local Web UI & Whisper-compatible API")
    parser.add_argument("--host", default="127.0.0.1", help="Bind host (default: 127.0.0.1)")
    parser.add_argument("--port", type=int, default=7860, help="Bind port (default: 7860)")
    parser.add_argument("--open", action="store_true", help="Open Web UI automatically in default browser")
    parser.add_argument("--preload", default="", help="Optional model to preload on startup (nano or full)")
    args = parser.parse_args()

    if args.preload:
        threading.Thread(target=ENGINE.load_model, args=(args.preload,), daemon=True).start()

    if args.open:
        url = f"http://{args.host}:{args.port}"
        threading.Timer(1.2, lambda: webbrowser.open(url)).start()

    uvicorn.run(app, host=args.host, port=args.port, log_level="info")


if __name__ == "__main__":
    run_cli()
