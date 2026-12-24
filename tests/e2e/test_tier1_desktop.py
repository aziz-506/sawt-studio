"""Tier 1 — Area C: Desktop Hub, OverlayPill & Rust Backend (T1-C1 .. T1-C8)."""

from __future__ import annotations

import json
import re
from typing import Any

import pytest

from helpers.env_bootstrap import REPO_ROOT
from helpers.playwright_utils import (
    assert_slider_webgl_active,
    drag_slider_track,
    locate_desktop_snooze_control,
    locate_desktop_vocab_form,
    png_pixel_diff_ratio,
    read_slider_value,
    require_visible_landmark,
    set_slider_via_keyboard,
    wait_and_audit_glass,
)
from helpers.rust_tools import CargoTestResult

pytestmark = [pytest.mark.tier1, pytest.mark.desktop]

DESKTOP_NAV_IDS: tuple[str, ...] = (
    "desktop-nav-home",
    "desktop-nav-dictionary",
    "desktop-nav-snippets",
    "desktop-nav-style",
    "desktop-nav-models",
    "desktop-nav-appearance",
)


def _add_and_delete_vocab_entry(page: Any, key_text: str, val_text: str, section_label: str) -> None:
    """Opaque-box CRUD helper for Dictionary and Snippets panels (no private selectors)."""
    main = page.locator("main").first if page.locator("main").count() > 0 else page.locator("body")
    before_text = main.inner_text()
    assert key_text not in before_text and val_text not in before_text, (
        f"[{section_label}] Test token ({key_text!r} / {val_text!r}) already present before add "
        f"(would cause vacuous CRUD check)"
    )

    _form_container, inputs, submit = locate_desktop_vocab_form(page, section_label)
    inputs[0].fill(key_text)
    inputs[1].fill(val_text)
    assert submit.is_enabled(), (
        f"[{section_label}] Add/Save submit button stayed disabled after filling both required inputs (F14-Desktop)"
    )
    submit.click()
    page.wait_for_timeout(250)

    body_text = main.inner_text()
    assert key_text in body_text and val_text in body_text, (
        f"[{section_label}] Newly added entry ({key_text!r} -> {val_text!r}) did not render in list (F14-Desktop)"
    )

    # Locate the rendered non-form entry row containing BOTH key and value, then click its delete/remove button.
    deleted = page.evaluate(
        """([keyNeedle, valNeedle]) => {
            const matches = [];
            for (const el of document.querySelectorAll('li, tr, div, article')) {
                if (el.closest('form')) continue;
                const txt = (el.innerText || '');
                if (!txt.includes(keyNeedle) || !txt.includes(valNeedle)) continue;
                const btns = Array.from(el.querySelectorAll('button')).filter(b => {
                    if (b.closest('form')) return false;
                    const st = getComputedStyle(b);
                    return st.display !== 'none' && st.visibility !== 'hidden';
                });
                if (btns.length === 0) continue;
                matches.push({ el, len: txt.length, btns });
            }
            // Pick tightest enclosing non-form row container containing the entry text and a delete button
            matches.sort((a, b) => a.len - b.len);
            for (const m of matches) {
                const delBtn = m.btns.find(b => {
                    const sig = `${b.getAttribute('aria-label') || ''} ${b.getAttribute('title') || ''} ${b.innerText || ''}`;
                    return /(حذف|إزالة|delete|remove|trash|×|✕)/i.test(sig);
                }) || m.btns[m.btns.length - 1];
                if (delBtn) {
                    delBtn.click();
                    return true;
                }
            }
            return false;
        }""",
        [key_text, val_text],
    )
    assert deleted, f"[{section_label}] Could not locate delete button for entry {key_text!r}"
    page.wait_for_timeout(250)
    after_text = main.inner_text()
    assert key_text not in after_text and val_text not in after_text, (
        f"[{section_label}] Entry ({key_text!r} / {val_text!r}) remained visible after clicking delete (F14-Desktop)"
    )


def _ensure_overlay_resting(page: Any) -> Any:
    micro = page.locator('[data-testid="overlay-micro-bar"]').first
    if micro.count() > 0 and micro.is_visible():
        return micro
    cancel = page.locator('[data-testid="overlay-cancel-btn"]').first
    if cancel.count() > 0 and cancel.is_visible():
        cancel.click()
        page.wait_for_timeout(250)
    return require_visible_landmark(page, "overlay-micro-bar", feature_ref="F15 / Contract C.2")


def _ensure_overlay_recording(page: Any) -> Any:
    pill = page.locator('[data-testid="overlay-recording-pill"]').first
    if pill.count() > 0 and pill.is_visible():
        return pill
    micro = _ensure_overlay_resting(page)
    micro.hover()
    page.wait_for_timeout(120)
    micro.click()
    page.wait_for_timeout(250)
    return require_visible_landmark(page, "overlay-recording-pill", feature_ref="F15 / Contract C.2")


def test_t1_c1_desktop_hub_navigation_all_six_tabs(
    desktop_server_url: str,
    make_page: Any,
) -> None:
    """T1-C1 (F16, Contract C.2): All 6 `desktop-nav-*` tabs load and update workspace with zero errors."""
    _ctx, page, recorder = make_page(viewport={"width": 1280, "height": 800})
    page.goto(f"{desktop_server_url}/index.html", wait_until="domcontentloaded")
    wait_and_audit_glass(page, min_ready=3, context_label="desktop/ T1-C1")

    seen_panels: set[str] = set()
    for nav_id in DESKTOP_NAV_IDS:
        nav_btn = require_visible_landmark(page, nav_id, feature_ref="F16 / Contract C.2")
        nav_btn.click()
        page.wait_for_timeout(220)
        main = page.locator("main").first if page.locator("main").count() > 0 else page.locator("body")
        panel_text = main.inner_text().strip()
        assert len(panel_text) > 10, f"Workspace panel appeared empty after clicking `{nav_id}`"
        seen_panels.add(panel_text)

    assert len(seen_panels) >= 4, (
        f"Clicking all 6 desktop navigation tabs did not meaningfully switch workspace views "
        f"(only {len(seen_panels)} distinct panel snapshots)"
    )
    recorder.assert_clean("desktop/ T1-C1")


def test_t1_c2_desktop_appearance_sliders_defaults_and_live_preview(
    desktop_server_url: str,
    make_page: Any,
) -> None:
    """T1-C2 (F16, Contract C.2/D): Desktop Appearance live preview & sliders default to 55/62/65 and react live."""
    _ctx, page, recorder = make_page(viewport={"width": 1280, "height": 800})
    page.goto(f"{desktop_server_url}/index.html", wait_until="domcontentloaded")
    require_visible_landmark(page, "desktop-nav-appearance", feature_ref="F16 / Contract C.2").click()
    page.wait_for_timeout(300)

    preview = require_visible_landmark(page, "desktop-pill-preview", feature_ref="F16 / Contract C.2")
    s_blur = require_visible_landmark(page, "desktop-slider-blur", feature_ref="F16 / Contract C.2")
    s_opacity = require_visible_landmark(page, "desktop-slider-opacity", feature_ref="F16 / Contract C.2")
    s_refract = require_visible_landmark(page, "desktop-slider-refraction", feature_ref="F16 / Contract C.2")

    for name, loc in (("blur", s_blur), ("opacity", s_opacity), ("refraction", s_refract)):
        assert_slider_webgl_active(loc, label=f"desktop/{name}")

    assert read_slider_value(s_blur) == 55.0, (
        f"Expected desktop-slider-blur default 55 (Contract D), got {read_slider_value(s_blur)}"
    )
    assert read_slider_value(s_opacity) == 62.0, (
        f"Expected desktop-slider-opacity default 62 (Contract D), got {read_slider_value(s_opacity)}"
    )
    assert read_slider_value(s_refract) == 65.0, (
        f"Expected desktop-slider-refraction default 65 (Contract D), got {read_slider_value(s_refract)}"
    )

    low_b = set_slider_via_keyboard(page, s_blur, "Home")
    low_o = set_slider_via_keyboard(page, s_opacity, "Home")
    low_r = set_slider_via_keyboard(page, s_refract, "Home")
    page.wait_for_timeout(200)
    low_html = preview.inner_html()
    low_png = preview.screenshot()

    high_b = drag_slider_track(page, s_blur, 0.1, 0.95)
    high_o = drag_slider_track(page, s_opacity, 0.1, 0.95)
    high_r = drag_slider_track(page, s_refract, 0.1, 0.95)
    assert high_b > low_b and high_o > low_o and high_r > low_r, (
        f"Desktop sliders failed to respond to drag: {(low_b, low_o, low_r)} -> {(high_b, high_o, high_r)}"
    )
    page.wait_for_timeout(250)
    high_html = preview.inner_html()
    high_png = preview.screenshot()

    diff = png_pixel_diff_ratio(low_png, high_png)
    assert (low_html != high_html) or (diff > 0.0), (
        f"Adjusting Desktop Appearance sliders did not update `desktop-pill-preview` (diff={diff:.4f})"
    )
    recorder.assert_clean("desktop/ T1-C2")


def test_t1_c3_desktop_snooze_15m_and_wake_now(
    desktop_server_url: str,
    make_page: Any,
) -> None:
    """T1-C3 (F15, F16, Contract B.2/C.2): `desktop-snooze-15m` enters 15-min snooze and `desktop-wake-now` ends it."""
    _ctx, page, recorder = make_page(viewport={"width": 1280, "height": 800})
    page.goto(f"{desktop_server_url}/index.html", wait_until="domcontentloaded")

    snooze_btn = locate_desktop_snooze_control(page, "desktop-snooze-15m")
    countdown_re = re.compile(r"\b1[45]:[0-5]\d\b")
    banner_re = re.compile(
        r"في وضع النوم|مخفي حالياً|سيعود تلقائياً|is snoozed|auto-wakes in",
        re.IGNORECASE,
    )

    body_before = page.locator("body").inner_text()
    cd_before = len(countdown_re.findall(body_before))
    banner_before = bool(banner_re.search(body_before))
    wake_loc = page.locator('[data-testid="desktop-wake-now"]').first
    wake_vis_before = wake_loc.count() > 0 and wake_loc.is_visible()
    wake_text_before = wake_loc.inner_text().strip() if wake_vis_before else ""

    snooze_btn.click()
    page.wait_for_timeout(300)

    wake_btn = locate_desktop_snooze_control(page, "desktop-wake-now")
    body_snoozed = page.locator("body").inner_text()
    cd_snoozed = len(countdown_re.findall(body_snoozed))
    banner_snoozed = bool(banner_re.search(body_snoozed))
    wake_text_snoozed = wake_btn.inner_text().strip()

    snooze_entered = (
        cd_snoozed > cd_before
        or (not wake_vis_before and wake_btn.is_visible())
        or (wake_text_snoozed != wake_text_before and bool(countdown_re.search(wake_text_snoozed)))
        or (not banner_before and banner_snoozed)
    )
    assert snooze_entered, (
        f"Clicking `desktop-snooze-15m` produced no observable snooze countdown/banner transition "
        f"(F15): countdown_count {cd_before}->{cd_snoozed}, wake_vis_before={wake_vis_before}, "
        f"wake_text={wake_text_before!r}->{wake_text_snoozed!r}"
    )

    wake_btn.click()
    page.wait_for_timeout(300)
    body_after = page.locator("body").inner_text()
    cd_after = len(countdown_re.findall(body_after))
    banner_after = bool(banner_re.search(body_after))
    wake_loc_after = page.locator('[data-testid="desktop-wake-now"]').first
    wake_vis_after = wake_loc_after.count() > 0 and wake_loc_after.is_visible()
    wake_text_after = wake_loc_after.inner_text().strip() if wake_vis_after else ""

    if cd_snoozed > cd_before:
        assert cd_after <= cd_before, (
            f"Snooze countdown did not disappear after clicking `desktop-wake-now` "
            f"(F15): countdown_count {cd_snoozed}->{cd_after} (baseline {cd_before})"
        )
    snooze_cleared = (
        cd_after < cd_snoozed
        or (not wake_vis_before and not wake_vis_after)
        or (wake_text_after != wake_text_snoozed and not countdown_re.search(wake_text_after))
        or (banner_snoozed and not banner_after)
    )
    assert snooze_cleared, (
        f"Clicking `desktop-wake-now` did not clear active snooze state (F15): "
        f"countdown_count {cd_snoozed}->{cd_after}, wake_text={wake_text_snoozed!r}->{wake_text_after!r}"
    )
    assert locate_desktop_snooze_control(page, "desktop-snooze-15m").is_visible(), (
        "Expected awake state (`desktop-snooze-15m` available) after clicking `desktop-wake-now` (F15)"
    )
    recorder.assert_clean("desktop/ T1-C3")


def test_t1_c4_desktop_dictionary_and_snippets_crud(
    desktop_server_url: str,
    make_page: Any,
) -> None:
    """T1-C4 (F14-Desktop, F16, Contract B.1/C.2): Dictionary & Snippets add, display, and delete cleanly."""
    _ctx, page, recorder = make_page(viewport={"width": 1280, "height": 800})
    page.goto(f"{desktop_server_url}/index.html", wait_until="domcontentloaded")

    require_visible_landmark(page, "desktop-nav-dictionary", feature_ref="F16 / Contract C.2").click()
    page.wait_for_timeout(250)
    _add_and_delete_vocab_entry(page, "مصطلح اختباري ٩٠١", "E2E-Dict-Flow-901", "Dictionary")

    require_visible_landmark(page, "desktop-nav-snippets", feature_ref="F16 / Contract C.2").click()
    page.wait_for_timeout(250)
    _add_and_delete_vocab_entry(page, "مختصر اختباري ٩٠٢", "e2e-snippet-902@sawtstudio.dev", "Snippets")
    recorder.assert_clean("desktop/ T1-C4")


def test_t1_c5_desktop_overlay_compact_resting_micro_bar(
    desktop_server_url: str,
    make_page: Any,
) -> None:
    """T1-C5 (F15, Contract C.2): Resting `overlay-micro-bar` has compact geometry (`<= 160x52px`) & smooth hover."""
    _ctx, page, recorder = make_page(viewport={"width": 480, "height": 200})
    page.goto(f"{desktop_server_url}/overlay.html", wait_until="domcontentloaded")
    page.wait_for_timeout(350)

    micro = _ensure_overlay_resting(page)
    box = micro.bounding_box()
    assert box is not None, "overlay-micro-bar has no bounding box"
    assert box["width"] <= 160 and box["height"] <= 52, (
        f"Desktop resting `overlay-micro-bar` is oversized ({box['width']:.1f}x{box['height']:.1f}px; "
        f"F15 requires compact <= 160x52px, far smaller than legacy 480x116px)"
    )

    micro.hover()
    page.wait_for_timeout(250)
    hover_box = micro.bounding_box()
    assert hover_box is not None and hover_box["width"] > 0 and hover_box["height"] > 0
    recorder.assert_clean("desktop/overlay T1-C5")


def test_t1_c6_desktop_overlay_compact_recording_pill_and_cancel(
    desktop_server_url: str,
    make_page: Any,
) -> None:
    """T1-C6 (F15, Contract C.2): Active `overlay-recording-pill` is compact (`<= 280x64px`) with `✓`/`×` controls."""
    _ctx, page, recorder = make_page(viewport={"width": 480, "height": 200})
    page.goto(f"{desktop_server_url}/overlay.html", wait_until="domcontentloaded")
    page.wait_for_timeout(350)

    pill = _ensure_overlay_recording(page)
    box = pill.bounding_box()
    assert box is not None, "overlay-recording-pill has no bounding box"
    assert box["width"] <= 280 and box["height"] <= 64, (
        f"Desktop active `overlay-recording-pill` is oversized ({box['width']:.1f}x{box['height']:.1f}px; "
        f"F15 requires compact <= 280x64px vs legacy 462x116px)"
    )

    confirm_btn = require_visible_landmark(page, "overlay-confirm-btn", feature_ref="F15 / Contract C.2")
    cancel_btn = require_visible_landmark(page, "overlay-cancel-btn", feature_ref="F15 / Contract C.2")
    assert confirm_btn.is_visible() and cancel_btn.is_visible()

    cancel_btn.click()
    page.wait_for_timeout(250)
    micro = require_visible_landmark(page, "overlay-micro-bar", feature_ref="F15 / Contract C.2")
    assert micro.is_visible(), "Clicking `overlay-cancel-btn` did not return to resting `overlay-micro-bar`"
    recorder.assert_clean("desktop/overlay T1-C6")


def test_t1_c7_desktop_overlay_right_click_snooze_menu(
    desktop_server_url: str,
    make_page: Any,
) -> None:
    """T1-C7 (F15, Contract C.2): Right-clicking `overlay-micro-bar` opens `overlay-snooze-menu` with 15-min snooze."""
    _ctx, page, recorder = make_page(viewport={"width": 480, "height": 220})
    page.goto(f"{desktop_server_url}/overlay.html", wait_until="domcontentloaded")
    page.wait_for_timeout(350)

    micro = _ensure_overlay_resting(page)
    micro.click(button="right")
    page.wait_for_timeout(200)

    menu = require_visible_landmark(page, "overlay-snooze-menu", feature_ref="F15 / Contract C.2")
    menu_text = menu.inner_text()
    assert "15" in menu_text, (
        f"`overlay-snooze-menu` did not display a 15-minute sleep/snooze option (F15): {menu_text!r}"
    )

    opt_15 = menu.locator('button:has-text("15"), [role="menuitem"]:has-text("15")').first
    assert opt_15.count() > 0 and opt_15.is_visible(), (
        f"No clickable 15-minute option found inside `overlay-snooze-menu`: {menu_text!r}"
    )
    opt_15.click()
    page.wait_for_function(
        """() => {
            const isVis = (sel) => {
                const el = document.querySelector(sel);
                if (!el) return false;
                const st = getComputedStyle(el);
                const r = el.getBoundingClientRect();
                return st.display !== 'none' && st.visibility !== 'hidden'
                    && parseFloat(st.opacity) > 0.05 && r.width > 2 && r.height > 2;
            };
            return !isVis('[data-testid="overlay-snooze-menu"]')
                && !isVis('[data-testid="overlay-micro-bar"]');
        }""",
        polling=150,
        timeout=5_000,
    )
    assert not menu.is_visible(), "`overlay-snooze-menu` stayed visible after clicking 15-minute snooze (F15)"
    assert not micro.is_visible(), "`overlay-micro-bar` remained active/visible instead of snoozing (F15)"
    recorder.assert_clean("desktop/overlay T1-C7")


def test_t1_c8_desktop_rust_cargo_test_and_tauri_capabilities(
    cargo_test_result: CargoTestResult,
) -> None:
    """T1-C8 (F14, F15, Contract B): `cargo test` passes ABI + >=5 tests; `tauri.conf.json` compact & drag/size caps set."""
    assert cargo_test_result.returncode == 0 and cargo_test_result.total_failed_count == 0, (
        f"Desktop Rust `cargo test` failed (rc={cargo_test_result.returncode}, "
        f"failed={cargo_test_result.failed_tests}):\n{cargo_test_result.tail(50)}"
    )
    assert "engine::tests::verify_transcribe_cpp_v060_abi_struct_sizes" in cargo_test_result.passed_tests, (
        "Preserved `engine::tests::verify_transcribe_cpp_v060_abi_struct_sizes` invariant test did not pass! "
        f"Passed tests: {cargo_test_result.passed_tests}"
    )
    assert len(cargo_test_result.passed_tests) >= 5, (
        f"Expected >= 5 passing Rust unit tests covering Contract B config/clamping/snooze/postprocess "
        f"(F14/F15), got only {len(cargo_test_result.passed_tests)}: {cargo_test_result.passed_tests}"
    )

    tauri_conf_path = REPO_ROOT / "desktop" / "src-tauri" / "tauri.conf.json"
    assert tauri_conf_path.is_file(), f"Missing {tauri_conf_path}"
    tauri_conf = json.loads(tauri_conf_path.read_text(encoding="utf-8"))
    windows = tauri_conf.get("app", {}).get("windows", [])
    overlay_win = next((w for w in windows if w.get("label") == "overlay"), None)
    assert overlay_win is not None, "Missing `overlay` window definition in tauri.conf.json (F15)"
    w_px = int(overlay_win.get("width", 9999))
    h_px = int(overlay_win.get("height", 9999))
    assert w_px < 480 and h_px < 116, (
        f"Overlay window in tauri.conf.json still uses legacy oversized canvas {w_px}x{h_px}px "
        f"(F15 requires width < 480 and height < 116)"
    )

    caps_path = REPO_ROOT / "desktop" / "src-tauri" / "capabilities" / "default.json"
    assert caps_path.is_file(), f"Missing {caps_path}"
    caps = json.loads(caps_path.read_text(encoding="utf-8"))
    perms = set(caps.get("permissions", []))
    required_perms = {"core:window:allow-start-dragging", "core:window:allow-set-size"}
    missing_perms = sorted(required_perms - perms)
    assert not missing_perms, (
        f"Missing required Tauri v2 overlay capabilities in capabilities/default.json (F15): "
        f"{missing_perms}. Present: {sorted(perms)}"
    )
