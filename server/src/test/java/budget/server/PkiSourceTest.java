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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PkiSourceTest {
    @TempDir
    static Path tmp;

    private static TestPki pki;

    @BeforeAll
    static void issue() throws Exception {
        pki = new TestPki(tmp);
    }

    @Test
    void aFolderGivesTheCaAndTheServerKeyAndChain() throws Exception {
        PkiSource source = PkiSource.Directory.load(pki.ours);
        assertEquals(pki.ca(), source.ca());
        assertEquals("CN=budget-core", source.serverCertificate().getSubjectX500Principal().getName());
        assertEquals(2, source.server().getCertificateChain().length);
        assertEquals("EC", source.server().getPrivateKey().getAlgorithm());
    }

    @Test
    void aMissingFileIsNamed() throws Exception {
        Path empty = Files.createDirectories(tmp.resolve("empty"));
        StartupException e = assertThrows(StartupException.class, () -> PkiSource.Directory.load(empty));
        assertTrue(e.getMessage().contains(empty.resolve("ca.pem") + " does not exist"), e.getMessage());
    }

    @Test
    void aServerCertificateFromAnotherCaIsRefused() throws Exception {
        Path mixed = Files.createDirectories(tmp.resolve("mixed"));
        Files.copy(pki.ours.resolve("ca.pem"), mixed.resolve("ca.pem"), StandardCopyOption.REPLACE_EXISTING);
        Files.copy(pki.theirs.resolve("server.p12"), mixed.resolve("server.p12"), StandardCopyOption.REPLACE_EXISTING);
        StartupException e = assertThrows(StartupException.class, () -> PkiSource.Directory.load(mixed));
        assertTrue(e.getMessage().contains("was not issued by the CA"), e.getMessage());
    }

    @Test
    void aWrongFileIsRefused() throws Exception {
        Path wrong = Files.createDirectories(tmp.resolve("wrong"));
        Files.copy(pki.ours.resolve("ca.pem"), wrong.resolve("ca.pem"), StandardCopyOption.REPLACE_EXISTING);
        Files.copy(pki.ours.resolve("ca.pem"), wrong.resolve("server.p12"), StandardCopyOption.REPLACE_EXISTING);
        StartupException e = assertThrows(StartupException.class, () -> PkiSource.Directory.load(wrong));
        assertTrue(e.getMessage().contains("is not a PKCS#12 file"), e.getMessage());
    }

    @Test
    void withoutBakedCertificatesTheMessageSaysWhatToDo() {
        StartupException e = assertThrows(StartupException.class, PkiSource.Baked::load);
        assertTrue(e.getMessage().contains("scripts/build-dist"), e.getMessage());
        assertTrue(e.getMessage().contains("--pki-dir"), e.getMessage());
    }
}
