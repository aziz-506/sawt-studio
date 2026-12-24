"""Whisper-like Command-Line Interface (`sawt`) for Cohere Transcribe 2.0 & Nano."""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

from sawt import __version__
from sawt.engine import SawtEngine
from sawt.formatters import to_json, to_srt, to_txt, to_vtt
from sawt.models import MODEL_CATALOG, SUPPORTED_LANGUAGES, check_cached_models, detect_hardware


def _print_info() -> None:
    hw = detect_hardware()
    cached = check_cached_models()
    print(f"Sawt Studio v{__version__} (Cohere Transcribe 2.0 / Nano)")
    print(f"OS / Arch  : {hw['os']} ({hw['arch']}) | CPU cores: {hw['cpu_cores']} | RAM: {hw['ram_gb']} GB")
    print(f"Accelerator: {hw['device'].upper()} — {hw['device_name']} (dtype: {hw['dtype']})")
    print(f"Recommended: {hw['recommended_model']} ({hw['tier_label_en']})")
    print(f"ffmpeg     : {'available' if hw['has_ffmpeg'] else 'missing'}")
    print(f"llama.cpp  : {'available' if hw['has_llama_cpp'] else 'not installed (optional for GGUF)'}")
    print("\nAvailable Model Profiles:")
    for key, info in cached.items():
        status = f"CACHED ({info['disk_gb']} GB)" if info["downloaded"] else f"not downloaded (~{info['size_hf_gb']} GB)"
        print(f"  - {key:4s} | {info['hf_repo']} [{info['params']}] -> {status}")
        print(f"         GGUF (llama.cpp): {info['gguf_llama_cmd']}")
        print(f"         GGUF (transcribe.cpp): {info['gguf_transcribe_repo']} (Q4 ~{info['gguf_q4_mb']} MB / Q8 ~{info['gguf_q8_mb']} MB)")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        prog="sawt",
        description="Whisper-like local speech-to-text powered by Cohere Transcribe 2.0 (2B) & Nano (450M).",
    )
    parser.add_argument("files", nargs="*", help="Audio or video files to transcribe (.mp3, .wav, .m4a, .mp4, ...)")
    parser.add_argument(
        "-m", "--model",
        default="auto",
        help="Model tier: auto (detect hardware), nano (mid-range PCs, 450M), or full (powerful PCs, 2B).",
    )
    parser.add_argument(
        "-l", "--language",
        default="auto",
        help="Language code (auto, ar, en, fr, de, es, it, pt, nl, pl, el, zh, ja, ko, vi). Default: auto",
    )
    parser.add_argument(
        "--mode",
        choices=["verbatim", "clean"],
        default="verbatim",
        help="Transcript style: verbatim (keeps fillers) or clean (dictation style). Default: verbatim",
    )
    parser.add_argument(
        "-f", "--format",
        default="txt,srt",
        help="Comma-separated output formats: txt, srt, vtt, json, or none (stdout only). Default: txt,srt",
    )
    parser.add_argument(
        "-o", "--out",
        default="",
        help="Output directory (defaults to same directory as each input file).",
    )
    parser.add_argument(
        "--no-timestamps",
        action="store_true",
        help="Disable 10ms word-level timestamp alignment for slightly faster inference.",
    )
    parser.add_argument(
        "--engine",
        choices=["transformers", "gguf"],
        default="transformers",
        help="Inference backend: transformers (default, full features) or gguf (local llama-server).",
    )
    parser.add_argument(
        "--gguf-url",
        default="http://127.0.0.1:8080",
        help="Local llama-server base URL when --engine gguf is selected.",
    )
    parser.add_argument("--info", action="store_true", help="Show detected hardware, cached models, and GGUF links.")
    parser.add_argument("--ui", action="store_true", help="Launch the Sawt Studio Web UI.")
    parser.add_argument("--port", type=int, default=7860, help="Web UI port when --ui is passed.")
    parser.add_argument("--version", action="version", version=f"sawt-studio {__version__}")

    args = parser.parse_args(argv)

    if args.info:
        _print_info()
        return 0

    if args.ui:
        from sawt.server import run_cli

        sys.argv = ["sawt-ui", "--port", str(args.port), "--open"]
        run_cli()
        return 0

    if not args.files:
        parser.print_help()
        return 1

    model_key = args.model
    if model_key == "auto":
        hw = detect_hardware()
        model_key = hw["recommended_model"]
        print(f"[sawt] Auto-selected model '{model_key}' for {hw['device_name']}", file=sys.stderr)

    formats = [f.strip().lower() for f in args.format.split(",") if f.strip()]
    want_ts = (not args.no_timestamps) or any(f in ("srt", "vtt", "json") for f in formats)

    engine = SawtEngine()

    for file_str in args.files:
        path = Path(file_str).expanduser().resolve()
        if not path.exists():
            print(f"[sawt] ERROR: File not found: {path}", file=sys.stderr)
            continue

        print(f"[sawt] Transcribing: {path.name} (model={model_key}, lang={args.language}, mode={args.mode})", file=sys.stderr)

        def _prog(pct: float, _ar: str, en: str, _txt: str) -> None:
            print(f"\r[sawt] {pct:5.1f}% — {en:<55}", end="", file=sys.stderr, flush=True)

        result = engine.transcribe_file(
            file_path=path,
            model_key=model_key,
            language=args.language,
            mode=args.mode,
            word_timestamps=want_ts,
            engine=args.engine,
            gguf_url=args.gguf_url,
            on_progress=_prog,
        )
        print("", file=sys.stderr)
        print(
            f"[sawt] Done in {result['elapsed_sec']}s for {result['duration_sec']}s audio ({result['rtfx']}x real-time)",
            file=sys.stderr,
        )
        print(result["text"])

        if "none" not in formats:
            out_dir = Path(args.out).expanduser().resolve() if args.out else path.parent
            out_dir.mkdir(parents=True, exist_ok=True)
            writers = {"txt": to_txt, "srt": to_srt, "vtt": to_vtt, "json": to_json}
            for fmt in formats:
                if fmt in writers:
                    out_file = out_dir / f"{path.stem}.{fmt}"
                    out_file.write_text(writers[fmt](result), encoding="utf-8")
                    print(f"[sawt] Saved: {out_file}", file=sys.stderr)

    return 0


if __name__ == "__main__":
    raise SystemExit(main())
