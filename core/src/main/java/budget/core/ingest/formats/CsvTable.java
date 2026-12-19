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

import budget.core.csv.CsvField;
import budget.core.csv.CsvRecord;
import budget.core.ingest.CheckList;
import budget.core.ingest.Observation;
import budget.core.ingest.ParsedFile;
import budget.core.ingest.RawRecord;
import budget.core.ingest.RecordKind;
import budget.core.ingest.SourceFormat;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * The table of a CSV export, a header line and the data rows under it, and the one way every format reads it
 * (01 §1, §6). A format gives what is its own: the header it expects, the ids of its structure checks, its
 * rule for one row and the kind of record a row is. What is the same for all of them is here:
 * <ul>
 *   <li>The header check passes when the line is exactly the header. Where there is no line for it the check
 *       fails, unless malformed CSV cut the file short: then it is not evaluated.
 *   <li>A row with another number of fields than the header fails the field-count check. Any other row goes
 *       to the row rule, with its values by header name in column order.
 *   <li>A row is a record, and one of the rows the format goes on with, while all above it was sound: what
 *       the format read before the table, the header, and every row above. So the records are the data rows
 *       before the first problem; the rows after it are still checked. Malformed CSV further down is no such
 *       problem: it only cuts the file short.
 *   <li>The field-count check and the row checks that no row failed pass only when the whole file was seen.
 *   <li>Self-checks run, and observations are made, only when no {@code ERROR} check failed.
 * </ul>
 *
 * @param <R> a data row as the format reads it
 */
public final class CsvTable<R> {
    /** A format's rule for one data row that has the header's number of fields. */
    @FunctionalInterface
    public interface RowRule<R> {
        /** The row as the format reads it, or null once it has failed every row check the row breaks. */
        R read(int lineNo, Map<String, String> fields, CheckList checks);
    }

    /** The data rows before the first problem: as records, and as the format read them. */
    public record Rows<R>(List<RawRecord> records, List<R> data) {
        public Rows {
            records = List.copyOf(records);
            data = List.copyOf(data);
        }
    }

    private final List<String> columns;
    private final String csvCheck;
    private final String headerCheck;
    private final String fieldCountCheck;
    private final List<String> rowChecks;
    private final RowRule<R> rule;
    private final Function<R, RecordKind> kind;

    /**
     * {@code columns} are the header's names. The checks are the format's ids for well-formed CSV, the header,
     * the number of fields, and those its row rule may fail; the format has declared them all.
     */
    public CsvTable(List<String> columns, String csvCheck, String headerCheck, String fieldCountCheck,
            List<String> rowChecks, RowRule<R> rule, Function<R, RecordKind> kind) {
        this.columns = List.copyOf(columns);
        this.csvCheck = csvCheck;
        this.headerCheck = headerCheck;
        this.fieldCountCheck = fieldCountCheck;
        this.rowChecks = List.copyOf(rowChecks);
        this.rule = rule;
        this.kind = kind;
    }

    /** What the format makes of a file that is this table and nothing else, so that its header is line 1. */
    public ParsedFile parse(SourceFormat format, CheckList checks, byte[] bytes,
            BiConsumer<List<R>, CheckList> selfChecks, Function<List<R>, List<Observation>> observations) {
        Rows<R> rows = rows(FormatSupport.readRows(bytes, checks, csvCheck), checks, "line 1");
        return parsed(format, checks, rows, Map.of(), selfChecks, observations);
    }

    /** The rows of a table that has something above it: {@code lines} are its header line and all after it. */
    public Rows<R> below(List<CsvRecord> lines, CheckList checks) {
        return rows(lines, checks, "header line");
    }

    /** The end of every parse: the self-checks and the observations of a file with no failed {@code ERROR}. */
    public static <R> ParsedFile parsed(SourceFormat format, CheckList checks, Rows<R> rows, Map<String, String> facts,
            BiConsumer<List<R>, CheckList> selfChecks, Function<List<R>, List<Observation>> observations) {
        if (!checks.anyErrorFailed()) {
            selfChecks.accept(rows.data(), checks);
        }
        List<Observation> made = checks.anyErrorFailed() ? List.of() : observations.apply(rows.data());
        return new ParsedFile(format.id(), format.parserVersion(), rows.records(), made, checks.list(), facts);
    }

    private Rows<R> rows(List<CsvRecord> lines, CheckList checks, String headerName) {
        boolean complete = !checks.failed(csvCheck);
        List<RawRecord> records = new ArrayList<>();
        List<R> data = new ArrayList<>();
        if (lines.isEmpty()) {
            if (complete) {
                checks.fail(headerCheck, "no header line", null);
            }
            return new Rows<>(records, data);
        }
        CsvRecord header = lines.getFirst();
        if (header.fields().stream().map(CsvField::value).toList().equals(columns)) {
            checks.pass(headerCheck);
        } else {
            checks.fail(headerCheck, headerName + " is not " + String.join(",", columns), header.lineNo());
        }
        boolean intact = checks.list().stream().allMatch(c -> c.passed() || c.id().equals(csvCheck));
        for (CsvRecord line : lines.subList(1, lines.size())) {
            Map<String, String> fields = fields(line, checks);
            R row = fields == null ? null : rule.read(line.lineNo(), fields, checks);
            intact &= row != null;
            if (intact) {
                records.add(new RawRecord(line.lineNo(), kind.apply(row), fields));
                data.add(row);
            }
        }
        if (complete) {
            checks.pass(fieldCountCheck);
            rowChecks.forEach(checks::pass);
        }
        return new Rows<>(records, data);
    }

    /** The values of a data row by header name, in column order; null if it has another number of fields. */
    private Map<String, String> fields(CsvRecord line, CheckList checks) {
        List<CsvField> values = line.fields();
        if (values.size() != columns.size()) {
            checks.fail(fieldCountCheck, "expected " + columns.size() + " fields, found " + values.size(),
                    line.lineNo());
            return null;
        }
        Map<String, String> fields = new LinkedHashMap<>();
        for (int i = 0; i < columns.size(); i++) {
            fields.put(columns.get(i), values.get(i).value());
        }
        return fields;
    }
}
