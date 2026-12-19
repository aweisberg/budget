# Copyright 2026 Ariel Weisberg
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#     http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

"""JSON-RPC 2.0 over HTTPS with mutual TLS 1.3 (05 §2, 06 §2)."""

import http.client
import itertools
import json
import os
import re
import select
import ssl
import sys
import urllib.parse
from collections.abc import Iterator
from functools import cached_property
from pathlib import Path
from typing import Any, TypedDict

from budget_tui.protocol import Params

CONFIG_NAME = "client.json"
INSTALL_FOLDER = Path(__file__).absolute().parents[1]
# The calls that change nothing in the core, which can therefore be sent a second time.
READS = re.compile(r"(screen|ui)\..*|.*\.(form|more)")

type StrPath = str | os.PathLike[str]


class RpcError(Exception):
    """A JSON-RPC error answer. For code -32000 the message is fit to show the user."""

    code: int
    message: str

    def __init__(self, code: int, message: str) -> None:
        super().__init__(message)
        self.code = code
        self.message = message


class TransportError(Exception):
    """Anything else that went wrong between the client and the core."""


class ConfigError(Exception):
    pass


class Config(TypedDict, closed=True):
    """client.json with its three file names joined to the folder it was read from."""
    url: str
    ca: str
    cert: str
    key: str


def load_config(folder: StrPath | None = None) -> Config:
    """Reads client.json from folder, else $BUDGET_TUI_HOME, else the install folder."""
    home = Path(folder or os.environ.get("BUDGET_TUI_HOME") or INSTALL_FOLDER)
    path = home / CONFIG_NAME
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except FileNotFoundError:
        raise ConfigError(f"no {CONFIG_NAME} in {home}; install the client with scripts/install-tui, "
                          "or set BUDGET_TUI_HOME to the folder holding it") from None
    except (OSError, ValueError) as e:
        raise ConfigError(f"cannot read {path}: {e}") from e
    if not isinstance(data, dict):
        raise ConfigError(f"{path} must hold an object with url, ca, cert and key")

    def text(key: str) -> str:
        match data.get(key):
            case str(value) if value:
                return value
        raise ConfigError(f"{path} has no {key!r} (a string)")

    return Config(url=text("url"), ca=str(home / text("ca")), cert=str(home / text("cert")),
                  key=str(home / text("key")))


class Client:
    """Calls the core over one connection, kept open from call to call."""

    url: str
    ca_file: Path
    cert_file: Path
    key_file: Path
    timeout: float
    _ids: Iterator[int]
    _host: str
    _port: int
    _path: str

    def __init__(self, url: str, ca_file: StrPath, cert_file: StrPath, key_file: StrPath,
                 timeout: float = 30.0) -> None:
        self.url = url
        self.ca_file = Path(ca_file)
        self.cert_file = Path(cert_file)
        self.key_file = Path(key_file)
        self.timeout = timeout
        self._ids = itertools.count(1)
        parts = urllib.parse.urlsplit(url)
        if parts.scheme != "https" or not parts.hostname:
            raise TransportError(f"the core's URL {url!r} is not an https:// URL")
        self._host = parts.hostname
        self._port = parts.port or 443
        self._path = parts.path if parts.path not in ("", "/") else "/rpc"

    @property
    def _tried(self) -> str:
        return f"{self.url} with client certificate {self.cert_file.name}"

    @cached_property
    def _context(self) -> ssl.SSLContext:
        if not ssl.HAS_TLSv1_3:
            raise TransportError(f"this Python ({sys.executable}, {ssl.OPENSSL_VERSION}) has no TLS 1.3, "
                                 "which the core requires")
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
        context.minimum_version = ssl.TLSVersion.TLSv1_3
        try:
            context.load_verify_locations(cafile=self.ca_file)
        except OSError as e:
            raise TransportError(f"cannot load the CA certificate {self.ca_file}: {_reason(e)}") from e
        try:
            context.load_cert_chain(self.cert_file, self.key_file)
        except OSError as e:
            raise TransportError(f"cannot load the client certificate {self.cert_file} and key {self.key_file}: "
                                 f"{_reason(e)}") from e
        return context

    @cached_property
    def _conn(self) -> http.client.HTTPSConnection:
        """Not connected until a request is sent on it, and again after `close`."""
        return http.client.HTTPSConnection(self._host, self._port, timeout=self.timeout, context=self._context)

    def close(self) -> None:
        self._conn.close()

    def _kept(self) -> bool:
        """Whether the connection of an earlier call is there to use. One that the core has closed is dropped."""
        sock = self._conn.sock
        if sock is None:
            return False
        # No answer is awaited, so something to read is the core closing the connection.
        if select.select([sock], [], [], 0)[0]:
            self.close()
            return False
        return True

    def _post(self, body: bytes) -> tuple[int, str, bytes]:
        """One request and its answer. The connection stays open after an answer and is closed by a failure."""
        try:
            self._conn.request("POST", self._path, body, {"Content-Type": "application/json"})
            response = self._conn.getresponse()
            return response.status, response.reason, response.read()
        except BaseException:
            self.close()
            raise

    def _send(self, method: str, body: bytes) -> tuple[int, str, bytes]:
        """Posts on the kept connection, or on a new one.

        The core closes a connection left idle. That is seen before anything is sent, and the call then goes out
        once on a new connection, whatever it is. A kept connection that fails later may have delivered the
        request, so only a call that changes nothing is then sent again, once, on a new connection."""
        again = self._kept() and READS.fullmatch(method) is not None
        try:
            return self._post(body)
        except (OSError, http.client.HTTPException):
            if not again:
                raise
        return self._post(body)

    def call(self, method: str, params: Params) -> Any:
        request_id = next(self._ids)
        body = json.dumps({"jsonrpc": "2.0", "id": request_id, "method": method, "params": params})
        try:
            status, reason, raw = self._send(method, body.encode())
        except ConnectionRefusedError:
            raise TransportError(
                f"could not connect to {self._tried}: connection refused. Check that the core is running "
                f"and listening on {self._host} port {self._port}.") from None
        except ssl.SSLCertVerificationError as e:
            raise TransportError(f"the certificate of {self._tried} was refused ({e.verify_message}); "
                                 f"it was checked against {self.ca_file.name}") from e
        except ssl.SSLError as e:
            raise TransportError(f"TLS handshake failed at {self._tried}: {_reason(e)}") from e
        except TimeoutError:
            raise TransportError(f"no answer from {self._tried} within {self.timeout:g} seconds") from None
        except (OSError, http.client.HTTPException) as e:
            raise TransportError(f"could not reach {self._tried}: {_reason(e)}") from e
        if status != 200:
            hint = " (this address is not in the core's allowed networks)" if status == 403 else ""
            raise TransportError(f"the core at {self._tried} answered HTTP {status} {reason}{hint}")
        return _result(raw, request_id, self._tried)


def _reason(e: Exception) -> str:
    return getattr(e, "reason", None) or getattr(e, "strerror", None) or str(e) or type(e).__name__


def _result(raw: bytes, request_id: int, tried: str) -> Any:
    try:
        answer = json.loads(raw.decode())
    except ValueError:
        answer = None
    match answer:
        case {"jsonrpc": "2.0", "id": answered, **rest} if answered == request_id:
            match rest:
                case {"result": result} if rest.get("error") is None:
                    return result
                case {"error": {"code": int(code), "message": str(message)}}:
                    raise RpcError(code, message)
    raise TransportError(f"{tried} answered with something that is not a JSON-RPC answer")
