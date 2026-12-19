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

import budget.core.csv.CsvRecord;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The samples run: map every row, recompute balances, cut each file into an early and a late cut,
 * rebuild each BofA cut's preamble, then verify everything in memory. Bytes in, bytes out; nothing
 * is returned unless every check passed.
 */
final class Samples {
    static final String EARLY = "early";
    static final String LATE = "late";

    /**
     * One cut of one input file.
     *
     * @param number the input file's place among its layout's files, from 1, oldest first by first date
     * @param records the input file's record indices of the cut's data rows
     * @param first earliest year-month of the cut's first date column, after the shift
     */
    record Sample(Layout layout, int number, String cut, ExportFile file, List<Integer> records, YearMonth first,
            YearMonth last) {
        Sample {
            records = List.copyOf(records);
        }

        int rows() {
            return records.size();
        }

        /** {@code <layout>/<number>-<cut>.csv}, relative to the samples folder. */
        String path() {
            return path(layout, number, cut);
        }

        static String path(Layout layout, int number, String cut) {
            return layout.name() + "/" + number + "-" + cut + ".csv";
        }
    }

    /**
     * @param rows per layout present, data rows over its input files
     * @param shapes census shapes in the input, over all layouts
     * @param covered of those, how many have a row in some cut
     */
    record Result(Map<Layout, Integer> rows, int shapes, int covered, List<Sample> samples) {
        Result {
            rows = Collections.unmodifiableMap(new LinkedHashMap<>(rows));
            samples = List.copyOf(samples);
        }
    }

    private final AllowList allow;
    private final Scrubber scrubber;
    private final Census census;

    Samples(AllowList allow) {
        this.allow = Objects.requireNonNull(allow);
        this.scrubber = new Scrubber(allow);
        this.census = new Census(allow);
    }

    /** A keyed run. The key is at least 32 bytes. */
    Result make(List<ExportFile> files, byte[] key) {
        byte[] k = key.clone();
        return make(files, runs -> keyed(k, runs));
    }

    /** The run's keyed mapping, avoiding the input's runs and every reserved word. */
    Mapping keyed(byte[] key, InputRuns runs) {
        return new KeyedMapping(key, runs, scrubber.reservedWords());
    }

    Result make(List<ExportFile> files, Function<InputRuns, Mapping> mappings) {
        List<Parsed> parsed = files.stream().map(Parser::parse).toList();
        parsed.forEach(Scrubber::verifyOwnBalances);
        InputRuns runs = InputRuns.collect(parsed);
        Mapping m = mappings.apply(runs);
        if (m.isIdentity()) {
            throw new IllegalArgumentException("samples are never written with the identity mapping");
        }
        int[] numbers = numbers(parsed);

        Map<Layout, Integer> rows = new LinkedHashMap<>();
        List<Sample> samples = new ArrayList<>();
        List<Set<Integer>> inCuts = new ArrayList<>();
        for (int f = 0; f < parsed.size(); f++) {
            Parsed p = parsed.get(f);
            String[][] out = scrubber.map(p, m);
            List<Integer> all = p.rows();
            if (all.isEmpty()) {
                throw new ScrubException(p.name(), 0, null, "the file has no data rows");
            }
            rows.merge(p.layout(), all.size(), Integer::sum);
            Recompute.apply(p, all, Scrubber.amounts(m), out);
            List<Sample> cuts = cut(p, out, all, numbers[f]);
            samples.addAll(cuts);
            inCuts.add(cuts.stream().flatMap(s -> s.records().stream()).collect(Collectors.toSet()));
        }

        for (Sample s : samples) {
            byte[] again = scrubber.identity(List.of(s.file())).get(0).bytes();
            if (!Arrays.equals(again, s.file().bytes())) {
                throw new ScrubException(s.file().name(), 0, null, "the cut is not kept byte for byte by the identity run");
            }
        }
        LeakCheck.check(samples.stream().map(Sample::file).toList(), runs, allow);
        int[] shapes = shapes(parsed, inCuts);
        if (shapes[1] != shapes[0]) {
            throw new ScrubException(null, 0, null, (shapes[0] - shapes[1]) + " census shapes have no row in a cut");
        }
        return new Result(rows, shapes[0], shapes[1], samples);
    }

    /** Census shapes of the input, and how many of them have a row in {@code inCuts} of its file. */
    private int[] shapes(List<Parsed> parsed, List<Set<Integer>> inCuts) {
        Map<Census.Shape, Boolean> shapes = new HashMap<>();
        for (int f = 0; f < parsed.size(); f++) {
            Parsed p = parsed.get(f);
            List<CsvRecord> recs = p.records().subList(p.firstRow(), p.records().size());
            Map<List<String>, Integer> groups = new HashMap<>();
            recs.forEach(r -> groups.merge(Census.groupKey(p.layout(), r), 1, Integer::sum));
            for (int i = 0; i < recs.size(); i++) {
                CsvRecord r = recs.get(i);
                Census.Shape s = new Census.Shape(p.layout().name(), census.cells(p.layout(), r),
                        groups.get(Census.groupKey(p.layout(), r)));
                shapes.merge(s, inCuts.get(f).contains(p.firstRow() + i), Boolean::logicalOr);
            }
        }
        return new int[] {shapes.size(), (int) shapes.values().stream().filter(b -> b).count()};
    }

    /** Per input file, its number among its layout's files: oldest first by first date, then input order. */
    private static int[] numbers(List<Parsed> parsed) {
        int[] numbers = new int[parsed.size()];
        for (Layout l : Layout.ALL) {
            List<Integer> mine = new ArrayList<>();
            for (int f = 0; f < parsed.size(); f++) {
                if (parsed.get(f).layout() == l) {
                    mine.add(f);
                }
            }
            mine.sort(Comparator.comparing((Integer f) -> firstDate(parsed.get(f)),
                    Comparator.nullsLast(Comparator.naturalOrder())));
            for (int n = 0; n < mine.size(); n++) {
                numbers[mine.get(n)] = n + 1;
            }
        }
        return numbers;
    }

    /** Earliest date of the file's first date column; null if it has none. */
    private static LocalDate firstDate(Parsed p) {
        LocalDate min = null;
        for (int i = p.firstRow(); i < p.records().size(); i++) {
            LocalDate d = date(p, p.records().get(i).fields().get(dateColumn(p)).value());
            min = min == null || (d != null && d.isBefore(min)) ? d : min;
        }
        return min;
    }

    private static int dateColumn(Parsed p) {
        return Census.firstDateColumn(p.layout());
    }

    private static LocalDate date(Parsed p, String text) {
        return text.isEmpty() ? null : Cells.date(text, (Role.Date) p.layout().columns().get(dateColumn(p)).role());
    }

    private List<Sample> cut(Parsed p, String[][] out, List<Integer> all, int number) {
        boolean newestFirst = p.layout().format() != Layout.Format.BOFA;
        List<Integer> chrono = new ArrayList<>(all);
        if (newestFirst) {
            chrono = chrono.reversed();
        }
        int dc = dateColumn(p);
        List<LocalDate> dates = new ArrayList<>();
        for (int i : chrono) {
            LocalDate d = date(p, out[i][dc]);
            if (d == null) {
                throw p.stop(i, dc, "row has no date");
            }
            dates.add(d);
        }
        Cuts.Cut c;
        try {
            c = Cuts.place(dates);
        } catch (IllegalArgumentException e) {
            throw new ScrubException(p.name(), 0, null, e.getMessage());
        }
        List<Sample> result = new ArrayList<>();
        result.add(sample(p, out, chrono.subList(0, c.earlyEnd()), dates.subList(0, c.earlyEnd()), newestFirst,
                number, EARLY));
        result.add(sample(p, out, chrono.subList(c.lateStart(), chrono.size()),
                dates.subList(c.lateStart(), chrono.size()), newestFirst, number, LATE));
        return result;
    }

    private static Sample sample(Parsed p, String[][] out, List<Integer> chrono, List<LocalDate> dates,
            boolean newestFirst, int number, String cut) {
        List<Integer> rows = newestFirst ? chrono.reversed() : chrono;
        String[][] values = p.layout().format() == Layout.Format.BOFA ? bofaPreamble(p, out, rows) : out;
        String path = Sample.path(p.layout(), number, cut);
        ExportFile file = Scrubber.assemble(path, p, values, rows);
        YearMonth first = YearMonth.from(dates.stream().min(Comparator.naturalOrder()).orElseThrow());
        YearMonth last = YearMonth.from(dates.stream().max(Comparator.naturalOrder()).orElseThrow());
        return new Sample(p.layout(), number, cut, file, rows, first, last);
    }

    /**
     * A copy of {@code out} whose preamble and beginning-balance row describe just {@code rows}:
     * beginning balance before the first row, totals of the rows, ending balance of the last, and
     * the first and last row dates.
     */
    private static String[][] bofaPreamble(Parsed p, String[][] out, List<Integer> rows) {
        String[][] c = out.clone();
        for (int i = 0; i <= Parsed.BOFA_META; i++) {
            c[i] = out[i].clone();
        }
        int date = p.layout().index("Date");
        int amt = p.layout().index("Amount");
        int bal = p.layout().index("Running Bal.");
        int summary = 2;
        int first = rows.getFirst();
        int last = rows.getLast();
        Recompute.Totals totals = Recompute.Totals.of(p,
                rows.stream().mapToLong(i -> Cells.money(out[i][amt], true)).toArray());
        long begin = Cells.money(out[first][bal], true) - Cells.money(out[first][amt], true);
        String firstDate = out[first][date];
        c[1][0] = Layout.BEGIN + firstDate;
        c[1][summary] = Cells.formatMoney(begin, true);
        c[2][summary] = Cells.formatMoney(totals.credits(), true);
        c[3][summary] = Cells.formatMoney(totals.debits(), true);
        c[4][0] = Layout.ENDING + out[last][date];
        c[4][summary] = out[last][bal];
        String[] meta = c[Parsed.BOFA_META];
        meta[date] = firstDate;
        meta[1] = Layout.BEGIN + firstDate;
        meta[bal] = Cells.formatMoney(begin, true);
        return c;
    }
}
