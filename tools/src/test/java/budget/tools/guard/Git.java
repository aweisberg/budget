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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Runs commands in throwaway git repos with the user's git configuration shut out. */
final class Git {
    record Result(int status, String output) {}

    private Git() {}

    static Path repoRoot() {
        String root = System.getProperty("budget.repo.root");
        if (root == null) {
            throw new IllegalStateException("budget.repo.root is not set; run through Maven");
        }
        return Path.of(root);
    }

    static Path init(Path dir) throws IOException, InterruptedException {
        run(dir, Map.of(), "git", "init", "-q");
        return dir;
    }

    static Path write(Path repo, String path, String content) throws IOException {
        Path file = repo.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file;
    }

    static Result run(Path dir, Map<String, String> env, String... command) throws IOException, InterruptedException {
        ProcessBuilder pb = new ProcessBuilder(List.of(command)).directory(dir.toFile()).redirectErrorStream(true);
        Map<String, String> e = pb.environment();
        e.put("GIT_CONFIG_GLOBAL", "/dev/null");
        e.put("GIT_CONFIG_NOSYSTEM", "1");
        e.put("GIT_AUTHOR_NAME", "Test");
        e.put("GIT_AUTHOR_EMAIL", "test@example.invalid");
        e.put("GIT_COMMITTER_NAME", "Test");
        e.put("GIT_COMMITTER_EMAIL", "test@example.invalid");
        e.putAll(env);
        Process p = pb.start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        return new Result(p.waitFor(), out);
    }
}
