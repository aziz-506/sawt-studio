"""Multi-environment CPython 3.12 bootstrap for Sawt Flow E2E tests.

Follows Strategy A from the verified environment contract:
1. Re-exec into `<repo>/.venv/bin/python` when `sys.prefix` does not match `.venv`
   (comparing `sys.prefix`, NEVER `os.path.realpath(sys.executable)` because
   `.venv/bin/python` symlinks to `/opt/pyenv/versions/3.12.16/bin/python3.12`).
2. Insert `REPO_ROOT` at `sys.path[0]`, then APPEND (never prepend) pyenv 3.12
   site-packages (`playwright`, `PIL`) and pipx pytest site-packages (`pytest`)
   so `.venv` retains precedence for `sawt`, `fastapi`, `starlette`, `httpx`, `uvicorn`.
3. Set `PLAYWRIGHT_BROWSERS_PATH=/opt/ms-playwright`.

Zero third-party imports at module level so `--list` and bootstrap stay fast (<0.1s).
"""

from __future__ import annotations

import os
import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[3]
E2E_ROOT = Path(__file__).resolve().parents[1]
VENV_DIR = REPO_ROOT / ".venv"
VENV_PYTHON = VENV_DIR / "bin" / "python"

SUPPLEMENTAL_SITE_PACKAGES: tuple[str, ...] = (
    "/opt/pyenv/versions/3.12.16/lib/python3.12/site-packages",
    "/opt/pipx/venvs/pytest/lib/python3.12/site-packages",
)

DEFAULT_PLAYWRIGHT_BROWSERS_PATH = "/opt/ms-playwright"
DEFAULT_SCREENSHOTS_DIR = "/tmp/sawt-e2e-screenshots"


def reexec_into_venv_if_needed() -> None:
    """Re-exec the current process under `REPO_ROOT/.venv/bin/python` if needed."""
    if not VENV_PYTHON.exists():
        return
    current_prefix = Path(sys.prefix).resolve()
    target_prefix = VENV_DIR.resolve()
    if current_prefix != target_prefix:
        os.execv(str(VENV_PYTHON), [str(VENV_PYTHON), *sys.argv])


def ensure_environment() -> None:
    """Idempotently align `sys.path` and `PLAYWRIGHT_BROWSERS_PATH`."""
    repo_str = str(REPO_ROOT)
    if repo_str in sys.path:
        if sys.path[0] != repo_str:
            sys.path.remove(repo_str)
            sys.path.insert(0, repo_str)
    else:
        sys.path.insert(0, repo_str)

    e2e_str = str(E2E_ROOT)
    if e2e_str not in sys.path:
        sys.path.insert(1, e2e_str)

    for site_path in SUPPLEMENTAL_SITE_PACKAGES:
        if os.path.isdir(site_path) and site_path not in sys.path:
            sys.path.append(site_path)

    os.environ.setdefault("PLAYWRIGHT_BROWSERS_PATH", DEFAULT_PLAYWRIGHT_BROWSERS_PATH)


def get_screenshots_dir() -> Path:
    """Return configured screenshots output directory (created on demand)."""
    raw = os.environ.get("SAWT_E2E_SCREENSHOTS_DIR", DEFAULT_SCREENSHOTS_DIR).strip()
    out = Path(raw or DEFAULT_SCREENSHOTS_DIR)
    out.mkdir(parents=True, exist_ok=True)
    return out
