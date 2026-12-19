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
import java.util.List;

/** Reads an input file, picks its layout by exact first line, and checks every cell against its role. */
final class Parser {
    private Parser() {}

    static Parsed parse(ExportFile file) {
        CsvFile csv;
        try {
            csv = CsvReader.read(file.bytes());
        } catch (CsvFormatException e) {
            throw new ScrubException(file.name(), e.lineNo(), null, "malformed CSV");
        }
        List<CsvRecord> recs = csv.records();
        Layout layout = detect(recs);
        if (layout == null) {
            throw new ScrubException(file.name(), 1, null, "no layout claims the file");
        }
        Parsed p = new Parsed(file.name(), layout, csv, firstRow(layout));
        if (layout.format() == Layout.Format.BOFA) {
            bofaPreamble(p);
        }
        for (int i = p.firstRow(); i < recs.size(); i++) {
            row(p, i);
        }
        return p;
    }

    /** The layout whose detect line is exactly the first record, or null. */
    static Layout detect(List<CsvRecord> recs) {
        return recs.isEmpty() ? null : Layout.ALL.stream()
                .filter(l -> exact(recs.get(0), l.detectLine()))
                .findFirst()
                .orElse(null);
    }

    /** Index of the first data row: for BofA the row after the beginning-balance row. */
    static int firstRow(Layout layout) {
        return layout.format() == Layout.Format.BOFA ? Parsed.BOFA_META + 1 : 1;
    }

    private static boolean exact(CsvRecord r, List<String> values) {
        List<CsvField> f = r.fields();
        if (f.size() != values.size()) {
            return false;
        }
        for (int i = 0; i < f.size(); i++) {
            if (f.get(i).quoted() || !f.get(i).value().equals(values.get(i))) {
                return false;
            }
        }
        return true;
    }

    private static void bofaPreamble(Parsed p) {
        List<CsvRecord> recs = p.records();
        if (recs.size() <= Parsed.BOFA_META) {
            throw new ScrubException(p.name(), 0, null, "file ends before the beginning-balance row");
        }
        LocalDate begin = summary(p, 1, Layout.BEGIN, true);
        summary(p, 2, Layout.CREDITS, false);
        summary(p, 3, Layout.DEBITS, false);
        summary(p, 4, Layout.ENDING, true);
        if (!exact(recs.get(5), List.of(""))) {
            throw p.stop(5, 0, "expected the empty line after the summary");
        }
        if (!exact(recs.get(Parsed.BOFA_HEADER), Layout.BOFA.header())) {
            throw p.stop(Parsed.BOFA_HEADER, 0, "header differs from the layout");
        }
        int m = Parsed.BOFA_META;
        fieldCount(p, m);
        List<CsvField> f = recs.get(m).fields();
        Role.Date dateRole = (Role.Date) Layout.BOFA.columns().get(0).role();
        LocalDate date = checked(p, m, 0, () -> Cells.date(f.get(0).value(), dateRole));
        String desc = f.get(1).value();
        if (!desc.startsWith(Layout.BEGIN)) {
            throw p.stop(m, 1, "beginning-balance row description differs from the layout");
        }
        LocalDate descDate = checked(p, m, 1, () -> Cells.date(desc.substring(Layout.BEGIN.length()), dateRole));
        if (!f.get(2).value().isEmpty()) {
            throw p.stop(m, 2, "beginning-balance row has an amount");
        }
        checked(p, m, 3, () -> Cells.money(f.get(3).value(), true));
        if (!date.equals(begin) || !descDate.equals(begin)) {
            throw p.stop(m, 0, "beginning-balance row date differs from the summary");
        }
    }

    /** Checks one summary line: {@code label} exactly, or {@code label} then a date; then an empty cell and an amount. */
    private static LocalDate summary(Parsed p, int i, String label, boolean dated) {
        List<CsvField> f = p.records().get(i).fields();
        if (f.size() != 3) {
            throw p.stop(i, 0, "expected 3 fields, found " + f.size());
        }
        String text = f.get(0).value();
        LocalDate date = null;
        if (dated && text.startsWith(label)) {
            Role.Date role = (Role.Date) Layout.BOFA.columns().get(0).role();
            date = checked(p, i, 0, () -> Cells.date(text.substring(label.length()), role));
        } else if (dated || !text.equals(label)) {
            throw p.stop(i, 0, "summary line text differs from the layout");
        }
        if (!f.get(1).value().isEmpty()) {
            throw p.stop(i, 1, "summary line has text where the layout has none");
        }
        checked(p, i, 2, () -> Cells.money(f.get(2).value(), true));
        return date;
    }

    private static void fieldCount(Parsed p, int i) {
        int found = p.records().get(i).fields().size();
        int expected = p.layout().columns().size();
        if (found != expected) {
            throw new ScrubException(p.name(), p.records().get(i).lineNo(), null,
                    "expected " + expected + " fields, found " + found);
        }
    }

    private static void row(Parsed p, int i) {
        fieldCount(p, i);
        Layout l = p.layout();
        List<CsvField> f = p.records().get(i).fields();
        for (int c = 0; c < f.size(); c++) {
            String v = f.get(c).value();
            if (v.isEmpty()) {
                continue;
            }
            switch (l.columns().get(c).role()) {
                case Role.Date d -> checked(p, i, c, () -> Cells.date(v, d));
                case Role.Time t -> {
                    if (!Cells.isTime(v)) {
                        throw p.stop(i, c, "time not in the form h:mm AM or h:mm PM");
                    }
                }
                case Role.Amount a -> checked(p, i, c, () -> Cells.money(v, l.groupedNumbers()));
                case Role.Derived d -> checked(p, i, c,
                        () -> d.points() ? Cells.points(v) : Cells.money(v, l.groupedNumbers()));
                case Role.Enumerated e -> {
                    if (!e.values().contains(v)) {
                        throw p.stop(i, c, "value not in the format's list");
                    }
                }
                case Role.Text t -> {}
            }
        }
        switch (l.format()) {
            case BOFA -> {
                required(p, i, l.index("Amount"), "row has no amount");
                required(p, i, l.index("Running Bal."), "row has no balance");
            }
            case ROBINHOOD -> {
                int bal = l.index("Balance");
                if (f.get(l.index("Status")).value().equals("Posted")) {
                    required(p, i, l.index("Amount"), "posted row has no amount");
                    required(p, i, bal, "posted row has no balance");
                } else if (!f.get(bal).value().isEmpty()) {
                    throw p.stop(i, bal, "row that is not posted has a balance");
                }
                if (!f.get(l.index("Points")).value().isEmpty()) {
                    required(p, i, l.index("Amount"), "row has points but no amount");
                }
            }
            case CITI, APPLE -> {}
        }
    }

    private static void required(Parsed p, int i, int c, String problem) {
        if (p.records().get(i).fields().get(c).value().isEmpty()) {
            throw p.stop(i, c, problem);
        }
    }

    private interface Check<T> {
        T run();
    }

    private static <T> T checked(Parsed p, int i, int c, Check<T> check) {
        try {
            return check.run();
        } catch (IllegalArgumentException e) {
            throw p.stop(i, c, e.getMessage());
        }
    }
}
