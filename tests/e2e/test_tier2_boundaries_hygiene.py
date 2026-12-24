"""Tier 2 — Area E: Hygiene, Server Security & Cross-Platform Defaults Boundaries (T2-E1 .. T2-E5)."""

from __future__ import annotations

import re
import subprocess
from typing import Any

import pytest

from helpers.env_bootstrap import REPO_ROOT
from helpers.playwright_utils import read_slider_value, require_visible_landmark
from helpers.rust_tools import strip_rust_comments
from helpers.web_servers import UvicornAppServer, raw_http_get

pytestmark = [pytest.mark.tier2, pytest.mark.hygiene]


def test_t2_e1_server_blocks_encoded_and_backslash_traversals(
    fastapi_server: UvicornAppServer,
) -> None:
    """T2-E1 (F1 Security): Encoded (`%2e%2e`), backslash, and directory-root `/brand/` probes return 4xx cleanly."""
    probes = (
        "/brand/%2e%2e/%2e%2e/etc/passwd",
        "/brand/..%2f..%2fetc/passwd",
        "/brand/..\\..\\etc\\passwd",
        "/brand/",
    )
    for raw_path in probes:
        status, _, body = raw_http_get(fastapi_server.host, fastapi_server.port, raw_path)
        assert status in (400, 403, 404), (
            f"Traversal/edge probe `{raw_path}` returned unsafe HTTP {status} (expected 400/403/404, F1)"
        )
        assert b"root:" not in body, f"Sensitive /etc/passwd leak on probe `{raw_path}`!"


def test_t2_e2_server_missing_assets_return_clean_404(
    fastapi_server: UvicornAppServer,
) -> None:
    """T2-E2 (F1): Missing files under `/brand/`, `/assets/`, `/sample/` return clean HTTP 404 (never 500)."""
    for path in ("/brand/nonexistent.png", "/assets/nonexistent.js", "/sample/nonexistent.wav"):
        status, _, _ = raw_http_get(fastapi_server.host, fastapi_server.port, path)
        assert status == 404, f"Missing asset `{path}` returned HTTP {status} instead of 404 (F1)"


def test_t2_e3_server_blocks_sibling_directory_escape(
    fastapi_server: UvicornAppServer,
) -> None:
    """T2-E3 (F1 Security): Routes cannot escape into sibling `web/` subdirectories via `..`."""
    escapes = (
        "/brand/../sample/saudi_podcast_sample.wav",
        "/brand/../index.html",
        "/assets/../brand/logo.png",
    )
    for raw_path in escapes:
        status, _, _ = raw_http_get(fastapi_server.host, fastapi_server.port, raw_path)
        assert status in (400, 403, 404), (
            f"Sibling-directory escape `{raw_path}` returned HTTP {status} (expected 400/403/404, F1)"
        )


def test_t2_e4_clean_git_index_zero_ignored_or_build_artifacts_tracked() -> None:
    """T2-E4 (F1, F19, Contract C.3): Zero tracked files under `.agents/`, `desktop/dist/`, `target/`, `node_modules/`."""
    forbidden_prefixes = (
        ".agents/",
        "desktop/dist/",
        "desktop/src-tauri/target/",
        "frontend/node_modules/",
        "desktop/node_modules/",
    )
    proc = subprocess.run(
        ["git", "ls-files"],
        cwd=str(REPO_ROOT),
        capture_output=True,
        text=True,
        check=False,
    )
    assert proc.returncode == 0, f"git ls-files failed: {proc.stderr}"
    tracked = proc.stdout.splitlines()
    bad = [f for f in tracked if any(f.startswith(pref) for pref in forbidden_prefixes)]
    assert not bad, (
        f"Forbidden teamwork/build/dependency artifacts are tracked in git index (F1/F19): {bad[:15]}"
    )


def test_t2_e5_cross_platform_contract_d_default_consistency(
    web_server_url: str,
    desktop_server_url: str,
    make_page: Any,
) -> None:
    """T2-E5 (F11, F16, F17, Contract D): Web, Desktop Hub, and Rust `AppConfig::default()` all agree on `55/62/65/15`."""
    # 1. Web defaults
    _wctx, wpage, wrec = make_page(viewport={"width": 1280, "height": 800})
    wpage.goto(f"{web_server_url}/", wait_until="domcontentloaded")
    require_visible_landmark(wpage, "pill-playground", feature_ref="F17 / Contract C.2")
    web_defaults = (
        int(round(read_slider_value(require_visible_landmark(wpage, "slider-blur")))),
        int(round(read_slider_value(require_visible_landmark(wpage, "slider-opacity")))),
        int(round(read_slider_value(require_visible_landmark(wpage, "slider-refraction")))),
    )
    wrec.assert_clean("web/ T2-E5")

    # 2. Desktop Hub defaults
    _dctx, dpage, drec = make_page(viewport={"width": 1280, "height": 800})
    dpage.goto(f"{desktop_server_url}/index.html", wait_until="domcontentloaded")
    require_visible_landmark(dpage, "desktop-nav-appearance", feature_ref="F16 / Contract C.2").click()
    dpage.wait_for_timeout(200)
    desk_defaults = (
        int(round(read_slider_value(require_visible_landmark(dpage, "desktop-slider-blur")))),
        int(round(read_slider_value(require_visible_landmark(dpage, "desktop-slider-opacity")))),
        int(round(read_slider_value(require_visible_landmark(dpage, "desktop-slider-refraction")))),
    )
    drec.assert_clean("desktop/ T2-E5")

    # 3. Rust AppConfig::default() defaults
    cfg_path = REPO_ROOT / "desktop" / "src-tauri" / "src" / "config.rs"
    assert cfg_path.is_file(), f"Missing {cfg_path}"
    rust_code = strip_rust_comments(cfg_path.read_text(encoding="utf-8"))

    def _extract_rust_default(field_name: str, expected: int) -> int:
        # Match either `field_name: 55` in Default impl OR helper `fn default_pill_blur() -> u8 { 55 }`
        m_direct = re.search(rf"\b{field_name}\s*:\s*(\d+)\b", rust_code)
        if m_direct:
            return int(m_direct.group(1))
        m_fn = re.search(
            rf"fn\s+default_{field_name}\s*\([^)]*\)\s*->\s*[A-Za-z0-9_]+\s*\{{\s*(\d+)\s*\}}",
            rust_code,
        )
        if m_fn:
            return int(m_fn.group(1))
        raise AssertionError(
            f"Could not find default literal `{expected}` for `{field_name}` in desktop/src-tauri/src/config.rs (Contract D)"
        )

    rust_blur = _extract_rust_default("pill_blur", 55)
    rust_opacity = _extract_rust_default("pill_opacity", 62)
    rust_refract = _extract_rust_default("pill_refraction", 65)
    rust_snooze = _extract_rust_default("snooze_duration_min", 15)

    assert web_defaults == (55, 62, 65), f"Web defaults {web_defaults} != Contract D (55, 62, 65)"
    assert desk_defaults == (55, 62, 65), f"Desktop defaults {desk_defaults} != Contract D (55, 62, 65)"
    assert (rust_blur, rust_opacity, rust_refract, rust_snooze) == (55, 62, 65, 15), (
        f"Rust AppConfig defaults {(rust_blur, rust_opacity, rust_refract, rust_snooze)} != Contract D (55, 62, 65, 15)"
    )
