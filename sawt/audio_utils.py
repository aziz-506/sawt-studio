"""Cross-platform audio & video loading and silence-aware long-audio chunking."""

from __future__ import annotations

import os
import shutil
import subprocess
import tempfile
from dataclasses import dataclass
from pathlib import Path

import librosa
import numpy as np
import soundfile as sf

TARGET_SR = 16000
SUPPORTED_EXTENSIONS = {
    ".wav", ".mp3", ".m4a", ".ogg", ".opus", ".flac", ".aac", ".wma", ".webm",
    ".mp4", ".mkv", ".mov", ".avi", ".m4v", ".ts",
}


def get_ffmpeg_executable() -> str | None:
    path = shutil.which("ffmpeg")
    if path:
        return path
    try:
        import imageio_ffmpeg

        return imageio_ffmpeg.get_ffmpeg_exe()
    except Exception:
        return None


def load_audio_mono_16k(file_path: str | Path) -> tuple[np.ndarray, float]:
    """Load any audio or video file as 16 kHz mono float32 numpy array + duration in seconds."""
    path = Path(file_path)
    if not path.exists():
        raise FileNotFoundError(f"Audio file not found: {path}")

    # Fast path for WAV / FLAC / OGG via soundfile
    if path.suffix.lower() in {".wav", ".flac", ".ogg"}:
        try:
            data, sr = sf.read(str(path), dtype="float32")
            if data.ndim > 1:
                data = data.mean(axis=1)
            if sr != TARGET_SR:
                data = librosa.resample(data, orig_sr=sr, target_sr=TARGET_SR)
            data = np.asarray(data, dtype=np.float32)
            return data, len(data) / float(TARGET_SR)
        except Exception:
            pass

    # Universal path via ffmpeg (handles mp3, m4a, mp4, mkv, webm, opus, mov, etc.)
    ffmpeg = get_ffmpeg_executable()
    if ffmpeg:
        with tempfile.NamedTemporaryFile(suffix=".wav", delete=False) as tmp:
            tmp_wav = tmp.name
        try:
            cmd = [
                ffmpeg,
                "-y",
                "-i",
                str(path),
                "-vn",
                "-ac",
                "1",
                "-ar",
                str(TARGET_SR),
                "-f",
                "wav",
                "-c:a",
                "pcm_f32le",
                tmp_wav,
            ]
            proc = subprocess.run(cmd, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE)
            if proc.returncode == 0 and os.path.exists(tmp_wav):
                data, sr = sf.read(tmp_wav, dtype="float32")
                if data.ndim > 1:
                    data = data.mean(axis=1)
                data = np.asarray(data, dtype=np.float32)
                return data, len(data) / float(TARGET_SR)
            err = proc.stderr.decode("utf-8", errors="replace")[-300:]
            raise RuntimeError(f"ffmpeg failed to decode '{path.name}': {err}")
        finally:
            if os.path.exists(tmp_wav):
                try:
                    os.remove(tmp_wav)
                except OSError:
                    pass

    # Fallback via librosa
    data, _ = librosa.load(str(path), sr=TARGET_SR, mono=True)
    data = np.asarray(data, dtype=np.float32)
    return data, len(data) / float(TARGET_SR)


@dataclass
class AudioChunk:
    audio: np.ndarray
    start_sec: float
    end_sec: float


def split_audio_smart(
    audio: np.ndarray,
    sr: int = TARGET_SR,
    max_chunk_sec: float = 32.0,
    min_chunk_sec: float = 12.0,
    search_window_sec: float = 6.0,
) -> list[AudioChunk]:
    """Split long audio at low-energy quiet boundaries so progress updates smoothly
    and Cohere Transcribe 2.0's 35s native encoder window stays optimal.
    """
    total_samples = len(audio)
    total_sec = total_samples / float(sr)
    if total_sec <= max_chunk_sec:
        return [AudioChunk(audio=audio, start_sec=0.0, end_sec=total_sec)]

    chunks: list[AudioChunk] = []
    pos = 0
    max_samples = int(max_chunk_sec * sr)
    min_samples = int(min_chunk_sec * sr)
    frame_len = int(0.05 * sr)  # 50ms RMS energy frames

    while pos < total_samples:
        remaining = total_samples - pos
        if remaining <= max_samples:
            end = total_samples
        else:
            # Search for the quietest 50ms window within [target - search_window, target]
            target_end = pos + max_samples
            search_start = max(pos + min_samples, target_end - int(search_window_sec * sr))
            region = audio[search_start:target_end]
            if len(region) >= frame_len * 2:
                n_frames = len(region) // frame_len
                framed = region[: n_frames * frame_len].reshape(n_frames, frame_len)
                rms = np.sqrt(np.mean(framed * framed, axis=1))
                quiet_idx = int(np.argmin(rms))
                end = search_start + quiet_idx * frame_len + frame_len // 2
            else:
                end = target_end

        seg = audio[pos:end]
        if len(seg) > int(0.15 * sr):
            chunks.append(
                AudioChunk(
                    audio=seg,
                    start_sec=round(pos / float(sr), 3),
                    end_sec=round(end / float(sr), 3),
                )
            )
        pos = end

    return chunks
