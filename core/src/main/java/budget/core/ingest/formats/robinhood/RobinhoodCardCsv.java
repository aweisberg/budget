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

package budget.core.ingest.formats.robinhood;

import static budget.core.ingest.formats.FormatSupport.cents;

import budget.core.ingest.AcceptedFile;
import budget.core.ingest.Check;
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
import budget.core.model.Money;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Robinhood Gold Card export (01 §4).
 *
 * <p>Checks, each reported at most once, in this order. Structure ({@code ERROR}):
 * <ul>
 *   <li>{@code robinhood.csv}: well-formed UTF-8 CSV
 *   <li>{@code robinhood.header}: line 1 is exactly the header
 *   <li>{@code robinhood.field-count}: ten fields in every data row
 *   <li>{@code robinhood.date}: every date is a valid {@code YYYY-MM-DD}
 *   <li>{@code robinhood.time}: every time is {@code h:mm AM} or {@code h:mm PM}
 *   <li>{@code robinhood.amount}: every {@code Amount} and present {@code Balance} parses
 *   <li>{@code robinhood.points}: every {@code Points} is an integer
 *   <li>{@code robinhood.text}: no identity field contains U+001F, which identities cannot hold
 *   <li>{@code robinhood.posted-fields}: every posted row has a {@code Description} and a {@code Balance}
 * </ul>
 * Self-checks:
 * <ul>
 *   <li>{@code robinhood.balance-chain} ({@code ERROR}): over posted rows in chronological order, the
 *       previous balance plus {@code Amount} is the row's balance
 *   <li>{@code robinhood.sign} ({@code WARN}): on transaction rows, {@code Purchase} and {@code Fee} are
 *       not negative, {@code Refund} and {@code Payment} not positive
 *   <li>{@code robinhood.status} ({@code WARN}): every status is known; the message names the first other value
 *   <li>{@code robinhood.type} ({@code WARN}): every type is known; the message names the first other value
 * </ul>
 * A good file reports all thirteen. A check left nothing to look at by an earlier failure is not
 * reported: after a structure failure there are no self-checks, and {@code records} hold only the
 * data rows before the first problem. After malformed CSV only the lines before the problem are seen.
 *
 * <p>Cross-file ({@code ERROR}): {@code robinhood.time-shift}, see {@link #crossCheck}.
 */
public final class RobinhoodCardCsv implements SourceFormat {
    public static final String ID = "robinhood-card-csv";

    public static final String CSV = "robinhood.csv";
    public static final String HEADER = "robinhood.header";
    public static final String FIELD_COUNT = "robinhood.field-count";
    public static final String DATE = "robinhood.date";
    public static final String TIME = "robinhood.time";
    public static final String AMOUNT = "robinhood.amount";
    public static final String POINTS = "robinhood.points";
    public static final String TEXT = "robinhood.text";
    public static final String POSTED_FIELDS = "robinhood.posted-fields";
    public static final String BALANCE_CHAIN = "robinhood.balance-chain";
    public static final String SIGN = "robinhood.sign";
    public static final String STATUS = "robinhood.status";
    public static final String TYPE = "robinhood.type";
    public static final String TIME_SHIFT = "robinhood.time-shift";

    private static final List<String> COLUMNS = List.of("Date", "Time", "Cardholder", "Amount", "Points",
            "Balance", "Status", "Type", "Merchant", "Description");
    private static final String POSTED = "Posted";
    private static final String PENDING = "Pending";
    private static final List<String> VOID_STATUSES = List.of("Declined", "Other");
    private static final List<String> CHARGE_TYPES = List.of("Purchase", "Fee");
    private static final String PAYMENT_TYPE = "Payment";
    private static final List<String> CREDIT_TYPES = List.of("Refund", PAYMENT_TYPE);
    private static final List<String> TYPES = List.of("Purchase", "Refund", PAYMENT_TYPE, "Fee", "Other");
    private static final String REFUND_PREFIX = "Refund: ";
    private static final Pattern DATE_SHAPE = Pattern.compile("(\\d{4})-(\\d\\d)-(\\d\\d)");
    private static final Pattern TIME_SHAPE = Pattern.compile("(1[0-2]|[1-9]):([0-5]\\d) (AM|PM)");
    private static final Pattern POINTS_SHAPE = Pattern.compile("-?\\d{1,15}");

    private static final int MIN_PAIRS = 3;
    private static final long STEP_MINUTES = 15;
    private static final long MAX_SHIFT_MINUTES = 26 * 60;

    /** A structurally valid data row; {@code amount} is the file's {@code Amount}, positive for a charge. */
    private record Row(int lineNo, LocalDate date, String time, String cardholder, long amount, String points,
                       Long balance, String status, String type, String merchant, String description,
                       Map<String, String> fields) {
        boolean posted() {
            return status.equals(POSTED);
        }

        boolean txn() {
            return posted() || status.equals(PENDING);
        }
    }

    private static final CsvTable<Row> TABLE = new CsvTable<>(COLUMNS, CSV, HEADER, FIELD_COUNT,
            List.of(DATE, TIME, AMOUNT, POINTS, TEXT, POSTED_FIELDS), RobinhoodCardCsv::row,
            row -> row.txn() ? RecordKind.TXN : RecordKind.VOID);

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
                .declare(Severity.ERROR, CSV, HEADER, FIELD_COUNT, DATE, TIME, AMOUNT, POINTS, TEXT, POSTED_FIELDS,
                        BALANCE_CHAIN)
                .declare(Severity.WARN, SIGN, STATUS, TYPE);
        return TABLE.parse(this, checks, bytes, RobinhoodCardCsv::selfChecks, RobinhoodCardCsv::observations);
    }

    /** Checks one data row; null if it has a structure problem. */
    private static Row row(int line, Map<String, String> fields, CheckList checks) {
        boolean ok = true;
        LocalDate date = date(fields.get("Date"));
        if (date == null) {
            checks.fail(DATE, "date is not a valid YYYY-MM-DD", line);
            ok = false;
        }
        String time = fields.get("Time");
        if (time(time) == null) {
            checks.fail(TIME, "time is not h:mm AM or h:mm PM", line);
            ok = false;
        }
        Long amount = cents(fields.get("Amount"));
        String balanceText = fields.get("Balance");
        Long balance = balanceText.isEmpty() ? null : cents(balanceText);
        if (amount == null || (!balanceText.isEmpty() && balance == null)) {
            checks.fail(AMOUNT, "amount or balance is not a number with two decimals", line);
            ok = false;
        }
        String points = fields.get("Points");
        if (!POINTS_SHAPE.matcher(points).matches()) {
            checks.fail(POINTS, "points is not an integer", line);
            ok = false;
        }
        String status = fields.get("Status");
        String description = fields.get("Description");
        String merchant = fields.get("Merchant");
        List<String> identityText = switch (status) {
            case POSTED -> List.of(fields.get("Cardholder"), fields.get("Type"), description);
            case PENDING -> List.of(fields.get("Cardholder"), merchant);
            default -> List.of();
        };
        if (identityText.stream().anyMatch(s -> s.indexOf(Identity.SEPARATOR) >= 0)) {
            checks.fail(TEXT, "a field of the identity contains U+001F", line);
            ok = false;
        }
        if (status.equals(POSTED) && (description.isEmpty() || balanceText.isEmpty())) {
            checks.fail(POSTED_FIELDS, "posted row has no " + (description.isEmpty() ? "Description" : "Balance"),
                    line);
            ok = false;
        }
        if (!ok) {
            return null;
        }
        return new Row(line, date, time, fields.get("Cardholder"), amount, points, balance, status,
                fields.get("Type"), merchant, description, fields);
    }

    private static void selfChecks(List<Row> data, CheckList checks) {
        Long balance = null;
        for (Row r : data.reversed()) {
            if (r.posted()) {
                if (balance != null && balance + r.amount() != r.balance()) {
                    checks.fail(BALANCE_CHAIN, Money.toDecimal(balance) + " plus " + Money.toDecimal(r.amount())
                            + " is " + Money.toDecimal(balance + r.amount()) + ", row says "
                            + Money.toDecimal(r.balance()), r.lineNo());
                }
                balance = r.balance();
            }
        }
        for (Row r : data) {
            if (r.txn() && (CHARGE_TYPES.contains(r.type()) ? r.amount() < 0
                    : CREDIT_TYPES.contains(r.type()) && r.amount() > 0)) {
                checks.fail(SIGN, r.type() + " amount is " + (r.amount() < 0 ? "negative: " : "positive: ")
                        + r.fields().get("Amount"), r.lineNo());
            }
            if (!r.txn() && !VOID_STATUSES.contains(r.status())) {
                checks.fail(STATUS, "status '" + r.status() + "' is not known; read as void", r.lineNo());
            }
            if (!TYPES.contains(r.type())) {
                checks.fail(TYPE, "type '" + r.type() + "' is not known", r.lineNo());
            }
        }
        List.of(BALANCE_CHAIN, SIGN, STATUS, TYPE).forEach(checks::pass);
    }

    /** Chronological: the file is newest first by posting order, so this walks it backwards. */
    private static List<Observation> observations(List<Row> data) {
        List<Observation> out = new ArrayList<>();
        for (Row r : data.reversed()) {
            if (!r.txn()) {
                continue;
            }
            long cents = -r.amount();
            String identity = r.posted()
                    ? Identity.v1(r.date(), r.time(), r.cardholder(), cents, r.type(), r.description())
                    : Identity.v1(r.date(), r.time(), r.cardholder(), cents, r.merchant());
            Map<String, String> attrs = new LinkedHashMap<>();
            attrs.put("time", r.time());
            attrs.put("cardholder", r.cardholder());
            attrs.put("points", r.points());
            attrs.put("type", r.type());
            attrs.put("merchant", r.merchant());
            if (r.balance() != null) {
                attrs.put("balance_after", Long.toString(r.balance()));
            }
            String hint = r.merchant().startsWith(REFUND_PREFIX)
                    ? r.merchant().substring(REFUND_PREFIX.length()) : r.merchant();
            out.add(new Observation(r.lineNo(), r.posted() ? Status.POSTED : Status.PENDING, r.date(), cents,
                    r.description().isEmpty() ? r.merchant() : r.description(), hint, identity, attrs));
        }
        return out;
    }

    /** A posted observation as the time-shift check sees it. */
    private record Seen(String identity, List<Object> pairKey, LocalDateTime at) {}

    /**
     * {@code robinhood.time-shift} (01 §4): fails when the incoming file's posted rows look like an
     * accepted file's rows with every time moved by one or two fixed amounts, the sign of an export
     * made in another time zone. Checked against each accepted file in turn; the first conflict is
     * reported.
     */
    @Override
    public List<Check> crossCheck(List<AcceptedFile> existing, ParsedFile incoming) {
        List<Seen> in = seen(incoming.observations());
        for (AcceptedFile file : existing) {
            String message = timeShift(seen(file.observations()), in, file.originalName());
            if (message != null) {
                return List.of(Check.fail(TIME_SHIFT, Severity.ERROR, message, null));
            }
        }
        return List.of(Check.pass(TIME_SHIFT, Severity.ERROR));
    }

    private static String timeShift(List<Seen> old, List<Seen> in, String name) {
        if (old.isEmpty() || in.isEmpty()) {
            return null;
        }
        Map<String, Integer> oldIdentities = new HashMap<>();
        old.forEach(s -> oldIdentities.merge(s.identity(), 1, Integer::sum));
        List<Seen> inLeft = new ArrayList<>();
        for (Seen s : in) {
            if (oldIdentities.getOrDefault(s.identity(), 0) > 0) {
                oldIdentities.merge(s.identity(), -1, Integer::sum);
            } else {
                inLeft.add(s);
            }
        }
        Map<List<Object>, List<Seen>> candidates = new HashMap<>();
        for (Seen s : old) {
            if (oldIdentities.getOrDefault(s.identity(), 0) > 0) {
                oldIdentities.merge(s.identity(), -1, Integer::sum);
                candidates.computeIfAbsent(s.pairKey(), k -> new ArrayList<>()).add(s);
            }
        }

        LocalDate from = max(min(old), min(in));
        LocalDate to = min(max(old), max(in));
        int considered = 0;
        int paired = 0;
        TreeSet<Long> shifts = new TreeSet<>();
        boolean shaped = true;
        for (Seen s : inLeft.stream().sorted(Comparator.comparing(Seen::at)).toList()) {
            List<Seen> pool = candidates.getOrDefault(s.pairKey(), List.of());
            Seen nearest = pool.stream()
                    .min(Comparator.comparing((Seen o) -> Duration.between(o.at(), s.at()).abs())
                            .thenComparing(Seen::at))
                    .orElse(null);
            if (nearest != null) {
                pool.remove(nearest);
            }
            LocalDate d = s.at().toLocalDate();
            if (d.isBefore(from) || d.isAfter(to)) {
                continue;
            }
            considered++;
            if (nearest != null) {
                paired++;
                long minutes = Duration.between(nearest.at(), s.at()).toMinutes();
                shifts.add(minutes);
                shaped &= minutes != 0 && minutes % STEP_MINUTES == 0 && Math.abs(minutes) <= MAX_SHIFT_MINUTES;
            }
        }
        if (paired < MIN_PAIRS || paired * 5L < considered * 4L || shifts.size() > 2 || !shaped) {
            return null;
        }
        List<String> described = shifts.stream()
                .sorted(Comparator.comparingLong((Long m) -> Math.abs(m)))
                .map(m -> Math.abs(m) / 60 + ":" + (Math.abs(m) % 60 < 10 ? "0" : "") + Math.abs(m) % 60
                        + (m < 0 ? " earlier" : " later"))
                .toList();
        return paired + " rows match " + name + " except that every time is " + String.join(" or ", described)
                + ". One of the two exports was made in a different time zone. Export again in your usual time"
                + " zone, or withdraw the other file.";
    }

    /** Posted observations of this format; others are not compared. */
    private static List<Seen> seen(List<Observation> observations) {
        List<Seen> out = new ArrayList<>();
        for (Observation o : observations) {
            Map<String, String> a = o.attrs();
            LocalTime t = o.status() == Status.POSTED && a.containsKey("time") ? time(a.get("time")) : null;
            if (t != null && a.containsKey("cardholder") && a.containsKey("type")) {
                out.add(new Seen(o.identity(),
                        List.of(a.get("cardholder"), o.amountCents(), a.get("type"), o.description()),
                        o.date().atTime(t)));
            }
        }
        return out;
    }

    private static LocalDate min(List<Seen> seen) {
        return seen.stream().map(s -> s.at().toLocalDate()).min(Comparator.naturalOrder()).orElseThrow();
    }

    private static LocalDate max(List<Seen> seen) {
        return seen.stream().map(s -> s.at().toLocalDate()).max(Comparator.naturalOrder()).orElseThrow();
    }

    private static LocalDate min(LocalDate a, LocalDate b) {
        return a.isBefore(b) ? a : b;
    }

    private static LocalDate max(LocalDate a, LocalDate b) {
        return a.isAfter(b) ? a : b;
    }

    private static LocalDate date(String text) {
        Matcher m = DATE_SHAPE.matcher(text);
        if (!m.matches()) {
            return null;
        }
        try {
            return LocalDate.of(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)),
                    Integer.parseInt(m.group(3)));
        } catch (DateTimeException e) {
            return null;
        }
    }

    private static LocalTime time(String text) {
        Matcher m = TIME_SHAPE.matcher(text);
        if (!m.matches()) {
            return null;
        }
        int hour = Integer.parseInt(m.group(1)) % 12 + (m.group(3).equals("PM") ? 12 : 0);
        return LocalTime.of(hour, Integer.parseInt(m.group(2)));
    }
}
