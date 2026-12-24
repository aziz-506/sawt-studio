"""Dual-engine transcription core: Native Transformers (10ms timestamps) + optional GGUF server bridge."""

from __future__ import annotations

import gc
import io
import re
import threading
import time
from pathlib import Path
from typing import Any, Callable

import httpx
import numpy as np
import soundfile as sf
import torch

from sawt.audio_utils import TARGET_SR, load_audio_mono_16k, split_audio_smart
from sawt.formatters import build_subtitle_cues
from sawt.models import MODEL_CATALOG, ModelSpec, detect_hardware, resolve_model_spec

ProgressCallback = Callable[[float, str, str, str], None]

_AR_CHARS = re.compile(r"[\u0600-\u06FF]")
_CJK_CHARS = re.compile(r"[\u4E00-\u9FFF]")
_JP_CHARS = re.compile(r"[\u3040-\u30FF]")
_KO_CHARS = re.compile(r"[\uAC00-\uD7AF]")
_EL_CHARS = re.compile(r"[\u0370-\u03FF]")


def infer_script_language(text: str) -> str:
    """Infer a coarse language code for word-timestamp alignment when auto-detect was used."""
    if not text:
        return "en"
    if len(_AR_CHARS.findall(text)) >= max(2, len(text) * 0.15):
        return "ar"
    if _JP_CHARS.search(text):
        return "ja"
    if _KO_CHARS.search(text):
        return "ko"
    if _CJK_CHARS.search(text):
        return "zh"
    if _EL_CHARS.search(text):
        return "el"
    return "en"


class SawtEngine:
    """Thread-safe speech-to-text engine managing Cohere Transcribe 2.0 & Nano."""

    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._model: Any = None
        self._processor: Any = None
        self._loaded_id: str | None = None
        self._loading_id: str | None = None
        self._device: str = "cpu"
        self._dtype: torch.dtype = torch.float32

    @property
    def status(self) -> dict[str, Any]:
        return {
            "loaded_model": self._loaded_id,
            "loading_model": self._loading_id,
            "device": self._device,
            "dtype": str(self._dtype).replace("torch.", ""),
        }

    def _pick_device_and_dtype(self) -> tuple[str, torch.dtype]:
        hw = detect_hardware()
        dev = hw["device"]
        if dev == "cuda":
            dtype = torch.bfloat16 if hw["dtype"] == "bfloat16" else torch.float16
            return "cuda", dtype
        if dev == "mps":
            return "mps", torch.float16
        return "cpu", torch.float32

    def unload(self) -> None:
        with self._lock:
            self._unload_unlocked()

    def _unload_unlocked(self) -> None:
        if self._model is not None:
            del self._model
            self._model = None
        if self._processor is not None:
            del self._processor
            self._processor = None
        self._loaded_id = None
        gc.collect()
        if torch.cuda.is_available():
            torch.cuda.empty_cache()

    def load_model(
        self,
        model_key: str,
        on_progress: ProgressCallback | None = None,
    ) -> ModelSpec:
        spec = resolve_model_spec(model_key)
        with self._lock:
            if self._loaded_id == spec.id and self._model is not None:
                return spec

            self._loading_id = spec.id
            try:
                if on_progress:
                    on_progress(
                        5.0,
                        f"جاري تحميل النموذج ({spec.params}) — أول مرة فقط يتم تنزيله...",
                        f"Loading {spec.id} ({spec.params}) — downloading on first run...",
                        "",
                    )
                self._unload_unlocked()
                device, dtype = self._pick_device_and_dtype()

                from transformers import AutoModelForSpeechSeq2Seq, AutoProcessor

                processor = AutoProcessor.from_pretrained(spec.hf_repo)
                model = AutoModelForSpeechSeq2Seq.from_pretrained(
                    spec.hf_repo,
                    dtype=dtype,
                    low_cpu_mem_usage=True,
                )
                model = model.to(device).eval()
                if getattr(model, "generation_config", None) is not None:
                    model.generation_config.max_length = None

                self._processor = processor
                self._model = model
                self._loaded_id = spec.id
                self._device = device
                self._dtype = dtype
                return spec
            finally:
                self._loading_id = None

    def _transcribe_via_gguf_server(
        self,
        audio: np.ndarray,
        duration_sec: float,
        spec: ModelSpec,
        language: str,
        gguf_url: str,
        on_progress: ProgressCallback | None = None,
    ) -> dict[str, Any]:
        """Forward audio chunks to a running local llama.cpp GGUF server (/v1/audio/transcriptions)."""
        base = gguf_url.rstrip("/")
        endpoint = f"{base}/v1/audio/transcriptions"
        chunks = split_audio_smart(audio, sr=TARGET_SR, max_chunk_sec=32.0)

        t0 = time.perf_counter()
        segments: list[dict[str, Any]] = []
        partial_texts: list[str] = []

        with httpx.Client(timeout=300.0) as client:
            for idx, ch in enumerate(chunks):
                if on_progress:
                    pct = 15.0 + 80.0 * (idx / max(len(chunks), 1))
                    on_progress(
                        pct,
                        f"جاري التفريغ عبر GGUF ({idx + 1}/{len(chunks)})...",
                        f"Transcribing via GGUF ({idx + 1}/{len(chunks)})...",
                        " ".join(partial_texts),
                    )
                buf = io.BytesIO()
                sf.write(buf, ch.audio, TARGET_SR, format="WAV", subtype="PCM_16")
                buf.seek(0)
                data: dict[str, str] = {"model": spec.gguf_llama_repo}
                if language and language != "auto":
                    data["language"] = language
                resp = client.post(
                    endpoint,
                    files={"file": (f"chunk_{idx}.wav", buf.read(), "audio/wav")},
                    data=data,
                )
                resp.raise_for_status()
                payload = resp.json()
                text = (payload.get("text") or "").strip()
                if text:
                    partial_texts.append(text)
                    segments.append(
                        {"start": ch.start_sec, "end": ch.end_sec, "text": text}
                    )

        elapsed = round(time.perf_counter() - t0, 2)
        full_text = " ".join(partial_texts).strip()
        cues = build_subtitle_cues([], segments)
        return {
            "text": full_text,
            "segments": segments,
            "words": [],
            "cues": cues,
            "model": spec.id,
            "model_repo": spec.gguf_llama_repo,
            "engine": "gguf",
            "device": "llama.cpp",
            "language": language,
            "mode": "verbatim",
            "timestamps_enabled": False,
            "duration_sec": round(duration_sec, 2),
            "elapsed_sec": elapsed,
            "rtfx": round(duration_sec / max(elapsed, 0.01), 2),
        }

    def transcribe_file(
        self,
        file_path: str | Path,
        model_key: str = "nano",
        language: str = "auto",
        mode: str = "verbatim",
        word_timestamps: bool = True,
        engine: str = "transformers",
        gguf_url: str = "http://127.0.0.1:8080",
        on_progress: ProgressCallback | None = None,
    ) -> dict[str, Any]:
        spec = resolve_model_spec(model_key)
        lang_clean = (language or "auto").strip().lower()
        lang_arg = None if lang_clean in ("auto", "none", "") else lang_clean
        transcript_mode = "clean" if (mode or "").strip().lower() == "clean" else "verbatim"

        if on_progress:
            on_progress(
                2.0,
                "جاري قراءة وتجهيز الملف الصوتي (16 kHz)...",
                "Decoding and preparing audio (16 kHz mono)...",
                "",
            )
        audio, duration_sec = load_audio_mono_16k(file_path)
        if duration_sec < 0.1:
            raise ValueError("Audio file appears empty or shorter than 0.1 seconds.")

        if engine == "gguf":
            result = self._transcribe_via_gguf_server(
                audio=audio,
                duration_sec=duration_sec,
                spec=spec,
                language=lang_clean,
                gguf_url=gguf_url,
                on_progress=on_progress,
            )
            if on_progress:
                on_progress(100.0, "اكتمل التفريغ!", "Transcription complete!", result["text"])
            return result

        # Native Transformers engine
        self.load_model(spec.id, on_progress=on_progress)
        chunks = split_audio_smart(audio, sr=TARGET_SR, max_chunk_sec=32.0)

        t0 = time.perf_counter()
        segments: list[dict[str, Any]] = []
        all_words: list[dict[str, Any]] = []
        partial_texts: list[str] = []

        with self._lock:
            model = self._model
            processor = self._processor
            device = self._device
            dtype = self._dtype

            for idx, ch in enumerate(chunks):
                if on_progress:
                    pct = 15.0 + 82.0 * (idx / max(len(chunks), 1))
                    on_progress(
                        round(pct, 1),
                        f"جاري التفريغ — المقطع {idx + 1} من {len(chunks)}...",
                        f"Transcribing chunk {idx + 1} of {len(chunks)}...",
                        " ".join(partial_texts),
                    )

                req_kwargs: dict[str, Any] = {
                    "language": lang_arg,
                    "transcript_mode": transcript_mode,
                }
                inputs = processor.apply_transcription_request(
                    ch.audio, **req_kwargs
                ).to(device, dtype=dtype)

                gen_kwargs: dict[str, Any] = {"max_new_tokens": 384}
                if word_timestamps:
                    gen_kwargs["return_alignment_logits"] = True

                with torch.inference_mode():
                    outputs = model.generate(**inputs, **gen_kwargs)

                sequences = outputs.sequences if hasattr(outputs, "sequences") else outputs
                decoded = processor.decode(
                    sequences,
                    skip_special_tokens=True,
                    audio_chunk_index=inputs["audio_chunk_index"],
                )
                chunk_text = (decoded[0] if isinstance(decoded, list) else str(decoded)).strip()

                if chunk_text:
                    partial_texts.append(chunk_text)
                    segments.append(
                        {
                            "start": ch.start_sec,
                            "end": ch.end_sec,
                            "text": chunk_text,
                        }
                    )

                if word_timestamps and hasattr(outputs, "alignment_logits") and chunk_text:
                    try:
                        align_lang = lang_arg or infer_script_language(chunk_text)
                        raw_transcripts = processor.decode(sequences, skip_special_tokens=True)
                        aligned = processor.align_word_timestamps(
                            raw_transcripts,
                            outputs.alignment_logits,
                            inputs["attention_mask"],
                            language=align_lang,
                            audio_chunk_index=inputs["audio_chunk_index"],
                        )
                        first = aligned[0] if isinstance(aligned, list) else aligned
                        for w in first.get("chunks", []):
                            ts = w.get("timestamp")
                            w_txt = str(w.get("text", "")).strip()
                            if not w_txt or not ts or len(ts) != 2:
                                continue
                            s_val = round(ch.start_sec + float(ts[0]), 3)
                            e_val = round(ch.start_sec + float(ts[1]), 3)
                            all_words.append(
                                {
                                    "text": w_txt,
                                    "start": s_val,
                                    "end": max(e_val, s_val + 0.02),
                                }
                            )
                    except Exception:
                        # Alignment is optional; keep segment transcript intact
                        pass

        elapsed = round(time.perf_counter() - t0, 2)
        full_text = " ".join(partial_texts).strip()
        cues = build_subtitle_cues(all_words, segments)

        result = {
            "text": full_text,
            "segments": segments,
            "words": all_words,
            "cues": cues,
            "model": spec.id,
            "model_repo": spec.hf_repo,
            "engine": "transformers",
            "device": device,
            "language": lang_clean,
            "mode": transcript_mode,
            "timestamps_enabled": bool(word_timestamps and len(all_words) > 0),
            "duration_sec": round(duration_sec, 2),
            "elapsed_sec": elapsed,
            "rtfx": round(duration_sec / max(elapsed, 0.01), 2),
        }
        if on_progress:
            on_progress(100.0, "اكتمل التفريغ بنجاح!", "Transcription complete!", full_text)
        return result


# Global singleton used by FastAPI server
ENGINE = SawtEngine()
