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

import http.server
import json
import os
import select
import socket
import ssl
import tempfile
import threading
import unittest
from collections.abc import Callable
from pathlib import Path
from unittest import mock

from budget_tui import rpc
from budget_tui.protocol import Json
from tests import support
from tests.support import Pki

# What the test server does with a request: the HTTP status and the body, as JSON or as raw bytes, or None to
# close the connection without an answer.
type Answer = Callable[[dict[str, Json]], tuple[int, Json | bytes] | None]


def ok(request: dict[str, Json]) -> tuple[int, Json]:
    return 200, {"jsonrpc": "2.0", "id": request["id"], "result": {"ok": True}}


def dropped(request: dict[str, Json]) -> None:
    return None


class Server(http.server.ThreadingHTTPServer):
    """Keeps what it was sent in `seen` as (path, content type, body) and answers through `answer`.

    Like the core it keeps a connection open between requests, and `peers` has the connection of each request.
    While `keeps` is false it closes a connection after an answer without saying so, as the core does to one
    left idle."""

    seen: list[tuple[str, str, Json]]
    peers: list[int]
    keeps: bool
    answer: Answer


class Handler(http.server.BaseHTTPRequestHandler):
    server: Server
    close_connection: bool
    protocol_version = "HTTP/1.1"

    def do_POST(self) -> None:
        request = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        self.server.seen.append((self.path, self.headers["Content-Type"], request))
        self.server.peers.append(self.client_address[1])
        answer = self.server.answer(request)
        self.close_connection = answer is None or not self.server.keeps
        if answer is not None:
            status, payload = answer
            data = payload if isinstance(payload, bytes) else json.dumps(payload).encode()
            self.send_response(status)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)

    def log_message(self, format: str, *args: object) -> None:
        pass


class RpcTest(unittest.TestCase):
    pki: Pki
    server: Server
    port: int
    thread: threading.Thread

    @classmethod
    def setUpClass(cls) -> None:
        cls.pki = support.pki()
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        context.minimum_version = ssl.TLSVersion.TLSv1_3
        context.verify_mode = ssl.CERT_REQUIRED
        context.load_verify_locations(cafile=cls.pki.ca)
        context.load_cert_chain(cls.pki.server_cert, cls.pki.server_key)
        cls.server = Server(("127.0.0.1", 0), Handler)
        cls.server.socket = context.wrap_socket(cls.server.socket, server_side=True)
        cls.server.seen, cls.server.peers = [], []
        cls.port = cls.server.server_address[1]
        cls.thread = threading.Thread(target=cls.server.serve_forever, daemon=True)
        cls.thread.start()

    @classmethod
    def tearDownClass(cls) -> None:
        cls.server.shutdown()
        cls.server.server_close()
        cls.thread.join()

    def setUp(self) -> None:
        self.server.seen.clear()
        self.server.peers.clear()
        self.server.keeps = True
        self.server.answer = ok

    def client(self, host: str = "localhost", port: int | None = None, ca: Path | None = None) -> rpc.Client:
        client = rpc.Client(f"https://{host}:{port or self.port}/rpc", ca or self.pki.ca, self.pki.cert,
                            self.pki.key, timeout=10)
        self.addCleanup(client.close)
        return client

    def used(self, *then: Answer) -> rpc.Client:
        """A client whose connection has answered a call, and what the server does with the requests after it."""
        client = self.client()
        self.server.answer = ok
        self.server.peers.clear()
        client.call("ui.home", {})
        self.server.seen.clear()
        answers = iter(then)
        self.server.answer = lambda request: next(answers)(request)
        return client

    def sent(self) -> list[str]:
        return [request["method"] for _, _, request in self.server.seen]

    def test_good_call(self) -> None:
        client = self.client()
        self.assertEqual(client.call("system.hello", {}), {"ok": True})
        self.assertEqual(client.call("ui.home", {"client": {"protocol": 1}}), {"ok": True})
        (path, ctype, first), (_, _, second) = self.server.seen
        self.assertEqual((path, ctype), ("/rpc", "application/json"))
        self.assertEqual(first, {"jsonrpc": "2.0", "id": first["id"], "method": "system.hello", "params": {}})
        self.assertEqual(second["params"], {"client": {"protocol": 1}})
        self.assertIsInstance(first["id"], int)
        self.assertNotEqual(first["id"], second["id"])
        self.assertEqual(len(set(self.server.peers)), 1, "one connection for both calls")

    def test_a_connection_the_core_closed_while_idle_is_replaced_before_anything_is_sent(self) -> None:
        client = self.client()
        self.server.keeps = False
        client.call("ui.home", {})
        select.select([client._conn.sock], [], [], 10)  # the close has arrived, as it has after an idle minute
        self.assertEqual(client.call("txn.note", {}), {"ok": True})
        self.assertEqual(self.sent(), ["ui.home", "txn.note"])
        self.assertEqual(len(set(self.server.peers)), 2)

    def test_a_read_that_fails_on_a_used_connection_is_sent_once_more_on_a_new_one(self) -> None:
        for method in ("screen.spending", "screen.spending.more", "ui.home", "txn.note.form"):
            with self.subTest(method):
                self.assertEqual(self.used(dropped, ok).call(method, {}), {"ok": True})
                (_, _, first), (_, _, second) = self.server.seen
                self.assertEqual((first["method"], second), (method, first))
                self.assertEqual(len(set(self.server.peers)), 2)
        with self.assertRaisesRegex(rpc.TransportError, "could not reach .*closed connection without response"):
            self.used(dropped, dropped, ok).call("screen.spending", {})
        self.assertEqual(self.sent(), ["screen.spending"] * 2)

    def test_a_call_that_may_have_changed_something_is_never_sent_twice(self) -> None:
        for method in ("txn.note", "import.upload", "config.apply", "system.hello"):
            with self.subTest(method):
                client = self.used(dropped, ok)
                with self.assertRaisesRegex(rpc.TransportError, "could not reach"):
                    client.call(method, {})
                self.assertEqual(self.sent(), [method])
                self.assertEqual(client.call(method, {}), {"ok": True}, "the next call connects again")

    def test_a_call_that_fails_on_a_new_connection_is_reported_at_once(self) -> None:
        self.server.answer = dropped
        with self.assertRaisesRegex(rpc.TransportError, "could not reach"):
            self.client().call("ui.home", {})
        self.assertEqual(self.sent(), ["ui.home"])

    def test_json_rpc_error(self) -> None:
        self.server.answer = lambda req: (200, {"jsonrpc": "2.0", "id": req["id"],
                                                "error": {"code": -32000, "message": "No such file."}})
        with self.assertRaises(rpc.RpcError) as caught:
            self.client().call("screen.import", {})
        self.assertEqual((caught.exception.code, caught.exception.message), (-32000, "No such file."))

    def test_server_from_another_ca_is_refused(self) -> None:
        with self.assertRaises(rpc.TransportError) as caught:
            self.client(ca=self.pki.other_ca).call("system.hello", {})
        self.assertIn("tui-test.pem", str(caught.exception))
        self.assertIn("certificate", str(caught.exception))
        self.assertEqual(self.server.seen, [])

    def test_wrong_host_name_is_refused(self) -> None:
        with self.assertRaises(rpc.TransportError) as caught:
            self.client(host="127.0.0.1").call("system.hello", {})
        self.assertIn(f"https://127.0.0.1:{self.port}/rpc", str(caught.exception))
        self.assertEqual(self.server.seen, [])

    def test_no_server_listening(self) -> None:
        with socket.socket() as s:
            s.bind(("127.0.0.1", 0))
            port = s.getsockname()[1]
        with self.assertRaises(rpc.TransportError) as caught:
            self.client(host="127.0.0.1", port=port).call("system.hello", {})
        message = str(caught.exception)
        self.assertIn("connection refused", message)
        self.assertIn("Check that the core is running", message)
        self.assertIn("tui-test.pem", message)

    def test_403(self) -> None:
        self.server.answer = lambda req: (403, b"")
        with self.assertRaisesRegex(rpc.TransportError, "HTTP 403.*allowed networks"):
            self.client().call("system.hello", {})

    def test_body_not_json_rpc(self) -> None:
        for body in (b"hello", b'{"id": 1}', b"[]"):
            self.server.answer = lambda req, body=body: (200, body)
            with self.assertRaisesRegex(rpc.TransportError, "not a JSON-RPC answer"):
                self.client().call("system.hello", {})


class OfflineTest(unittest.TestCase):
    def test_python_without_tls_1_3_is_refused_clearly(self) -> None:
        client = rpc.Client("https://localhost:1/rpc", "ca.pem", "c.pem", "c.key.pem")
        with (mock.patch.object(rpc.ssl, "HAS_TLSv1_3", False),
              self.assertRaisesRegex(rpc.TransportError, "no TLS 1.3")):
            client.call("system.hello", {})

    def test_not_https(self) -> None:
        with self.assertRaises(rpc.TransportError):
            rpc.Client("http://localhost:8443", "ca.pem", "c.pem", "c.key.pem")


class ConfigTest(unittest.TestCase):
    folder: str

    def setUp(self) -> None:
        self.folder = self.enterContext(tempfile.TemporaryDirectory(prefix="budget-tui-config-"))

    def write(self, text: str) -> None:
        Path(self.folder, "client.json").write_text(text)

    def test_paths_are_relative_to_the_folder(self) -> None:
        self.write('{"url": "https://core.local:8443", "ca": "ca.pem", "cert": "c.pem", "key": "k.pem"}')
        config = rpc.load_config(self.folder)
        self.assertEqual(config["url"], "https://core.local:8443")
        self.assertEqual(config["ca"], os.path.join(self.folder, "ca.pem"))
        self.assertEqual(config["key"], os.path.join(self.folder, "k.pem"))

    def test_folder_from_environment(self) -> None:
        self.write('{"url": "https://core.local:8443", "ca": "a", "cert": "b", "key": "c"}')
        with mock.patch.dict(os.environ, {"BUDGET_TUI_HOME": self.folder}):
            self.assertEqual(rpc.load_config()["cert"], os.path.join(self.folder, "b"))

    def test_absent(self) -> None:
        with self.assertRaisesRegex(rpc.ConfigError, "no client.json in .*BUDGET_TUI_HOME"):
            rpc.load_config(self.folder)

    def test_bad(self) -> None:
        for text in ("{", "[]", '{"url": "https://x", "ca": "a", "cert": "b"}'):
            self.write(text)
            with self.assertRaises(rpc.ConfigError):
                rpc.load_config(self.folder)


if __name__ == "__main__":
    unittest.main()
