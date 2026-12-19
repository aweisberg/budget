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
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Finds certificates and keys among the files git tracks or would track (06-security §4). */
public final class PkiGuard {
    public static final List<String> EXTENSIONS =
            List.of("pem", "p12", "pfx", "jks", "keystore", "key", "crt", "cer", "der");
    public static final List<String> PEM_KINDS =
            List.of("CERTIFICATE", "PRIVATE KEY", "EC PRIVATE KEY", "RSA PRIVATE KEY", "ENCRYPTED PRIVATE KEY");
    public static final String ALLOW_LIST = "tools/allowed-test-pki.txt";

    private final Path root;

    public PkiGuard(Path root) {
        this.root = root;
    }

    public List<String> violations() throws IOException, InterruptedException {
        Set<String> allowed = allowList();
        List<String> found = new ArrayList<>();
        for (String path : gitFiles()) {
            if (allowed.contains(path)) {
                continue;
            }
            String ext = extension(path);
            if (EXTENSIONS.contains(ext)) {
                found.add(path + ": certificate or key file extension ." + ext + " (pki guard)");
                continue;
            }
            Path file = root.resolve(path);
            if (Files.isRegularFile(file) && hasPemHeader(file)) {
                found.add(path + ": contains a PEM certificate or key header (pki guard)");
            }
        }
        return found;
    }

    static String extension(String path) {
        String name = path.substring(path.lastIndexOf('/') + 1);
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static boolean hasPemHeader(Path file) throws IOException {
        String text = new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1);
        for (String kind : PEM_KINDS) {
            if (text.contains("-----BEGIN " + kind)) {
                return true;
            }
        }
        return false;
    }

    private Set<String> allowList() throws IOException {
        Set<String> allowed = new LinkedHashSet<>();
        Path list = root.resolve(ALLOW_LIST);
        if (Files.isRegularFile(list)) {
            for (String line : Files.readAllLines(list, StandardCharsets.UTF_8)) {
                String entry = line.strip();
                if (!entry.isEmpty() && !entry.startsWith("#")) {
                    allowed.add(entry);
                }
            }
        }
        return allowed;
    }

    private Set<String> gitFiles() throws IOException, InterruptedException {
        Process git = new ProcessBuilder(
                        "git", "-C", root.toString(), "ls-files", "-z", "--cached", "--others", "--exclude-standard")
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
        String out = new String(git.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int status = git.waitFor();
        if (status != 0) {
            throw new IOException("git ls-files exited with " + status + " in " + root);
        }
        Set<String> paths = new LinkedHashSet<>();
        for (String path : out.split("\0")) {
            if (!path.isEmpty()) {
                paths.add(path);
            }
        }
        return paths;
    }
}
