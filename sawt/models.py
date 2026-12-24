"""Model catalog, GGUF references, cache inspection, and hardware auto-detection."""

from __future__ import annotations

import os
import platform
import shutil
from dataclasses import asdict, dataclass
from typing import Any

import torch

SUPPORTED_LANGUAGES: list[dict[str, str]] = [
    {"code": "auto", "label_ar": "تحديد تلقائي للغة (Auto)", "label_en": "Auto-detect (14 languages)"},
    {"code": "ar", "label_ar": "العربية (فصحى واللهجات)", "label_en": "Arabic (MSA & Dialects)"},
    {"code": "en", "label_ar": "الإنجليزية (English)", "label_en": "English"},
    {"code": "fr", "label_ar": "الفرنسية (Français)", "label_en": "French"},
    {"code": "de", "label_ar": "الألمانية (Deutsch)", "label_en": "German"},
    {"code": "es", "label_ar": "الإسبانية (Español)", "label_en": "Spanish"},
    {"code": "it", "label_ar": "الإيطالية (Italiano)", "label_en": "Italian"},
    {"code": "pt", "label_ar": "البرتغالية (Português)", "label_en": "Portuguese"},
    {"code": "nl", "label_ar": "الهولندية (Nederlands)", "label_en": "Dutch"},
    {"code": "pl", "label_ar": "البولندية (Polski)", "label_en": "Polish"},
    {"code": "el", "label_ar": "اليونانية (Ελληνικά)", "label_en": "Greek"},
    {"code": "zh", "label_ar": "الصينية (中文)", "label_en": "Chinese (Mandarin)"},
    {"code": "ja", "label_ar": "اليابانية (日本語)", "label_en": "Japanese"},
    {"code": "ko", "label_ar": "الكورية (한국어)", "label_en": "Korean"},
    {"code": "vi", "label_ar": "الفيتنامية (Tiếng Việt)", "label_en": "Vietnamese"},
]

VALID_LANG_CODES = {item["code"] for item in SUPPORTED_LANGUAGES}


@dataclass(frozen=True)
class ModelSpec:
    id: str
    tier: str  # "mid" | "power"
    name_ar: str
    name_en: str
    subtitle_ar: str
    subtitle_en: str
    hf_repo: str
    params: str
    size_hf_gb: float
    min_vram_gb: float
    min_ram_gb: float
    gguf_llama_repo: str
    gguf_llama_cmd: str
    gguf_transcribe_repo: str
    gguf_q4_mb: int
    gguf_q8_mb: int


MODEL_CATALOG: dict[str, ModelSpec] = {
    "nano": ModelSpec(
        id="nano",
        tier="mid",
        name_ar="Transcribe 2.0 Nano (للكمبيوترات المتوسطة)",
        name_en="Transcribe 2.0 Nano (Mid-Range PCs)",
        subtitle_ar="450M · خفيف وسريع جداً على CPU وكروت الشاشة المتوسطة (4–8GB)",
        subtitle_en="450M · Fast on CPU, laptops & mid-range GPUs (4–8GB)",
        hf_repo="CohereLabs/cohere-transcribe-2.0-nano",
        params="450M",
        size_hf_gb=0.91,
        min_vram_gb=2.5,
        min_ram_gb=4.0,
        gguf_llama_repo="ggml-org/cohere-transcribe-2.0-nano-GGUF",
        gguf_llama_cmd="llama serve -hf ggml-org/cohere-transcribe-2.0-nano-GGUF",
        gguf_transcribe_repo="handy-computer/cohere-transcribe-2.0-nano-gguf",
        gguf_q4_mb=335,
        gguf_q8_mb=528,
    ),
    "full": ModelSpec(
        id="full",
        tier="power",
        name_ar="Transcribe 2.0 الكامل (للكمبيوترات القوية)",
        name_en="Transcribe 2.0 Full (Powerful PCs)",
        subtitle_ar="2B · أعلى دقة في اللهجة السعودية والضوضاء والتبديل عربي–إنجليزي",
        subtitle_en="2B · Highest accuracy for Saudi dialects, noisy audio & code-switching",
        hf_repo="CohereLabs/cohere-transcribe-2.0",
        params="2B",
        size_hf_gb=4.30,
        min_vram_gb=6.0,
        min_ram_gb=12.0,
        gguf_llama_repo="ggml-org/cohere-transcribe-2.0-GGUF",
        gguf_llama_cmd="llama serve -hf ggml-org/cohere-transcribe-2.0-GGUF",
        gguf_transcribe_repo="handy-computer/cohere-transcribe-2.0-gguf",
        gguf_q4_mb=1405,
        gguf_q8_mb=2352,
    ),
}


def resolve_model_spec(model_key_or_repo: str) -> ModelSpec:
    key = (model_key_or_repo or "nano").strip().lower()
    if key in ("nano", "mid", "small", "450m", "cohere-transcribe-2.0-nano"):
        return MODEL_CATALOG["nano"]
    if key in ("full", "2b", "power", "large", "cohere-transcribe-2.0"):
        return MODEL_CATALOG["full"]
    for spec in MODEL_CATALOG.values():
        if spec.hf_repo.lower() == key:
            return spec
    return MODEL_CATALOG["nano"]


def _get_total_ram_gb() -> float:
    try:
        import psutil  # type: ignore

        return round(psutil.virtual_memory().total / (1024**3), 1)
    except Exception:
        pass
    try:
        if hasattr(os, "sysconf") and "SC_PAGE_SIZE" in os.sysconf_names:
            pages = os.sysconf("SC_PHYS_PAGES")
            page_size = os.sysconf("SC_PAGE_SIZE")
            return round((pages * page_size) / (1024**3), 1)
    except Exception:
        pass
    return 0.0


def detect_hardware() -> dict[str, Any]:
    """Inspect local CPU, RAM, GPU (CUDA / Apple MPS), and optional GGUF binaries."""
    os_name = platform.system()
    arch = platform.machine()
    cpu_cores = os.cpu_count() or 1
    ram_gb = _get_total_ram_gb()

    has_cuda = torch.cuda.is_available()
    has_mps = bool(getattr(torch.backends, "mps", None) and torch.backends.mps.is_available())

    device = "cpu"
    device_name = platform.processor() or f"{os_name} CPU ({arch})"
    vram_gb = 0.0
    dtype_name = "float32"

    if has_cuda:
        device = "cuda"
        device_name = torch.cuda.get_device_name(0)
        props = torch.cuda.get_device_properties(0)
        vram_gb = round(props.total_memory / (1024**3), 1)
        cap_major = torch.cuda.get_device_capability(0)[0]
        dtype_name = "bfloat16" if cap_major >= 8 else "float16"
    elif has_mps:
        device = "mps"
        device_name = f"Apple Silicon ({arch})"
        vram_gb = ram_gb
        dtype_name = "float16"

    # Recommend best tier automatically
    if (has_cuda and vram_gb >= 7.5) or (has_mps and ram_gb >= 16.0):
        recommended_model = "full"
        tier_label_ar = "جهاز قوي — مناسب لنسخة 2B الكاملة"
        tier_label_en = "Powerful hardware — Full 2B recommended"
    else:
        recommended_model = "nano"
        tier_label_ar = "جهاز متوسط / CPU — مناسب لنسخة Nano السريعة"
        tier_label_en = "Mid-range / CPU — Nano 450M recommended"

    llama_bin = shutil.which("llama-server") or shutil.which("llama")
    transcribe_cpp_bin = shutil.which("transcribe-cli") or shutil.which("transcribe")
    ffmpeg_bin = shutil.which("ffmpeg")
    if not ffmpeg_bin:
        try:
            import imageio_ffmpeg

            ffmpeg_bin = imageio_ffmpeg.get_ffmpeg_exe()
        except Exception:
            ffmpeg_bin = None

    return {
        "os": os_name,
        "arch": arch,
        "cpu_cores": cpu_cores,
        "ram_gb": ram_gb,
        "device": device,
        "device_name": device_name,
        "vram_gb": vram_gb,
        "dtype": dtype_name,
        "recommended_model": recommended_model,
        "tier_label_ar": tier_label_ar,
        "tier_label_en": tier_label_en,
        "has_ffmpeg": bool(ffmpeg_bin),
        "has_llama_cpp": bool(llama_bin),
        "has_transcribe_cpp": bool(transcribe_cpp_bin),
    }


def check_cached_models() -> dict[str, dict[str, Any]]:
    """Return local Hugging Face cache status for catalog models."""
    cached_repos: dict[str, float] = {}
    try:
        from huggingface_hub import scan_cache_dir

        cache = scan_cache_dir()
        for repo in cache.repos:
            if repo.repo_type == "model":
                cached_repos[repo.repo_id] = round(repo.size_on_disk / (1024**3), 2)
    except Exception:
        pass

    out: dict[str, dict[str, Any]] = {}
    for key, spec in MODEL_CATALOG.items():
        d = asdict(spec)
        disk_gb = cached_repos.get(spec.hf_repo, 0.0)
        # Consider downloaded if > 0.2 GB cached (weights present, not just config)
        d["downloaded"] = disk_gb >= 0.2
        d["disk_gb"] = disk_gb
        out[key] = d
    return out
