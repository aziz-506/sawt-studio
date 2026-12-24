"""Tier 3 — Pairwise Cross-Feature Combinations (T3-WD1 .. T3-WD6 + T3-AND-01 .. T3-AND-03)."""

from __future__ import annotations

import re
import subprocess
from typing import Any

import pytest

from helpers.android_tools import (
    ANDROID_DEBUG_CLASSES_DIR,
    ANDROID_JAVA_DIR,
    ANDROID_JUNIT_XML_DIR,
    CommandResult,
    parse_junit_xml_dir,
    read_kotlin_stripped,
    run_jvm_kotlin_probe,
)
from helpers.playwright_utils import (
    PageErrorRecorder,
    assert_no_horizontal_overflow,
    assert_webgl2_context,
    install_font_routes,
    png_pixel_diff_ratio,
    require_visible_landmark,
    set_slider_via_keyboard,
    wait_and_audit_glass,
)
from helpers.rust_tools import CargoTestResult

pytestmark = [pytest.mark.tier3]


@pytest.mark.web
@pytest.mark.liquid_glass
def test_t3_wd1_web_drag_viewport_resize_and_live_optics_sync(
    web_server_url: str,
    make_page: Any,
) -> None:
    """T3-WD1 (F17, Contract C.1/C.2): Web pill drag + viewport resize (`1280x800 -> 390x844 -> 1280x800`) + live optics."""
    _ctx, page, recorder = make_page(viewport={"width": 1280, "height": 800})
    page.goto(f"{web_server_url}/", wait_until="domcontentloaded")
    wait_and_audit_glass(page, min_ready=3, timeout_ms=25_000, context_label="web/ T3-WD1 init")

    stage = require_visible_landmark(page, "floating-pill-stage", feature_ref="F17 / Contract C.2")
    handle = require_visible_landmark(page, "floating-pill-handle", feature_ref="F17 / Contract C.2")
    s_box = stage.bounding_box()
    h_box = handle.bounding_box()
    assert s_box and h_box

    # Drag pill toward far right/bottom inside stage
    page.mouse.move(h_box["x"] + h_box["width"] / 2.0, h_box["y"] + h_box["height"] / 2.0)
    page.mouse.down()
    page.mouse.move(s_box["x"] + s_box["width"] - 25.0, s_box["y"] + s_box["height"] - 25.0, steps=8)
    page.mouse.up()
    page.wait_for_timeout(150)

    # Resize down to mobile 390x844 and verify clamping + zero horizontal overflow
    for vp in ({"width": 390, "height": 844}, {"width": 1280, "height": 800}):
        page.set_viewport_size(vp)
        page.wait_for_timeout(300)
        assert_no_horizontal_overflow(page, tolerance=2, label=f"web/ T3-WD1 {vp['width']}x{vp['height']}")
        stage = require_visible_landmark(page, "floating-pill-stage", feature_ref="F17 / Contract C.2")
        handle = require_visible_landmark(page, "floating-pill-handle", feature_ref="F17 / Contract C.2")
        sb = stage.bounding_box()
        hb = handle.bounding_box()
        assert sb and hb
        assert hb["x"] >= sb["x"] - 6 and hb["y"] >= sb["y"] - 6, (
            f"Pill escaped top-left of stage after resize to {vp}: pill={hb}, stage={sb}"
        )
        assert hb["x"] + hb["width"] <= sb["x"] + sb["width"] + 6, (
            f"Pill escaped right of stage after resize to {vp}: pill={hb}, stage={sb}"
        )
        assert hb["y"] + hb["height"] <= sb["y"] + sb["height"] + 6, (
            f"Pill escaped bottom of stage after resize to {vp}: pill={hb}, stage={sb}"
        )

    wait_and_audit_glass(page, min_ready=3, timeout_ms=25_000, context_label="web/ T3-WD1 post-resize")

    # Adjust blur/opacity/refraction after resizes and verify visual update on pill
    s_blur = require_visible_landmark(page, "slider-blur", feature_ref="F17 / Contract C.2")
    s_op = require_visible_landmark(page, "slider-opacity", feature_ref="F17 / Contract C.2")
    s_ref = require_visible_landmark(page, "slider-refraction", feature_ref="F17 / Contract C.2")

    set_slider_via_keyboard(page, s_blur, "Home")
    set_slider_via_keyboard(page, s_op, "Home")
    set_slider_via_keyboard(page, s_ref, "Home")
    page.wait_for_timeout(180)
    png_low = handle.screenshot()
    style_low = handle.evaluate("el => el.getAttribute('style') || ''")

    set_slider_via_keyboard(page, s_blur, "End")
    set_slider_via_keyboard(page, s_op, "End")
    set_slider_via_keyboard(page, s_ref, "End")
    page.wait_for_timeout(180)
    png_high = handle.screenshot()
    style_high = handle.evaluate("el => el.getAttribute('style') || ''")

    assert style_low != style_high or png_pixel_diff_ratio(png_low, png_high) > 0.0, (
        "Sliders failed to visibly update pill optics after drag + viewport resize"
    )
    recorder.assert_clean("web/ T3-WD1")


@pytest.mark.desktop
@pytest.mark.web
@pytest.mark.liquid_glass
def test_t3_wd2_rtl_ltr_dark_light_theme_and_webgl2_glass(
    web_server_url: str,
    desktop_server_url: str,
    make_page: Any,
) -> None:
    """T3-WD2 (F16, F17, Contract C.1/D): RTL/LTR × Dark/Light preserves WebGL2 glass readiness, zero nesting & zero overflow."""
    # 1. Web RTL & LTR
    _wctx, wpage, wrec = make_page(viewport={"width": 1280, "height": 800})
    wpage.goto(f"{web_server_url}/", wait_until="domcontentloaded")
    wait_and_audit_glass(wpage, min_ready=3, timeout_ms=25_000, context_label="web/ T3-WD2 rtl")
    assert_no_horizontal_overflow(wpage, label="web/ T3-WD2 rtl")
    require_visible_landmark(wpage, "lang-toggle", feature_ref="F17 / Contract C.2").click()
    wpage.wait_for_timeout(250)
    assert wpage.evaluate("() => document.documentElement.dir") == "ltr"
    wait_and_audit_glass(wpage, min_ready=3, timeout_ms=25_000, context_label="web/ T3-WD2 ltr")
    assert_no_horizontal_overflow(wpage, label="web/ T3-WD2 ltr")
    wrec.assert_clean("web/ T3-WD2")

    # 2. Desktop Hub RTL/LTR + Dark/Light combinations
    _dctx, dpage, drec = make_page(viewport={"width": 1280, "height": 800})
    dpage.goto(f"{desktop_server_url}/index.html", wait_until="domcontentloaded")
    wait_and_audit_glass(dpage, min_ready=3, timeout_ms=25_000, context_label="desktop/ T3-WD2 init")
    assert_no_horizontal_overflow(dpage, label="desktop/ T3-WD2 init")

    # Toggle theme (Light/Dark) if exposed in UI, and toggle language (AR/EN)
    require_visible_landmark(dpage, "desktop-nav-appearance", feature_ref="F16 / Contract C.2").click()
    dpage.wait_for_timeout(200)

    theme_btn = dpage.locator(
        '[data-testid="theme-toggle"], button:has-text("فاتح"), button:has-text("Light"), [role="radio"]:has-text("فاتح"), [role="radio"]:has-text("Light")'
    ).first
    if theme_btn.count() > 0 and theme_btn.is_visible():
        theme_btn.click()
        dpage.wait_for_timeout(250)
        wait_and_audit_glass(dpage, min_ready=3, timeout_ms=25_000, context_label="desktop/ T3-WD2 light")
        assert_no_horizontal_overflow(dpage, label="desktop/ T3-WD2 light")

        dark_btn = dpage.locator(
            '[data-testid="theme-toggle"], button:has-text("داكن"), button:has-text("Dark"), [role="radio"]:has-text("داكن"), [role="radio"]:has-text("Dark")'
        ).first
        if dark_btn.count() > 0 and dark_btn.is_visible():
            dark_btn.click()
            dpage.wait_for_timeout(250)

    # Verify dark scheme active + language flip
    scheme = dpage.evaluate("() => getComputedStyle(document.documentElement).colorScheme || ''")
    is_dark = dpage.evaluate("() => document.documentElement.classList.contains('dark')")
    if is_dark:
        assert "dark" in scheme.lower(), f"Desktop dark mode color-scheme={scheme!r} missing 'dark' (Contract D)"

    lang_btn = dpage.locator(
        '[data-testid="lang-toggle"], button:has-text("English"), button:has-text("EN"), [role="radio"]:has-text("English")'
    ).first
    assert lang_btn.count() > 0 and lang_btn.is_visible(), (
        "Could not locate language switcher in Desktop Hub (T3-WD2)"
    )
    lang_btn.click()
    dpage.wait_for_timeout(250)
    assert dpage.evaluate("() => document.documentElement.dir") == "ltr"
    wait_and_audit_glass(dpage, min_ready=3, timeout_ms=25_000, context_label="desktop/ T3-WD2 ltr")
    assert_no_horizontal_overflow(dpage, label="desktop/ T3-WD2 ltr")
    drec.assert_clean("desktop/ T3-WD2")


@pytest.mark.desktop
def test_t3_wd3_chained_dictionary_snippets_clean_style_rust_and_ui(
    desktop_server_url: str,
    cargo_test_result: CargoTestResult,
    make_page: Any,
) -> None:
    """T3-WD3 (F14-Desktop, F16): Rust chained post-processing tests pass + Desktop Hub persists Style/Dictionary/Snippets."""
    assert cargo_test_result.returncode == 0 and cargo_test_result.total_failed_count == 0, (
        f"cargo test failed:\n{cargo_test_result.tail(40)}"
    )
    pp_tests = cargo_test_result.matching_passed(r"postprocess|dictionary|snippet|clean_style|filler")
    assert pp_tests, (
        f"Expected passing Rust unit test(s) covering Dictionary + Snippets + Clean-Style post-processing (F14). "
        f"Passed tests: {cargo_test_result.passed_tests}"
    )

    _ctx, page, recorder = make_page(viewport={"width": 1280, "height": 800})
    page.goto(f"{desktop_server_url}/index.html", wait_until="domcontentloaded")

    # 1. Select Clean Style
    require_visible_landmark(page, "desktop-nav-style", feature_ref="F16 / Contract C.2").click()
    page.wait_for_timeout(200)
    clean_opt = page.locator(
        'button:has-text("نظيف"), button:has-text("Clean"), [role="radio"]:has-text("نظيف"), [role="radio"]:has-text("Clean")'
    ).first
    if clean_opt.count() > 0 and clean_opt.is_visible():
        clean_opt.click()
        page.wait_for_timeout(150)

    def _fill_and_add(nav_id: str, k: str, v: str) -> None:
        require_visible_landmark(page, nav_id, feature_ref="F16 / Contract C.2").click()
        page.wait_for_timeout(200)
        main = page.locator("main").first if page.locator("main").count() > 0 else page.locator("body")
        raw = main.locator(
            'input:not([type="range"]):not([type="checkbox"]):not([type="radio"]):not([type="hidden"]):not([type="search"]):not([role="combobox"]), textarea'
        )
        vis = [raw.nth(i) for i in range(raw.count()) if raw.nth(i).is_visible()]
        if len(vis) < 2:
            opener = main.locator('button:has-text("إضافة"), button:has-text("Add")').first
            if opener.count() > 0 and opener.is_visible():
                opener.click()
                page.wait_for_timeout(150)
                vis = [raw.nth(i) for i in range(raw.count()) if raw.nth(i).is_visible()]
        assert len(vis) >= 2, f"Missing add inputs in {nav_id}"
        vis[0].fill(k)
        vis[1].fill(v)
        submit = main.locator(
            'button[type="submit"], button:has-text("إضافة"), button:has-text("حفظ"), button:has-text("Add"), button:has-text("Save")'
        ).first
        submit.click()
        page.wait_for_timeout(200)

    # 2. Add Dictionary rule + Snippet rule
    _fill_and_add("desktop-nav-dictionary", "كوهير", "Cohere")
    _fill_and_add("desktop-nav-snippets", "توقيعي", "أبو فهد — صَوت فلو")

    # 3. Reload Desktop Hub and confirm persistence across tabs!
    page.reload(wait_until="domcontentloaded")
    page.wait_for_timeout(300)

    require_visible_landmark(page, "desktop-nav-dictionary", feature_ref="F16 / Contract C.2").click()
    page.wait_for_timeout(200)
    dict_text = page.locator("body").inner_text()
    assert "كوهير" in dict_text and "Cohere" in dict_text, (
        "Dictionary rule did not persist across reload in Desktop browser preview (Contract B.2)"
    )

    require_visible_landmark(page, "desktop-nav-snippets", feature_ref="F16 / Contract C.2").click()
    page.wait_for_timeout(200)
    snip_text = page.locator("body").inner_text()
    assert "توقيعي" in snip_text and "أبو فهد" in snip_text, (
        "Snippet rule did not persist across reload in Desktop browser preview (Contract B.2)"
    )
    recorder.assert_clean("desktop/ T3-WD3")


@pytest.mark.desktop
def test_t3_wd4_shared_context_desktop_hub_to_overlay_live_reflection(
    desktop_server_url: str,
    playwright_browser: Any,
) -> None:
    """T3-WD4 (F15, F16, Contract B.2/C.2): Shared BrowserContext Hub sliders & snooze live-sync to `overlay.html`."""
    ctx = playwright_browser.new_context(viewport={"width": 1280, "height": 800})
    install_font_routes(ctx)
    try:
        hub_page = ctx.new_page()
        hub_rec = PageErrorRecorder().attach(hub_page)
        overlay_page = ctx.new_page()
        overlay_page.set_viewport_size({"width": 480, "height": 200})
        ov_rec = PageErrorRecorder().attach(overlay_page)

        hub_page.goto(f"{desktop_server_url}/index.html", wait_until="domcontentloaded")
        overlay_page.goto(f"{desktop_server_url}/overlay.html", wait_until="domcontentloaded")
        wait_and_audit_glass(hub_page, min_ready=3, timeout_ms=25_000, context_label="hub/ T3-WD4")
        overlay_page.wait_for_timeout(400)

        # Put overlay into active recording pill so optical surface is prominent
        micro = overlay_page.locator('[data-testid="overlay-micro-bar"]').first
        if micro.count() > 0 and micro.is_visible():
            micro.click()
            overlay_page.wait_for_timeout(250)
        pill = require_visible_landmark(overlay_page, "overlay-recording-pill", feature_ref="F15 / Contract C.2")

        # Navigate Hub to Appearance sliders
        require_visible_landmark(hub_page, "desktop-nav-appearance", feature_ref="F16 / Contract C.2").click()
        hub_page.wait_for_timeout(250)
        s_blur = require_visible_landmark(hub_page, "desktop-slider-blur", feature_ref="F16 / Contract C.2")
        s_op = require_visible_landmark(hub_page, "desktop-slider-opacity", feature_ref="F16 / Contract C.2")
        s_ref = require_visible_landmark(hub_page, "desktop-slider-refraction", feature_ref="F16 / Contract C.2")

        # Low optical extreme: blur=0, opacity=15, refraction=0
        set_slider_via_keyboard(hub_page, s_blur, "Home")
        set_slider_via_keyboard(hub_page, s_op, "Home")
        set_slider_via_keyboard(hub_page, s_ref, "Home")
        overlay_page.wait_for_timeout(450)
        low_style = pill.evaluate(
            """el => ({
                inline: el.getAttribute('style') || '',
                bg: getComputedStyle(el).backgroundColor,
                opacity: getComputedStyle(el).opacity,
                filter: getComputedStyle(el).backdropFilter || getComputedStyle(el).filter,
            })"""
        )
        low_png = pill.screenshot()

        # High optical extreme: blur=100, opacity=95, refraction=100 (NO reload on overlay_page!)
        set_slider_via_keyboard(hub_page, s_blur, "End")
        set_slider_via_keyboard(hub_page, s_op, "End")
        set_slider_via_keyboard(hub_page, s_ref, "End")
        overlay_page.wait_for_timeout(450)
        high_style = pill.evaluate(
            """el => ({
                inline: el.getAttribute('style') || '',
                bg: getComputedStyle(el).backgroundColor,
                opacity: getComputedStyle(el).opacity,
                filter: getComputedStyle(el).backdropFilter || getComputedStyle(el).filter,
            })"""
        )
        high_png = pill.screenshot()

        # Opaque-box persistence check without coupling to any private localStorage key name
        storage_vals = hub_page.evaluate(
            "() => ({ len: localStorage.length, joined: Object.values(localStorage).join(' ') })"
        )
        assert storage_vals["len"] > 0 and "95" in storage_vals["joined"] and "100" in storage_vals["joined"], (
            f"Hub did not persist updated slider optics (95/100) into shared localStorage (Contract B.2): "
            f"len={storage_vals['len']}"
        )

        diff = png_pixel_diff_ratio(low_png, high_png)
        assert (low_style != high_style) or (diff > 0.0), (
            f"Live Hub slider changes (blur 0->100, opacity 15->95) did NOT propagate to `overlay.html` "
            f"in real time via shared storage event (Contract B.2): diff={diff:.4f}, style={high_style}"
        )

        # Reload overlay_page and verify it remains healthy
        overlay_page.reload(wait_until="domcontentloaded")
        overlay_page.wait_for_timeout(350)

        # Live Snooze -> Wake propagation from Hub to Overlay
        snooze_btn = require_visible_landmark(hub_page, "desktop-snooze-15m", feature_ref="F15 / Contract C.2")
        snooze_btn.click()
        overlay_page.wait_for_function(
            """() => {
                const m = document.querySelector('[data-testid="overlay-micro-bar"]');
                const p = document.querySelector('[data-testid="overlay-recording-pill"]');
                const vis = el => {
                    if (!el) return false;
                    const st = getComputedStyle(el);
                    const r = el.getBoundingClientRect();
                    return st.display !== 'none' && st.visibility !== 'hidden' && parseFloat(st.opacity) > 0.05 && r.width > 2 && r.height > 2;
                };
                return !vis(m) && !vis(p);
            }""",
            timeout=5_000,
        )

        wake_btn = require_visible_landmark(hub_page, "desktop-wake-now", feature_ref="F15 / Contract C.2")
        wake_btn.click()
        overlay_page.wait_for_function(
            """() => {
                const m = document.querySelector('[data-testid="overlay-micro-bar"]');
                const p = document.querySelector('[data-testid="overlay-recording-pill"]');
                const vis = el => {
                    if (!el) return false;
                    const st = getComputedStyle(el);
                    const r = el.getBoundingClientRect();
                    return st.display !== 'none' && st.visibility !== 'hidden' && parseFloat(st.opacity) > 0.05 && r.width > 2 && r.height > 2;
                };
                return vis(m) || vis(p);
            }""",
            timeout=5_000,
        )

        hub_rec.assert_clean("hub/ T3-WD4")
        ov_rec.assert_clean("overlay/ T3-WD4")
    finally:
        ctx.close()


@pytest.mark.web
def test_t3_wd5_web_playground_drag_state_morph_and_10ms_audio_seek(
    web_server_url: str,
    make_page: Any,
) -> None:
    """T3-WD5 (F17): Web playground drag + full state morph combines cleanly with 10ms Saudi+English audio chip seeking."""
    _ctx, page, recorder = make_page(viewport={"width": 1280, "height": 800})
    page.goto(f"{web_server_url}/", wait_until="load")

    stage = require_visible_landmark(page, "floating-pill-stage", feature_ref="F17 / Contract C.2")
    handle = require_visible_landmark(page, "floating-pill-handle", feature_ref="F17 / Contract C.2")
    sb = stage.bounding_box()
    hb = handle.bounding_box()
    assert sb and hb

    page.mouse.move(hb["x"] + hb["width"] / 2.0, hb["y"] + hb["height"] / 2.0)
    page.mouse.down()
    page.mouse.move(sb["x"] + sb["width"] * 0.4, sb["y"] + sb["height"] * 0.4, steps=6)
    page.mouse.up()

    for tid in ("pill-state-recording", "pill-state-transcribing", "pill-snooze-trigger", "pill-wake-trigger"):
        require_visible_landmark(page, tid, feature_ref="F17 / Contract C.2").click()
        page.wait_for_timeout(150)

    audio = page.locator("audio").first
    assert audio.count() > 0, "Missing `<audio>` 10ms alignment player"
    audio.evaluate("el => el.scrollIntoView({ block: 'center' })")

    chip_early = page.locator('button:has-text("الصالات")').first
    chip_late = page.locator('button:has-text("United")').first
    assert chip_early.count() > 0 and chip_late.count() > 0, (
        "Missing 10ms word chips `الصالات` and `United` on Web showcase (F17)"
    )

    chip_early.scroll_into_view_if_needed()
    chip_early.click()
    page.wait_for_timeout(200)
    t_early = float(audio.evaluate("el => el.currentTime"))

    chip_late.scroll_into_view_if_needed()
    chip_late.click()
    page.wait_for_timeout(200)
    t_late = float(audio.evaluate("el => el.currentTime"))

    # Pause audio cleanly after verification
    audio.evaluate("el => el.pause()")
    assert t_late > t_early + 1.0, (
        f"Clicking 10ms Saudi+English word chips did not seek `<audio>.currentTime` accurately: "
        f"`الصالات` -> {t_early:.2f}s, `United` -> {t_late:.2f}s"
    )
    recorder.assert_clean("web/ T3-WD5")


@pytest.mark.desktop
def test_t3_wd6_desktop_history_search_bilingual_and_full_tab_traversal(
    desktop_server_url: str,
    make_page: Any,
) -> None:
    """T3-WD6 (F16): Desktop Hub date-grouped history search + bilingual toggle + full 6-tab traversal."""
    _ctx, page, recorder = make_page(viewport={"width": 1280, "height": 800})
    page.goto(f"{desktop_server_url}/index.html", wait_until="domcontentloaded")
    wait_and_audit_glass(page, min_ready=3, timeout_ms=25_000, context_label="desktop/ T3-WD6")

    require_visible_landmark(page, "desktop-nav-home", feature_ref="F16 / Contract C.2").click()
    page.wait_for_timeout(250)
    home_text = page.locator("body").inner_text()
    assert len(home_text) > 80, "Desktop Home workspace appears empty"

    # Exercise search input on Home if present (GlassSearch or search input)
    search_inp = page.locator(
        'input[type="search"], input[aria-autocomplete="list"], input[placeholder*="بحث"], input[placeholder*="Search" i]'
    ).first
    if search_inp.count() > 0 and search_inp.is_visible():
        search_inp.fill("Cohere")
        page.wait_for_timeout(200)
        search_inp.fill("")
        page.wait_for_timeout(150)

    # Toggle Arabic/English language
    lang_btn = page.locator(
        '[data-testid="lang-toggle"], button:has-text("English"), button:has-text("EN"), [role="radio"]:has-text("English")'
    ).first
    if lang_btn.count() == 0 or not lang_btn.is_visible():
        require_visible_landmark(page, "desktop-nav-appearance", feature_ref="F16 / Contract C.2").click()
        page.wait_for_timeout(180)
        lang_btn = page.locator(
            '[data-testid="lang-toggle"], button:has-text("English"), button:has-text("EN"), [role="radio"]:has-text("English")'
        ).first
    assert lang_btn.count() > 0 and lang_btn.is_visible(), "Language toggle not found in Desktop Hub"
    lang_btn.click()
    page.wait_for_timeout(200)

    for nav_id in (
        "desktop-nav-home",
        "desktop-nav-dictionary",
        "desktop-nav-snippets",
        "desktop-nav-style",
        "desktop-nav-models",
        "desktop-nav-appearance",
        "desktop-nav-home",
    ):
        require_visible_landmark(page, nav_id, feature_ref="F16 / Contract C.2").click()
        page.wait_for_timeout(150)
        assert_no_horizontal_overflow(page, label=f"desktop/ T3-WD6/{nav_id}")

    recorder.assert_clean("desktop/ T3-WD6")


@pytest.mark.android
def test_t3_and_01_android_snooze_accessibility_and_multipath_wake_integration(
    android_unit_test_result: CommandResult,
) -> None:
    """T3-AND-01 (F7, F8, F10, Contract A.3): Snooze blocks Accessibility auto-start + supports Notification/Shake/MainActivity wake."""
    assert android_unit_test_result.returncode == 0
    summary = parse_junit_xml_dir(ANDROID_JUNIT_XML_DIR)
    snooze_cases = [
        f"{c}#{n}" for c, n in summary.testcases if re.search(r"snooze|sleep|wake", f"{c} {n}", re.IGNORECASE)
    ]
    assert snooze_cases, f"Missing JUnit snooze lifecycle unit tests (T3-AND-01): {summary.testcases}"

    a11y_code = read_kotlin_stripped(ANDROID_JAVA_DIR / "SawtAccessibilityService.kt", feature_ref="F7/F10")
    pill_code = read_kotlin_stripped(ANDROID_JAVA_DIR / "FloatingPillService.kt", feature_ref="F7/F8")
    main_code = read_kotlin_stripped(ANDROID_JAVA_DIR / "MainActivity.kt", feature_ref="F8/F13")

    assert re.search(r"isSnoozed|snoozeUntil", a11y_code), (
        "SawtAccessibilityService.kt must gate auto-start on `!isSnoozed` (Contract A.3)"
    )
    assert "endSnooze" in pill_code and "TYPE_ACCELEROMETER" in pill_code and "unregisterListener" in pill_code, (
        "FloatingPillService.kt must wire both notification wake (`endSnooze`) and accelerometer double-shake lifecycle (F8)"
    )
    assert re.search(r"snoozeUntil|isSnoozed", main_code) and "endSnooze" in main_code, (
        "MainActivity.kt must observe snooze StateFlow and expose an in-app wake action calling `endSnooze` (F8, F13)"
    )


@pytest.mark.android
def test_t3_and_02_android_chained_post_processor_jvm_and_service_wiring(
    android_compile_result: CommandResult,
) -> None:
    """T3-AND-02 (F14, Contract A.4): Chained Dictionary + Snippets + Clean Style works on real JVM & wired in FloatingPillService."""
    assert android_compile_result.returncode == 0

    probe_java = r"""
import java.lang.reflect.*;
import java.util.*;

public class ChainedPostProcessProbe {
    static String invokeApply(String raw, String style, List<?> dict, List<?> snippets) throws Exception {
        Class<?> ppCls = Class.forName("dev.sawtstudio.flow.TextPostProcessor");
        try {
            Field inst = ppCls.getField("INSTANCE");
            Method m = ppCls.getMethod("apply", String.class, String.class, List.class, List.class);
            return (String) m.invoke(inst.get(null), raw, style, dict, snippets);
        } catch (NoSuchFieldException ignored) {}
        try {
            Method m = ppCls.getMethod("apply", String.class, String.class, List.class, List.class);
            if (Modifier.isStatic(m.getModifiers())) {
                return (String) m.invoke(null, raw, style, dict, snippets);
            }
        } catch (NoSuchMethodException ignored) {}
        Field comp = ppCls.getField("Companion");
        Object cObj = comp.get(null);
        Method m = cObj.getClass().getMethod("apply", String.class, String.class, List.class, List.class);
        return (String) m.invoke(cObj, raw, style, dict, snippets);
    }

    public static void main(String[] args) throws Exception {
        Class<?> dictCls = Class.forName("dev.sawtstudio.flow.DictionaryEntry");
        Class<?> snipCls = Class.forName("dev.sawtstudio.flow.VoiceSnippet");
        Constructor<?> dCtor = dictCls.getConstructor(String.class, String.class, String.class);
        Constructor<?> sCtor = snipCls.getConstructor(String.class, String.class, String.class);

        List<Object> dict = Collections.singletonList(dCtor.newInstance("d1", "\u0643\u0648\u0647\u064a\u0631", "Cohere"));
        List<Object> snips = Collections.singletonList(sCtor.newInstance("s1", "\u0625\u064a\u0645\u064a\u0644\u064a", "aziz@sawtstudio.dev"));

        String input = "\u0627\u0633\u062a\u062e\u062f\u0645   \u0643\u0648\u0647\u064a\u0631   \u0648\u0623\u0631\u0633\u0644 \u0639\u0644\u0649 \u0625\u064a\u0645\u064a\u0644\u064a";
        String out = invokeApply(input, "clean", dict, snips);
        if (!out.contains("Cohere")) {
            throw new AssertionError("Dictionary replacement failed in chained apply(): " + out);
        }
        if (!out.contains("aziz@sawtstudio.dev")) {
            throw new AssertionError("Voice snippet expansion failed in chained apply(): " + out);
        }
        if (out.contains("  ")) {
            throw new AssertionError("Clean style left double-space corruption: " + out);
        }
        if (!out.contains("\u0627\u0633\u062a\u062e\u062f\u0645")) {
            throw new AssertionError("Surrounding Arabic context lost: " + out);
        }
        System.out.println("CHAINED_POSTPROCESS_OK:" + out);
    }
}
"""
    res = run_jvm_kotlin_probe(probe_java, "ChainedPostProcessProbe", ANDROID_DEBUG_CLASSES_DIR)
    assert res.returncode == 0 and "CHAINED_POSTPROCESS_OK:" in res.stdout, (
        f"Chained Android TextPostProcessor JVM probe failed (T3-AND-02, F14):\n"
        f"stdout={res.stdout}\nstderr={res.stderr}"
    )

    pill_code = read_kotlin_stripped(ANDROID_JAVA_DIR / "FloatingPillService.kt", feature_ref="F14")
    assert "TextPostProcessor.apply(" in pill_code, (
        "FloatingPillService.kt must invoke `TextPostProcessor.apply(...)` on transcription results "
        "before injecting or copying text (F14, Contract A.4)"
    )


@pytest.mark.android
def test_t3_and_03_android_live_reactive_appearance_stateflow_sync(
    android_compile_result: CommandResult,
) -> None:
    """T3-AND-03 (F11, F12, F13, Contract A.4): Reactive `StateFlow` sync across `DictationVault`, `MainActivity`, `FloatingPillService`."""
    assert android_compile_result.returncode == 0

    vault_cls = ANDROID_DEBUG_CLASSES_DIR / "dev" / "sawtstudio" / "flow" / "DictationVault.class"
    assert vault_cls.is_file(), f"Missing compiled DictationVault.class at {vault_cls}"
    javap = subprocess.run(
        ["javap", "-p", str(vault_cls)],
        capture_output=True,
        text=True,
        check=False,
    )
    assert javap.returncode == 0, f"javap failed on DictationVault.class: {javap.stderr}"
    sig_text = javap.stdout
    assert "StateFlow" in sig_text, "DictationVault.class must expose kotlinx.coroutines.flow.StateFlow properties (Contract A.4)"
    for prop in ("appearance", "freeEdgePosition", "snooze", "dictionary", "snippets"):
        assert re.search(prop, sig_text, re.IGNORECASE), (
            f"Compiled DictationVault.class missing reactive StateFlow property matching `{prop}` (Contract A.4)"
        )

    main_code = read_kotlin_stripped(ANDROID_JAVA_DIR / "MainActivity.kt", feature_ref="F13")
    pill_code = read_kotlin_stripped(ANDROID_JAVA_DIR / "FloatingPillService.kt", feature_ref="F11/F12")

    assert re.search(r"DictationVault\.appearance|collectAsState", main_code) and re.search(
        r"blurPercent|opacityPercent|refractionPercent", main_code
    ), "MainActivity.kt must bind Appearance controls reactively to DictationVault.appearance (F13, Contract A.4)"
    assert "DictationVault.appearance" in pill_code and re.search(r"\b(collect|collectLatest|launchIn)\b", pill_code), (
        "FloatingPillService.kt must collect `DictationVault.appearance` to update overlay blur/opacity/refraction/size in-place"
    )
