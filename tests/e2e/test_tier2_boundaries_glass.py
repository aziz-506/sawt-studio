"""Tier 2 — Area A: Liquid Glass Optics & Layout Boundaries (T2-A1 .. T2-A5)."""

from __future__ import annotations

import re
from typing import Any

import pytest

from helpers.env_bootstrap import REPO_ROOT
from helpers.playwright_utils import (
    measure_row_height_mismatches,
    measure_standalone_glass_button_gaps,
    read_slider_value,
    require_visible_landmark,
    set_slider_via_keyboard,
    wait_and_audit_glass,
)

pytestmark = [pytest.mark.tier2, pytest.mark.liquid_glass]


def _strip_ts_comments(src: str) -> str:
    src = re.sub(r"/\*.*?\*/", "", src, flags=re.DOTALL)
    return re.sub(r"//[^\n]*", "", src)


def test_t2_a1_standalone_glass_button_cohesion_spacing(
    web_server_url: str,
    desktop_server_url: str,
    make_page: Any,
) -> None:
    """T2-A1 (F16, F17): Adjacent standalone glass buttons maintain >= 6.0px gap (`COHESION.reachMax = 6`)."""
    # Web top + playground
    _ctx, page, recorder = make_page(viewport={"width": 1280, "height": 800})
    page.goto(f"{web_server_url}/", wait_until="domcontentloaded")
    wait_and_audit_glass(page, min_ready=3, timeout_ms=25_000, context_label="web/ T2-A1")
    web_violations = measure_standalone_glass_button_gaps(page, min_gap_px=6.0)
    assert not web_violations, (
        f"[web/] Standalone glass buttons closer than COHESION.reachMax (6px) will melt together "
        f"(F17): {web_violations[:6]}"
    )
    recorder.assert_clean("web/ T2-A1")

    # Desktop Hub (Home + Appearance)
    _dctx, dpage, drec = make_page(viewport={"width": 1280, "height": 800})
    dpage.goto(f"{desktop_server_url}/index.html", wait_until="domcontentloaded")
    wait_and_audit_glass(dpage, min_ready=3, timeout_ms=25_000, context_label="desktop/ T2-A1")
    for tab_id in ("desktop-nav-home", "desktop-nav-appearance"):
        require_visible_landmark(dpage, tab_id, feature_ref="F16 / Contract C.2").click()
        dpage.wait_for_timeout(250)
        desk_violations = measure_standalone_glass_button_gaps(dpage, min_gap_px=6.0)
        assert not desk_violations, (
            f"[desktop/{tab_id}] Standalone glass buttons closer than 6px (`COHESION.reachMax`, F16): "
            f"{desk_violations[:6]}"
        )
    drec.assert_clean("desktop/ T2-A1")


def test_t2_a2_uniform_horizontal_row_height_discipline(
    web_server_url: str,
    desktop_server_url: str,
    make_page: Any,
) -> None:
    """T2-A2 (F16, F17): Horizontal sibling `[data-glass-host]` controls in the same row differ by <= 4px in height."""
    for label, url in (("web/", f"{web_server_url}/"), ("desktop/index.html", f"{desktop_server_url}/index.html")):
        _ctx, page, recorder = make_page(viewport={"width": 1280, "height": 800})
        page.goto(url, wait_until="domcontentloaded")
        wait_and_audit_glass(page, min_ready=3, timeout_ms=25_000, context_label=f"{label} T2-A2")
        mismatches = measure_row_height_mismatches(page, max_diff_px=4.0)
        assert not mismatches, (
            f"[{label}] Horizontal glass control row height mismatch > 4px (F16/F17): {mismatches[:6]}"
        )
        recorder.assert_clean(f"{label} T2-A2")


def test_t2_a3_prefers_reduced_motion_clean_operation(
    web_server_url: str,
    desktop_server_url: str,
    make_page: Any,
) -> None:
    """T2-A3 (F15, F16, F17): `prefers-reduced-motion: reduce` mounts WebGL2 glass and interactive controls cleanly."""
    # Web
    _ctx, wpage, wrec = make_page(viewport={"width": 1280, "height": 800}, reduced_motion="reduce")
    wpage.goto(f"{web_server_url}/", wait_until="domcontentloaded")
    wait_and_audit_glass(wpage, min_ready=3, timeout_ms=25_000, context_label="web/ reduced-motion")
    require_visible_landmark(wpage, "pill-playground", feature_ref="F17 / Contract C.2")
    require_visible_landmark(wpage, "pill-state-recording", feature_ref="F17 / Contract C.2").click()
    s_blur = require_visible_landmark(wpage, "slider-blur", feature_ref="F17 / Contract C.2")
    before = read_slider_value(s_blur)
    after = set_slider_via_keyboard(wpage, s_blur, "End")
    assert after != before, "Web blur slider failed to respond under prefers-reduced-motion: reduce"
    wrec.assert_clean("web/ reduced-motion")

    # Desktop Hub
    _dctx, dpage, drec = make_page(viewport={"width": 1280, "height": 800}, reduced_motion="reduce")
    dpage.goto(f"{desktop_server_url}/index.html", wait_until="domcontentloaded")
    wait_and_audit_glass(dpage, min_ready=3, timeout_ms=25_000, context_label="desktop/ reduced-motion")
    require_visible_landmark(dpage, "desktop-nav-appearance", feature_ref="F16 / Contract C.2").click()
    dpage.wait_for_timeout(200)
    ds_blur = require_visible_landmark(dpage, "desktop-slider-blur", feature_ref="F16 / Contract C.2")
    d_before = read_slider_value(ds_blur)
    d_after = set_slider_via_keyboard(dpage, ds_blur, "End")
    assert d_after != d_before, "Desktop blur slider failed under prefers-reduced-motion: reduce"
    drec.assert_clean("desktop/ reduced-motion")

    # Desktop Overlay
    _octx, opage, orec = make_page(viewport={"width": 480, "height": 200}, reduced_motion="reduce")
    opage.goto(f"{desktop_server_url}/overlay.html", wait_until="domcontentloaded")
    opage.wait_for_timeout(400)
    assert opage.locator("[data-glass-host] [data-glass-host]").count() == 0
    orec.assert_clean("desktop/overlay reduced-motion")


def test_t2_a4_zero_60fps_sawt_mascot_react_rerender_churn(
    web_server_url: str,
    desktop_server_url: str,
    make_page: Any,
) -> None:
    """T2-A4 (F16, F17): `SawtMascot` animates via direct SVG refs (zero `setState` in rAF) & preserves SVG node identity."""
    mascot_files = [
        ("frontend/src/components/SawtMascot.tsx", REPO_ROOT / "frontend" / "src" / "components" / "SawtMascot.tsx"),
        ("desktop/src/SawtMascot.tsx", REPO_ROOT / "desktop" / "src" / "SawtMascot.tsx"),
    ]
    for label, path in mascot_files:
        assert path.is_file(), f"Missing mascot component: {label} (F16/F17)"
        stripped = _strip_ts_comments(path.read_text(encoding="utf-8"))
        # Find React useState setters in SawtMascot.tsx
        setters = re.findall(r"const\s*\[\s*[A-Za-z0-9_]+\s*,\s*(set[A-Z][A-Za-z0-9_]*)\s*\]\s*=\s*useState", stripped)
        if setters and "requestAnimationFrame" in stripped:
            # Verify none of those state setters are invoked inside the animation loop body
            raf_idx = stripped.find("requestAnimationFrame")
            # Search surrounding effect block containing rAF
            effect_start = stripped.rfind("useEffect", 0, raf_idx)
            window_text = stripped[max(0, effect_start) : min(len(stripped), raf_idx + 2500)]
            bad_calls = [s for s in setters if re.search(rf"\b{re.escape(s)}\s*\(", window_text)]
            assert not bad_calls, (
                f"[{label}] 60fps React setState churn detected inside requestAnimationFrame loop "
                f"(F16/F17): {bad_calls}"
            )

    # Runtime verification in Chromium: rendered mascot SVG node identity stays stable over 1000ms.
    for label, url in (("web/", f"{web_server_url}/"), ("desktop/index.html", f"{desktop_server_url}/index.html")):
        _ctx, page, recorder = make_page(viewport={"width": 1280, "height": 800})
        page.goto(url, wait_until="domcontentloaded")
        page.wait_for_timeout(400)
        stability = page.evaluate(
            """async () => {
                const svgs = Array.from(document.querySelectorAll('svg')).filter(el => {
                    const r = el.getBoundingClientRect();
                    return r.width >= 18 && r.height >= 18;
                });
                if (svgs.length === 0) return { found: 0, stable: 0 };
                const tracked = svgs.slice(0, 8);
                await new Promise(r => setTimeout(r, 1000));
                const stillConnected = tracked.filter(el => el.isConnected).length;
                return { found: tracked.length, stable: stillConnected };
            }"""
        )
        assert stability["found"] >= 1 and stability["stable"] == stability["found"], (
            f"[{label}] SVG mascot nodes were unmounted/recreated during 1000ms animation window: {stability}"
        )
        recorder.assert_clean(f"{label} T2-A4")


def test_t2_a5_desktop_accessible_controls_zero_raw_select_and_empty_switch(
    desktop_server_url: str,
    make_page: Any,
) -> None:
    """T2-A5 (F16): Zero raw `<select>` elements and zero unlabeled `[role='switch']` controls across Desktop Hub."""
    _ctx, page, recorder = make_page(viewport={"width": 1280, "height": 800})
    page.goto(f"{desktop_server_url}/index.html", wait_until="domcontentloaded")
    wait_and_audit_glass(page, min_ready=3, timeout_ms=25_000, context_label="desktop/ T2-A5")

    nav_ids = (
        "desktop-nav-home",
        "desktop-nav-dictionary",
        "desktop-nav-snippets",
        "desktop-nav-style",
        "desktop-nav-models",
        "desktop-nav-appearance",
    )
    raw_select_hits: list[str] = []
    unlabeled_switches: list[str] = []

    for nav_id in nav_ids:
        require_visible_landmark(page, nav_id, feature_ref="F16 / Contract C.2").click()
        page.wait_for_timeout(200)
        audit = page.evaluate(
            r"""() => {
                const rawSelects = Array.from(document.querySelectorAll('select')).filter(el => {
                    const st = getComputedStyle(el);
                    return st.display !== 'none' && st.visibility !== 'hidden';
                }).length;

                const badSwitches = [];
                for (const sw of document.querySelectorAll('[role="switch"]')) {
                    const st = getComputedStyle(sw);
                    const r = sw.getBoundingClientRect();
                    if (st.display === 'none' || st.visibility === 'hidden' || r.width < 2 || r.height < 2) continue;
                    const ariaLabel = (sw.getAttribute('aria-label') || '').trim();
                    const labelledBy = (sw.getAttribute('aria-labelledby') || '').trim();
                    let labelText = '';
                    if (labelledBy) {
                        labelText = labelledBy.split(/\s+/).map(id => document.getElementById(id)?.innerText || '').join(' ').trim();
                    }
                    if (!labelText && sw.id) {
                        const lbl = document.querySelector(`label[for="${CSS.escape(sw.id)}"]`);
                        if (lbl) labelText = (lbl.innerText || '').trim();
                    }
                    if (!labelText) {
                        const parentLbl = sw.closest('label');
                        if (parentLbl) labelText = (parentLbl.innerText || '').trim();
                    }
                    if (!ariaLabel && !labelText) {
                        badSwitches.push({ id: sw.id || null, outer: sw.outerHTML.slice(0, 120) });
                    }
                }
                return { rawSelects, badSwitches };
            }"""
        )
        if audit["rawSelects"] > 0:
            raw_select_hits.append(f"{nav_id}: {audit['rawSelects']} raw <select>")
        if audit["badSwitches"]:
            unlabeled_switches.append(f"{nav_id}: {audit['badSwitches']}")

    assert not raw_select_hits, (
        f"Raw native `<select>` found in Desktop Hub (must use verbatim `GlassSelect`, F16): {raw_select_hits}"
    )
    assert not unlabeled_switches, (
        f"Empty/unlabeled `[role='switch']` found in Desktop Hub (`Switch label=\"\"` defect, F16): "
        f"{unlabeled_switches}"
    )
    recorder.assert_clean("desktop/ T2-A5")
