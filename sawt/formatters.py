"""Transcript & subtitle formatters (TXT, SRT, VTT, JSON) with RTL-friendly Arabic cue grouping."""

from __future__ import annotations

import json
import re
from typing import Any

_SENTENCE_END = re.compile(r"[.!?؟،,;؛]$")


def _format_ts(seconds: float, comma: bool = True) -> str:
    sec = max(0.0, float(seconds))
    total_ms = int(round(sec * 1000))
    ms = total_ms % 1000
    total_s = total_ms // 1000
    s = total_s % 60
    total_m = total_s // 60
    m = total_m % 60
    h = total_m // 60
    sep = "," if comma else "."
    return f"{h:02d}:{m:02d}:{s:02d}{sep}{ms:03d}"


def build_subtitle_cues(
    words: list[dict[str, Any]],
    segments: list[dict[str, Any]],
    max_words: int = 9,
    max_duration: float = 4.5,
    pause_threshold: float = 0.75,
) -> list[dict[str, Any]]:
    """Group word-level timestamps into readable subtitle cues (or fall back to chunk segments)."""
    if words:
        cues: list[dict[str, Any]] = []
        buf: list[dict[str, Any]] = []

        def flush():
            if not buf:
                return
            text = " ".join(w["text"].strip() for w in buf if w.get("text", "").strip())
            if text:
                cues.append(
                    {
                        "start": round(float(buf[0]["start"]), 3),
                        "end": round(max(float(buf[-1]["end"]), float(buf[0]["start"]) + 0.15), 3),
                        "text": text,
                    }
                )
            buf.clear()

        def _is_latin(tok: str) -> bool:
            return bool(re.search(r"[A-Za-z]", tok))

        for w in words:
            w_text = str(w.get("text", "")).strip()
            if not w_text:
                continue
            if buf:
                gap = float(w["start"]) - float(buf[-1]["end"])
                span = float(w["end"]) - float(buf[0]["start"])
                prev_latin = _is_latin(str(buf[-1].get("text", "")))
                cur_latin = _is_latin(w_text)
                script_switch_near_limit = (prev_latin != cur_latin) and len(buf) >= max(4, max_words - 2)
                if gap >= pause_threshold or len(buf) >= max_words or span >= max_duration or script_switch_near_limit:
                    flush()
            buf.append(w)
            if _SENTENCE_END.search(w_text) and len(buf) >= 3:
                flush()
        flush()
        if cues:
            return cues

    # Fallback: use chunk segments
    fallback: list[dict[str, Any]] = []
    for seg in segments:
        txt = str(seg.get("text", "")).strip()
        if not txt:
            continue
        fallback.append(
            {
                "start": round(float(seg.get("start", 0.0)), 3),
                "end": round(float(seg.get("end", 0.0)), 3),
                "text": txt,
            }
        )
    return fallback


def to_txt(result: dict[str, Any]) -> str:
    return (result.get("text") or "").strip() + "\n"


def to_srt(result: dict[str, Any]) -> str:
    cues = result.get("cues") or build_subtitle_cues(
        result.get("words") or [], result.get("segments") or []
    )
    lines: list[str] = []
    for idx, cue in enumerate(cues, start=1):
        lines.append(str(idx))
        lines.append(f"{_format_ts(cue['start'], comma=True)} --> {_format_ts(cue['end'], comma=True)}")
        lines.append(cue["text"])
        lines.append("")
    return "\n".join(lines)


def to_vtt(result: dict[str, Any]) -> str:
    cues = result.get("cues") or build_subtitle_cues(
        result.get("words") or [], result.get("segments") or []
    )
    lines: list[str] = ["WEBVTT", ""]
    for cue in cues:
        lines.append(f"{_format_ts(cue['start'], comma=False)} --> {_format_ts(cue['end'], comma=False)}")
        lines.append(cue["text"])
        lines.append("")
    return "\n".join(lines)


def to_json(result: dict[str, Any]) -> str:
    return json.dumps(result, ensure_ascii=False, indent=2)
