# Contributing to Sawt Studio / Sawt Flow

Thanks for helping improve Sawt Studio / Sawt Flow! This guide covers local setup, running the app and tests, and the pull request workflow.

## Prerequisites

- **Python >= 3.11** and **ffmpeg** for the Web UI, CLI, and OpenAI-compatible API.
- **Node.js 22** and **Rust stable** for the desktop app (plus the Tauri system dependencies on Linux, such as `libwebkit2gtk-4.1-dev`, `libayatana-appindicator3-dev`, `librsvg2-dev`, `patchelf`, `libasound2-dev`, `libxtst-dev`, and `libxdo-dev`).
- **Android SDK and JDK** for the Android app.

## Local Setup

```bash
python -m venv .venv
source .venv/bin/activate
pip install -e .
```

Alternatively, on Linux you can use the launcher, which creates the virtual environment and starts the app:

```bash
./launchers/start_linux.sh
```

## Running the App

```bash
# Start the Web UI at http://127.0.0.1:7860
sawt-ui

# Transcribe with the CLI
sawt podcast.mp3 --model auto --language auto --format txt,srt
```

The OpenAI Whisper-compatible API is available at `http://127.0.0.1:7860/v1/audio/transcriptions` while the Web UI server is running.

## Running Tests

End-to-end tests live in `tests/e2e/`:

```bash
python tests/e2e/run_e2e.py --tier 1
```

E2E tests require Playwright and its browsers. Some tiers may also need Android and/or Rust toolchains.

Frontend and desktop checks:

```bash
cd frontend && npm run build
cd desktop && npm run build
cd desktop/src-tauri && cargo test
```

(Install dependencies with `npm ci` in `frontend/` and `desktop/` first if needed.)

## Branch and Pull Request Workflow

- Create a feature or fix branch for your work.
- Never push directly to `main`; open a pull request instead.
- Keep pull requests focused and changes minimal. Do not commit `.env` files, secrets, or build artifacts.
- Describe what changed and how you tested it in the pull request.

## Code Style

- Follow the existing structure and conventions of the surrounding code.
- Keep Python compatible with Python 3.11+ and avoid unrelated formatting or refactors.
- Keep TypeScript/React changes type-safe and run the relevant builds or tests before opening a pull request.
- For Rust changes, run `cargo test` in `desktop/src-tauri` before submitting.

## Licensing

Contributions to this repository are licensed under **Apache-2.0** (see `LICENSE` and `NOTICE`). Third-party MIT-licensed Liquid Glass components under `desktop/src/components/liquid-glass/` and `frontend/src/components/liquid-glass/` keep their MIT notices; please preserve those notices and do not relicense that material.
