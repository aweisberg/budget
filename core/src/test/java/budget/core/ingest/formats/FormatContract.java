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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.csv.CsvReader;
import budget.core.ingest.Check;
import budget.core.ingest.FileProbe;
import budget.core.ingest.Observation;
import budget.core.ingest.ParsedFile;
import budget.core.ingest.RawRecord;
import budget.core.ingest.Severity;
import budget.core.ingest.SourceFormat;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * What the tests of every format share: the tests that hold for each of them, which each format's test class
 * runs over its own fixtures, and the helpers those classes read a parse with. What is particular to a format
 * stays in its class.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public abstract class FormatContract {
    /** A fixture that fails one {@code ERROR} check: at which line, null for the whole file, and the records kept. */
    public record Tripped(String fixture, String check, Integer line, int records) {}

    /** A fixture that fails one {@code WARN} check at a line, with words its message has. */
    public record Warned(String fixture, String check, int line, String inMessage) {}

    protected final SourceFormat format;
    private final int checks;
    private final int observations;

    /**
     * {@code checks} is how many checks a file with nothing wrong reports. {@code observations} is how many
     * transactions the fixture {@code good} has, and so has each warn fixture, which is {@code good} with one
     * value changed.
     */
    protected FormatContract(SourceFormat format, int checks, int observations) {
        this.format = format;
        this.checks = checks;
        this.observations = observations;
    }

    /** The structure checks evaluated before any data row, in the order reported: the first is well-formed CSV. */
    protected abstract List<String> checksBeforeTheRows();

    /** The structure checks of the data rows, in the order reported. */
    protected abstract List<String> checksOfTheRows();

    protected abstract List<Tripped> errorFixtures();

    protected abstract List<Warned> warnFixtures();

    @ParameterizedTest
    @MethodSource("errorFixtures")
    public void eachErrorFixtureTripsExactlyItsCheck(Tripped tripped) {
        ParsedFile f = format.parse(fixture(tripped.fixture()));
        assertEquals(List.of(tripped.check()), failedIds(f));
        Check failed = failure(f);
        assertEquals(Severity.ERROR, failed.severity());
        assertEquals(tripped.line(), failed.lineNo());
        assertFalse(failed.message().isEmpty());
        assertEquals(List.of(), f.observations());
        assertEquals(tripped.records(), f.records().size());
    }

    @ParameterizedTest
    @MethodSource("warnFixtures")
    public void warnFixturesStillGiveObservations(Warned warned) {
        ParsedFile f = format.parse(fixture(warned.fixture()));
        assertEquals(List.of(warned.check()), failedIds(f));
        Check failed = failure(f);
        assertEquals(Severity.WARN, failed.severity());
        assertEquals(warned.line(), failed.lineNo());
        assertTrue(failed.message().contains(warned.inMessage()), failed.message());
        assertEquals(observations, f.observations().size());
        assertEquals(checks, f.checks().size());
    }

    /**
     * 01 §6. A failed self-check leaves every check reported. A failed structure check leaves the structure
     * checks, since the whole file was still seen; malformed CSV leaves only those before the rows; and a file
     * of no bytes is well-formed CSV without the first thing the format looks for.
     */
    @Test
    public void checksWithNothingToLookAtAreNotReported() {
        List<String> all = reportedIds(format.parse(fixture("good")));
        List<String> beforeTheRows = checksBeforeTheRows();
        List<String> structure = Stream.concat(beforeTheRows.stream(), checksOfTheRows().stream()).toList();
        assertEquals(structure, all.subList(0, structure.size()));
        for (Warned warned : warnFixtures()) {
            assertEquals(all, reportedIds(format.parse(fixture(warned.fixture()))), warned.fixture());
        }
        for (Tripped tripped : errorFixtures()) {
            List<String> left = tripped.check().equals(beforeTheRows.getFirst()) ? beforeTheRows
                    : structure.contains(tripped.check()) ? structure : all;
            assertEquals(left, reportedIds(format.parse(fixture(tripped.fixture()))), tripped.fixture());
        }
        ParsedFile empty = format.parse(new byte[0]);
        assertEquals(structure.subList(0, 2), reportedIds(empty));
        assertEquals(List.of(structure.get(1)), failedIds(empty));
    }

    /** The bytes of one of the format's fixtures, by its name without {@code .csv}. */
    protected byte[] fixture(String name) {
        return FormatFixtures.bytes(format.id(), name);
    }

    protected void assertAllPassed(ParsedFile f) {
        assertEquals(List.of(), failedIds(f));
        assertEquals(checks, f.checks().size());
        assertTrue(f.checks().stream().allMatch(c -> c.message().isEmpty()));
    }

    /** What the format makes of a file it detects and finds nothing wrong with. */
    protected ParsedFile clean(byte[] bytes) {
        assertTrue(format.detect(FileProbe.of(bytes)));
        ParsedFile f = format.parse(bytes);
        assertAllPassed(f);
        return f;
    }

    /** The first check that did not pass. */
    protected static Check failure(ParsedFile f) {
        return f.checks().stream().filter(c -> !c.passed()).findFirst().orElseThrow();
    }

    protected static List<String> failedIds(ParsedFile f) {
        return f.checks().stream().filter(c -> !c.passed()).map(Check::id).toList();
    }

    protected static List<String> reportedIds(ParsedFile f) {
        return f.checks().stream().map(Check::id).toList();
    }

    protected static List<String> entries(Map<String, String> map) {
        return map.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue()).toList();
    }

    protected static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    /** The identity of each transaction by the raw values of its row; rows with the same values must agree. */
    protected static Map<List<String>, String> identitiesByRow(ParsedFile f) {
        Map<Integer, RawRecord> byLine = new HashMap<>();
        f.records().forEach(r -> byLine.put(r.lineNo(), r));
        Map<List<String>, String> out = new HashMap<>();
        for (Observation o : f.observations()) {
            String earlier = out.put(List.copyOf(byLine.get(o.lineNo()).fields().values()), o.identity());
            assertTrue(earlier == null || earlier.equals(o.identity()));
        }
        return out;
    }

    /**
     * As {@link #identitiesByRow(ParsedFile)}, of a clean file that is its table alone and lists the newest
     * first by {@code order}: every data row is a record and a transaction, and the observations go up the
     * file, never back in {@code order}.
     */
    protected <K extends Comparable<? super K>> Map<List<String>, String> identitiesNewestFirst(byte[] bytes,
            Function<Observation, K> order) {
        ParsedFile f = clean(bytes);
        int dataRows = CsvReader.read(bytes).records().size() - 1;
        assertEquals(dataRows, f.records().size());
        assertEquals(dataRows, f.observations().size());
        Observation previous = null;
        for (Observation o : f.observations()) {
            if (previous != null) {
                assertTrue(o.lineNo() < previous.lineNo());
                assertTrue(order.apply(o).compareTo(order.apply(previous)) >= 0);
            }
            previous = o;
        }
        return identitiesByRow(f);
    }

    /**
     * Two cuts of one export, each as {@link #identitiesByRow} gives it: a row in both has one identity, and
     * some row is in both.
     */
    protected static void assertCutsAgree(Map<List<String>, String> early, Map<List<String>, String> late,
            String export) {
        int shared = 0;
        for (Map.Entry<List<String>, String> e : early.entrySet()) {
            if (late.containsKey(e.getKey())) {
                shared++;
                assertEquals(e.getValue(), late.get(e.getKey()));
            }
        }
        assertNotEquals(0, shared, export);
    }

    /** A row that {@code cut} has and {@code other} has not shares its identity with no row of {@code other}. */
    protected static void assertRowsOfOneCutHaveTheirOwnIdentity(Map<List<String>, String> cut,
            Map<List<String>, String> other) {
        cut.forEach((row, identity) -> assertTrue(other.containsKey(row) || !other.containsValue(identity)));
    }
}
