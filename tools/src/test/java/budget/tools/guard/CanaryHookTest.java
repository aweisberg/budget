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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Exercises scripts/dev/install-hooks and the canary pre-commit hook in a throwaway repo. */
class CanaryHookTest {
    @TempDir
    Path dir;

    private Path repo;
    private Path canary;

    @BeforeEach
    void setUp() throws Exception {
        repo = Git.init(Files.createDirectory(dir.resolve("repo")));
        Git.Result install = Git.run(repo, Map.of(), "bash", Git.repoRoot().resolve("scripts/dev/install-hooks").toString());
        assertEquals(0, install.status(), install.output());
        canary = Git.write(dir, "secrets/canary.txt", "\n  Zorblatt  \r\n\nQ-4417\n");
    }

    private Git.Result commit(Map<String, String> env) throws Exception {
        return Git.run(repo, env, "git", "commit", "-q", "-m", "test");
    }

    private void stage(String path, String content) throws Exception {
        Git.write(repo, path, content);
        assertEquals(0, Git.run(repo, Map.of(), "git", "add", path).status());
    }

    @Test
    void refusesCanaryContentAndNamesOnlyThePath() throws Exception {
        stage("notes/today.md", "met ZORBLATT about it\n");
        stage("clean.txt", "nothing to see\n");

        Git.Result result = commit(Map.of("BUDGET_CANARY_FILE", canary.toString()));

        assertNotEquals(0, result.status());
        assertTrue(result.output().contains("notes/today.md"), result.output());
        assertFalse(result.output().contains("clean.txt"), result.output());
        String lower = result.output().toLowerCase(Locale.ROOT);
        assertFalse(lower.contains("zorblatt") || lower.contains("met "), "hook must not print the match");
    }

    @Test
    void refusesCanaryInPath() throws Exception {
        stage("q-4417/statement.txt", "plain\n");

        Git.Result result = commit(Map.of("BUDGET_CANARY_FILE", canary.toString()));

        assertNotEquals(0, result.status());
        assertTrue(result.output().contains("statement.txt"), result.output());
    }

    @Test
    void allowsCleanCommitDespiteBlankCanaryLines() throws Exception {
        stage("clean.txt", "nothing to see\n");

        Git.Result result = commit(Map.of("BUDGET_CANARY_FILE", canary.toString()));

        assertEquals(0, result.status(), result.output());
        assertEquals("", result.output());
    }

    @Test
    void missingCanaryFilePassesSilently() throws Exception {
        stage("notes.txt", "Zorblatt\n");

        Git.Result result = commit(Map.of("BUDGET_CANARY_FILE", dir.resolve("absent.txt").toString()));

        assertEquals(0, result.status(), result.output());
        assertEquals("", result.output());
    }

    @Test
    void defaultsToBudgetSecretsUnderHome() throws Exception {
        Path home = dir.resolve("home");
        Git.write(home, "budget-secrets/canary.txt", "Zorblatt\n");
        stage("notes.txt", "zorblatt\n");

        Git.Result result = commit(Map.of("HOME", home.toString(), "BUDGET_CANARY_FILE", ""));

        assertNotEquals(0, result.status());
        assertTrue(result.output().contains("notes.txt"), result.output());
    }
}
