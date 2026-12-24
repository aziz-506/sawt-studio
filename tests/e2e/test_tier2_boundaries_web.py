"""Tier 2 — Area B: Web Playground & Responsive Boundaries (T2-B1 .. T2-B6)."""

from __future__ import annotations

import math
from typing import Any

import pytest

from helpers.playwright_utils import (
    assert_no_blue_drag_guides,
    assert_no_horizontal_overflow,
    drag_slider_track,
    read_slider_bounds,
    read_slider_value,
    require_landmark,
    require_visible_landmark,
    set_slider_via_keyboard,
)

pytestmark = [pytest.mark.tier2, pytest.mark.web]


def test_t2_b1_web_slider_min_max_clamping(
    web_server_url: str,
    make_page: Any,
) -> None:
    """T2-B1 (F17, Contract D): Web playground sliders strictly clamp to blur `[0,100]`, opacity `[15,95]`, refraction `[0,100]`."""
    _ctx, page, recorder = make_page(viewport={"width": 1280, "height": 800})
    page.goto(f"{web_server_url}/", wait_until="domcontentloaded")
    require_visible_landmark(page, "pill-playground", feature_ref="F17 / Contract C.2")

    specs = (
        ("slider-blur", 0.0, 100.0),
        ("slider-opacity", 15.0, 95.0),
        ("slider-refraction", 0.0, 100.0),
    )
    for testid, exp_min, exp_max in specs:
        slider = require_visible_landmark(page, testid, feature_ref="F17 / Contract C.2")
        lo, hi, _step = read_slider_bounds(slider)
        assert lo == exp_min and hi == exp_max, (
            f"[{testid}] Expected bounds [{exp_min}, {exp_max}] (Contract D), got [{lo}, {hi}]"
        )

        # Overshoot left with pointer drag, then keyboard Home + ArrowLeft
        drag_low = drag_slider_track(page, slider, 0.5, -0.35, steps=8)
        assert exp_min <= drag_low <= exp_max, f"[{testid}] Pointer left-overshoot out of range: {drag_low}"
        key_low = set_slider_via_keyboard(page, slider, ["Home", "ArrowLeft", "ArrowLeft"])
        assert key_low == exp_min, f"[{testid}] Expected exact clamped min {exp_min}, got {key_low}"

        # Overshoot right with pointer drag, then keyboard End + ArrowRight
        drag_high = drag_slider_track(page, slider, 0.5, 1.35, steps=8)
        assert exp_min <= drag_high <= exp_max, f"[{testid}] Pointer right-overshoot out of range: {drag_high}"
        key_high = set_slider_via_keyboard(page, slider, ["End", "ArrowRight", "ArrowRight"])
        assert key_high == exp_max, f"[{testid}] Expected exact clamped max {exp_max}, got {key_high}"

    recorder.assert_clean("web/ T2-B1")


def test_t2_b2_mid_recording_drag_does_not_trigger_snooze(
    web_server_url: str,
    make_page: Any,
) -> None:
    """T2-B2 (F7, F17): Dragging the active recording pill to bottom-center NEVER triggers snooze."""
    _ctx, page, recorder = make_page(viewport={"width": 1280, "height": 800})
    page.goto(f"{web_server_url}/", wait_until="domcontentloaded")
    require_visible_landmark(page, "pill-playground", feature_ref="F17 / Contract C.2")
    stage = require_visible_landmark(page, "floating-pill-stage", feature_ref="F17 / Contract C.2")
    rec_btn = require_visible_landmark(page, "pill-state-recording", feature_ref="F17 / Contract C.2")
    rec_btn.click()
    page.wait_for_timeout(200)

    handle = require_visible_landmark(page, "floating-pill-handle", feature_ref="F17 / Contract C.2")
    stage_box = stage.bounding_box()
    before = handle.bounding_box()
    assert stage_box and before

    cx = before["x"] + before["width"] / 2.0
    cy = before["y"] + before["height"] / 2.0
    target_x = stage_box["x"] + stage_box["width"] / 2.0
    target_y = stage_box["y"] + stage_box["height"] - 18.0

    page.mouse.move(cx, cy)
    page.mouse.down()
    page.mouse.move(target_x, target_y, steps=10)
    assert_no_blue_drag_guides(page, label="web/ T2-B2 mid-recording drag")
    page.mouse.up()
    page.wait_for_timeout(250)

    # Pill must still be awake & recording (NOT transitioned into snoozed state).
    assert handle.is_visible(), (
        "Dragging active recording pill to bottom-center hid/snoozed it (mid-recording drag MUST NOT snooze!)"
    )
    snoozed_loc = page.locator('[data-testid="pill-state-snoozed"]').first
    if snoozed_loc.count() > 0:
        is_snoozed = (
            snoozed_loc.get_attribute("aria-pressed") == "true"
            or snoozed_loc.get_attribute("aria-checked") == "true"
            or snoozed_loc.get_attribute("aria-selected") == "true"
            or snoozed_loc.get_attribute("data-state") in ("active", "on", "snoozed")
        )
        assert not is_snoozed, "Mid-recording drag erroneously triggered `pill-state-snoozed` (F7/F17)"

    after = handle.bounding_box()
    assert after is not None
    dist = math.hypot(
        (after["x"] + after["width"] / 2.0) - cx,
        (after["y"] + after["height"] / 2.0) - cy,
    )
    assert dist >= 10.0 or abs(target_y - cy) < 15.0, (
        f"Recording pill failed to reposition cleanly during drag: before={before}, after={after}"
    )
    recorder.assert_clean("web/ T2-B2")


def test_t2_b3_extreme_out_of_stage_drag_clamping(
    web_server_url: str,
    make_page: Any,
) -> None:
    """T2-B3 (F17): Dragging `floating-pill-handle` far outside `floating-pill-stage` clamps strictly inside stage."""
    _ctx, page, recorder = make_page(viewport={"width": 1280, "height": 800})
    page.goto(f"{web_server_url}/", wait_until="domcontentloaded")
    stage = require_visible_landmark(page, "floating-pill-stage", feature_ref="F17 / Contract C.2")
    handle = require_visible_landmark(page, "floating-pill-handle", feature_ref="F17 / Contract C.2")

    def _drag_to(tx: float, ty: float) -> dict[str, float]:
        b = handle.bounding_box()
        assert b is not None
        page.mouse.move(b["x"] + b["width"] / 2.0, b["y"] + b["height"] / 2.0)
        page.mouse.down()
        page.mouse.move(tx, ty, steps=10)
        page.mouse.up()
        page.wait_for_timeout(180)
        after = handle.bounding_box()
        assert after is not None
        return after

    s_box = stage.bounding_box()
    assert s_box is not None

    # Extreme top-left overshoot (-300px)
    tl_box = _drag_to(s_box["x"] - 300.0, s_box["y"] - 300.0)
    s_now = stage.bounding_box()
    assert s_now is not None
    assert tl_box["x"] >= s_now["x"] - 4 and tl_box["y"] >= s_now["y"] - 4, (
        f"Pill escaped top-left stage bounds after extreme drag: pill={tl_box}, stage={s_now}"
    )
    assert tl_box["x"] + tl_box["width"] <= s_now["x"] + s_now["width"] + 4
    assert tl_box["y"] + tl_box["height"] <= s_now["y"] + s_now["height"] + 4

    # Extreme bottom-right overshoot (+500px)
    br_box = _drag_to(s_now["x"] + s_now["width"] + 500.0, s_now["y"] + s_now["height"] + 500.0)
    s_now2 = stage.bounding_box()
    assert s_now2 is not None
    assert br_box["x"] >= s_now2["x"] - 4 and br_box["y"] >= s_now2["y"] - 4
    assert br_box["x"] + br_box["width"] <= s_now2["x"] + s_now2["width"] + 4, (
        f"Pill escaped right stage bound after extreme drag: pill={br_box}, stage={s_now2}"
    )
    assert br_box["y"] + br_box["height"] <= s_now2["y"] + s_now2["height"] + 4, (
        f"Pill escaped bottom stage bound after extreme drag: pill={br_box}, stage={s_now2}"
    )
    recorder.assert_clean("web/ T2-B3")


def test_t2_b4_web_rtl_and_ltr_zero_horizontal_overflow_matrix(
    web_server_url: str,
    make_page: Any,
) -> None:
    """T2-B4 (F17): Zero horizontal overflow across `(ar/rtl, en/ltr) × (1280×800, 390×844)`."""
    for vp in ({"width": 1280, "height": 800}, {"width": 390, "height": 844}):
        _ctx, page, recorder = make_page(viewport=vp)
        page.goto(f"{web_server_url}/", wait_until="domcontentloaded")
        page.wait_for_timeout(300)

        # Arabic RTL
        assert page.evaluate("() => document.documentElement.dir") == "rtl"
        assert_no_horizontal_overflow(page, tolerance=2, label=f"web/rtl/{vp['width']}x{vp['height']}")

        # Switch to English LTR
        toggle = require_visible_landmark(page, "lang-toggle", feature_ref="F17 / Contract C.2")
        toggle.click()
        page.wait_for_timeout(250)
        assert page.evaluate("() => document.documentElement.dir") == "ltr"
        assert_no_horizontal_overflow(page, tolerance=2, label=f"web/ltr/{vp['width']}x{vp['height']}")
        recorder.assert_clean(f"web/ T2-B4 {vp['width']}x{vp['height']}")


def test_t2_b5_web_rapid_state_switching_and_debounce_stability(
    web_server_url: str,
    make_page: Any,
) -> None:
    """T2-B5 (F17): 20 rapid state transitions leave playground coherent with zero errors."""
    _ctx, page, recorder = make_page(viewport={"width": 1280, "height": 800})
    page.goto(f"{web_server_url}/", wait_until="domcontentloaded")
    require_visible_landmark(page, "pill-playground", feature_ref="F17 / Contract C.2")

    cycle = [
        "pill-state-idle",
        "pill-state-recording",
        "pill-state-transcribing",
        "pill-snooze-trigger",
        "pill-wake-trigger",
    ]
    for step in range(20):
        tid = cycle[step % len(cycle)]
        loc = page.locator(f'[data-testid="{tid}"]').first
        if loc.count() > 0 and loc.is_visible():
            loc.click()
        page.wait_for_timeout(20)

    # End in recording state and confirm responsive & coherent.
    require_visible_landmark(page, "pill-state-recording", feature_ref="F17 / Contract C.2").click()
    page.wait_for_timeout(200)
    handle = require_visible_landmark(page, "floating-pill-handle", feature_ref="F17 / Contract C.2")
    assert handle.is_visible()
    recorder.assert_clean("web/ T2-B5")


def test_t2_b6_web_snooze_wake_repeatable_cycle(
    web_server_url: str,
    make_page: Any,
) -> None:
    """T2-B6 (F17): Repeated snooze -> wake -> snooze -> wake cycles cleanly without stuck timers."""
    _ctx, page, recorder = make_page(viewport={"width": 1280, "height": 800})
    page.goto(f"{web_server_url}/", wait_until="domcontentloaded")
    require_visible_landmark(page, "pill-playground", feature_ref="F17 / Contract C.2")

    for cycle_idx in (1, 2):
        snooze = require_visible_landmark(page, "pill-snooze-trigger", feature_ref="F17 / Contract C.2")
        snooze.click()
        page.wait_for_timeout(200)

        wake = require_visible_landmark(page, "pill-wake-trigger", feature_ref="F17 / Contract C.2")
        wake.click()
        page.wait_for_timeout(200)

        handle = require_visible_landmark(page, "floating-pill-handle", feature_ref="F17 / Contract C.2")
        assert handle.is_visible(), f"Pill handle failed to return after snooze/wake cycle #{cycle_idx}"
        assert require_landmark(page, "pill-snooze-trigger", feature_ref="F17 / Contract C.2").is_visible()

    recorder.assert_clean("web/ T2-B6")
