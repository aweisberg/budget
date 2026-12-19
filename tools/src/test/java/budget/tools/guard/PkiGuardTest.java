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

package budget.tools.guard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class PkiGuardTest {
    @Test
    void thisRepoHasNoCertificatesOrKeys() throws Exception {
        List<String> found = new PkiGuard(Git.repoRoot()).violations();
        assertEquals(List.of(), found, String.join("\n", found));
    }

    @Nested
    class OnPlantedRepo {
        @TempDir
        Path dir;

        static Stream<String> fileNames() {
            return Stream.concat(PkiGuard.EXTENSIONS.stream().map(e -> "x." + e), Stream.of("nested/X.PEM"));
        }

        static Stream<String> pemKinds() {
            return PkiGuard.PEM_KINDS.stream();
        }

        @ParameterizedTest
        @MethodSource("fileNames")
        void detectsForceAddedKeyFile(String name) throws Exception {
            Path repo = Git.init(dir);
            Git.write(repo, ".gitignore", "*.pem\n*.PEM\n*.p12\n*.pfx\n*.jks\n*.keystore\n*.key\n*.crt\n*.cer\n*.der\n");
            Git.write(repo, name, "x");
            assertEquals(0, Git.run(repo, Map.of(), "git", "add", "-f", name).status());

            List<String> found = new PkiGuard(repo).violations();
            assertEquals(1, found.size(), found::toString);
            assertTrue(found.getFirst().startsWith(name + ": "), found::toString);
        }

        @ParameterizedTest
        @MethodSource("pemKinds")
        void detectsPemHeaderInUntrackedFile(String kind) throws Exception {
            Path repo = Git.init(dir);
            String header = "-----" + "BEGIN " + kind + "-----";
            Git.write(repo, "notes.txt", "intro\n" + header + "\nAAAA\n");

            List<String> found = new PkiGuard(repo).violations();
            assertEquals(1, found.size(), found::toString);
            assertTrue(found.getFirst().startsWith("notes.txt: "), found::toString);
            assertFalse(found.getFirst().contains("BEGIN"), "message must not quote content");
        }

        @Test
        void allowsListedPath() throws Exception {
            Path repo = Git.init(dir);
            Git.write(repo, PkiGuard.ALLOW_LIST, "# test material\nfixtures/test.pem\n");
            Git.write(repo, "fixtures/test.pem", "-----" + "BEGIN CERTIFICATE-----\n");
            assertEquals(0, Git.run(repo, Map.of(), "git", "add", "-f", "fixtures/test.pem").status());

            assertEquals(List.of(), new PkiGuard(repo).violations());
        }

        @Test
        void ignoresIgnoredUntrackedFiles() throws Exception {
            Path repo = Git.init(dir);
            Git.write(repo, ".gitignore", "*.pem\n");
            Git.write(repo, "local.pem", "x");

            assertEquals(List.of(), new PkiGuard(repo).violations());
        }
    }
}
