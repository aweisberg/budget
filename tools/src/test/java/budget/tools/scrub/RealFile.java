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

package budget.tools.scrub;

import budget.core.ingest.FileProbe;
import budget.core.ingest.FormatRegistry;
import budget.core.ingest.ParsedFile;
import budget.core.ingest.SourceFormat;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * One real export, named only by its scrubber label. {@code receivedAt} is its modification time to the
 * second; files with the same time are a second apart in label order, so every file has its own rank.
 *
 * @param formats the formats whose {@code detect} claims the file
 * @param parsed the parse by the only claiming format, or null
 */
record RealFile(String label, byte[] bytes, Instant receivedAt, List<SourceFormat> formats, ParsedFile parsed) {
    SourceFormat format() {
        return formats.size() == 1 ? formats.getFirst() : null;
    }

    ExportFile export() {
        return new ExportFile(label, bytes);
    }

    /** The folder's files in the order they were received. */
    static List<RealFile> load(Path folder, FormatRegistry registry) throws IOException {
        record Seen(ScrubSamples.Labelled l, Instant modified) {}
        List<Seen> seen = new ArrayList<>();
        for (ScrubSamples.Labelled l : ScrubSamples.labels(folder)) {
            seen.add(new Seen(l, Files.getLastModifiedTime(l.path()).toInstant().truncatedTo(ChronoUnit.SECONDS)));
        }
        seen.sort(Comparator.comparing(Seen::modified).thenComparing(s -> number(s.l().label())));
        List<RealFile> out = new ArrayList<>();
        Instant previous = null;
        for (Seen s : seen) {
            Instant at = previous != null && !s.modified().isAfter(previous) ? previous.plusSeconds(1) : s.modified();
            previous = at;
            byte[] bytes = Files.readAllBytes(s.l().path());
            FileProbe probe = FileProbe.of(bytes);
            List<SourceFormat> claims = registry.formats().stream().filter(f -> f.detect(probe)).toList();
            ParsedFile parsed = claims.size() == 1 ? claims.getFirst().parse(bytes) : null;
            out.add(new RealFile(s.l().label(), bytes, at, claims, parsed));
        }
        return out;
    }

    /** The number in a label, so {@code file-10} sorts after {@code file-9}. */
    static int number(String label) {
        return Integer.parseInt(label.substring(label.indexOf('-') + 1));
    }

    @Override
    public String toString() {
        return "RealFile[" + label + "]";
    }
}
