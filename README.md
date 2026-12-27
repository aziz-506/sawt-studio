**English** | [العربية](README.ar.md)

<div align="center">

# Sawt Flow & Sawt Studio

**The local, open-source alternative to Wispr Flow and Whisper — for Windows, macOS, Linux, and Android, with Saudi/Gulf Arabic dialect support, Arabic–English code-switching, and 14 languages automatically (Cohere Transcribe 2.0)**

[![License: Apache 2.0](https://img.shields.io/badge/License-Apache_2.0-c44d23.svg)](https://opensource.org/licenses/Apache-2.0)
[![GitHub Releases](https://img.shields.io/badge/Downloads-Windows_%7C_Linux_%7C_Android-16795a.svg)](https://github.com/aziz-506/sawt-studio/releases)
[![Hugging Face Space](https://img.shields.io/badge/🤗_Interactive_Demo-Hugging_Face_Space-16795a.svg)](https://huggingface.co/spaces/aziz506/sawt-studio)
[![Model Nano](https://img.shields.io/badge/🤗_Nano_(450M)-335MB_GGUF-3b82f6.svg)](https://huggingface.co/aziz506/sawt-transcribe-2.0-nano)
[![Model 2B](https://img.shields.io/badge/🤗_Full_(2B)-1.40GB_GGUF-c44d23.svg)](https://huggingface.co/aziz506/sawt-transcribe-2.0)

<br />

![Sawt Flow Animated Demo](assets/demo.gif)

*(Watch the full video with sound in HD 1080p at [`assets/demo.mp4`](assets/demo.mp4))*

</div>

---

## What Sawt Flow Gives You

### 1. Desktop App (`desktop/` — like Wispr Flow on Windows, macOS, and Linux)
- **No Python at all:** install the app from [GitHub Releases](https://github.com/aziz-506/sawt-studio/releases) → download the `Nano 450M (335 MB)` or `Full 2B (1.40 GB)` model from inside the app with one click → ready immediately!
- **Global two-key shortcut (`Ctrl + Win` on Windows, customizable):**
  - **Tap-to-toggle mode (default):** press `Ctrl + Win` and a floating **Liquid Glass bar** appears over any app (WhatsApp, Word, Chrome, VS Code, Slack…), speak → press `Ctrl + Win` again to insert the text immediately at the cursor.
  - **Hold-to-Talk mode:** available with one toggle in Settings.
- **Undo & Recovery Vault safety net:**
  - Every dictation and its audio recording (`16kHz WAV`) is saved locally **before pasting** to protect you if focus is lost or you make a mistake.
  - Instant recovery bar inside the pill (`Undo` · `Copy` · `Paste again`) + global **`Ctrl + Shift + V`** shortcut to re-paste the last text and **`Ctrl + Alt + Z`** to undo + ability to **re-transcribe audio** from history.
  - Automatically preserves your original clipboard contents.
- **New Sawt Flow identity (`#FF421C` + interactive Sawt character):** a clean, fast interface with no extra clutter, built with React 19 + Tauri v2 (Rust) + the native `transcribe.cpp` engine at **6.5x on CPU only**.

### 2. Android App (`android/` — fully offline `.apk`)
- **Auto-appears like Wispr Flow above the keyboard:** the floating Sawt character appears automatically above the keyboard when you open any search or text field (TikTok, WhatsApp, Twitter, Telegram, Chrome) and quietly disappears when you close it!
- **Magnetic docking at 6 screen-edge positions + interactive sounds:** never gets stuck on screen text, with a soft sound on start and finish and a **`✓`** button to insert text immediately — if you are outside a text field, a **temporary floating copy card** appears with a countdown.
- **Works 100% offline on mobile:** downloads the `Nano 450M Q4_K_M (335 MB)` model inside the app and runs locally via the `transcribe.cpp` engine compiled natively for `ARM64 (arm64-v8a)` with no internet, plus an **Undo** button and full recovery history.

### 3. File Studio, CLI & API (`sawt/` + `web/` — like Whisper CLI + API)
- Clean **Sawt Flow** web interface ([Hugging Face Space](https://huggingface.co/spaces/aziz506/sawt-studio)) for downloading the apps and trying click-on-any-word with **10ms** timing, and exporting transcripts as **SRT / VTT / TXT / JSON**.
- **`sawt`** CLI similar to Whisper + a server compatible with the **OpenAI Whisper API** (`/v1/audio/transcriptions`).

---

## Available Models (hosted on Hugging Face — Apache 2.0)

| Class | Hugging Face Repository | GGUF size (Q4 / Q8) | PyTorch size | Best for |
| --- | --- | :---: | :---: | --- |
| **Mid-range + Android** | [`aziz506/sawt-transcribe-2.0-nano`](https://huggingface.co/aziz506/sawt-transcribe-2.0-nano) (`450M`) | **335 MB** / 528 MB | 0.91 GB | Android phones, CPU only (**6.5x**), laptops |
| **High-end PC** | [`aziz506/sawt-transcribe-2.0`](https://huggingface.co/aziz506/sawt-transcribe-2.0) (`2B`) | **1.40 GB** / 2.35 GB | 4.30 GB | 8GB+ GPUs or 16GB+ Macs (**16–25x**) |

*(Built on [`CohereLabs/cohere-transcribe-2.0`](https://huggingface.co/CohereLabs/cohere-transcribe-2.0) and [`CohereLabs/cohere-transcribe-2.0-nano`](https://huggingface.co/CohereLabs/cohere-transcribe-2.0-nano) weights and the [`handy-computer/transcribe.cpp`](https://github.com/handy-computer/transcribe.cpp) engine under the Apache 2.0 license.)*

---

## Quick Start

### Desktop App (`Sawt Flow Desktop`)
1. Download your system's installer from the **[Releases](https://github.com/aziz-506/sawt-studio/releases)** page (`Windows .exe / .msi` · `Linux .AppImage / .deb` · `Android .apk`). There is currently no macOS `.dmg` in Releases; macOS users can build from source for now (`cd desktop && npm install && npm run tauri build`).
2. Open the app → click **"Download Model Now"** (`Nano 335 MB`).
3. Press **`Ctrl + Win`** in any app and speak!

*(To build from source: `cd desktop && npm install && npm run tauri build`)*

### Android App (`Sawt Flow Android`)
1. Download `SawtFlow-android-arm64.apk` from **[Releases](https://github.com/aziz-506/sawt-studio/releases)** and install it on your phone.
2. Grant microphone, display-over-other-apps, and auto-insert permissions, and download the `Nano (335 MB)` model.
3. Enable **"Start Floating Box"** and use it over any app!

### File Studio + Whisper CLI + OpenAI API
```bash
# Launch the GUI with one click
# Windows: launchers\start_windows.bat
# macOS:   launchers/start_mac.command
# Linux:   ./launchers/start_linux.sh

# CLI (Whisper-like)
sawt podcast.mp3 --model auto --language auto --format txt,srt

# OpenAI Whisper-Compatible API
curl -X POST http://127.0.0.1:7860/v1/audio/transcriptions \
  -F "file=@samples/saudi_podcast_sample.wav" -F "model=nano" -F "response_format=srt"
```

---

## Quick Install

### Python (from source)
The package is **not published on PyPI** (`https://pypi.org/pypi/sawt-studio` returns 404), so install it from source. `ffmpeg` is required.

Clone the repository and install it in a virtual environment:
```bash
git clone https://github.com/aziz-506/sawt-studio.git
cd sawt-studio
python -m venv .venv
source .venv/bin/activate
pip install -e .
```

Alternatively, install directly from Git:
```bash
pip install "git+https://github.com/aziz-506/sawt-studio.git"
```

Start the Web UI on http://127.0.0.1:7860 with `sawt-ui`:
```bash
sawt-ui
```

Use the `sawt` CLI:
```bash
sawt podcast.mp3 --model auto --language auto --format txt,srt
```

Call the OpenAI Whisper-compatible API while `sawt-ui` is running:
```bash
curl -X POST http://127.0.0.1:7860/v1/audio/transcriptions \
  -F "file=@samples/saudi_podcast_sample.wav" -F "model=nano" -F "response_format=srt"
```

### Docker
```bash
docker build -t sawt-studio .
docker run --rm -p 7860:7860 -v sawt-hf-cache:/tmp/huggingface sawt-studio
```
Then open http://localhost:7860.

The image uses Python 3.12 with CPU torch and preloads the `nano` model on startup (from the Dockerfile `CMD`).

### Desktop Downloads
GitHub Releases currently contain:
- **Windows:** `.exe` / `.msi`
- **Linux:** `.AppImage` / `.deb`
- **Android:** arm64 `.apk`

There is currently no macOS .dmg in Releases. macOS users can build from source with:
```bash
cd desktop && npm install && npm run tauri build
```

---

## Benchmark Results (270 Saudi clips + English code-switching)

| Test | **Transcribe 2.0 (2B)** | **Transcribe 2.0 Nano (450M)** |
| --- | :---: | :---: |
| **SCC22 Saudi podcast + English (`Auto`)** | **32.37% WER** | 34.50% WER |
| **Pure English (`Auto`)** | **3.21% WER** | 3.69% WER |
| **Speed via `transcribe.cpp` GGUF Q4 (4-core CPU)** | — | **6.48x real-time** (51.7 MB RAM) |
| **Speed on Tesla T4 GPU** | 16–25x | **42–72x** |
| **Word timestamps (10ms) + SRT** | ✅ Supported | ✅ Supported |

---

## License

Sawt Studio / Sawt Flow is licensed under **Apache-2.0**. See [LICENSE](LICENSE) and [NOTICE](NOTICE) (which covers the third-party MIT-licensed Liquid Glass components). See [CONTRIBUTING.md](CONTRIBUTING.md) for contribution guidelines.
