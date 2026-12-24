"""Tier 1 — Area B: Web Interactive Floating Pill Playground & Landing (T1-B1 .. T1-B7)."""

from __future__ import annotations

import math
import re
from typing import Any

import pytest

from helpers.playwright_utils import (
    assert_no_blue_drag_guides,
    assert_slider_webgl_active,
    drag_slider_track,
    ensure_video_tab_active,
    png_pixel_diff_ratio,
    read_slider_value,
    require_landmark,
    require_visible_landmark,
    set_slider_via_keyboard,
    wait_and_audit_glass,
)

pytestmark = [pytest.mark.tier1, pytest.mark.web]


def _read_state_meta(loc: Any) -> dict[str, Any]:
    return loc.evaluate(
        """el => ({
            visible: getComputedStyle(el).display !== 'none' && getComputedStyle(el).visibility !== 'hidden',
            ariaPressed: el.getAttribute('aria-pressed'),
            ariaChecked: el.getAttribute('aria-checked'),
            ariaSelected: el.getAttribute('aria-selected'),
            dataState: el.getAttribute('data-state'),
            dataActive: el.getAttribute('data-active'),
            className: typeof el.className === 'string' ? el.className : '',
            text: (el.innerText || '').trim(),
        })"""
    )


def _is_active_state_meta(meta: dict[str, Any]) -> bool:
    return (
        meta["ariaPressed"] == "true"
        or meta["ariaChecked"] == "true"
        or meta["ariaSelected"] == "true"
        or meta["dataActive"] == "true"
        or meta["dataState"] in ("active", "on", "checked", "recording", "transcribing", "snoozed")
    )


def _activate_state(page: Any, testid: str, fallback_trigger: str | None = None) -> dict[str, Any]:
    loc = require_landmark(page, testid, feature_ref="F17 / Contract C.2")
    is_interactive = loc.evaluate(
        """el => {
            const tag = el.tagName.toLowerCase();
            const role = el.getAttribute('role') || '';
            return tag === 'button' || tag === 'a' || role === 'radio' || role === 'tab' || role === 'button';
        }"""
    )
    if is_interactive and loc.is_visible():
        loc.scroll_into_view_if_needed()
        loc.click()
    elif fallback_trigger:
        trig = require_visible_landmark(page, fallback_trigger, feature_ref="F17 / Contract C.2")
        trig.click()
    else:
        loc.scroll_into_view_if_needed()
        loc.click()
    page.wait_for_timeout(200)
    return _read_state_meta(loc)


def test_t1_b1_web_loads_cleanly_with_brand_and_downloads(
    web_server_url: str,
    make_page: Any,
) -> None:
    """T1-B1 (F17, Contract C.1): `web/` loads HTTP 200 with zero console/page/404 errors and visible brand CTAs."""
    _ctx, page, recorder = make_page(viewport={"width": 1280, "height": 800})
    resp = page.goto(f"{web_server_url}/", wait_until="domcontentloaded")
    assert resp is not None and resp.status == 200, f"GET / returned {resp.status if resp else None}"
    wait_and_audit_glass(page, min_ready=3, context_label="web/ T1-B1")

    body_text = page.locator("body").inner_text()
    assert ("صَوت فلو" in body_text) or ("صوت فلو" in body_text) or ("Sawt Flow" in body_text), (
        f"Sawt Flow brand title not visible on landing page (F17); snippet={body_text[:200]!r}"
    )
    cta_count = page.locator(
        'a[href*="drive.google.com"], a[href*="github.com"], a[download], button:has-text("تحميل"), button:has-text("Download")'
    ).count()
    assert cta_count >= 1, "Expected at least one visible download CTA on landing page (F17)"
    recorder.assert_clean("web/ T1-B1")


def test_t1_b2_web_playground_landmarks_and_compact_recording_state(
    web_server_url: str,
    make_page: Any,
) -> None:
    """T1-B2 (F17, Contract C.2): All 7 playground landmarks exist, transition cleanly, and keep recording pill compact."""
    _ctx, page, recorder = make_page(viewport={"width": 1280, "height": 800})
    page.goto(f"{web_server_url}/", wait_until="domcontentloaded")

    playground = require_visible_landmark(page, "pill-playground", feature_ref="F17 / Contract C.2")
    stage = require_visible_landmark(page, "floating-pill-stage", feature_ref="F17 / Contract C.2")
    handle = require_visible_landmark(page, "floating-pill-handle", feature_ref="F17 / Contract C.2")
    assert playground.is_visible() and stage.is_visible() and handle.is_visible()

    # Cycle Idle -> Recording -> Transcribing -> Snoozed and assert observable changes.
    _activate_state(page, "pill-state-idle")
    idle_snap = stage.inner_html()

    rec_meta = _activate_state(page, "pill-state-recording")
    rec_snap = stage.inner_html()
    handle_box = handle.bounding_box()
    assert handle_box is not None, "floating-pill-handle disappeared in recording state (F17)"
    assert handle_box["width"] <= 340 and handle_box["height"] <= 84, (
        f"Recording pill in web playground is oversized: {handle_box['width']:.1f}x{handle_box['height']:.1f}px "
        f"(Contract C.2 / F17 requires compact <= 340x84px)"
    )
    rec_changed = (
        rec_snap != idle_snap
        or rec_meta["ariaPressed"] == "true"
        or rec_meta["ariaChecked"] == "true"
        or rec_meta["ariaSelected"] == "true"
        or rec_meta["dataState"] in ("active", "on", "checked", "recording")
    )
    assert rec_changed, f"Activating `pill-state-recording` produced no observable state change: {rec_meta}"

    trans_meta = _activate_state(page, "pill-state-transcribing")
    trans_snap = stage.inner_html()
    trans_changed = (
        trans_snap != rec_snap
        or trans_meta["ariaPressed"] == "true"
        or trans_meta["ariaChecked"] == "true"
        or trans_meta["ariaSelected"] == "true"
        or trans_meta["dataState"] in ("active", "on", "checked", "transcribing")
    )
    assert trans_changed, (
        f"Activating `pill-state-transcribing` produced no observable state change: {trans_meta}"
    )

    snooze_loc = require_landmark(page, "pill-state-snoozed", feature_ref="F17 / Contract C.2")
    pre_snooze_meta = _read_state_meta(snooze_loc)
    handle_was_visible = handle.is_visible()

    snooze_meta = _activate_state(page, "pill-state-snoozed", fallback_trigger="pill-snooze-trigger")
    snooze_snap = stage.inner_html()
    snooze_became_visible = (not pre_snooze_meta["visible"]) and snooze_meta["visible"]
    snooze_became_active = (not _is_active_state_meta(pre_snooze_meta)) and _is_active_state_meta(snooze_meta)
    handle_hid = handle_was_visible and (not handle.is_visible())
    snooze_changed = (
        snooze_snap != trans_snap
        or handle_hid
        or snooze_became_visible
        or snooze_became_active
    )
    assert snooze_changed, (
        f"Activating `pill-state-snoozed` produced no observable state transition "
        f"(pre={pre_snooze_meta}, post={snooze_meta}, handle_hid={handle_hid})"
    )
    recorder.assert_clean("web/ T1-B2")


def test_t1_b3_web_playground_borderless_drag_zero_blue_guides(
    web_server_url: str,
    make_page: Any,
) -> None:
    """T1-B3 (F17, Contract C.2): Smooth drag moves pill inside stage with ZERO blue/boxy drag guides."""
    _ctx, page, recorder = make_page(viewport={"width": 1280, "height": 800})
    page.goto(f"{web_server_url}/", wait_until="domcontentloaded")

    stage = require_visible_landmark(page, "floating-pill-stage", feature_ref="F17 / Contract C.2")
    handle = require_visible_landmark(page, "floating-pill-handle", feature_ref="F17 / Contract C.2")

    stage_box = stage.bounding_box()
    before = handle.bounding_box()
    assert stage_box and before, "Stage or pill handle missing bounding box"

    cx = before["x"] + before["width"] / 2.0
    cy = before["y"] + before["height"] / 2.0
    # Choose drag vector toward the interior of floating-pill-stage so clamping doesn't zero out movement.
    dx = -100.0 if (cx - stage_box["x"]) > (stage_box["width"] * 0.55) else 100.0
    dy = 55.0 if (cy - stage_box["y"]) < (stage_box["height"] * 0.45) else -55.0

    page.mouse.move(cx, cy)
    page.mouse.down()
    page.mouse.move(cx + dx * 0.5, cy + dy * 0.5, steps=3)
    assert_no_blue_drag_guides(page, label="web/ T1-B3 mid-drag")
    page.mouse.move(cx + dx, cy + dy, steps=3)
    assert_no_blue_drag_guides(page, label="web/ T1-B3 pre-release")
    page.mouse.up()
    page.wait_for_timeout(180)

    after = handle.bounding_box()
    assert after is not None, "floating-pill-handle disappeared after drag"
    moved_dist = math.hypot(
        (after["x"] + after["width"] / 2.0) - cx,
        (after["y"] + after["height"] / 2.0) - cy,
    )
    assert moved_dist >= 25.0, (
        f"Dragging `floating-pill-handle` moved only {moved_dist:.1f}px (< 25px threshold, F17). "
        f"before={before}, after={after}"
    )

    stage_after = stage.bounding_box()
    assert stage_after is not None
    assert after["x"] >= stage_after["x"] - 6, f"Pill escaped left edge of stage: {after} vs {stage_after}"
    assert after["y"] >= stage_after["y"] - 6, f"Pill escaped top edge of stage: {after} vs {stage_after}"
    assert after["x"] + after["width"] <= stage_after["x"] + stage_after["width"] + 6, (
        f"Pill escaped right edge of stage: {after} vs {stage_after}"
    )
    assert after["y"] + after["height"] <= stage_after["y"] + stage_after["height"] + 6, (
        f"Pill escaped bottom edge of stage: {after} vs {stage_after}"
    )
    recorder.assert_clean("web/ T1-B3")


def test_t1_b4_web_playground_15min_snooze_and_wake(
    web_server_url: str,
    make_page: Any,
) -> None:
    """T1-B4 (F17, Contract C.2/D): 15-minute snooze trigger enters snoozed countdown and wake restores pill."""
    _ctx, page, recorder = make_page(viewport={"width": 1280, "height": 800})
    page.goto(f"{web_server_url}/", wait_until="domcontentloaded")

    playground = require_visible_landmark(page, "pill-playground", feature_ref="F17 / Contract C.2")
    snooze_btn = require_visible_landmark(page, "pill-snooze-trigger", feature_ref="F17 / Contract C.2")
    snooze_btn.click()
    page.wait_for_timeout(250)

    pg_text = playground.inner_text()
    has_15m_indicator = bool(re.search(r"(15|14:\d\d|15\s*دقيقة|15m|15\s*min)", pg_text, re.IGNORECASE))
    snoozed_loc = page.locator('[data-testid="pill-state-snoozed"]').first
    snoozed_active = (
        snoozed_loc.count() > 0
        and (
            snoozed_loc.get_attribute("aria-pressed") == "true"
            or snoozed_loc.get_attribute("aria-checked") == "true"
            or snoozed_loc.get_attribute("aria-selected") == "true"
            or snoozed_loc.get_attribute("data-state") in ("active", "on", "snoozed")
        )
    )
    assert has_15m_indicator or snoozed_active, (
        f"Clicking `pill-snooze-trigger` did not show a 15-minute snooze countdown or active snoozed state "
        f"(F17, Contract D). Playground text snippet: {pg_text[:300]!r}"
    )

    wake_btn = require_visible_landmark(page, "pill-wake-trigger", feature_ref="F17 / Contract C.2")
    wake_btn.click()
    page.wait_for_timeout(250)

    handle = require_visible_landmark(page, "floating-pill-handle", feature_ref="F17 / Contract C.2")
    assert handle.is_visible(), "Floating pill handle did not return after clicking `pill-wake-trigger`"
    recorder.assert_clean("web/ T1-B4")


def test_t1_b5_web_playground_sliders_defaults_and_live_optics(
    web_server_url: str,
    make_page: Any,
) -> None:
    """T1-B5 (F17, Contract C.2/D): Blur/Opacity/Refraction sliders default to 55/62/65 and visibly update pill."""
    _ctx, page, recorder = make_page(viewport={"width": 1280, "height": 800})
    page.goto(f"{web_server_url}/", wait_until="domcontentloaded")
    require_visible_landmark(page, "pill-playground", feature_ref="F17 / Contract C.2")

    s_blur = require_visible_landmark(page, "slider-blur", feature_ref="F17 / Contract C.2")
    s_opacity = require_visible_landmark(page, "slider-opacity", feature_ref="F17 / Contract C.2")
    s_refract = require_visible_landmark(page, "slider-refraction", feature_ref="F17 / Contract C.2")
    handle = require_visible_landmark(page, "floating-pill-handle", feature_ref="F17 / Contract C.2")

    for name, loc in (("blur", s_blur), ("opacity", s_opacity), ("refraction", s_refract)):
        assert_slider_webgl_active(loc, label=f"web/{name}")

    v_blur = read_slider_value(s_blur)
    v_opacity = read_slider_value(s_opacity)
    v_refract = read_slider_value(s_refract)
    assert v_blur == 55.0, f"Expected default slider-blur == 55 (Contract D), got {v_blur}"
    assert v_opacity == 62.0, f"Expected default slider-opacity == 62 (Contract D), got {v_opacity}"
    assert v_refract == 65.0, f"Expected default slider-refraction == 65 (Contract D), got {v_refract}"

    # Drive to low extreme -> capture pill style & pixels
    low_blur = set_slider_via_keyboard(page, s_blur, "Home")
    low_opacity = set_slider_via_keyboard(page, s_opacity, "Home")
    low_refract = set_slider_via_keyboard(page, s_refract, "Home")
    assert low_blur < v_blur and low_opacity < v_opacity and low_refract < v_refract, (
        f"Expected sliders to decrease via keyboard Home: {(low_blur, low_opacity, low_refract)}"
    )
    page.wait_for_timeout(200)
    low_style = handle.evaluate("el => el.getAttribute('style') || ''")
    low_png = handle.screenshot()

    # Drive to high extreme via pointer track drag -> capture pill style & pixels
    high_blur = drag_slider_track(page, s_blur, 0.1, 0.95)
    high_opacity = drag_slider_track(page, s_opacity, 0.1, 0.95)
    high_refract = drag_slider_track(page, s_refract, 0.1, 0.95)
    assert high_blur > low_blur and high_opacity > low_opacity and high_refract > low_refract, (
        f"Expected sliders to increase via track drag: low={(low_blur, low_opacity, low_refract)} -> "
        f"high={(high_blur, high_opacity, high_refract)}"
    )
    page.wait_for_timeout(250)
    high_style = handle.evaluate("el => el.getAttribute('style') || ''")
    high_png = handle.screenshot()

    diff_ratio = png_pixel_diff_ratio(low_png, high_png)
    assert (low_style != high_style) or (diff_ratio > 0.0), (
        f"Adjusting Blur/Opacity/Refraction sliders produced zero style or visual change on "
        f"`floating-pill-handle` (diff_ratio={diff_ratio:.4f}, style={high_style!r})"
    )
    recorder.assert_clean("web/ T1-B5")


def test_t1_b6_web_bilingual_rtl_ltr_toggle(
    web_server_url: str,
    make_page: Any,
) -> None:
    """T1-B6 (F17, Contract C.2): `lang-toggle` switches cleanly `rtl/ar` -> `ltr/en` -> `rtl/ar`."""
    _ctx, page, recorder = make_page(viewport={"width": 1280, "height": 800})
    page.goto(f"{web_server_url}/", wait_until="domcontentloaded")
    page.wait_for_timeout(300)

    init_dir = page.evaluate("() => document.documentElement.dir")
    init_lang = page.evaluate("() => document.documentElement.lang")
    assert init_dir == "rtl" and init_lang.lower().startswith("ar"), (
        f"Expected initial Web landing state rtl/ar (F17), got dir={init_dir!r}, lang={init_lang!r}"
    )
    ar_text = page.locator("body").inner_text()

    toggle = require_visible_landmark(page, "lang-toggle", feature_ref="F17 / Contract C.2")
    toggle.click()
    page.wait_for_timeout(250)

    en_dir = page.evaluate("() => document.documentElement.dir")
    en_lang = page.evaluate("() => document.documentElement.lang")
    en_text = page.locator("body").inner_text()
    assert en_dir == "ltr" and en_lang.lower().startswith("en"), (
        f"Expected ltr/en after clicking `lang-toggle`, got dir={en_dir!r}, lang={en_lang!r}"
    )
    assert en_text != ar_text, "Visible landing copy did not switch between Arabic and English"

    toggle.click()
    page.wait_for_timeout(250)
    back_dir = page.evaluate("() => document.documentElement.dir")
    back_lang = page.evaluate("() => document.documentElement.lang")
    assert back_dir == "rtl" and back_lang.lower().startswith("ar"), (
        f"Expected return to rtl/ar on second click, got dir={back_dir!r}, lang={back_lang!r}"
    )
    recorder.assert_clean("web/ T1-B6")


def test_t1_b7_web_high_res_video_poster_and_10ms_audio_word_chips(
    web_server_url: str,
    make_page: Any,
) -> None:
    """T1-B7 (F17): High-res video poster (NOT `favicon.png`, `naturalWidth >= 256`), valid audio WAV & word chips."""
    _ctx, page, recorder = make_page(viewport={"width": 1280, "height": 800})
    page.goto(f"{web_server_url}/", wait_until="domcontentloaded")
    require_visible_landmark(page, "lang-toggle", feature_ref="F17 / Contract C.2")

    video = ensure_video_tab_active(page)
    assert video.count() > 0, "Expected `<video>` showcase element on Web landing page (F17)"
    poster_attr = video.get_attribute("poster") or ""
    assert poster_attr != "", "Expected `<video poster=...>` to be set (F17)"
    assert "favicon" not in poster_attr.lower(), (
        f"Video poster still uses tiny favicon (`{poster_attr}`) instead of high-res 512px logo (F17)"
    )

    poster_info = page.evaluate(
        """async (posterUrl) => {
            const abs = new URL(posterUrl, window.location.href).href;
            const res = await fetch(abs);
            if (!res.ok) return { ok: false, status: res.status, abs };
            const blob = await res.blob();
            const objUrl = URL.createObjectURL(blob);
            return await new Promise((resolve) => {
                const img = new Image();
                img.onload = () => {
                    URL.revokeObjectURL(objUrl);
                    resolve({ ok: true, status: res.status, abs, naturalWidth: img.naturalWidth, naturalHeight: img.naturalHeight });
                };
                img.onerror = () => {
                    URL.revokeObjectURL(objUrl);
                    resolve({ ok: false, status: res.status, abs, error: 'img.onerror' });
                };
                img.src = objUrl;
            });
        }""",
        poster_attr,
    )
    assert poster_info.get("ok") and poster_info.get("naturalWidth", 0) >= 256, (
        f"Video poster failed high-res validation (`naturalWidth >= 256`, F17): {poster_info}"
    )

    mp4_resp = page.request.get(f"{web_server_url}/brand/mascot.mp4")
    assert mp4_resp.status == 200, f"GET /brand/mascot.mp4 returned {mp4_resp.status}"

    audio = page.locator("audio").first
    assert audio.count() > 0, "Expected `<audio>` 10ms alignment proof player on Web landing page (F17)"
    audio_src = audio.evaluate("el => el.currentSrc || el.getAttribute('src') || (el.querySelector('source')?.getAttribute('src') || '')")
    assert "saudi_podcast_sample.wav" in audio_src, (
        f"Expected `<audio>` src to reference `saudi_podcast_sample.wav`, got {audio_src!r}"
    )
    wav_resp = page.request.get(f"{web_server_url}/sample/saudi_podcast_sample.wav")
    assert wav_resp.status == 200, f"GET /sample/saudi_podcast_sample.wav returned {wav_resp.status}"

    # Click Saudi + English 10ms alignment word chips.
    expected_words = ["الصالات", "United", "كان", "Academy"]
    clicked = 0
    for word in expected_words:
        chip = page.locator(f'button:has-text("{word}")').first
        if chip.count() > 0:
            chip.scroll_into_view_if_needed()
            if chip.is_visible():
                chip.click()
                page.wait_for_timeout(100)
                clicked += 1
    assert clicked >= 2, (
        f"Expected clickable 10ms Saudi+English word chips ({expected_words}), only found/clicked {clicked}"
    )
    recorder.assert_clean("web/ T1-B7")
