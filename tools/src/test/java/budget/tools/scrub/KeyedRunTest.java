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

import static budget.tools.scrub.Fixtures.cell;
import static budget.tools.scrub.Fixtures.named;
import static budget.tools.scrub.Fixtures.records;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.csv.CsvFile;
import budget.core.csv.CsvReader;
import budget.core.csv.CsvRecord;
import budget.core.model.Money;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class KeyedRunTest {
    private final Scrubber scrubber = Fixtures.scrubber();
    private final List<ExportFile> in = Fixtures.all();
    private final List<ExportFile> out = scrubber.scrub(in, Fixtures.key());

    @Test
    void structureIsKept() {
        for (int n = 0; n < in.size(); n++) {
            CsvFile a = CsvReader.read(in.get(n).bytes());
            CsvFile b = CsvReader.read(out.get(n).bytes());
            assertEquals(a.bom(), b.bom());
            assertEquals(a.records().size(), b.records().size());
            for (int i = 0; i < a.records().size(); i++) {
                CsvRecord x = a.records().get(i);
                CsvRecord y = b.records().get(i);
                assertEquals(x.terminator(), y.terminator());
                assertEquals(x.fields().size(), y.fields().size());
                for (int f = 0; f < x.fields().size(); f++) {
                    assertEquals(x.fields().get(f).quoted(), y.fields().get(f).quoted());
                    assertEquals(x.fields().get(f).value().isEmpty(), y.fields().get(f).value().isEmpty());
                }
            }
        }
        assertFalse(Fixtures.text(named(out, "apple.csv")).endsWith("\n"));
    }

    @Test
    void outputDiffersFromInput() {
        for (int n = 0; n < in.size(); n++) {
            assertFalse(Fixtures.text(in.get(n)).equals(Fixtures.text(out.get(n))));
        }
    }

    @Test
    void selfChecksHoldOnOutput() {
        Fixtures.assertBofaChecks(named(out, "bofa.csv"));
        Fixtures.assertRobinhoodChain(named(out, "robinhood.csv"));
    }

    @Test
    void headerPreambleEnumerationsAndTimesAreKept() {
        for (int n = 0; n < in.size(); n++) {
            assertEquals(records(in.get(n)).get(0), records(out.get(n)).get(0));
        }
        List<CsvRecord> a = records(named(in, "bofa.csv"));
        List<CsvRecord> b = records(named(out, "bofa.csv"));
        for (int i : new int[] {0, 2, 3, 5, 6}) {
            assertEquals(cell(a, i, 0), cell(b, i, 0));
        }
        List<CsvRecord> x = records(named(in, "robinhood.csv"));
        List<CsvRecord> y = records(named(out, "robinhood.csv"));
        for (int i = 1; i < x.size(); i++) {
            for (int f : new int[] {1, 6, 7}) {
                assertEquals(cell(x, i, f), cell(y, i, f));
            }
        }
    }

    @Test
    void identicalRowsStayIdentical() {
        List<CsvRecord> citi = records(named(out, "citi.csv"));
        assertEquals(citi.get(1).fields(), citi.get(2).fields());
        List<CsvRecord> apple = records(named(out, "apple.csv"));
        assertEquals(apple.get(2).fields(), apple.get(3).fields());
        List<CsvRecord> rh = records(named(out, "robinhood.csv"));
        for (int f = 0; f < 10; f++) {
            if (f != 5) {
                assertEquals(cell(rh, 6, f), cell(rh, 7, f));
            }
        }
    }

    @Test
    void paymentAmountMapsTheSameInBothFiles() {
        String bofa = cell(records(named(out, "bofa.csv")), 11, 2);
        String citi = cell(records(named(out, "citi.csv")), 4, 4);
        assertTrue(bofa.startsWith("-") && citi.startsWith("-"));
        assertEquals(bofa, citi);
        assertNotEquals("-612.09", bofa);
        assertEquals("-612.09".length(), bofa.length());
    }

    @Test
    void amountsKeepDigitCountSignAndStyle() {
        List<CsvRecord> a = records(named(in, "bofa.csv"));
        List<CsvRecord> b = records(named(out, "bofa.csv"));
        for (int i = 8; i < a.size(); i++) {
            String x = cell(a, i, 2);
            String y = cell(b, i, 2);
            assertEquals(x.length(), y.length());
            assertEquals(x.startsWith("-"), y.startsWith("-"));
            assertEquals(x.indexOf(','), y.indexOf(','));
        }
    }

    @Test
    void robinhoodPointsAreScaled() {
        List<CsvRecord> a = records(named(in, "robinhood.csv"));
        List<CsvRecord> b = records(named(out, "robinhood.csv"));
        for (int i = 1; i < a.size(); i++) {
            long points = Long.parseLong(cell(a, i, 4));
            long oldAmount = Money.parseCents(cell(a, i, 3));
            long newAmount = Money.parseCents(cell(b, i, 3));
            long expected = BigDecimal.valueOf(points * newAmount)
                    .divide(BigDecimal.valueOf(oldAmount), 0, RoundingMode.HALF_UP).longValueExact();
            assertEquals(Long.toString(expected), cell(b, i, 4), "record " + i);
        }
    }

    @Test
    void citiCardSuffixSurvivesWithNewDigits() {
        String desc = cell(records(named(out, "citi.csv")), 3, 2);
        Matcher m = Pattern.compile(".* null XXXXXXXXXXXX([0-9]{4})").matcher(desc);
        assertTrue(m.matches());
        assertNotEquals("5521", m.group(1));
    }

    @Test
    void datesAllMoveByTheSameWholeNumberOfWeeks() {
        Map<String, int[]> dateColumns = Map.of(
                "bofa.csv", new int[] {0}, "citi.csv", new int[] {1}, "robinhood.csv", new int[] {0},
                "apple.csv", new int[] {0, 1});
        Set<Long> shifts = new HashSet<>();
        for (int n = 0; n < in.size(); n++) {
            String name = in.get(n).name();
            DateTimeFormatter f = name.equals("robinhood.csv") ? SampleFixtures.ISO : SampleFixtures.US;
            List<CsvRecord> a = records(in.get(n));
            List<CsvRecord> b = records(out.get(n));
            int first = name.equals("bofa.csv") ? 7 : 1;
            for (int i = first; i < a.size(); i++) {
                for (int c : dateColumns.get(name)) {
                    shifts.add(ChronoUnit.DAYS.between(LocalDate.parse(cell(b, i, c), f), LocalDate.parse(cell(a, i, c), f)));
                }
            }
        }
        List<CsvRecord> a = records(named(in, "bofa.csv"));
        List<CsvRecord> b = records(named(out, "bofa.csv"));
        for (int i : new int[] {1, 4}) {
            String x = cell(a, i, 0);
            String y = cell(b, i, 0);
            shifts.add(ChronoUnit.DAYS.between(LocalDate.parse(y.substring(y.length() - 10), SampleFixtures.US),
                    LocalDate.parse(x.substring(x.length() - 10), SampleFixtures.US)));
        }
        assertEquals(1, shifts.size());
        long days = shifts.iterator().next();
        assertEquals(0, days % 7);
        assertTrue(days >= 7 && days <= 7 * 104);
    }

    @Test
    void sameKeySameOutputOtherKeyOtherOutput() {
        List<ExportFile> again = scrubber.scrub(in, Fixtures.key());
        List<ExportFile> other = scrubber.scrub(in, Fixtures.otherKey());
        for (int n = 0; n < in.size(); n++) {
            assertArrayEquals(out.get(n).bytes(), again.get(n).bytes());
            assertFalse(Fixtures.text(out.get(n)).equals(Fixtures.text(other.get(n))));
        }
    }

    @Test
    void noInventedNameSurvives() {
        Set<String> names = new HashSet<>();
        Fixtures.NAMES.forEach(n -> names.add(n.toLowerCase(Locale.ROOT)));
        for (ExportFile f : out) {
            for (String run : Fixtures.letterRuns(f)) {
                assertFalse(names.contains(run), f.name());
            }
        }
    }

    @Test
    void allowListedWordsAreKept() {
        String bofa = Fixtures.text(named(out, "bofa.csv"));
        for (String w : List.of("DES:", "INDN:", " CO ID:", " WEB\"", "Check ", "Zelle payment to ", "BKOFAMERICA ATM ")) {
            assertTrue(bofa.contains(w), w);
        }
        assertTrue(Fixtures.text(named(out, "robinhood.csv")).contains("\"PAYMENT - THANK YOU\""));
        assertTrue(Fixtures.text(named(out, "citi.csv")).contains("RAUTOPAY AUTO-PMT"));
    }

    @Test
    void appleCategoriesAreReplacedUnlessListed() {
        List<CsvRecord> a = records(named(in, "apple.csv"));
        List<CsvRecord> b = records(named(out, "apple.csv"));
        int category = 4;
        for (int i = 1; i < a.size(); i++) {
            String x = cell(a, i, category);
            String y = cell(b, i, category);
            assertEquals(x.length(), y.length());
            if (AllowList.standard().contains(x)) {
                assertEquals(x, y);
            } else {
                assertNotEquals(x.toLowerCase(Locale.ROOT), y.toLowerCase(Locale.ROOT), x);
            }
        }
        assertEquals("Transportation".length(), cell(b, 2, category).length());
        assertEquals("Payment", cell(b, 1, category));
    }

    @Test
    void robinhoodMerchantsAreReplaced() {
        List<CsvRecord> a = records(named(in, "robinhood.csv"));
        List<CsvRecord> b = records(named(out, "robinhood.csv"));
        int merchant = 8;
        for (int i = 1; i < a.size(); i++) {
            String x = cell(a, i, merchant);
            String y = cell(b, i, merchant);
            assertEquals(x.length(), y.length());
            List<Runs.Run> xs = Runs.split(x);
            List<Runs.Run> ys = Runs.split(y);
            assertEquals(xs.size(), ys.size());
            for (int r = 0; r < xs.size(); r++) {
                Runs.Run run = xs.get(r);
                if (run.kind() == Runs.Kind.LETTERS && !AllowList.standard().contains(run.text())) {
                    assertEquals(run.length(), ys.get(r).length());
                    if (run.length() >= InputRuns.MIN_LETTERS) {
                        assertNotEquals(run.text().toLowerCase(Locale.ROOT), ys.get(r).text().toLowerCase(Locale.ROOT));
                    }
                } else {
                    assertEquals(run, ys.get(r));
                }
            }
        }
        assertTrue(cell(b, 3, merchant).startsWith("Refund: "));
        assertEquals("Payment", cell(b, 5, merchant));
    }

    @Test
    void aWordKeepsOneInventedNameAcrossCaseColumnsAndFiles() {
        List<CsvRecord> apple = records(named(out, "apple.csv"));
        String merchant = cell(apple, 5, 3).split(",")[0];
        String description = cell(apple, 5, 2).split(",")[0];
        assertEquals(merchant.toUpperCase(Locale.ROOT), description);
        assertTrue(Character.isUpperCase(merchant.charAt(0)) && Character.isLowerCase(merchant.charAt(1)));
        String citi = cell(records(named(out, "citi.csv")), 5, 2).split(",")[0];
        assertEquals(description, citi);
        List<CsvRecord> rh = records(named(out, "robinhood.csv"));
        String deli = cell(rh, 6, 8).substring("Juniper’s ".length());
        assertTrue(cell(rh, 6, 9).contains(" " + deli.toUpperCase(Locale.ROOT) + " "), deli);
    }

    @Test
    void mixedCaseListedMerchantsAreKept() {
        List<CsvRecord> apple = records(named(out, "apple.csv"));
        assertTrue(cell(apple, 1, 3).startsWith("Ach Deposit Internet Transfer From Account Ending In "));
        assertEquals("Daily Cash Adjustment", cell(apple, 4, 3));
    }
}
