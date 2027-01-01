**English** · [العربية](README.ar.md)

# Sawt Flow

![Sawt Flow dictation controls with an Arabic text cursor · Android Beta 22 and Windows Beta 18](docs/showcase/cover.png)

**Speak where you type.** Keep your Android keyboard or hold <kbd>Ctrl</kbd> + <kbd>Win</kbd> in a Windows editor. Sawt Flow transcribes on your device with [Telegram TinyASR](https://huggingface.co/TelegramMessenger/TinyASR).

[Public release v1.6.0](https://github.com/aziz-506/sawt-studio/releases/tag/v1.6.0) · [Sawt Studio for files](#sawt-studio) · [Contributing](CONTRIBUTING.md)

> Android Beta 22 and Windows Beta 18 are private previews. The public downloads and the code on this branch cover earlier versions.

## Dictate in the middle of a sentence

Put the cursor after “tomorrow” in “Meet me tomorrow at the office.” Say **at nine** and confirm. The result is “Meet me tomorrow **at nine** at the office.” Select a phrase first to replace it.

### Android 8+ · ARM64 · Beta 22

1. In **Settings → Keyboard**, enable **Insert at the cursor**. Android Accessibility lets Sawt Flow read and edit the active field. Choose manual copy if you prefer to keep this access off.
2. Tap the floating button, wait for the waveform and speak. Switch apps if needed. Focus the destination with the keyboard open, then tap ✓. Tap × to cancel.
3. If Sawt cannot confirm the insertion, **Copy** is available for **15 seconds**. Check the field before pasting to avoid duplicates.

**After a long break** · With **Run in background** enabled, open a text field and bring up the keyboard. If Android stopped dictation but Accessibility stayed connected, the button can return. Tap it and wait for the listening cue. Restoring the button alone keeps the microphone off.

If the button stays hidden, reopen Sawt Flow and check Accessibility and **Battery settings**. After a force-stop, open the app again.

Drag the button up or down either edge. Under Settings, adjust the button and recording controls separately. With history on, Home shows your most recent saved text and a seven-day word count.

<details>
<summary>See Android Home, insertion settings and the personal dictionary</summary>

<p>
  <img src="docs/showcase/android.png" width="30%" alt="Latest dictation and word count">
  <img src="docs/showcase/settings.png" width="30%" alt="Cursor insertion, transparency and size settings">
  <img src="docs/showcase/words.png" width="30%" alt="Dictionary sync and local learning">
</p>

</details>

### Windows 10/11 · x64 · Beta 18

| To | Shortcut |
| --- | --- |
| Dictate a short phrase | Hold <kbd>Ctrl</kbd> + <kbd>Win</kbd> and release to insert |
| Speak hands-free | Press the pair twice within half a second, then once to finish |
| Cancel | <kbd>Esc</kbd> |

With history enabled, Home shows your latest dictation and a seven-day word count. In History, select a word and choose **Correct selection** to save its spelling for future dictations.

[View the Windows home screen](docs/showcase/windows.png)

### Your words, on both devices

Save corrections and snippets in **Dictionary**. Create a sync file on Android, open it on Windows and sync the edited device first. Once the file reaches the second device, sync there. Keep the file private because it contains readable words and snippets.

Audio backups are opt-in. History and recordings stay on their original device. Both apps can use frequent words from local history as optional recognition hints. These hints stay on each device. Mixed Arabic and English is experimental. Review names, numbers and technical terms.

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
