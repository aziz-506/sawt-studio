"""Tier 1 — Area A: WebGL2 Liquid Glass Optics & Immutability (T1-A1 .. T1-A7)."""

from __future__ import annotations

import re
import subprocess
from pathlib import Path
from typing import Any

import pytest

from helpers.env_bootstrap import REPO_ROOT
from helpers.playwright_utils import assert_webgl2_context, wait_and_audit_glass

pytestmark = [pytest.mark.tier1, pytest.mark.liquid_glass]


def _strip_css_comments(src: str) -> str:
    return re.sub(r"/\*.*?\*/", "", src, flags=re.DOTALL)


def _strip_ts_comments(src: str) -> str:
    # Strip block and line comments while leaving strings intact.
    out: list[str] = []
    n = len(src)
    i = 0
    while i < n:
        ch = src[i]
        nxt = src[i + 1] if i + 1 < n else ""
        if ch in ('"', "'", "`"):
            quote = ch
            out.append(ch)
            i += 1
            while i < n:
                c = src[i]
                out.append(c)
                if c == "\\" and i + 1 < n:
                    out.append(src[i + 1])
                    i += 2
                    continue
                i += 1
                if c == quote:
                    break
            continue
        if ch == "/" and nxt == "/":
            i += 2
            while i < n and src[i] != "\n":
                i += 1
            continue
        if ch == "/" and nxt == "*":
            i += 2
            while i < n and src[i : i + 2] != "*/":
                if src[i] == "\n":
                    out.append("\n")
                i += 1
            i += 2
            out.append(" ")
            continue
        out.append(ch)
        i += 1
    return "".join(out)


def test_t1_a1_verbatim_liquid_glass_immutability() -> None:
    """T1-A1 (F16, F17, Contract C.3): `components/liquid-glass/` is 100% verbatim vs git baseline `3d4dbc7`."""
    web_lg = REPO_ROOT / "frontend" / "src" / "components" / "liquid-glass"
    desk_lg = REPO_ROOT / "desktop" / "src" / "components" / "liquid-glass"

    assert web_lg.is_dir(), f"Missing frontend liquid-glass directory: {web_lg} (F17)"
    assert desk_lg.is_dir(), f"Missing desktop liquid-glass directory: {desk_lg} (F16)"

    proc = subprocess.run(
        [
            "git",
            "diff",
            "--name-only",
            "3d4dbc7",
            "--",
            "frontend/src/components/liquid-glass",
            "desktop/src/components/liquid-glass",
        ],
        cwd=str(REPO_ROOT),
        capture_output=True,
        text=True,
        check=False,
    )
    assert proc.returncode == 0, f"git diff against baseline 3d4dbc7 failed: {proc.stderr}"
    changed = [line.strip() for line in proc.stdout.splitlines() if line.strip()]
    assert not changed, (
        f"Contract C.3 violation: immutable `components/liquid-glass/` files were modified "
        f"relative to baseline `3d4dbc7`: {changed}"
    )

    web_files = sorted(p.relative_to(web_lg) for p in web_lg.rglob("*") if p.is_file())
    desk_files = sorted(p.relative_to(desk_lg) for p in desk_lg.rglob("*") if p.is_file())
    assert len(web_files) == 42, (
        f"Expected 42 verbatim liquid-glass files in frontend, found {len(web_files)} (Contract C.3)"
    )
    assert web_files == desk_files, (
        f"frontend and desktop liquid-glass file trees diverged (Contract C.3): "
        f"only_in_web={set(web_files) - set(desk_files)}, "
        f"only_in_desk={set(desk_files) - set(web_files)}"
    )

    byte_mismatches = [
        str(rel)
        for rel in web_files
        if (web_lg / rel).read_bytes() != (desk_lg / rel).read_bytes()
    ]
    assert not byte_mismatches, (
        f"Byte-level mismatch between frontend and desktop verbatim liquid-glass files: {byte_mismatches}"
    )


def test_t1_a2_tailwind_dark_variant_and_color_scheme(
    web_server_url: str,
    desktop_server_url: str,
    make_page: Any,
) -> None:
    """T1-A2 (F16, F17, Contract D): Tailwind v4 `@custom-variant dark` and `color-scheme: dark` active."""
    css_targets = [
        ("frontend/src/index.css", REPO_ROOT / "frontend" / "src" / "index.css"),
        ("desktop/src/index.css", REPO_ROOT / "desktop" / "src" / "index.css"),
    ]
    dark_variant_re = re.compile(
        r"@custom-variant\s+dark\s+\(\s*&:where\(\s*\.dark\s*,\s*\.dark\s+\*\s*\)\s*\)\s*;"
    )
    for label, path in css_targets:
        assert path.is_file(), f"Missing stylesheet {label} (Contract D)"
        stripped = _strip_css_comments(path.read_text(encoding="utf-8"))
        assert dark_variant_re.search(stripped), (
            f"{label} is missing Tailwind v4 `@custom-variant dark (&:where(.dark, .dark *));` "
            f"(F16/F17, Contract D)"
        )
        assert re.search(r"color-scheme\s*:\s*dark\b", stripped), (
            f"{label} is missing `color-scheme: dark` declaration (F16/F17, Contract D)"
        )

    runtime_targets = [
        ("web/", f"{web_server_url}/"),
        ("desktop/index.html", f"{desktop_server_url}/index.html"),
        ("desktop/overlay.html", f"{desktop_server_url}/overlay.html"),
    ]
    for label, url in runtime_targets:
        _ctx, page, recorder = make_page(viewport={"width": 1280, "height": 800})
        page.goto(url, wait_until="domcontentloaded")
        page.wait_for_timeout(400)
        scheme_info = page.evaluate(
            """() => {
                const el = document.documentElement;
                const hadDark = el.classList.contains('dark');
                if (!hadDark) el.classList.add('dark');
                const scheme = getComputedStyle(el).colorScheme || '';
                return { hadDark, scheme };
            }"""
        )
        assert "dark" in scheme_info["scheme"].lower(), (
            f"[{label}] Expected computed `color-scheme` to contain 'dark' when `.dark` is active "
            f"(Contract D), got {scheme_info!r}"
        )
        recorder.assert_clean(label)


def test_t1_a3_hybrid_surface_provider_and_zero_fake_backdrop_blur() -> None:
    """T1-A3 (F16, F17, Contract D): Root providers use `surface="hybrid"` and active TSX has zero fake `backdrop-blur-*`."""
    app_roots = [
        ("frontend", REPO_ROOT / "frontend" / "src"),
        ("desktop", REPO_ROOT / "desktop" / "src"),
    ]
    for label, src_root in app_roots:
        tsx_files = [
            p
            for p in sorted(src_root.rglob("*.tsx"))
            if "components/liquid-glass" not in p.as_posix()
        ]
        assert tsx_files, f"No active TSX source files found under {src_root}"

        provider_matches: list[tuple[str, str]] = []
        for path in tsx_files:
            stripped = _strip_ts_comments(path.read_text(encoding="utf-8"))
            for m in re.finditer(r"<GlassSurfaceProvider\b([^>]*)>", stripped, flags=re.DOTALL):
                provider_matches.append((str(path.relative_to(REPO_ROOT)), m.group(1)))

        assert provider_matches, (
            f"[{label}] Missing `<GlassSurfaceProvider surface=\"hybrid\">` root wrapper (F16/F17, Contract D)"
        )
        has_hybrid = any(
            re.search(r'surface\s*=\s*["\']hybrid["\']', attrs)
            for _, attrs in provider_matches
        )
        bad_liquid = [
            (fp, attrs.strip())
            for fp, attrs in provider_matches
            if re.search(r'surface\s*=\s*["\']liquid["\']', attrs)
        ]
        assert has_hybrid, (
            f"[{label}] `<GlassSurfaceProvider>` does not specify `surface=\"hybrid\"` "
            f"(Contract D): found {provider_matches}"
        )
        assert not bad_liquid, (
            f"[{label}] Root `<GlassSurfaceProvider>` must NOT hardcode `surface=\"liquid\"` "
            f"(Contract D): {bad_liquid}"
        )

    required_active_tsx = [
        REPO_ROOT / "frontend" / "src" / "App.tsx",
        REPO_ROOT / "desktop" / "src" / "App.tsx",
        REPO_ROOT / "desktop" / "src" / "OverlayPill.tsx",
    ]
    for req_path in required_active_tsx:
        assert req_path.is_file(), f"Missing expected active TSX file: {req_path.relative_to(REPO_ROOT)}"

    fake_blur_targets = [
        p
        for src_root in (REPO_ROOT / "frontend" / "src", REPO_ROOT / "desktop" / "src")
        for p in sorted(src_root.rglob("*.tsx"))
        if "components/liquid-glass" not in p.as_posix()
    ]
    violations: list[str] = []
    for path in fake_blur_targets:
        stripped = _strip_ts_comments(path.read_text(encoding="utf-8"))
        for lineno, line in enumerate(stripped.splitlines(), start=1):
            if re.search(r"\bbackdrop-blur(?!-none\b)(?:-[a-z0-9\[\]]+)?\b", line):
                violations.append(f"{path.relative_to(REPO_ROOT)}:{lineno}: {line.strip()[:100]}")

    assert not violations, (
        "Fake CSS `backdrop-blur-*` glass classes found in active Web/Desktop TSX "
        "(must use authentic verbatim `bilalgursen/liquid-glass`, F16/F17):\n"
        + "\n".join(violations)
    )


def test_t1_a4_web_webgl2_liquid_glass_ready_and_zero_nesting(
    web_server_url: str,
    make_page: Any,
) -> None:
    """T1-A4 (F17, Contract C.1): Web bundle renders >=3 `[data-glass-ready]` WebGL2 hosts with zero nesting."""
    _ctx, page, recorder = make_page(viewport={"width": 1280, "height": 800})
    page.goto(f"{web_server_url}/", wait_until="domcontentloaded")
    assert_webgl2_context(page)
    wait_and_audit_glass(page, min_ready=3, context_label="web/")
    recorder.assert_clean("web/")


def test_t1_a5_desktop_hub_webgl2_liquid_glass_ready_and_zero_nesting(
    desktop_server_url: str,
    make_page: Any,
) -> None:
    """T1-A5 (F16, Contract C.1): Desktop Hub renders >=3 `[data-glass-ready]` WebGL2 hosts with zero nesting."""
    _ctx, page, recorder = make_page(viewport={"width": 1280, "height": 800})
    page.goto(f"{desktop_server_url}/index.html", wait_until="domcontentloaded")
    assert_webgl2_context(page)
    wait_and_audit_glass(page, min_ready=3, context_label="desktop/index.html")
    recorder.assert_clean("desktop/index.html")


def test_t1_a6_desktop_overlay_webgl2_ready_and_zero_nesting(
    desktop_server_url: str,
    make_page: Any,
) -> None:
    """T1-A6 (F15, F16, Contract C.1): Desktop Overlay has zero glass-on-glass nesting in BOTH resting and recording states."""
    _ctx, page, recorder = make_page(viewport={"width": 480, "height": 200})
    page.goto(f"{desktop_server_url}/overlay.html", wait_until="domcontentloaded")
    assert_webgl2_context(page)
    page.wait_for_timeout(600)

    def _audit_overlay_state(state_label: str) -> None:
        audit = wait_and_audit_glass(page, min_ready=1, context_label=state_label)
        assert audit["totalHosts"] >= 1 and audit["readyCount"] >= 1, (
            f"[{state_label}] Desktop overlay must render >= 1 `[data-glass-host][data-glass-ready]` "
            f"WebGL2 surface (F15/F16, Contract C.1): {audit}"
        )

    _audit_overlay_state("overlay/initial")

    micro = page.locator('[data-testid="overlay-micro-bar"]').first
    pill = page.locator('[data-testid="overlay-recording-pill"]').first
    if micro.count() > 0 and micro.is_visible():
        micro.click()
        page.wait_for_timeout(400)
        _audit_overlay_state("overlay/after-activate")
    elif pill.count() > 0 and pill.is_visible():
        cancel_btn = page.locator('[data-testid="overlay-cancel-btn"]').first
        assert cancel_btn.count() > 0 and cancel_btn.is_visible(), (
            "Active `overlay-recording-pill` missing visible `overlay-cancel-btn` (F15, Contract C.2)"
        )
        cancel_btn.click()
        page.wait_for_timeout(400)
        _audit_overlay_state("overlay/after-cancel")
    else:
        raise AssertionError(
            "Desktop overlay rendered neither visible `overlay-micro-bar` nor `overlay-recording-pill` "
            "(F15, Contract C.2)"
        )

    recorder.assert_clean("desktop/overlay.html")


def test_t1_a7_brand_palette_and_zero_default_ios_blue_badges(
    web_server_url: str,
    desktop_server_url: str,
    make_page: Any,
) -> None:
    """T1-A7 (F16, F17, Contract D): `#FF421C` Vermilion & `#0E0B0A` Warm Obsidian active; zero default iOS blue badges."""
    targets = [
        ("web/", f"{web_server_url}/"),
        ("desktop/index.html", f"{desktop_server_url}/index.html"),
    ]
    for label, url in targets:
        _ctx, page, recorder = make_page(viewport={"width": 1280, "height": 800})
        page.goto(url, wait_until="domcontentloaded")
        wait_and_audit_glass(page, min_ready=3, context_label=label)

        audit = page.evaluate(
            """() => {
                let hasVermilion = false;
                let hasObsidian = false;
                const blueBadges = [];

                const colorCanvas = document.createElement('canvas');
                colorCanvas.width = 1;
                colorCanvas.height = 1;
                const colorCtx = colorCanvas.getContext('2d', { willReadFrequently: true });

                function parseColor(str) {
                    if (!str || str === 'none' || str === 'transparent' || str === 'rgba(0, 0, 0, 0)') {
                        return { r: 0, g: 0, b: 0, a: 0 };
                    }
                    const m = str.match(/^rgba?\\(\\s*([0-9.]+)[,\\s]+([0-9.]+)[,\\s]+([0-9.]+)(?:\\s*[,/]\\s*([0-9.]+%?))?\\s*\\)$/i);
                    if (m) {
                        let a = 1;
                        if (m[4] !== undefined) {
                            a = m[4].endsWith('%') ? parseFloat(m[4]) / 100 : parseFloat(m[4]);
                        }
                        return { r: Number(m[1]), g: Number(m[2]), b: Number(m[3]), a };
                    }
                    if (!colorCtx) return null;
                    colorCtx.clearRect(0, 0, 1, 1);
                    colorCtx.fillStyle = 'rgba(0, 0, 0, 0)';
                    colorCtx.fillStyle = str;
                    colorCtx.fillRect(0, 0, 1, 1);
                    const d = colorCtx.getImageData(0, 0, 1, 1).data;
                    return { r: d[0], g: d[1], b: d[2], a: d[3] / 255 };
                }

                function isDefaultIosBlue(c) {
                    return Boolean(
                        c && c.a > 0.1
                        && Math.abs(c.r - 50) <= 5
                        && Math.abs(c.g - 145) <= 5
                        && Math.abs(c.b - 255) <= 5
                    );
                }

                function isVermilion(c) {
                    return Boolean(
                        c && c.a > 0.1
                        && Math.abs(c.r - 255) <= 6
                        && Math.abs(c.g - 66) <= 6
                        && Math.abs(c.b - 28) <= 6
                    );
                }

                function isObsidian(c) {
                    return Boolean(
                        c && c.a > 0.5
                        && Math.abs(c.r - 14) <= 4
                        && Math.abs(c.g - 11) <= 4
                        && Math.abs(c.b - 10) <= 4
                    );
                }

                const rootBg = getComputedStyle(document.documentElement).backgroundColor || '';
                const bodyBg = getComputedStyle(document.body).backgroundColor || '';
                if (isObsidian(parseColor(rootBg)) || isObsidian(parseColor(bodyBg))) {
                    hasObsidian = true;
                }

                for (const el of document.querySelectorAll('*')) {
                    const st = getComputedStyle(el);
                    if (st.display === 'none' || st.visibility === 'hidden' || parseFloat(st.opacity) <= 0.01) continue;
                    const r = el.getBoundingClientRect();
                    if (r.width < 2 || r.height < 2) continue;

                    let effectiveBg = st.backgroundColor;
                    const isGlassReadyHost = el.hasAttribute('data-glass-host') && el.hasAttribute('data-glass-ready');
                    if (isGlassReadyHost) {
                        el.removeAttribute('data-glass-ready');
                        try {
                            effectiveBg = getComputedStyle(el).backgroundColor;
                        } finally {
                            el.setAttribute('data-glass-ready', '');
                        }
                    }

                    const parsedBg = parseColor(effectiveBg);
                    const parsedColor = parseColor(st.color);
                    const parsedBorder = parseColor(st.borderTopColor);
                    const parsedFill = parseColor(st.fill);
                    const rawProps = `${effectiveBg} ${st.backgroundImage} ${st.color} ${st.borderTopColor} ${st.fill}`;
                    if (
                        isVermilion(parsedBg)
                        || isVermilion(parsedColor)
                        || isVermilion(parsedBorder)
                        || isVermilion(parsedFill)
                        || rawProps.includes('255, 66, 28')
                        || rawProps.toLowerCase().includes('#ff421c')
                    ) {
                        hasVermilion = true;
                    }
                    if (!hasObsidian && isObsidian(parsedBg) && r.width >= 400 && r.height >= 300) {
                        hasObsidian = true;
                    }
                    if (isDefaultIosBlue(parsedBg) || isDefaultIosBlue(parsedColor)) {
                        blueBadges.push({
                            tag: el.tagName,
                            text: (el.innerText || '').trim().slice(0, 40),
                            bg: effectiveBg,
                            color: st.color,
                            isGlassReadyHost,
                        });
                    }
                }
                return { hasVermilion, hasObsidian, blueBadges, rootBg, bodyBg };
            }"""
        )
        assert audit["hasVermilion"], (
            f"[{label}] Electric Vermilion `#FF421C` (`rgb(255, 66, 28)`) brand accent not detected "
            f"in visible UI elements (Contract D)"
        )
        assert audit["hasObsidian"], (
            f"[{label}] Warm Obsidian `#0E0B0A` (`rgb(14, 11, 10)`) dark canvas not detected "
            f"(rootBg={audit['rootBg']!r}, bodyBg={audit['bodyBg']!r}, Contract D)"
        )
        assert not audit["blueBadges"], (
            f"[{label}] Default iOS blue (`rgb(50, 145, 255)`) GlassBadge/element detected "
            f"(F16/F17, Contract D): {audit['blueBadges'][:6]}"
        )
        recorder.assert_clean(label)
