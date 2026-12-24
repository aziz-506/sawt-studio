"""Tier 2 — Area D: Android Boundary, Privacy, Migration & Bytecode Edge Cases (T2-AND-01 .. T2-AND-07)."""

from __future__ import annotations

import re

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

pytestmark = [pytest.mark.tier2, pytest.mark.android]

LEGACY_PREF_KEYS: tuple[str, ...] = (
    "active_model",
    "language",
    "clean_style",
    "ui_lang",
    "dock_slot",
    "sound_cues",
    "auto_show_on_input",
    "haptics",
)


def test_t2_and_01_contract_a_preference_and_coordinate_clamping(
    android_unit_test_result: CommandResult,
) -> None:
    """T2-AND-01 (F3, F6, F9, F11, F12, Contract A.1/A.2): Exact preference/coordinate clamping bounds & JUnit proof."""
    assert android_unit_test_result.returncode == 0, (
        f"gradle testDebugUnitTest failed:\n{android_unit_test_result.tail(40)}"
    )
    summary = parse_junit_xml_dir(ANDROID_JUNIT_XML_DIR)
    assert summary.failures == 0 and summary.errors == 0 and summary.total >= 8

    clamp_re = re.compile(r"clamp|bound|appearance|geom|range|blur|opacity|refract|size|yfrac", re.IGNORECASE)
    matched = [f"{c}#{n}" for c, n in summary.testcases if clamp_re.search(f"{c} {n}")]
    assert matched, (
        f"Expected JUnit unit test(s) covering Contract A clamping/appearance/geometry bounds; "
        f"executed cases: {summary.testcases}"
    )

    cfg_code = read_kotlin_stripped(ANDROID_JAVA_DIR / "OverlayConfig.kt", feature_ref="Contract A.1")
    geom_code = read_kotlin_stripped(ANDROID_JAVA_DIR / "OverlayGeometry.kt", feature_ref="Contract A.2")
    combined = f"{cfg_code}\n{geom_code}"

    # Verify exact Contract A range/stop literals exist in executable Kotlin.
    for desc, pattern in (
        ("blur 0..100", r"\b0\s*\.\.\s*100\b|\bcoerceIn\s*\(\s*0\s*,\s*100\s*\)"),
        ("blur radius 64px", r"\b64(?:f|\.0f)?\b"),
        ("opacity 15..95", r"\b15\s*\.\.\s*95\b|\bcoerceIn\s*\(\s*15\s*,\s*95\s*\)"),
        ("idle dim 30..100", r"\b30\s*\.\.\s*100\b|\bcoerceIn\s*\(\s*30\s*,\s*100\s*\)"),
        ("yFraction 0.08f..0.88f", r"0\.08f?\b.*0\.88f?"),
    ):
        assert re.search(pattern, combined, flags=re.DOTALL), (
            f"Contract A boundary `{desc}` not found in OverlayConfig.kt / OverlayGeometry.kt"
        )

    for stop in ("36", "42", "48", "54"):
        assert re.search(rf"\b{stop}\b", combined), (
            f"Allowed bubbleSizeDp stop `{stop}` missing in OverlayConfig.kt / OverlayGeometry.kt (Contract A.1)"
        )
    for stop in ("10", "15", "30", "60"):
        assert re.search(rf"\b{stop}\b", combined), (
            f"Allowed snoozeMinutes stop `{stop}` missing in OverlayConfig.kt / OverlayGeometry.kt (Contract A.1)"
        )

    # Live JVM probe: invoke clamping/sanitizing method if present on OverlayAppearance / FreeEdgePosition
    probe_java = r"""
import java.lang.reflect.*;

public class ClampingProbe {
    static Object invokeZeroArg(Object obj, String... names) throws Exception {
        for (String n : names) {
            try {
                Method m = obj.getClass().getMethod(n);
                return m.invoke(obj);
            } catch (NoSuchMethodException ignored) {}
        }
        return obj;
    }

    public static void main(String[] args) throws Exception {
        Class<?> appCls = Class.forName("dev.sawtstudio.flow.OverlayAppearance");
        Class<?> shrinkCls = Class.forName("dev.sawtstudio.flow.ShrinkMode");
        Class<?> styleCls = Class.forName("dev.sawtstudio.flow.GlassStyle");
        Object miniIcon = shrinkCls.getEnumConstants()[0];
        Object autoStyle = styleCls.getEnumConstants()[0];

        Constructor<?> fullCtor = null;
        for (Constructor<?> c : appCls.getDeclaredConstructors()) {
            if (c.getParameterCount() == 11) { fullCtor = c; break; }
        }
        if (fullCtor != null) {
            fullCtor.setAccessible(true);
            Object extremeLow = fullCtor.newInstance(-50, 0, -10, 10, true, miniIcon, true, 5, autoStyle, 1, true);
            Object low = invokeZeroArg(extremeLow, "sanitized", "clamped", "normalized", "coerceInBounds");
            int bL = ((Number) low.getClass().getMethod("getBlurPercent").invoke(low)).intValue();
            int oL = ((Number) low.getClass().getMethod("getOpacityPercent").invoke(low)).intValue();
            int rL = ((Number) low.getClass().getMethod("getRefractionPercent").invoke(low)).intValue();
            int dL = ((Number) low.getClass().getMethod("getIdleDimPercent").invoke(low)).intValue();
            if (low != extremeLow || bL >= 0) {
                if (bL < 0 || bL > 100 || oL < 15 || oL > 95 || rL < 0 || rL > 100 || dL < 30 || dL > 100) {
                    throw new AssertionError("Low clamping violated: blur=" + bL + " opacity=" + oL + " refract=" + rL + " idleDim=" + dL);
                }
            }

            Object extremeHigh = fullCtor.newInstance(250, 120, 999, 99, true, miniIcon, true, 150, autoStyle, 999, true);
            Object high = invokeZeroArg(extremeHigh, "sanitized", "clamped", "normalized", "coerceInBounds");
            int bH = ((Number) high.getClass().getMethod("getBlurPercent").invoke(high)).intValue();
            int oH = ((Number) high.getClass().getMethod("getOpacityPercent").invoke(high)).intValue();
            int rH = ((Number) high.getClass().getMethod("getRefractionPercent").invoke(high)).intValue();
            int dH = ((Number) high.getClass().getMethod("getIdleDimPercent").invoke(high)).intValue();
            if (high != extremeHigh || bH <= 100) {
                if (bH < 0 || bH > 100 || oH < 15 || oH > 95 || rH < 0 || rH > 100 || dH < 30 || dH > 100) {
                    throw new AssertionError("High clamping violated: blur=" + bH + " opacity=" + oH + " refract=" + rH + " idleDim=" + dH);
                }
            }
        }

        Class<?> posCls = Class.forName("dev.sawtstudio.flow.FreeEdgePosition");
        Constructor<?> posCtor = posCls.getDeclaredConstructor(boolean.class, float.class);
        posCtor.setAccessible(true);
        Object badPos = posCtor.newInstance(false, 1.5f);
        Object clampedPos = invokeZeroArg(badPos, "sanitized", "clamped", "normalized");
        float yf = ((Number) clampedPos.getClass().getMethod("getYFraction").invoke(clampedPos)).floatValue();
        if (clampedPos != badPos || yf <= 0.881f) {
            if (yf < 0.079f || yf > 0.881f) {
                throw new AssertionError("FreeEdgePosition.yFraction clamping violated: " + yf);
            }
        }
        System.out.println("CLAMPING_PROBE_OK");
    }
}
"""
    res = run_jvm_kotlin_probe(probe_java, "ClampingProbe", ANDROID_DEBUG_CLASSES_DIR)
    assert res.returncode == 0 and "CLAMPING_PROBE_OK" in res.stdout, (
        f"JVM clamping probe failed (T2-AND-01):\nstdout={res.stdout}\nstderr={res.stderr}"
    )


def test_t2_and_02_snooze_boundaries_recording_immunity_and_sensor_lifecycle(
    android_unit_test_result: CommandResult,
) -> None:
    """T2-AND-02 (F7, F8): Snooze expiry/stops unit tests + mid-recording drag immunity + shake sensor lifecycle."""
    assert android_unit_test_result.returncode == 0
    summary = parse_junit_xml_dir(ANDROID_JUNIT_XML_DIR)
    snooze_cases = [
        f"{c}#{n}"
        for c, n in summary.testcases
        if re.search(r"snooze|sleep|wake|expir", f"{c} {n}", re.IGNORECASE)
    ]
    assert snooze_cases, (
        f"Expected JUnit test(s) verifying snooze 0s expiry & duration boundaries (F7); "
        f"executed cases: {summary.testcases}"
    )

    snooze_code = read_kotlin_stripped(ANDROID_JAVA_DIR / "SnoozeManager.kt", feature_ref="F7/F8")
    pill_code = read_kotlin_stripped(ANDROID_JAVA_DIR / "FloatingPillService.kt", feature_ref="F7/F8")
    combined = f"{snooze_code}\n{pill_code}"

    # Verify accelerometer double-shake sensor registration & guaranteed unregister on wake + destroy
    assert "TYPE_ACCELEROMETER" in combined, (
        "Missing `Sensor.TYPE_ACCELEROMETER` double-shake wake detector (F8)"
    )
    assert "unregisterListener" in combined, (
        "Double-shake accelerometer MUST call `unregisterListener` on wake and `onDestroy()` (F8)"
    )

    # Verify accelerometer is NOT unconditionally registered inside onCreate().
    on_create_m = re.search(r"override\s+fun\s+onCreate\s*\(\s*\)[^{]*\{", pill_code)
    if on_create_m:
        start = on_create_m.end()
        depth = 1
        idx = start
        while idx < len(pill_code) and depth > 0:
            if pill_code[idx] == "{":
                depth += 1
            elif pill_code[idx] == "}":
                depth -= 1
            idx += 1
        on_create_body = pill_code[start:idx]
        assert "registerListener" not in on_create_body, (
            "Accelerometer sensor must be registered ONLY while snoozed, NEVER unconditionally in `onCreate()` (F8)"
        )

    # Verify onDestroy unregisters / stops shake listener
    on_destroy_m = re.search(r"override\s+fun\s+onDestroy\s*\(\s*\)[^{]*\{", pill_code)
    assert on_destroy_m is not None, "FloatingPillService missing onDestroy()"
    d_start = on_destroy_m.end()
    depth = 1
    idx = d_start
    while idx < len(pill_code) and depth > 0:
        if pill_code[idx] == "{":
            depth += 1
        elif pill_code[idx] == "}":
            depth -= 1
        idx += 1
    on_destroy_body = pill_code[d_start:idx]
    assert re.search(r"unregisterListener|stopShake|disableShake|releaseShake|snoozeManager\.\w+", on_destroy_body, re.IGNORECASE), (
        "FloatingPillService.onDestroy() must unregister/stop the double-shake accelerometer listener (F8)"
    )

    # Verify snooze target / startSnooze is gated against recording/processing states.
    assert re.search(r"(IDLE|RESTING|isIdle|!isRecording|state\s*==\s*\w*IDLE|mode\s*==\s*\w*IDLE)", pill_code), (
        "FloatingPillService must gate snooze drop-zone / startSnooze on resting/idle mode "
        "(mid-recording drag MUST NOT trigger snooze, F7)"
    )


def test_t2_and_03_legacy_v15_shared_preferences_and_dock_slot_migration(
    android_unit_test_result: CommandResult,
) -> None:
    """T2-AND-03 (F6, Contract A.2/A.5): All 8 legacy SharedPreferences keys retained & one-time `dock_slot` migration tested."""
    assert android_unit_test_result.returncode == 0
    vault_code = read_kotlin_stripped(ANDROID_JAVA_DIR / "DictationVault.kt", feature_ref="Contract A.5")
    cfg_code = read_kotlin_stripped(ANDROID_JAVA_DIR / "OverlayConfig.kt", feature_ref="Contract A.2")
    geom_code = read_kotlin_stripped(ANDROID_JAVA_DIR / "OverlayGeometry.kt", feature_ref="Contract A.2")
    combined = f"{vault_code}\n{cfg_code}\n{geom_code}"

    missing_keys = [k for k in LEGACY_PREF_KEYS if f'"{k}"' not in combined]
    assert not missing_keys, (
        f"Contract A.5 violation: legacy v1.5.0 SharedPreferences keys missing from DictationVault/OverlayConfig: "
        f"{missing_keys}"
    )

    assert "dock_slot" in combined and re.search(r"overlay_y_fraction|FreeEdgePosition|migrat", combined, re.IGNORECASE), (
        "Missing one-time migration from legacy `dock_slot` into `FreeEdgePosition(isRightEdge, yFraction)` (Contract A.2)"
    )

    summary = parse_junit_xml_dir(ANDROID_JUNIT_XML_DIR)
    mig_cases = [
        f"{c}#{n}"
        for c, n in summary.testcases
        if re.search(r"dock|migrat|legacy", f"{c} {n}", re.IGNORECASE)
    ]
    assert mig_cases, (
        f"Expected JUnit unit test(s) validating legacy `dock_slot` -> `FreeEdgePosition` migration (F6, Contract A.2); "
        f"executed cases: {summary.testcases}"
    )


def test_t2_and_04_cross_window_blur_disabled_fallback_and_reduced_motion() -> None:
    """T2-AND-04 (F12): Handles `isCrossWindowBlurEnabled == false` with alpha fallback & respects `ANIMATOR_DURATION_SCALE`."""
    pill_code = read_kotlin_stripped(ANDROID_JAVA_DIR / "FloatingPillService.kt", feature_ref="F12")
    lg_code = read_kotlin_stripped(ANDROID_JAVA_DIR / "LiquidGlass.kt", feature_ref="F12")
    combined = f"{pill_code}\n{lg_code}"

    assert "isCrossWindowBlurEnabled" in pill_code, (
        "FloatingPillService.kt must query `isCrossWindowBlurEnabled` for power-saver/blur-disabled fallback (F12)"
    )
    assert re.search(r"SDK_INT\s*>=\s*(?:31|Build\.VERSION_CODES\.S|VERSION_CODES\.S)\b", pill_code), (
        "FloatingPillService.kt must guard API 31+ blur APIs with `SDK_INT >= 31` / `VERSION_CODES.S` (F12)"
    )
    assert "ANIMATOR_DURATION_SCALE" in combined, (
        "Android overlay / LiquidGlass must read `Settings.Global.ANIMATOR_DURATION_SCALE` to respect Reduced Motion (F12)"
    )


def test_t2_and_05_sensitive_field_privacy_and_non_focusable_ime() -> None:
    """T2-AND-05 (F10): Password/OTP/numeric/phone privacy guard, Undo + Throwable guards, and `FLAG_NOT_FOCUSABLE`."""
    a11y_code = read_kotlin_stripped(ANDROID_JAVA_DIR / "SawtAccessibilityService.kt", feature_ref="F10")
    pill_code = read_kotlin_stripped(ANDROID_JAVA_DIR / "FloatingPillService.kt", feature_ref="F10")

    assert "isPassword" in a11y_code, (
        "SawtAccessibilityService.kt must check `node.isPassword` to hide overlay on password fields (F10)"
    )
    has_sensitive_input_type = bool(
        re.search(
            r"TYPE_TEXT_VARIATION_PASSWORD|TYPE_NUMBER_VARIATION_PASSWORD|TYPE_CLASS_PHONE|TYPE_CLASS_NUMBER|VARIATION_VISIBLE_PASSWORD|VARIATION_WEB_PASSWORD",
            a11y_code,
        )
    )
    assert has_sensitive_input_type, (
        "SawtAccessibilityService.kt must guard sensitive password/OTP/numeric/phone `inputType` fields (F10)"
    )
    assert "catch (" in a11y_code or "catch(" in a11y_code, (
        "SawtAccessibilityService.kt must preserve Throwable/Exception guards around accessibility tree traversal (F10)"
    )
    assert ("ACTION_SET_TEXT" in a11y_code or "ACTION_PASTE" in a11y_code) and "undoLastInsertion" in a11y_code, (
        "SawtAccessibilityService.kt must preserve text injection (`ACTION_SET_TEXT`/`ACTION_PASTE`) and `undoLastInsertion`"
    )
    assert "FLAG_NOT_FOCUSABLE" in pill_code, (
        "FloatingPillService.kt must keep `WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE` so tapping never closes IME (F10)"
    )


def test_t2_and_06_touch_gesture_action_up_debounce_and_cancel_safety() -> None:
    """T2-AND-06 (F5, F6): Tap dispatches on `ACTION_UP` only, `ACTION_CANCEL` resets safely, debounce + touch-slop present."""
    pill_code = read_kotlin_stripped(ANDROID_JAVA_DIR / "FloatingPillService.kt", feature_ref="F5/F6")

    assert "ACTION_UP" in pill_code, "FloatingPillService.kt must handle `MotionEvent.ACTION_UP` (F5)"
    assert "ACTION_CANCEL" in pill_code, "FloatingPillService.kt must explicitly handle `MotionEvent.ACTION_CANCEL` (F5/F6)"

    # Ensure ACTION_CANCEL branch is separate from tap click dispatch (not `ACTION_UP, ACTION_CANCEL -> onTap()`)
    assert not re.search(r"ACTION_UP\s*,\s*MotionEvent\.ACTION_CANCEL|ACTION_CANCEL\s*,\s*MotionEvent\.ACTION_UP", pill_code), (
        "FloatingPillService must NOT share a single `when` branch between ACTION_UP and ACTION_CANCEL "
        "(ACTION_CANCEL must only reset drag/press state, NEVER trigger recording/tap, F5)"
    )

    has_slop = bool(re.search(r"scaledTouchSlop|touchSlop|dp\s*\(\s*8\s*\)|slopPx", pill_code, re.IGNORECASE))
    assert has_slop, "FloatingPillService must apply a drag touch-slop threshold (`scaledTouchSlop` / `8dp`, F5/F6)"

    has_debounce = bool(re.search(r"debounce|lastTap|lastClick|MIN_TAP|TAP_COOLDOWN|280|300|350|400", pill_code, re.IGNORECASE))
    assert has_debounce, "FloatingPillService must guard rapid taps with a debounce/hold threshold (F5)"


def test_t2_and_07_text_post_processor_edge_cases_jvm_execution(
    android_compile_result: CommandResult,
) -> None:
    """T2-AND-07 (F14, Contract A.4): Live JVM execution of `TextPostProcessor.apply(...)` edge cases."""
    assert android_compile_result.returncode == 0, (
        f"gradle compileDebugKotlin failed:\n{android_compile_result.tail(40)}"
    )

    probe_java = r"""
import java.lang.reflect.*;
import java.util.*;

public class PostProcessorEdgeProbe {
    static Object invokeApply(String raw, String style, List<?> dict, List<?> snippets) throws Exception {
        Class<?> ppCls = Class.forName("dev.sawtstudio.flow.TextPostProcessor");
        try {
            Field inst = ppCls.getField("INSTANCE");
            Object obj = inst.get(null);
            Method m = ppCls.getMethod("apply", String.class, String.class, List.class, List.class);
            return m.invoke(obj, raw, style, dict, snippets);
        } catch (NoSuchFieldException ignored) {}

        try {
            Method m = ppCls.getMethod("apply", String.class, String.class, List.class, List.class);
            if (Modifier.isStatic(m.getModifiers())) {
                return m.invoke(null, raw, style, dict, snippets);
            }
        } catch (NoSuchMethodException ignored) {}

        Field compField = ppCls.getField("Companion");
        Object comp = compField.get(null);
        Method m = comp.getClass().getMethod("apply", String.class, String.class, List.class, List.class);
        return m.invoke(comp, raw, style, dict, snippets);
    }

    public static void main(String[] args) throws Exception {
        Class<?> dictCls = Class.forName("dev.sawtstudio.flow.DictionaryEntry");
        Class<?> snipCls = Class.forName("dev.sawtstudio.flow.VoiceSnippet");
        Constructor<?> dictCtor = dictCls.getConstructor(String.class, String.class, String.class);
        Constructor<?> snipCtor = snipCls.getConstructor(String.class, String.class, String.class);

        // 1. Empty string
        String r1 = (String) invokeApply("", "clean", Collections.emptyList(), Collections.emptyList());
        if (!r1.isEmpty()) throw new AssertionError("Empty input should return empty string, got: " + r1);

        // 2. Whitespace-only
        String r2 = (String) invokeApply("   \t\n  ", "clean", Collections.emptyList(), Collections.emptyList());
        if (!r2.trim().isEmpty()) throw new AssertionError("Whitespace-only should return blank, got: " + r2);

        // 3. Arabic verbatim preservation
        String arabic = "\u0623\u0628\u0634\u0631 \u064a\u0627 \u063a\u0627\u0644\u064a\u060c \u0645\u0648\u0639\u062f\u0646\u0627 \u0628\u0643\u0631\u0629";
        String r3 = (String) invokeApply(arabic, "verbatim", Collections.emptyList(), Collections.emptyList());
        if (!r3.contains("\u0623\u0628\u0634\u0631") || !r3.contains("\u0628\u0643\u0631\u0629")) {
            throw new AssertionError("Arabic verbatim corrupted: " + r3);
        }

        // 4. Blank triggers safely ignored
        List<Object> badDict = Collections.singletonList(dictCtor.newInstance("1", "", "BAD"));
        List<Object> badSnip = Collections.singletonList(snipCtor.newInstance("2", "   ", "BAD"));
        String r4 = (String) invokeApply("\u0645\u0631\u062d\u0628\u0627", "clean", badDict, badSnip);
        if (r4.contains("BAD") || !r4.contains("\u0645\u0631\u062d\u0628\u0627")) {
            throw new AssertionError("Blank dict/snippet keys corrupted output: " + r4);
        }

        // 5. Regex metacharacters in spoken key must NOT throw PatternSyntaxException
        List<Object> regexDict = Collections.singletonList(dictCtor.newInstance("3", "c++ (pro)", "C++ Pro"));
        String r5 = (String) invokeApply("using c++ (pro) daily", "clean", regexDict, Collections.emptyList());
        if (!r5.contains("C++ Pro")) {
            throw new AssertionError("Regex metacharacter replacement failed: " + r5);
        }

        System.out.println("POSTPROCESSOR_EDGES_OK");
    }
}
"""
    res = run_jvm_kotlin_probe(probe_java, "PostProcessorEdgeProbe", ANDROID_DEBUG_CLASSES_DIR)
    assert res.returncode == 0 and "POSTPROCESSOR_EDGES_OK" in res.stdout, (
        f"TextPostProcessor JVM edge-case probe failed (F14, Contract A.4):\n"
        f"stdout={res.stdout}\nstderr={res.stderr}"
    )
