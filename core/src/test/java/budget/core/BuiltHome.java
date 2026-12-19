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
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * A home that is expensive to make, made once in a test run: the first test that asks for it builds it, in a
 * temporary folder that is removed when the JVM ends, and from then on it is only copied. No test opens the
 * built home itself, so no test sees what another wrote, whatever order they run in.
 */
public final class BuiltHome {
    /** Holds every built home of the run. */
    private static final Path ROOT = removedAtExit();

    private final String name;
    private final Consumer<Path> build;
    private Path built;

    /**
     * {@code build} fills the empty folder it is given and leaves it closed. It is not run until the first
     * copy is asked for.
     */
    public BuiltHome(String name, Consumer<Path> build) {
        this.name = name;
        this.build = build;
    }

    /** Copies the home into the empty folder {@code to}, building it first if this is the first copy. */
    public synchronized void copyTo(Path to) {
        if (built == null) {
            try {
                Path folder = Files.createDirectory(ROOT.resolve(name));
                build.accept(folder);
                built = folder;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        copy(built, to);
    }

    /**
     * Copies a closed home into the empty folder {@code to}: every folder and file in it, each with the mode
     * it has. The mode of {@code to} itself is left as it is.
     */
    private static void copy(Path from, Path to) {
        try (Stream<Path> paths = Files.walk(from)) {
            for (Path path : paths.filter(p -> !p.equals(from)).sorted().toList()) {
                Path target = to.resolve(from.relativize(path).toString());
                if (Files.isDirectory(path)) {
                    Files.createDirectory(target);
                    Files.setPosixFilePermissions(target, Files.getPosixFilePermissions(path));
                } else {
                    Files.copy(path, target, StandardCopyOption.COPY_ATTRIBUTES);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Removes a folder and everything under it. */
    static void remove(Path folder) {
        try (Stream<Path> paths = Files.walk(folder)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Path removedAtExit() {
        try {
            Path root = Files.createTempDirectory("budget-core-test-homes");
            Runtime.getRuntime().addShutdownHook(new Thread(() -> remove(root), "remove-built-homes"));
            return root;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
