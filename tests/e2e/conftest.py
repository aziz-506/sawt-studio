"""Session & function-scoped pytest fixtures for Sawt Flow / Sawt Studio E2E suite."""

from __future__ import annotations

import sys
from pathlib import Path
from typing import Any, Callable, Generator

# Ensure Strategy A site-packages alignment even if invoked directly via pytest.
_E2E_DIR = Path(__file__).resolve().parent
if str(_E2E_DIR) not in sys.path:
    sys.path.insert(0, str(_E2E_DIR))

from helpers.env_bootstrap import REPO_ROOT, ensure_environment, get_screenshots_dir  # noqa: E402

ensure_environment()

import pytest  # noqa: E402

from helpers.android_tools import (  # noqa: E402
    ANDROID_APP_DIR,
    ANDROID_RELEASE_APK,
    TRANSCRIBE_BUILD_DIR,
    TRANSCRIBE_INCLUDE_DIR,
    CommandResult,
    is_apk_stale,
    run_gradle,
)
from helpers.playwright_utils import (  # noqa: E402
    CHROMIUM_WEBGL2_ARGS,
    PageErrorRecorder,
    install_font_routes,
)
from helpers.rust_tools import CargoTestResult, run_cargo_test  # noqa: E402
from helpers.web_servers import StaticSiteServer, UvicornAppServer  # noqa: E402


@pytest.fixture(scope="session")
def repo_root() -> Path:
    return REPO_ROOT


@pytest.fixture(scope="session")
def screenshots_dir() -> Path:
    return get_screenshots_dir()


@pytest.fixture(scope="session")
def playwright_browser() -> Generator[Any, None, None]:
    """Session-scoped headless Chromium launched with SwiftShader WebGL2 flags."""
    from playwright.sync_api import sync_playwright

    with sync_playwright() as p:
        browser = p.chromium.launch(headless=True, args=CHROMIUM_WEBGL2_ARGS)
        try:
            yield browser
        finally:
            browser.close()


@pytest.fixture
def make_page(playwright_browser: Any) -> Generator[Callable[..., tuple[Any, Any, PageErrorRecorder]], None, None]:
    """Factory yielding fresh isolated `(context, page, recorder)` tuples with guaranteed cleanup."""
    created_contexts: list[Any] = []

    def _create(
        viewport: dict[str, int] | None = None,
        reduced_motion: str | None = None,
        color_scheme: str | None = None,
        stub_fonts: bool = True,
    ) -> tuple[Any, Any, PageErrorRecorder]:
        kwargs: dict[str, Any] = {"viewport": viewport or {"width": 1280, "height": 800}}
        if reduced_motion is not None:
            kwargs["reduced_motion"] = reduced_motion
        if color_scheme is not None:
            kwargs["color_scheme"] = color_scheme
        ctx = playwright_browser.new_context(**kwargs)
        created_contexts.append(ctx)
        if stub_fonts:
            install_font_routes(ctx)
        page = ctx.new_page()
        recorder = PageErrorRecorder().attach(page)
        return ctx, page, recorder

    test_failed = False
    try:
        yield _create
    except BaseException:
        test_failed = True
        raise
    finally:
        first_err: Exception | None = None
        for ctx in reversed(created_contexts):
            try:
                ctx.close()
            except Exception as exc:  # noqa: BLE001
                if first_err is None:
                    first_err = exc
        if first_err is not None and not test_failed:
            raise first_err


@pytest.fixture(scope="session")
def web_server_url() -> Generator[str, None, None]:
    """Ephemeral static HTTP server for built `web/` (fails cleanly if `web/index.html` is absent)."""
    web_dir = REPO_ROOT / "web"
    assert (web_dir / "index.html").is_file(), (
        f"Web build output missing: {web_dir / 'index.html'}. Run `cd frontend && npm run build` (F17)."
    )
    server = StaticSiteServer(web_dir).start()
    try:
        yield server.url
    finally:
        server.stop()


@pytest.fixture(scope="session")
def desktop_server_url() -> Generator[str, None, None]:
    """Ephemeral static HTTP server for built `desktop/dist/` (NEVER skips when missing!)."""
    dist_dir = REPO_ROOT / "desktop" / "dist"
    assert (dist_dir / "index.html").is_file() and (dist_dir / "overlay.html").is_file(), (
        f"Desktop build output missing under {dist_dir} "
        f"(index.html={(dist_dir / 'index.html').is_file()}, "
        f"overlay.html={(dist_dir / 'overlay.html').is_file()}). "
        f"Run `cd desktop && npm run build` (F15/F16, Contract C)."
    )
    server = StaticSiteServer(dist_dir).start()
    try:
        yield server.url
    finally:
        server.stop()


@pytest.fixture(scope="session")
def fastapi_server() -> Generator[UvicornAppServer, None, None]:
    """Lazy ephemeral `uvicorn` server hosting `sawt.server:app` (zero model loads)."""
    srv = UvicornAppServer().start()
    try:
        yield srv
    finally:
        srv.stop()


@pytest.fixture(scope="session")
def cargo_test_result() -> CargoTestResult:
    """Session-cached read-only `cargo test` execution for `desktop/src-tauri`."""
    return run_cargo_test()


@pytest.fixture(scope="session")
def android_compile_result() -> CommandResult:
    """Session-cached `gradle compileDebugKotlin` execution (sequential, `--no-daemon --max-workers=2`)."""
    return run_gradle(["compileDebugKotlin"], timeout=300)


@pytest.fixture(scope="session")
def android_unit_test_result() -> CommandResult:
    """Session-cached `gradle compileDebugKotlin testDebugUnitTest` execution."""
    return run_gradle(["compileDebugKotlin", "testDebugUnitTest"], timeout=300)


@pytest.fixture(scope="session")
def android_release_apk() -> Path:
    """Return an up-to-date signed release APK, rebuilding via canonical `gradle assembleRelease` if missing or stale."""
    if is_apk_stale(ANDROID_RELEASE_APK, ANDROID_APP_DIR):
        assert (TRANSCRIBE_BUILD_DIR / "src" / "libtranscribe.a").is_file(), (
            f"Prebuilt ARM64 libtranscribe.a missing at {TRANSCRIBE_BUILD_DIR / 'src' / 'libtranscribe.a'} (F19)"
        )
        assert (TRANSCRIBE_INCLUDE_DIR / "transcribe.h").is_file(), (
            f"Native transcribe.h missing at {TRANSCRIBE_INCLUDE_DIR / 'transcribe.h'} (F19)"
        )
        res = run_gradle(
            ["assembleRelease"],
            extra_args=[
                f"-PtranscribeBuildDir={TRANSCRIBE_BUILD_DIR}",
                f"-PtranscribeIncludeDir={TRANSCRIBE_INCLUDE_DIR}",
            ],
            timeout=600,
        )
        assert res.returncode == 0, (
            f"gradle assembleRelease failed (rc={res.returncode}, F19):\n{res.tail(50)}"
        )
    assert ANDROID_RELEASE_APK.is_file(), (
        f"Expected release APK not produced at {ANDROID_RELEASE_APK} (F19)"
    )
    return ANDROID_RELEASE_APK
