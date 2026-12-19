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
import budget.core.csv.CsvFormatException;
import budget.core.csv.CsvReader;
import budget.core.csv.CsvRecord;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Describes export files by row shapes built only from things safe to print: layout and column
 * words, allow-listed words, the census's own labels, signs and counts. Reads leniently, so it also
 * describes files the scrubber stops on.
 */
public final class Census {
    /** Words the census itself writes into shapes. */
    static final Set<String> LABELS = Set.of(
            "empty", "date", "time", "zero", "comma", "quote", "nonascii", "linebreak", "misfit");
    /** Everything but letters a shape may hold. */
    private static final String SHAPE_PUNCTUATION = " \"_+-?";
    static final String UNKNOWN = "?";
    static final String GAP = "_";

    /**
     * One row's description.
     *
     * @param cells one entry per column: a label, an enumerated value, a sign or a word sequence
     * @param group size of the row's group of rows identical in every non-derived column; 1 if none
     */
    public record Shape(String layout, List<String> cells, int group) {
        public Shape {
            cells = List.copyOf(cells);
        }
    }

    /**
     * What the census reports for one file.
     *
     * @param problem why the file could not be described, or null
     * @param enumCounts per enumerated column, rows per value; unknown values under {@value #UNKNOWN}
     * @param groupsBySize number of identical-row groups per group size
     * @param lineEnds record terminators by name ({@code CRLF}, {@code LF}, {@code CR})
     */
    public record FileReport(
            String label,
            Layout layout,
            String problem,
            int rows,
            YearMonth first,
            YearMonth last,
            Map<String, Map<String, Integer>> enumCounts,
            Map<Integer, Integer> groupsBySize,
            Map<String, Integer> lineEnds,
            boolean bom,
            boolean finalNewline,
            Map<Shape, Integer> shapes) {}

    private final AllowList allow;

    public Census(AllowList allow) {
        this.allow = allow;
    }

    public List<FileReport> of(List<ExportFile> files) {
        return files.stream().map(this::file).toList();
    }

    FileReport file(ExportFile f) {
        CsvFile csv;
        try {
            csv = CsvReader.read(f.bytes());
        } catch (CsvFormatException e) {
            return failed(f.name(), "malformed CSV at line " + e.lineNo());
        }
        List<CsvRecord> recs = csv.records();
        Layout layout = Parser.detect(recs);
        if (layout == null) {
            return failed(f.name(), "no layout claims the file");
        }
        int first = Math.min(Parser.firstRow(layout), recs.size());
        List<CsvRecord> rows = recs.subList(first, recs.size());

        Map<List<String>, Integer> groupKeys = new HashMap<>();
        for (CsvRecord r : rows) {
            groupKeys.merge(groupKey(layout, r), 1, Integer::sum);
        }
        Map<Integer, Integer> groupsBySize = new TreeMap<>();
        for (int size : groupKeys.values()) {
            if (size > 1) {
                groupsBySize.merge(size, 1, Integer::sum);
            }
        }

        Map<String, Map<String, Integer>> enumCounts = new LinkedHashMap<>();
        for (Layout.Column c : layout.columns()) {
            if (c.role() instanceof Role.Enumerated) {
                enumCounts.put(c.name(), new TreeMap<>());
            }
        }
        Map<Shape, Integer> shapes = new LinkedHashMap<>();
        int dateColumn = firstDateColumn(layout);
        Role.Date dateRole = (Role.Date) layout.columns().get(dateColumn).role();
        YearMonth min = null;
        YearMonth max = null;
        for (CsvRecord r : rows) {
            shapes.merge(new Shape(layout.name(), cells(layout, r), groupKeys.get(groupKey(layout, r))), 1, Integer::sum);
            List<CsvField> f2 = r.fields();
            for (int c = 0; c < Math.min(f2.size(), layout.columns().size()); c++) {
                if (layout.columns().get(c).role() instanceof Role.Enumerated e) {
                    String v = f2.get(c).value();
                    enumCounts.get(layout.columns().get(c).name()).merge(e.values().contains(v) ? v : UNKNOWN, 1, Integer::sum);
                }
            }
            if (dateColumn < f2.size()) {
                try {
                    YearMonth ym = YearMonth.from(Cells.date(f2.get(dateColumn).value(), dateRole));
                    min = min == null || ym.isBefore(min) ? ym : min;
                    max = max == null || ym.isAfter(max) ? ym : max;
                } catch (IllegalArgumentException e) {
                    // not a date: left out of the range; its shape still says "date"
                }
            }
        }

        Map<String, Integer> lineEnds = new TreeMap<>();
        for (CsvRecord r : recs) {
            switch (r.terminator()) {
                case "\r\n" -> lineEnds.merge("CRLF", 1, Integer::sum);
                case "\n" -> lineEnds.merge("LF", 1, Integer::sum);
                case "\r" -> lineEnds.merge("CR", 1, Integer::sum);
                default -> {}
            }
        }
        boolean finalNewline = !recs.isEmpty() && !recs.getLast().terminator().isEmpty();
        return new FileReport(f.name(), layout, null, rows.size(), min, max, enumCounts, groupsBySize, lineEnds,
                csv.bom(), finalNewline, shapes);
    }

    private static FileReport failed(String label, String problem) {
        return new FileReport(label, null, problem, 0, null, null, Map.of(), Map.of(), Map.of(), false, false, Map.of());
    }

    static int firstDateColumn(Layout layout) {
        for (int c = 0; c < layout.columns().size(); c++) {
            if (layout.columns().get(c).role() instanceof Role.Date) {
                return c;
            }
        }
        throw new IllegalStateException("layout has no date column");
    }

    /** The non-derived cells of a row: what makes rows identical, and a row the same row in another file. */
    static List<String> groupKey(Layout layout, CsvRecord r) {
        List<String> key = new ArrayList<>();
        List<CsvField> f = r.fields();
        for (int c = 0; c < f.size(); c++) {
            if (c >= layout.columns().size() || !(layout.columns().get(c).role() instanceof Role.Derived)) {
                key.add(f.get(c).value());
            }
        }
        return key;
    }

    List<String> cells(Layout layout, CsvRecord r) {
        List<CsvField> f = r.fields();
        if (f.size() != layout.columns().size()) {
            return List.of("misfit");
        }
        List<String> cells = new ArrayList<>();
        for (int c = 0; c < f.size(); c++) {
            String v = f.get(c).value();
            String shape = v.isEmpty() ? "empty" : switch (layout.columns().get(c).role()) {
                case Role.Date d -> "date";
                case Role.Time t -> "time";
                case Role.Enumerated e -> e.values().contains(v) ? v : UNKNOWN;
                case Role.Amount a -> sign(v);
                case Role.Derived d -> sign(v);
                case Role.Text t -> text(v);
            };
            cells.add(f.get(c).quoted() ? '"' + shape + '"' : shape);
        }
        return cells;
    }

    private static String sign(String v) {
        if (v.startsWith("-")) {
            return "-";
        }
        return v.chars().filter(Character::isDigit).allMatch(ch -> ch == '0') ? "zero" : "+";
    }

    /** Allow-listed words in order, each stretch of anything else between them as {@value #GAP}, then flags. */
    String text(String v) {
        List<String> words = new ArrayList<>();
        boolean gap = false;
        for (Runs.Run run : Runs.split(v)) {
            if (run.kind() == Runs.Kind.LETTERS && allow.contains(run.text())) {
                if (gap) {
                    words.add(GAP);
                    gap = false;
                }
                words.add(run.text());
            } else if (run.kind() != Runs.Kind.OTHER || !run.text().isBlank()) {
                gap = true;
            }
        }
        if (gap) {
            words.add(GAP);
        }
        StringBuilder sb = new StringBuilder(String.join(" ", words));
        if (v.indexOf(',') >= 0) {
            sb.append(" +comma");
        }
        if (v.indexOf('"') >= 0) {
            sb.append(" +quote");
        }
        if (v.chars().anyMatch(ch -> ch > 127)) {
            sb.append(" +nonascii");
        }
        if (v.indexOf('\n') >= 0 || v.indexOf('\r') >= 0) {
            sb.append(" +linebreak");
        }
        return sb.toString();
    }

    /**
     * True if every letter run of {@code text} is allow-listed, one of the layout's own words or a
     * census label, and it holds no digit.
     */
    boolean safe(String text, Layout layout) {
        Set<String> own = layout.structuralWords();
        for (Runs.Run run : Runs.split(text)) {
            switch (run.kind()) {
                case DIGITS -> {
                    return false;
                }
                case LETTERS -> {
                    if (!allow.contains(run.text()) && !own.contains(run.text().toLowerCase(Locale.ROOT))
                            && !LABELS.contains(run.text())) {
                        return false;
                    }
                }
                case OTHER -> {
                    if (!run.text().chars().allMatch(ch -> SHAPE_PUNCTUATION.indexOf(ch) >= 0)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    boolean safe(Shape s, Layout layout) {
        return s.cells().stream().allMatch(c -> safe(c, layout));
    }

    /**
     * The census as text lines: one block per file, then one shape table per layout. A shape that
     * fails {@link #safe(Shape, Layout)} is not printed, only counted.
     */
    List<String> render(List<FileReport> reports) {
        List<String> out = new ArrayList<>();
        Map<Layout, Map<Shape, Integer>> byLayout = new LinkedHashMap<>();
        Map<Layout, List<String>> labels = new LinkedHashMap<>();
        for (Layout l : Layout.ALL) {
            byLayout.put(l, new LinkedHashMap<>());
            labels.put(l, new ArrayList<>());
        }
        for (FileReport r : reports) {
            if (r.problem() != null) {
                out.add(r.label() + "  " + r.problem());
                continue;
            }
            Layout l = r.layout();
            labels.get(l).add(r.label());
            r.shapes().forEach((shape, n) -> byLayout.get(l).merge(shape, n, Integer::sum));
            out.add(r.label() + "  " + l.name() + "  rows " + r.rows()
                    + "  dates " + (r.first() == null ? "none" : r.first() + " to " + r.last())
                    + "  line ends " + counts(r.lineEnds())
                    + "  BOM " + (r.bom() ? "yes" : "no")
                    + "  final newline " + (r.finalNewline() ? "yes" : "no"));
            r.enumCounts().forEach((column, values) -> {
                List<String> parts = new ArrayList<>();
                values.forEach((v, n) -> parts.add((safe(v, l) ? v : "(withheld)") + " " + n));
                out.add("  " + column + ": " + String.join(", ", parts));
            });
            List<String> groups = new ArrayList<>();
            r.groupsBySize().forEach((size, n) -> groups.add("size " + size + ": " + n));
            out.add("  identical-row groups: " + (groups.isEmpty() ? "none" : String.join(", ", groups)));
        }
        for (var e : byLayout.entrySet()) {
            Layout l = e.getKey();
            Map<Shape, Integer> shapes = e.getValue();
            if (labels.get(l).isEmpty()) {
                continue;
            }
            int rows = shapes.values().stream().mapToInt(Integer::intValue).sum();
            out.add("");
            out.add(l.name() + ": " + shapes.size() + " shapes over " + rows + " rows in "
                    + String.join(", ", labels.get(l)));
            out.add("  columns: " + String.join(" | ", l.header()) + " | group");
            int withheld = 0;
            int withheldRows = 0;
            List<Map.Entry<Shape, Integer>> sorted = new ArrayList<>(shapes.entrySet());
            sorted.sort(Map.Entry.<Shape, Integer>comparingByValue().reversed()
                    .thenComparing(x -> String.join("|", x.getKey().cells()))
                    .thenComparing(x -> x.getKey().group(), Comparator.naturalOrder()));
            for (var s : sorted) {
                if (!safe(s.getKey(), l)) {
                    withheld++;
                    withheldRows += s.getValue();
                    continue;
                }
                String group = s.getKey().group() > 1 ? " | group " + s.getKey().group() : "";
                out.add(String.format(Locale.ROOT, "  %6d  %s%s", s.getValue(), String.join(" | ", s.getKey().cells()), group));
            }
            out.add("  withheld shapes: " + withheld + (withheld > 0 ? " (" + withheldRows + " rows)" : ""));
        }
        return out;
    }

    private static String counts(Map<String, Integer> lineEnds) {
        if (lineEnds.isEmpty()) {
            return "none";
        }
        if (lineEnds.size() == 1) {
            return lineEnds.keySet().iterator().next();
        }
        List<String> parts = new ArrayList<>();
        lineEnds.forEach((k, n) -> parts.add(k + " " + n));
        return "mixed (" + String.join(", ", parts) + ")";
    }
}
