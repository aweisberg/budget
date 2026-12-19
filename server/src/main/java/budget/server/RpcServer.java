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

import static budget.core.model.LogParams.plain;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsExchange;
import com.sun.net.httpserver.HttpsParameters;
import com.sun.net.httpserver.HttpsServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;
import javax.naming.InvalidNameException;
import javax.naming.ldap.LdapName;
import javax.naming.ldap.Rdn;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.TrustManagerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code POST /rpc}, and {@code GET} of the web client's page and files (10 §3), over mutual TLS 1.3 (05 §2,
 * 06 §2, §3). Checks run in this order, the body unread until the last: peer address (403), a request a browser
 * made for another site (403), path (404), method (405), and for {@code /rpc} content type (415) and declared
 * length (413). The body is then read up to the cap; one byte more is 413. A path is compared as the request
 * wrote it, with nothing decoded. Each request logs client CN, the JSON-RPC method or the path, status, duration
 * and byte counts, nothing else.
 */
public final class RpcServer implements AutoCloseable {
    public static final int MAX_BODY = 32 * 1024 * 1024;
    public static final String PATH = "/rpc";
    /** What a page of the web client may load and reach (10 §3): its own origin, and nothing by a script in it. */
    static final String CONTENT_SECURITY_POLICY = "default-src 'none'; script-src 'self'; style-src 'self'; "
            + "img-src 'self'; connect-src 'self'; manifest-src 'self'; base-uri 'none'; form-action 'none'; "
            + "frame-ancestors 'none'";

    private static final System.Logger LOG = System.getLogger(RpcServer.class.getName());
    private static final String[] TLS13 = {"TLSv1.3"};
    private static final Pattern METHOD_NAME = Pattern.compile("[A-Za-z0-9._-]{1,64}");
    private static final Pattern NOT_PRINTABLE = Pattern.compile("[^\\x21-\\x7e]");
    private static final int SHOWN_MAX = 200;

    /** Answers one JSON-RPC request string; {@code JsonRpcDispatcher::handle} in the core. */
    @FunctionalInterface
    public interface Handler {
        String handle(String requestJson);
    }

    private final HttpsServer server;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final AddressFilter filter;
    private final Handler handler;
    private final WebFiles files;
    private final Clock clock;
    private final JsonMapper json = JsonMapper.builder().build();

    /** Binds at once; port 0 picks a free port, which {@link #address()} then reports. */
    public RpcServer(InetSocketAddress bind, SSLContext tls, AddressFilter filter, Handler handler, WebFiles files,
            Clock clock) throws IOException {
        this.filter = filter;
        this.handler = handler;
        this.files = files;
        this.clock = clock;
        server = HttpsServer.create(bind, 0);
        server.setHttpsConfigurator(new HttpsConfigurator(tls) {
            @Override
            public void configure(HttpsParameters params) {
                SSLParameters p = tls.getDefaultSSLParameters();
                p.setProtocols(TLS13);
                p.setNeedClientAuth(true);
                params.setSSLParameters(p);
            }
        });
        server.setExecutor(executor);
        server.createContext("/", this::serve);
    }

    /** TLS 1.3 only, the server's key and chain, and the CA as the only trust anchor. */
    public static SSLContext tls(PkiSource pki) throws GeneralSecurityException {
        char[] none = new char[0];
        KeyStore keys;
        KeyStore anchors;
        try {
            keys = KeyStore.getInstance("PKCS12");
            keys.load(null, null);
            anchors = KeyStore.getInstance("PKCS12");
            anchors.load(null, null);
        } catch (IOException e) {
            throw new GeneralSecurityException(e);
        }
        keys.setKeyEntry("server", pki.server().getPrivateKey(), none, pki.server().getCertificateChain());
        anchors.setCertificateEntry("ca", pki.ca());
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(keys, none);
        TrustManagerFactory tmf = TrustManagerFactory.getInstance("PKIX");
        tmf.init(anchors);
        SSLContext context = SSLContext.getInstance("TLSv1.3");
        context.init(kmf.getKeyManagers(), tmf.getTrustManagers(), null);
        return context;
    }

    public void start() {
        server.start();
    }

    public InetSocketAddress address() {
        return server.getAddress();
    }

    /**
     * Stops accepting at once and lets running requests finish, waiting up to {@code grace}, then closes every
     * connection.
     */
    public void stop(Duration grace) {
        server.stop((int) Math.max(0, grace.toSeconds()));
        executor.close();
    }

    @Override
    public void close() {
        stop(Duration.ofSeconds(10));
    }

    private void serve(HttpExchange exchange) throws IOException {
        long started = clock.millis();
        String path = Objects.requireNonNullElse(exchange.getRequestURI().getRawPath(), "");
        boolean rpc = PATH.equals(path);
        String method = "-";
        int status = 0;
        long in = 0;
        long out = 0;
        try (exchange) {
            WebFiles.Entry file = files.at(path);
            status = refusal(exchange, rpc, file);
            if (status == 0 && rpc) {
                byte[] body = readCapped(exchange.getRequestBody());
                in = body.length;
                if (body.length > MAX_BODY) {
                    status = 413;
                } else {
                    String request = new String(body, StandardCharsets.UTF_8);
                    method = methodName(request);
                    byte[] answer = handler.handle(request).getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
                    exchange.sendResponseHeaders(200, answer.length);
                    exchange.getResponseBody().write(answer);
                    out = answer.length;
                    status = 200;
                }
            } else if (status == 0) {
                status = send(exchange, file);
                out = status == 200 ? file.bytes().length : 0;
            }
            if (status != 200 && status != 304) {
                if (status == 405) {
                    exchange.getResponseHeaders().set("Allow", rpc ? "POST" : "GET");
                }
                exchange.sendResponseHeaders(status, -1);
            }
        } catch (IOException | RuntimeException e) {
            if (status == 0) {
                status = 500;
            }
            LOG.log(System.Logger.Level.WARNING, (rpc ? "rpc method=" + method : "web path=" + shown(path)) + " failed",
                    e);
            throw e;
        } finally {
            String cn = clientName(exchange);
            String peer = exchange.getRemoteAddress().getAddress().getHostAddress();
            long ms = clock.millis() - started;
            if (rpc) {
                LOG.log(System.Logger.Level.INFO, "rpc cn={0} peer={1} method={2} status={3} ms={4} in={5} out={6}",
                        plain(cn, peer, method, status, ms, in, out));
            } else {
                LOG.log(System.Logger.Level.INFO, "web cn={0} peer={1} path={2} status={3} ms={4} out={5}",
                        plain(cn, peer, shown(path), status, ms, out));
            }
        }
    }

    /**
     * Answers a file of the web client with the headers of 10 §3: 304 without its bytes when the request names
     * the tag it has, else 200 with them. Returns the status.
     */
    private static int send(HttpExchange exchange, WebFiles.Entry file) throws IOException {
        Headers headers = exchange.getResponseHeaders();
        headers.set("Cache-Control", "no-cache");
        headers.set("ETag", file.tag());
        headers.set("Content-Security-Policy", CONTENT_SECURITY_POLICY);
        headers.set("X-Content-Type-Options", "nosniff");
        headers.set("Referrer-Policy", "no-referrer");
        if (named(exchange.getRequestHeaders().get("If-None-Match"), file.tag())) {
            exchange.sendResponseHeaders(304, -1);
            return 304;
        }
        headers.set("Content-Type", file.type());
        exchange.sendResponseHeaders(200, file.bytes().length);
        exchange.getResponseBody().write(file.bytes());
        return 200;
    }

    /** Whether an {@code If-None-Match} header names this tag, as it is or as a weak one, or any tag. */
    private static boolean named(List<String> header, String tag) {
        return header != null && header.stream().flatMap(value -> Arrays.stream(value.split(",")))
                .map(String::strip).anyMatch(one -> one.equals("*") || one.equals(tag) || one.equals("W/" + tag));
    }

    /**
     * Whether a browser made the request for a page of another site (10 §3): its {@code Origin} is not the
     * origin the request was sent to, which the {@code Host} header names, or its {@code Sec-Fetch-Site} says
     * so. The terminal client sends neither header.
     */
    static boolean forAnotherSite(Headers headers) {
        List<String> origins = headers.getOrDefault("Origin", List.of());
        List<String> sites = headers.getOrDefault("Sec-Fetch-Site", List.of());
        String host = headers.getFirst("Host");
        String own = host == null ? null : origin("https://" + host);
        return !origins.stream().allMatch(named -> origin(named).equals(own))
                || !sites.stream().allMatch(site -> site.equals("same-origin") || site.equals("none"));
    }

    /** An origin as it compares: letters in lower case, and without the port when that is the scheme's own. */
    private static String origin(String written) {
        String lower = written.strip().toLowerCase(Locale.ROOT);
        return lower.endsWith(":443") ? lower.substring(0, lower.length() - 4) : lower;
    }

    /** Text that a request chose, as a log line shows it: what is printable, and not all of what is long. */
    private static String shown(String text) {
        String cut = text.length() > SHOWN_MAX ? text.substring(0, SHOWN_MAX) + "..." : text;
        return NOT_PRINTABLE.matcher(cut).replaceAll("?");
    }

    /**
     * Up to one byte over the cap. Never asks for zero bytes: the JDK's chunked stream would then wait for the next
     * chunk header.
     */
    private static byte[] readCapped(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[64 * 1024];
        int n;
        while (out.size() <= MAX_BODY && (n = in.read(buf, 0, Math.min(buf.length, MAX_BODY + 1 - out.size()))) != -1) {
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    /**
     * The status that refuses the request before its body is read, or 0. The request is for {@code /rpc} or for
     * {@code file}, which is null when its path is that of no file.
     */
    private int refusal(HttpExchange exchange, boolean rpc, WebFiles.Entry file) {
        if (!filter.allows(exchange.getRemoteAddress().getAddress())) {
            return 403;
        }
        Headers headers = exchange.getRequestHeaders();
        if (forAnotherSite(headers)) {
            LOG.log(System.Logger.Level.WARNING, "refused a request made for another site: cn={0} peer={1} path={2}"
                    + " host={3} origin={4} sec-fetch-site={5}",
                    plain(clientName(exchange), exchange.getRemoteAddress().getAddress().getHostAddress(),
                            shown(exchange.getRequestURI().getRawPath()), shown(String.valueOf(headers.get("Host"))),
                            shown(String.valueOf(headers.get("Origin"))),
                            shown(String.valueOf(headers.get("Sec-Fetch-Site")))));
            return 403;
        }
        if (!rpc && file == null) {
            return 404;
        }
        if (!exchange.getRequestMethod().equals(rpc ? "POST" : "GET")) {
            return 405;
        }
        if (!rpc) {
            return 0;
        }
        String type = headers.getFirst("Content-Type");
        if (type == null || !isJson(type)) {
            return 415;
        }
        String length = headers.getFirst("Content-Length");
        if (length != null) {
            try {
                if (Long.parseLong(length.strip()) > MAX_BODY) {
                    return 413;
                }
            } catch (NumberFormatException e) {
                return 400;
            }
        }
        return 0;
    }

    /** {@code application/json}, with no parameter other than a UTF-8 charset. */
    private static boolean isJson(String contentType) {
        String[] parts = contentType.split(";");
        if (!parts[0].strip().equalsIgnoreCase("application/json")) {
            return false;
        }
        for (int i = 1; i < parts.length; i++) {
            String param = parts[i].strip().toLowerCase(Locale.ROOT).replace("\"", "");
            if (!param.equals("charset=utf-8")) {
                return false;
            }
        }
        return true;
    }

    /** The request's {@code method} if it is a plain method name, else {@code ?}; params are never looked at. */
    private String methodName(String request) {
        try (JsonParser p = json.createParser(request)) {
            if (p.nextToken() != JsonToken.START_OBJECT) {
                return "?";
            }
            while (p.nextToken() == JsonToken.PROPERTY_NAME) {
                String name = p.currentName();
                JsonToken value = p.nextToken();
                if (name.equals("method") && value == JsonToken.VALUE_STRING) {
                    String text = p.getString();
                    return METHOD_NAME.matcher(text).matches() ? text : "?";
                }
                p.skipChildren();
            }
        } catch (JacksonException e) {
            return "?";
        }
        return "?";
    }

    private static String clientName(HttpExchange exchange) {
        try {
            String dn = ((HttpsExchange) exchange).getSSLSession().getPeerPrincipal().getName();
            for (Rdn rdn : new LdapName(dn).getRdns()) {
                if (rdn.getType().equalsIgnoreCase("CN")) {
                    String cn = rdn.getValue().toString();
                    return METHOD_NAME.matcher(cn).matches() ? cn : "?";
                }
            }
        } catch (IOException | InvalidNameException | RuntimeException e) {
            return "?";
        }
        return "?";
    }
}
