"""Ephemeral loopback HTTP static server, lazy FastAPI uvicorn server, and raw HTTP client."""

from __future__ import annotations

import functools
import http.client
import http.server
import socket
import socketserver
import threading
import time
from pathlib import Path
from typing import Any


class _SilentRequestHandler(http.server.SimpleHTTPRequestHandler):
    """Quiet static file handler with zero console spam."""

    def log_message(self, format: str, *args: Any) -> None:  # noqa: A002
        return


class _ReuseThreadingTCPServer(socketserver.ThreadingTCPServer):
    allow_reuse_address = True
    daemon_threads = True


class StaticSiteServer:
    """Ephemeral static HTTP server bound to `127.0.0.1:0`."""

    def __init__(self, root: Path) -> None:
        self.root = Path(root).resolve()
        self._httpd: _ReuseThreadingTCPServer | None = None
        self._thread: threading.Thread | None = None
        self.port: int = 0

    @property
    def url(self) -> str:
        assert self.port > 0, "StaticSiteServer has not been started"
        return f"http://127.0.0.1:{self.port}"

    def start(self) -> "StaticSiteServer":
        if not self.root.is_dir():
            raise AssertionError(f"StaticSiteServer root directory does not exist: {self.root}")
        handler = functools.partial(_SilentRequestHandler, directory=str(self.root))
        self._httpd = _ReuseThreadingTCPServer(("127.0.0.1", 0), handler)
        self.port = int(self._httpd.server_address[1])
        self._thread = threading.Thread(
            target=self._httpd.serve_forever,
            kwargs={"poll_interval": 0.1},
            daemon=True,
            name=f"sawt-static-{self.port}",
        )
        self._thread.start()
        return self

    def stop(self) -> None:
        httpd = self._httpd
        thread = self._thread
        self._httpd = None
        self._thread = None
        if httpd is not None:
            try:
                httpd.shutdown()
            finally:
                httpd.server_close()
        if thread is not None and thread.is_alive():
            thread.join(timeout=5.0)

    def __enter__(self) -> "StaticSiteServer":
        return self.start()

    def __exit__(self, exc_type: Any, exc: Any, tb: Any) -> None:
        self.stop()


class UvicornAppServer:
    """Lazy ephemeral `uvicorn.Server` hosting `sawt.server:app` on `127.0.0.1:<free_port>`.

    `sawt.server` is imported strictly inside `start()` so `--list` and non-server
    tiers never incur the top-level `torch` import cost (~2.5s).
    """

    def __init__(self) -> None:
        self.host = "127.0.0.1"
        self.port: int = 0
        self._server: Any = None
        self._thread: threading.Thread | None = None
        self._startup_error: BaseException | None = None

    @property
    def url(self) -> str:
        assert self.port > 0, "UvicornAppServer has not been started"
        return f"http://{self.host}:{self.port}"

    @staticmethod
    def _reserve_free_port() -> int:
        with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as sock:
            sock.bind(("127.0.0.1", 0))
            sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            return int(sock.getsockname()[1])

    def start(self, startup_timeout: float = 20.0) -> "UvicornAppServer":
        import uvicorn
        import sawt.server as sawt_server

        loaded_before = sawt_server.ENGINE.status.get("loaded_model")
        assert loaded_before is None, (
            f"Expected sawt.server.ENGINE.status['loaded_model'] to be None before server start, "
            f"got {loaded_before!r} (no model download/load may occur on startup)"
        )

        self.port = self._reserve_free_port()
        config = uvicorn.Config(
            sawt_server.app,
            host=self.host,
            port=self.port,
            log_level="error",
            access_log=False,
        )
        server = uvicorn.Server(config)
        server.install_signal_handlers = lambda: None  # type: ignore[method-assign]
        self._server = server
        self._startup_error = None

        def _run() -> None:
            try:
                server.run()
            except BaseException as exc:  # noqa: BLE001
                self._startup_error = exc

        self._thread = threading.Thread(
            target=_run,
            daemon=True,
            name=f"sawt-uvicorn-{self.port}",
        )
        self._thread.start()

        deadline = time.monotonic() + startup_timeout
        while time.monotonic() < deadline:
            if self._startup_error is not None:
                err = self._startup_error
                self.stop()
                raise AssertionError(
                    f"UvicornAppServer crashed during startup: {err!r}"
                ) from err
            if getattr(server, "started", False):
                loaded_after = sawt_server.ENGINE.status.get("loaded_model")
                if loaded_after is not None:
                    self.stop()
                    raise AssertionError(
                        f"Expected ENGINE.status['loaded_model'] to remain None after startup, "
                        f"got {loaded_after!r}"
                    )
                return self
            if not self._thread.is_alive():
                self.stop()
                raise AssertionError("UvicornAppServer thread exited before becoming ready")
            time.sleep(0.05)

        self.stop()
        raise AssertionError(
            f"UvicornAppServer failed to start within {startup_timeout:.1f}s on {self.host}:{self.port}"
        )

    def stop(self) -> None:
        server = self._server
        thread = self._thread
        self._server = None
        self._thread = None
        if server is not None:
            server.should_exit = True
        if thread is not None and thread.is_alive():
            thread.join(timeout=5.0)

    def __enter__(self) -> "UvicornAppServer":
        return self.start()

    def __exit__(self, exc_type: Any, exc: Any, tb: Any) -> None:
        self.stop()


def raw_http_get(
    host: str,
    port: int,
    raw_path: str,
    timeout: float = 10.0,
) -> tuple[int, dict[str, str], bytes]:
    """Send an un-normalized HTTP/1.1 GET request over a real loopback socket.

    Preserves `..`, `%2e%2e`, and backslash segments verbatim on the wire so path
    traversal defenses are genuinely exercised against the live ASGI server.
    """
    conn = http.client.HTTPConnection(host, port, timeout=timeout)
    try:
        conn.putrequest("GET", raw_path, skip_host=False, skip_accept_encoding=False)
        conn.endheaders()
        resp = conn.getresponse()
        headers = {k.lower(): v for k, v in resp.getheaders()}
        body = resp.read()
        return int(resp.status), headers, body
    except http.client.InvalidURL:
        # Wire-level fallback for characters rejected by http.client client-side checks.
        with socket.create_connection((host, port), timeout=timeout) as sock:
            req = (
                f"GET {raw_path} HTTP/1.1\r\n"
                f"Host: {host}:{port}\r\n"
                f"Connection: close\r\n\r\n"
            ).encode("latin-1")
            sock.sendall(req)
            chunks: list[bytes] = []
            while True:
                data = sock.recv(65536)
                if not data:
                    break
                chunks.append(data)
        raw_resp = b"".join(chunks)
        header_block, _, body = raw_resp.partition(b"\r\n\r\n")
        header_lines = header_block.decode("latin-1", errors="replace").split("\r\n")
        status_line = header_lines[0] if header_lines else ""
        parts = status_line.split(" ", 2)
        status = int(parts[1]) if len(parts) >= 2 and parts[1].isdigit() else 0
        headers = {}
        for line in header_lines[1:]:
            if ":" in line:
                k, v = line.split(":", 1)
                headers[k.strip().lower()] = v.strip()
        return status, headers, body
    finally:
        conn.close()
