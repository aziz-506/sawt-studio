@echo off
chcp 65001 >nul
setlocal
cd /d "%~dp0.."

echo ============================================================
echo   Sawt Studio (Cohere Transcribe 2.0 / Nano) - Windows
echo ============================================================

where uv >nul 2>&1
if %errorlevel%==0 (
    if not exist ".venv\Scripts\python.exe" (
        echo [1/2] Creating Python 3.12 environment with uv...
        uv venv --python 3.12 .venv
        echo [2/2] Installing dependencies...
        uv pip install --python .venv\Scripts\python.exe -e .
    )
    echo Launching Sawt Studio Web UI at http://127.0.0.1:7860 ...
    .venv\Scripts\python.exe -m sawt.server --host 127.0.0.1 --port 7860 --open
    goto :eof
)

where python >nul 2>&1
if %errorlevel% neq 0 (
    echo ERROR: Python 3.11+ or uv is required.
    echo Install uv from https://docs.astral.sh/uv/ or Python 3.12 from https://python.org
    pause
    exit /b 1
)

if not exist ".venv\Scripts\python.exe" (
    echo [1/2] Creating virtual environment...
    python -m venv .venv
    echo [2/2] Installing dependencies...
    .venv\Scripts\python.exe -m pip install --upgrade pip
    .venv\Scripts\python.exe -m pip install -e .
)

echo Launching Sawt Studio Web UI at http://127.0.0.1:7860 ...
.venv\Scripts\python.exe -m sawt.server --host 127.0.0.1 --port 7860 --open
pause
