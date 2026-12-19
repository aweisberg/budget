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

import budget.core.store.Sha256;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * The committed scrubbed samples, {@code samples/<format id>/<export>-<early or late>.csv}: two overlapping
 * cuts of each export.
 *
 * <p>The samples are frozen fixtures. Many tests pin counts, amounts and invented names taken from them, and
 * so do the golden files in {@code protocol/golden/} and the client's snapshots, so {@code samples/} changes
 * only together with those tests: a regenerated or added sample breaks them without any change of behaviour.
 * To find them, look for the callers of this class and of the two homes built from it,
 * {@code budget.core.app.SamplesHome} and {@code budget.core.rpc.ScreensFixture#samples}; every test that
 * reads a sample goes through one of the three. The numbers a test pins are then refreshed by hand from its
 * failure message, and the golden files and snapshots by {@code scripts/dev/update-golden} and
 * {@code scripts/dev/update-snapshots}.
 */
public final class Samples {
    private Samples() {}

    /** One committed sample. */
    public record Sample(Path path) {
        /** The file's name, such as {@code 1-early.csv}. */
        public String name() {
            return path.getFileName().toString();
        }

        public byte[] bytes() {
            try {
                return Files.readAllBytes(path);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        public String sha256() {
            return Sha256.hex(bytes());
        }
    }

    /** The samples of a format, in name order: each export's early cut before its late one. */
    public static List<Sample> of(String formatId) {
        try (Stream<Path> files = Files.list(folder().resolve(formatId))) {
            return files.filter(p -> p.toString().endsWith(".csv")).sorted().map(Sample::new).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The bytes of one sample, by its path under {@code samples/}, such as {@code citi-card-csv/1-early.csv}. */
    public static byte[] bytes(String path) {
        return new Sample(folder().resolve(path)).bytes();
    }

    private static Path folder() {
        return Path.of(Objects.requireNonNull(System.getProperty("budget.repo.root"), "budget.repo.root"), "samples");
    }
}
