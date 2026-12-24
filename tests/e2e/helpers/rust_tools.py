"""Read-only Cargo test execution, output parsing, and Rust comment-stripping helpers."""

from __future__ import annotations

import re
import shutil
import subprocess
from dataclasses import dataclass, field
from pathlib import Path

from helpers.env_bootstrap import REPO_ROOT

DESKTOP_DIR = REPO_ROOT / "desktop"
DESKTOP_TAURI_DIR = DESKTOP_DIR / "src-tauri"
DESKTOP_CARGO_TOML = DESKTOP_TAURI_DIR / "Cargo.toml"


@dataclass
class CargoTestResult:
    cmd: list[str]
    returncode: int
    stdout: str
    stderr: str
    passed_tests: list[str] = field(default_factory=list)
    failed_tests: list[str] = field(default_factory=list)
    total_failed_count: int = 0

    @property
    def combined(self) -> str:
        return f"{self.stdout}\n{self.stderr}"

    def tail(self, lines: int = 50) -> str:
        return "\n".join(self.combined.splitlines()[-lines:])

    def matching_passed(self, pattern: str) -> list[str]:
        rx = re.compile(pattern, re.IGNORECASE)
        return [t for t in self.passed_tests if rx.search(t)]


def run_cargo_test(
    manifest_path: Path = DESKTOP_CARGO_TOML,
    timeout: int = 300,
) -> CargoTestResult:
    """Run read-only `cargo test --manifest-path ... -- --test-threads=1` and parse results."""
    cargo_bin = shutil.which("cargo") or "/opt/cargo/bin/cargo"
    assert Path(cargo_bin).is_file(), f"cargo binary not found at {cargo_bin} or on PATH"
    assert manifest_path.is_file(), f"Cargo.toml not found: {manifest_path}"

    cmd = [cargo_bin, "test", "--manifest-path", str(manifest_path), "--", "--test-threads=1"]
    proc = subprocess.run(
        cmd,
        cwd=str(manifest_path.parent),
        capture_output=True,
        text=True,
        timeout=timeout,
        check=False,
    )

    combined = f"{proc.stdout}\n{proc.stderr}"
    passed = re.findall(
        r"^test\s+([A-Za-z0-9_:]+)(?:\s+-\s+should panic)?\s+\.\.\.\s+ok$",
        combined,
        flags=re.MULTILINE,
    )
    failed = re.findall(
        r"^test\s+([A-Za-z0-9_:]+)(?:\s+-\s+should panic)?\s+\.\.\.\s+FAILED$",
        combined,
        flags=re.MULTILINE,
    )
    summary_failed = sum(
        int(m) for m in re.findall(r"test result:.*?(\d+)\s+failed;", combined)
    )

    return CargoTestResult(
        cmd=cmd,
        returncode=proc.returncode,
        stdout=proc.stdout,
        stderr=proc.stderr,
        passed_tests=passed,
        failed_tests=failed,
        total_failed_count=max(summary_failed, len(failed)),
    )


_RUST_BYTE_CHAR_RE = re.compile(r"b'(?:\\(?:x[0-9a-fA-F]{2}|.)|[^'\\\n\r])'")
_RUST_CHAR_RE = re.compile(r"'(?:\\(?:x[0-9a-fA-F]{2}|u\{[0-9a-fA-F_]+\}|.)|[^'\\\n\r])'")
_RUST_CFG_TEST_RE = re.compile(r"#\s*\[\s*cfg\s*\(\s*test\s*\)\s*\]")


def _match_rust_literal_end(src: str, i: int) -> int:
    """If a Rust char/byte-char/string/raw-string literal starts at `i`, return its end offset, else `-1`."""
    n = len(src)
    ch = src[i]
    nxt = src[i + 1] if i + 1 < n else ""
    prev_is_ident = i > 0 and (src[i - 1].isalnum() or src[i - 1] == "_")

    # Byte-char literal: b'"', b'\'', b'\x22'
    if ch == "b" and nxt == "'" and not prev_is_ident:
        m_bc = _RUST_BYTE_CHAR_RE.match(src, i)
        if m_bc:
            return m_bc.end()

    # Char literal: '"', '\'', '\u{064B}' (leaves lifetimes like 'a / 'static untouched)
    if ch == "'":
        m_ch = _RUST_CHAR_RE.match(src, i)
        if m_ch:
            return m_ch.end()

    # Raw string literal: r"...", r#"..."#, br#"..."#, cr#"..."#
    if not prev_is_ident and (ch == "r" or (ch in ("b", "c") and nxt == "r")) and i + 1 < n:
        j = i + (2 if ch in ("b", "c") else 1)
        hashes = 0
        while j < n and src[j] == "#":
            hashes += 1
            j += 1
        if j < n and src[j] == '"':
            closing = '"' + ("#" * hashes)
            end_idx = src.find(closing, j + 1)
            return n if end_idx == -1 else end_idx + len(closing)

    # Byte/C/standard double-quoted string literal: "...", b"...", c"..."
    str_start = -1
    if ch == '"':
        str_start = i
    elif ch in ("b", "c") and nxt == '"' and not prev_is_ident:
        str_start = i + 1
    if str_start != -1:
        k = str_start + 1
        while k < n:
            c = src[k]
            if c == "\\" and k + 1 < n:
                k += 2
                continue
            k += 1
            if c == '"':
                break
        return k

    return -1


def strip_rust_comments(src: str) -> str:
    """Strip `//` and nested `/* ... */` comments from Rust while preserving char/byte/normal/raw strings and line numbers."""
    out: list[str] = []
    n = len(src)
    i = 0
    while i < n:
        ch = src[i]
        nxt = src[i + 1] if i + 1 < n else ""

        lit_end = _match_rust_literal_end(src, i)
        if lit_end != -1:
            out.append(src[i:lit_end])
            i = lit_end
            continue

        # Line comment //
        if ch == "/" and nxt == "/":
            i += 2
            while i < n and src[i] != "\n":
                i += 1
            continue

        # Nested block comment /* ... */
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


def find_rust_brace_end(src: str, open_idx: int) -> int:
    """Return index of matching `}` for `{` at `open_idx` in comment-stripped Rust code, skipping literals."""
    if open_idx < 0 or open_idx >= len(src) or src[open_idx] != "{":
        return -1
    n = len(src)
    depth = 1
    i = open_idx + 1
    while i < n and depth > 0:
        lit_end = _match_rust_literal_end(src, i)
        if lit_end != -1:
            i = lit_end
            continue
        ch = src[i]
        if ch == "{":
            depth += 1
        elif ch == "}":
            depth -= 1
            if depth == 0:
                return i
        i += 1
    return -1


def strip_rust_cfg_test(code: str) -> str:
    """Remove all `#[cfg(test)]` items/modules from comment-stripped Rust code (literal & brace aware)."""
    out: list[str] = []
    n = len(code)
    i = 0
    while i < n:
        lit_end = _match_rust_literal_end(code, i)
        if lit_end != -1:
            out.append(code[i:lit_end])
            i = lit_end
            continue

        if code[i] == "#":
            m_cfg = _RUST_CFG_TEST_RE.match(code, i)
            if m_cfg:
                j = m_cfg.end()
                paren_depth = 0
                bracket_depth = 0
                item_end = n
                while j < n:
                    l_end = _match_rust_literal_end(code, j)
                    if l_end != -1:
                        j = l_end
                        continue
                    c = code[j]
                    if c == "(":
                        paren_depth += 1
                    elif c == ")" and paren_depth > 0:
                        paren_depth -= 1
                    elif c == "[":
                        bracket_depth += 1
                    elif c == "]" and bracket_depth > 0:
                        bracket_depth -= 1
                    elif paren_depth == 0 and bracket_depth == 0:
                        if c == "{":
                            end_b = find_rust_brace_end(code, j)
                            item_end = (end_b + 1) if end_b != -1 else n
                            break
                        if c == ";":
                            item_end = j + 1
                            break
                    j += 1
                # Preserve newline count so error line context stays aligned
                out.append("\n" * code[i:item_end].count("\n"))
                i = item_end
                continue

        out.append(code[i])
        i += 1
    return "".join(out)
