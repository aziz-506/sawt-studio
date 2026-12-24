"""Tier 1 — Area E: Repo Hygiene & FastAPI `/brand/*` Server Routes (T1-E1 .. T1-E6)."""

from __future__ import annotations

import json
import subprocess

import pytest

from helpers.env_bootstrap import REPO_ROOT
from helpers.playwright_utils import PNG_MAGIC
from helpers.web_servers import UvicornAppServer, raw_http_get

pytestmark = [pytest.mark.tier1, pytest.mark.hygiene]


def test_t1_e1_gitignore_excludes_agents_and_zero_tracked() -> None:
    """T1-E1 (F1, F19, Contract C.3): `.agents/` is in `.gitignore`, ignored by git, and has 0 tracked files."""
    gi_path = REPO_ROOT / ".gitignore"
    assert gi_path.is_file(), f"Missing .gitignore at {gi_path} (F1)"
    lines = [line.strip() for line in gi_path.read_text(encoding="utf-8").splitlines()]
    assert any(line in (".agents", ".agents/", "/.agents", "/.agents/") for line in lines), (
        "`.agents/` is NOT listed in `.gitignore` (F1, Contract C.3)"
    )

    ls_proc = subprocess.run(
        ["git", "ls-files", ".agents"],
        cwd=str(REPO_ROOT),
        capture_output=True,
        text=True,
        check=False,
    )
    assert ls_proc.returncode == 0
    tracked = [line for line in ls_proc.stdout.splitlines() if line.strip()]
    assert not tracked, (
        f"Teamwork metadata under `.agents/` is tracked in git index (F1, Contract C.3): {tracked[:10]}"
    )

    ci_proc = subprocess.run(
        ["git", "check-ignore", "-q", ".agents/probe.md"],
        cwd=str(REPO_ROOT),
        capture_output=True,
        text=True,
        check=False,
    )
    assert ci_proc.returncode == 0, (
        "git check-ignore did not ignore `.agents/probe.md` (rc="
        f"{ci_proc.returncode}, F1, Contract C.3)"
    )


def test_t1_e2_server_serves_brand_logo_png(fastapi_server: UvicornAppServer) -> None:
    """T1-E2 (F1): `GET /brand/logo.png` returns HTTP 200 PNG matching `web/brand/logo.png` (> 10 KB)."""
    status, headers, body = raw_http_get(fastapi_server.host, fastapi_server.port, "/brand/logo.png")
    assert status == 200, (
        f"GET /brand/logo.png returned HTTP {status} instead of 200 "
        f"(F1: sawt/server.py must expose `/brand/{{file_path:path}}`)"
    )
    ctype = headers.get("content-type", "")
    assert ctype.startswith("image/png"), f"Expected image/png content-type, got {ctype!r}"
    assert body.startswith(PNG_MAGIC), "GET /brand/logo.png body does not start with PNG magic bytes"
    expected_path = REPO_ROOT / "web" / "brand" / "logo.png"
    assert expected_path.is_file(), f"Missing {expected_path}"
    assert len(body) > 10_000 and len(body) == expected_path.stat().st_size, (
        f"GET /brand/logo.png size={len(body)} did not match disk size={expected_path.stat().st_size}"
    )


def test_t1_e3_server_serves_brand_favicon_png(fastapi_server: UvicornAppServer) -> None:
    """T1-E3 (F1): `GET /brand/favicon.png` returns HTTP 200 valid PNG."""
    status, headers, body = raw_http_get(fastapi_server.host, fastapi_server.port, "/brand/favicon.png")
    assert status == 200, (
        f"GET /brand/favicon.png returned HTTP {status} instead of 200 (F1)"
    )
    ctype = headers.get("content-type", "")
    assert ctype.startswith("image/png"), f"Expected image/png content-type, got {ctype!r}"
    assert body.startswith(PNG_MAGIC), "GET /brand/favicon.png body does not start with PNG magic bytes"


def test_t1_e4_server_serves_brand_mascot_mp4(fastapi_server: UvicornAppServer) -> None:
    """T1-E4 (F1): `GET /brand/mascot.mp4` returns HTTP 200 valid MP4 (> 100 KB, `ftyp` header)."""
    status, headers, body = raw_http_get(fastapi_server.host, fastapi_server.port, "/brand/mascot.mp4")
    assert status == 200, (
        f"GET /brand/mascot.mp4 returned HTTP {status} instead of 200 (F1)"
    )
    ctype = headers.get("content-type", "")
    assert ctype.startswith("video/mp4"), f"Expected video/mp4 content-type, got {ctype!r}"
    assert b"ftyp" in body[:16], f"MP4 `ftyp` box missing in first 16 bytes: {body[:16]!r}"
    assert len(body) > 100_000, f"GET /brand/mascot.mp4 unexpectedly small: {len(body)} bytes"


def test_t1_e5_server_core_routes_and_system_api(fastapi_server: UvicornAppServer) -> None:
    """T1-E5 (F1): `/`, `/sample/saudi_podcast_sample.wav`, and `/api/system` return HTTP 200 cleanly."""
    st_root, _, body_root = raw_http_get(fastapi_server.host, fastapi_server.port, "/")
    assert st_root == 200, f"GET / returned {st_root}"
    html = body_root.decode("utf-8", errors="replace")
    assert "صَوت فلو" in html or "صوت فلو" in html, "GET / HTML missing Arabic Sawt Flow brand title"

    st_wav, _, body_wav = raw_http_get(
        fastapi_server.host, fastapi_server.port, "/sample/saudi_podcast_sample.wav"
    )
    assert st_wav == 200, f"GET /sample/saudi_podcast_sample.wav returned {st_wav}"
    assert body_wav[:4] == b"RIFF" and body_wav[8:12] == b"WAVE", (
        f"Sample WAV header invalid: {body_wav[:16]!r}"
    )

    st_sys, _, body_sys = raw_http_get(fastapi_server.host, fastapi_server.port, "/api/system")
    assert st_sys == 200, f"GET /api/system returned {st_sys}"
    payload = json.loads(body_sys.decode("utf-8"))
    for key in ("version", "models", "languages"):
        assert key in payload, f"GET /api/system JSON missing key `{key}`: {list(payload.keys())}"
    assert payload.get("engine", {}).get("loaded_model") is None, (
        f"Expected no model loaded during server test, got {payload.get('engine')}"
    )


def test_t1_e6_server_blocks_raw_path_traversal_on_brand(fastapi_server: UvicornAppServer) -> None:
    """T1-E6 (F1 Security): Raw un-normalized `GET /brand/../../etc/passwd` returns 4xx and leaks zero data."""
    status, _, body = raw_http_get(
        fastapi_server.host,
        fastapi_server.port,
        "/brand/../../etc/passwd",
    )
    assert status in (400, 403, 404), (
        f"Path traversal probe `/brand/../../etc/passwd` returned unsafe HTTP {status} (expected 400/403/404, F1)"
    )
    assert b"root:" not in body, "CRITICAL SECURITY FAILURE: /etc/passwd contents leaked via /brand/ traversal!"
