"""Benchmark Cohere Transcribe 2.0 (Base 2B, Base Nano 450M, Saudi 2B)
on Saudi Arabic (SADA22), Saudi-English Code-Switching (SCC22), and English.

Evaluates both explicit language='ar' and automatic language detection (language=None),
Arabic-normalized WER/CER, inference speed (RTFx), VRAM, and word timestamps health.
"""

import gc
import io
import json
import os
import re
import time
from collections import Counter, defaultdict

import librosa
import numpy as np
import soundfile as sf
import torch
from datasets import Audio, load_dataset
from jiwer import cer, wer
from transformers import AutoModelForSpeechSeq2Seq, AutoProcessor

MODELS = [
    ("base_2b", "CohereLabs/cohere-transcribe-2.0"),
    ("base_nano", "CohereLabs/cohere-transcribe-2.0-nano"),
    ("saudi_2b", "soultanyousif/cohere-transcribe-2.0-saudi"),
]

# Arabic diacritics + tatweel
_AR_DIACRITICS = re.compile(r"[\u0610-\u061A\u064B-\u065F\u0670\u06D6-\u06ED\u0640]")
_PUNCT = re.compile(r"[^\w\s\u0600-\u06FF]", re.UNICODE)
_HAS_LATIN = re.compile(r"[A-Za-z]{2,}")


def normalize_arabic_en(text: str, map_ta_ya: bool = True) -> str:
    if not text:
        return ""
    text = _AR_DIACRITICS.sub("", text)
    # Normalize Alef variants
    text = re.sub(r"[إأآٱ]", "ا", text)
    # Normalize Hamza on Waw/Yeh
    text = text.replace("ؤ", "و").replace("ئ", "ي")
    if map_ta_ya:
        text = text.replace("ى", "ي").replace("ة", "ه")
    # Remove punctuation & lowercase English
    text = _PUNCT.sub(" ", text).lower()
    text = re.sub(r"\s+", " ", text).strip()
    return text


def decode_audio_bytes(audio_dict: dict, target_sr: int = 16000) -> tuple[np.ndarray, float]:
    """Decode raw audio bytes/path cleanly to 16kHz mono float32 without torchcodec."""
    raw_bytes = audio_dict.get("bytes")
    path = audio_dict.get("path")
    if raw_bytes is not None:
        try:
            data, sr = sf.read(io.BytesIO(raw_bytes), dtype="float32")
        except Exception:
            data, sr = librosa.load(io.BytesIO(raw_bytes), sr=target_sr, mono=True)
            return data.astype(np.float32), len(data) / float(target_sr)
    elif path:
        data, sr = librosa.load(path, sr=target_sr, mono=True)
        return data.astype(np.float32), len(data) / float(target_sr)
    else:
        raise ValueError("Audio entry has neither bytes nor path")

    if data.ndim > 1:
        data = data.mean(axis=1)
    if sr != target_sr:
        data = librosa.resample(data, orig_sr=sr, target_sr=target_sr)
    data = data.astype(np.float32)
    return data, len(data) / float(target_sr)


def load_sada_sample(target_n: int = 120) -> list[dict]:
    print("Streaming SADA22 test split...", flush=True)
    ds = load_dataset("MohamedRashad/SADA22", split="test", streaming=True)
    ds = ds.cast_column("audio", Audio(decode=False))
    buckets = defaultdict(list)
    per_dialect_cap = target_n // 3 + 5
    samples = []
    scanned = 0
    for row in ds:
        scanned += 1
        text = (row.get("cleaned_text") or row.get("text") or "").strip()
        if len(text.split()) < 3:
            continue
        dialect = (row.get("speaker_dialect") or "Unknown").strip()
        # Prioritize balanced Najdi / Hijazi / Khaliji, plus any other Saudi dialects
        if len(buckets[dialect]) >= per_dialect_cap and len(samples) < target_n:
            if len(buckets) >= 3:
                continue
        try:
            wav, dur = decode_audio_bytes(row["audio"])
        except Exception:
            continue
        if dur < 1.8 or dur > 25.0:
            continue
        item = {
            "id": f"sada_{scanned}",
            "audio": wav,
            "duration": round(dur, 2),
            "ref": text,
            "dialect": dialect,
        }
        buckets[dialect].append(item)
        samples.append(item)
        if len(samples) >= target_n or scanned >= 1500:
            break
    dist = Counter(s["dialect"] for s in samples)
    print(f"Loaded {len(samples)} SADA22 clips (scanned {scanned}), dialects={dict(dist)}", flush=True)
    return samples


def load_scc_sample(target_n: int = 100) -> list[dict]:
    print("Streaming SCC22 (Saudi-English code-switching) test split...", flush=True)
    ds = load_dataset("MohamedRashad/SCC22", split="test", streaming=True)
    ds = ds.cast_column("audio", Audio(decode=False))
    cs_clips = []
    ar_clips = []
    scanned = 0
    for row in ds:
        scanned += 1
        text = (row.get("text") or row.get("cleaned_text") or "").strip()
        if len(text.split()) < 3:
            continue
        has_en = bool(_HAS_LATIN.search(text))
        if has_en and len(cs_clips) >= 60:
            continue
        if not has_en and len(ar_clips) >= 40:
            continue
        try:
            wav, dur = decode_audio_bytes(row["audio"])
        except Exception:
            continue
        if dur < 2.0 or dur > 28.0:
            continue
        item = {
            "id": f"scc_{scanned}",
            "audio": wav,
            "duration": round(dur, 2),
            "ref": text,
            "has_en": has_en,
            "env": row.get("environment_type", ""),
        }
        if has_en:
            cs_clips.append(item)
        else:
            ar_clips.append(item)
        if len(cs_clips) >= 60 and len(ar_clips) >= 40:
            break
        if scanned >= 1500:
            break
    samples = cs_clips + ar_clips
    print(
        f"Loaded {len(samples)} SCC22 clips ({len(cs_clips)} code-switched AR+EN, {len(ar_clips)} Saudi podcast AR)",
        flush=True,
    )
    return samples


def load_english_sample(target_n: int = 50) -> list[dict]:
    print("Loading LibriSpeech clean English sanity set...", flush=True)
    ds = load_dataset("hf-internal-testing/librispeech_asr_dummy", "clean", split="validation")
    ds = ds.cast_column("audio", Audio(decode=False))
    samples = []
    for i, row in enumerate(ds):
        if len(samples) >= target_n:
            break
        try:
            wav, dur = decode_audio_bytes(row["audio"])
        except Exception:
            continue
        samples.append(
            {
                "id": f"en_{i}",
                "audio": wav,
                "duration": round(dur, 2),
                "ref": row["text"].strip(),
            }
        )
    print(f"Loaded {len(samples)} English clips", flush=True)
    return samples


def transcribe_batch(model, processor, audios: list[np.ndarray], language, batch_size: int = 16) -> tuple[list[str], float]:
    preds = []
    t0 = time.perf_counter()
    for start in range(0, len(audios), batch_size):
        chunk = audios[start : start + batch_size]
        inp_audio = chunk if len(chunk) > 1 else chunk[0]
        inputs = processor.apply_transcription_request(
            inp_audio, language=language
        ).to(model.device, dtype=model.dtype)
        with torch.inference_mode():
            outputs = model.generate(**inputs, max_new_tokens=256)
        decoded = processor.decode(
            outputs,
            skip_special_tokens=True,
            audio_chunk_index=inputs["audio_chunk_index"],
        )
        if isinstance(decoded, str):
            preds.append(decoded.strip())
        else:
            preds.extend([t.strip() for t in decoded])
    elapsed = time.perf_counter() - t0
    return preds, elapsed


def check_timestamps(model, processor, sample_audio: np.ndarray, language: str = "ar") -> dict:
    try:
        inputs = processor.apply_transcription_request(sample_audio, language=language).to(
            model.device, dtype=model.dtype
        )
        with torch.inference_mode():
            outputs = model.generate(**inputs, max_new_tokens=160, return_alignment_logits=True)
        transcripts = processor.decode(outputs.sequences, skip_special_tokens=True)
        timestamps = processor.align_word_timestamps(
            transcripts,
            outputs.alignment_logits,
            inputs["attention_mask"],
            language=language,
            audio_chunk_index=inputs["audio_chunk_index"],
        )
        chunks = timestamps[0].get("chunks", []) if isinstance(timestamps, list) else timestamps.get("chunks", [])
        return {
            "ok": len(chunks) > 0,
            "num_words": len(chunks),
            "sample_words": chunks[:4],
        }
    except Exception as e:
        return {"ok": False, "error": str(e)}


def score_predictions(refs: list[str], preds: list[str]) -> dict:
    norm_refs = [normalize_arabic_en(r, map_ta_ya=True) for r in refs]
    norm_preds = [normalize_arabic_en(p, map_ta_ya=True) for p in preds]
    strict_refs = [normalize_arabic_en(r, map_ta_ya=False) for r in refs]
    strict_preds = [normalize_arabic_en(p, map_ta_ya=False) for p in preds]

    # Filter any empty normalized refs
    pairs_norm = [(r, p) for r, p in zip(norm_refs, norm_preds) if r]
    pairs_strict = [(r, p) for r, p in zip(strict_refs, strict_preds) if r]

    return {
        "wer_norm_pct": round(100.0 * wer([r for r, _ in pairs_norm], [p for _, p in pairs_norm]), 2),
        "cer_norm_pct": round(100.0 * cer([r for r, _ in pairs_norm], [p for _, p in pairs_norm]), 2),
        "wer_strict_pct": round(100.0 * wer([r for r, _ in pairs_strict], [p for _, p in pairs_strict]), 2),
    }


def main():
    device = "cuda" if torch.cuda.is_available() else "cpu"
    cap_major = torch.cuda.get_device_capability(0)[0] if device == "cuda" else 0
    dtype = torch.bfloat16 if (device == "cuda" and cap_major >= 8) else torch.float16
    gpu_name = torch.cuda.get_device_name(0) if device == "cuda" else "CPU"
    vram_gb = round(torch.cuda.get_device_properties(0).total_memory / 1e9, 1) if device == "cuda" else 0
    print(f"Device: {gpu_name} ({vram_gb} GB) | dtype: {dtype}", flush=True)

    sada = load_sada_sample(120)
    scc = load_scc_sample(100)
    en = load_english_sample(50)

    total_sada_sec = sum(x["duration"] for x in sada)
    total_scc_sec = sum(x["duration"] for x in scc)
    total_en_sec = sum(x["duration"] for x in en)

    results = {
        "hardware": {"gpu": gpu_name, "dtype": str(dtype)},
        "dataset_summary": {
            "sada_clips": len(sada),
            "sada_minutes": round(total_sada_sec / 60.0, 2),
            "sada_dialects": dict(Counter(x["dialect"] for x in sada)),
            "scc_clips": len(scc),
            "scc_cs_clips": sum(1 for x in scc if x["has_en"]),
            "scc_minutes": round(total_scc_sec / 60.0, 2),
            "en_clips": len(en),
            "en_minutes": round(total_en_sec / 60.0, 2),
        },
        "models": {},
        "examples": {
            "sada": [],
            "scc_code_switch": [],
            "english": [],
        },
    }

    # Pick example indices to compare side-by-side
    sada_ex_idx = list(range(min(8, len(sada))))
    scc_ex_idx = [i for i, x in enumerate(scc) if x["has_en"]][:8]
    en_ex_idx = list(range(min(4, len(en))))

    all_preds = {}

    for key, repo_id in MODELS:
        print(f"\n==================== Evaluating {key} ({repo_id}) ====================", flush=True)
        torch.cuda.reset_peak_memory_stats()
        t_load = time.perf_counter()
        processor = AutoProcessor.from_pretrained(repo_id)
        model = AutoModelForSpeechSeq2Seq.from_pretrained(
            repo_id, device_map="cuda", dtype=dtype
        ).eval()
        load_sec = round(time.perf_counter() - t_load, 2)
        if vram_gb < 20:
            batch_sz = 16 if "nano" in key else 8
        else:
            batch_sz = 32 if "nano" in key else 16

        m_res = {"repo_id": repo_id, "load_sec": load_sec, "metrics": {}}
        all_preds[key] = {}

        # 1. SADA (language="ar") & (language=None)
        for mode_name, lang in [("sada_ar", "ar"), ("sada_auto", None)]:
            preds, elapsed = transcribe_batch(model, processor, [x["audio"] for x in sada], lang, batch_sz)
            scores = score_predictions([x["ref"] for x in sada], preds)
            # Per-dialect WER
            by_dialect = {}
            for d in sorted(set(x["dialect"] for x in sada)):
                idxs = [i for i, x in enumerate(sada) if x["dialect"] == d]
                if len(idxs) >= 5:
                    by_dialect[d] = score_predictions([sada[i]["ref"] for i in idxs], [preds[i] for i in idxs])["wer_norm_pct"]
            m_res["metrics"][mode_name] = {
                **scores,
                "elapsed_sec": round(elapsed, 2),
                "rtfx": round(total_sada_sec / max(elapsed, 1e-6), 1),
                "wer_by_dialect": by_dialect,
            }
            all_preds[key][mode_name] = preds
            print(f"  [{mode_name}] WER(norm)={scores['wer_norm_pct']}% CER={scores['cer_norm_pct']}% RTFx={m_res['metrics'][mode_name]['rtfx']} dialects={by_dialect}", flush=True)

        # 2. SCC22 Saudi-English Code-Switching (auto & ar)
        for mode_name, lang in [("scc_auto", None), ("scc_ar", "ar")]:
            preds, elapsed = transcribe_batch(model, processor, [x["audio"] for x in scc], lang, batch_sz)
            scores_all = score_predictions([x["ref"] for x in scc], preds)
            cs_idxs = [i for i, x in enumerate(scc) if x["has_en"]]
            scores_cs = score_predictions([scc[i]["ref"] for i in cs_idxs], [preds[i] for i in cs_idxs])
            m_res["metrics"][mode_name] = {
                **scores_all,
                "cs_only_wer_norm_pct": scores_cs["wer_norm_pct"],
                "cs_only_cer_norm_pct": scores_cs["cer_norm_pct"],
                "elapsed_sec": round(elapsed, 2),
                "rtfx": round(total_scc_sec / max(elapsed, 1e-6), 1),
            }
            all_preds[key][mode_name] = preds
            print(f"  [{mode_name}] ALL WER={scores_all['wer_norm_pct']}% | AR+EN Only WER={scores_cs['wer_norm_pct']}% | RTFx={m_res['metrics'][mode_name]['rtfx']}", flush=True)

        # 3. English sanity with AUTO language detection (language=None)
        preds_en, elapsed_en = transcribe_batch(model, processor, [x["audio"] for x in en], None, batch_sz)
        scores_en = score_predictions([x["ref"] for x in en], preds_en)
        m_res["metrics"]["en_auto"] = {
            **scores_en,
            "elapsed_sec": round(elapsed_en, 2),
            "rtfx": round(total_en_sec / max(elapsed_en, 1e-6), 1),
        }
        all_preds[key]["en_auto"] = preds_en
        print(f"  [en_auto] WER={scores_en['wer_norm_pct']}% CER={scores_en['cer_norm_pct']}%", flush=True)

        # 4. Word timestamps sanity check
        m_res["timestamps_ar"] = check_timestamps(model, processor, sada[0]["audio"], language="ar")
        m_res["timestamps_en"] = check_timestamps(model, processor, en[0]["audio"], language="en")
        m_res["peak_vram_gb"] = round(torch.cuda.max_memory_allocated() / 1e9, 2)
        print(f"  [timestamps] AR ok={m_res['timestamps_ar'].get('ok')} EN ok={m_res['timestamps_en'].get('ok')} | Peak VRAM={m_res['peak_vram_gb']} GB", flush=True)

        results["models"][key] = m_res

        del model, processor
        gc.collect()
        torch.cuda.empty_cache()

    # Build side-by-side examples
    for i in sada_ex_idx:
        results["examples"]["sada"].append(
            {
                "dialect": sada[i]["dialect"],
                "duration": sada[i]["duration"],
                "ref": sada[i]["ref"],
                "base_2b_auto": all_preds["base_2b"]["sada_auto"][i],
                "base_nano_auto": all_preds["base_nano"]["sada_auto"][i],
                "saudi_2b_auto": all_preds["saudi_2b"]["sada_auto"][i],
                "saudi_2b_ar": all_preds["saudi_2b"]["sada_ar"][i],
            }
        )

    for i in scc_ex_idx:
        results["examples"]["scc_code_switch"].append(
            {
                "duration": scc[i]["duration"],
                "ref": scc[i]["ref"],
                "base_2b_auto": all_preds["base_2b"]["scc_auto"][i],
                "base_nano_auto": all_preds["base_nano"]["scc_auto"][i],
                "saudi_2b_auto": all_preds["saudi_2b"]["scc_auto"][i],
            }
        )

    for i in en_ex_idx:
        results["examples"]["english"].append(
            {
                "ref": en[i]["ref"],
                "base_2b_auto": all_preds["base_2b"]["en_auto"][i],
                "base_nano_auto": all_preds["base_nano"]["en_auto"][i],
                "saudi_2b_auto": all_preds["saudi_2b"]["en_auto"][i],
            }
        )

    out_path = "/content/benchmark_results.json"
    with open(out_path, "w", encoding="utf-8") as f:
        json.dump(results, f, ensure_ascii=False, indent=2)
    print(f"\nDONE! Saved results to {out_path}", flush=True)


if __name__ == "__main__":
    main()
