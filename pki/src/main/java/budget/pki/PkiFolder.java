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
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.StringWriter;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.List;
import java.util.Set;
import org.bouncycastle.util.io.pem.PemObject;
import org.bouncycastle.util.io.pem.PemReader;
import org.bouncycastle.util.io.pem.PemWriter;

/** The PKI folder of 06 §1: its paths, the git-tree guard, and atomic writes with owner-only modes. */
public final class PkiFolder {
    /** Protects nothing; iOS will not import a PKCS#12 file with an empty password (06 §1). */
    public static final String PASSWORD = "budget";

    static final Set<PosixFilePermission> DIR_MODE = PosixFilePermissions.fromString("rwx------");
    static final Set<PosixFilePermission> FILE_MODE = PosixFilePermissions.fromString("rw-------");

    private final Path dir;

    public PkiFolder(Path dir) {
        this.dir = dir.toAbsolutePath().normalize();
    }

    public Path dir() {
        return dir;
    }

    public Path config() {
        return dir.resolve(PkiConfig.FILE);
    }

    public Path caP12() {
        return dir.resolve("ca.p12");
    }

    public Path caPem() {
        return dir.resolve("ca.pem");
    }

    public Path serverP12() {
        return dir.resolve("server.p12");
    }

    public Path serverPem() {
        return dir.resolve("server.pem");
    }

    public Path clients() {
        return dir.resolve("clients");
    }

    public Path clientP12(String name) {
        return clients().resolve(name + ".p12");
    }

    public Path clientPem(String name) {
        return clients().resolve(name + ".pem");
    }

    public Path clientKeyPem(String name) {
        return clients().resolve(name + ".key.pem");
    }

    /**
     * Walks up from the real path of the folder, or of its nearest existing parent, looking for {@code .git};
     * then does the same from the path as given, so a link into or out of a repository is refused either way.
     */
    public void refuseInsideGitTree() throws PkiException, IOException {
        Path existing = dir;
        while (!Files.exists(existing)) {
            existing = existing.getParent();
        }
        for (Path start : List.of(existing.toRealPath(), dir)) {
            for (Path p = start; p != null; p = p.getParent()) {
                if (Files.exists(p.resolve(".git"), LinkOption.NOFOLLOW_LINKS)) {
                    throw new PkiException(
                            dir + " is inside the git working tree at " + p + "; use a folder outside any repository");
                }
            }
        }
    }

    public void makeDir(Path folder) throws IOException {
        Files.createDirectories(folder, PosixFilePermissions.asFileAttribute(DIR_MODE));
        Files.setPosixFilePermissions(folder, DIR_MODE);
    }

    public void write(Path target, byte[] content) throws IOException {
        Path tmp = Files.createTempFile(target.getParent(), "." + target.getFileName() + ".", ".tmp",
                PosixFilePermissions.asFileAttribute(FILE_MODE));
        try {
            try (FileChannel channel = FileChannel.open(tmp, StandardOpenOption.WRITE)) {
                ByteBuffer buffer = ByteBuffer.wrap(content);
                while (buffer.hasRemaining()) {
                    channel.write(buffer);
                }
                channel.force(true);
            }
            Files.setPosixFilePermissions(tmp, FILE_MODE);
            Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    public void writeP12(Path target, String alias, PrivateKey key, X509Certificate... chain)
            throws IOException, GeneralSecurityException {
        KeyStore store = KeyStore.getInstance("PKCS12");
        store.load(null, null);
        store.setKeyEntry(alias, key, PASSWORD.toCharArray(), chain);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        store.store(out, PASSWORD.toCharArray());
        write(target, out.toByteArray());
    }

    public void writeCertPem(Path target, X509Certificate cert) throws IOException, GeneralSecurityException {
        write(target, pem("CERTIFICATE", cert.getEncoded()));
    }

    /** Unencrypted PKCS#8: the JDK encodes EC private keys that way. */
    public void writeKeyPem(Path target, PrivateKey key) throws IOException {
        write(target, pem("PRIVATE KEY", key.getEncoded()));
    }

    public Issued readCa() throws IOException, GeneralSecurityException, PkiException {
        if (!Files.exists(caP12())) {
            throw new PkiException("no CA in " + dir + "; run pki init first");
        }
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (var in = Files.newInputStream(caP12())) {
            store.load(in, PASSWORD.toCharArray());
        }
        return new Issued((PrivateKey) store.getKey("ca", PASSWORD.toCharArray()), (X509Certificate) store.getCertificate("ca"));
    }

    public static X509Certificate readCertPem(Path file) throws IOException, GeneralSecurityException {
        try (PemReader reader = new PemReader(Files.newBufferedReader(file, StandardCharsets.US_ASCII))) {
            PemObject object = reader.readPemObject();
            if (object == null || !object.getType().equals("CERTIFICATE")) {
                throw new IOException("no certificate in " + file);
            }
            return (X509Certificate) CertificateFactory.getInstance("X.509")
                    .generateCertificate(new ByteArrayInputStream(object.getContent()));
        }
    }

    private static byte[] pem(String type, byte[] der) throws IOException {
        StringWriter text = new StringWriter();
        try (PemWriter writer = new PemWriter(text)) {
            writer.writeObject(new PemObject(type, der));
        }
        return text.toString().getBytes(StandardCharsets.US_ASCII);
    }
}
