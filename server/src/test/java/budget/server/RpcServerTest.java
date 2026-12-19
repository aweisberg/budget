/*
 * Copyright 2026 Ariel Weisberg
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package budget.server;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.rpc.JsonRpcDispatcher;
import budget.core.rpc.MethodRegistry;
import budget.core.view.ProtocolJson;
import com.sun.net.httpserver.Headers;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class RpcServerTest {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-30T14:00:00Z"), ZoneOffset.UTC);

    @TempDir
    static Path tmp;

    private static TestPki pki;
    private final AtomicInteger calls = new AtomicInteger();
    private final JsonRpcDispatcher dispatcher =
            new JsonRpcDispatcher(new MethodRegistry(List.of()), new ProtocolJson(), CLOCK, "test");
    private RpcServer server;

    @BeforeAll
    static void issue() throws Exception {
        pki = new TestPki(tmp);
    }

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(Duration.ZERO);
        }
    }

    private URI start(List<String> networks, RpcServer.Handler handler) throws Exception {
        server = new RpcServer(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0),
                RpcServer.tls(pki.source()), new AddressFilter(networks), body -> {
                    calls.incrementAndGet();
                    return handler.handle(body);
                }, WebFiles.load(), CLOCK);
        server.start();
        return URI.create("https://127.0.0.1:" + server.address().getPort() + RpcServer.PATH);
    }

    private URI start() throws Exception {
        return start(AddressFilter.DEFAULT, dispatcher::handle);
    }

    private static HttpResponse<String> post(SSLContext context, URI uri, String body) throws Exception {
        try (HttpClient http = TestPki.http(context)) {
            return TestPki.post(http, uri, body);
        }
    }

    @Test
    void aClientOfTheCaGetsTheAnswer() throws Exception {
        HttpResponse<String> r = post(pki.client(), start(), TestPki.call("system.hello", "{}"));
        assertEquals(200, r.statusCode());
        assertTrue(r.body().contains("\"core_version\":\"test\""), r.body());
        assertEquals("application/json; charset=utf-8", r.headers().firstValue("Content-Type").orElseThrow());
        assertEquals(1, calls.get());
    }

    @ParameterizedTest
    @ValueSource(strings = {"no certificate", "other CA", "self-signed", "expired", "TLS 1.2"})
    void theHandshakeRefusesAndTheDispatcherIsNeverReached(String client) throws Exception {
        SSLContext context = switch (client) {
            case "no certificate" -> pki.noCertificate();
            case "other CA" -> pki.otherCaClient();
            case "self-signed" -> pki.selfSigned();
            case "expired" -> pki.expired();
            default -> pki.tls12Client();
        };
        URI uri = start();
        assertThrows(IOException.class, () -> post(context, uri, TestPki.call("system.hello", "{}")));
        assertEquals(0, calls.get());
    }

    @Test
    void plainHttpGetsNoHttpAnswer() throws Exception {
        URI uri = start();
        byte[] reply;
        try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), uri.getPort())) {
            socket.setSoTimeout(10_000);
            socket.getOutputStream().write(("POST /rpc HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Type: application/json"
                    + "\r\nContent-Length: 2\r\n\r\n{}").getBytes(StandardCharsets.US_ASCII));
            reply = socket.getInputStream().readNBytes(5);
        } catch (IOException e) {
            reply = new byte[0];
        }
        assertFalse(new String(reply, StandardCharsets.US_ASCII).startsWith("HTTP"));
        assertEquals(0, calls.get());
    }

    @Test
    void aPeerOutsideTheAllowedNetworksGets403() throws Exception {
        URI uri = start(List.of("10.0.0.0/8"), dispatcher::handle);
        assertEquals(403, post(pki.client(), uri, TestPki.call("system.hello", "{}")).statusCode());
        try (HttpClient http = TestPki.http(pki.client())) {
            assertEquals(403, get(http, uri.resolve("/")).statusCode());
            assertEquals(403, get(http, uri.resolve("/web/app.css")).statusCode());
        }
        assertEquals(0, calls.get());
    }

    // The web client's page and files (10 §3)

    private static final Path WEB = Path.of(System.getProperty("budget.repo.root"), "web");

    private static HttpResponse<byte[]> get(HttpClient http, URI uri, String... headers) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(30)).GET();
        return http.send(headers.length == 0 ? request.build() : request.headers(headers).build(),
                HttpResponse.BodyHandlers.ofByteArray());
    }

    /**
     * The status of a request whose first line is sent as it is written here, which no client library does; 0
     * when the connection was closed without an answer.
     */
    private static int status(int port, String requestLine, String... headers) throws Exception {
        try (SSLSocket socket = tlsSocket(port)) {
            socket.getOutputStream().write((requestLine + "\r\nHost: 127.0.0.1:" + port + "\r\nConnection: close\r\n"
                    + String.join("", Stream.of(headers).map(h -> h + "\r\n").toList()) + "\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            String[] answer = statusLine(socket.getInputStream()).split(" ");
            return answer.length < 2 ? 0 : Integer.parseInt(answer[1]);
        }
    }

    @Test
    void theTableIsTheFilesOfTheWebFolderApartFromItsTests() throws Exception {
        try (Stream<Path> files = Files.list(WEB)) {
            assertEquals(files.filter(Files::isRegularFile).map(f -> f.getFileName().toString())
                            .map(name -> name.equals("index.html") ? "/" : "/web/" + name).collect(Collectors.toSet()),
                    WebFiles.load().paths());
        }
    }

    @Test
    void everyFileIsServedWithItsTypeAndTheHeaders() throws Exception {
        URI uri = start();
        Map<String, String> types = Map.of("html", "text/html; charset=utf-8", "css", "text/css; charset=utf-8",
                "js", "text/javascript; charset=utf-8", "png", "image/png");
        try (HttpClient http = TestPki.http(pki.client()); LogCapture logs = new LogCapture()) {
            for (String path : WebFiles.load().paths()) {
                String name = path.equals("/") ? "index.html" : path.substring("/web/".length());
                byte[] bytes = Files.readAllBytes(WEB.resolve(name));
                String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
                HttpResponse<byte[]> r = get(http, uri.resolve(path));
                assertEquals(200, r.statusCode(), path);
                assertArrayEquals(bytes, r.body(), path);
                assertEquals(Map.of("cache-control", "no-cache", "content-length", String.valueOf(bytes.length),
                                "content-security-policy", "default-src 'none'; script-src 'self'; style-src 'self'; "
                                        + "img-src 'self'; connect-src 'self'; manifest-src 'self'; base-uri 'none'; "
                                        + "form-action 'none'; frame-ancestors 'none'",
                                "content-type", types.get(name.substring(name.lastIndexOf('.') + 1)),
                                "etag", '"' + hash + '"',
                                "referrer-policy", "no-referrer", "x-content-type-options", "nosniff"),
                        r.headers().map().entrySet().stream().filter(h -> !h.getKey().equals("date"))
                                .collect(Collectors.toMap(Map.Entry::getKey, h -> String.join("|", h.getValue()))),
                        path);
                assertEquals(List.of("web cn=tui-laptop peer=127.0.0.1 path=" + path + " status=200 ms=0 out="
                        + bytes.length), logs.awaited("path=" + path + " ", 1), path);
            }
            assertEquals(200, get(http, uri.resolve("/web/app.css?v=2")).statusCode());
        }
        assertEquals(0, calls.get());
    }

    @Test
    void aRequestThatNamesTheTagTheFileHasIs304WithoutItsBytes() throws Exception {
        URI uri = start().resolve("/web/app.css");
        try (HttpClient http = TestPki.http(pki.client()); LogCapture logs = new LogCapture()) {
            String tag = get(http, uri).headers().firstValue("ETag").orElseThrow();
            for (String named : List.of(tag, "W/" + tag, "\"other\", " + tag, "*")) {
                HttpResponse<byte[]> r = get(http, uri, "If-None-Match", named);
                assertEquals(304, r.statusCode(), named);
                assertEquals(0, r.body().length, named);
                assertEquals(List.of(tag, "no-cache"), List.of(r.headers().firstValue("ETag").orElseThrow(),
                        r.headers().firstValue("Cache-Control").orElseThrow()), named);
            }
            assertEquals(4, logs.awaited("path=/web/app.css status=304 ms=0 out=0", 4).size());
            for (String named : List.of("\"other\"", tag.replace("\"", ""), "")) {
                assertEquals(200, get(http, uri, "If-None-Match", named).statusCode(), named);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"/web/../web/app.css", "/web/..%2Fweb/app.css", "/web%2Fapp.css", "/web/app.css/",
        "/web/app.css/x", "/web/app.css%00", "/web/app.cs", "/web/", "/web", "/web//app.css",
        "/./web/app.css", "/WEB/app.css", "/web/APP.CSS", "/index.html", "/web/index.html", "/web/tests/all.js",
        "/web/tests/../app.css", "/favicon.ico", "/../pom.xml", "/%2e%2e/pom.xml", "/web/%2e%2e/%2e%2e/pom.xml",
        "/etc/passwd", "/rpc/", "/rpc/../"})
    void aPathThatIsNotInTheTableIs404(String path) throws Exception {
        int port = start().getPort();
        try (LogCapture logs = new LogCapture()) {
            assertEquals(404, status(port, "GET " + path + " HTTP/1.1"));
            assertEquals(1, logs.awaited(" status=404 ", 1).size(), logs.lines()::toString);
        }
        assertEquals(0, calls.get());
    }

    /** The JDK's server answers these itself. */
    @Test
    void aRequestLineThatNamesNoPathNeverReachesTheTable() throws Exception {
        int port = start().getPort();
        try (LogCapture logs = new LogCapture()) {
            assertEquals(List.of(400, 400, 404, 0), List.of(status(port, "GET // HTTP/1.1"),
                    status(port, "GET //web/app.css HTTP/1.1"), status(port, "GET * HTTP/1.1"),
                    status(port, "GET mailto:x HTTP/1.1")));
            assertEquals(200, status(port, "GET / HTTP/1.1"));
            assertEquals(List.of("web cn=tui-laptop peer=127.0.0.1 path=/ status=200"),
                    logs.awaited("web cn=", 1).stream().map(line -> line.substring(0, line.indexOf(" ms="))).toList());
        }
    }

    @Test
    void anotherMethodThanGetIs405() throws Exception {
        int port = start().getPort();
        for (String method : List.of("POST", "PUT", "DELETE", "OPTIONS", "HEAD", "get")) {
            assertEquals(405, status(port, method + " / HTTP/1.1", "Content-Length: 0"), method);
            assertEquals(405, status(port, method + " /web/main.js HTTP/1.1", "Content-Length: 0"), method);
        }
        try (HttpClient http = TestPki.http(pki.client())) {
            assertEquals("GET", TestPki.post(http, URI.create("https://127.0.0.1:" + port + "/"), "{}").headers()
                    .firstValue("Allow").orElseThrow());
        }
        assertEquals(0, calls.get());
    }

    /** What a page of another site, open in the browser that holds the certificate, could have it send (10 §3). */
    @ParameterizedTest
    @ValueSource(strings = {"Origin: https://evil.example", "Origin: null", "Origin: http://127.0.0.1:{port}",
        "Origin: https://127.0.0.1", "Origin: https://127.0.0.1:1", "Origin: https://localhost:{port}",
        "Origin: https://127.0.0.1:{port}.evil.example", "Origin: https://127.0.0.1:{port}/", "Origin: ",
        "Sec-Fetch-Site: cross-site", "Sec-Fetch-Site: same-site", "Sec-Fetch-Site: SAME-ORIGIN", "Sec-Fetch-Site: ",
        "Origin: https://127.0.0.1:{port}|Sec-Fetch-Site: cross-site",
        "Origin: https://evil.example|Sec-Fetch-Site: same-origin",
        "Origin: https://127.0.0.1:{port}|Origin: https://evil.example"})
    void aRequestMadeForAnotherSiteIs403AndLoggedOnRpcAndOnTheFiles(String sent) throws Exception {
        int port = start().getPort();
        String[] headers = sent.replace("{port}", String.valueOf(port)).split("\\|");
        String hello = TestPki.call("system.hello", "{}");
        try (LogCapture logs = new LogCapture()) {
            assertEquals(403, status(port, "GET / HTTP/1.1", headers));
            assertEquals(403, status(port, "GET /web/main.js HTTP/1.1", headers));
            assertEquals(403, status(port, "GET /nothing HTTP/1.1", headers));
            assertEquals(403, status(port, "POST /rpc HTTP/1.1", Stream.concat(Stream.of(headers),
                    Stream.of("Content-Type: application/json", "Content-Length: " + hello.length()))
                    .toArray(String[]::new)));
            List<String> refused = logs.lines("refused a request made for another site: cn=tui-laptop peer=127.0.0.1 ");
            assertEquals(4, refused.size(), logs.lines()::toString);
            assertTrue(refused.getLast().contains(" path=/rpc host=[127.0.0.1:" + port + "] origin="),
                    refused::toString);
            assertEquals(4, logs.awaited(" status=403 ", 4).size());
        }
        assertEquals(0, calls.get());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Origin: https://127.0.0.1:{port}|Sec-Fetch-Site: same-origin", "Sec-Fetch-Site: none",
        "Origin: HTTPS://127.0.0.1:{port}", "Sec-Fetch-Site: same-origin",
        "Sec-Fetch-Mode: cors|Sec-Fetch-Dest: empty"})
    void aRequestOfThePageItselfIsServedOnRpcAndOnTheFiles(String sent) throws Exception {
        URI uri = start();
        String[] headers = Stream.of(sent.replace("{port}", String.valueOf(uri.getPort())).split("\\|"))
                .flatMap(header -> Stream.of(header.split(": ", 2))).toArray(String[]::new);
        try (HttpClient http = TestPki.http(pki.client())) {
            assertEquals(200, get(http, uri.resolve("/"), headers).statusCode());
            assertEquals(200, get(http, uri.resolve("/web/main.js"), headers).statusCode());
            HttpResponse<String> answer = http.send(HttpRequest.newBuilder(uri).headers(headers)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(TestPki.call("system.hello", "{}"))).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, answer.statusCode());
            assertTrue(answer.body().contains("\"core_version\":\"test\""), answer.body());
        }
        assertEquals(1, calls.get());
    }

    /** The origin a request was sent to is what its Host says; a port that is the scheme's own may be left out. */
    @Test
    void anOriginIsComparedWithTheHostTheRequestNames() {
        record Case(String host, String origin, boolean refused) {}
        for (Case c : List.of(new Case("mac.local", "https://mac.local", false),
                new Case("mac.local", "https://mac.local:443", false),
                new Case("mac.local:443", "https://mac.local", false),
                new Case("Mac.Local:8443", "https://mac.local:8443", false),
                new Case("mac.local:8443", "https://mac.local", true),
                new Case("mac.local", "https://mac.local:8443", true),
                new Case("mac.local:8443", "https://mac.local:443", true),
                new Case("[::1]:8443", "https://[::1]:8443", false),
                new Case("[::1]:8443", "https://[::1]:443", true),
                new Case(null, "https://mac.local", true))) {
            Headers headers = new Headers();
            if (c.host() != null) {
                headers.add("Host", c.host());
            }
            headers.add("Origin", c.origin());
            assertEquals(c.refused(), RpcServer.forAnotherSite(headers), c::toString);
        }
        assertFalse(RpcServer.forAnotherSite(new Headers()));
    }

    @Test
    void wrongPathMethodAndContentType() throws Exception {
        URI uri = start();
        try (HttpClient http = TestPki.http(pki.client())) {
            String hello = TestPki.call("system.hello", "{}");
            assertEquals(404, TestPki.post(http, uri.resolve("/rpc2"), hello).statusCode());
            assertEquals(404, TestPki.post(http, uri.resolve("/rpc/"), hello).statusCode());
            assertEquals(404, TestPki.post(http, uri.resolve("/%72pc"), hello).statusCode());
            HttpResponse<String> get = http.send(HttpRequest.newBuilder(uri).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(405, get.statusCode());
            assertEquals("POST", get.headers().firstValue("Allow").orElseThrow());
            for (String type : List.of("text/plain", "application/jsonx", "application/json; charset=latin1")) {
                assertEquals(415, http.send(HttpRequest.newBuilder(uri).header("Content-Type", type)
                        .POST(HttpRequest.BodyPublishers.ofString(hello)).build(),
                        HttpResponse.BodyHandlers.ofString()).statusCode(), type);
            }
            assertEquals(200, http.send(HttpRequest.newBuilder(uri).header("Content-Type", "Application/JSON; charset=UTF-8")
                    .POST(HttpRequest.BodyPublishers.ofString(hello)).build(),
                    HttpResponse.BodyHandlers.ofString()).statusCode());
        }
        assertEquals(1, calls.get());
    }

    @Test
    void aJsonRpcErrorIsStill200() throws Exception {
        URI uri = start();
        HttpResponse<String> parse = post(pki.client(), uri, "{");
        assertEquals(200, parse.statusCode());
        assertTrue(parse.body().contains("-32700"), parse.body());
        HttpResponse<String> unknown = post(pki.client(), uri, TestPki.call("no.such", "{}"));
        assertEquals(200, unknown.statusCode());
        assertTrue(unknown.body().contains("-32601"), unknown.body());
    }

    /** The dispatcher answers every failure itself; this is what is left if something under it throws all the same. */
    @Test
    void aHandlerThatThrowsIsLoggedWholeUnderItsMethod() throws Exception {
        URI uri = start(AddressFilter.DEFAULT, body -> {
            throw new IllegalStateException("cannot total 1,234.56");
        });
        try (LogCapture logs = new LogCapture()) {
            assertThrows(IOException.class, () -> post(pki.client(), uri, TestPki.call("demo.any", "{}")));
            // The client is cut off before the exchange has logged its end, which comes after the failure.
            assertEquals(1, logs.awaited("method=demo.any status=500", 1).size());
            List<String> failed = logs.lines("failed");
            assertEquals(1, failed.size(), logs.lines()::toString);
            assertEquals("rpc method=demo.any failed java.lang.IllegalStateException: cannot total 1,234.56",
                    failed.getFirst());
        }
    }

    @Test
    void aDeclaredBodyOverTheCapGets413WithoutBeingRead() throws Exception {
        URI uri = start();
        try (SSLSocket socket = tlsSocket(uri.getPort())) {
            OutputStream out = socket.getOutputStream();
            out.write(("POST /rpc HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Type: application/json\r\nContent-Length: "
                    + (RpcServer.MAX_BODY + 1) + "\r\n\r\n{\"jsonrpc\":").getBytes(StandardCharsets.US_ASCII));
            out.flush();
            assertEquals("HTTP/1.1 413 Request Entity Too Large", statusLine(socket.getInputStream()));
        }
        assertEquals(0, calls.get());
    }

    @Test
    void aChunkedBodyOverTheCapGets413() throws Exception {
        URI uri = start();
        try (SSLSocket socket = tlsSocket(uri.getPort())) {
            OutputStream out = socket.getOutputStream();
            out.write("POST /rpc HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Type: application/json\r\nTransfer-Encoding: chunked\r\n\r\n"
                    .getBytes(StandardCharsets.US_ASCII));
            byte[] chunk = new byte[1 << 20];
            java.util.Arrays.fill(chunk, (byte) ' ');
            for (int i = 0; i < RpcServer.MAX_BODY / chunk.length; i++) {
                out.write(("100000\r\n").getBytes(StandardCharsets.US_ASCII));
                out.write(chunk);
                out.write("\r\n".getBytes(StandardCharsets.US_ASCII));
            }
            out.write("1\r\n \r\n".getBytes(StandardCharsets.US_ASCII));
            out.flush();
            assertEquals("HTTP/1.1 413 Request Entity Too Large", statusLine(socket.getInputStream()));
        }
        assertEquals(0, calls.get());
    }

    @Test
    void aRequestInFlightAtStopGetsItsAnswerAndThenConnectionsAreRefused() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        URI uri = start(AddressFilter.DEFAULT, body -> {
            entered.countDown();
            try {
                release.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return dispatcher.handle(body);
        });
        try (HttpClient http = TestPki.http(pki.client())) {
            CompletableFuture<HttpResponse<String>> inFlight = http.sendAsync(HttpRequest.newBuilder(uri)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(TestPki.call("system.hello", "{}"))).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertTrue(entered.await(30, TimeUnit.SECONDS));
            RpcServer stopping = server;
            server = null;
            CompletableFuture<Void> stopped = CompletableFuture.runAsync(() -> stopping.stop(Duration.ofSeconds(20)));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            while (accepts(uri.getPort()) && System.nanoTime() < deadline) {
                Thread.onSpinWait();
            }
            assertFalse(accepts(uri.getPort()), "still accepting after stop");
            release.countDown();
            HttpResponse<String> answer = inFlight.get(30, TimeUnit.SECONDS);
            assertEquals(200, answer.statusCode());
            assertTrue(answer.body().contains("\"result\""), answer.body());
            stopped.get(30, TimeUnit.SECONDS);
        }
        assertThrows(ConnectException.class, () -> new Socket(InetAddress.getLoopbackAddress(), uri.getPort()).close());
    }

    private static boolean accepts(int port) {
        try (Socket s = new Socket(InetAddress.getLoopbackAddress(), port)) {
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private static SSLSocket tlsSocket(int port) throws Exception {
        SSLSocket socket = (SSLSocket) pki.client().getSocketFactory().createSocket(InetAddress.getLoopbackAddress(), port);
        socket.setEnabledProtocols(new String[] {"TLSv1.3"});
        socket.setSoTimeout(30_000);
        socket.startHandshake();
        return socket;
    }

    private static String statusLine(InputStream in) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        for (int b = in.read(); b != -1 && b != '\n'; b = in.read()) {
            line.write(b);
        }
        return line.toString(StandardCharsets.US_ASCII).strip();
    }
}
