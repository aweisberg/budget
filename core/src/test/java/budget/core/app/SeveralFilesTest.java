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

package budget.core.app;

import static budget.core.app.Pipeline.A;
import static budget.core.app.Pipeline.B;
import static budget.core.app.Pipeline.CITI;
import static budget.core.app.Pipeline.citi;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import budget.core.LogCapture;
import budget.core.app.ImportReport.Outcome;
import budget.core.app.IngestService.Upload;
import budget.core.app.IngestService.Uploaded;
import budget.core.ingest.formats.FormatFixtures;
import budget.core.ingest.formats.apple.AppleCardCsv;
import budget.core.ingest.formats.citi.CitiCardCsv;
import budget.core.store.Sha256;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Several files as one import (02 §7): what it leaves is what importing them one by one leaves. */
class SeveralFilesTest {
    private static final Pattern INSTANT = Pattern.compile("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d(\\.\\d+)?Z");
    private static final Instant NOW = Instant.parse("2026-12-07T12:00:00Z");
    private static final Upload FILE_A = new Upload("a.csv", A);
    private static final Upload FILE_B = new Upload("b.csv", B);
    private static final Upload NOTES = new Upload("notes.txt", "not an export\n".getBytes(StandardCharsets.UTF_8));
    private static final Upload BROKEN = new Upload("broken.csv", citi("Cleared,13/45/2024,TEA,1.00,"));

    @TempDir
    Path home;
    @TempDir
    Path other;

    /** Every row of every table, with each time it holds left out: the two ways differ in when, and no more. */
    private static Map<String, List<String>> untimed(Pipeline p) {
        Map<String, List<String>> rows = new LinkedHashMap<>();
        p.everyRow().forEach((table, of) -> rows.put(table,
                of.stream().map(row -> INSTANT.matcher(row).replaceAll("when")).toList()));
        return rows;
    }

    private static List<ImportReport> reports(List<Uploaded> done) {
        return done.stream().map(i -> ((Uploaded.Reported) i).report()).toList();
    }

    private static List<String> names(List<ImportReport> reports) {
        return reports.stream().map(r -> r.file().originalName()).toList();
    }

    /** A pipeline in {@link #other} that was sent the files one at a time, in the order given. */
    private Pipeline oneByOne(Upload... files) {
        Pipeline p = Pipeline.withCiti(other);
        for (Upload file : files) {
            p.upload(NOW.toString(), file.bytes(), file.name());
        }
        return p;
    }

    @Test
    void theSamplesInOneCallAreWhatOneByOneGives() {
        try (Pipeline one = SamplesHome.imported(other); Pipeline several = SamplesHome.started(home)) {
            several.clock.set(SamplesHome.FIRST_IMPORT);
            List<ImportReport> reports = reports(several.ingest.upload(SamplesHome.files()));
            assertEquals(SamplesHome.files().stream().map(Upload::name).toList(), names(reports));
            assertEquals(untimed(one), untimed(several));
            assertFalse(several.all().isEmpty());
        }
    }

    @Test
    void ofTwoFilesOfOneAccountTheOneThatReachesLaterIsImportedLaterAndTheRestKeepTheirPlaces() {
        try (Pipeline p = Pipeline.withCiti(home); Pipeline one = oneByOne(FILE_A, NOTES, FILE_B)) {
            // B reaches 28 March and A the 16th; the notes are of no account.
            List<ImportReport> reports = reports(p.ingest.upload(List.of(FILE_B, NOTES, FILE_A)));
            assertEquals(List.of("a.csv", "notes.txt", "b.csv"), names(reports));
            assertEquals(List.of(NOW, NOW.plusMillis(1), NOW.plusMillis(2)),
                    reports.stream().map(r -> r.file().receivedAt()).toList());
            assertEquals(untimed(one), untimed(p));
        }
    }

    @Test
    void filesThatReachTheSameDateKeepTheOrderGiven() {
        Upload alsoToThe16th = new Upload("c.csv", citi("Cleared,03/16/2024,TEA,5.00,"));
        try (Pipeline p = Pipeline.withCiti(home)) {
            assertEquals(List.of("c.csv", "a.csv"), names(reports(p.ingest.upload(List.of(alsoToThe16th, FILE_A)))));
        }
    }

    @Test
    void aFileThatFailsBetweenTwoGoodOnesStopsNeither() {
        try (Pipeline p = Pipeline.withCiti(home); Pipeline one = oneByOne(FILE_A, BROKEN, FILE_B)) {
            List<ImportReport> reports = reports(p.ingest.upload(List.of(FILE_A, BROKEN, FILE_B)));
            assertEquals(List.of(Outcome.ACCEPTED, Outcome.FAILED, Outcome.ACCEPTED),
                    reports.stream().map(ImportReport::outcome).toList());
            assertEquals(CitiCardCsv.DATE, reports.get(1).checks().getFirst().id());
            assertFalse(reports.get(1).checks().getFirst().passed());
            assertEquals(untimed(one), untimed(p));
        }
    }

    @Test
    void aFileThatIsRefusedStopsNoOtherAndSaysWhy() {
        try (Pipeline p = Pipeline.withCiti(home); LogCapture logs = LogCapture.of(IngestService.class)) {
            p.ingest.withdraw(p.upload(NOW.toString(), A, "a.csv").file().id());
            p.accounts("apple:" + AppleCardCsv.ID);
            long changes = p.lastChange();
            List<Uploaded> done = p.ingest.upload(List.of(FILE_A,
                    new Upload("apple.csv", FormatFixtures.bytes(AppleCardCsv.ID, "good"))));
            assertEquals(new Uploaded.Refused("a.csv", "Account " + CITI + " is not active."), done.getFirst());
            assertEquals(Outcome.ACCEPTED, ((Uploaded.Reported) done.getLast()).report().outcome());
            assertEquals(changes + 1, p.lastChange());
            assertEquals(List.of("import of a.csv refused, sha256 " + Sha256.hex(A).substring(0, 16) + ", format "
                    + CitiCardCsv.ID + ": Account " + CITI + " is not active."), logs.warnings());
        }
    }

    @Test
    void theSameBytesTwiceInOneCallAreADuplicateTheSecondTime() {
        Upload again = new Upload("b-again.csv", B);
        try (Pipeline p = Pipeline.withCiti(home); Pipeline one = oneByOne(FILE_A, FILE_B, again)) {
            // The second B is not received now, so it keeps its place; the first goes after A.
            List<ImportReport> reports = reports(p.ingest.upload(List.of(FILE_B, FILE_A, again)));
            assertEquals(List.of("a.csv", "b.csv", "b.csv"), names(reports));
            assertEquals(List.of(Outcome.ACCEPTED, Outcome.ACCEPTED, Outcome.DUPLICATE),
                    reports.stream().map(ImportReport::outcome).toList());
            assertEquals(reports.get(1).asDuplicate(), reports.getLast());
            assertEquals(untimed(one), untimed(p));
        }
    }
}
