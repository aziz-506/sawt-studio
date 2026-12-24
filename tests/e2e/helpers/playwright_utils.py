"""Playwright Chromium WebGL2 & immutable `bilalgursen/liquid-glass` opaque-box helpers."""

from __future__ import annotations

import io
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

PNG_MAGIC = b"\x89PNG\r\n\x1a\n"

CHROMIUM_WEBGL2_ARGS: list[str] = [
    "--use-gl=angle",
    "--use-angle=swiftshader",
    "--enable-webgl",
    "--ignore-gpu-blocklist",
    "--no-sandbox",
]


@dataclass
class PageErrorRecorder:
    """Captures console errors, uncaught pageerrors, and local 127.0.0.1 HTTP failures."""

    console_errors: list[str] = field(default_factory=list)
    page_errors: list[str] = field(default_factory=list)
    local_http_errors: list[tuple[int, str]] = field(default_factory=list)
    local_request_failures: list[tuple[str, str]] = field(default_factory=list)

    def attach(self, page: Any) -> "PageErrorRecorder":
        def _on_console(msg: Any) -> None:
            if msg.type == "error":
                text = msg.text or ""
                # Never treat blocked third-party Google Font noise as an app error.
                if "fonts.googleapis.com" in text or "fonts.gstatic.com" in text:
                    return
                self.console_errors.append(text)

        def _on_pageerror(err: Any) -> None:
            self.page_errors.append(str(err))

        def _on_response(resp: Any) -> None:
            url = resp.url or ""
            if url.startswith("http://127.0.0.1") and resp.status >= 400:
                self.local_http_errors.append((int(resp.status), url))

        def _on_requestfailed(req: Any) -> None:
            url = req.url or ""
            if url.startswith("http://127.0.0.1"):
                failure = req.failure
                reason = str(failure) if failure else "requestfailed"
                # Ignore benign aborted media range requests caused by navigation/seeking.
                if "ERR_ABORTED" in reason and url.endswith((".mp4", ".wav")):
                    return
                self.local_request_failures.append((url, reason))

        page.on("console", _on_console)
        page.on("pageerror", _on_pageerror)
        page.on("response", _on_response)
        page.on("requestfailed", _on_requestfailed)
        return self

    def assert_clean(self, context_label: str = "page") -> None:
        problems: list[str] = []
        if self.console_errors:
            problems.append(f"console.error ({len(self.console_errors)}): {self.console_errors[:5]}")
        if self.page_errors:
            problems.append(f"pageerror ({len(self.page_errors)}): {self.page_errors[:5]}")
        if self.local_http_errors:
            problems.append(
                f"local HTTP >= 400 ({len(self.local_http_errors)}): {self.local_http_errors[:10]}"
            )
        if self.local_request_failures:
            problems.append(
                f"local requestfailed ({len(self.local_request_failures)}): "
                f"{self.local_request_failures[:10]}"
            )
        assert not problems, (
            f"[{context_label}] Runtime/network errors detected (Contract C.1): "
            + " | ".join(problems)
        )


def install_font_routes(context_or_page: Any) -> None:
    """Stub third-party Google Fonts to empty 200 CSS while keeping 127.0.0.1 100% live."""

    def _fulfill_empty_css(route: Any) -> None:
        route.fulfill(status=200, content_type="text/css", body="")

    context_or_page.route("https://fonts.googleapis.com/**", _fulfill_empty_css)
    context_or_page.route("https://fonts.gstatic.com/**", _fulfill_empty_css)


def assert_webgl2_context(page: Any) -> dict[str, Any]:
    """Verify the browser page can create a working WebGL2 context and immediately release it."""
    info = page.evaluate(
        """() => {
            const c = document.createElement('canvas');
            const gl = c.getContext('webgl2');
            if (!gl) return { ok: false };
            try {
                const dbg = gl.getExtension('WEBGL_debug_renderer_info');
                return {
                    ok: true,
                    version: gl.getParameter(gl.VERSION),
                    renderer: gl.getParameter(gl.RENDERER),
                    unmaskedRenderer: dbg ? gl.getParameter(dbg.UNMASKED_RENDERER_WEBGL) : null,
                    maxTextureSize: gl.getParameter(gl.MAX_TEXTURE_SIZE),
                };
            } finally {
                const lose = gl.getExtension('WEBGL_lose_context');
                if (lose) lose.loseContext();
                c.width = 0;
                c.height = 0;
            }
        }"""
    )
    assert info and info.get("ok") is True, (
        f"WebGL2RenderingContext unavailable in headless Chromium (Contract C.1): {info}"
    )
    return info


def wait_and_audit_glass(
    page: Any,
    min_ready: int = 3,
    timeout_ms: int = 60_000,
    context_label: str = "page",
) -> dict[str, Any]:
    """Wait for WebGL2 `liquid-glass` readiness on in-viewport hosts & enforce zero nesting.

    Accounts for immutable `GlassLayer`'s `IntersectionObserver` deferral and
    `GlassTabs` (`[role="radiogroup"]`) in `liquid` mode rendering `<GlassLens>` `<canvas>`.
    Strictly enforces `[data-glass-host] [data-glass-host] == 0` across the ENTIRE DOM.
    """
    from playwright.sync_api import TimeoutError as PlaywrightTimeoutError

    ready_predicate = """(minReady) => {
        const allHosts = Array.from(document.querySelectorAll('[data-glass-host]'));
        const readyHosts = allHosts.filter(el => el.hasAttribute('data-glass-ready'));
        if (readyHosts.length < minReady) return false;
        const vh = window.innerHeight || document.documentElement.clientHeight;
        const vw = window.innerWidth || document.documentElement.clientWidth;
        for (const el of allHosts) {
            const st = getComputedStyle(el);
            if (st.display === 'none' || st.visibility === 'hidden' || parseFloat(st.opacity) <= 0.01) {
                continue;
            }
            const r = el.getBoundingClientRect();
            const inViewport = r.width > 1 && r.height > 1 && r.bottom > 0 && r.top < vh && r.right > 0 && r.left < vw;
            if (!inViewport) continue;
            if (el.hasAttribute('data-glass-ready')) continue;
            // Allow GlassTabs in liquid mode which mounts GlassLens <canvas> without data-glass-ready
            if (el.getAttribute('role') === 'radiogroup') {
                const canvas = el.querySelector('canvas');
                if (canvas && getComputedStyle(canvas).visibility !== 'hidden') {
                    continue;
                }
            }
            return false;
        }
        return true;
    }"""

    try:
        page.wait_for_function(ready_predicate, arg=min_ready, polling=250, timeout=timeout_ms)
    except PlaywrightTimeoutError as exc:
        diag = page.evaluate(
            """() => {
                const vh = window.innerHeight || document.documentElement.clientHeight;
                const vw = window.innerWidth || document.documentElement.clientWidth;
                const hosts = Array.from(document.querySelectorAll('[data-glass-host]'));
                const unreadyVisible = [];
                for (const el of hosts) {
                    const st = getComputedStyle(el);
                    const r = el.getBoundingClientRect();
                    const vis = st.display !== 'none' && st.visibility !== 'hidden' && parseFloat(st.opacity) > 0.01
                        && r.width > 1 && r.height > 1 && r.bottom > 0 && r.top < vh && r.right > 0 && r.left < vw;
                    if (vis && !el.hasAttribute('data-glass-ready')) {
                        const c = el.querySelector('canvas');
                        const hasVisibleCanvas = Boolean(c && getComputedStyle(c).visibility !== 'hidden');
                        if (el.getAttribute('role') === 'radiogroup' && hasVisibleCanvas) {
                            continue;
                        }
                        unreadyVisible.push({
                            tag: el.tagName,
                            role: el.getAttribute('role'),
                            testid: el.getAttribute('data-testid'),
                            text: (el.innerText || '').trim().slice(0, 40),
                            hasVisibleCanvas,
                        });
                    }
                }
                return {
                    totalHosts: hosts.length,
                    readyCount: hosts.filter(e => e.hasAttribute('data-glass-ready')).length,
                    nestedCount: document.querySelectorAll('[data-glass-host] [data-glass-host]').length,
                    unreadyVisible,
                };
            }"""
        )
        if diag["readyCount"] < min_ready or diag["unreadyVisible"]:
            raise AssertionError(
                f"[{context_label}] WebGL2 liquid-glass hosts failed readiness check "
                f"(min_ready={min_ready}, timeout_ms={timeout_ms}, Contract C.1): {diag}"
            ) from exc

    audit = page.evaluate(
        """() => {
            const hosts = Array.from(document.querySelectorAll('[data-glass-host]'));
            const nestedEls = Array.from(document.querySelectorAll('[data-glass-host] [data-glass-host]'));
            const nestedSamples = nestedEls.slice(0, 8).map(el => {
                const parentHost = el.parentElement ? el.parentElement.closest('[data-glass-host]') : null;
                return {
                    childTag: el.tagName,
                    childTestId: el.getAttribute('data-testid'),
                    childText: (el.innerText || '').trim().slice(0, 30),
                    parentTag: parentHost ? parentHost.tagName : null,
                    parentTestId: parentHost ? parentHost.getAttribute('data-testid') : null,
                };
            });
            return {
                totalHosts: hosts.length,
                readyCount: hosts.filter(e => e.hasAttribute('data-glass-ready')).length,
                nestedCount: nestedEls.length,
                nestedSamples,
            };
        }"""
    )

    assert audit["readyCount"] >= min_ready, (
        f"[{context_label}] Expected >= {min_ready} [data-glass-host][data-glass-ready] elements "
        f"(Contract C.1), got {audit}"
    )
    assert audit["nestedCount"] == 0, (
        f"[{context_label}] Glass-on-glass nesting violation! Found {audit['nestedCount']} "
        f"elements matching `[data-glass-host] [data-glass-host]` (Contract C.1 requires strictly 0): "
        f"{audit['nestedSamples']}"
    )
    return audit


def require_landmark(page_or_root: Any, testid: str, timeout_ms: int = 40_000, feature_ref: str = "Contract C.2") -> Any:
    """Locate a required `data-testid` landmark and fail with a crisp requirement error if missing."""
    loc = page_or_root.locator(f'[data-testid="{testid}"]').first
    try:
        loc.wait_for(state="attached", timeout=timeout_ms)
    except Exception as exc:  # noqa: BLE001
        raise AssertionError(
            f"Missing required {feature_ref} landmark `[data-testid=\"{testid}\"]`"
        ) from exc
    return loc


def require_visible_landmark(
    page_or_root: Any,
    testid: str,
    timeout_ms: int = 40_000,
    feature_ref: str = "Contract C.2",
) -> Any:
    """Locate a required `data-testid` landmark, scroll if attached, and assert it is visible."""
    loc = require_landmark(page_or_root, testid, timeout_ms=timeout_ms, feature_ref=feature_ref)
    loc.evaluate("el => el.scrollIntoView({ block: 'center', inline: 'nearest' })")
    try:
        loc.wait_for(state="visible", timeout=timeout_ms)
    except Exception as exc:  # noqa: BLE001
        raise AssertionError(
            f"Required {feature_ref} landmark `[data-testid=\"{testid}\"]` is attached but NOT visible"
        ) from exc
    return loc


def locate_slider_input(container: Any) -> Any:
    """Return the underlying `<input type='range'>` (or `[role='slider']`) inside a RangeSlider container."""
    range_input = container.locator('input[type="range"]').first
    if range_input.count() > 0:
        return range_input
    role_slider = container.locator('[role="slider"]').first
    if role_slider.count() > 0:
        return role_slider
    raise AssertionError(
        "RangeSlider container does not contain an `<input type='range'>` or `[role='slider']` "
        "(must mount verbatim bilalgursen/liquid-glass RangeSlider, Contract C.2)"
    )


def assert_slider_webgl_active(container: Any, label: str = "slider") -> None:
    """Verify the RangeSlider mounts a visible WebGL2 `<canvas>` track (not CSS fallback)."""
    canvas = container.locator("canvas").first
    assert canvas.count() > 0, (
        f"[{label}] Expected verbatim RangeSlider WebGL2 `<canvas>` inside slider container"
    )
    vis = canvas.evaluate("el => getComputedStyle(el).visibility")
    assert vis != "hidden", (
        f"[{label}] RangeSlider `<canvas>` has visibility:hidden (WebGL2 fallback triggered)"
    )


def read_slider_value(container: Any) -> float:
    """Read numeric value from a RangeSlider container."""
    inp = locate_slider_input(container)
    tag = inp.evaluate("el => el.tagName.toLowerCase()")
    if tag == "input":
        raw = inp.input_value()
    else:
        raw = inp.get_attribute("aria-valuenow") or inp.get_attribute("value") or ""
    assert raw != "", "Slider input exposed an empty numeric value"
    return float(raw)


def read_slider_bounds(container: Any) -> tuple[float, float, float]:
    """Return `(min, max, step)` bounds from a RangeSlider container."""
    inp = locate_slider_input(container)
    tag = inp.evaluate("el => el.tagName.toLowerCase()")
    if tag == "input":
        min_v = inp.get_attribute("min")
        max_v = inp.get_attribute("max")
        step_v = inp.get_attribute("step") or "1"
    else:
        min_v = inp.get_attribute("aria-valuemin")
        max_v = inp.get_attribute("aria-valuemax")
        step_v = inp.get_attribute("step") or "1"
    assert min_v is not None and max_v is not None, (
        f"RangeSlider missing min/max attributes: min={min_v!r}, max={max_v!r}"
    )
    return float(min_v), float(max_v), float(step_v) if step_v != "any" else 1.0


def set_slider_via_keyboard(page: Any, container: Any, keys: str | list[str]) -> float:
    """Focus the RangeSlider input and press key(s) (`Home`, `End`, `ArrowLeft`, `ArrowRight`)."""
    inp = locate_slider_input(container)
    inp.focus()
    key_list = [keys] if isinstance(keys, str) else list(keys)
    for k in key_list:
        page.keyboard.press(k)
    page.wait_for_timeout(80)
    return read_slider_value(container)


def drag_slider_track(
    page: Any,
    container: Any,
    frac_start: float,
    frac_end: float,
    steps: int = 3,
) -> float:
    """Perform a real pointer drag on `<SliderTrack>` (always left=min to right=max even in RTL)."""
    container.scroll_into_view_if_needed()
    track = container.locator('[role="group"] > div').first
    if track.count() == 0:
        track = container.locator("div:has(canvas)").first
    if track.count() == 0:
        track = container
    box = track.bounding_box()
    assert box and box["width"] > 10 and box["height"] > 4, (
        f"RangeSlider track has degenerate bounding box: {box}"
    )
    cy = box["y"] + box["height"] / 2.0
    x1 = box["x"] + box["width"] * frac_start
    x2 = box["x"] + box["width"] * frac_end
    page.mouse.move(x1, cy)
    page.mouse.down()
    page.mouse.move(x2, cy, steps=steps)
    page.mouse.up()
    page.wait_for_timeout(100)
    return read_slider_value(container)


def measure_standalone_glass_button_gaps(page: Any, min_gap_px: float = 6.0) -> list[dict[str, Any]]:
    """Return pairs of visible standalone glass buttons violating `COHESION.reachMax = 6px`.

    Uses exact engine AABB gap formula:
      gap = max(max(rb.left - ra.right, ra.left - rb.right), max(rb.top - ra.bottom, ra.top - rb.bottom))
    Excludes pairs sharing the same `[role="toolbar"]` or `[role="radiogroup"]` container
    or ancestor/descendant relationships.
    """
    return page.evaluate(
        """(minGap) => {
            const els = Array.from(
                document.querySelectorAll('button[data-glass-host], a[data-glass-host], [role="button"][data-glass-host]')
            ).filter(el => {
                const st = getComputedStyle(el);
                if (st.display === 'none' || st.visibility === 'hidden' || parseFloat(st.opacity) <= 0.01) return false;
                const r = el.getBoundingClientRect();
                return r.width > 4 && r.height > 4;
            });

            const violations = [];
            for (let i = 0; i < els.length; i++) {
                const a = els[i];
                const ra = a.getBoundingClientRect();
                const groupA = a.closest('[role="toolbar"], [role="radiogroup"]');
                for (let j = i + 1; j < els.length; j++) {
                    const b = els[j];
                    if (a.contains(b) || b.contains(a)) continue;
                    const groupB = b.closest('[role="toolbar"], [role="radiogroup"]');
                    if (groupA && groupB && groupA === groupB) continue;
                    const rb = b.getBoundingClientRect();
                    const dx = Math.max(rb.left - ra.right, ra.left - rb.right);
                    const dy = Math.max(rb.top - ra.bottom, ra.top - rb.bottom);
                    const gap = Math.max(dx, dy);
                    if (gap < minGap) {
                        violations.push({
                            gap: Number(gap.toFixed(2)),
                            dx: Number(dx.toFixed(2)),
                            dy: Number(dy.toFixed(2)),
                            a: {
                                tag: a.tagName,
                                testid: a.getAttribute('data-testid'),
                                text: (a.innerText || '').trim().slice(0, 30),
                                rect: { l: Math.round(ra.left), t: Math.round(ra.top), w: Math.round(ra.width), h: Math.round(ra.height) },
                            },
                            b: {
                                tag: b.tagName,
                                testid: b.getAttribute('data-testid'),
                                text: (b.innerText || '').trim().slice(0, 30),
                                rect: { l: Math.round(rb.left), t: Math.round(rb.top), w: Math.round(rb.width), h: Math.round(rb.height) },
                            },
                        });
                    }
                }
            }
            return violations;
        }""",
        min_gap_px,
    )


def measure_row_height_mismatches(page: Any, max_diff_px: float = 4.0) -> list[dict[str, Any]]:
    """Detect adjacent `[data-glass-host]` controls in the same horizontal row whose heights differ by > max_diff_px."""
    return page.evaluate(
        """(maxDiff) => {
            const controls = Array.from(document.querySelectorAll('[data-glass-host]')).filter(el => {
                const st = getComputedStyle(el);
                if (st.display === 'none' || st.visibility === 'hidden' || parseFloat(st.opacity) <= 0.01) return false;
                const r = el.getBoundingClientRect();
                // Restrict to toolbar/control heights (exclude large cards/modals)
                return r.width > 12 && r.height >= 20 && r.height <= 64;
            });

            const violations = [];
            for (let i = 0; i < controls.length; i++) {
                const a = controls[i];
                const ra = a.getBoundingClientRect();
                const ca = ra.top + ra.height / 2;
                for (let j = i + 1; j < controls.length; j++) {
                    const b = controls[j];
                    if (a.parentElement !== b.parentElement) continue;
                    if (a.contains(b) || b.contains(a)) continue;
                    const rb = b.getBoundingClientRect();
                    const cb = rb.top + rb.height / 2;
                    // Same horizontal row: vertical centers aligned within 6px and separated horizontally
                    const horizGap = Math.max(rb.left - ra.right, ra.left - rb.right);
                    if (Math.abs(ca - cb) <= 6 && horizGap >= -2 && horizGap <= 48) {
                        const diff = Math.abs(ra.height - rb.height);
                        if (diff > maxDiff) {
                            violations.push({
                                diff: Number(diff.toFixed(2)),
                                aHeight: Number(ra.height.toFixed(1)),
                                bHeight: Number(rb.height.toFixed(1)),
                                aText: (a.innerText || a.getAttribute('role') || '').trim().slice(0, 30),
                                bText: (b.innerText || b.getAttribute('role') || '').trim().slice(0, 30),
                            });
                        }
                    }
                }
            }
            return violations;
        }""",
        max_diff_px,
    )


def assert_no_horizontal_overflow(page: Any, tolerance: int = 2, label: str = "page") -> None:
    """Assert `documentElement.scrollWidth <= documentElement.clientWidth + tolerance`."""
    dims = page.evaluate(
        """() => ({
            scrollWidth: document.documentElement.scrollWidth,
            clientWidth: document.documentElement.clientWidth,
            innerWidth: window.innerWidth,
            dir: document.documentElement.dir,
            lang: document.documentElement.lang,
        })"""
    )
    assert dims["scrollWidth"] <= dims["clientWidth"] + tolerance, (
        f"[{label}] Horizontal overflow detected: scrollWidth={dims['scrollWidth']} > "
        f"clientWidth={dims['clientWidth']} + {tolerance} (dir={dims['dir']!r}, lang={dims['lang']!r})"
    )


def assert_no_blue_drag_guides(page: Any, label: str = "mid-drag") -> None:
    """Assert zero clunky blue/boxy drag-guide overlays appear in the live DOM (including Tailwind v4 oklch/oklab/color-mix)."""
    findings = page.evaluate(
        r"""() => {
            const badPattern = /(dock[-_]?guide|slot[-_]?box|drag[-_]?guide|drop[-_]?zone[-_]?grid)/i;
            const explicitHits = [];
            const blueRects = [];

            const colorCanvas = document.createElement('canvas');
            colorCanvas.width = 1;
            colorCanvas.height = 1;
            const colorCtx = colorCanvas.getContext('2d', { willReadFrequently: true });

            function parseColor(str) {
                if (!str || str === 'none' || str === 'transparent' || str === 'rgba(0, 0, 0, 0)') {
                    return { r: 0, g: 0, b: 0, a: 0 };
                }
                const m = str.match(/^rgba?\(\s*([0-9.]+)[,\s]+([0-9.]+)[,\s]+([0-9.]+)(?:\s*[,/]\s*([0-9.]+%?))?\s*\)$/i);
                if (m) {
                    let a = 1;
                    if (m[4] !== undefined) {
                        a = m[4].endsWith('%') ? parseFloat(m[4]) / 100 : parseFloat(m[4]);
                    }
                    return { r: Number(m[1]), g: Number(m[2]), b: Number(m[3]), a };
                }
                if (!colorCtx) return null;
                colorCtx.clearRect(0, 0, 1, 1);
                colorCtx.fillStyle = 'rgba(0, 0, 0, 0)';
                colorCtx.fillStyle = str;
                colorCtx.fillRect(0, 0, 1, 1);
                const d = colorCtx.getImageData(0, 0, 1, 1).data;
                return { r: d[0], g: d[1], b: d[2], a: d[3] / 255 };
            }

            for (const el of document.querySelectorAll('*')) {
                const st = getComputedStyle(el);
                if (st.display === 'none' || st.visibility === 'hidden' || parseFloat(st.opacity) <= 0.01) continue;
                const r = el.getBoundingClientRect();
                if (r.width < 8 || r.height < 8) continue;

                const ident = `${el.id || ''} ${el.getAttribute('data-testid') || ''} ${typeof el.className === 'string' ? el.className : ''}`;
                if (badPattern.test(ident)) {
                    explicitHits.push(ident.trim().slice(0, 80));
                }

                // Detect distinctly blue bordered rectangular guide slots
                const bc = parseColor(st.borderTopColor);
                const bw = parseFloat(st.borderTopWidth) || 0;
                const bg = parseColor(st.backgroundColor);
                const isBlueBorder = bc && bc.a > 0.25 && bw >= 1 && bc.b > 140 && bc.b > bc.r + 50;
                const isBlueDash = isBlueBorder && (st.borderTopStyle === 'dashed' || st.borderTopStyle === 'dotted');
                const isBlueFill = bg && bg.a > 0.08 && bg.b > 150 && bg.b > bg.r + 60 && r.width >= 30 && r.height >= 24 && r.width <= 260 && r.height <= 140;
                if (isBlueDash || (isBlueBorder && isBlueFill)) {
                    blueRects.push({
                        w: Math.round(r.width),
                        h: Math.round(r.height),
                        border: st.borderTop,
                        bg: st.backgroundColor,
                    });
                }
            }
            return { explicitHits, blueRects };
        }"""
    )
    assert not findings["explicitHits"], (
        f"[{label}] Forbidden drag-guide / slot-box elements found during drag (F6/F17): "
        f"{findings['explicitHits']}"
    )
    assert not findings["blueRects"], (
        f"[{label}] Found {len(findings['blueRects'])} blue rectangular drag-guide box(es) mid-drag "
        f"(user explicitly rejected blue boxy drag guides): {findings['blueRects'][:8]}"
    )


def verify_png_bytes(data: bytes, min_bytes: int = 5000, label: str = "screenshot") -> None:
    """Assert raw PNG bytes are valid and non-trivial."""
    assert len(data) > min_bytes, f"[{label}] PNG size {len(data)} bytes <= {min_bytes} minimum"
    assert data.startswith(PNG_MAGIC), f"[{label}] File does not begin with PNG magic bytes"


def capture_verified_png(target: Any, out_path: Path, min_bytes: int = 5000) -> Path:
    """Capture a Playwright screenshot and verify non-empty valid PNG output on disk."""
    out_path = Path(out_path)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    target.screenshot(path=str(out_path))
    assert out_path.is_file(), f"Expected screenshot file was not written: {out_path}"
    raw = out_path.read_bytes()
    verify_png_bytes(raw, min_bytes=min_bytes, label=out_path.name)
    return out_path


def png_pixel_diff_ratio(png_a: bytes, png_b: bytes) -> float:
    """Compute fraction of differing RGB pixels between two PNG byte buffers (0.0..1.0)."""
    from PIL import Image, ImageChops

    with Image.open(io.BytesIO(png_a)) as raw_a, Image.open(io.BytesIO(png_b)) as raw_b:
        im_a = raw_a.convert("RGB")
        im_b = raw_b.convert("RGB")
    if im_a.size != im_b.size:
        return 1.0
    if png_a == png_b:
        return 0.0
    diff = ImageChops.difference(im_a, im_b)
    r_ch, g_ch, b_ch = diff.split()
    max_channel_diff = ImageChops.lighter(ImageChops.lighter(r_ch, g_ch), b_ch)
    hist = max_channel_diff.histogram()
    total = sum(hist)
    unchanged = hist[0] if hist else 0
    return 0.0 if total == 0 else (total - unchanged) / float(total)


def ensure_video_tab_active(page: Any) -> Any:
    """Activate the Web showcase Launch Film / Video tab if `<video>` is not yet mounted, then return `<video>` locator."""
    if page.locator("video").count() == 0:
        video_tab = page.locator(
            'button:has-text("فيديو"), button:has-text("Video"), '
            'button:has-text("Launch Film"), button:has-text("Film"), '
            '[role="radio"]:has-text("فيديو"), [role="radio"]:has-text("Video"), '
            '[role="radio"]:has-text("Launch Film"), [role="radio"]:has-text("Film")'
        ).first
        if video_tab.count() > 0:
            video_tab.scroll_into_view_if_needed()
            if video_tab.is_visible():
                video_tab.click()
                page.wait_for_timeout(250)
    return page.locator("video").first


DESKTOP_VOCAB_INPUT_SELECTOR = (
    'input:not([type="range"]):not([type="checkbox"]):not([type="radio"])'
    ':not([type="hidden"]):not([type="search"]):not([type="submit"]):not([type="button"])'
    ':not([role="combobox"]):not([role="searchbox"])'
    ':not([aria-autocomplete="list"]):not([enterkeyhint="search"])'
    ':not([data-slot="command-input"]), '
    'textarea'
)

DESKTOP_VOCAB_SUBMIT_SELECTOR = (
    'button[type="submit"], button:has-text("إضافة"), button:has-text("حفظ"), '
    'button:has-text("Add"), button:has-text("Save")'
)


def _visible_non_search_inputs(scope: Any) -> list[Any]:
    """Return visible text/textarea inputs inside `scope`, excluding `<GlassSearch>` / search landmarks."""
    raw = scope.locator(DESKTOP_VOCAB_INPUT_SELECTOR)
    found: list[Any] = []
    for idx in range(raw.count()):
        loc = raw.nth(idx)
        if not loc.is_visible():
            continue
        is_search_control = loc.evaluate(
            """el => Boolean(
                el.closest('[role="search"], [data-slot="command"]')
                || el.hasAttribute('aria-expanded')
            )"""
        )
        if not is_search_control:
            found.append(loc)
    return found


def locate_desktop_vocab_form(
    page: Any,
    section_label: str,
) -> tuple[Any, list[Any], Any]:
    """Locate visible `(form_container, inputs, submit_btn)` in Desktop Dictionary/Snippets.

    Checks visible `[role="dialog"]` (portaled `<GlassDialog>`) and `<form>` first so
    `<GlassSearch>` or sibling filter inputs never collide, clicks an Add/إضافة opener
    if the form is expandable, and UNCONDITIONALLY asserts `len(inputs) >= 2` & visible submit.
    """
    def _scan() -> tuple[Any, list[Any]]:
        dialogs = page.locator('[role="dialog"]')
        for d_idx in range(dialogs.count()):
            dlg = dialogs.nth(d_idx)
            if not dlg.is_visible():
                continue
            forms = dlg.locator("form")
            for f_idx in range(forms.count()):
                form = forms.nth(f_idx)
                if form.is_visible():
                    ins = _visible_non_search_inputs(form)
                    if len(ins) >= 2:
                        return form, ins
            ins = _visible_non_search_inputs(dlg)
            if len(ins) >= 2:
                return dlg, ins

        main = page.locator("main").first if page.locator("main").count() > 0 else page.locator("body")
        forms = main.locator("form")
        for f_idx in range(forms.count()):
            form = forms.nth(f_idx)
            if form.is_visible():
                ins = _visible_non_search_inputs(form)
                if len(ins) >= 2:
                    return form, ins
        return main, _visible_non_search_inputs(main)

    container, inputs = _scan()
    if len(inputs) < 2:
        main = page.locator("main").first if page.locator("main").count() > 0 else page.locator("body")
        opener = main.locator(
            'button:has-text("إضافة"), button:has-text("Add"), button:has-text("جديد"), button:has-text("New")'
        ).first
        if opener.count() > 0 and opener.is_visible() and opener.is_enabled():
            opener.click()
            page.wait_for_timeout(200)
            container, inputs = _scan()

    assert len(inputs) >= 2, (
        f"[{section_label}] Expected at least 2 visible non-search text inputs "
        f"(spoken/trigger + replacement/expansion) in Desktop {section_label} panel "
        f"(F14-Desktop, F16), found {len(inputs)}"
    )
    submit = container.locator(DESKTOP_VOCAB_SUBMIT_SELECTOR).first
    assert submit.count() > 0 and submit.is_visible(), (
        f"[{section_label}] Could not find visible Add/Save submit button inside vocab form (F14-Desktop)"
    )
    return container, inputs, submit


def count_desktop_vocab_rows(page: Any) -> tuple[int, int]:
    """Return `(structured_list_items, non_form_delete_buttons)` inside `<main>` (handles both `<li>`/`<tr>` and `<div>` cards)."""
    main = page.locator("main").first if page.locator("main").count() > 0 else page.locator("body")
    counts = main.evaluate(
        """el => {
            const listItems = el.querySelectorAll(
                'li, tbody tr, [data-testid*="entry"], [data-testid*="row"]'
            ).length;
            const delBtns = Array.from(el.querySelectorAll('button')).filter(b => {
                if (b.closest('form')) return false;
                const st = getComputedStyle(b);
                if (st.display === 'none' || st.visibility === 'hidden') return false;
                const sig = `${b.getAttribute('aria-label') || ''} ${b.getAttribute('title') || ''} ${b.innerText || ''}`;
                return /(حذف|إزالة|delete|remove|trash)/i.test(sig);
            }).length;
            return [listItems, delBtns];
        }"""
    )
    return int(counts[0]), int(counts[1])


def locate_desktop_snooze_control(
    page: Any,
    testid: str,
    feature_ref: str = "F15 / Contract C.2",
) -> Any:
    """Wait for Desktop Hub React mount (`desktop-nav-home`), then locate `testid` on current tab, Appearance, or Home."""
    require_visible_landmark(page, "desktop-nav-home", feature_ref="F16 / Contract C.2")
    ctrl = page.locator(f'[data-testid="{testid}"]').first
    if ctrl.count() > 0 and ctrl.is_visible():
        ctrl.evaluate("el => el.scrollIntoView({ block: 'center', inline: 'nearest' })")
        return ctrl
    for nav_id in ("desktop-nav-appearance", "desktop-nav-home"):
        require_visible_landmark(page, nav_id, feature_ref="F16 / Contract C.2").click()
        page.wait_for_timeout(220)
        ctrl = page.locator(f'[data-testid="{testid}"]').first
        if ctrl.count() > 0 and ctrl.is_visible():
            ctrl.evaluate("el => el.scrollIntoView({ block: 'center', inline: 'nearest' })")
            return ctrl
    return require_visible_landmark(page, testid, feature_ref=feature_ref)
