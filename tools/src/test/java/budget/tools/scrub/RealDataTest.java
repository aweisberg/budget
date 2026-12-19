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

import static budget.tools.scrub.RealRun.ACCOUNTS;
import static budget.tools.scrub.RealRun.CHECKING;
import static budget.tools.scrub.RealRun.item;
import static budget.tools.scrub.RealRun.refusals;

import budget.core.app.ImportReport;
import budget.core.app.ImportReport.Outcome;
import budget.core.app.RuleService;
import budget.core.classify.CardPayments;
import budget.core.classify.Kind;
import budget.core.classify.Mask;
import budget.core.classify.Patterns;
import budget.core.ingest.AcceptedFile;
import budget.core.ingest.Check;
import budget.core.ingest.FormatRegistry;
import budget.core.ingest.Observation;
import budget.core.ingest.Severity;
import budget.core.ingest.Status;
import budget.core.ingest.formats.Formats;
import budget.core.ingest.formats.robinhood.RobinhoodCardCsv;
import budget.core.model.AccountConfig;
import budget.core.model.AccountType;
import budget.core.store.ChangeEntry;
import budget.core.store.Stored;
import budget.core.store.TxnVersion;
import budget.tools.scrub.RealRun.Result;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.time.Period;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.logging.Logger;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.io.TempDir;

/**
 * The local real-data suite (08 §4), run by {@code scripts/check-real} over {@code $BUDGET_REAL_DATA}.
 * Skipped when that folder is absent. What it prints and how is {@link RealRun}'s.
 */
@Tag("real")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class RealDataTest {
    private static final int LISTED = 20;
    /** Item 7 counts the pairs up to these days apart, and beyond. The first is also what a missing form pairs over. */
    private static final int NEAR_DAYS = 5;
    private static final int MONTH_DAYS = 31;

    private final FormatRegistry registry = Formats.registry();
    private final AllowList allow = AllowList.standard();
    /** Held so the level it was given is not lost to garbage collection. */
    private final Logger quiet = RealRun.quiet();

    @TempDir
    Path tmp;

    private Path folder;
    private List<RealFile> files;
    private Imported primary;
    private int homes;

    /** One import of every file in received order, and the report each import gave. */
    private record Imported(RealHome home, Map<String, ImportReport> reports) {}

    /** A current transaction without the log columns that depend on import order. */
    private record Txn(String key, String accountId, Status status, LocalDate date, long amountCents, int count,
            String description, String merchantHint, String attrsJson) {
        static Txn of(Stored<TxnVersion> s) {
            TxnVersion v = s.value();
            return new Txn(v.key(), v.accountId(), v.status(), v.date(), v.amountCents(), v.count(), v.description(),
                    v.merchantHint(), v.attrsJson());
        }
    }

    @BeforeAll
    void load() throws IOException {
        folder = RealRun.folder();
        files = RealRun.files(folder, registry);
    }

    @Test
    @Order(1)
    void formats() {
        item("1 formats", () -> {
            List<String> problems = new ArrayList<>();
            Map<String, Integer> warn = new TreeMap<>();
            for (RealFile f : byLabel()) {
                if (f.format() == null) {
                    problems.add(f.label() + " claimed by " + f.formats().size() + " formats");
                    continue;
                }
                for (Check c : f.parsed().checks()) {
                    if (!c.passed() && c.severity() == Severity.ERROR) {
                        problems.add(f.label() + " " + c.id() + (c.lineNo() == null ? "" : " line " + c.lineNo()));
                    } else if (!c.passed()) {
                        warn.merge(c.id(), 1, Integer::sum);
                    }
                }
            }
            String warns = "WARN failures " + (warn.isEmpty() ? "none" : counts(warn));
            return problems.isEmpty()
                    ? Result.of(true, files.size() + " files claimed once and parsed, " + warns)
                    : Result.of(false, String.join("; ", problems) + "; " + warns);
        });
    }

    @Test
    @Order(2)
    void byteExact() {
        item("2 byte-exact", () -> {
            Scrubber scrubber = new Scrubber(allow);
            List<String> problems = new ArrayList<>();
            for (RealFile f : byLabel()) {
                try {
                    if (!Arrays.equals(scrubber.identity(List.of(f.export())).getFirst().bytes(), f.bytes())) {
                        problems.add(f.label() + " output differs from input");
                    }
                } catch (ScrubException e) {
                    problems.add(e.getMessage());
                }
            }
            return problems.isEmpty()
                    ? Result.of(true, files.size() + " files rewritten byte for byte")
                    : Result.of(false, String.join("; ", problems));
        });
    }

    @Test
    @Order(3)
    void importTwice() {
        item("3 import twice", () -> {
            Imported first = primary();
            List<String> refused = refusals(first.reports());
            if (!refused.isEmpty()) {
                return Result.of(false, "first pass: " + String.join("; ", refused));
            }
            RealHome home = first.home();
            List<Txn> current = txns(home.current());
            List<Stored<TxnVersion>> versions = home.versions();
            List<ChangeEntry> changes = home.changes();
            List<String> problems = new ArrayList<>();
            for (RealFile f : files) {
                Outcome o = home.upload(f).outcome();
                if (o != Outcome.DUPLICATE) {
                    problems.add(f.label() + " " + o);
                }
            }
            List<ChangeEntry> after = home.changes();
            if (!txns(home.current()).equals(current)) {
                problems.add("txn_current changed");
            }
            if (!home.versions().equals(versions)) {
                problems.add("txn versions changed: " + versions.size() + " before, " + home.versions().size()
                        + " after");
            }
            if (after.size() < changes.size() || !after.subList(0, changes.size()).equals(changes)) {
                problems.add("earlier change_log rows changed");
            }
            return problems.isEmpty()
                    ? Result.of(true, files.size() + " files accepted, then " + files.size() + " duplicates; "
                            + current.size() + " current, " + versions.size() + " versions unchanged")
                    : Result.of(false, String.join("; ", problems));
        });
    }

    @Test
    @Order(4)
    void order() {
        item("4 order", () -> {
            List<RealFile> interleaved = new ArrayList<>();
            for (int start : new int[] {1, 0}) {
                for (int i = start; i < files.size(); i += 2) {
                    interleaved.add(files.get(i));
                }
            }
            List<List<RealFile>> orders = List.of(files, files.reversed(), interleaved);
            List<Txn> expected = null;
            List<String> problems = new ArrayList<>();
            for (int n = 0; n < orders.size(); n++) {
                try (RealHome home = home()) {
                    Map<String, ImportReport> reports = new LinkedHashMap<>();
                    orders.get(n).forEach(f -> reports.put(f.label(), home.upload(f)));
                    List<String> refused = refusals(reports);
                    if (!refused.isEmpty()) {
                        problems.add("order " + (n + 1) + ": " + String.join("; ", refused));
                    }
                    List<Txn> current = byKey(txns(home.current()));
                    if (expected == null) {
                        expected = current;
                    } else if (!current.equals(expected)) {
                        problems.add("order " + (n + 1) + ": " + differing(expected, current) + " of "
                                + expected.size() + " keys differ from order 1");
                    }
                }
            }
            return problems.isEmpty()
                    ? Result.of(true, orders.size() + " orders, identical txn_current of " + expected.size())
                    : Result.of(false, String.join("; ", problems));
        });
    }

    @Test
    @Order(5)
    void keyStability() {
        item("5 key stability", () -> {
            List<String> refused = refusals(primary().reports());
            if (!refused.isEmpty()) {
                return Result.of(false, "import: " + String.join("; ", refused));
            }
            TreeSet<String> keys = new TreeSet<>();
            primary().home().current().forEach(s -> keys.add(s.value().key()));
            Path snapshot = folder.resolve(".snapshots").resolve("keys.txt");
            boolean refresh = Boolean.getBoolean("budget.real.refresh");
            if (!Files.isRegularFile(snapshot)) {
                if (refresh) {
                    write(snapshot, keys);
                    return Result.of(true, "snapshot written, " + keys.size() + " keys");
                }
                return Result.of(false, "no snapshot yet: run scripts/check-real --refresh-snapshot");
            }
            Set<String> old = new HashSet<>(Files.readAllLines(snapshot, StandardCharsets.UTF_8));
            old.remove("");
            long missing = old.stream().filter(k -> !keys.contains(k)).count();
            long added = keys.stream().filter(k -> !old.contains(k)).count();
            String counts = keys.size() + " keys, " + missing + " missing, " + added + " new";
            if (refresh) {
                write(snapshot, keys);
                return Result.of(true, "snapshot refreshed: " + counts + " against the previous one");
            }
            return Result.of(missing == 0, counts + " against the snapshot of " + old.size());
        });
    }

    @Test
    @Order(6)
    void census() {
        item("6 census", () -> {
            Census census = new Census(allow);
            List<String> problems = new ArrayList<>();
            Set<Census.Shape> real = new HashSet<>();
            for (Census.FileReport r : census.of(byLabel().stream().map(RealFile::export).toList())) {
                if (r.problem() != null) {
                    problems.add(r.label() + " " + r.problem());
                }
                r.shapes().keySet().forEach(s -> real.add(structural(s)));
            }
            Set<Census.Shape> sampled = new HashSet<>();
            census.of(samples()).forEach(r -> r.shapes().keySet().forEach(s -> sampled.add(structural(s))));
            List<String> missing = real.stream().filter(s -> !sampled.contains(s)).map(RealDataTest::shape)
                    .sorted().toList();
            if (!missing.isEmpty()) {
                problems.add(missing.size() + " of " + real.size() + " shapes have no row in samples/");
            }
            String detail = problems.isEmpty() ? real.size() + " shapes, every one has a row in samples/"
                    : String.join("; ", problems);
            return new Result(problems.isEmpty(), detail,
                    missing.stream().limit(LISTED).map(s -> "  missing " + s).toList());
        });
    }

    @Test
    @Order(7)
    void payments() {
        item("7 payments", () -> {
            List<String> refused = refusals(primary().reports());
            if (!refused.isEmpty()) {
                return Result.of(false, "import: " + String.join("; ", refused));
            }
            List<LocalDate[]> covered = new ArrayList<>();
            for (RealFile f : files) {
                if (f.format() != null && f.format().id().equals("bofa-checking-csv")) {
                    List<LocalDate> d = f.parsed().observations().stream()
                            .filter(o -> o.status() == Status.POSTED).map(Observation::date).sorted().toList();
                    if (!d.isEmpty()) {
                        covered.add(new LocalDate[] {d.getFirst(), d.getLast()});
                    }
                }
            }
            RealHome home = primary().home();
            Map<String, CardPayments.Payment> payments = home.payments();
            Map<String, LocalDate> dates = new HashMap<>();
            ACCOUNTS.forEach(a -> home.current(a.id()).forEach(s -> dates.put(s.value().key(), s.value().date())));
            List<String> parts = new ArrayList<>();
            int unpaired = 0;
            int near = 0;
            int month = 0;
            List<String> far = new ArrayList<>();
            for (AccountConfig card : ACCOUNTS.subList(1, ACCOUNTS.size())) {
                int identified = 0;
                int paired = 0;
                int inside = 0;
                int beyond = 0;
                for (Stored<TxnVersion> s : home.current(card.id())) {
                    TxnVersion v = s.value();
                    CardPayments.Payment payment = payments.get(v.key());
                    if (payment == null) {
                        continue;
                    }
                    identified++;
                    if (!payment.others().isEmpty()) {
                        paired++;
                    } else if (covered.stream().anyMatch(c -> v.date().isAfter(c[0]) && v.date().isBefore(c[1]))) {
                        inside++;
                    }
                    for (String other : payment.others()) {
                        long apart = Math.abs(ChronoUnit.DAYS.between(v.date(), dates.get(other)));
                        near += apart <= NEAR_DAYS ? 1 : 0;
                        month += apart > NEAR_DAYS && apart <= MONTH_DAYS ? 1 : 0;
                        beyond += apart > MONTH_DAYS ? 1 : 0;
                    }
                }
                unpaired += inside;
                parts.add(card.id() + " identified " + identified + ", paired " + paired
                        + ", unpaired inside checking's dates " + inside);
                if (beyond > 0) {
                    far.add(card.id() + " " + beyond);
                }
            }
            parts.add("pairs 0 to " + NEAR_DAYS + " days apart " + near + ", " + (NEAR_DAYS + 1) + " to " + MONTH_DAYS
                    + " " + month + ", more than " + MONTH_DAYS + " " + (far.isEmpty() ? "0" : String.join(", ", far)));
            Map<String, Integer> missing = missingForms(home, payments);
            int credits = missing.values().stream().mapToInt(Integer::intValue).sum();
            parts.add("citi-card credits that are no payment and pair with checking " + credits);
            return new Result(unpaired == 0 && credits == 0,
                    covered.isEmpty() ? "no checking file covers any day" : String.join("; ", parts),
                    missing.entrySet().stream().limit(LISTED)
                            .map(e -> "  no payment form for " + e.getValue() + " of shape " + e.getKey()).toList());
        });
    }

    /**
     * The Citi credits the format calls no payment that the core's pairing would give a debit of checking no
     * payment has taken, were they payments: a form of payment the format does not know. By the shape of the
     * description, with how many have it. The pairing is asked over {@link #NEAR_DAYS}: over the three months
     * of a payment many refunds would find a debit of their amount by chance.
     */
    private Map<String, Integer> missingForms(RealHome home, Map<String, CardPayments.Payment> payments) {
        AccountConfig citi = ACCOUNTS.get(1);
        List<TxnVersion> credits = home.current(citi.id()).stream().map(Stored::value)
                .filter(v -> v.status() == Status.POSTED && v.amountCents() > 0 && !payments.containsKey(v.key()))
                .toList();
        List<CardPayments.Txn> asked = new ArrayList<>();
        credits.forEach(v -> asked.add(pairing(v, citi.type(), true)));
        home.current(CHECKING).stream().map(Stored::value).filter(v -> !payments.containsKey(v.key()))
                .forEach(v -> asked.add(pairing(v, ACCOUNTS.getFirst().type(), false)));
        Map<String, CardPayments.Payment> would = CardPayments.among(asked, Period.ofDays(NEAR_DAYS));
        Map<String, Integer> shapes = new TreeMap<>();
        credits.stream().filter(v -> !would.get(v.key()).others().isEmpty())
                .forEach(v -> shapes.merge(masked(v.description()), 1, Integer::sum));
        return shapes;
    }

    private static CardPayments.Txn pairing(TxnVersion v, AccountType type, boolean byFormat) {
        return new CardPayments.Txn(v.key(), v.accountId(), type, v.status(), v.date(), v.amountCents(), v.count(),
                byFormat, false);
    }

    /** The text with every letter as {@code A} and every digit as {@code 9}; an allow-listed word stands. */
    private String masked(String text) {
        StringBuilder sb = new StringBuilder();
        for (Runs.Run run : Runs.split(text)) {
            sb.append(switch (run.kind()) {
                case LETTERS -> allow.contains(run.text()) ? run.text() : "A".repeat(run.length());
                case DIGITS -> "9".repeat(run.length());
                case OTHER -> run.text();
            });
        }
        return sb.toString();
    }

    /**
     * What counts (03 §5.5) on a home with no rule and no decision: every credit on an account that is no card
     * is money in or the other side of a payment, and every credit on a card that is no payment is a refund.
     */
    @Test
    @Order(8)
    void kinds() {
        item("8 kinds", () -> {
            List<String> refused = refusals(primary().reports());
            if (!refused.isEmpty()) {
                return Result.of(false, "import: " + String.join("; ", refused));
            }
            RealHome home = primary().home();
            Map<String, Kind> kinds = home.kinds();
            Map<String, CardPayments.Payment> payments = home.payments();
            List<String> lines = new ArrayList<>();
            int counted = 0;
            int notCounted = 0;
            for (AccountConfig a : ACCOUNTS) {
                boolean card = a.type() == AccountType.CREDIT_CARD;
                Map<String, Integer> ofKind = new LinkedHashMap<>();
                Arrays.stream(Kind.values()).forEach(k -> ofKind.put(k.name().toLowerCase(Locale.ROOT), 0));
                for (Stored<TxnVersion> s : home.current(a.id())) {
                    TxnVersion v = s.value();
                    Kind kind = kinds.get(v.key());
                    ofKind.merge(kind.name().toLowerCase(Locale.ROOT), 1, Integer::sum);
                    boolean credit = v.amountCents() > 0;
                    counted += !card && credit && kind.spending() ? 1 : 0;
                    notCounted += card && credit && !payments.containsKey(v.key()) && !kind.spending() ? 1 : 0;
                }
                lines.add("  " + a.id() + ": " + counts(ofKind));
            }
            return new Result(counted == 0 && notCounted == 0, kinds.size() + " current transactions; credits on "
                    + "accounts that are no card that count as spending " + counted
                    + ", card credits that are no payment and do not count " + notCounted, lines);
        });
    }

    @Test
    @Order(9)
    void counts() {
        item("counts", () -> {
            List<String> lines = new ArrayList<>();
            Map<String, ImportReport> reports = primary().reports();
            for (RealFile f : byLabel()) {
                ImportReport r = reports.get(f.label());
                ImportReport.Rows rows = r.rows();
                lines.add("  " + f.label() + ": " + r.outcome() + (rows == null ? "" : ", rows " + rows.total()
                        + ", posted " + rows.posted() + ", pending " + rows.pending() + ", void " + rows.voided())
                        + (r.ledger() == null ? "" : ", superseded " + r.ledger().chargesSuperseded()));
            }
            for (AccountConfig a : ACCOUNTS) {
                List<Stored<TxnVersion>> current = primary().home().current(a.id());
                lines.add("  " + a.id() + ": current " + current.size() + ", count above 1 "
                        + current.stream().filter(s -> s.value().count() > 1).count());
            }
            lines.add("  " + timeShift());
            return new Result(true, files.size() + " files, " + ACCOUNTS.size() + " accounts", lines);
        });
    }

    /**
     * What is uncategorised on a home with no rule and no decision, by key (03 §7): how many transactions and
     * keys, and of the keys how many are of one transaction, of more than one account, or have ten
     * transactions or more; then how many keys' suggested rule also catches transactions of other keys, and
     * how many it catches over all of them. Counts only: no key is printed.
     */
    @Test
    @Order(10)
    void patterns() {
        item("patterns", () -> {
            List<RuleService.Found> found = primary().home().patterns();
            int transactions = found.stream().mapToInt(f -> f.pattern().count()).sum();
            Patterns.Wider wider = Patterns.wider(found.stream().map(RuleService.Found::pattern).toList());
            return new Result(true, transactions + " uncategorised transactions, " + found.size() + " keys",
                    List.of("  keys of one transaction " + found.stream().filter(f -> f.pattern().count() == 1).count()
                            + ", of ten or more " + found.stream().filter(f -> f.pattern().count() >= 10).count()
                            + ", of more than one account "
                            + found.stream().filter(f -> f.accounts().size() > 1).count()
                            + ", without text " + found.stream().filter(f -> f.pattern().key().isEmpty()).count(),
                            "  keys whose rule catches transactions of other keys " + wider.keys()
                                    + ", transactions of other keys they catch " + wider.transactions()));
        });
    }

    /**
     * What would leave the machine (WP-39): every distinct description and merchant text of the current
     * transactions through the core's mask, which takes numbers only (06 §6), and how many of them then still
     * hold a digit. Counts only: no text is printed.
     */
    @Test
    @Order(11)
    void mask() {
        item("mask", () -> {
            Set<String> texts = new TreeSet<>();
            for (AccountConfig a : ACCOUNTS) {
                for (Stored<TxnVersion> s : primary().home().current(a.id())) {
                    texts.addAll(List.of(s.value().description(), s.value().merchantHint()));
                }
            }
            List<String> masked = texts.stream().map(Mask::of).toList();
            long digits = masked.stream().filter(Mask::holdsDigit).count();
            return Result.of(digits == 0, texts.size() + " distinct statement texts masked; still holding a digit "
                    + digits + "; changed by the mask " + texts.stream().filter(t -> !Mask.of(t).equals(t)).count());
        });
    }

    /** {@code robinhood.time-shift} of the later Robinhood export against the earlier one, as an import runs it. */
    private String timeShift() {
        List<RealFile> rh = files.stream()
                .filter(f -> f.format() instanceof RobinhoodCardCsv && f.parsed().observations().size() > 0).toList();
        if (rh.size() != 2) {
            return "robinhood time-shift: not run, " + rh.size() + " Robinhood exports";
        }
        RealFile older = rh.get(0);
        RealFile newer = rh.get(1);
        Check c = newer.format().crossCheck(
                List.of(new AcceptedFile(older.label(), older.parsed().observations())), newer.parsed()).getFirst();
        String pairs = c.message().replaceFirst("^(\\d+) .*", "$1");
        return "robinhood time-shift, " + newer.label() + " against " + older.label() + ": "
                + (c.passed() ? "passed" : "failed" + (pairs.matches("\\d+") ? ", " + pairs + " rows paired" : ""));
    }

    private Imported primary() {
        if (primary == null) {
            RealHome home = home();
            Map<String, ImportReport> reports = new LinkedHashMap<>();
            files.forEach(f -> reports.put(f.label(), home.upload(f)));
            primary = new Imported(home, reports);
        }
        return primary;
    }

    private RealHome home() {
        try {
            return new RealHome(Files.createDirectory(tmp.resolve("home-" + ++homes)), registry, ACCOUNTS);
        } catch (IOException e) {
            throw new IllegalStateException("cannot make a temporary home", e);
        }
    }

    private List<RealFile> byLabel() {
        return files.stream().sorted(Comparator.comparingInt(f -> RealFile.number(f.label()))).toList();
    }

    private static List<Txn> txns(List<Stored<TxnVersion>> current) {
        return current.stream().map(Txn::of).toList();
    }

    private static List<Txn> byKey(List<Txn> txns) {
        return txns.stream().sorted(Comparator.comparing(Txn::key)).toList();
    }

    private static long differing(List<Txn> a, List<Txn> b) {
        Set<Txn> sa = new HashSet<>(a);
        Set<Txn> sb = new HashSet<>(b);
        return Stream.concat(a.stream().filter(t -> !sb.contains(t)), b.stream().filter(t -> !sa.contains(t)))
                .map(Txn::key).distinct().count();
    }

    /** The committed samples, each named by its path under {@code samples/}. */
    private static List<ExportFile> samples() throws IOException {
        Path root = Path.of(System.getProperty("budget.repo.root"), "samples");
        List<ExportFile> out = new ArrayList<>();
        try (Stream<Path> s = Files.walk(root)) {
            for (Path p : s.filter(Files::isRegularFile).sorted().toList()) {
                out.add(new ExportFile(root.relativize(p).toString(), Files.readAllBytes(p)));
            }
        }
        return out;
    }

    /**
     * The shape with each recomputed cell that is not empty read as {@code derived}: a sample's balances and
     * points come from its invented amounts, so their sign says nothing about the real file's structure.
     */
    private static Census.Shape structural(Census.Shape s) {
        Layout layout = Layout.ALL.stream().filter(l -> l.name().equals(s.layout())).findFirst().orElseThrow();
        if (s.cells().size() != layout.columns().size()) {
            return s;
        }
        List<String> cells = new ArrayList<>(s.cells());
        for (int c = 0; c < cells.size(); c++) {
            String cell = cells.get(c);
            if (layout.columns().get(c).role() instanceof Role.Derived && !cell.replace("\"", "").equals("empty")) {
                cells.set(c, cell.startsWith("\"") ? "\"derived\"" : "derived");
            }
        }
        return new Census.Shape(s.layout(), cells, s.group());
    }

    /** A census shape with every letter as {@code A} and digit as {@code 9}, but the census's own labels. */
    private static String shape(Census.Shape s) {
        List<String> cells = new ArrayList<>();
        for (String cell : s.cells()) {
            List<String> tokens = new ArrayList<>();
            for (String t : cell.split(" ", -1)) {
                String bare = t.replace("\"", "").replaceFirst("^\\+", "");
                boolean label = Census.LABELS.contains(bare) || bare.equals("derived");
                tokens.add(label ? t : t.replaceAll("\\p{L}", "A").replaceAll("\\p{N}", "9"));
            }
            cells.add(String.join(" ", tokens));
        }
        return s.layout() + " | " + String.join(" | ", cells) + (s.group() > 1 ? " | group " + s.group() : "");
    }

    private static String counts(Map<String, Integer> counts) {
        List<String> parts = new ArrayList<>();
        counts.forEach((k, n) -> parts.add(k + " " + n));
        return String.join(", ", parts);
    }

    private static void write(Path snapshot, TreeSet<String> keys) throws IOException {
        Files.createDirectories(snapshot.getParent());
        Path temp = snapshot.resolveSibling(".keys.txt.tmp");
        Files.write(temp, keys, StandardCharsets.UTF_8);
        Files.move(temp, snapshot, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }
}
