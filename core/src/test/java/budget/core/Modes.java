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

package budget.core;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

/** Who may do what with a file or a folder, as {@code ls -l} writes it: {@code rwx------}. */
public final class Modes {
    private Modes() {}

    public static String of(Path path) {
        try {
            return PosixFilePermissions.toString(Files.getPosixFilePermissions(path, LinkOption.NOFOLLOW_LINKS));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static void set(Path path, String mode) {
        try {
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(mode));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Every folder and file under {@code top}, by its path from there, with its mode; a folder's path ends
     * with a slash. A symbolic link is {@code link}, and is not followed.
     */
    public static Map<String, String> under(Path top) {
        try (Stream<Path> paths = Files.walk(top)) {
            Map<String, String> modes = new TreeMap<>();
            for (Path path : paths.filter(p -> !p.equals(top)).toList()) {
                boolean folder = Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS);
                modes.put(top.relativize(path) + (folder ? "/" : ""), Files.isSymbolicLink(path) ? "link" : of(path));
            }
            return modes;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
