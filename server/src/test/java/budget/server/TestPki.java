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

import budget.pki.Certificates;
import budget.pki.Certificates.Issued;
import budget.pki.Pki;
import budget.pki.PkiConfig;
import budget.pki.PkiFolder;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.Period;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.TrustManagerFactory;

/**
 * Two PKI folders under a JUnit temporary folder: ours (CA, server for 127.0.0.1, client {@code tui-laptop}) and
 * another CA with its own {@code tui-laptop}. The JDK's TLS checks read the real time, so certificates are issued
 * at it. A client's certificate lasts a hundred years, so the one that has expired is issued as if a hundred and
 * one years ago: nothing asks that a certificate begin after its authority's.
 */
final class TestPki {
    static final String CONFIG = """
            server:
              names: [localhost]
              ips: [127.0.0.1]
            clients: [tui-laptop]
            """;
    static final String CLIENT = "{\"protocol\":1,\"kind\":\"tui\",\"size\":\"regular\"}";

    final Path ours;
    final Path theirs;
    private final SecureRandom random = new SecureRandom();
    private final Clock now = Clock.fixed(Instant.now().truncatedTo(ChronoUnit.SECONDS), ZoneOffset.UTC);
    private final Clock past = Clock.offset(now, Duration.ofDays(-366 * 101));

    TestPki(Path tmp) throws Exception {
        ours = tmp.resolve("pki-ours");
        theirs = tmp.resolve("pki-theirs");
        folder(ours);
        folder(theirs);
    }

    private void folder(Path dir) throws Exception {
        Files.createDirectories(dir);
        Files.writeString(dir.resolve(PkiConfig.FILE), CONFIG, StandardCharsets.UTF_8);
        Pki pki = new Pki(dir, now, random);
        pki.init();
        pki.issueServer();
        pki.issueClient("tui-laptop");
    }

    PkiSource source() throws Exception {
        return PkiSource.Directory.load(ours);
    }

    X509Certificate ca() throws Exception {
        return PkiFolder.readCertPem(ours.resolve("ca.pem"));
    }

    SSLContext client() throws Exception {
        return context(p12(ours.resolve("clients/tui-laptop.p12")), "TLSv1.3");
    }

    SSLContext tls12Client() throws Exception {
        return context(p12(ours.resolve("clients/tui-laptop.p12")), "TLSv1.2");
    }

    SSLContext noCertificate() throws Exception {
        return context(null, "TLSv1.3");
    }

    SSLContext otherCaClient() throws Exception {
        return context(p12(theirs.resolve("clients/tui-laptop.p12")), "TLSv1.3");
    }

    /** A CA certificate made on the spot: it signed itself. */
    SSLContext selfSigned() throws Exception {
        Issued self = new Certificates(now, random).ca();
        return context(store(self.key(), self.cert()), "TLSv1.3");
    }

    SSLContext expired() throws Exception {
        Issued ca = new PkiFolder(ours).readCa();
        Issued old = new Certificates(past, random).client(ca, "tui-laptop");
        if (!old.cert().getNotAfter().toInstant().isBefore(now.instant().minus(Period.ofDays(300)))) {
            throw new IllegalStateException("the old client has not expired");
        }
        return context(store(old.key(), old.cert(), ca.cert()), "TLSv1.3");
    }

    private static KeyStore p12(Path file) throws Exception {
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(file)) {
            store.load(in, PkiFolder.PASSWORD.toCharArray());
        }
        return store;
    }

    private static KeyStore store(java.security.PrivateKey key, X509Certificate... chain) throws Exception {
        KeyStore store = KeyStore.getInstance("PKCS12");
        store.load(null, null);
        store.setKeyEntry("client", key, PkiFolder.PASSWORD.toCharArray(), chain);
        return store;
    }

    private SSLContext context(KeyStore keys, String protocol) throws Exception {
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(keys, PkiFolder.PASSWORD.toCharArray());
        KeyStore anchors = KeyStore.getInstance("PKCS12");
        anchors.load(null, null);
        anchors.setCertificateEntry("ca", ca());
        TrustManagerFactory tmf = TrustManagerFactory.getInstance("PKIX");
        tmf.init(anchors);
        SSLContext context = SSLContext.getInstance(protocol);
        context.init(keys == null ? null : kmf.getKeyManagers(), tmf.getTrustManagers(), null);
        return context;
    }

    static HttpClient http(SSLContext context) {
        SSLParameters params = context.getDefaultSSLParameters();
        params.setProtocols(new String[] {context.getProtocol()});
        return HttpClient.newBuilder().sslContext(context).sslParameters(params)
                .connectTimeout(Duration.ofSeconds(10)).build();
    }

    static HttpResponse<String> post(HttpClient http, URI uri, String body) throws Exception {
        return http.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(30))
                        .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body))
                        .build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    static String call(String method, String params) {
        return "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"" + method + "\",\"params\":" + params + "}";
    }
}
