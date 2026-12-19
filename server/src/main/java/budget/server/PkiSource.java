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

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Collections;

/**
 * The CA certificate and the server's key and chain (06 §1): baked into the jar as {@code /pki/ca.pem} and
 * {@code /pki/server.p12}, or read from a PKI folder. The {@code .p12} password is the fixed {@code budget}.
 */
public sealed interface PkiSource permits PkiSource.Baked, PkiSource.Directory {
    String CA_PEM = "ca.pem";
    String SERVER_P12 = "server.p12";
    String PASSWORD = "budget";

    X509Certificate ca();

    KeyStore.PrivateKeyEntry server();

    default X509Certificate serverCertificate() {
        return (X509Certificate) server().getCertificate();
    }

    record Baked(X509Certificate ca, KeyStore.PrivateKeyEntry server) implements PkiSource {
        public static Baked load() throws StartupException {
            try (InputStream ca = PkiSource.class.getResourceAsStream("/pki/" + CA_PEM);
                    InputStream p12 = PkiSource.class.getResourceAsStream("/pki/" + SERVER_P12)) {
                if (ca == null || p12 == null) {
                    throw new StartupException("this build has no certificates baked in: build the core with "
                            + "scripts/build-dist, or pass --pki-dir <folder> to read them from a PKI folder");
                }
                return new Baked(readCa(ca, "the baked " + CA_PEM), readServer(p12, "the baked " + SERVER_P12));
            } catch (IOException e) {
                throw new StartupException("cannot read the baked certificates: " + e.getMessage(), e);
            } catch (IllegalArgumentException e) {
                throw new StartupException(e.getMessage(), e);
            }
        }

        public Baked {
            check(ca, server, "the baked " + SERVER_P12);
        }
    }

    record Directory(Path dir, X509Certificate ca, KeyStore.PrivateKeyEntry server) implements PkiSource {
        public static Directory load(Path dir) throws StartupException {
            Path caFile = dir.resolve(CA_PEM);
            Path p12File = dir.resolve(SERVER_P12);
            try (InputStream ca = Files.newInputStream(caFile); InputStream p12 = Files.newInputStream(p12File)) {
                return new Directory(dir, readCa(ca, caFile.toString()), readServer(p12, p12File.toString()));
            } catch (NoSuchFileException e) {
                throw new StartupException(e.getFile() + " does not exist; the PKI folder needs " + CA_PEM + " and "
                        + SERVER_P12 + " (scripts/pki init, then issue-server)", e);
            } catch (IOException e) {
                throw new StartupException("cannot read the PKI folder " + dir + ": " + e.getMessage(), e);
            } catch (IllegalArgumentException e) {
                throw new StartupException(e.getMessage(), e);
            }
        }

        public Directory {
            check(ca, server, dir.resolve(SERVER_P12).toString());
        }
    }

    private static X509Certificate readCa(InputStream in, String where) throws StartupException {
        try {
            return (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(in);
        } catch (GeneralSecurityException | ClassCastException e) {
            throw new StartupException(where + " is not a PEM certificate", e);
        }
    }

    private static KeyStore.PrivateKeyEntry readServer(InputStream in, String where) throws StartupException {
        try {
            KeyStore store = KeyStore.getInstance("PKCS12");
            store.load(in, PASSWORD.toCharArray());
            for (String alias : Collections.list(store.aliases())) {
                if (store.isKeyEntry(alias)) {
                    Certificate[] chain = store.getCertificateChain(alias);
                    PrivateKey key = (PrivateKey) store.getKey(alias, PASSWORD.toCharArray());
                    return new KeyStore.PrivateKeyEntry(key, chain);
                }
            }
            throw new StartupException(where + " holds no key");
        } catch (IOException | GeneralSecurityException | RuntimeException e) {
            throw new StartupException(where + " is not a PKCS#12 file with the password '" + PASSWORD + "'", e);
        }
    }

    /** Refuses a server certificate the CA did not sign. */
    private static void check(X509Certificate ca, KeyStore.PrivateKeyEntry server, String where) {
        try {
            ((X509Certificate) server.getCertificate()).verify(ca.getPublicKey());
        } catch (GeneralSecurityException | ClassCastException e) {
            throw new IllegalArgumentException(where + " was not issued by the CA in " + CA_PEM, e);
        }
    }
}
