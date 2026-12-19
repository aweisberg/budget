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

import budget.pki.Certificates.Issued;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/** The four commands. Each checks the git-tree guard and its inputs before it creates anything. */
public final class Pki {
    static final String STARTER_CONFIG = """
            # Inputs for the pki tool (docs/design/06-security.md section 1).
            # server.names: every name clients use to reach the core; ips is optional.
            server:
              names: [localhost]
              port: 8443
            clients: []
            """;

    private final PkiFolder folder;
    private final Clock clock;
    private final Certificates certificates;

    public Pki(Path dir, Clock clock, SecureRandom random) {
        this.folder = new PkiFolder(dir);
        this.clock = clock;
        this.certificates = new Certificates(clock, random);
    }

    public void init() throws PkiException, IOException, GeneralSecurityException {
        folder.refuseInsideGitTree();
        if (Files.exists(folder.caP12()) || Files.exists(folder.caPem())) {
            throw new PkiException("a CA already exists in " + folder.dir() + "; init never replaces it");
        }
        folder.makeDir(folder.dir());
        if (!Files.exists(folder.config())) {
            folder.write(folder.config(), STARTER_CONFIG.getBytes(StandardCharsets.UTF_8));
        }
        Issued ca = certificates.ca();
        folder.writeP12(folder.caP12(), "ca", ca.key(), ca.cert());
        folder.writeCertPem(folder.caPem(), ca.cert());
    }

    /** Replaces an existing server certificate: that is renewal. */
    public void issueServer() throws PkiException, IOException, GeneralSecurityException {
        folder.refuseInsideGitTree();
        PkiConfig config = PkiConfig.read(folder.config());
        Issued ca = folder.readCa();
        Issued server = certificates.server(ca, config.names(), config.ips());
        folder.writeP12(folder.serverP12(), "server", server.key(), server.cert(), ca.cert());
        folder.writeCertPem(folder.serverPem(), server.cert());
    }

    public void issueClient(String name) throws PkiException, IOException, GeneralSecurityException {
        folder.refuseInsideGitTree();
        if (!PkiConfig.isClientName(name)) {
            throw new PkiException("'" + name + "' is not a client name ([a-z0-9-]{1,40})");
        }
        PkiConfig config = PkiConfig.read(folder.config());
        if (!config.clients().contains(name)) {
            throw new PkiException("client " + name + " is not listed in " + folder.config());
        }
        for (Path p : List.of(folder.clientP12(name), folder.clientPem(name), folder.clientKeyPem(name))) {
            if (Files.exists(p)) {
                throw new PkiException("client " + name + " already has a certificate; remove its files to reissue");
            }
        }
        Issued ca = folder.readCa();
        Issued client = certificates.client(ca, name);
        folder.makeDir(folder.clients());
        folder.writeP12(folder.clientP12(name), name, client.key(), client.cert(), ca.cert());
        folder.writeCertPem(folder.clientPem(name), client.cert());
        folder.writeKeyPem(folder.clientKeyPem(name), client.key());
    }

    /** One line per certificate, then the server's names. Reads only the certificate PEM files. */
    public List<String> show() throws PkiException, IOException, GeneralSecurityException {
        folder.refuseInsideGitTree();
        if (!Files.exists(folder.caPem())) {
            throw new PkiException("no CA in " + folder.dir() + "; run pki init first");
        }
        List<Path> files = new ArrayList<>(List.of(folder.caPem()));
        if (Files.exists(folder.serverPem())) {
            files.add(folder.serverPem());
        }
        if (Files.isDirectory(folder.clients())) {
            try (Stream<Path> list = Files.list(folder.clients())) {
                list.filter(p -> p.toString().endsWith(".pem") && !p.toString().endsWith(".key.pem"))
                        .sorted()
                        .forEach(files::add);
            }
        }
        List<String> lines = new ArrayList<>();
        for (Path file : files) {
            lines.add(line(folder.dir().relativize(file).toString(), PkiFolder.readCertPem(file)));
        }
        if (Files.exists(folder.serverPem())) {
            lines.add("server names: " + String.join(", ", names(PkiFolder.readCertPem(folder.serverPem()))));
        }
        return lines;
    }

    private String line(String file, X509Certificate cert) {
        ZonedDateTime notAfter = cert.getNotAfter().toInstant().atZone(ZoneOffset.UTC);
        String serial = cert.getSerialNumber().toString(16);
        return String.format(Locale.ROOT, "%-24s %-22s serial %s  not after %s  %s",
                file,
                cert.getSubjectX500Principal().getName(),
                serial.substring(0, Math.min(8, serial.length())),
                notAfter.toLocalDate(),
                left(clock.instant().atZone(ZoneOffset.UTC), notAfter));
    }

    /**
     * What is left of a certificate: whole days while they are no more than a server's certificate can have,
     * which is when they are counted; whole years and the days over beyond that.
     */
    private static String left(ZonedDateTime now, ZonedDateTime notAfter) {
        if (!notAfter.isAfter(now)) {
            return "expired";
        }
        long days = ChronoUnit.DAYS.between(now, notAfter);
        if (days <= Certificates.SERVER_LIFETIME.getDays()) {
            return days + " days left";
        }
        long years = ChronoUnit.YEARS.between(now, notAfter);
        return years + " years " + ChronoUnit.DAYS.between(now.plusYears(years), notAfter) + " days left";
    }

    private static List<String> names(X509Certificate cert) throws GeneralSecurityException {
        Collection<List<?>> alt = cert.getSubjectAlternativeNames();
        return alt == null ? List.of() : alt.stream().map(entry -> String.valueOf(entry.get(1))).toList();
    }
}
