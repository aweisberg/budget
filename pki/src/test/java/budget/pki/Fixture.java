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

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

/** Test PKI folders with invented names, always under a JUnit temporary folder. */
final class Fixture {
    static final String CONFIG = """
            server:
              names: [core-mac.local, dev-mac.local, localhost]
              ips: [192.168.1.20]
              port: 8443
            clients: [tui-laptop, ios-phone]
            """;
    static final Instant NOW = Instant.parse("2026-03-14T15:09:26Z");

    private Fixture() {}

    static Clock clock(Instant at) {
        return Clock.fixed(at, ZoneOffset.UTC);
    }

    /** A fixed clock at the real time, for the JDK's TLS checks, which always use the real time. */
    static Clock realNow() {
        return clock(Instant.now().truncatedTo(ChronoUnit.SECONDS));
    }

    static Pki pki(Path dir, Clock clock) {
        return new Pki(dir, clock, new SecureRandom());
    }

    /** A folder with the test pki.yaml, a CA, a server certificate and a {@code tui-laptop} client. */
    static Pki full(Path dir, Clock clock) throws Exception {
        writeConfig(dir, CONFIG);
        Pki pki = pki(dir, clock);
        pki.init();
        pki.issueServer();
        pki.issueClient("tui-laptop");
        return pki;
    }

    static void writeConfig(Path dir, String text) throws Exception {
        Files.createDirectories(dir);
        Path file = dir.resolve(PkiConfig.FILE);
        Files.deleteIfExists(file);
        Files.createFile(file, PosixFilePermissions.asFileAttribute(PkiFolder.FILE_MODE));
        Files.writeString(file, text, StandardCharsets.UTF_8);
    }

    static X509Certificate cert(Path pem) throws Exception {
        return PkiFolder.readCertPem(pem);
    }

    static KeyStore p12(Path file) throws Exception {
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(file)) {
            store.load(in, PkiFolder.PASSWORD.toCharArray());
        }
        return store;
    }
}
