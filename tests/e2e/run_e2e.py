#!/usr/bin/env python3
"""Single CLI entrypoint for the Sawt Flow / Sawt Studio 4-tier E2E test suite.

Usage:
    python3 /home/antigravity/saudi-transcribe/tests/e2e/run_e2e.py --tier <1|2|3|4|all>
    python3 /home/antigravity/saudi-transcribe/tests/e2e/run_e2e.py --tier 1 --list
    python3 /home/antigravity/saudi-transcribe/tests/e2e/run_e2e.py --tier 4 --screenshots-dir /tmp/sawt-shots -v
"""

from __future__ import annotations

import argparse
import os
import sys
from pathlib import Path

# Bootstrap Strategy A BEFORE importing pytest or any third-party dependency.
_E2E_DIR = Path(__file__).resolve().parent
_REPO_ROOT = _E2E_DIR.parents[1]
if str(_E2E_DIR) not in sys.path:
    sys.path.insert(0, str(_E2E_DIR))

from helpers.env_bootstrap import (  # noqa: E402
    DEFAULT_SCREENSHOTS_DIR,
    ensure_environment,
    reexec_into_venv_if_needed,
)

reexec_into_venv_if_needed()
ensure_environment()


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        prog="run_e2e.py",
        description="Run the Sawt Flow / Sawt Studio opaque-box 4-tier E2E test suite.",
    )
    parser.add_argument(
        "--tier",
        choices=("1", "2", "3", "4", "all"),
        default="all",
        help="Test tier to collect or run (default: all).",
    )
    parser.add_argument(
        "--list",
        action="store_true",
        dest="list_only",
        help="Collect matching tests via pytest --collect-only -q without executing them.",
    )
    parser.add_argument(
        "--screenshots-dir",
        default=os.environ.get("SAWT_E2E_SCREENSHOTS_DIR", DEFAULT_SCREENSHOTS_DIR),
        help=f"Output directory for Tier 4 PNG screenshots (default: {DEFAULT_SCREENSHOTS_DIR}).",
    )
    parser.add_argument(
        "-k",
        dest="k_expr",
        default=None,
        help="Pytest -k keyword filter expression.",
    )
    parser.add_argument(
        "-v",
        "--verbose",
        action="store_true",
        help="Pass -v verbose output to pytest.",
    )
    return parser


_PYTEST_VALUE_FLAGS: frozenset[str] = frozenset(
    {
        "-m",
        "-k",
        "-o",
        "-c",
        "-p",
        "-W",
        "-r",
        "--maxfail",
        "--tb",
        "--durations",
        "--durations-min",
        "--junitxml",
        "--junit-xml",
        "--junit-prefix",
        "--rootdir",
        "--confcutdir",
        "--basetemp",
        "--capture",
        "--color",
        "--code-highlight",
        "--show-capture",
        "--assert",
        "--import-mode",
        "--log-level",
        "--log-format",
        "--log-date-format",
        "--log-cli-level",
        "--log-file",
        "--override-ini",
        "--deselect",
        "--ignore",
        "--ignore-glob",
        "--lfnf",
        "--nf",
    }
)


def _has_positional_test_target(tokens: list[str]) -> bool:
    """Return True if forwarded pytest args explicitly specify a positional file/dir/nodeid target."""
    idx = 0
    n = len(tokens)
    while idx < n:
        tok = tokens[idx]
        if tok == "--":
            return idx + 1 < n
        if tok.startswith("-"):
            if "=" not in tok and tok in _PYTEST_VALUE_FLAGS:
                idx += 2
            else:
                idx += 1
            continue
        base = tok.split("::", 1)[0]
        if "::" in tok or base.endswith(".py") or Path(base).exists() or (_REPO_ROOT / base).exists():
            return True
        idx += 1
    return False


def main(argv: list[str] | None = None) -> int:
    parser = build_parser()
    args, unknown_pytest_args = parser.parse_known_args(argv)

    os.environ["SAWT_E2E_SCREENSHOTS_DIR"] = str(Path(args.screenshots_dir))

    import pytest  # Lazy import after Strategy A sys.path alignment

    forwarded = list(unknown_pytest_args)
    pytest_args: list[str] = [
        "-c",
        str(_E2E_DIR / "pytest.ini"),
    ]
    if not _has_positional_test_target(forwarded):
        pytest_args.append(str(_E2E_DIR))

    # Merge --tier marker filter cleanly if caller also passed -m / -m= / -m<expr> in extra args.
    if args.tier != "all":
        tier_marker = f"tier{args.tier}"
        merged_m = False
        idx = 0
        while idx < len(forwarded):
            tok = forwarded[idx]
            if tok == "--":
                break
            if tok == "-m" and idx + 1 < len(forwarded):
                forwarded[idx + 1] = f"({tier_marker}) and ({forwarded[idx + 1]})"
                merged_m = True
                break
            if tok.startswith("-m") and len(tok) > 2:
                raw_expr = tok[2:].lstrip("=")
                if raw_expr:
                    forwarded[idx : idx + 1] = ["-m", f"({tier_marker}) and ({raw_expr})"]
                    merged_m = True
                break
            idx += 1
        if not merged_m:
            pytest_args.extend(["-m", tier_marker])

    if args.k_expr:
        pytest_args.extend(["-k", args.k_expr])

    if args.list_only:
        pytest_args.extend(["--collect-only", "-q"])
    elif args.verbose:
        pytest_args.append("-v")

    pytest_args.extend(forwarded)
    return int(pytest.main(pytest_args))


if __name__ == "__main__":
    raise SystemExit(main())
