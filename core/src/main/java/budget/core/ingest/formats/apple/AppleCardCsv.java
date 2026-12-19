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

package budget.core.ingest.formats.apple;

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

/**
 * Apple Card export (01 §5).
 *
 * <p>Checks, each reported at most once, in this order. Structure ({@code ERROR}):
 * <ul>
 *   <li>{@code apple.csv}: well-formed UTF-8 CSV
 *   <li>{@code apple.header}: line 1 is exactly the header
 *   <li>{@code apple.field-count}: eight fields in every data row
 *   <li>{@code apple.date}: both dates are a valid {@code MM/DD/YYYY}
 *   <li>{@code apple.amount}: {@code Amount (USD)} parses
 *   <li>{@code apple.text}: no identity text field ({@code Description}, {@code Type}, {@code Purchased By})
 *       contains U+001F, which identities cannot hold
 * </ul>
 * Self-checks ({@code WARN}):
 * <ul>
 *   <li>{@code apple.clearing-date}: the clearing date is not before the transaction date
 *   <li>{@code apple.sign}: {@code Purchase} and {@code Debit} are not negative, {@code Payment} and
 *       {@code Credit} not positive
 *   <li>{@code apple.date-order}: clearing dates never increase going down the file
 *   <li>{@code apple.type}: every {@code Type} is known; the message names the first other value
 * </ul>
 * A good file reports all ten. A check left nothing to look at by an earlier failure is not
 * reported: after a structure failure there are no self-checks, and {@code records} hold only the
 * data rows before the first problem. After malformed CSV only the lines before the problem are seen.
 */
public final class AppleCardCsv implements SourceFormat {
    public static final String ID = "apple-card-csv";

    public static final String CSV = "apple.csv";
    public static final String HEADER = "apple.header";
    public static final String FIELD_COUNT = "apple.field-count";
    public static final String DATE = "apple.date";
    public static final String AMOUNT = "apple.amount";
    public static final String TEXT = "apple.text";
    public static final String CLEARING_DATE = "apple.clearing-date";
    public static final String SIGN = "apple.sign";
    public static final String DATE_ORDER = "apple.date-order";
    public static final String TYPE = "apple.type";

    private static final List<String> COLUMNS = List.of("Transaction Date", "Clearing Date", "Description",
            "Merchant", "Category", "Type", "Amount (USD)", "Purchased By");
    private static final List<String> CHARGE_TYPES = List.of("Purchase", "Debit");
    private static final String PAYMENT_TYPE = "Payment";
    private static final List<String> CREDIT_TYPES = List.of(PAYMENT_TYPE, "Credit");

    /** A structurally valid data row; {@code amount} is the file's {@code Amount (USD)}, positive for a charge. */
    private record Row(int lineNo, LocalDate date, LocalDate clearing, long amount, Map<String, String> fields) {
        String get(String column) {
            return fields.get(column);
        }
    }

    private static final CsvTable<Row> TABLE = new CsvTable<>(COLUMNS, CSV, HEADER, FIELD_COUNT,
            List.of(DATE, AMOUNT, TEXT), AppleCardCsv::row, row -> RecordKind.TXN);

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
        return PAYMENT_TYPE.equals(attrs.get("type"));
    }

    @Override
    public boolean detect(FileProbe probe) {
        return probe.validUtf8() && !probe.lines().isEmpty()
                && probe.lines().getFirst().equals(String.join(",", COLUMNS));
    }

    @Override
    public ParsedFile parse(byte[] bytes) {
        CheckList checks = new CheckList()
                .declare(Severity.ERROR, CSV, HEADER, FIELD_COUNT, DATE, AMOUNT, TEXT)
                .declare(Severity.WARN, CLEARING_DATE, SIGN, DATE_ORDER, TYPE);
        return TABLE.parse(this, checks, bytes, AppleCardCsv::selfChecks, AppleCardCsv::observations);
    }

    /** Checks one data row; null if it has a structure problem. */
    private static Row row(int line, Map<String, String> fields, CheckList checks) {
        boolean ok = true;
        LocalDate date = usDate(fields.get("Transaction Date"));
        LocalDate clearing = usDate(fields.get("Clearing Date"));
        if (date == null || clearing == null) {
            checks.fail(DATE, (date == null ? "transaction" : "clearing") + " date is not a valid MM/DD/YYYY", line);
            ok = false;
        }
        Long amount = cents(fields.get("Amount (USD)"));
        if (amount == null) {
            checks.fail(AMOUNT, "amount is not a number with two decimals", line);
            ok = false;
        }
        for (String column : List.of("Description", "Type", "Purchased By")) {
            if (fields.get(column).indexOf(Identity.SEPARATOR) >= 0) {
                checks.fail(TEXT, column + " contains U+001F", line);
                ok = false;
            }
        }
        return ok ? new Row(line, date, clearing, amount, fields) : null;
    }

    private static void selfChecks(List<Row> data, CheckList checks) {
        LocalDate previous = null;
        for (Row r : data) {
            if (r.clearing().isBefore(r.date())) {
                checks.fail(CLEARING_DATE, "clearing date is before the transaction date", r.lineNo());
            }
            String type = r.get("Type");
            if (CHARGE_TYPES.contains(type) ? r.amount() < 0 : CREDIT_TYPES.contains(type) && r.amount() > 0) {
                checks.fail(SIGN, type + " has amount " + r.get("Amount (USD)"), r.lineNo());
            }
            if (previous != null && r.clearing().isAfter(previous)) {
                checks.fail(DATE_ORDER, "clearing date is later than the row before", r.lineNo());
            }
            previous = r.clearing();
            if (!CHARGE_TYPES.contains(type) && !CREDIT_TYPES.contains(type)) {
                checks.fail(TYPE, "type '" + type + "' is not Purchase, Debit, Payment or Credit", r.lineNo());
            }
        }
        List.of(CLEARING_DATE, SIGN, DATE_ORDER, TYPE).forEach(checks::pass);
    }

    /** Chronological: the file is newest first, so this walks it backwards. */
    private static List<Observation> observations(List<Row> data) {
        List<Observation> out = new ArrayList<>();
        for (Row r : data.reversed()) {
            long amount = -r.amount();
            String description = r.get("Description");
            Map<String, String> attrs = new LinkedHashMap<>();
            attrs.put("clearing_date", r.clearing().toString());
            attrs.put("type", r.get("Type"));
            attrs.put("apple_category", r.get("Category"));
            attrs.put("merchant", r.get("Merchant"));
            attrs.put("purchased_by", r.get("Purchased By"));
            out.add(new Observation(r.lineNo(), Status.POSTED, r.date(), amount, description, r.get("Merchant"),
                    Identity.v1(r.date(), r.clearing(), description, r.get("Type"), amount, r.get("Purchased By")),
                    attrs));
        }
        return out;
    }
}
