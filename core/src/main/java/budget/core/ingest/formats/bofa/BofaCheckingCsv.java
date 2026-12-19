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

package budget.core.ingest.formats.bofa;

import static budget.core.ingest.formats.FormatSupport.cents;
import static budget.core.ingest.formats.FormatSupport.readRows;
import static budget.core.ingest.formats.FormatSupport.usDate;

import budget.core.csv.CsvField;
import budget.core.csv.CsvRecord;
import budget.core.ingest.CheckList;
import budget.core.ingest.FileProbe;
import budget.core.ingest.Identity;
import budget.core.ingest.Observation;
import budget.core.ingest.ParsedFile;
import budget.core.ingest.RecordKind;
import budget.core.ingest.Severity;
import budget.core.ingest.SourceFormat;
import budget.core.ingest.Status;
import budget.core.ingest.formats.CsvTable;
import budget.core.ingest.formats.CsvTable.Rows;
import budget.core.model.Money;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Bank of America checking export (01 §2).
 *
 * <p>Checks, each reported at most once, in this order. Structure ({@code ERROR}):
 * <ul>
 *   <li>{@code bofa.csv}: well-formed UTF-8 CSV
 *   <li>{@code bofa.preamble}: title line and four summary lines in order, then one empty line
 *   <li>{@code bofa.header}: the header line is exact
 *   <li>{@code bofa.field-count}: four fields in every data row
 *   <li>{@code bofa.date}: every data row date is a valid {@code MM/DD/YYYY}
 *   <li>{@code bofa.amount}: every amount and balance parses; only the first data row may have no amount
 *   <li>{@code bofa.text}: no description contains U+001F, which identities cannot hold
 * </ul>
 * Self-checks, 01 §2 numbers 1 to 5:
 * <ul>
 *   <li>{@code bofa.ending-balance} ({@code ERROR}): beginning balance plus all amounts is the ending balance
 *   <li>{@code bofa.totals} ({@code ERROR}): credits and debits equal the summary totals
 *   <li>{@code bofa.balance-chain} ({@code ERROR}): each row's balance is the previous one plus its amount
 *   <li>{@code bofa.beginning-row} ({@code ERROR}): the beginning-balance row matches the summary
 *   <li>{@code bofa.date-order} ({@code WARN}): dates never decrease
 * </ul>
 * A good file reports all twelve. A check left nothing to look at by an earlier failure is not
 * reported: after a structure failure there are no self-checks, and {@code records} hold only the
 * data rows before the first problem. After malformed CSV only the lines before the problem are seen.
 */
public final class BofaCheckingCsv implements SourceFormat {
    public static final String ID = "bofa-checking-csv";

    public static final String CSV = "bofa.csv";
    public static final String PREAMBLE = "bofa.preamble";
    public static final String HEADER = "bofa.header";
    public static final String FIELD_COUNT = "bofa.field-count";
    public static final String DATE = "bofa.date";
    public static final String AMOUNT = "bofa.amount";
    public static final String TEXT = "bofa.text";
    public static final String ENDING_BALANCE = "bofa.ending-balance";
    public static final String TOTALS = "bofa.totals";
    public static final String BALANCE_CHAIN = "bofa.balance-chain";
    public static final String BEGINNING_ROW = "bofa.beginning-row";
    public static final String DATE_ORDER = "bofa.date-order";

    private static final List<String> TITLE = List.of("Description", "", "Summary Amt.");
    private static final List<String> COLUMNS = List.of("Date", "Description", "Amount", "Running Bal.");
    private static final List<String> SUMMARY_LABELS =
            List.of("Beginning balance as of ", "Total credits", "Total debits", "Ending balance as of ");
    private static final Pattern ACH =
            Pattern.compile("(.+?) DES:(.*?) ID:(.*?) INDN:(.*?) CO ID:(.*?) (PPD|WEB|CCD)");
    private static final Pattern CHECK_NO = Pattern.compile("Check (\\d+)");

    private record Summary(LocalDate beginDate, long begin, long credits, long debits, LocalDate endDate, long end) {}

    /** A structurally valid data row; {@code amount} is null for the beginning-balance row. */
    private record Row(int lineNo, LocalDate date, String description, Long amount, long balance) {}

    @Override
    public String id() {
        return ID;
    }

    @Override
    public int parserVersion() {
        return 1;
    }

    @Override
    public boolean detect(FileProbe probe) {
        List<String> lines = probe.lines();
        return probe.validUtf8() && !lines.isEmpty() && lines.getFirst().equals(String.join(",", TITLE))
                && lines.subList(1, lines.size()).contains(String.join(",", COLUMNS));
    }

    /**
     * The file is not its table alone: the summary comes first, then an empty line, and the table is what
     * follows that line. Without the empty line there is no table to read.
     */
    @Override
    public ParsedFile parse(byte[] bytes) {
        CheckList checks = new CheckList()
                .declare(Severity.ERROR, CSV, PREAMBLE, HEADER, FIELD_COUNT, DATE, AMOUNT, TEXT,
                        ENDING_BALANCE, TOTALS, BALANCE_CHAIN, BEGINNING_ROW)
                .declare(Severity.WARN, DATE_ORDER);
        List<CsvRecord> lines = readRows(bytes, checks, CSV);
        int blank = 0;
        while (blank < lines.size() && !isEmptyLine(lines.get(blank))) {
            blank++;
        }
        boolean summarised = blank < lines.size();
        if (!summarised && !checks.failed(CSV)) {
            checks.fail(PREAMBLE, "no empty line after the summary", null);
        }
        Map<String, String> facts = new LinkedHashMap<>();
        Summary summary = summarised ? preamble(lines.subList(0, blank), checks, facts) : null;
        Rows<Row> rows = summarised ? rows(lines.subList(blank + 1, lines.size()), checks)
                : new Rows<>(List.of(), List.of());
        return CsvTable.parsed(this, checks, rows, facts, (data, c) -> selfChecks(summary, data, c),
                BofaCheckingCsv::observations);
    }

    /** The rows of the table under the summary. Only the row right under the header may be the beginning balance. */
    private static Rows<Row> rows(List<CsvRecord> fromHeader, CheckList checks) {
        int beginning = fromHeader.size() > 1 ? fromHeader.get(1).lineNo() : 0;
        return new CsvTable<Row>(COLUMNS, CSV, HEADER, FIELD_COUNT, List.of(DATE, AMOUNT, TEXT),
                (line, fields, c) -> row(line, fields, line == beginning, c),
                row -> row.amount() == null ? RecordKind.META : RecordKind.TXN).below(fromHeader, checks);
    }

    private static boolean isEmptyLine(CsvRecord r) {
        return r.fields().size() == 1 && !r.fields().getFirst().quoted() && r.fields().getFirst().value().isEmpty();
    }

    private static Summary preamble(List<CsvRecord> lines, CheckList checks, Map<String, String> facts) {
        if (lines.size() != 1 + SUMMARY_LABELS.size()) {
            checks.fail(PREAMBLE, "expected 5 lines before the empty line, found " + lines.size(), null);
            return null;
        }
        if (!lines.getFirst().fields().stream().map(CsvField::value).toList().equals(TITLE)) {
            checks.fail(PREAMBLE, "first line is not " + String.join(",", TITLE), lines.getFirst().lineNo());
            return null;
        }
        LocalDate[] dates = new LocalDate[SUMMARY_LABELS.size()];
        long[] amounts = new long[SUMMARY_LABELS.size()];
        for (int i = 0; i < SUMMARY_LABELS.size(); i++) {
            CsvRecord r = lines.get(i + 1);
            List<CsvField> f = r.fields();
            String expected = SUMMARY_LABELS.get(i);
            boolean dated = expected.endsWith(" ");
            String label = f.getFirst().value();
            if (dated && label.startsWith(expected)) {
                dates[i] = usDate(label.substring(expected.length()));
            }
            Long amount = f.size() == 3 && f.get(1).value().isEmpty() ? cents(f.get(2).value()) : null;
            if ((dated ? dates[i] == null : !label.equals(expected)) || amount == null) {
                checks.fail(PREAMBLE, "line is not '" + expected + (dated ? "MM/DD/YYYY" : "") + ",,<amount>'",
                        r.lineNo());
                return null;
            }
            amounts[i] = amount;
        }
        Summary s = new Summary(dates[0], amounts[0], amounts[1], amounts[2], dates[3], amounts[3]);
        facts.put("beginning_balance", Long.toString(s.begin()));
        facts.put("beginning_date", s.beginDate().toString());
        facts.put("ending_balance", Long.toString(s.end()));
        facts.put("ending_date", s.endDate().toString());
        facts.put("total_credits", Long.toString(s.credits()));
        facts.put("total_debits", Long.toString(s.debits()));
        checks.pass(PREAMBLE);
        return s;
    }

    /** Checks one data row; null if it has a structure problem. {@code first} says it is the one under the header. */
    private static Row row(int line, Map<String, String> fields, boolean first, CheckList checks) {
        boolean ok = true;
        LocalDate date = usDate(fields.get("Date"));
        if (date == null) {
            checks.fail(DATE, "date is not a valid MM/DD/YYYY", line);
            ok = false;
        }
        boolean meta = first && fields.get("Amount").isEmpty();
        Long amount = meta ? null : cents(fields.get("Amount"));
        Long balance = cents(fields.get("Running Bal."));
        if ((!meta && amount == null) || balance == null) {
            checks.fail(AMOUNT, "amount or balance is not a number with two decimals", line);
            ok = false;
        }
        String description = fields.get("Description");
        if (description.indexOf(Identity.SEPARATOR) >= 0) {
            checks.fail(TEXT, "description contains U+001F", line);
            ok = false;
        }
        return ok ? new Row(line, date, description, amount, balance) : null;
    }

    private static void selfChecks(Summary s, List<Row> data, CheckList checks) {
        Row first = data.isEmpty() ? null : data.getFirst();
        boolean hasMeta = first != null && first.amount() == null;
        if (!hasMeta) {
            checks.fail(BEGINNING_ROW, "first data row is not the beginning-balance row",
                    first == null ? null : first.lineNo());
        } else if (!first.date().equals(s.beginDate()) || first.balance() != s.begin()) {
            checks.fail(BEGINNING_ROW, "row says " + Money.toDecimal(first.balance()) + " on " + first.date()
                    + ", summary says " + Money.toDecimal(s.begin()) + " on " + s.beginDate(), first.lineNo());
        }

        long balance = hasMeta ? first.balance() : s.begin();
        long sum = 0;
        long credits = 0;
        long debits = 0;
        LocalDate previous = null;
        for (Row r : data) {
            if (previous != null && r.date().isBefore(previous)) {
                checks.fail(DATE_ORDER, "date is earlier than the row before", r.lineNo());
            }
            previous = r.date();
            if (r.amount() == null) {
                continue;
            }
            long a = r.amount();
            sum += a;
            if (a > 0) {
                credits += a;
            } else {
                debits += a;
            }
            if (balance + a != r.balance()) {
                checks.fail(BALANCE_CHAIN, Money.toDecimal(balance) + " plus " + Money.toDecimal(a) + " is "
                        + Money.toDecimal(balance + a) + ", row says " + Money.toDecimal(r.balance()), r.lineNo());
            }
            balance = r.balance();
        }
        if (s.begin() + sum != s.end()) {
            checks.fail(ENDING_BALANCE, Money.toDecimal(s.begin()) + " plus amounts " + Money.toDecimal(sum) + " is "
                    + Money.toDecimal(s.begin() + sum) + ", summary says " + Money.toDecimal(s.end()), null);
        }
        if (credits != s.credits() || debits != s.debits()) {
            checks.fail(TOTALS, "rows give credits " + Money.toDecimal(credits) + " and debits "
                    + Money.toDecimal(debits) + ", summary says " + Money.toDecimal(s.credits()) + " and "
                    + Money.toDecimal(s.debits()), null);
        }
        List.of(BEGINNING_ROW, BALANCE_CHAIN, ENDING_BALANCE, TOTALS, DATE_ORDER).forEach(checks::pass);
    }

    private static List<Observation> observations(List<Row> data) {
        List<Observation> out = new ArrayList<>();
        for (Row r : data) {
            if (r.amount() == null) {
                continue;
            }
            String d = r.description();
            Map<String, String> attrs = new LinkedHashMap<>();
            attrs.put("balance_after", Long.toString(r.balance()));
            String hint = d;
            Matcher check = CHECK_NO.matcher(d);
            if (check.matches()) {
                hint = "Check";
                attrs.put("check_number", check.group(1));
            }
            int des = d.indexOf(" DES:");
            if (des >= 0) {
                hint = d.substring(0, des);
            }
            Matcher ach = ACH.matcher(d);
            if (ach.matches()) {
                attrs.put("ach_des", ach.group(2));
                attrs.put("ach_id", ach.group(3));
                attrs.put("ach_indn", ach.group(4));
                attrs.put("ach_co_id", ach.group(5));
                attrs.put("ach_class", ach.group(6));
            }
            out.add(new Observation(r.lineNo(), Status.POSTED, r.date(), r.amount(), d, hint,
                    Identity.v1(r.date(), d, r.amount()), attrs));
        }
        return out;
    }
}
