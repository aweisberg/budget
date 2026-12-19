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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.csv.CsvRecord;
import budget.tools.scrub.Samples.Sample;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class SamplesTest {
    private final Samples samples = new Samples(AllowList.standard());

    /** A keyed mapping that does not move dates, so tests can name the months. */
    private static Mapping unshifted(Mapping inner) {
        return new Fixtures.Wrapped(inner) {
            @Override
            public int shiftWeeks() {
                return 0;
            }
        };
    }

    /** Lets every letter run through, as a broken mapping would. */
    static Mapping lettersKept(Mapping inner) {
        return new Fixtures.Wrapped(inner) {
            @Override
            public String letters(String run) {
                return run;
            }
        };
    }

    private Samples.Result unshifted(List<ExportFile> files) {
        return samples.make(files, runs -> unshifted(new KeyedMapping(Fixtures.key(), runs, Set.of())));
    }

    private static Sample sample(Samples.Result r, String path) {
        return r.samples().stream().filter(s -> s.path().equals(path)).findFirst().orElseThrow();
    }

    /** Data rows as text lines, oldest first. */
    private static List<String> chronological(Sample s) {
        List<String> lines = new ArrayList<>(Arrays.asList(Fixtures.text(s.file()).split("\r?\n", -1)));
        if (lines.getLast().isEmpty()) {
            lines.removeLast();
        }
        boolean bofa = s.layout() == Layout.BOFA;
        List<String> data = new ArrayList<>(lines.subList(bofa ? Parsed.BOFA_META + 1 : 1, lines.size()));
        return bofa ? data : data.reversed();
    }

    private static List<LocalDate> dates(Sample s) {
        List<CsvRecord> recs = Fixtures.records(s.file());
        int column = Census.firstDateColumn(s.layout());
        Role.Date role = (Role.Date) s.layout().columns().get(column).role();
        int first = s.layout() == Layout.BOFA ? Parsed.BOFA_META + 1 : 1;
        return recs.subList(first, recs.size()).stream()
                .map(r -> Cells.date(r.fields().get(column).value(), role)).toList();
    }

    /** The cuts overlap, agree byte for byte where they do, and the rows only one cut has are on the clean side. */
    private static void assertCutsAgree(Sample early, Sample late) {
        List<String> e = chronological(early);
        List<String> l = chronological(late);
        int overlap = 0;
        for (int k = Math.min(e.size(), l.size()); k > 0; k--) {
            if (e.subList(e.size() - k, e.size()).equals(l.subList(0, k))) {
                overlap = k;
                break;
            }
        }
        assertTrue(overlap > 0, early.path() + ": no shared rows");
        assertTrue(overlap < e.size() && overlap < l.size(), early.path() + ": one cut holds the other");
        LocalDate lateFirst = dates(late).stream().min(LocalDate::compareTo).orElseThrow();
        LocalDate earlyLast = dates(early).stream().max(LocalDate::compareTo).orElseThrow();
        List<LocalDate> ed = new ArrayList<>(dates(early));
        List<LocalDate> ld = new ArrayList<>(dates(late));
        if (early.layout() != Layout.BOFA) {
            ed = ed.reversed();
            ld = ld.reversed();
        }
        for (LocalDate d : ed.subList(0, ed.size() - overlap)) {
            assertTrue(d.isBefore(lateFirst), early.path() + ": boundary inside a day");
        }
        for (LocalDate d : ld.subList(overlap, ld.size())) {
            assertTrue(d.isAfter(earlyLast), late.path() + ": boundary inside a day");
        }
    }

    private static void assertWellFormed(Sample s) {
        switch (s.layout().format()) {
            case BOFA -> {
                Fixtures.assertBofaChecks(s.file());
                assertTrue(Fixtures.text(s.file()).endsWith("\r\n"));
            }
            case ROBINHOOD -> Fixtures.assertRobinhoodChain(s.file());
            case APPLE -> assertFalse(Fixtures.text(s.file()).endsWith("\n"), s.path());
            case CITI -> assertTrue(Fixtures.text(s.file()).endsWith("\n"));
        }
    }

    @Test
    void theCutsOverlapInTheMiddleThird() {
        // 40 rows every third day: the late cut starts near row 13 (February), the early cut ends near row 27 (March).
        Samples.Result r = unshifted(SampleFixtures.span(LocalDate.of(2026, 1, 3), LocalDate.of(2026, 4, 30), 3));
        assertEquals(8, r.samples().size());
        for (Layout l : Layout.ALL) {
            Sample early = sample(r, l.name() + "/1-early.csv");
            Sample late = sample(r, l.name() + "/1-late.csv");
            assertEquals(YearMonth.of(2026, 1), early.first(), l.name());
            assertEquals(YearMonth.of(2026, 3), early.last(), l.name());
            assertEquals(YearMonth.of(2026, 2), late.first(), l.name());
            assertEquals(YearMonth.of(2026, 4), late.last(), l.name());
            assertWellFormed(early);
            assertWellFormed(late);
            assertCutsAgree(early, late);
            assertEquals(chronological(early).size(), early.rows());
        }
    }

    @Test
    void smallFilesKeepEveryCheck() {
        Samples.Result r = samples.make(Fixtures.all(), Fixtures.key());
        assertEquals(8, r.samples().size());
        for (Layout l : Layout.ALL) {
            Sample early = sample(r, l.name() + "/1-early.csv");
            Sample late = sample(r, l.name() + "/1-late.csv");
            assertWellFormed(early);
            assertWellFormed(late);
            assertCutsAgree(early, late);
        }
    }

    @Test
    void theTwoCutsOfAFileTogetherHoldEveryRowOfIt() {
        List<ExportFile> files = Fixtures.all();
        Samples.Result r = samples.make(files, Fixtures.key());
        List<ExportFile> whole = Fixtures.scrubber().scrub(files, Fixtures.key());
        for (ExportFile w : whole) {
            Layout l = Parser.parse(w).layout();
            List<String> all = chronological(new Sample(l, 1, "whole", w, List.of(), null, null));
            List<String> early = chronological(sample(r, l.name() + "/1-early.csv"));
            List<String> late = chronological(sample(r, l.name() + "/1-late.csv"));
            assertEquals(all.subList(0, early.size()), early, l.name());
            assertEquals(all.subList(all.size() - late.size(), all.size()), late, l.name());
            assertTrue(early.size() + late.size() > all.size(), l.name());
        }
        assertEquals(r.shapes(), r.covered());
    }

    @Test
    void eachBofaCutHasItsOwnPreamble() {
        Samples.Result r = unshifted(SampleFixtures.span(LocalDate.of(2026, 1, 3), LocalDate.of(2026, 4, 30), 3));
        Sample late = sample(r, "bofa-checking-csv/1-late.csv");
        List<CsvRecord> recs = Fixtures.records(late.file());
        String firstDate = Fixtures.cell(recs, Parsed.BOFA_META + 1, 0);
        assertTrue(firstDate.startsWith("02/"), firstDate);
        assertEquals("Beginning balance as of " + firstDate, Fixtures.cell(recs, 1, 0));
        assertEquals("Ending balance as of " + Fixtures.cell(recs, recs.size() - 1, 0), Fixtures.cell(recs, 4, 0));
        assertEquals(firstDate, Fixtures.cell(recs, Parsed.BOFA_META, 0));
    }

    @Test
    void filesOfOneLayoutAreNumberedOldestFirst() {
        List<ExportFile> files = new ArrayList<>(SampleFixtures.span(LocalDate.of(2026, 1, 3), LocalDate.of(2026, 4, 30), 3));
        List<String> later = new ArrayList<>();
        for (int i = 0; i < 9; i++) {
            later.add(SampleFixtures.citiRow(LocalDate.of(2026, 3, 18 - 2 * i), "THISTLEDOWN BOOKS FENWICK PA", 700 + i, 0));
        }
        files.add(0, Fixtures.file("citi-later.csv", SampleFixtures.citi(later)));
        Samples.Result r = unshifted(files);
        assertEquals(10, r.samples().size());
        assertEquals(YearMonth.of(2026, 1), sample(r, "citi-card-csv/1-early.csv").first());
        assertEquals(YearMonth.of(2026, 3), sample(r, "citi-card-csv/2-early.csv").first());
    }

    @Test
    void aLeakStopsTheRun() {
        assertThrows(ScrubException.class, () -> samples.make(Fixtures.all(),
                runs -> lettersKept(new KeyedMapping(Fixtures.key(), runs, Set.of()))));
    }

    @Test
    void neverWithTheIdentityMapping() {
        assertThrows(IllegalArgumentException.class, () -> samples.make(Fixtures.all(), runs -> Mapping.identity()));
    }
}
