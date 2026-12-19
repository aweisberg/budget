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
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Finds bank-export files anywhere in the working tree, ignored by git or not (06-security §4).
 * Allowed under {@code samples/}, {@code *}{@code /src/test/resources/} and {@code tui/tests/fixtures/}.
 */
public final class BankExportGuard {
    public static final Set<String> EXTENSIONS = Set.of("csv", "ofx", "qfx", "qif");
    private static final Set<String> SKIPPED_DIRS = Set.of(".git", "target", "dist");

    private final Path root;

    public BankExportGuard(Path root) {
        this.root = root;
    }

    public List<String> violations() throws IOException {
        List<String> found = new ArrayList<>();
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                return !dir.equals(root) && SKIPPED_DIRS.contains(dir.getFileName().toString())
                        ? FileVisitResult.SKIP_SUBTREE
                        : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                String path = relative(file);
                String ext = PkiGuard.extension(path);
                if (EXTENSIONS.contains(ext) && !allowed(path)) {
                    found.add(path + ": bank export ." + ext + " outside samples and test fixtures (bank-export guard)");
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException e) {
                return FileVisitResult.CONTINUE;
            }
        });
        found.sort(null);
        return found;
    }

    private String relative(Path file) {
        return root.relativize(file).toString().replace('\\', '/');
    }

    static boolean allowed(String path) {
        String[] parts = path.split("/");
        return path.startsWith("samples/")
                || path.startsWith("tui/tests/fixtures/")
                || (parts.length > 4 && parts[1].equals("src") && parts[2].equals("test") && parts[3].equals("resources"));
    }
}
