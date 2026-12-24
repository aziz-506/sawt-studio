#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

echo "============================================================"
echo "  Sawt Studio (Cohere Transcribe 2.0 / Nano) — macOS"
echo "============================================================"

if command -v uv >/dev/null 2>&1; then
  if [ ! -x ".venv/bin/python" ]; then
    echo "[1/2] Creating Python 3.12 environment with uv..."
    uv venv --python 3.12 .venv
    echo "[2/2] Installing dependencies..."
    uv pip install --python .venv/bin/python -e .
  fi
else
  PY_BIN="$(command -v python3.12 || command -v python3.11 || command -v python3 || true)"
  if [ -z "$PY_BIN" ]; then
    echo "ERROR: Python 3.11+ or uv is required. Install uv: curl -LsSf https://astral.sh/uv/install.sh | sh"
    exit 1
  fi
  if [ ! -x ".venv/bin/python" ]; then
    echo "[1/2] Creating virtual environment..."
    "$PY_BIN" -m venv .venv
    echo "[2/2] Installing dependencies..."
    .venv/bin/python -m pip install --upgrade pip
    .venv/bin/python -m pip install -e .
  fi
fi

echo "Launching Sawt Studio Web UI at http://127.0.0.1:7860 ..."
exec .venv/bin/python -m sawt.server --host 127.0.0.1 --port 7860 --open
