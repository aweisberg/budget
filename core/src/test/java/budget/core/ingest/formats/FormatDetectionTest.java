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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.Samples;
import budget.core.Samples.Sample;
import budget.core.ingest.FormatRegistry;
import budget.core.ingest.SourceFormat;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Every committed sample and fixture is claimed by its own format, or by none when its header is wrong. */
class FormatDetectionTest {
    private final FormatRegistry registry = Formats.registry();

    @Test
    void eachFileIsClaimedByExactlyTheRightFormat() throws Exception {
        int seen = 0;
        for (SourceFormat format : registry.formats()) {
            List<Path> samples = Samples.of(format.id()).stream().map(Sample::path).toList();
            for (List<Path> files : List.of(samples, FormatFixtures.of(format.id()))) {
                assertTrue(!files.isEmpty(), format.id());
                for (Path file : files) {
                    Optional<String> expected = file.getFileName().toString().equals("header-wrong.csv")
                            ? Optional.empty() : Optional.of(format.id());
                    assertEquals(expected, registry.detect(Files.readAllBytes(file)).map(SourceFormat::id),
                            file.toString());
                    seen++;
                }
            }
        }
        assertEquals(74, seen);
    }
}
