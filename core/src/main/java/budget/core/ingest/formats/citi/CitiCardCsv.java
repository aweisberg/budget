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

package budget.core.ingest.formats.citi;

import static budget.core.ingest.formats.FormatSupport.cents;
import static budget.core.ingest.formats.FormatSupport.usDate;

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
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Citi credit card export (01 §3).
 *
 * <p>Checks, each reported at most once, in this order. Structure ({@code ERROR}):
 * <ul>
 *   <li>{@code citi.csv}: well-formed UTF-8 CSV
 *   <li>{@code citi.header}: line 1 is exactly the header
 *   <li>{@code citi.field-count}: five fields in every data row
 *   <li>{@code citi.date}: every date is a valid {@code MM/DD/YYYY}
 *   <li>{@code citi.amount}: every present {@code Debit} or {@code Credit} parses
 *   <li>{@code citi.text}: no description contains U+001F, which identities cannot hold
 *   <li>{@code citi.one-amount}: exactly one of {@code Debit} and {@code Credit} is present
 * </ul>
 * Self-checks ({@code WARN}):
 * <ul>
 *   <li>{@code citi.sign}: {@code Debit} is not negative and {@code Credit} is not positive
 *   <li>{@code citi.date-order}: dates never increase going down the file
 *   <li>{@code citi.status}: every status is {@code Cleared}; the message names the first other value
 * </ul>
 * A good file reports all ten. A check left nothing to look at by an earlier failure is not
 * reported: after a structure failure there are no self-checks, and {@code records} hold only the
 * data rows before the first problem. After malformed CSV only the lines before the problem are seen.
 */
public final class CitiCardCsv implements SourceFormat {
    public static final String ID = "citi-card-csv";

    public static final String CSV = "citi.csv";
    public static final String HEADER = "citi.header";
    public static final String FIELD_COUNT = "citi.field-count";
    public static final String DATE = "citi.date";
    public static final String AMOUNT = "citi.amount";
    public static final String TEXT = "citi.text";
    public static final String ONE_AMOUNT = "citi.one-amount";
    public static final String SIGN = "citi.sign";
    public static final String DATE_ORDER = "citi.date-order";
    public static final String STATUS = "citi.status";

    private static final List<String> COLUMNS = List.of("Status", "Date", "Description", "Debit", "Credit");
    private static final String CLEARED = "Cleared";
    /** The forms a payment's description takes (01 §3); the file has no type. */
    private static final Pattern PAYMENT = Pattern.compile("AUTOPAY \\d+RAUTOPAY AUTO-PMT");
    private static final Pattern TOKEN = Pattern.compile("(.*) null X{12}(\\d{4})", Pattern.DOTALL);

    /** A structurally valid data row; {@code cents} is the number in whichever of Debit or Credit is present. */
    private record Row(int lineNo, String status, LocalDate date, String description, String debit, String credit,
                       long cents) {
        boolean isDebit() {
            return !debit.isEmpty();
        }
    }

    private static final CsvTable<Row> TABLE = new CsvTable<>(COLUMNS, CSV, HEADER, FIELD_COUNT,
            List.of(DATE, AMOUNT, TEXT, ONE_AMOUNT), CitiCardCsv::row, row -> RecordKind.TXN);

    @Override
    public String id() {
        return ID;
    }

    @Override
    public int parserVersion() {
        return 1;
    }

    @Override
    public boolean cardPayment(String description, Map<String, String> attrs) {
        return PAYMENT.matcher(description).matches();
    }

    @Override
    public boolean detect(FileProbe probe) {
        return probe.validUtf8() && !probe.lines().isEmpty()
                && probe.lines().getFirst().equals(String.join(",", COLUMNS));
    }

    @Override
    public ParsedFile parse(byte[] bytes) {
        CheckList checks = new CheckList()
                .declare(Severity.ERROR, CSV, HEADER, FIELD_COUNT, DATE, AMOUNT, TEXT, ONE_AMOUNT)
                .declare(Severity.WARN, SIGN, DATE_ORDER, STATUS);
        return TABLE.parse(this, checks, bytes, CitiCardCsv::selfChecks, CitiCardCsv::observations);
    }

    /** Checks one data row; null if it has a structure problem. */
    private static Row row(int line, Map<String, String> fields, CheckList checks) {
        boolean ok = true;
        LocalDate date = usDate(fields.get("Date"));
        if (date == null) {
            checks.fail(DATE, "date is not a valid MM/DD/YYYY", line);
            ok = false;
        }
        String description = fields.get("Description");
        if (description.indexOf(Identity.SEPARATOR) >= 0) {
            checks.fail(TEXT, "description contains U+001F", line);
            ok = false;
        }
        String debit = fields.get("Debit");
        String credit = fields.get("Credit");
        Long cents = null;
        for (String amount : List.of(debit, credit)) {
            if (!amount.isEmpty()) {
                cents = cents(amount);
                if (cents == null) {
                    checks.fail(AMOUNT, "amount is not a number with two decimals", line);
                    ok = false;
                }
            }
        }
        if (debit.isEmpty() == credit.isEmpty()) {
            checks.fail(ONE_AMOUNT,
                    debit.isEmpty() ? "neither Debit nor Credit is present" : "both Debit and Credit are present", line);
            ok = false;
        }
        return ok ? new Row(line, fields.get("Status"), date, description, debit, credit, cents) : null;
    }

    private static void selfChecks(List<Row> data, CheckList checks) {
        LocalDate previous = null;
        for (Row r : data) {
            if (r.isDebit() ? r.cents() < 0 : r.cents() > 0) {
                checks.fail(SIGN, r.isDebit() ? "Debit is negative: " + r.debit() : "Credit is positive: " + r.credit(),
                        r.lineNo());
            }
            if (previous != null && r.date().isAfter(previous)) {
                checks.fail(DATE_ORDER, "date is later than the row before", r.lineNo());
            }
            previous = r.date();
            if (!r.status().equals(CLEARED)) {
                checks.fail(STATUS, "status '" + r.status() + "' is not " + CLEARED + "; read as pending", r.lineNo());
            }
        }
        List.of(SIGN, DATE_ORDER, STATUS).forEach(checks::pass);
    }

    /** Chronological: the file is newest first, so this walks it backwards. */
    private static List<Observation> observations(List<Row> data) {
        List<Observation> out = new ArrayList<>();
        for (Row r : data.reversed()) {
            String d = r.description();
            Map<String, String> attrs = new LinkedHashMap<>();
            String hint = d;
            Matcher token = TOKEN.matcher(d);
            if (token.matches()) {
                hint = token.group(1);
                attrs.put("token_last4", token.group(2));
            }
            Status status = r.status().equals(CLEARED) ? Status.POSTED : Status.PENDING;
            out.add(new Observation(r.lineNo(), status, r.date(), -r.cents(), d, hint,
                    Identity.v1(r.date(), d, r.debit(), r.credit()), attrs));
        }
        return out;
    }
}
