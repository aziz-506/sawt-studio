"""Tier 1 — Area D: Android Overlay, Snooze, Liquid Glass, JNI & Build (T1-AND-01 .. T1-AND-08)."""

from __future__ import annotations

import re
import xml.etree.ElementTree as ET
from pathlib import Path

import pytest

from helpers.android_tools import (
    ANDROID_APP_DIR,
    ANDROID_DEBUG_CLASSES_DIR,
    ANDROID_JAVA_DIR,
    ANDROID_JUNIT_XML_DIR,
    ANDROID_MANIFEST_PATH,
    ANDROID_RES_DIR,
    CommandResult,
    audit_liquid_glass_shader_caching,
    extract_kotlin_function_body,
    find_kotlin_functions,
    parse_junit_xml_dir,
    read_all_android_kotlin_stripped,
    read_kotlin_stripped,
    run_jvm_kotlin_probe,
    verify_android_f11_toast_and_copy_fallback,
)
from helpers.env_bootstrap import REPO_ROOT
from helpers.playwright_utils import PNG_MAGIC

pytestmark = [pytest.mark.tier1, pytest.mark.android]

ANDROID_NS = "{http://schemas.android.com/apk/res/android}"

REQUIRED_PERMISSIONS: tuple[str, ...] = (
    "android.permission.INTERNET",
    "android.permission.RECORD_AUDIO",
    "android.permission.SYSTEM_ALERT_WINDOW",
    "android.permission.FOREGROUND_SERVICE",
    "android.permission.FOREGROUND_SERVICE_MICROPHONE",
    "android.permission.FOREGROUND_SERVICE_SPECIAL_USE",
    "android.permission.POST_NOTIFICATIONS",
    "android.permission.VIBRATE",
)


def test_t1_and_01_gradle_unit_tests_and_junit_xml_audit(
    android_unit_test_result: CommandResult,
) -> None:
    """T1-AND-01 (F3-F14, Contract A): `gradle testDebugUnitTest` passes with >=8 executed JVM tests & 0 failures/skips."""
    assert android_unit_test_result.returncode == 0, (
        f"gradle testDebugUnitTest failed (rc={android_unit_test_result.returncode}, Contract A):\n"
        f"{android_unit_test_result.tail(50)}"
    )
    summary = parse_junit_xml_dir(ANDROID_JUNIT_XML_DIR)
    assert len(summary.xml_files) >= 1, (
        f"No JUnit TEST-*.xml reports found in {ANDROID_JUNIT_XML_DIR} (F3-F14, Contract A)"
    )
    assert summary.total >= 8, (
        f"Expected >= 8 executed Android JVM unit tests covering Contract A, found {summary.total}: "
        f"{summary.testcases}"
    )
    assert summary.failures == 0 and summary.errors == 0 and summary.skipped == 0, (
        f"JUnit XML reported non-zero failures/errors/skips "
        f"(failures={summary.failures}, errors={summary.errors}, skipped={summary.skipped}): "
        f"{summary.failed_details}"
    )


def test_t1_and_02_kotlin_compile_and_contract_a_bytecode_defaults(
    android_compile_result: CommandResult,
) -> None:
    """T1-AND-02 (F3, F4, F6, F7, F9, F12, F13, F14, Contract A/D): Compiled bytecode defaults & cluster layout verified on real JVM."""
    assert android_compile_result.returncode == 0, (
        f"gradle compileDebugKotlin failed (rc={android_compile_result.returncode}):\n"
        f"{android_compile_result.tail(50)}"
    )

    probe_java = r"""
import java.lang.reflect.*;
import java.util.*;

public class ContractADefaultsProbe {
    static Object instantiateDefault(Class<?> cls) throws Exception {
        try {
            Constructor<?> zero = cls.getDeclaredConstructor();
            zero.setAccessible(true);
            return zero.newInstance();
        } catch (NoSuchMethodException ignored) {}

        for (Constructor<?> c : cls.getDeclaredConstructors()) {
            Class<?>[] pts = c.getParameterTypes();
            if (pts.length >= 2 && pts[pts.length - 1].getName().equals("kotlin.jvm.internal.DefaultConstructorMarker")) {
                Object[] args = new Object[pts.length];
                int valueParams = pts.length - 2;
                int mask = (valueParams >= 32) ? -1 : ((1 << valueParams) - 1);
                for (int i = 0; i < valueParams; i++) {
                    Class<?> t = pts[i];
                    if (t == int.class) args[i] = 0;
                    else if (t == long.class) args[i] = 0L;
                    else if (t == float.class) args[i] = 0.0f;
                    else if (t == double.class) args[i] = 0.0d;
                    else if (t == boolean.class) args[i] = false;
                    else args[i] = null;
                }
                args[pts.length - 2] = mask;
                args[pts.length - 1] = null;
                c.setAccessible(true);
                return c.newInstance(args);
            }
        }
        throw new AssertionError("No zero-arg or Kotlin DefaultConstructorMarker constructor on " + cls.getName());
    }

    static Object getProp(Object target, String getterName) throws Exception {
        Method m = target.getClass().getMethod(getterName);
        return m.invoke(target);
    }

    static void assertEq(String label, Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(label + ": expected=" + expected + " actual=" + actual);
        }
    }

    public static void main(String[] args) throws Exception {
        Class<?> appCls = Class.forName("dev.sawtstudio.flow.OverlayAppearance");
        Object app = instantiateDefault(appCls);
        assertEq("blurPercent", 55, getProp(app, "getBlurPercent"));
        assertEq("opacityPercent", 62, getProp(app, "getOpacityPercent"));
        assertEq("refractionPercent", 65, getProp(app, "getRefractionPercent"));
        assertEq("bubbleSizeDp", 42, getProp(app, "getBubbleSizeDp"));
        assertEq("autoShrinkEnabled", true, getProp(app, "getAutoShrinkEnabled"));
        assertEq("autoShrinkMode", "MINI_ICON", ((Enum<?>) getProp(app, "getAutoShrinkMode")).name());
        assertEq("shrinkInSearchFields", true, getProp(app, "getShrinkInSearchFields"));
        assertEq("idleDimPercent", 78, getProp(app, "getIdleDimPercent"));
        assertEq("glassStyle", "AUTO", ((Enum<?>) getProp(app, "getGlassStyle")).name());
        assertEq("snoozeMinutes", 15, getProp(app, "getSnoozeMinutes"));
        assertEq("showOnlyOnInput", true, getProp(app, "getShowOnlyOnInput"));

        Class<?> shrinkCls = Class.forName("dev.sawtstudio.flow.ShrinkMode");
        Set<String> shrinkNames = new HashSet<>();
        for (Object e : shrinkCls.getEnumConstants()) shrinkNames.add(((Enum<?>) e).name());
        assertEq("ShrinkMode values", new HashSet<>(Arrays.asList("MINI_ICON", "EDGE_DOT")), shrinkNames);

        Class<?> styleCls = Class.forName("dev.sawtstudio.flow.GlassStyle");
        Set<String> styleNames = new HashSet<>();
        for (Object e : styleCls.getEnumConstants()) styleNames.add(((Enum<?>) e).name());
        assertEq(
            "GlassStyle values",
            new HashSet<>(Arrays.asList("AUTO", "CLEAR_LIGHT", "OBSIDIAN_DARK", "VERMILION_TINT")),
            styleNames
        );

        Class<?> posCls = Class.forName("dev.sawtstudio.flow.FreeEdgePosition");
        Object pos = instantiateDefault(posCls);
        assertEq("FreeEdgePosition.isRightEdge", true, getProp(pos, "isRightEdge"));
        float yFrac = ((Number) getProp(pos, "getYFraction")).floatValue();
        if (Math.abs(yFrac - 0.62f) > 1e-4f) {
            throw new AssertionError("FreeEdgePosition.yFraction expected 0.62f, actual=" + yFrac);
        }

        Class.forName("dev.sawtstudio.flow.DictionaryEntry");
        Class.forName("dev.sawtstudio.flow.VoiceSnippet");
        Class<?> ppCls = Class.forName("dev.sawtstudio.flow.TextPostProcessor");
        boolean foundApply = false;
        for (Method m : ppCls.getMethods()) {
            if (m.getName().equals("apply") && m.getParameterCount() == 4 && m.getReturnType() == String.class) {
                foundApply = true;
                break;
            }
        }
        if (!foundApply) {
            try {
                Class<?> comp = Class.forName("dev.sawtstudio.flow.TextPostProcessor$Companion");
                for (Method m : comp.getMethods()) {
                    if (m.getName().equals("apply") && m.getParameterCount() == 4 && m.getReturnType() == String.class) {
                        foundApply = true;
                        break;
                    }
                }
            } catch (ClassNotFoundException ignored) {}
        }
        if (!foundApply) {
            throw new AssertionError("TextPostProcessor missing apply(String, String, List, List) -> String");
        }

        // Verify compact active recording cluster geometry via OverlayGeometry.computeRecordingClusterLayout at density=1.0f
        try {
            Class<?> geomCls = Class.forName("dev.sawtstudio.flow.OverlayGeometry");
            Object geomInst = null;
            try { geomInst = geomCls.getField("INSTANCE").get(null); } catch (NoSuchFieldException ignored) {}
            Method clusterMethod = null;
            for (Method m : geomCls.getMethods()) {
                if (!m.getName().equals("computeRecordingClusterLayout") || m.isSynthetic()) continue;
                Class<?>[] pts = m.getParameterTypes();
                boolean hasMarker = pts.length > 0 && pts[pts.length - 1].getName().contains("DefaultConstructorMarker");
                if (hasMarker) continue;
                clusterMethod = m;
                break;
            }
            if (clusterMethod != null) {
                Class<?>[] pts = clusterMethod.getParameterTypes();
                Object[] mArgs = new Object[pts.length];
                int intSeen = 0;
                for (int i = 0; i < pts.length; i++) {
                    Class<?> t = pts[i];
                    if (t == int.class) {
                        mArgs[i] = (intSeen == 0) ? 412 : (intSeen == 1 ? 915 : 42);
                        intSeen++;
                    } else if (t == float.class) {
                        mArgs[i] = 1.0f;
                    } else if (t == double.class) {
                        mArgs[i] = 1.0d;
                    } else if (t == boolean.class) {
                        mArgs[i] = false;
                    } else if (t == appCls) {
                        mArgs[i] = app;
                    } else {
                        mArgs[i] = null;
                    }
                }
                Object layout = clusterMethod.invoke(Modifier.isStatic(clusterMethod.getModifiers()) ? null : geomInst, mArgs);
                if (layout == null) {
                    throw new AssertionError("computeRecordingClusterLayout returned null");
                }
                int cw = -1;
                int ch = -1;
                for (String wg : new String[]{"getTotalWidthPx", "getWidthPx", "getClusterWidthPx"}) {
                    try { cw = ((Number) layout.getClass().getMethod(wg).invoke(layout)).intValue(); break; }
                    catch (NoSuchMethodException ignored) {}
                }
                for (String hg : new String[]{"getTotalHeightPx", "getHeightPx", "getClusterHeightPx"}) {
                    try { ch = ((Number) layout.getClass().getMethod(hg).invoke(layout)).intValue(); break; }
                    catch (NoSuchMethodException ignored) {}
                }
                if (cw < 120 || cw > 210 || ch < 30 || ch > 48) {
                    throw new AssertionError(
                        "Compact recording cluster out of Wispr-Flow bounds at density=1.0 (expected 120..210 x 30..48): "
                        + cw + "x" + ch
                    );
                }
            }
        } catch (ClassNotFoundException ignored) {}

        System.out.println("CONTRACT_A_DEFAULTS_OK");
    }
}
"""
    res = run_jvm_kotlin_probe(probe_java, "ContractADefaultsProbe", ANDROID_DEBUG_CLASSES_DIR)
    assert res.returncode == 0 and "CONTRACT_A_DEFAULTS_OK" in res.stdout, (
        f"Live JVM bytecode probe for Contract A defaults failed (F3/F6/F7/F9/F14):\n"
        f"stdout={res.stdout}\nstderr={res.stderr}"
    )


def test_t1_and_03_zero_forbidden_legacy_bloat_and_blur_behind() -> None:
    """T1-AND-03 (F6, F12, F13, Contract C.3): Zero forbidden identifiers in executable Android source."""
    forbidden = (
        "DockGuideOverlayView",
        "DockPositionPicker",
        "FLAG_BLUR_BEHIND",
        "setBlurBehindRadius",
    )
    files = read_all_android_kotlin_stripped()
    violations: list[str] = []
    for path, stripped in files.items():
        rel = path.relative_to(REPO_ROOT)
        for lineno, line in enumerate(stripped.splitlines(), start=1):
            for ident in forbidden:
                if re.search(rf"\b{re.escape(ident)}\b", line):
                    violations.append(f"{rel}:{lineno}: `{ident}` -> {line.strip()[:100]}")

    assert not violations, (
        "Contract C.3 violation: forbidden legacy drag-guide / picker / blur-behind identifiers "
        "found in executable Android Kotlin/Java code:\n" + "\n".join(violations)
    )


def test_t1_and_04_genuine_android_hardware_blur_and_cached_agsl() -> None:
    """T1-AND-04 (F12, Contract D): API 31+ `setBackgroundBlurRadius` + `isCrossWindowBlurEnabled` + cached AGSL."""
    files = read_all_android_kotlin_stripped()
    all_code = "\n".join(files.values())

    assert "setBackgroundBlurRadius(" in all_code, (
        "Missing API 31+ `setBackgroundBlurRadius(` hardware cross-window overlay blur call (F12)"
    )
    assert "isCrossWindowBlurEnabled" in all_code, (
        "Missing `isCrossWindowBlurEnabled` runtime hardware-blur availability check (F12)"
    )
    assert "addCrossWindowBlurEnabledListener" in all_code, (
        "Missing `addCrossWindowBlurEnabledListener` reactive power-saver/blur listener (F12)"
    )

    has_api31_guard = bool(
        re.search(r"SDK_INT\s*>=\s*(?:31|Build\.VERSION_CODES\.S|VERSION_CODES\.S)\b", all_code)
    )
    has_api33_guard = bool(
        re.search(r"SDK_INT\s*>=\s*(?:33|Build\.VERSION_CODES\.TIRAMISU|VERSION_CODES\.TIRAMISU)\b", all_code)
    )
    assert has_api31_guard, "Missing API 31+ (`SDK_INT >= 31` / `VERSION_CODES.S`) guard (F12)"
    assert has_api33_guard, "Missing API 33+ (`SDK_INT >= 33` / `VERSION_CODES.TIRAMISU`) guard (F12)"

    assert "RuntimeShader" in all_code and (
        "createRuntimeShaderEffect" in all_code or "setRenderEffect" in all_code
    ), "Missing API 33+ AGSL `RuntimeShader` + `createRuntimeShaderEffect`/`setRenderEffect` (F12)"

    lg_path = ANDROID_JAVA_DIR / "LiquidGlass.kt"
    lg_code = read_kotlin_stripped(lg_path, feature_ref="F12")
    assert "RuntimeShader(" in lg_code, "LiquidGlass.kt must compile/cache an AGSL `RuntimeShader` (F12)"
    assert "setFloatUniform(" in lg_code, (
        "LiquidGlass.kt must update uniforms via `setFloatUniform(...)` on a cached `RuntimeShader` (F12)"
    )

    # Anti-recompilation check (helper-aware & brace-balanced across remember/draw blocks)
    shader_errors = audit_liquid_glass_shader_caching(lg_code)
    assert not shader_errors, (
        "LiquidGlass.kt failed AGSL RuntimeShader caching audit (per-frame recompile / uncached shader, F12):\n"
        + "\n".join(shader_errors)
    )


def test_t1_and_05_launcher_and_adaptive_icon_brand_alignment() -> None:
    """T1-AND-05 (F2, Contract D): Adaptive icon foreground removes legacy `#7FA6FF`/`#34D399` and uses `#FF421C`/`#FFFFFF`."""
    fg_path = ANDROID_RES_DIR / "drawable" / "ic_launcher_foreground.xml"
    bg_path = ANDROID_RES_DIR / "drawable" / "ic_launcher_background.xml"
    assert fg_path.is_file(), f"Missing {fg_path.relative_to(REPO_ROOT)} (F2)"
    assert bg_path.is_file(), f"Missing {bg_path.relative_to(REPO_ROOT)} (F2)"

    fg_raw = fg_path.read_text(encoding="utf-8")
    ET.fromstring(fg_raw)  # Validate well-formed XML
    fg_lower = fg_raw.lower()
    assert "#7fa6ff" not in fg_lower, "Legacy blue bar color `#7FA6FF` still present in ic_launcher_foreground.xml (F2)"
    assert "#34d399" not in fg_lower, "Legacy green bar color `#34D399` still present in ic_launcher_foreground.xml (F2)"
    assert "temporary obsidian-glass" not in fg_lower, (
        "Legacy placeholder comment `temporary obsidian-glass` still present in ic_launcher_foreground.xml (F2)"
    )
    assert any(tok in fg_lower for tok in ("#ffffff", "#ffffffff", "#fff", "#ff421c", "#ffff421c")), (
        "ic_launcher_foreground.xml does not contain official Sawt brand colors (`#FFFFFF` / `#FF421C`, F2)"
    )

    bg_raw = bg_path.read_text(encoding="utf-8")
    ET.fromstring(bg_raw)
    assert "#ff421c" in bg_raw.lower(), (
        "ic_launcher_background.xml must contain Electric Vermilion `#FF421C` (F2, Contract D)"
    )

    # Validate adaptive icons in mipmap-anydpi-v26 and verify referenced drawables exist.
    for icon_xml in ("ic_launcher.xml", "ic_launcher_round.xml"):
        xml_path = ANDROID_RES_DIR / "mipmap-anydpi-v26" / icon_xml
        assert xml_path.is_file(), f"Missing adaptive icon XML: {xml_path.relative_to(REPO_ROOT)} (F2)"
        root = ET.fromstring(xml_path.read_text(encoding="utf-8"))
        assert root.tag == "adaptive-icon", f"{icon_xml} root tag is {root.tag!r}, expected 'adaptive-icon'"
        for child_tag in ("background", "foreground"):
            child = root.find(child_tag)
            assert child is not None, f"{icon_xml} missing `<{child_tag}>`"
            ref = child.attrib.get(f"{ANDROID_NS}drawable", "")
            assert ref.startswith("@drawable/"), (
                f"{icon_xml} <{child_tag}> android:drawable={ref!r} must reference @drawable/*"
            )
            res_stem = ref.split("/", 1)[1]
            matches = list(ANDROID_RES_DIR.glob(f"drawable*/{res_stem}.*"))
            assert matches, f"{icon_xml} references {ref}, but no file exists under res/drawable*/{res_stem}.*"

    # Verify all 5 density PNGs have valid PNG magic bytes.
    for density in ("mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi"):
        for fname in ("ic_launcher.png", "ic_launcher_round.png"):
            png_path = ANDROID_RES_DIR / f"mipmap-{density}" / fname
            assert png_path.is_file(), f"Missing density launcher PNG: {png_path.relative_to(REPO_ROOT)} (F2)"
            header = png_path.read_bytes()[:8]
            assert header == PNG_MAGIC, f"Invalid PNG header in {png_path.relative_to(REPO_ROOT)}"


def test_t1_and_06_snooze_15m_and_accessibility_guard() -> None:
    """T1-AND-06 (F7, F8, Contract A.1/A.3): 15-min default snooze, Accessibility snooze guard, NO `stopSelf()` on snooze."""
    cfg_code = read_kotlin_stripped(ANDROID_JAVA_DIR / "OverlayConfig.kt", feature_ref="F7 / Contract A.1")
    snooze_code = read_kotlin_stripped(ANDROID_JAVA_DIR / "SnoozeManager.kt", feature_ref="F7 / Contract A.3")
    vault_code = read_kotlin_stripped(ANDROID_JAVA_DIR / "DictationVault.kt", feature_ref="F7 / Contract A.3")
    a11y_code = read_kotlin_stripped(ANDROID_JAVA_DIR / "SawtAccessibilityService.kt", feature_ref="F7 / Contract A.3")
    pill_code = read_kotlin_stripped(ANDROID_JAVA_DIR / "FloatingPillService.kt", feature_ref="F7 / F8")

    assert re.search(r"snoozeMinutes\s*:\s*Int\s*=\s*(?:15\b|[A-Z0-9_]+)", cfg_code) and re.search(r"\b15\b", cfg_code), (
        "OverlayConfig.kt must default `snoozeMinutes` to `15` (Contract A.1, F7)"
    )

    combined_snooze = f"{snooze_code}\n{vault_code}"
    for symbol in ("startSnooze", "endSnooze", "isSnoozed", "remainingSeconds", "StateFlow<Long>"):
        assert symbol in combined_snooze, (
            f"Missing Contract A.3 snooze API symbol `{symbol}` across SnoozeManager.kt / DictationVault.kt (F7)"
        )

    # Scope SawtAccessibilityService snooze gate to the auto-start function(s) (or their callers)
    a11y_fns = find_kotlin_functions(a11y_code)
    snooze_gate_re = re.compile(r"\b(?:isSnoozed|snoozeUntil\w*|canAutoStartOverlay)\b")
    start_call_re = re.compile(r"\b(?:FloatingPillService\.(?:start|show)[A-Za-z0-9_]*|startForegroundService)\s*\(")
    starter_fns = [(fname, fbody) for fname, fbody, _, _ in a11y_fns if start_call_re.search(fbody)]
    assert starter_fns, (
        "Could not locate overlay auto-start function in SawtAccessibilityService.kt (F7/F10)"
    )
    unguarded_starters: list[str] = []
    for fname, fbody in starter_fns:
        if snooze_gate_re.search(fbody):
            continue
        callers = [
            (cn, cb)
            for cn, cb, _, _ in a11y_fns
            if cn != fname and re.search(rf"\b{re.escape(fname)}\s*\(", cb)
        ]
        if not callers or not all(snooze_gate_re.search(cb) for _, cb in callers):
            unguarded_starters.append(fname)
    assert not unguarded_starters, (
        f"SawtAccessibilityService.kt overlay auto-start function(s) {unguarded_starters} MUST check "
        f"`!isSnoozed` / `snoozeUntil` before auto-starting FloatingPillService (Contract A.3, F7)"
    )

    assert "startSnooze" in pill_code, "FloatingPillService.kt must invoke `startSnooze` when entering sleep mode (F7)"
    assert "endSnooze" in pill_code, "FloatingPillService.kt must support waking via `endSnooze` (F7/F8)"

    # Verify ALL snooze/sleep functions in FloatingPillService.kt never call stopSelf().
    snooze_fns = find_kotlin_functions(pill_code, r"[A-Za-z0-9_]*(?:snooze|Snooze|sleep|Sleep)[A-Za-z0-9_]*")
    assert snooze_fns, "Expected at least one snooze/sleep function in FloatingPillService.kt (F7)"
    stop_self_hits = [name for name, body, _, _ in snooze_fns if "stopSelf(" in body]
    assert not stop_self_hits, (
        f"FloatingPillService snooze/sleep function(s) {stop_self_hits} MUST NOT call `stopSelf()` "
        f"(hides silently while preserving FGS wake/timer lifecycle, F7)"
    )


def test_t1_and_07_compact_wispr_geometry_and_translucent_mascot() -> None:
    """T1-AND-07 (F3, F4, F6, F9, F11): Compact `42dp` & `<=210x48dp` HUD, translucent mascot, and F11 post-insert toast/Copy fallback."""
    pill_code = read_kotlin_stripped(ANDROID_JAVA_DIR / "FloatingPillService.kt", feature_ref="F3/F4/F6/F11")
    geom_code = read_kotlin_stripped(ANDROID_JAVA_DIR / "OverlayGeometry.kt", feature_ref="F4/F6/F11")
    cfg_code = read_kotlin_stripped(ANDROID_JAVA_DIR / "OverlayConfig.kt", feature_ref="F3/F6")
    mascot_code = read_kotlin_stripped(ANDROID_JAVA_DIR / "SawtMascot.kt", feature_ref="F3")
    a11y_code = read_kotlin_stripped(ANDROID_JAVA_DIR / "SawtAccessibilityService.kt", feature_ref="F11")

    for legacy_dim in (r"\bdp\s*\(\s*284\s*\)", r"\bdp\s*\(\s*66\s*\)", r"val\s+size\s*=\s*dp\s*\(\s*60\s*\)"):
        assert not re.search(legacy_dim, pill_code), (
            f"Legacy oversized dimension `{legacy_dim}` still present in FloatingPillService.kt (F3/F4)"
        )

    assert "bubbleSizeDp" in pill_code or "bubbleSizeDp" in geom_code, (
        "Idle bubble size must derive from `OverlayAppearance.bubbleSizeDp` (default 42dp, F3)"
    )
    assert re.search(r"bubbleSizeDp\s*:\s*Int\s*=\s*(?:42\b|[A-Z0-9_]+)", cfg_code) and re.search(r"\b42\b", cfg_code), (
        "OverlayConfig.kt must default `bubbleSizeDp` to `42` (Contract A.1, F3)"
    )

    combined_overlay = f"{pill_code}\n{geom_code}"
    assert "FreeEdgePosition" in combined_overlay or (
        "isRightEdge" in combined_overlay and "yFraction" in combined_overlay
    ), "Overlay edge docking must use continuous `FreeEdgePosition(isRightEdge, yFraction)` (F6, Contract A.2)"

    # Verify compact active recording HUD dimensions (<= 210dp x <= 48dp) via named CLUSTER_*_DP arithmetic first,
    # falling back to non-toast dp literals so a compact 168x38dp toast cannot mask a bloated recording pill.
    def _const_dp(name_re: str) -> float | None:
        m = re.search(rf"\b(?:const\s+val|val)\s+{name_re}\s*(?::\s*(?:Int|Float))?\s*=\s*(\d+(?:\.\d+)?)f?\b", combined_overlay)
        return float(m.group(1)) if m else None

    c_btn = _const_dp(r"CLUSTER_BUTTON[A-Z0-9_]*DP")
    c_wave = _const_dp(r"CLUSTER_WAVE[A-Z0-9_]*WIDTH[A-Z0-9_]*DP")
    c_gap = _const_dp(r"CLUSTER_GAP[A-Z0-9_]*DP")
    c_height = _const_dp(r"CLUSTER_HEIGHT[A-Z0-9_]*DP")
    c_total_w = _const_dp(r"(?:CLUSTER|RECORDING)[A-Z0-9_]*(?:TOTAL_)?WIDTH[A-Z0-9_]*DP")

    if c_btn is not None and c_wave is not None and c_gap is not None and c_height is not None:
        total_w = 2.0 * c_btn + c_wave + 2.0 * c_gap
        assert 120.0 <= total_w <= 210.0 and 30.0 <= c_height <= 48.0, (
            f"Recording cluster constants compute out-of-range size {total_w:.1f}x{c_height:.1f}dp "
            f"(expected 120..210 x 30..48dp, F4)"
        )
    elif c_total_w is not None and c_height is not None:
        assert 120.0 <= c_total_w <= 210.0 and 30.0 <= c_height <= 48.0, (
            f"Recording cluster constants out-of-range: {c_total_w:.1f}x{c_height:.1f}dp (F4)"
        )
    else:
        non_toast_lines = "\n".join(
            ln for ln in combined_overlay.splitlines() if "toast" not in ln.lower()
        )
        dp_numbers = [
            float(m)
            for grp in re.findall(r"(?:dpF?\s*\(\s*(\d+(?:\.\d+)?)f?\s*\)|(\d+(?:\.\d+)?)\.dp\b)", non_toast_lines)
            for m in grp
            if m
        ]
        has_compact_width = any(120.0 <= d <= 210.0 for d in dp_numbers)
        has_compact_height = any(30.0 <= d <= 48.0 for d in dp_numbers)
        assert has_compact_width and has_compact_height, (
            f"Expected compact Wispr-Flow recording HUD dimensions (width 120..210dp, height 30..48dp) "
            f"in non-toast FloatingPillService.kt / OverlayGeometry.kt (F4); found dp values={sorted(set(dp_numbers))}"
        )

    assert "drawVermilionBg" in mascot_code, (
        "SawtMascot.kt must expose `drawVermilionBg` parameter supporting translucent glass mode (F3)"
    )
    mascot_defaults_false = bool(re.search(r"drawVermilionBg\s*:\s*Boolean\s*=\s*false\b", mascot_code))
    hardcoded_true = re.findall(r"drawVermilionBg\s*=\s*true\b", pill_code)
    dynamic_or_false = re.findall(r"drawVermilionBg\s*=\s*(?!true\b)[^\n,)]+", pill_code)
    assert not hardcoded_true, (
        "FloatingPillService.kt hardcodes `drawVermilionBg = true` "
        "(Clear/Adaptive overlay modes require translucent mascot with `drawVermilionBg = false`, F3)"
    )
    assert mascot_defaults_false or dynamic_or_false, (
        "SawtMascotNativeView defaults `drawVermilionBg = true`, so FloatingPillService.kt MUST explicitly pass "
        "`drawVermilionBg = false` or a style-driven boolean (F3)"
    )

    # F11: Compact translucent post-insert toast (~168x38dp, 3.2s, Undo) & Copy/Share fallback card (max <= 310dp)
    verify_android_f11_toast_and_copy_fallback(pill_code, a11y_code, geom_code)


def test_t1_and_08_preserved_android15_fgs_accessibility_and_jni_invariants() -> None:
    """T1-AND-08 (F5, F10, F19): Manifest FGS/permissions, 1:1 JNI signatures, FGS order, and 4-source audio intact."""
    assert ANDROID_MANIFEST_PATH.is_file(), f"Missing AndroidManifest.xml: {ANDROID_MANIFEST_PATH}"
    manifest_raw = ANDROID_MANIFEST_PATH.read_text(encoding="utf-8")
    root = ET.fromstring(manifest_raw)

    # 1. Permissions
    declared_perms = {
        el.attrib.get(f"{ANDROID_NS}name", "") for el in root.findall("uses-permission")
    }
    missing_perms = [p for p in REQUIRED_PERMISSIONS if p not in declared_perms]
    assert not missing_perms, f"AndroidManifest.xml missing required permissions: {missing_perms}"
    assert "BIND_INPUT_METHOD" not in manifest_raw and "InputMethodService" not in manifest_raw, (
        "AndroidManifest.xml must NOT declare InputMethodService / BIND_INPUT_METHOD"
    )

    app_el = root.find("application")
    assert app_el is not None, "AndroidManifest.xml missing <application>"
    assert app_el.attrib.get(f"{ANDROID_NS}supportsRtl") == "true", (
        "AndroidManifest.xml <application> must keep `android:supportsRtl=\"true\"`"
    )

    def _lookup_component(mapping: dict[str, ET.Element], short_name: str, full_name: str) -> ET.Element | None:
        el = mapping.get(short_name)
        return el if el is not None else mapping.get(full_name)

    # FloatingPillService
    services = {s.attrib.get(f"{ANDROID_NS}name", ""): s for s in app_el.findall("service")}
    pill_svc = _lookup_component(services, ".FloatingPillService", "dev.sawtstudio.flow.FloatingPillService")
    assert pill_svc is not None, "AndroidManifest.xml missing FloatingPillService"
    fgs_type = pill_svc.attrib.get(f"{ANDROID_NS}foregroundServiceType", "")
    assert "specialUse" in fgs_type and "microphone" in fgs_type, (
        f"FloatingPillService foregroundServiceType must include specialUse|microphone, got {fgs_type!r}"
    )
    assert pill_svc.attrib.get(f"{ANDROID_NS}exported") == "false", (
        "FloatingPillService must be `android:exported=\"false\"`"
    )
    props = [p.attrib.get(f"{ANDROID_NS}name", "") for p in pill_svc.findall("property")]
    assert "android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE" in props, (
        "FloatingPillService missing PROPERTY_SPECIAL_USE_FGS_SUBTYPE (required for Android 14/15 FGS)"
    )

    # MicActivatorActivity
    activities = {a.attrib.get(f"{ANDROID_NS}name", ""): a for a in app_el.findall("activity")}
    mic_act = _lookup_component(activities, ".MicActivatorActivity", "dev.sawtstudio.flow.MicActivatorActivity")
    assert mic_act is not None, "AndroidManifest.xml missing MicActivatorActivity"
    assert mic_act.attrib.get(f"{ANDROID_NS}exported") == "false"
    assert mic_act.attrib.get(f"{ANDROID_NS}excludeFromRecents") == "true"
    assert mic_act.attrib.get(f"{ANDROID_NS}noHistory") == "true"

    # SawtAccessibilityService
    a11y_svc = _lookup_component(services, ".SawtAccessibilityService", "dev.sawtstudio.flow.SawtAccessibilityService")
    assert a11y_svc is not None, "AndroidManifest.xml missing SawtAccessibilityService"
    assert a11y_svc.attrib.get(f"{ANDROID_NS}permission") == "android.permission.BIND_ACCESSIBILITY_SERVICE"
    metas = {
        m.attrib.get(f"{ANDROID_NS}name", ""): m.attrib.get(f"{ANDROID_NS}resource", "")
        for m in a11y_svc.findall("meta-data")
    }
    assert metas.get("android.accessibilityservice") == "@xml/accessibility_service_config", (
        f"SawtAccessibilityService meta-data mismatch: {metas}"
    )

    # 2. JNI 1:1 signature invariant
    engine_kt = read_kotlin_stripped(ANDROID_JAVA_DIR / "SawtNativeEngine.kt", feature_ref="Immutable JNI")
    jni_cpp_path = ANDROID_APP_DIR / "src" / "main" / "cpp" / "sawt_jni.cpp"
    assert jni_cpp_path.is_file(), f"Missing JNI C++ source: {jni_cpp_path}"
    jni_cpp = jni_cpp_path.read_text(encoding="utf-8")

    assert "package dev.sawtstudio.flow" in engine_kt
    assert "object SawtNativeEngine" in engine_kt
    assert 'System.loadLibrary("sawt_jni")' in engine_kt
    for fn_name in ("nativeIsCompiled", "nativeLoadModel", "nativeTranscribe", "nativeClose"):
        assert re.search(rf"\bexternal\s+fun\s+{fn_name}\b", engine_kt), (
            f"SawtNativeEngine.kt missing external fun `{fn_name}` (Immutable JNI invariant)"
        )
        c_sym = f"Java_dev_sawtstudio_flow_SawtNativeEngine_{fn_name}"
        assert c_sym in jni_cpp, (
            f"sawt_jni.cpp missing JNIEXPORT symbol `{c_sym}` (Immutable JNI invariant)"
        )

    # 3. Android 15 FGS startup order & CrashGuard in FloatingPillService
    pill_kt = read_kotlin_stripped(ANDROID_JAVA_DIR / "FloatingPillService.kt", feature_ref="F5 / FGS Invariant")
    assert "START_NOT_STICKY" in pill_kt, "FloatingPillService.onStartCommand must return START_NOT_STICKY"
    assert "MicActivatorActivity" in pill_kt, "FloatingPillService must preserve MicActivatorActivity trampoline"
    assert "CrashGuard.install" in pill_kt, "FloatingPillService must preserve CrashGuard.install"

    # Verify overlay attach happens before foreground promotion in onCreate() (or fallback onStartCommand()).
    attach_re = re.compile(r"\b(?:attach[A-Za-z0-9_]*Window[A-Za-z0-9_]*|attachFloating[A-Za-z0-9_]*)\s*\(")
    fg_re = re.compile(r"\b(?:promoteForeground|startForeground)[A-Za-z0-9_]*\s*\(")

    on_create_body = extract_kotlin_function_body(pill_kt, "onCreate")
    on_start_body = extract_kotlin_function_body(pill_kt, "onStartCommand")
    assert on_create_body is not None, "FloatingPillService missing override fun onCreate()"
    assert on_start_body is not None, "FloatingPillService missing override fun onStartCommand(...)"
    assert "START_NOT_STICKY" in on_start_body, "FloatingPillService.onStartCommand must return START_NOT_STICKY"

    attach_in_create = attach_re.search(on_create_body)
    fg_in_create = fg_re.search(on_create_body)
    if attach_in_create is not None:
        if fg_in_create is not None:
            assert attach_in_create.start() < fg_in_create.start(), (
                "Android 15 FGS startup order violated in onCreate(): "
                "overlay window MUST attach BEFORE startForeground/promoteForeground"
            )
        assert fg_in_create is not None or fg_re.search(on_start_body) is not None, (
            "FloatingPillService attaches window in onCreate() but never calls startForeground/promoteForeground"
        )
    else:
        assert fg_in_create is None, (
            "Android 15 FGS startup order violated: onCreate() promotes foreground service "
            "before overlay window is attached in onStartCommand()"
        )
        attach_in_start = attach_re.search(on_start_body)
        fg_in_start = fg_re.search(on_start_body)
        assert attach_in_start is not None and fg_in_start is not None, (
            "Could not verify attach-before-foreground sequence in FloatingPillService.onCreate() or onStartCommand()"
        )
        assert attach_in_start.start() < fg_in_start.start(), (
            "Android 15 FGS startup order violated in onStartCommand(): "
            "overlay window MUST attach BEFORE startForeground/promoteForeground"
        )

    # 4. AudioRecorder16k 4-source fallback invariant
    audio_kt = read_kotlin_stripped(ANDROID_JAVA_DIR / "AudioRecorder16k.kt", feature_ref="Audio Invariant")
    assert "16_000" in audio_kt or "16000" in audio_kt, "AudioRecorder16k must preserve 16kHz sample rate"
    for src in ("VOICE_RECOGNITION", "MIC", "DEFAULT", "CAMCORDER"):
        assert src in audio_kt, f"AudioRecorder16k missing fallback audio source `{src}`"
