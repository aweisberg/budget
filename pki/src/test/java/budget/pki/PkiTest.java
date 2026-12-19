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

import static budget.pki.Fixture.NOW;
import static budget.pki.Fixture.cert;
import static budget.pki.Fixture.clock;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.CertPathValidator;
import java.security.cert.CertPathValidatorException;
import java.security.cert.CertificateFactory;
import java.security.cert.PKIXParameters;
import java.security.cert.TrustAnchor;
import java.security.cert.X509Certificate;
import java.security.interfaces.ECPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.bouncycastle.asn1.ASN1GeneralizedTime;
import org.bouncycastle.asn1.ASN1UTCTime;
import org.bouncycastle.asn1.x509.AuthorityKeyIdentifier;
import org.bouncycastle.asn1.x509.Certificate;
import org.bouncycastle.asn1.x509.SubjectKeyIdentifier;
import org.bouncycastle.cert.jcajce.JcaX509ExtensionUtils;
import org.bouncycastle.util.io.pem.PemReader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PkiTest {
    static final String BASIC = "2.5.29.19";
    static final String KEY_USAGE = "2.5.29.15";
    static final String EXT_KEY_USAGE = "2.5.29.37";
    static final String SAN = "2.5.29.17";
    static final String SKI = "2.5.29.14";
    static final String AKI = "2.5.29.35";
    static final String SERVER_AUTH = "1.3.6.1.5.5.7.3.1";
    static final String CLIENT_AUTH = "1.3.6.1.5.5.7.3.2";
    static final Instant NOT_BEFORE = NOW.minus(Duration.ofHours(1));

    @TempDir
    Path tmp;

    @Test
    void testFoldersAreOutsideTheRepo() throws Exception {
        Path repo = Path.of(System.getProperty("budget.repo.root")).toRealPath();
        assertFalse(tmp.toRealPath().startsWith(repo), tmp + " is inside " + repo);
    }

    @Test
    void caIsAsSpecified() throws Exception {
        Path dir = tmp.resolve("pki");
        Fixture.pki(dir, clock(NOW)).init();
        X509Certificate ca = cert(dir.resolve("ca.pem"));
        common(ca, "CN=Budget Private CA", Instant.parse("2126-03-14T14:09:26Z"));
        assertEquals(ca.getSubjectX500Principal(), ca.getIssuerX500Principal());
        ca.verify(ca.getPublicKey());
        assertEquals(Set.of(BASIC, KEY_USAGE), ca.getCriticalExtensionOIDs());
        assertEquals(Set.of(SKI), ca.getNonCriticalExtensionOIDs());
        assertEquals(0, ca.getBasicConstraints());
        assertEquals(Set.of(5, 6), keyUsage(ca));
        assertArrayEquals(keyId(ca), ski(ca));

        KeyStore p12 = Fixture.p12(dir.resolve("ca.p12"));
        assertEquals(List.of("ca"), java.util.Collections.list(p12.aliases()));
        assertEquals(ca, p12.getCertificate("ca"));
        assertInstanceOf(PrivateKey.class, p12.getKey("ca", PkiFolder.PASSWORD.toCharArray()));
        assertEquals(Pki.STARTER_CONFIG, Files.readString(dir.resolve("pki.yaml")));
    }

    @Test
    void serverIsAsSpecifiedAndVerifies() throws Exception {
        Path dir = tmp.resolve("pki");
        Fixture.full(dir, clock(NOW));
        X509Certificate ca = cert(dir.resolve("ca.pem"));
        X509Certificate server = cert(dir.resolve("server.pem"));
        common(server, "CN=budget-core", NOT_BEFORE.plus(Duration.ofDays(825)));
        leaf(server, ca, SERVER_AUTH);
        assertEquals(Set.of(BASIC, KEY_USAGE), server.getCriticalExtensionOIDs());
        assertEquals(Set.of(EXT_KEY_USAGE, SAN, SKI, AKI), server.getNonCriticalExtensionOIDs());
        assertEquals(List.of(List.of(2, "core-mac.local"), List.of(2, "dev-mac.local"), List.of(2, "localhost"),
                List.of(7, "192.168.1.20")), san(server));

        KeyStore p12 = Fixture.p12(dir.resolve("server.p12"));
        assertEquals(List.of(server, ca), List.of(p12.getCertificateChain("server")));
        assertInstanceOf(PrivateKey.class, p12.getKey("server", PkiFolder.PASSWORD.toCharArray()));
    }

    @Test
    void clientIsAsSpecifiedAndVerifies() throws Exception {
        Path dir = tmp.resolve("pki");
        Fixture.full(dir, clock(NOW));
        X509Certificate ca = cert(dir.resolve("ca.pem"));
        X509Certificate client = cert(dir.resolve("clients/tui-laptop.pem"));
        common(client, "CN=tui-laptop", Instant.parse("2126-03-14T14:09:26Z"));
        leaf(client, ca, CLIENT_AUTH);
        assertEquals(Set.of(BASIC, KEY_USAGE), client.getCriticalExtensionOIDs());
        assertEquals(Set.of(EXT_KEY_USAGE, SKI, AKI), client.getNonCriticalExtensionOIDs());

        KeyStore p12 = Fixture.p12(dir.resolve("clients/tui-laptop.p12"));
        assertEquals(List.of(client, ca), List.of(p12.getCertificateChain("tui-laptop")));
        PrivateKey key = (PrivateKey) p12.getKey("tui-laptop", PkiFolder.PASSWORD.toCharArray());
        try (PemReader reader = new PemReader(Files.newBufferedReader(dir.resolve("clients/tui-laptop.key.pem")))) {
            var pem = reader.readPemObject();
            assertEquals("PRIVATE KEY", pem.getType());
            assertEquals("PKCS#8", key.getFormat());
            assertArrayEquals(key.getEncoded(), pem.getContent());
            java.security.KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(pem.getContent()));
        }
    }

    @Test
    void lifetimesAreClippedToTheCa() throws Exception {
        Path dir = tmp.resolve("pki");
        Fixture.full(dir, clock(NOW));
        Instant caEnd = cert(dir.resolve("ca.pem")).getNotAfter().toInstant();
        Instant late = NOW.plus(Duration.ofDays(365 * 99 + 300));
        Pki pki = Fixture.pki(dir, clock(late));
        pki.issueServer();
        pki.issueClient("ios-phone");
        assertEquals(caEnd, cert(dir.resolve("server.pem")).getNotAfter().toInstant());
        assertEquals(caEnd, cert(dir.resolve("clients/ios-phone.pem")).getNotAfter().toInstant());
        validate(cert(dir.resolve("clients/ios-phone.pem")), cert(dir.resolve("ca.pem")), late);

        PkiException expired = assertThrows(PkiException.class,
                () -> Fixture.pki(dir, clock(caEnd.plusSeconds(1))).issueServer());
        assertTrue(expired.getMessage().startsWith("the CA expired on "), expired.getMessage());
    }

    @Test
    void renewalKeepsTheCaAndItsClients() throws Exception {
        Path dir = tmp.resolve("pki");
        Pki pki = Fixture.full(dir, clock(NOW));
        byte[] caPem = Files.readAllBytes(dir.resolve("ca.pem"));
        X509Certificate first = cert(dir.resolve("server.pem"));
        pki.issueServer();
        X509Certificate second = cert(dir.resolve("server.pem"));
        assertNotEquals(first.getSerialNumber(), second.getSerialNumber());
        assertNotEquals(first.getPublicKey(), second.getPublicKey());
        assertArrayEquals(caPem, Files.readAllBytes(dir.resolve("ca.pem")));
        X509Certificate ca = cert(dir.resolve("ca.pem"));
        validate(second, ca, NOW);
        validate(cert(dir.resolve("clients/tui-laptop.pem")), ca, NOW);
    }

    @Test
    void aCertificateFromAnotherCaDoesNotVerify() throws Exception {
        Fixture.full(tmp.resolve("a"), clock(NOW));
        Fixture.full(tmp.resolve("b"), clock(NOW));
        assertThrows(CertPathValidatorException.class, () -> validate(
                cert(tmp.resolve("b/clients/tui-laptop.pem")), cert(tmp.resolve("a/ca.pem")), NOW));
    }

    @Test
    void refusals() throws Exception {
        Path dir = tmp.resolve("pki");
        Pki pki = Fixture.full(dir, clock(NOW));
        Set<String> before = tree(dir);
        assertRefused("a CA already exists in " + dir + "; init never replaces it", pki::init);
        assertRefused("client ipad is not listed in " + dir.resolve("pki.yaml"), () -> pki.issueClient("ipad"));
        assertRefused("'Tui_Laptop' is not a client name ([a-z0-9-]{1,40})", () -> pki.issueClient("Tui_Laptop"));
        assertRefused("'../x' is not a client name ([a-z0-9-]{1,40})", () -> pki.issueClient("../x"));
        assertRefused("client tui-laptop already has a certificate; remove its files to reissue",
                () -> pki.issueClient("tui-laptop"));
        Files.delete(dir.resolve("clients/tui-laptop.p12"));
        assertRefused("client tui-laptop already has a certificate; remove its files to reissue",
                () -> pki.issueClient("tui-laptop"));
        Fixture.writeConfig(dir, "server:\n  names: [bad_name]\n");
        assertRefused("pki.yaml: server.names: 'bad_name' is not a host name", pki::issueServer);
        before.remove("clients/tui-laptop.p12");
        assertEquals(before, tree(dir));
    }

    @Test
    void issuingNeedsACaAndAConfig() throws Exception {
        Path dir = tmp.resolve("pki");
        Pki pki = Fixture.pki(dir, clock(NOW));
        assertRefused("no pki.yaml at " + dir.resolve("pki.yaml"), pki::issueServer);
        assertRefused("no CA in " + dir + "; run pki init first", pki::show);
        Fixture.writeConfig(dir, Fixture.CONFIG);
        assertRefused("no CA in " + dir + "; run pki init first", pki::issueServer);
        assertRefused("no CA in " + dir + "; run pki init first", () -> pki.issueClient("tui-laptop"));
        assertEquals(Set.of("pki.yaml"), tree(dir));
    }

    @Test
    void everyCommandRefusesAFolderInsideAGitTree() throws Exception {
        Path repo = tmp.resolve("repo");
        Files.createDirectories(repo.resolve(".git"));
        Path existing = tmp.resolve("elsewhere/pki");
        Fixture.full(existing, clock(NOW));
        Files.createDirectories(repo.resolve("a"));
        Files.createSymbolicLink(repo.resolve("a/link"), existing);
        Fixture.full(tmp.resolve("ok"), clock(NOW));
        Files.createSymbolicLink(tmp.resolve("ok/inside"), repo.resolve("a"));

        for (Path dir : List.of(repo.resolve("new/pki"), repo.resolve("a/link"), tmp.resolve("ok/inside/x"))) {
            Pki pki = Fixture.pki(dir, clock(NOW));
            for (Command command : List.<Command>of(pki::init, pki::issueServer, () -> pki.issueClient("ios-phone"),
                    pki::show)) {
                PkiException e = assertThrows(PkiException.class, command::run);
                assertTrue(e.getMessage().startsWith(dir.toAbsolutePath() + " is inside the git working tree at "),
                        e.getMessage());
            }
        }
        assertEquals(Set.of(".git", "a", "a/link"), tree(repo));
    }

    @Test
    void foldersAre0700FilesAre0600AndNoTemporaryFileIsLeft() throws Exception {
        Path dir = tmp.resolve("parent/pki");
        Pki pki = Fixture.pki(dir, clock(NOW));
        pki.init();
        Fixture.writeConfig(dir, Fixture.CONFIG);
        pki.issueServer();
        pki.issueServer();
        pki.issueClient("tui-laptop");
        pki.issueClient("ios-phone");
        assertEquals(new TreeSet<>(Set.of("pki.yaml", "ca.p12", "ca.pem", "server.p12", "server.pem", "clients",
                "clients/tui-laptop.p12", "clients/tui-laptop.pem", "clients/tui-laptop.key.pem",
                "clients/ios-phone.p12", "clients/ios-phone.pem", "clients/ios-phone.key.pem")), tree(dir));
        assertEquals(PkiFolder.DIR_MODE, Files.getPosixFilePermissions(dir));
        assertEquals(PkiFolder.DIR_MODE, Files.getPosixFilePermissions(dir.getParent()));
        try (Stream<Path> all = Files.walk(dir)) {
            for (Path p : all.toList()) {
                assertEquals(Files.isDirectory(p) ? PkiFolder.DIR_MODE : PkiFolder.FILE_MODE,
                        Files.getPosixFilePermissions(p), p.toString());
            }
        }
    }

    @Test
    void showListsCertificatesWithoutKeyMaterial() throws Exception {
        Path dir = tmp.resolve("pki");
        Pki pki = Fixture.full(dir, clock(NOW));
        pki.issueClient("ios-phone");
        List<String> lines = pki.show();
        assertEquals(5, lines.size(), String.join("\n", lines));
        assertLine(lines.get(0), "ca.pem", "CN=Budget Private CA", dir.resolve("ca.pem"), "2126-03-14",
                "99 years 364 days");
        assertLine(lines.get(1), "server.pem", "CN=budget-core", dir.resolve("server.pem"),
                LocalDate.of(2026, 3, 14).plusDays(825).toString(), "824 days");
        assertLine(lines.get(2), "clients/ios-phone.pem", "CN=ios-phone", dir.resolve("clients/ios-phone.pem"),
                "2126-03-14", "99 years 364 days");
        assertLine(lines.get(3), "clients/tui-laptop.pem", "CN=tui-laptop", dir.resolve("clients/tui-laptop.pem"),
                "2126-03-14", "99 years 364 days");
        assertEquals("server names: core-mac.local, dev-mac.local, localhost, 192.168.1.20", lines.get(4));
        for (String line : lines) {
            assertFalse(line.contains("-----") || line.contains("PRIVATE") || line.matches(".*[A-Za-z0-9+/=]{24,}.*"),
                    line);
        }
        List<String> later = Fixture.pki(dir, clock(NOW.plus(Duration.ofDays(100)))).show();
        assertTrue(later.get(1).endsWith("  724 days left"), later.get(1));
        List<String> expired = Fixture.pki(dir, clock(NOW.plus(Duration.ofDays(900)))).show();
        assertTrue(expired.get(1).endsWith("  expired"), expired.get(1));
        // Days are counted once they are as few as a server's certificate has, and years until then.
        Instant caEnd = cert(dir.resolve("ca.pem")).getNotAfter().toInstant();
        List<String> left = new ArrayList<>();
        for (Duration before : List.of(Duration.ofDays(826), Duration.ofDays(825), Duration.ofSeconds(1),
                Duration.ZERO)) {
            String line = Fixture.pki(dir, clock(caEnd.minus(before))).show().get(0);
            left.add(line.substring(line.lastIndexOf("  ") + 2));
        }
        assertEquals(List.of("2 years 95 days left", "825 days left", "0 days left", "expired"), left);
    }

    interface Command {
        void run() throws Exception;
    }

    static void assertRefused(String message, Command command) {
        assertEquals(message, assertThrows(PkiException.class, command::run).getMessage());
    }

    static void assertLine(String line, String file, String subject, Path pem, String notAfter, String left)
            throws Exception {
        String serial = cert(pem).getSerialNumber().toString(16).substring(0, 8);
        assertEquals(String.format(Locale.ROOT, "%-24s %-22s serial %s  not after %s  %s left",
                file, subject, serial, notAfter, left), line);
    }

    static void common(X509Certificate cert, String subject, Instant notAfter) throws Exception {
        assertEquals(subject, cert.getSubjectX500Principal().getName());
        assertEquals(3, cert.getVersion());
        assertEquals("SHA256withECDSA", cert.getSigAlgName());
        ECPublicKey key = assertInstanceOf(ECPublicKey.class, cert.getPublicKey());
        assertTrue(key.getParams().toString().startsWith("secp256r1"), key.getParams().toString());
        assertEquals(1, cert.getSerialNumber().signum());
        assertEquals(128, cert.getSerialNumber().bitLength());
        assertEquals(Date.from(NOT_BEFORE), cert.getNotBefore());
        assertEquals(Date.from(notAfter), cert.getNotAfter());
        // RFC 5280 §4.1.2.5: a date through 2049 is a UTCTime, and one from 2050 on a GeneralizedTime.
        Certificate read = Certificate.getInstance(cert.getEncoded());
        assertInstanceOf(ASN1UTCTime.class, read.getStartDate().toASN1Primitive());
        Class<?> written = notAfter.isBefore(Instant.parse("2050-01-01T00:00:00Z")) ? ASN1UTCTime.class
                : ASN1GeneralizedTime.class;
        assertInstanceOf(written, read.getEndDate().toASN1Primitive());
    }

    static void leaf(X509Certificate leaf, X509Certificate ca, String purpose) throws Exception {
        assertEquals(ca.getSubjectX500Principal(), leaf.getIssuerX500Principal());
        assertEquals(-1, leaf.getBasicConstraints());
        assertEquals(Set.of(0), keyUsage(leaf));
        assertEquals(List.of(purpose), leaf.getExtendedKeyUsage());
        assertArrayEquals(keyId(leaf), ski(leaf));
        AuthorityKeyIdentifier aki = AuthorityKeyIdentifier.getInstance(
                JcaX509ExtensionUtils.parseExtensionValue(leaf.getExtensionValue(AKI)));
        assertArrayEquals(ski(ca), aki.getKeyIdentifierObject().getOctets());
        assertNull(aki.getAuthorityCertIssuer());
        validate(leaf, ca, NOW);
    }

    /** The JDK's PKIX validator with the CA as the only trust anchor, at the given date. */
    static void validate(X509Certificate leaf, X509Certificate ca, Instant at) throws Exception {
        PKIXParameters params = new PKIXParameters(Set.of(new TrustAnchor(ca, null)));
        params.setRevocationEnabled(false);
        params.setDate(Date.from(at));
        CertPathValidator.getInstance("PKIX")
                .validate(CertificateFactory.getInstance("X.509").generateCertPath(List.of(leaf)), params);
    }

    static Set<Integer> keyUsage(X509Certificate cert) {
        boolean[] bits = cert.getKeyUsage();
        return IntStream.range(0, bits.length).filter(i -> bits[i]).boxed().collect(Collectors.toSet());
    }

    static byte[] ski(X509Certificate cert) throws Exception {
        return SubjectKeyIdentifier.getInstance(JcaX509ExtensionUtils.parseExtensionValue(cert.getExtensionValue(SKI)))
                .getKeyIdentifier();
    }

    static byte[] keyId(X509Certificate cert) throws Exception {
        return new JcaX509ExtensionUtils().createSubjectKeyIdentifier(cert.getPublicKey()).getKeyIdentifier();
    }

    static List<List<?>> san(X509Certificate cert) throws Exception {
        Collection<List<?>> names = cert.getSubjectAlternativeNames();
        return new ArrayList<>(names);
    }

    static Set<String> tree(Path dir) throws Exception {
        Set<String> names = new TreeSet<>();
        try (Stream<Path> all = Files.walk(dir)) {
            all.filter(p -> !p.equals(dir)).forEach(p -> names.add(dir.relativize(p).toString()));
        }
        return names;
    }
}
