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

import budget.core.csv.CsvField;
import budget.core.csv.CsvFile;
import budget.core.csv.CsvRecord;
import budget.core.csv.CsvWriter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.LongUnaryOperator;

/**
 * Scrubs a set of export files as one run: read and check, verify each file's own balances,
 * map, recompute, write, and check the output for leaks. Bytes in, bytes out.
 */
public final class Scrubber {
    private final AllowList allow;

    public Scrubber(AllowList allow) {
        this.allow = Objects.requireNonNull(allow);
    }

    /** A keyed run, leak-checked. The key is at least 32 bytes. */
    public List<ExportFile> scrub(List<ExportFile> files, byte[] key) {
        byte[] k = key.clone();
        return run(files, runs -> new KeyedMapping(k, runs, reservedWords()));
    }

    /** An identity run: shows structure is kept. Its output is the input, so it is not leak-checked. */
    public List<ExportFile> identity(List<ExportFile> files) {
        return run(files, runs -> Mapping.identity());
    }

    /** Runs with any mapping; every mapping but the identity is leak-checked. */
    List<ExportFile> run(List<ExportFile> files, Function<InputRuns, Mapping> mappings) {
        List<Parsed> parsed = files.stream().map(Parser::parse).toList();
        InputRuns runs = InputRuns.collect(parsed);
        Mapping mapping = mappings.apply(runs);
        List<ExportFile> out = new ArrayList<>();
        for (Parsed p : parsed) {
            out.add(scrub(p, mapping));
        }
        if (!mapping.isIdentity()) {
            LeakCheck.check(out, runs, allow);
        }
        return List.copyOf(out);
    }

    /** Lower-cased words no generated word may equal: the allow-list and every layout's own words. */
    Set<String> reservedWords() {
        Set<String> words = new HashSet<>(allow.lowerTokens());
        for (Layout l : Layout.ALL) {
            words.addAll(l.structuralWords());
        }
        return words;
    }

    private ExportFile scrub(Parsed p, Mapping m) {
        verifyOwnBalances(p);
        String[][] out = map(p, m);
        Recompute.apply(p, p.rows(), amounts(m), out);
        return assemble(p.name(), p, out, p.rows());
    }

    /** Stops unless the file's own balances and totals come out unchanged when recomputed over all its rows. */
    static void verifyOwnBalances(Parsed p) {
        String[][] input = cells(p);
        String[][] check = copy(input);
        Recompute.apply(p, p.rows(), LongUnaryOperator.identity(), check);
        for (int i = 0; i < input.length; i++) {
            for (int f = 0; f < input[i].length; f++) {
                if (!input[i][f].equals(check[i][f])) {
                    throw p.stop(i, f, "the input's own balances or totals do not hold here");
                }
            }
        }
    }

    /** Every cell mapped; derived cells and BofA summary amounts null until {@link Recompute} fills them. */
    String[][] map(Parsed p, Mapping m) {
        String[][] out = cells(p);
        LongUnaryOperator amounts = amounts(m);
        if (p.layout().format() == Layout.Format.BOFA) {
            mapBofaPreamble(out, m);
        }
        for (int i = p.firstRow(); i < out.length; i++) {
            mapRow(p.layout(), out[i], m, amounts);
        }
        return out;
    }

    /** The mapping applied to signed cents: sign kept, zero stays zero. */
    static LongUnaryOperator amounts(Mapping m) {
        return x -> x == 0 ? 0 : x < 0 ? -m.amount(-x) : m.amount(x);
    }

    private static String[][] cells(Parsed p) {
        List<CsvRecord> recs = p.records();
        String[][] values = new String[recs.size()][];
        for (int i = 0; i < recs.size(); i++) {
            values[i] = recs.get(i).fields().stream().map(CsvField::value).toArray(String[]::new);
        }
        return values;
    }

    private static String[][] copy(String[][] values) {
        String[][] c = new String[values.length][];
        for (int i = 0; i < values.length; i++) {
            c[i] = values[i].clone();
        }
        return c;
    }

    /** Shifts the summary and beginning-balance dates; clears the amounts for recomputation. */
    private static void mapBofaPreamble(String[][] out, Mapping m) {
        Role.Date role = (Role.Date) Layout.BOFA.columns().get(0).role();
        int weeks = m.shiftWeeks();
        out[1][0] = Layout.BEGIN + Cells.shiftDate(out[1][0].substring(Layout.BEGIN.length()), role, weeks);
        out[4][0] = Layout.ENDING + Cells.shiftDate(out[4][0].substring(Layout.ENDING.length()), role, weeks);
        for (int i = 1; i <= 4; i++) {
            out[i][2] = null;
        }
        String[] meta = out[Parsed.BOFA_META];
        meta[0] = Cells.shiftDate(meta[0], role, weeks);
        meta[1] = Layout.BEGIN + Cells.shiftDate(meta[1].substring(Layout.BEGIN.length()), role, weeks);
        meta[3] = null;
    }

    private void mapRow(Layout l, String[] cells, Mapping m, LongUnaryOperator amounts) {
        for (int c = 0; c < cells.length; c++) {
            String v = cells[c];
            if (v.isEmpty()) {
                continue;
            }
            cells[c] = switch (l.columns().get(c).role()) {
                case Role.Date d -> Cells.shiftDate(v, d, m.shiftWeeks());
                case Role.Time t -> v;
                case Role.Enumerated e -> v;
                case Role.Amount a -> Cells.formatMoney(
                        amounts.applyAsLong(Cells.money(v, l.groupedNumbers())), l.groupedNumbers());
                case Role.Derived d -> null;
                case Role.Text t -> text(v, m);
            };
        }
    }

    private String text(String value, Mapping m) {
        StringBuilder sb = new StringBuilder(value.length());
        for (Runs.Run run : Runs.split(value)) {
            sb.append(switch (run.kind()) {
                case LETTERS -> allow.contains(run.text()) ? run.text() : m.letters(run.text());
                case DIGITS -> m.digits(run.text());
                case OTHER -> run.text();
            });
        }
        return sb.toString();
    }

    /**
     * Writes the records before {@code firstRow} and then the {@code kept} records with the values of
     * {@code out}, keeping each field's quoting, each record's line end, the BOM and a missing final newline.
     */
    static ExportFile assemble(String name, Parsed p, String[][] out, List<Integer> kept) {
        List<CsvRecord> recs = p.records();
        List<Integer> emit = new ArrayList<>();
        for (int i = 0; i < p.firstRow(); i++) {
            emit.add(i);
        }
        emit.addAll(kept);
        List<CsvRecord> result = new ArrayList<>();
        for (int i : emit) {
            CsvRecord r = recs.get(i);
            List<CsvField> fields = new ArrayList<>();
            for (int f = 0; f < out[i].length; f++) {
                if (out[i][f] == null) {
                    throw new IllegalStateException("derived cell left without a value");
                }
                fields.add(new CsvField(out[i][f], r.fields().get(f).quoted()));
            }
            result.add(new CsvRecord(r.lineNo(), fields, r.terminator()));
        }
        if (recs.getLast().terminator().isEmpty() && !result.isEmpty()) {
            CsvRecord last = result.removeLast();
            result.add(new CsvRecord(last.lineNo(), last.fields(), ""));
        }
        try {
            return new ExportFile(name, CsvWriter.write(new CsvFile(p.csv().bom(), result)));
        } catch (IllegalArgumentException e) {
            throw new ScrubException(name, 0, null, "output would not keep the input's structure");
        }
    }
}
