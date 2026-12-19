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

package budget.pki;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.EOFException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Mutual TLS 1.3 on loopback with the JDK's own checks, which read the real time: the clock is fixed at it. */
class HandshakeTest {
    private static final String[] TLS13 = {"TLSv1.3"};

    @TempDir
    Path tmp;

    private Path ours;
    private Path theirs;

    @BeforeEach
    void issue() throws Exception {
        ours = tmp.resolve("ours");
        theirs = tmp.resolve("theirs");
        Fixture.full(ours, Fixture.realNow());
        Fixture.full(theirs, Fixture.realNow());
    }

    @Test
    void aClientOfThisCaExchangesAByte() throws Exception {
        assertEquals("CN=tui-laptop", exchange(context(ours.resolve("clients/tui-laptop.p12"), ours)));
    }

    @Test
    void aClientWithoutACertificateFails() throws Exception {
        assertRefused("certificate_required", context(null, ours));
    }

    @Test
    void aClientOfAnotherCaFails() throws Exception {
        assertRefused("certificate_unknown", context(theirs.resolve("clients/tui-laptop.p12"), ours));
    }

    @Test
    void aClientTrustingAnotherCaRefusesTheServer() throws Exception {
        assertRefused("PKIX path validation failed", context(ours.resolve("clients/tui-laptop.p12"), theirs));
    }

    @Test
    void eachCertificateIsRefusedForTheOtherPurpose() throws Exception {
        X509TrustManager trust = trustManager(ours);
        X509Certificate ca = Fixture.cert(ours.resolve("ca.pem"));
        X509Certificate[] server = {Fixture.cert(ours.resolve("server.pem")), ca};
        X509Certificate[] client = {Fixture.cert(ours.resolve("clients/tui-laptop.pem")), ca};
        trust.checkServerTrusted(server, "ECDHE_ECDSA");
        trust.checkClientTrusted(client, "EC");
        assertThrows(CertificateException.class, () -> trust.checkClientTrusted(server, "EC"));
        assertThrows(CertificateException.class, () -> trust.checkServerTrusted(client, "ECDHE_ECDSA"));
    }

    private void assertRefused(String reason, SSLContext client) {
        SSLHandshakeException e = assertThrows(SSLHandshakeException.class, () -> exchange(client));
        assertTrue(e.getMessage().contains(reason), e.getMessage());
    }

    /** Starts a server from {@code server.p12} and {@code ca.pem}, sends 41, expects 42; returns the client's subject. */
    private String exchange(SSLContext client) throws Exception {
        SSLContext serverContext = context(ours.resolve("server.p12"), ours);
        try (SSLServerSocket listener = (SSLServerSocket) serverContext.getServerSocketFactory()
                        .createServerSocket(0, 1, InetAddress.getLoopbackAddress());
                ExecutorService executor = Executors.newSingleThreadExecutor()) {
            listener.setNeedClientAuth(true);
            listener.setEnabledProtocols(TLS13);
            Future<String> served = executor.submit(() -> {
                try (SSLSocket socket = (SSLSocket) listener.accept()) {
                    socket.setSoTimeout(5000);
                    int b = socket.getInputStream().read();
                    socket.getOutputStream().write(b + 1);
                    socket.getOutputStream().flush();
                    return ((X509Certificate) socket.getSession().getPeerCertificates()[0])
                            .getSubjectX500Principal().getName();
                }
            });
            int port = listener.getLocalPort();
            Socket raw = new Socket(InetAddress.getLoopbackAddress(), port);
            try (SSLSocket socket = (SSLSocket) client.getSocketFactory().createSocket(raw, "localhost", port, true)) {
                SSLParameters params = socket.getSSLParameters();
                params.setProtocols(TLS13);
                params.setEndpointIdentificationAlgorithm("HTTPS");
                socket.setSSLParameters(params);
                socket.setSoTimeout(5000);
                socket.startHandshake();
                socket.getOutputStream().write(41);
                socket.getOutputStream().flush();
                InputStream in = socket.getInputStream();
                int reply = in.read();
                if (reply != 42) {
                    throw new EOFException("reply " + reply);
                }
            }
            return served.get(10, TimeUnit.SECONDS);
        }
    }

    private static SSLContext context(Path p12, Path trusted) throws Exception {
        KeyManagerFactory keys = null;
        if (p12 != null) {
            keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            keys.init(Fixture.p12(p12), PkiFolder.PASSWORD.toCharArray());
        }
        SSLContext context = SSLContext.getInstance("TLSv1.3");
        context.init(keys == null ? null : keys.getKeyManagers(), trustFactory(trusted).getTrustManagers(), null);
        return context;
    }

    private static X509TrustManager trustManager(Path trusted) throws Exception {
        return (X509TrustManager) trustFactory(trusted).getTrustManagers()[0];
    }

    private static TrustManagerFactory trustFactory(Path trusted) throws Exception {
        KeyStore anchors = KeyStore.getInstance("PKCS12");
        anchors.load(null, null);
        anchors.setCertificateEntry("ca", Fixture.cert(trusted.resolve("ca.pem")));
        TrustManagerFactory factory = TrustManagerFactory.getInstance("PKIX");
        factory.init(anchors);
        return factory;
    }
}
