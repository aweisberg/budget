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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MainTest {
    @TempDir
    Path tmp;

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    private int run(Map<String, String> env, String... args) {
        out.reset();
        err.reset();
        Main main = new Main(env, tmp.resolve("home"), Fixture.clock(Fixture.NOW), new SecureRandom(),
                new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8));
        return main.run(args);
    }

    private List<String> lines(ByteArrayOutputStream stream) {
        return stream.toString(StandardCharsets.UTF_8).lines().toList();
    }

    @Test
    void theCommandsRunInTheFolderGivenByDir() throws Exception {
        Path dir = tmp.resolve("pki");
        assertEquals(0, run(Map.of(), "--dir", dir.toString(), "init"));
        Fixture.writeConfig(dir, Fixture.CONFIG);
        assertEquals(0, run(Map.of(), "issue-server", "--dir", dir.toString()));
        assertEquals(0, run(Map.of(), "--dir", dir.toString(), "issue-client", "ios-phone"));
        assertEquals(0, run(Map.of(), "--dir", dir.toString(), "show"));
        List<String> shown = lines(out);
        assertEquals(4, shown.size(), shown.toString());
        assertTrue(shown.get(2).startsWith("clients/ios-phone.pem "), shown.get(2));
        assertEquals("", err.toString(StandardCharsets.UTF_8));
    }

    @Test
    void theFolderFallsBackToTheEnvironmentThenHome() throws Exception {
        Path env = tmp.resolve("env/pki");
        assertEquals(0, run(Map.of(Main.DIR_ENV, env.toString()), "init"));
        assertTrue(Files.exists(env.resolve("ca.p12")));
        assertEquals(0, run(Map.of(Main.DIR_ENV, ""), "init"));
        assertTrue(Files.exists(tmp.resolve("home/budget-secrets/pki/ca.p12")));
        Path given = tmp.resolve("given");
        assertEquals(0, run(Map.of(Main.DIR_ENV, env.toString()), "--dir", given.toString(), "init"));
        assertTrue(Files.exists(given.resolve("ca.pem")));
    }

    @Test
    void usageAndInputErrorsExit2WithOneLine() throws Exception {
        String dir = tmp.resolve("pki").toString();
        for (String[] args : List.of(new String[] {}, new String[] {"--dir", dir}, new String[] {"--dir"},
                new String[] {"--dir", dir, "renew"}, new String[] {"--dir", dir, "issue-client"},
                new String[] {"--dir", dir, "init", "extra"}, new String[] {"--dir", dir, "--dir", dir, "init"},
                new String[] {"--dir", "", "init"})) {
            assertEquals(2, run(Map.of(), args), List.of(args).toString());
            assertEquals(List.of("pki: " + Main.USAGE), lines(err));
        }
        assertFalse(Files.exists(tmp.resolve("pki")));

        assertEquals(0, run(Map.of(), "--dir", dir, "init"));
        assertEquals(2, run(Map.of(), "--dir", dir, "init"));
        assertEquals(List.of("pki: a CA already exists in " + dir + "; init never replaces it"), lines(err));
        assertEquals(2, run(Map.of(), "--dir", dir, "issue-client", "tui-laptop"));
        assertEquals(1, lines(err).size());
        assertEquals("", out.toString(StandardCharsets.UTF_8));
    }

    @Test
    void aFolderInsideAGitTreeExits2AndCreatesNothing() throws Exception {
        Path repo = tmp.resolve("repo");
        Files.createDirectories(repo.resolve(".git"));
        Path dir = repo.resolve("deep/pki");
        for (String command : List.of("init", "issue-server", "show")) {
            assertEquals(2, run(Map.of(), "--dir", dir.toString(), command));
            assertEquals(1, lines(err).size());
            assertTrue(lines(err).get(0).contains("is inside the git working tree"), lines(err).get(0));
        }
        assertEquals(2, run(Map.of(Main.DIR_ENV, dir.toString()), "issue-client", "tui-laptop"));
        try (var listing = Files.list(repo)) {
            assertEquals(List.of(repo.resolve(".git")), listing.toList());
        }
    }
}
