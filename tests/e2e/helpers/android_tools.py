"""Android toolchain discovery, Kotlin comment-stripping, Gradle, JUnit XML & JVM bytecode probe helpers."""

from __future__ import annotations

import glob
import os
import re
import shutil
import subprocess
import tempfile
import xml.etree.ElementTree as ET
from dataclasses import dataclass, field
from pathlib import Path
from typing import Sequence

from helpers.env_bootstrap import REPO_ROOT

ANDROID_DIR = REPO_ROOT / "android"
ANDROID_APP_DIR = ANDROID_DIR / "app"
ANDROID_JAVA_DIR = ANDROID_APP_DIR / "src" / "main" / "java" / "dev" / "sawtstudio" / "flow"
ANDROID_RES_DIR = ANDROID_APP_DIR / "src" / "main" / "res"
ANDROID_MANIFEST_PATH = ANDROID_APP_DIR / "src" / "main" / "AndroidManifest.xml"
ANDROID_DEBUG_CLASSES_DIR = ANDROID_APP_DIR / "build" / "tmp" / "kotlin-classes" / "debug"
ANDROID_JUNIT_XML_DIR = ANDROID_APP_DIR / "build" / "test-results" / "testDebugUnitTest"
ANDROID_RELEASE_APK = ANDROID_APP_DIR / "build" / "outputs" / "apk" / "release" / "app-release.apk"

TRANSCRIBE_BUILD_DIR = Path("/tmp/transcribe_android_arm64")
TRANSCRIBE_INCLUDE_DIR = Path("/tmp/transcribe_src/include")


@dataclass
class CommandResult:
    cmd: list[str]
    returncode: int
    stdout: str
    stderr: str

    @property
    def combined(self) -> str:
        return f"{self.stdout}\n{self.stderr}"

    def tail(self, lines: int = 40) -> str:
        all_lines = self.combined.splitlines()
        return "\n".join(all_lines[-lines:])


@dataclass
class JUnitSummary:
    xml_files: list[Path] = field(default_factory=list)
    total: int = 0
    failures: int = 0
    errors: int = 0
    skipped: int = 0
    testcases: list[tuple[str, str]] = field(default_factory=list)
    failed_details: list[str] = field(default_factory=list)


def _version_sort_key(path: Path) -> tuple[int, ...]:
    nums = [int(x) for x in re.findall(r"\d+", path.parent.name)]
    return tuple(nums) if nums else (0,)


def find_android_build_tool(tool_name: str) -> Path:
    """Dynamically locate the highest-version Android SDK build-tool binary (`aapt2`, `apksigner`, `dexdump`)."""
    sdk_root = Path(os.environ.get("ANDROID_SDK_ROOT") or os.environ.get("ANDROID_HOME") or "/opt/android-sdk")
    candidates = [
        Path(p)
        for p in glob.glob(str(sdk_root / "build-tools" / "*" / tool_name))
        if Path(p).is_file()
    ]
    if candidates:
        candidates.sort(key=_version_sort_key, reverse=True)
        return candidates[0]
    on_path = shutil.which(tool_name)
    if on_path:
        return Path(on_path)
    raise AssertionError(
        f"Android build-tool `{tool_name}` not found under {sdk_root / 'build-tools'} or PATH"
    )


def find_ndk_tool(tool_name: str) -> Path:
    """Dynamically locate an NDK LLVM binary (`llvm-nm`, `llvm-readelf`, `llvm-objdump`)."""
    sdk_root = Path(os.environ.get("ANDROID_SDK_ROOT") or os.environ.get("ANDROID_HOME") or "/opt/android-sdk")
    candidates = [
        Path(p)
        for p in glob.glob(
            str(sdk_root / "ndk" / "*" / "toolchains" / "llvm" / "prebuilt" / "linux-x86_64" / "bin" / tool_name)
        )
        if Path(p).is_file()
    ]
    if candidates:
        candidates.sort(key=lambda p: tuple(int(x) for x in re.findall(r"\d+", str(p))), reverse=True)
        return candidates[0]
    on_path = shutil.which(tool_name)
    if on_path:
        return Path(on_path)
    raise AssertionError(f"Android NDK tool `{tool_name}` not found under {sdk_root / 'ndk'} or PATH")


def find_gradle() -> Path:
    """Locate the Gradle executable (`/usr/share/gradle/bin/gradle` or PATH)."""
    preferred = Path("/usr/share/gradle/bin/gradle")
    if preferred.is_file():
        return preferred
    on_path = shutil.which("gradle")
    if on_path:
        return Path(on_path)
    raise AssertionError("Gradle binary not found at /usr/share/gradle/bin/gradle or on PATH")


def find_kotlin_runtime_jars() -> list[Path]:
    """Locate cached Kotlin stdlib and coroutines JVM JARs from `~/.gradle/caches`."""
    cache_root = Path.home() / ".gradle" / "caches" / "modules-2" / "files-2.1"
    jars: list[Path] = []
    patterns = [
        cache_root / "org.jetbrains.kotlin" / "kotlin-stdlib" / "*" / "*" / "kotlin-stdlib-*.jar",
        cache_root / "org.jetbrains.kotlinx" / "kotlinx-coroutines-core-jvm" / "*" / "*" / "kotlinx-coroutines-core-jvm-*.jar",
    ]
    for pat in patterns:
        matches = [
            Path(p)
            for p in glob.glob(str(pat))
            if Path(p).is_file()
            and not p.endswith(("-sources.jar", "-javadoc.jar", "-tests.jar"))
        ]
        if matches:
            matches.sort(key=lambda p: tuple(int(x) for x in re.findall(r"\d+", p.name)), reverse=True)
            jars.append(matches[0])
    assert jars, (
        f"No kotlin-stdlib JAR found under {cache_root}. Run Gradle compile/test first to populate cache."
    )
    return jars


def strip_kotlin_comments(src: str) -> str:
    """Strip `//` and nested `/* ... */` comments from Kotlin/Java while preserving string literals and line numbers."""
    out: list[str] = []
    n = len(src)
    i = 0
    while i < n:
        ch = src[i]
        nxt = src[i + 1] if i + 1 < n else ""

        # Triple-quoted Kotlin raw string """..."""
        if ch == '"' and src[i : i + 3] == '"""':
            out.append('"""')
            i += 3
            while i < n:
                if src[i : i + 3] == '"""':
                    # Handle trailing extra quotes inside raw string (e.g., """"foo"""")
                    while i + 3 < n and src[i + 3] == '"':
                        out.append('"')
                        i += 1
                    out.append('"""')
                    i += 3
                    break
                out.append(src[i])
                i += 1
            continue

        # Double-quoted string literal
        if ch == '"':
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
                if c == '"':
                    break
            continue

        # Character literal
        if ch == "'":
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
                if c == "'":
                    break
            continue

        # Line comment //
        if ch == "/" and nxt == "/":
            i += 2
            while i < n and src[i] != "\n":
                i += 1
            continue

        # Block comment /* ... */ (supports Kotlin nesting)
        if ch == "/" and nxt == "*":
            depth = 1
            i += 2
            while i < n and depth > 0:
                if src[i : i + 2] == "/*":
                    depth += 1
                    i += 2
                elif src[i : i + 2] == "*/":
                    depth -= 1
                    i += 2
                else:
                    if src[i] == "\n":
                        out.append("\n")
                    i += 1
            out.append(" ")
            continue

        out.append(ch)
        i += 1

    return "".join(out)


def read_kotlin_stripped(path: Path, feature_ref: str = "Contract A") -> str:
    """Read a Kotlin/Java file and strip comments; fail cleanly with Requirement context if absent."""
    assert path.is_file(), (
        f"Expected Android source file is missing ({feature_ref}): {path.relative_to(REPO_ROOT)}"
    )
    return strip_kotlin_comments(path.read_text(encoding="utf-8"))


def read_all_android_kotlin_stripped() -> dict[Path, str]:
    """Return `{path: comment_stripped_source}` for all `.kt` and `.java` files under `android/app/src/main/java`."""
    root = ANDROID_APP_DIR / "src" / "main" / "java"
    assert root.is_dir(), f"Android Java/Kotlin source tree missing: {root}"
    result: dict[Path, str] = {}
    for ext in ("*.kt", "*.java"):
        for file_path in sorted(root.rglob(ext)):
            result[file_path] = strip_kotlin_comments(file_path.read_text(encoding="utf-8"))
    return result


def find_matching_delim(
    src: str,
    open_idx: int,
    open_ch: str = "{",
    close_ch: str = "}",
) -> int:
    """Return index of the matching closing delimiter, skipping Kotlin strings, raw strings, templates, chars & comments."""
    if open_idx < 0 or open_idx >= len(src) or src[open_idx] != open_ch:
        return -1
    n = len(src)
    i = open_idx + 1
    # Stack entries: ('delim', close_char) | ('str', '"') | ('raw_str', '"""') | ('tmpl_brace', '}')
    stack: list[tuple[str, str]] = [("delim", close_ch)]
    while i < n and stack:
        mode, expected = stack[-1]
        ch = src[i]
        nxt = src[i + 1] if i + 1 < n else ""

        if mode == "str":
            if ch == "\\" and i + 1 < n:
                i += 2
                continue
            if ch == "$" and nxt == "{":
                stack.append(("tmpl_brace", "}"))
                i += 2
                continue
            if ch == '"':
                stack.pop()
            i += 1
            continue

        if mode == "raw_str":
            if ch == "$" and nxt == "{":
                stack.append(("tmpl_brace", "}"))
                i += 2
                continue
            if src[i : i + 3] == '"""':
                while i + 3 < n and src[i + 3] == '"':
                    i += 1
                stack.pop()
                i += 3
                continue
            i += 1
            continue

        # Code context ('delim' or 'tmpl_brace')
        if ch == "/" and nxt == "/":
            i += 2
            while i < n and src[i] != "\n":
                i += 1
            continue
        if ch == "/" and nxt == "*":
            depth = 1
            i += 2
            while i < n and depth > 0:
                if src[i : i + 2] == "/*":
                    depth += 1
                    i += 2
                elif src[i : i + 2] == "*/":
                    depth -= 1
                    i += 2
                else:
                    i += 1
            continue
        if ch == '"' and src[i : i + 3] == '"""':
            stack.append(("raw_str", '"""'))
            i += 3
            continue
        if ch == '"':
            stack.append(("str", '"'))
            i += 1
            continue
        if ch == "'":
            i += 1
            while i < n:
                c = src[i]
                if c == "\\" and i + 1 < n:
                    i += 2
                    continue
                i += 1
                if c == "'":
                    break
            continue

        if mode == "tmpl_brace":
            if ch == "{":
                stack.append(("delim", "}"))
            elif ch == "}":
                stack.pop()
            i += 1
            continue

        if ch == open_ch:
            stack.append(("delim", close_ch))
        elif ch == expected:
            stack.pop()
            if not stack:
                return i
        elif open_ch != "{" and ch == "{":
            stack.append(("delim", "}"))
        elif open_ch != "(" and ch == "(":
            stack.append(("delim", ")"))
        i += 1
    return -1


def extract_kotlin_block(src: str, open_brace_idx: int) -> str:
    """Return the inner substring between `{` at `open_brace_idx` and its matching `}`."""
    end = find_matching_delim(src, open_brace_idx, "{", "}")
    assert end != -1, f"Unbalanced Kotlin block starting at char offset {open_brace_idx}"
    return src[open_brace_idx + 1 : end]


def mask_kotlin_literals(src: str) -> str:
    """Replace string/raw-string/char literal contents with same-length spaces (preserving newlines & offsets)."""
    out = list(src)
    n = len(src)
    i = 0
    while i < n:
        if src[i : i + 3] == '"""':
            start = i
            i += 3
            while i < n and src[i : i + 3] != '"""':
                i += 1
            while i + 3 < n and src[i + 3] == '"':
                i += 1
            end = min(n, i + 3)
            for k in range(start, end):
                if out[k] != "\n":
                    out[k] = " "
            i = end
            continue
        if src[i] == '"':
            start = i
            i += 1
            while i < n:
                if src[i] == "\\" and i + 1 < n:
                    i += 2
                    continue
                if src[i] == '"':
                    i += 1
                    break
                i += 1
            for k in range(start, i):
                if out[k] != "\n":
                    out[k] = " "
            continue
        if src[i] == "'":
            start = i
            i += 1
            while i < n:
                if src[i] == "\\" and i + 1 < n:
                    i += 2
                    continue
                if src[i] == "'":
                    i += 1
                    break
                i += 1
            for k in range(start, i):
                if out[k] != "\n":
                    out[k] = " "
            continue
        i += 1
    return "".join(out)


def find_kotlin_functions(
    src: str,
    name_pattern: str = r"[A-Za-z_][A-Za-z0-9_]*",
) -> list[tuple[str, str, int, int]]:
    """Return `(name, body, decl_start, decl_end)` for all matching Kotlin block- or expression-body functions."""
    masked = mask_kotlin_literals(src)
    fn_re = re.compile(rf"\bfun\s+(?:<[^>\n]+>\s+)?(?:[A-Za-z0-9_.]+\.)?({name_pattern})\s*\(")
    results: list[tuple[str, str, int, int]] = []
    n = len(src)
    for m in fn_re.finditer(masked):
        name = m.group(1)
        paren_close = find_matching_delim(src, m.end() - 1, "(", ")")
        if paren_close == -1:
            continue
        i = paren_close + 1
        angle_depth = 0
        body = ""
        decl_start = -1
        decl_end = -1
        while i < n:
            ch = masked[i]
            nxt = masked[i + 1] if i + 1 < n else ""
            if ch == "<":
                angle_depth += 1
                i += 1
                continue
            if ch == ">" and angle_depth > 0:
                angle_depth -= 1
                i += 1
                continue
            if angle_depth == 0:
                if ch == "{":
                    end_brace = find_matching_delim(src, i, "{", "}")
                    if end_brace != -1:
                        body = src[i + 1 : end_brace]
                        decl_start = m.start()
                        decl_end = end_brace + 1
                    break
                if ch == "=" and nxt != "=":
                    j = i + 1
                    while j < n and src[j] in " \t":
                        j += 1
                    stmt_start = j
                    p_depth = 0
                    while j < n:
                        c = masked[j]
                        if c == "(":
                            p_depth += 1
                        elif c == ")" and p_depth > 0:
                            p_depth -= 1
                        elif c == "{":
                            end_b = find_matching_delim(src, j, "{", "}")
                            if end_b != -1:
                                j = end_b + 1
                                continue
                        elif c == "\n" and p_depth == 0:
                            rest = masked[j + 1 :].lstrip(" \t")
                            if not rest.startswith((".", "?.", "&&", "||", "+", "-", "?:")):
                                break
                        j += 1
                    body = src[stmt_start:j]
                    decl_start = m.start()
                    decl_end = j
                    break
                if ch == "\n":
                    rest = masked[i + 1 :].lstrip(" \t")
                    if re.match(
                        r"^(?:@|override\b|private\b|internal\b|public\b|protected\b|fun\b|val\b|var\b|class\b|object\b|\})",
                        rest,
                    ):
                        break
            i += 1
        if decl_start != -1:
            results.append((name, body, decl_start, decl_end))
    return results


def extract_kotlin_function_body(src: str, exact_name: str) -> str | None:
    """Return the body of the first function matching `exact_name`, or `None` if absent."""
    hits = find_kotlin_functions(src, re.escape(exact_name))
    return hits[0][1] if hits else None


def audit_liquid_glass_shader_caching(lg_code: str) -> list[str]:
    """Audit `LiquidGlass.kt` for per-frame AGSL `RuntimeShader` recompilation (helper-aware & brace-balanced)."""
    masked = mask_kotlin_literals(lg_code)
    shader_positions = [m.start() for m in re.finditer(r"\bRuntimeShader\s*\(", masked)]
    if not shader_positions:
        return ["No `RuntimeShader(...)` construction found in LiquidGlass.kt (F12)"]

    n = len(lg_code)

    def _skip_ws(idx: int) -> int:
        while idx < n and lg_code[idx] in " \t\r\n":
            idx += 1
        return idx

    rem_blocks: list[tuple[str, int, int]] = []
    for m in re.finditer(r"\bremember\b", masked):
        idx = _skip_ws(m.end())
        keys = ""
        if idx < n and lg_code[idx] == "(":
            close_p = find_matching_delim(lg_code, idx, "(", ")")
            if close_p == -1:
                continue
            keys = masked[idx + 1 : close_p].strip()
            idx = _skip_ws(close_p + 1)
        if idx < n and lg_code[idx] == "{":
            end_b = find_matching_delim(lg_code, idx, "{", "}")
            if end_b != -1:
                rem_blocks.append((keys, idx + 1, end_b))

    draw_blocks: list[tuple[str, int, int]] = []
    for m in re.finditer(
        r"\b(drawWithContent|drawBehind|onDrawWithContent|onDrawBehind|graphicsLayer|Canvas)\b",
        masked,
    ):
        idx = _skip_ws(m.end())
        if idx < n and lg_code[idx] == "(":
            close_p = find_matching_delim(lg_code, idx, "(", ")")
            if close_p == -1:
                continue
            idx = _skip_ws(close_p + 1)
        if idx < n and lg_code[idx] == "{":
            end_b = find_matching_delim(lg_code, idx, "{", "}")
            if end_b != -1:
                draw_blocks.append((m.group(1), idx + 1, end_b))

    lazy_blocks: list[tuple[int, int]] = []
    for m in re.finditer(r"\blazy\b", masked):
        idx = _skip_ws(m.end())
        if idx < n and lg_code[idx] == "(":
            close_p = find_matching_delim(lg_code, idx, "(", ")")
            if close_p == -1:
                continue
            idx = _skip_ws(close_p + 1)
        if idx < n and lg_code[idx] == "{":
            end_b = find_matching_delim(lg_code, idx, "{", "}")
            if end_b != -1:
                lazy_blocks.append((idx + 1, end_b))

    all_fns = find_kotlin_functions(lg_code)

    animated_key_re = re.compile(
        r"\b(?:pressBoost|press|offset|scale|alpha|anim\w*|progress|boxSize|size|width|height|"
        r"blur\w*|refract\w*|dispersion\w*|tint\w*|color\w*|corner\w*|time\w*|scroll\w*|drag\w*|thumb\w*|lens\w*)\b",
        re.IGNORECASE,
    )
    cache_guard_re = re.compile(
        r"\b(?:ThreadLocal|getOrPut|LruCache|ConcurrentHashMap|cachedShader|shaderCache)\b"
    )

    def _is_static_remember(keys: str) -> bool:
        if keys == "":
            return True
        if animated_key_re.search(keys):
            return False
        parts = [p.strip() for p in keys.split(",") if p.strip()]
        return bool(parts) and all(
            p == "Unit"
            or bool(re.fullmatch(r"(?:[A-Za-z_][A-Za-z0-9_]*\.)*[A-Z][A-Z0-9_]*", p))
            or bool(re.search(r"agsl|shader", p, re.IGNORECASE))
            for p in parts
        )

    def _in_draw(pos: int) -> str | None:
        for bname, s, e in draw_blocks:
            if s <= pos < e:
                return bname
        return None

    def _in_animated_remember(pos: int) -> str | None:
        for keys, s, e in rem_blocks:
            if s <= pos < e and animated_key_re.search(keys):
                return keys
        return None

    def _in_static_remember(pos: int) -> bool:
        return any(s <= pos < e and _is_static_remember(keys) for keys, s, e in rem_blocks)

    def _in_lazy(pos: int) -> bool:
        return any(s <= pos < e for s, e in lazy_blocks)

    def _enclosing_fns(pos: int) -> list[tuple[str, str, int, int]]:
        return [fn for fn in all_fns if fn[2] <= pos < fn[3]]

    def _is_fn_decl(pos: int) -> bool:
        line_start = masked.rfind("\n", 0, pos) + 1
        prefix = masked[line_start:pos]
        return bool(re.search(r"\bfun\s+(?:<[^>\n]+>\s+)?(?:[A-Za-z0-9_.]+\.)?$", prefix))

    errors: list[str] = []
    cached_count = 0
    allocating_fns: set[str] = set()

    for pos in shader_positions:
        draw_hit = _in_draw(pos)
        if draw_hit is not None:
            errors.append(f"`RuntimeShader(...)` constructed directly inside per-frame `{draw_hit}` block (F12)")
        anim_keys = _in_animated_remember(pos)
        if anim_keys is not None:
            errors.append(
                f"`RuntimeShader(...)` constructed inside animated `remember({anim_keys})` (per-frame recompile, F12)"
            )
        if draw_hit is None and anim_keys is None:
            enc = _enclosing_fns(pos)
            has_cache_guard = any(cache_guard_re.search(mask_kotlin_literals(body)) for _, body, _, _ in enc)
            if _in_static_remember(pos) or _in_lazy(pos) or has_cache_guard:
                cached_count += 1
            else:
                for fname, _, _, _ in enc:
                    allocating_fns.add(fname)

    # Transitive closure across helper functions that call uncached shader allocators
    changed = True
    while changed:
        changed = False
        for fname, body, d_start, d_end in all_fns:
            if fname in allocating_fns:
                continue
            if cache_guard_re.search(mask_kotlin_literals(body)):
                continue
            for alloc_fn in list(allocating_fns):
                call_re = re.compile(rf"\b{re.escape(alloc_fn)}\s*\(")
                for cm in call_re.finditer(masked, d_start, d_end):
                    cpos = cm.start()
                    if _is_fn_decl(cpos):
                        continue
                    if not _in_static_remember(cpos) and not _in_lazy(cpos):
                        allocating_fns.add(fname)
                        changed = True
                        break
                if fname in allocating_fns:
                    break

    for alloc_fn in sorted(allocating_fns):
        call_re = re.compile(rf"\b{re.escape(alloc_fn)}\s*\(")
        for cm in call_re.finditer(masked):
            cpos = cm.start()
            if _is_fn_decl(cpos):
                continue
            draw_hit = _in_draw(cpos)
            if draw_hit is not None:
                errors.append(
                    f"Uncached shader helper `{alloc_fn}(...)` called inside per-frame `{draw_hit}` block (F12)"
                )
            anim_keys = _in_animated_remember(cpos)
            if anim_keys is not None:
                errors.append(
                    f"Uncached shader helper `{alloc_fn}(...)` called inside animated `remember({anim_keys})` (F12)"
                )
            if draw_hit is None and anim_keys is None and (_in_static_remember(cpos) or _in_lazy(cpos)):
                cached_count += 1

    if cached_count < 1:
        errors.append(
            "LiquidGlass.kt has zero cached `RuntimeShader` instances "
            "(expected zero-key/static `remember`, `by lazy`, or ThreadLocal/map cache, F12)"
        )

    return errors


def verify_android_f11_toast_and_copy_fallback(
    pill_code: str,
    a11y_code: str,
    geom_code: str = "",
) -> None:
    """Verify F11: compact translucent post-insert toast (~168x38dp, 3.2s, Undo) & Copy/Share card (max <= 310dp)."""
    combined = f"{pill_code}\n{geom_code}"

    # 1. Vault-first persistence + direct-insert / Undo wiring
    assert "DictationVault.addEntry" in pill_code, (
        "FloatingPillService must persist dictations via `DictationVault.addEntry` before insert/fallback (F11)"
    )
    assert "insertTextIntoActiveField" in pill_code, (
        "FloatingPillService must attempt direct insertion via `SawtAccessibilityService.insertTextIntoActiveField` (F11)"
    )
    assert "undoLastInsertion" in pill_code and "undoLastInsertion" in a11y_code, (
        "Post-insert toast must wire 1-tap Undo to `SawtAccessibilityService.undoLastInsertion` (F11)"
    )

    # 2. Compact post-insert toast copy ("تم الإدراج" + "تراجع"/Undo), geometry (~168x38dp) & ~3.2s timeout
    assert "تم الإدراج" in pill_code, (
        "FloatingPillService missing compact post-insert Arabic toast label `تم الإدراج` (F11)"
    )
    assert "تراجع" in pill_code or "Undo" in pill_code, (
        "FloatingPillService missing post-insert Undo action label (`تراجع` / `Undo`, F11)"
    )

    toast_pair_ok = any(
        140.0 <= float(w) <= 200.0 and 30.0 <= float(h) <= 46.0
        for w, h in re.findall(
            r"dpF?\s*\(\s*(\d+(?:\.\d+)?)f?\s*\)\s*,\s*dpF?\s*\(\s*(\d+(?:\.\d+)?)f?\s*\)",
            combined,
        )
    )
    toast_named_w = [
        float(v)
        for v in re.findall(r"\b[A-Z0-9_]*TOAST[A-Z0-9_]*WIDTH[A-Z0-9_]*DP\s*=\s*(\d+(?:\.\d+)?)f?\b", combined)
    ]
    toast_named_h = [
        float(v)
        for v in re.findall(r"\b[A-Z0-9_]*TOAST[A-Z0-9_]*HEIGHT[A-Z0-9_]*DP\s*=\s*(\d+(?:\.\d+)?)f?\b", combined)
    ]
    assert toast_pair_ok or (
        any(140.0 <= w <= 200.0 for w in toast_named_w) and any(30.0 <= h <= 46.0 for h in toast_named_h)
    ), "Missing compact post-insert toast dimensions (~168x38dp, expected 140..200 x 30..46dp, F11)"

    toast_ms_vals = [
        int(v.replace("_", ""))
        for v in re.findall(
            r"\b[A-Z0-9_]*(?:TOAST|INSERT)[A-Z0-9_]*(?:MS|TIMEOUT|DELAY|DISMISS)[A-Z0-9_]*\s*=\s*(\d[\d_]*)L?\b",
            pill_code,
        )
    ]
    assert any(2500 <= ms <= 4000 for ms in toast_ms_vals) or bool(re.search(r"\b3_?200L?\b", pill_code)), (
        "Missing ~3.2s (2500..4000ms) post-insert toast auto-dismiss timer (F11)"
    )

    # 3. Compact Copy/Share fallback card: Clipboard + Intent.ACTION_SEND + max width <= 310dp
    assert ("copyToClipboard" in pill_code or "ClipboardManager" in pill_code) and "ClipboardManager" in a11y_code, (
        "Missing clipboard fallback (`copyToClipboard` / `ClipboardManager`) when no editable field is focused (F11)"
    )
    assert "ACTION_SEND" in pill_code and "EXTRA_TEXT" in pill_code, (
        "Missing Share fallback (`Intent.ACTION_SEND` + `Intent.EXTRA_TEXT`) on Copy/Share card (F11)"
    )

    card_caps = [
        float(v)
        for v in re.findall(r"(?:coerceAtMost|minOf)\s*\([^)\n]*?\bdpF?\s*\(\s*(\d+(?:\.\d+)?)f?\s*\)", pill_code)
    ]
    card_caps.extend(
        float(v)
        for v in re.findall(r"\b[A-Z0-9_]*(?:COPY|FALLBACK)[A-Z0-9_]*WIDTH[A-Z0-9_]*DP\s*=\s*(\d+(?:\.\d+)?)f?\b", combined)
    )
    card_lp = [
        float(v)
        for v in re.findall(r"LayoutParams\s*\(\s*dpF?\s*\(\s*(\d+(?:\.\d+)?)f?\s*\)", pill_code)
        if float(v) >= 220.0
    ]
    all_card_widths = card_caps + card_lp
    assert any(240.0 <= w <= 310.0 for w in all_card_widths), (
        f"Missing compact Copy/Share card width cap in 240..310dp (F11); found widths={all_card_widths}"
    )
    oversized = [w for w in all_card_widths if w > 310.0]
    assert not oversized, f"Copy/Share fallback card exceeds 310dp max width (F11): {oversized}"


def run_gradle(
    tasks: Sequence[str],
    extra_args: Sequence[str] | None = None,
    timeout: int = 300,
) -> CommandResult:
    """Execute Gradle sequentially inside `android/` with `--no-daemon --max-workers=2`."""
    gradle_bin = find_gradle()
    cmd = [str(gradle_bin), *tasks, "--no-daemon", "--max-workers=2"]
    if extra_args:
        cmd.extend(extra_args)
    env = os.environ.copy()
    env.setdefault("ANDROID_SDK_ROOT", "/opt/android-sdk")
    env.setdefault("ANDROID_HOME", "/opt/android-sdk")
    proc = subprocess.run(
        cmd,
        cwd=str(ANDROID_DIR),
        env=env,
        capture_output=True,
        text=True,
        timeout=timeout,
        check=False,
    )
    return CommandResult(cmd=cmd, returncode=proc.returncode, stdout=proc.stdout, stderr=proc.stderr)


def _safe_int(val: str | None) -> int:
    try:
        return int(val or 0)
    except ValueError:
        return 0


def parse_junit_xml_dir(xml_dir: Path = ANDROID_JUNIT_XML_DIR) -> JUnitSummary:
    """Parse all Gradle `TEST-*.xml` JUnit reports in `xml_dir`, folding suite-level errors/failures/skips."""
    summary = JUnitSummary()
    if not xml_dir.is_dir():
        return summary
    for xml_path in sorted(xml_dir.glob("TEST-*.xml")):
        summary.xml_files.append(xml_path)
        tree = ET.parse(xml_path)
        root = tree.getroot()
        suites = [root] if root.tag == "testsuite" else list(root.findall("testsuite"))
        for suite in suites:
            tc_failures = 0
            tc_errors = 0
            tc_skipped = 0
            for tc in suite.findall("testcase"):
                cls = tc.attrib.get("classname", "")
                name = tc.attrib.get("name", "")
                summary.testcases.append((cls, name))
                summary.total += 1
                failure = tc.find("failure")
                error = tc.find("error")
                skipped = tc.find("skipped")
                if failure is not None:
                    tc_failures += 1
                    summary.failures += 1
                    msg = (failure.attrib.get("message") or failure.text or "").strip()[:200]
                    summary.failed_details.append(f"FAIL {cls}#{name}: {msg}")
                if error is not None:
                    tc_errors += 1
                    summary.errors += 1
                    msg = (error.attrib.get("message") or error.text or "").strip()[:200]
                    summary.failed_details.append(f"ERROR {cls}#{name}: {msg}")
                if skipped is not None:
                    tc_skipped += 1
                    summary.skipped += 1
                    msg = (skipped.attrib.get("message") or skipped.text or "").strip()[:200]
                    summary.failed_details.append(f"SKIP {cls}#{name}: {msg}")
            suite_name = suite.attrib.get("name") or xml_path.name
            extra_errors = max(0, _safe_int(suite.attrib.get("errors")) - tc_errors)
            extra_failures = max(0, _safe_int(suite.attrib.get("failures")) - tc_failures)
            extra_skipped = max(0, _safe_int(suite.attrib.get("skipped")) - tc_skipped)
            if extra_errors:
                summary.errors += extra_errors
                summary.failed_details.append(
                    f"SUITE_ERROR {suite_name}: {extra_errors} suite-level error(s) with no <testcase>"
                )
            if extra_failures:
                summary.failures += extra_failures
                summary.failed_details.append(
                    f"SUITE_FAIL {suite_name}: {extra_failures} suite-level failure(s) with no <testcase>"
                )
            if extra_skipped:
                summary.skipped += extra_skipped
                summary.failed_details.append(f"SUITE_SKIP {suite_name}: {extra_skipped} suite-level skip(s)")
    return summary


def run_jvm_kotlin_probe(
    java_source: str,
    class_name: str,
    kotlin_classes_dir: Path = ANDROID_DEBUG_CLASSES_DIR,
    timeout: int = 60,
) -> CommandResult:
    """Compile and execute a standalone Java reflection probe inside a temporary directory.

    Zero files are ever created inside the repository working tree.
    """
    assert kotlin_classes_dir.is_dir(), (
        f"Compiled debug Kotlin classes directory missing: {kotlin_classes_dir}. "
        f"Run `gradle compileDebugKotlin` first."
    )
    javac = shutil.which("javac") or "/usr/bin/javac"
    java = shutil.which("java") or "/usr/bin/java"
    runtime_jars = find_kotlin_runtime_jars()
    cp_entries = [str(kotlin_classes_dir), *(str(j) for j in runtime_jars)]

    with tempfile.TemporaryDirectory(prefix="sawt_jvm_probe_") as tmpdir:
        tmp = Path(tmpdir)
        src_file = tmp / f"{class_name}.java"
        src_file.write_text(java_source, encoding="utf-8")

        compile_cp = os.pathsep.join(cp_entries)
        c_proc = subprocess.run(
            [javac, "-cp", compile_cp, "-d", str(tmp), str(src_file)],
            capture_output=True,
            text=True,
            timeout=timeout,
            check=False,
        )
        if c_proc.returncode != 0:
            return CommandResult(
                cmd=[javac, str(src_file)],
                returncode=c_proc.returncode,
                stdout=c_proc.stdout,
                stderr=f"Probe javac compilation failed:\n{c_proc.stderr}",
            )

        run_cp = os.pathsep.join([str(tmp), *cp_entries])
        r_proc = subprocess.run(
            [java, "-cp", run_cp, class_name],
            capture_output=True,
            text=True,
            timeout=timeout,
            check=False,
        )
        return CommandResult(
            cmd=[java, class_name],
            returncode=r_proc.returncode,
            stdout=r_proc.stdout,
            stderr=r_proc.stderr,
        )


def resolve_apk_resource_path(
    aapt2_bin: Path,
    apk_path: Path,
    res_name: str,
    config_hint: str | None = None,
) -> str:
    """Dynamically resolve an AGP-shortened resource path (e.g. `res/Qr.xml`) via `aapt2 dump resources`."""
    proc = subprocess.run(
        [str(aapt2_bin), "dump", "resources", str(apk_path)],
        capture_output=True,
        text=True,
        timeout=60,
        check=False,
    )
    assert proc.returncode == 0, (
        f"aapt2 dump resources failed (rc={proc.returncode}): {proc.stderr[:400]}"
    )

    in_target = False
    candidates: list[tuple[str, str]] = []
    res_header_re = re.compile(r"^\s*resource\s+0x[0-9a-fA-F]+\s+(?:[^:\s]+:)?(\S+)")
    file_entry_re = re.compile(r"\(([^)]*)\)\s+\(file\)\s+(\S+)")

    for line in proc.stdout.splitlines():
        m_hdr = res_header_re.match(line)
        if m_hdr:
            if in_target and candidates:
                break
            in_target = m_hdr.group(1) == res_name
            continue
        if in_target:
            if line and not line[0].isspace():
                break
            m_file = file_entry_re.search(line)
            if m_file:
                candidates.append((m_file.group(1), m_file.group(2)))

    assert candidates, (
        f"Resource `{res_name}` not found in `aapt2 dump resources` output for {apk_path.name}"
    )

    if config_hint:
        for cfg, path in candidates:
            if config_hint in cfg:
                return path
        raise AssertionError(
            f"Resource `{res_name}` had no config matching `{config_hint}`; found: {candidates}"
        )

    for cfg, path in candidates:
        if cfg == "":
            return path
    return candidates[0][1]


def is_apk_stale(apk_path: Path = ANDROID_RELEASE_APK, android_app_dir: Path = ANDROID_APP_DIR) -> bool:
    """Return True if `apk_path` is missing or older than Android sources, ProGuard rules, or Gradle build files."""
    if not apk_path.is_file():
        return True
    apk_mtime = apk_path.stat().st_mtime
    android_dir = android_app_dir.parent
    watched_files = (
        android_app_dir / "build.gradle.kts",
        android_app_dir / "proguard-rules.pro",
        android_dir / "build.gradle.kts",
        android_dir / "gradle.properties",
        android_dir / "settings.gradle.kts",
    )
    for wf in watched_files:
        if wf.is_file() and wf.stat().st_mtime > apk_mtime:
            return True
    src_dir = android_app_dir / "src"
    if src_dir.is_dir():
        for file_path in src_dir.rglob("*"):
            if file_path.is_file() and file_path.stat().st_mtime > apk_mtime:
                return True
    return False
