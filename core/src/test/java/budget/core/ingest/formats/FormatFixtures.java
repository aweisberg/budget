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

package budget.core.ingest.formats;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

/**
 * The hand-written fixtures of the formats, {@code formats/<format id>/<name>.csv} in the test resources:
 * invented files, each a small good file or one with a single thing wrong or odd.
 */
public final class FormatFixtures {
    private FormatFixtures() {}

    /** The fixtures of a format, in name order. */
    public static List<Path> of(String formatId) {
        try (Stream<Path> files = Files.list(folder(formatId))) {
            return files.filter(p -> p.toString().endsWith(".csv")).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The bytes of one fixture, by its name without {@code .csv}. */
    public static byte[] bytes(String formatId, String name) {
        try {
            return Files.readAllBytes(folder(formatId).resolve(name + ".csv"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Path folder(String formatId) {
        try {
            return Path.of(FormatFixtures.class.getResource("/formats/" + formatId).toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }
}
