"""Tier 2 — Area C: Desktop Hub, Overlay & Rust Boundaries (T2-C1 .. T2-C7)."""

from __future__ import annotations

import re
from typing import Any

import pytest

from helpers.env_bootstrap import REPO_ROOT
from helpers.playwright_utils import (
    assert_no_horizontal_overflow,
    drag_slider_track,
    read_slider_bounds,
    require_visible_landmark,
    set_slider_via_keyboard,
)
from helpers.rust_tools import CargoTestResult, strip_rust_comments

pytestmark = [pytest.mark.tier2, pytest.mark.desktop]

DESKTOP_NAV_IDS: tuple[str, ...] = (
    "desktop-nav-home",
    "desktop-nav-dictionary",
    "desktop-nav-snippets",
    "desktop-nav-style",
    "desktop-nav-models",
    "desktop-nav-appearance",
)


def _toggle_desktop_language(page: Any) -> bool:
    """Locate and toggle Arabic/English language switch in Desktop Hub without private selectors."""
    # 1. Standard Contract C.2 `lang-toggle` if present
    lt = page.locator('[data-testid="lang-toggle"]').first
    if lt.count() > 0 and lt.is_visible():
        lt.click()
        page.wait_for_timeout(250)
        return True

    # 2. Check visible header/sidebar buttons with EN / AR / English / العربية labels
    btn = page.locator(
        'button:has-text("English"), button:has-text("EN"), button:has-text("العربية"), button:has-text("AR"), [role="radio"]:has-text("English"), [role="radio"]:has-text("العربية")'
    ).first
    if btn.count() > 0 and btn.is_visible():
        btn.click()
        page.wait_for_timeout(250)
        return True

    # 3. Check inside Appearance & Settings tab
    require_visible_landmark(page, "desktop-nav-appearance", feature_ref="F16 / Contract C.2").click()
    page.wait_for_timeout(200)
    btn2 = page.locator(
        '[data-testid="lang-toggle"], button:has-text("English"), button:has-text("EN"), [role="radio"]:has-text("English"), [role="radio"]:has-text("EN")'
    ).first
    if btn2.count() > 0 and btn2.is_visible():
        btn2.click()
        page.wait_for_timeout(250)
        return True
    return False


def test_t2_c1_desktop_appearance_slider_min_max_clamping(
    desktop_server_url: str,
    make_page: Any,
) -> None:
    """T2-C1 (F16, Contract D): Desktop sliders strictly clamp to blur `[0,100]`, opacity `[15,95]`, refraction `[0,100]`."""
    _ctx, page, recorder = make_page(viewport={"width": 1280, "height": 800})
    page.goto(f"{desktop_server_url}/index.html", wait_until="domcontentloaded")
    require_visible_landmark(page, "desktop-nav-appearance", feature_ref="F16 / Contract C.2").click()
    page.wait_for_timeout(250)

    specs = (
        ("desktop-slider-blur", 0.0, 100.0),
        ("desktop-slider-opacity", 15.0, 95.0),
        ("desktop-slider-refraction", 0.0, 100.0),
    )
    for testid, exp_min, exp_max in specs:
        slider = require_visible_landmark(page, testid, feature_ref="F16 / Contract C.2")
        lo, hi, _step = read_slider_bounds(slider)
        assert lo == exp_min and hi == exp_max, (
            f"[{testid}] Expected bounds [{exp_min}, {exp_max}] (Contract D), got [{lo}, {hi}]"
        )
        drag_low = drag_slider_track(page, slider, 0.5, -0.35, steps=8)
        assert exp_min <= drag_low <= exp_max
        key_low = set_slider_via_keyboard(page, slider, ["Home", "ArrowLeft", "ArrowLeft"])
        assert key_low == exp_min, f"[{testid}] Expected exact clamped min {exp_min}, got {key_low}"

        drag_high = drag_slider_track(page, slider, 0.5, 1.35, steps=8)
        assert exp_min <= drag_high <= exp_max
        key_high = set_slider_via_keyboard(page, slider, ["End", "ArrowRight", "ArrowRight"])
        assert key_high == exp_max, f"[{testid}] Expected exact clamped max {exp_max}, got {key_high}"

    recorder.assert_clean("desktop/ T2-C1")


def test_t2_c2_desktop_rtl_ltr_zero_horizontal_overflow_all_tabs(
    desktop_server_url: str,
    make_page: Any,
) -> None:
    """T2-C2 (F16): Zero horizontal overflow across all 6 tabs at `1280×800` & `820×600` in both RTL and LTR."""
    for vp in ({"width": 1280, "height": 800}, {"width": 820, "height": 600}):
        _ctx, page, recorder = make_page(viewport=vp)
        page.goto(f"{desktop_server_url}/index.html", wait_until="domcontentloaded")
        page.wait_for_timeout(300)

        init_dir = page.evaluate("() => document.documentElement.dir || 'rtl'")
        for nav_id in DESKTOP_NAV_IDS:
            require_visible_landmark(page, nav_id, feature_ref="F16 / Contract C.2").click()
            page.wait_for_timeout(150)
            assert_no_horizontal_overflow(page, tolerance=2, label=f"desktop/{init_dir}/{vp['width']}x{vp['height']}/{nav_id}")

        toggled = _toggle_desktop_language(page)
        assert toggled, "Could not find Arabic/English language toggle in Desktop Hub (F16)"
        new_dir = page.evaluate("() => document.documentElement.dir || ''")
        assert new_dir != init_dir and new_dir in ("rtl", "ltr"), (
            f"Desktop language toggle did not flip html[dir] ({init_dir!r} -> {new_dir!r})"
        )

        for nav_id in DESKTOP_NAV_IDS:
            require_visible_landmark(page, nav_id, feature_ref="F16 / Contract C.2").click()
            page.wait_for_timeout(150)
            assert_no_horizontal_overflow(page, tolerance=2, label=f"desktop/{new_dir}/{vp['width']}x{vp['height']}/{nav_id}")

        recorder.assert_clean(f"desktop/ T2-C2 {vp['width']}x{vp['height']}")


def test_t2_c3_desktop_empty_vocab_states_and_blank_submission_rejection(
    desktop_server_url: str,
    make_page: Any,
) -> None:
    """T2-C3 (F14-Desktop, F16): Dictionary & Snippets handle empty lists cleanly and reject whitespace-only submissions."""
    _ctx, page, recorder = make_page(viewport={"width": 1280, "height": 800})
    page.goto(f"{desktop_server_url}/index.html", wait_until="domcontentloaded")

    for nav_id, label in (("desktop-nav-dictionary", "Dictionary"), ("desktop-nav-snippets", "Snippets")):
        require_visible_landmark(page, nav_id, feature_ref="F16 / Contract C.2").click()
        page.wait_for_timeout(200)
        main = page.locator("main").first if page.locator("main").count() > 0 else page.locator("body")

        def _row_count() -> int:
            return main.evaluate(
                """el => {
                    const items = el.querySelectorAll('li, tbody tr, [data-testid*="entry"], [data-testid*="row"]');
                    return items.length;
                }"""
            )

        before_rows = _row_count()
        raw = main.locator(
            'input:not([type="range"]):not([type="checkbox"]):not([type="radio"]):not([type="hidden"]):not([type="search"]):not([role="combobox"]), textarea'
        )
        vis_inputs = [raw.nth(i) for i in range(raw.count()) if raw.nth(i).is_visible()]
        if len(vis_inputs) >= 2:
            vis_inputs[0].fill("   ")
            vis_inputs[1].fill("   ")
            submit = main.locator(
                'button[type="submit"], button:has-text("إضافة"), button:has-text("حفظ"), button:has-text("Add"), button:has-text("Save")'
            ).first
            if submit.count() > 0 and submit.is_visible() and submit.is_enabled():
                submit.click()
                page.wait_for_timeout(200)
            after_rows = _row_count()
            assert after_rows == before_rows, (
                f"[{label}] Whitespace-only entry was erroneously added (rows {before_rows} -> {after_rows}, F14-Desktop)"
            )

    recorder.assert_clean("desktop/ T2-C3")


def test_t2_c4_desktop_snooze_expiry_and_rapid_ui_toggle(
    desktop_server_url: str,
    cargo_test_result: CargoTestResult,
    make_page: Any,
) -> None:
    """T2-C4 (F15, Contract B): Rust snooze boundary unit tests pass AND UI rapid snooze/wake stays consistent."""
    assert cargo_test_result.returncode == 0 and cargo_test_result.total_failed_count == 0, (
        f"cargo test failed:\n{cargo_test_result.tail(40)}"
    )
    snooze_tests = cargo_test_result.matching_passed(r"snooze|sleep")
    assert snooze_tests, (
        f"Expected passing Rust unit test(s) covering snooze expiry/duration boundaries (F15, Contract B). "
        f"Passed tests: {cargo_test_result.passed_tests}"
    )

    _ctx, page, recorder = make_page(viewport={"width": 1280, "height": 800})
    page.goto(f"{desktop_server_url}/index.html", wait_until="domcontentloaded")
    snooze_btn = page.locator('[data-testid="desktop-snooze-15m"]').first
    if snooze_btn.count() == 0 or not snooze_btn.is_visible():
        require_visible_landmark(page, "desktop-nav-appearance", feature_ref="F16 / Contract C.2").click()
        page.wait_for_timeout(200)

    for _ in range(3):
        require_visible_landmark(page, "desktop-snooze-15m", feature_ref="F15 / Contract C.2").click()
        page.wait_for_timeout(120)
        require_visible_landmark(page, "desktop-wake-now", feature_ref="F15 / Contract C.2").click()
        page.wait_for_timeout(120)

    assert require_visible_landmark(page, "desktop-snooze-15m", feature_ref="F15 / Contract C.2").is_visible()
    recorder.assert_clean("desktop/ T2-C4")


def test_t2_c5_rust_legacy_v15_config_serde_default_migration(
    cargo_test_result: CargoTestResult,
) -> None:
    """T2-C5 (F15, Contract B.1/D): `AppConfig` uses `#[serde(default)]` and Rust tests legacy v1.5.0 JSON migration."""
    cfg_path = REPO_ROOT / "desktop" / "src-tauri" / "src" / "config.rs"
    assert cfg_path.is_file(), f"Missing Rust config module: {cfg_path}"
    code = strip_rust_comments(cfg_path.read_text(encoding="utf-8"))

    assert re.search(r"#\[serde\([^)]*\bdefault\b[^)]*\)\]", code), (
        "desktop/src-tauri/src/config.rs must annotate `AppConfig` with `#[serde(default)]` "
        "for backward-compatible v1.5.0 config.json migration (Contract B.1)"
    )
    required_fields = (
        "pill_blur",
        "pill_opacity",
        "pill_refraction",
        "pill_scale",
        "pill_style",
        "pill_x",
        "pill_y",
        "show_flow_bar_always",
        "snooze_duration_min",
        "snooze_until_ms",
        "hide_in_screen_capture",
        "sound_enabled",
        "dictionary",
        "snippets",
    )
    missing = [f for f in required_fields if not re.search(rf"\b{f}\b", code)]
    assert not missing, (
        f"desktop/src-tauri/src/config.rs missing Contract B.1 fields: {missing}"
    )

    assert cargo_test_result.returncode == 0 and cargo_test_result.total_failed_count == 0
    legacy_tests = cargo_test_result.matching_passed(
        r"(config.*(legacy|v1_?5|migrat|default|compat|deserializ))|(legacy.*config)|(v1_?5.*config)"
    )
    assert legacy_tests, (
        f"Expected passing Rust unit test verifying legacy v1.5.0 config.json deserialization (Contract B.1). "
        f"Passed tests: {cargo_test_result.passed_tests}"
    )


def test_t2_c6_rust_monitor_disconnect_bounds_clamping(
    cargo_test_result: CargoTestResult,
) -> None:
    """T2-C6 (F15, Contract B): Rust unit test verifies off-screen monitor coordinate clamping."""
    assert cargo_test_result.returncode == 0 and cargo_test_result.total_failed_count == 0, (
        f"cargo test failed:\n{cargo_test_result.tail(40)}"
    )
    clamp_tests = cargo_test_result.matching_passed(r"clamp|monitor|bounds|offscreen|position")
    assert clamp_tests, (
        f"Expected passing Rust unit test covering monitor-bounds coordinate clamping (F15). "
        f"Passed tests: {cargo_test_result.passed_tests}"
    )


def test_t2_c7_desktop_overlay_rapid_toggle_and_menu_dismiss(
    desktop_server_url: str,
    make_page: Any,
) -> None:
    """T2-C7 (F15, Contract C.2): Rapid overlay micro-bar/recording toggle and `Escape` snooze-menu dismiss stay clean."""
    _ctx, page, recorder = make_page(viewport={"width": 480, "height": 220})
    page.goto(f"{desktop_server_url}/overlay.html", wait_until="domcontentloaded")
    page.wait_for_timeout(300)

    # Normalize to resting micro-bar
    cancel = page.locator('[data-testid="overlay-cancel-btn"]').first
    if cancel.count() > 0 and cancel.is_visible():
        cancel.click()
        page.wait_for_timeout(150)

    for _ in range(4):
        micro = require_visible_landmark(page, "overlay-micro-bar", feature_ref="F15 / Contract C.2")
        micro.click()
        page.wait_for_timeout(120)
        require_visible_landmark(page, "overlay-recording-pill", feature_ref="F15 / Contract C.2")
        require_visible_landmark(page, "overlay-cancel-btn", feature_ref="F15 / Contract C.2").click()
        page.wait_for_timeout(120)

    micro = require_visible_landmark(page, "overlay-micro-bar", feature_ref="F15 / Contract C.2")
    micro.click(button="right")
    page.wait_for_timeout(150)
    menu = require_visible_landmark(page, "overlay-snooze-menu", feature_ref="F15 / Contract C.2")
    assert menu.is_visible()

    page.keyboard.press("Escape")
    page.wait_for_timeout(180)
    if menu.is_visible():
        # Click neutral background outside menu to dismiss if menu dismisses on outside click
        page.mouse.click(4, 4)
        page.wait_for_timeout(180)
    assert not menu.is_visible(), (
        "`overlay-snooze-menu` did not close on Escape or outside click (F15)"
    )

    box = micro.bounding_box()
    assert box is not None and box["width"] <= 160 and box["height"] <= 52, (
        f"Resting micro-bar lost compact geometry after rapid toggling: {box}"
    )
    recorder.assert_clean("desktop/overlay T2-C7")
