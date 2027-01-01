**English** · [العربية](README.ar.md)

# Sawt Flow

![Sawt Flow private preview on Android and Windows](docs/showcase/cover.png)

**Dictate into the field you’re already using.** Sawt Flow turns speech into text on your device. Use your usual keyboard on Android or a shortcut on Windows.

[Public releases](https://github.com/aziz-506/sawt-studio/releases) · [File transcription](#sawt-studio) · [Contributing](CONTRIBUTING.md)

## Inside Beta 16

The screenshots show a private test build. Public downloads and the default branch follow the earlier release line. Check the version before installing.

| | Start | Finish |
| --- | --- | --- |
| **Android** | Focus a text field and tap the floating character. | Tap ✓ to insert at the cursor. If there is no available editor, Copy stays visible for 45 seconds. |
| **Windows** | Hold <kbd>Ctrl</kbd> + <kbd>Win</kbd> while speaking. | Release to insert, or double-press to start hands-free and press again to finish. <kbd>Esc</kbd> cancels. |

- **On-device speech.** The native previews bundle [Telegram TinyASR](https://huggingface.co/TelegramMessenger/TinyASR) and use a shared Rust engine. Review Arabic and English mixed speech, especially names and technical terms.
- **Your words.** On Android, optionally prioritize recurring words from saved dictations. Explicit corrections stay in your personal dictionary.
- **Two devices.** Create a sync file in Dictionary on Android. Open it in Dictionary on Windows. Sync the device you edited first, then the other device. Keep the file private. It contains readable words and snippets. Recordings and history stay on the originating device.

Android direct insertion uses Accessibility access to inspect and edit the focused field. You can choose copy-only mode. Check the destination before pasting manually if an editor is slow to confirm.

## Sawt Studio

For audio files, use the separate Python studio, command line or API to produce TXT, SRT, VTT and JSON. Its [Nano](https://huggingface.co/aziz506/sawt-transcribe-2.0-nano) and [Full](https://huggingface.co/aziz506/sawt-transcribe-2.0) models belong to the file transcription workflow.

[Earlier client feature guide](https://github.com/aziz-506/sawt-studio/blob/8f6bc25892e1df523327c0bc7ae5be340b2d1b37/README.md) · [Previous video demo](assets/demo.mp4)

<details>
<summary>Earlier clients and studio setup</summary>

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

</details>
