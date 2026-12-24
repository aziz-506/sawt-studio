"""Tier 4 — Real-World Application Scenarios (T4-S1 .. T4-S6 + T4-AND-A .. T4-AND-C)."""

from __future__ import annotations

import json
import os
import re
import subprocess
import tempfile
import zipfile
from pathlib import Path
from typing import Any

import pytest

from helpers.android_tools import (
    ANDROID_DEBUG_CLASSES_DIR,
    ANDROID_JAVA_DIR,
    ANDROID_JUNIT_XML_DIR,
    ANDROID_RES_DIR,
    TRANSCRIBE_BUILD_DIR,
    TRANSCRIBE_INCLUDE_DIR,
    CommandResult,
    find_android_build_tool,
    find_ndk_tool,
    parse_junit_xml_dir,
    read_all_android_kotlin_stripped,
    read_kotlin_stripped,
    resolve_apk_resource_path,
    run_jvm_kotlin_probe,
)
from helpers.env_bootstrap import REPO_ROOT
from helpers.playwright_utils import (
    PageErrorRecorder,
    assert_no_blue_drag_guides,
    assert_no_horizontal_overflow,
    assert_webgl2_context,
    capture_verified_png,
    install_font_routes,
    png_pixel_diff_ratio,
    require_visible_landmark,
    set_slider_via_keyboard,
    wait_and_audit_glass,
)
from helpers.rust_tools import CargoTestResult
from helpers.web_servers import UvicornAppServer, raw_http_get

pytestmark = [pytest.mark.tier4]


@pytest.mark.web
@pytest.mark.liquid_glass
def test_t4_s1_web_saudi_arabic_rtl_visitor_journey(
    web_server_url: str,
    screenshots_dir: Path,
    make_page: Any,
) -> None:
    """T4-S1 (F17): Complete Saudi Arabic RTL visitor journey (`1280×800`) with 3 verified PNG screenshots."""
    _ctx, page, recorder = make_page(viewport={"width": 1280, "height": 800})
    page.goto(f"{web_server_url}/", wait_until="load")
    assert_webgl2_context(page)
    wait_and_audit_glass(page, min_ready=3, timeout_ms=25_000, context_label="T4-S1 hero")
    assert page.evaluate("() => document.documentElement.dir") == "rtl"
    assert_no_horizontal_overflow(page, label="T4-S1 hero")
    capture_verified_png(page, screenshots_dir / "t4_web_ar_hero.png")

    # Scroll to interactive pill playground, drag borderlessly, morph states & tune optics
    playground = require_visible_landmark(page, "pill-playground", feature_ref="F17 / Contract C.2")
    stage = require_visible_landmark(page, "floating-pill-stage", feature_ref="F17 / Contract C.2")
    handle = require_visible_landmark(page, "floating-pill-handle", feature_ref="F17 / Contract C.2")

    sb = stage.bounding_box()
    hb = handle.bounding_box()
    assert sb and hb
    page.mouse.move(hb["x"] + hb["width"] / 2.0, hb["y"] + hb["height"] / 2.0)
    page.mouse.down()
    page.mouse.move(sb["x"] + sb["width"] * 0.35, sb["y"] + sb["height"] * 0.45, steps=8)
    assert_no_blue_drag_guides(page, label="T4-S1 drag")
    page.mouse.up()

    require_visible_landmark(page, "pill-state-recording", feature_ref="F17 / Contract C.2").click()
    page.wait_for_timeout(200)
    set_slider_via_keyboard(page, require_visible_landmark(page, "slider-blur"), ["ArrowRight", "ArrowRight", "ArrowRight"])
    set_slider_via_keyboard(page, require_visible_landmark(page, "slider-opacity"), ["ArrowRight", "ArrowRight"])
    set_slider_via_keyboard(page, require_visible_landmark(page, "slider-refraction"), ["ArrowRight", "ArrowRight"])
    page.wait_for_timeout(250)
    capture_verified_png(playground, screenshots_dir / "t4_web_ar_playground.png")

    require_visible_landmark(page, "pill-state-transcribing", feature_ref="F17 / Contract C.2").click()
    page.wait_for_timeout(200)
    require_visible_landmark(page, "pill-snooze-trigger", feature_ref="F17 / Contract C.2").click()
    page.wait_for_timeout(250)
    capture_verified_png(playground, screenshots_dir / "t4_web_ar_snoozed.png")

    require_visible_landmark(page, "pill-wake-trigger", feature_ref="F17 / Contract C.2").click()
    page.wait_for_timeout(200)

    # Click 10ms Saudi + English alignment chips
    for word in ("الصالات", "United"):
        chip = page.locator(f'button:has-text("{word}")').first
        if chip.count() > 0:
            chip.scroll_into_view_if_needed()
            if chip.is_visible():
                chip.click()
                page.wait_for_timeout(100)
    if page.locator("audio").count() > 0:
        page.locator("audio").first.evaluate("el => el.pause()")
    recorder.assert_clean("T4-S1")


@pytest.mark.web
@pytest.mark.liquid_glass
def test_t4_s2_web_english_ltr_mobile_visitor_journey(
    web_server_url: str,
    screenshots_dir: Path,
    make_page: Any,
) -> None:
    """T4-S2 (F17): English LTR mobile (`390×844`) visitor journey with zero overflow, high-res poster & 2 PNGs."""
    _ctx, page, recorder = make_page(viewport={"width": 390, "height": 844})
    page.goto(f"{web_server_url}/", wait_until="load")
    require_visible_landmark(page, "lang-toggle", feature_ref="F17 / Contract C.2").click()
    page.wait_for_timeout(300)
    assert page.evaluate("() => document.documentElement.dir") == "ltr"
    wait_and_audit_glass(page, min_ready=2, timeout_ms=25_000, context_label="T4-S2 mobile top")
    assert_no_horizontal_overflow(page, label="T4-S2 mobile top")
    capture_verified_png(page, screenshots_dir / "t4_web_en_mobile_top.png")

    # Confirm high-res poster (not favicon)
    video = page.locator("video").first
    if video.count() > 0:
        poster = video.get_attribute("poster") or ""
        assert poster and "favicon" not in poster.lower(), f"Invalid mobile video poster: {poster!r}"
        nat_w = page.evaluate(
            """async (u) => {
                const res = await fetch(new URL(u, window.location.href).href);
                if (!res.ok) return 0;
                const b = await res.blob();
                const obj = URL.createObjectURL(b);
                return await new Promise(r => {
                    const img = new Image();
                    img.onload = () => { URL.revokeObjectURL(obj); r(img.naturalWidth); };
                    img.onerror = () => { URL.revokeObjectURL(obj); r(0); };
                    img.src = obj;
                });
            }""",
            poster,
        )
        assert nat_w >= 256, f"Expected high-res poster naturalWidth >= 256, got {nat_w}"

    playground = require_visible_landmark(page, "pill-playground", feature_ref="F17 / Contract C.2")
    require_visible_landmark(page, "pill-state-recording", feature_ref="F17 / Contract C.2").click()
    set_slider_via_keyboard(page, require_visible_landmark(page, "slider-blur"), ["ArrowRight", "ArrowRight"])
    page.wait_for_timeout(200)
    assert_no_horizontal_overflow(page, label="T4-S2 mobile playground")
    capture_verified_png(playground, screenshots_dir / "t4_web_en_mobile_playground.png")
    recorder.assert_clean("T4-S2")


@pytest.mark.desktop
@pytest.mark.liquid_glass
def test_t4_s3_desktop_hub_daily_dictation_workspace_journey(
    desktop_server_url: str,
    screenshots_dir: Path,
    make_page: Any,
) -> None:
    """T4-S3 (F14, F16): Desktop Hub daily dictation workspace across all 6 tabs with 2 verified PNGs."""
    _ctx, page, recorder = make_page(viewport={"width": 1280, "height": 800})
    page.goto(f"{desktop_server_url}/index.html", wait_until="domcontentloaded")
    assert_webgl2_context(page)
    wait_and_audit_glass(page, min_ready=3, timeout_ms=25_000, context_label="T4-S3 home")
    assert_no_horizontal_overflow(page, label="T4-S3 home")
    capture_verified_png(page, screenshots_dir / "t4_desktop_hub_home.png")

    def _add_row(nav_id: str, k: str, v: str) -> None:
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
        assert len(vis) >= 2, f"Missing inputs in {nav_id}"
        vis[0].fill(k)
        vis[1].fill(v)
        submit = main.locator(
            'button[type="submit"], button:has-text("إضافة"), button:has-text("حفظ"), button:has-text("Add"), button:has-text("Save")'
        ).first
        submit.click()
        page.wait_for_timeout(200)
        assert k in page.locator("body").inner_text()

    _add_row("desktop-nav-dictionary", "صوت ستوديو", "Sawt Studio")
    _add_row("desktop-nav-snippets", "حياك", "حياك الله يا غالي، أبشر باللي يطيب خاطرك")

    # Style tab
    require_visible_landmark(page, "desktop-nav-style", feature_ref="F16 / Contract C.2").click()
    page.wait_for_timeout(200)
    assert re.search(r"نظيف|Clean|حرفي|Verbatim", page.locator("body").inner_text(), re.IGNORECASE)

    # Models tab (Nano 450M / Full 2B)
    require_visible_landmark(page, "desktop-nav-models", feature_ref="F16 / Contract C.2").click()
    page.wait_for_timeout(200)
    models_text = page.locator("body").inner_text()
    assert re.search(r"450M|Nano|2B|Full|Cohere", models_text, re.IGNORECASE), (
        f"Models tab missing expected Cohere Nano 450M / Full 2B entries: {models_text[:250]!r}"
    )

    # Appearance tab + live pill preview
    require_visible_landmark(page, "desktop-nav-appearance", feature_ref="F16 / Contract C.2").click()
    page.wait_for_timeout(300)
    require_visible_landmark(page, "desktop-pill-preview", feature_ref="F16 / Contract C.2")
    set_slider_via_keyboard(page, require_visible_landmark(page, "desktop-slider-blur"), ["ArrowRight", "ArrowRight"])
    wait_and_audit_glass(page, min_ready=3, timeout_ms=25_000, context_label="T4-S3 appearance")
    capture_verified_png(page, screenshots_dir / "t4_desktop_hub_appearance.png")
    recorder.assert_clean("T4-S3")


@pytest.mark.desktop
def test_t4_s4_desktop_flow_bar_customization_dictation_snooze_journey(
    desktop_server_url: str,
    screenshots_dir: Path,
    playwright_browser: Any,
) -> None:
    """T4-S4 (F15, F16): Shared-context Desktop Hub + OverlayFlow Bar dictation, live optics & 15m snooze with 3 PNGs."""
    ctx = playwright_browser.new_context(viewport={"width": 1280, "height": 800})
    install_font_routes(ctx)
    try:
        hub = ctx.new_page()
        hub_rec = PageErrorRecorder().attach(hub)
        ov = ctx.new_page()
        ov.set_viewport_size({"width": 480, "height": 220})
        ov_rec = PageErrorRecorder().attach(ov)

        hub.goto(f"{desktop_server_url}/index.html", wait_until="domcontentloaded")
        ov.goto(f"{desktop_server_url}/overlay.html", wait_until="domcontentloaded")
        wait_and_audit_glass(hub, min_ready=3, timeout_ms=25_000, context_label="T4-S4 hub")
        ov.wait_for_timeout(350)

        # Ensure resting micro-bar
        cancel = ov.locator('[data-testid="overlay-cancel-btn"]').first
        if cancel.count() > 0 and cancel.is_visible():
            cancel.click()
            ov.wait_for_timeout(200)
        micro = require_visible_landmark(ov, "overlay-micro-bar", feature_ref="F15 / Contract C.2")
        capture_verified_png(ov, screenshots_dir / "t4_desktop_overlay_micro.png")

        # Hover & click into compact active recording pill
        micro.hover()
        ov.wait_for_timeout(150)
        micro.click()
        ov.wait_for_timeout(250)
        pill = require_visible_landmark(ov, "overlay-recording-pill", feature_ref="F15 / Contract C.2")
        require_visible_landmark(ov, "overlay-confirm-btn", feature_ref="F15 / Contract C.2")
        require_visible_landmark(ov, "overlay-cancel-btn", feature_ref="F15 / Contract C.2")
        capture_verified_png(ov, screenshots_dir / "t4_desktop_overlay_recording.png")

        # Adjust Blur/Opacity/Refraction in Hub and confirm live update on overlay
        require_visible_landmark(hub, "desktop-nav-appearance", feature_ref="F16 / Contract C.2").click()
        hub.wait_for_timeout(200)
        before_png = pill.screenshot()
        set_slider_via_keyboard(hub, require_visible_landmark(hub, "desktop-slider-blur"), "Home")
        set_slider_via_keyboard(hub, require_visible_landmark(hub, "desktop-slider-opacity"), "Home")
        ov.wait_for_timeout(400)
        mid_png = pill.screenshot()
        set_slider_via_keyboard(hub, require_visible_landmark(hub, "desktop-slider-blur"), "End")
        set_slider_via_keyboard(hub, require_visible_landmark(hub, "desktop-slider-opacity"), "End")
        ov.wait_for_timeout(400)
        after_png = pill.screenshot()
        assert png_pixel_diff_ratio(mid_png, after_png) > 0.0 or png_pixel_diff_ratio(before_png, after_png) > 0.0, (
            "Hub slider changes did not visibly reflect on OverlayPill during T4-S4"
        )

        # Cancel back to resting micro-bar -> right-click snooze menu -> click 15m -> wake via Hub
        require_visible_landmark(ov, "overlay-cancel-btn", feature_ref="F15 / Contract C.2").click()
        ov.wait_for_timeout(200)
        micro = require_visible_landmark(ov, "overlay-micro-bar", feature_ref="F15 / Contract C.2")
        micro.click(button="right")
        ov.wait_for_timeout(200)
        menu = require_visible_landmark(ov, "overlay-snooze-menu", feature_ref="F15 / Contract C.2")
        capture_verified_png(ov, screenshots_dir / "t4_desktop_overlay_menu.png")

        opt15 = menu.locator('button:has-text("15"), [role="menuitem"]:has-text("15")').first
        assert opt15.count() > 0 and opt15.is_visible()
        opt15.click()
        ov.wait_for_timeout(300)

        wake = require_visible_landmark(hub, "desktop-wake-now", feature_ref="F15 / Contract C.2")
        wake.click()
        ov.wait_for_timeout(350)
        require_visible_landmark(ov, "overlay-micro-bar", feature_ref="F15 / Contract C.2")

        hub_rec.assert_clean("T4-S4 hub")
        ov_rec.assert_clean("T4-S4 overlay")
    finally:
        ctx.close()


@pytest.mark.desktop
def test_t4_s5_desktop_rust_backend_migration_and_capabilities_preflight(
    cargo_test_result: CargoTestResult,
) -> None:
    """T4-S5 (F14, F15, F19): Complete Desktop Rust backend, ABI, migration, clamping, snooze, postprocess & capabilities pre-flight."""
    assert cargo_test_result.returncode == 0 and cargo_test_result.total_failed_count == 0, (
        f"Desktop Rust cargo test failed:\n{cargo_test_result.tail(50)}"
    )
    assert "engine::tests::verify_transcribe_cpp_v060_abi_struct_sizes" in cargo_test_result.passed_tests
    assert len(cargo_test_result.passed_tests) >= 5
    assert cargo_test_result.matching_passed(r"legacy|v1_?5|migrat|default|config"), "Missing legacy config migration Rust test"
    assert cargo_test_result.matching_passed(r"clamp|monitor|bounds|offscreen|position"), "Missing monitor clamping Rust test"
    assert cargo_test_result.matching_passed(r"snooze|sleep"), "Missing snooze Rust test"
    assert cargo_test_result.matching_passed(r"postprocess|dictionary|snippet|clean_style|filler"), "Missing postprocess Rust test"

    tauri_conf = json.loads((REPO_ROOT / "desktop" / "src-tauri" / "tauri.conf.json").read_text(encoding="utf-8"))
    ov = next(w for w in tauri_conf["app"]["windows"] if w["label"] == "overlay")
    assert ov["width"] < 480 and ov["height"] < 116
    caps = json.loads((REPO_ROOT / "desktop" / "src-tauri" / "capabilities" / "default.json").read_text(encoding="utf-8"))
    perms = set(caps["permissions"])
    assert {"core:window:allow-start-dragging", "core:window:allow-set-size"}.issubset(perms)


@pytest.mark.hygiene
@pytest.mark.web
@pytest.mark.liquid_glass
def test_t4_s6_fastapi_server_live_browser_render_and_hygiene_preflight(
    fastapi_server: UvicornAppServer,
    screenshots_dir: Path,
    make_page: Any,
) -> None:
    """T4-S6 (F1, F17, F19): Live ephemeral `uvicorn` renders full Web app in Chromium with 0 404s + traversal + git hygiene."""
    _ctx, page, recorder = make_page(viewport={"width": 1280, "height": 800})
    page.goto(f"{fastapi_server.url}/", wait_until="load")
    assert_webgl2_context(page)
    wait_and_audit_glass(page, min_ready=3, timeout_ms=25_000, context_label="T4-S6 live FastAPI")
    capture_verified_png(page, screenshots_dir / "t4_server_live_web.png")

    for asset_path in ("/brand/favicon.png", "/brand/logo.png", "/brand/mascot.mp4", "/sample/saudi_podcast_sample.wav"):
        st, _, body = raw_http_get(fastapi_server.host, fastapi_server.port, asset_path)
        assert st == 200 and len(body) > 1000, f"Live FastAPI `{asset_path}` returned status={st}, len={len(body)}"

    tr_st, _, tr_body = raw_http_get(fastapi_server.host, fastapi_server.port, "/brand/../../etc/passwd")
    assert tr_st in (400, 403, 404) and b"root:" not in tr_body

    # Release hygiene checks
    ls_agents = subprocess.run(["git", "ls-files", ".agents"], cwd=str(REPO_ROOT), capture_output=True, text=True, check=False)
    assert not ls_agents.stdout.strip(), f".agents/ tracked in git: {ls_agents.stdout}"
    ci = subprocess.run(["git", "check-ignore", "-q", ".agents/probe.md"], cwd=str(REPO_ROOT), check=False)
    assert ci.returncode == 0, ".agents/ not ignored by .gitignore"

    lg_diff = subprocess.run(
        ["git", "diff", "--name-only", "3d4dbc7", "--", "frontend/src/components/liquid-glass", "desktop/src/components/liquid-glass"],
        cwd=str(REPO_ROOT),
        capture_output=True,
        text=True,
        check=False,
    )
    assert not lg_diff.stdout.strip(), f"components/liquid-glass modified vs 3d4dbc7: {lg_diff.stdout}"
    recorder.assert_clean("T4-S6")


@pytest.mark.android
def test_t4_and_a_android_build_unit_suite_and_bytecode_roundtrip(
    android_unit_test_result: CommandResult,
) -> None:
    """T4-AND-A (F2-F14, Contract A): Prebuilt ARM64 check + full JVM JUnit coverage across all 4 pillars + JVM round-trip."""
    lib_transcribe = TRANSCRIBE_BUILD_DIR / "src" / "libtranscribe.a"
    assert lib_transcribe.is_file() and lib_transcribe.stat().st_size > 50_000_000, (
        f"Prebuilt ARM64 libtranscribe.a missing or too small: {lib_transcribe}"
    )
    assert any(TRANSCRIBE_BUILD_DIR.rglob("libggml*.a")), f"No libggml*.a under {TRANSCRIBE_BUILD_DIR}"
    assert (TRANSCRIBE_INCLUDE_DIR / "transcribe.h").is_file(), f"Missing {TRANSCRIBE_INCLUDE_DIR / 'transcribe.h'}"

    assert android_unit_test_result.returncode == 0, (
        f"gradle testDebugUnitTest failed:\n{android_unit_test_result.tail(50)}"
    )
    summary = parse_junit_xml_dir(ANDROID_JUNIT_XML_DIR)
    assert summary.total >= 10, f"Expected >= 10 Android JVM unit tests in T4-AND-A, got {summary.total}"
    assert summary.failures == 0 and summary.errors == 0 and summary.skipped == 0, (
        f"Android unit test failures/errors/skips: {summary.failed_details}"
    )

    pillars = {
        "appearance_clamping": r"appearance|clamp|blur|opacity|refract|size|dim",
        "geometry_docking": r"geom|edge|dock|snap|yfrac|position|bounds",
        "snooze_timer": r"snooze|sleep|wake|expir",
        "postprocess_migration": r"postprocess|dict|snippet|migrat|legacy",
    }
    joined_names = [f"{c}#{n}" for c, n in summary.testcases]
    missing_pillars = [
        pname
        for pname, pat in pillars.items()
        if not any(re.search(pat, tc, re.IGNORECASE) for tc in joined_names)
    ]
    assert not missing_pillars, (
        f"Android JUnit suite missing coverage for Contract A pillar(s) {missing_pillars}. "
        f"Executed cases: {joined_names}"
    )

    probe_java = r"""
import java.lang.reflect.*;
import java.util.*;

public class T4AndARoundTripProbe {
    static Object defaultObj(Class<?> cls) throws Exception {
        try { Constructor<?> z = cls.getDeclaredConstructor(); z.setAccessible(true); return z.newInstance(); }
        catch (NoSuchMethodException ignored) {}
        for (Constructor<?> c : cls.getDeclaredConstructors()) {
            Class<?>[] pts = c.getParameterTypes();
            if (pts.length >= 2 && pts[pts.length - 1].getName().equals("kotlin.jvm.internal.DefaultConstructorMarker")) {
                Object[] args = new Object[pts.length];
                int n = pts.length - 2;
                for (int i = 0; i < n; i++) {
                    Class<?> t = pts[i];
                    if (t == int.class) args[i] = 0;
                    else if (t == long.class) args[i] = 0L;
                    else if (t == float.class) args[i] = 0f;
                    else if (t == boolean.class) args[i] = false;
                }
                args[n] = (1 << n) - 1;
                args[n + 1] = null;
                c.setAccessible(true);
                return c.newInstance(args);
            }
        }
        throw new AssertionError("Cannot instantiate " + cls.getName());
    }

    public static void main(String[] args) throws Exception {
        Object app = defaultObj(Class.forName("dev.sawtstudio.flow.OverlayAppearance"));
        int blur = ((Number) app.getClass().getMethod("getBlurPercent").invoke(app)).intValue();
        int snooze = ((Number) app.getClass().getMethod("getSnoozeMinutes").invoke(app)).intValue();
        if (blur != 55 || snooze != 15) {
            throw new AssertionError("Defaults mismatch: blur=" + blur + ", snooze=" + snooze);
        }
        Class<?> pp = Class.forName("dev.sawtstudio.flow.TextPostProcessor");
        Object target = null;
        Method m = null;
        try { target = pp.getField("INSTANCE").get(null); m = pp.getMethod("apply", String.class, String.class, List.class, List.class); }
        catch (NoSuchFieldException ignored) {
            target = pp.getField("Companion").get(null);
            m = target.getClass().getMethod("apply", String.class, String.class, List.class, List.class);
        }
        Class<?> dCls = Class.forName("dev.sawtstudio.flow.DictionaryEntry");
        Object d = dCls.getConstructor(String.class, String.class, String.class).newInstance("1", "\u0633\u0627\u0648\u062a", "Sawt");
        String out = (String) m.invoke(target, "\u0623\u0647\u0644\u0627 \u0633\u0627\u0648\u062a", "clean", Collections.singletonList(d), Collections.emptyList());
        if (!out.contains("Sawt") || !out.contains("\u0623\u0647\u0644\u0627")) {
            throw new AssertionError("Round-trip TextPostProcessor output unexpected: " + out);
        }
        System.out.println("T4_AND_A_OK");
    }
}
"""
    res = run_jvm_kotlin_probe(probe_java, "T4AndARoundTripProbe", ANDROID_DEBUG_CLASSES_DIR)
    assert res.returncode == 0 and "T4_AND_A_OK" in res.stdout, (
        f"T4-AND-A JVM round-trip probe failed:\nstdout={res.stdout}\nstderr={res.stderr}"
    )


@pytest.mark.android
def test_t4_and_b_android_release_apk_binary_jni_manifest_dex_and_icon_audit(
    android_release_apk: Path,
) -> None:
    """T4-AND-B (F2, F6, F12, F19): Signed ARM64 APK binary, JNI symbols, manifest bitmask `0x40000080`, DEX & icon audit."""
    assert android_release_apk.is_file() and android_release_apk.stat().st_size > 10_000_000, (
        f"Release APK missing or unexpectedly small: {android_release_apk} "
        f"({android_release_apk.stat().st_size if android_release_apk.is_file() else 0} bytes)"
    )

    aapt2 = find_android_build_tool("aapt2")
    apksigner = find_android_build_tool("apksigner")
    dexdump = find_android_build_tool("dexdump")
    llvm_readelf = find_ndk_tool("llvm-readelf")
    llvm_nm = find_ndk_tool("llvm-nm")

    # 1. APK signature integrity
    sig = subprocess.run([str(apksigner), "verify", "--verbose", str(android_release_apk)], capture_output=True, text=True, check=False)
    assert sig.returncode == 0 and "Verifies" in f"{sig.stdout}\n{sig.stderr}", (
        f"apksigner verify failed (rc={sig.returncode}):\n{sig.stdout}\n{sig.stderr}"
    )

    # 2. Badging (package, SDKs, versionCode/Name)
    badging = subprocess.run([str(aapt2), "dump", "badging", str(android_release_apk)], capture_output=True, text=True, check=False)
    assert badging.returncode == 0, f"aapt2 dump badging failed: {badging.stderr}"
    b_out = badging.stdout
    assert "package: name='dev.sawtstudio.flow'" in b_out, f"Unexpected package badging: {b_out[:300]}"
    assert "sdkVersion:'26'" in b_out, "minSdkVersion must be 26"
    assert "targetSdkVersion:'35'" in b_out, "targetSdkVersion must be 35"
    vc_m = re.search(r"versionCode='(\d+)'", b_out)
    vn_m = re.search(r"versionName='([^']+)'", b_out)
    assert vc_m and vn_m, f"Missing versionCode/versionName in badging: {b_out[:300]}"
    vcode = int(vc_m.group(1))
    vname = vn_m.group(1)
    assert vcode >= 15, f"versionCode={vcode} < 15"
    expect_ver = os.environ.get("SAWT_EXPECT_RELEASE_VERSION", "").strip()
    if expect_ver == "1.6.0":
        assert vcode == 16 and vname == "1.6.0", (
            f"M6 release gate requires versionCode=16, versionName='1.6.0', got ({vcode}, {vname!r})"
        )

    # 3. Binary permissions & AndroidManifest xmltree
    perms_proc = subprocess.run([str(aapt2), "dump", "permissions", str(android_release_apk)], capture_output=True, text=True, check=False)
    assert perms_proc.returncode == 0
    for perm in (
        "android.permission.INTERNET",
        "android.permission.RECORD_AUDIO",
        "android.permission.SYSTEM_ALERT_WINDOW",
        "android.permission.FOREGROUND_SERVICE",
        "android.permission.FOREGROUND_SERVICE_MICROPHONE",
        "android.permission.FOREGROUND_SERVICE_SPECIAL_USE",
        "android.permission.POST_NOTIFICATIONS",
        "android.permission.VIBRATE",
    ):
        assert perm in perms_proc.stdout, f"Release APK missing permission `{perm}`"
    assert "BIND_INPUT_METHOD" not in perms_proc.stdout

    man_proc = subprocess.run(
        [str(aapt2), "dump", "xmltree", str(android_release_apk), "--file", "AndroidManifest.xml"],
        capture_output=True,
        text=True,
        check=False,
    )
    assert man_proc.returncode == 0
    m_tree = man_proc.stdout
    assert "supportsRtl" in m_tree and "0xffffffff" in m_tree, "Compiled manifest missing supportsRtl=true"
    assert "0x40000080" in m_tree.lower(), (
        "Compiled manifest FloatingPillService missing foregroundServiceType bitmask `0x40000080` (specialUse|microphone)"
    )
    assert "PROPERTY_SPECIAL_USE_FGS_SUBTYPE" in m_tree
    assert "MicActivatorActivity" in m_tree
    assert "BIND_ACCESSIBILITY_SERVICE" in m_tree
    assert "InputMethodService" not in m_tree

    # 4. Native ARM64 JNI .so extraction & ELF/symbol audit in TemporaryDirectory
    with zipfile.ZipFile(android_release_apk, "r") as zf:
        names = set(zf.namelist())
        assert "lib/arm64-v8a/libsawt_jni.so" in names, "APK missing lib/arm64-v8a/libsawt_jni.so"
        assert "lib/arm64-v8a/libc++_shared.so" in names, "APK missing lib/arm64-v8a/libc++_shared.so"
        jni_info = zf.getinfo("lib/arm64-v8a/libsawt_jni.so")
        cpp_info = zf.getinfo("lib/arm64-v8a/libc++_shared.so")
        assert jni_info.file_size > 3_000_000, (
            f"libsawt_jni.so size={jni_info.file_size} <= 3 MB (stub build detected instead of real transcribe.cpp linkage!)"
        )
        assert cpp_info.file_size > 500_000, f"libc++_shared.so unexpectedly small: {cpp_info.file_size}"

        with tempfile.TemporaryDirectory(prefix="sawt_apk_so_") as tmpdir:
            so_path = Path(tmpdir) / "libsawt_jni.so"
            so_path.write_bytes(zf.read("lib/arm64-v8a/libsawt_jni.so"))

            elf_h = subprocess.run([str(llvm_readelf), "-h", str(so_path)], capture_output=True, text=True, check=False)
            assert elf_h.returncode == 0
            assert "ELF64" in elf_h.stdout and "DYN" in elf_h.stdout and "AArch64" in elf_h.stdout, (
                f"libsawt_jni.so ELF header mismatch:\n{elf_h.stdout}"
            )

            elf_d = subprocess.run([str(llvm_readelf), "-d", str(so_path)], capture_output=True, text=True, check=False)
            assert elf_d.returncode == 0
            assert "libc++_shared.so" in elf_d.stdout and "liblog.so" in elf_d.stdout, (
                f"libsawt_jni.so missing NEEDED libc++_shared.so / liblog.so:\n{elf_d.stdout}"
            )

            nm = subprocess.run([str(llvm_nm), "-D", "--defined-only", str(so_path)], capture_output=True, text=True, check=False)
            assert nm.returncode == 0
            for sym in (
                "Java_dev_sawtstudio_flow_SawtNativeEngine_nativeIsCompiled",
                "Java_dev_sawtstudio_flow_SawtNativeEngine_nativeLoadModel",
                "Java_dev_sawtstudio_flow_SawtNativeEngine_nativeTranscribe",
                "Java_dev_sawtstudio_flow_SawtNativeEngine_nativeClose",
                "transcribe_open",
                "transcribe_run",
            ):
                assert sym in nm.stdout, f"libsawt_jni.so missing exported dynamic symbol `{sym}` (F19)"

        # Verify all 5 density PNGs are packaged in the APK
        png_entries = [n for n in names if n.startswith("res/") and n.endswith(".png")]
        assert len(png_entries) >= 10, f"Expected >= 10 packaged density launcher PNGs in APK, got {len(png_entries)}"

    # 5. Compiled adaptive icon audit via dynamic aapt2 resource resolution
    fg_res_path = resolve_apk_resource_path(aapt2, android_release_apk, "drawable/ic_launcher_foreground")
    fg_xml = subprocess.run(
        [str(aapt2), "dump", "xmltree", str(android_release_apk), "--file", fg_res_path],
        capture_output=True,
        text=True,
        check=False,
    )
    assert fg_xml.returncode == 0
    fg_lower = fg_xml.stdout.lower()
    assert "#ff7fa6ff" not in fg_lower and "#ff34d399" not in fg_lower, (
        f"Compiled APK ic_launcher_foreground ({fg_res_path}) still contains legacy blue/green bars (F2)!"
    )

    adaptive_res_path = resolve_apk_resource_path(aapt2, android_release_apk, "mipmap/ic_launcher", config_hint="anydpi")
    ad_xml = subprocess.run(
        [str(aapt2), "dump", "xmltree", str(android_release_apk), "--file", adaptive_res_path],
        capture_output=True,
        text=True,
        check=False,
    )
    assert ad_xml.returncode == 0
    assert "adaptive-icon" in ad_xml.stdout and "background" in ad_xml.stdout and "foreground" in ad_xml.stdout, (
        f"Compiled adaptive icon ({adaptive_res_path}) malformed:\n{ad_xml.stdout}"
    )

    # 6. Compiled DEX class audit
    dex = subprocess.run([str(dexdump), str(android_release_apk)], capture_output=True, text=True, timeout=90, check=False)
    assert dex.returncode == 0, f"dexdump failed: {dex.stderr[:300]}"
    dex_out = dex.stdout
    assert "DockGuideOverlayView" not in dex_out, "Compiled DEX still contains forbidden `DockGuideOverlayView` (F6, Contract C.3)"
    assert "DockPositionPicker" not in dex_out, "Compiled DEX still contains forbidden `DockPositionPicker` (F13, Contract C.3)"
    for cls_name in (
        "SawtNativeEngine",
        "FloatingPillService",
        "SawtAccessibilityService",
        "MicActivatorActivity",
        "OverlayAppearance",
        "FreeEdgePosition",
        "TextPostProcessor",
        "DictationVault",
    ):
        assert f"Ldev/sawtstudio/flow/{cls_name};" in dex_out, (
            f"Compiled APK DEX missing required class `Ldev/sawtstudio/flow/{cls_name};`"
        )


@pytest.mark.android
def test_t4_and_c_android_holistic_wispr_ux_and_liquid_glass_compliance() -> None:
    """T4-AND-C (F2-F14, Contracts A/C.3/D): Holistic 5-subsystem Android Wispr-Flow UX & Liquid Glass compliance audit."""
    all_kt = read_all_android_kotlin_stripped()
    combined = "\n".join(all_kt.values())

    # Subsystem 1: Overlay UX & Optics
    pill_code = read_kotlin_stripped(ANDROID_JAVA_DIR / "FloatingPillService.kt", feature_ref="T4-AND-C S1")
    cfg_code = read_kotlin_stripped(ANDROID_JAVA_DIR / "OverlayConfig.kt", feature_ref="T4-AND-C S1")
    assert re.search(r"bubbleSizeDp\s*:\s*Int\s*=", cfg_code) and re.search(r"\b42\b", cfg_code)
    assert re.search(r"snoozeMinutes\s*:\s*Int\s*=", cfg_code) and re.search(r"\b15\b", cfg_code)
    assert "setBackgroundBlurRadius(" in combined and "isCrossWindowBlurEnabled" in combined
    assert "DockGuideOverlayView" not in combined and "FLAG_BLUR_BEHIND" not in combined and "setBlurBehindRadius" not in combined

    # Subsystem 2: Accessibility & Privacy
    a11y_code = read_kotlin_stripped(ANDROID_JAVA_DIR / "SawtAccessibilityService.kt", feature_ref="T4-AND-C S2")
    assert re.search(r"isSnoozed|snoozeUntil", a11y_code)
    assert "isPassword" in a11y_code and "undoLastInsertion" in a11y_code
    assert "FLAG_NOT_FOCUSABLE" in pill_code

    # Subsystem 3: Vault & Local Intelligence
    vault_code = read_kotlin_stripped(ANDROID_JAVA_DIR / "DictationVault.kt", feature_ref="T4-AND-C S3")
    assert "StateFlow" in vault_code and "TextPostProcessor.apply(" in pill_code

    # Subsystem 4: In-App Cached AGSL Liquid Glass
    lg_code = read_kotlin_stripped(ANDROID_JAVA_DIR / "LiquidGlass.kt", feature_ref="T4-AND-C S4")
    for symbol in ("RuntimeShader(", "setFloatUniform(", "LiquidGlassTabBar", "LiquidGlassSlider", "LiquidGlassSwitch"):
        assert symbol in lg_code, f"LiquidGlass.kt missing required optical component/API `{symbol}` (F12)"
    assert "ANIMATOR_DURATION_SCALE" in combined

    # Subsystem 5: 3-Tab MainActivity, ModelManager UA & Brand Palette
    main_code = read_kotlin_stripped(ANDROID_JAVA_DIR / "MainActivity.kt", feature_ref="T4-AND-C S5")
    model_code = read_kotlin_stripped(ANDROID_JAVA_DIR / "ModelManager.kt", feature_ref="T4-AND-C S5")
    assert "DockPositionPicker" not in main_code, "MainActivity.kt still references forbidden `DockPositionPicker` (F13)"
    assert re.search(r"blurPercent|opacityPercent|refractionPercent", main_code), (
        "MainActivity.kt missing Appearance & Settings live optical sliders (F13)"
    )
    assert re.search(r"0xFFFF421C|FF421C", f"{main_code}\n{lg_code}", re.IGNORECASE), (
        "Brand Electric Vermilion `#FF421C` missing from Android Compose UI (Contract D)"
    )
    assert "SawtFlowAndroid/1.2.0" not in model_code, (
        "ModelManager.kt still sends stale User-Agent `SawtFlowAndroid/1.2.0` (F13)"
    )

    fg_xml = (ANDROID_RES_DIR / "drawable" / "ic_launcher_foreground.xml").read_text(encoding="utf-8").lower()
    assert "#7fa6ff" not in fg_xml and "#34d399" not in fg_xml
