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

package budget.core.app;

import budget.core.BuiltHome;
import budget.core.Folders;
import budget.core.budget.MonthRange;
import budget.core.budget.MonthView;
import budget.core.classify.Category;
import budget.core.classify.Classification;
import budget.core.classify.Condition;
import budget.core.classify.Condition.RegexMatch;
import budget.core.classify.Condition.TextMatch;
import budget.core.classify.Condition.TextOp;
import budget.core.classify.Field;
import budget.core.classify.RuleSpec;
import budget.core.ingest.FormatRegistry;
import budget.core.ingest.formats.Formats;
import budget.core.ingest.formats.bofa.BofaCheckingCsv;
import budget.core.ingest.formats.citi.CitiCardCsv;
import budget.core.model.AccountConfig;
import budget.core.model.AccountType;
import budget.core.store.ArchiveStore;
import budget.core.store.ChangeDetail;
import budget.core.store.ChangeLog;
import budget.core.store.Db;
import budget.core.store.ImportFiles;
import budget.core.store.Migrator;
import budget.core.store.OverrideVersion;
import budget.core.store.Sha256;
import budget.core.store.Stored;
import budget.core.store.Stores;
import budget.core.store.TxnVersion;
import budget.core.store.Txns;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;

/** A migrated database and an archive in a temporary folder, all four formats, and a clock the test sets. */
final class Pipeline implements AutoCloseable {
    static final String CITI_HEADER = "Status,Date,Description,Debit,Credit";

    /** The id of the Citi card of 02 §9. */
    static final String CITI = "citi";

    /** 02 §9: file A, downloaded 16 March. */
    static final byte[] A = citi(
            "Cleared,03/16/2024,GROCER,52.10,",
            "Cleared,03/12/2024,BOOKS,30.00,",
            "Cleared,03/09/2024,CAFE,14.25,",
            "Cleared,03/09/2024,CAFE,14.25,");

    static final String A_AT = "2024-03-16T20:00:00Z";

    /** 02 §9: file B, downloaded 2 April. */
    static final byte[] B = citi(
            "Cleared,03/28/2024,FUEL,41.00,",
            "Cleared,03/16/2024,GROCER,52.10,",
            "Cleared,03/16/2024,GROCER,52.10,",
            "Cleared,03/12/2024,BOOKSHOP,30.00,",
            "Cleared,03/09/2024,CAFE,14.25,",
            "Cleared,03/09/2024,CAFE,14.25,");

    static final String B_AT = "2024-04-02T20:00:00Z";

    /** A key of the right shape that no transaction has. */
    static final String NO_SUCH_KEY = "t" + "a".repeat(24);

    private static final Built AFTER_A = new Built("after-a", Pipeline::startWithA);

    final SetClock clock = new SetClock(Instant.parse("2026-12-07T12:00:00Z"));
    final Db db;
    final ChangeLog changes = new ChangeLog(clock);
    final Stores stores = Stores.over(changes);
    final ArchiveStore archive;
    final FormatRegistry formats = Formats.registry();
    final ImportFiles files = stores.files();
    final Txns txns = stores.txns();
    final ConfigExportService export;
    final BackupService backups;
    final LedgerService ledger;
    final Categorizer categorizer;
    final AccountService accountService;
    final IngestService ingest;
    final CategoryService categories;
    final RuleService rules;
    final DecisionService decisions;
    final BrowseService browse;
    final BudgetService budgets;
    final WhatIfMarks whatIf;
    final ConfigApplyService config;
    final ReparseService reparse;
    private final Path home;

    /** On a folder that holds a database already, such as a copy of another pipeline's, it goes on from there. */
    Pipeline(Path home) {
        this.home = home;
        db = new Db(home.resolve("budget.sqlite3"));
        new Migrator().migrate(db);
        archive = new ArchiveStore(home, clock);
        export = new ConfigExportService(db, stores, clock);
        backups = new BackupService(db, stores, home, clock, new Retention(14, 24), export);
        Services services = Services.over(db, stores, home, formats, clock, export, backups, Optional.empty());
        ledger = services.ledger();
        categorizer = services.categorizer();
        accountService = services.accounts();
        ingest = services.ingest();
        categories = services.categories();
        rules = services.rules();
        decisions = services.decisions();
        browse = services.browse();
        budgets = services.budgets();
        whatIf = services.whatIf();
        config = services.config();
        reparse = reparse(formats);
    }

    /** A new pipeline whose one account is the card {@link #CITI}. */
    static Pipeline withCiti(Path home) {
        Pipeline p = new Pipeline(home);
        p.citiCard();
        return p;
    }

    /** Configures the card {@link #CITI} as the one account. */
    void citiCard() {
        accounts(CITI + ":" + CitiCardCsv.ID);
    }

    /**
     * The ledger of 02 §9 after file A, as {@link #startWithA} makes it. It is built once in a test run; this is
     * a pipeline over a copy of it in the empty folder {@code to}.
     */
    static AfterA afterA(Path to) {
        Pipeline p = AFTER_A.copyTo(to);
        return new AfterA(p, p.key(CITI, "CAFE"), p.key(CITI, "BOOKS"), p.key(CITI, "GROCER"),
                p.category("Groceries"), p.category("Dining Out"), p.category("Shopping"));
    }

    /**
     * Makes of this new pipeline the ledger of 02 §9 after file A: the card {@link #CITI} as its one account,
     * the default categories, and {@link #A} uploaded as {@code a.csv} at {@link #A_AT}.
     */
    void startWithA() {
        citiCard();
        categories.seedDefaults();
        upload(A_AT, A, "a.csv");
    }

    /**
     * The ledger of 02 §9 after file A: its pipeline, the keys of its three transactions and the ids of three
     * of the default categories.
     */
    record AfterA(Pipeline p, String cafe, String books, String grocer, long groceries, long dining,
            long shopping) {}

    /** A reparse with the formats registered as {@code current} has them: a parser fix is a different registry. */
    ReparseService reparse(FormatRegistry current) {
        return new ReparseService(db, stores, archive, current, ledger, categorizer, backups);
    }

    /** An import service like this pipeline's, over another ledger service. */
    IngestService ingest(LedgerService ledger) {
        return new IngestService(db, stores, archive, formats, ledger, categorizer);
    }

    /** An account that is a checking account when its format is the checking one, and a credit card otherwise. */
    static AccountConfig account(String id, String name, String formatId) {
        return new AccountConfig(id, name,
                formatId.equals(BofaCheckingCsv.ID) ? AccountType.CHECKING : AccountType.CREDIT_CARD, formatId);
    }

    /** Configures accounts given as {@code id:format}, each as {@link #account} makes it, named after its id. */
    void accounts(String... idAndFormat) {
        List<AccountConfig> configs = Arrays.stream(idAndFormat).map(s -> s.split(":"))
                .map(p -> account(p[0], p[0], p[1])).toList();
        accountService.sync(configs);
    }

    /** One file sent at {@code receivedAt}, as a client sends it: its format decides its account. */
    ImportReport upload(String receivedAt, byte[] bytes, String name) {
        clock.set(Instant.parse(receivedAt));
        return Sent.one(ingest, name, bytes);
    }

    /** The same for a file whose format two accounts read: sent, then assigned. */
    ImportReport upload(String receivedAt, byte[] bytes, String name, String account) {
        clock.set(Instant.parse(receivedAt));
        return Sent.into(ingest, name, bytes, account);
    }

    List<Stored<TxnVersion>> current(String account) {
        return db.read(sql -> txns.current(sql, account));
    }

    /** The id of the file with these bytes, which was offered before. */
    long file(byte[] bytes) {
        return db.read(sql -> files.bySha256(sql, Sha256.hex(bytes))).orElseThrow().id();
    }

    /** The key of the account's one current transaction with that description. */
    String key(String account, String description) {
        List<String> keys = current(account).stream().map(Stored::value)
                .filter(v -> v.description().equals(description)).map(TxnVersion::key).toList();
        if (keys.size() != 1) {
            throw new IllegalStateException(keys.size() + " current transactions with that description");
        }
        return keys.getFirst();
    }

    /** The id of the category with that name; the defaults must be seeded or the category added. */
    long category(String name) {
        return categories.all().stream().filter(c -> c.name().equals(name)).map(Category::id).findFirst()
                .orElseThrow();
    }

    /** Every {@code txn_class} row by transaction key. */
    Map<String, Classification> classes() {
        return db.read(stores.classes()::all);
    }

    /**
     * The account's current transactions in display order, each as {@code category | merchant | source | rule id}
     * from its {@code txn_class} row, by description. A card payment's source goes with the card it pays:
     * {@code payment of card}, and an excluded transaction ends with its reason: {@code | excluded as Reimbursed}.
     */
    Map<String, String> classified(String account) {
        Map<String, Classification> rows = classes();
        Map<Long, String> names = new LinkedHashMap<>();
        categories.all().forEach(c -> names.put(c.id(), c.name()));
        Map<String, String> out = new LinkedHashMap<>();
        for (Stored<TxnVersion> t : current(account)) {
            Classification c = Objects.requireNonNull(rows.get(t.value().key()), "no txn_class row");
            out.put(t.value().description(), (c.categoryId() == null ? "none" : names.get(c.categoryId())) + " | "
                    + c.merchant() + " | " + c.source().name().toLowerCase(Locale.ROOT)
                    + (c.payment() ? " of " + c.paidAccount() : "") + " | "
                    + (c.ruleId() == null ? "-" : c.ruleId())
                    + (c.excluded() ? " | excluded as " + names.get(c.excludedId()) : ""));
        }
        return out;
    }

    /**
     * Gives a transaction a decision whose category is a reason, as a decision is once its category's kind is
     * changed to excluded: a version with the reason as its category, which carries the rest of the decision
     * in force forward, and the cache recomputed.
     */
    void reasonAsCategory(String txnKey, long reasonId) {
        db.write(sql -> {
            Optional<Stored<OverrideVersion>> current = stores.overrides().current(sql, txnKey);
            long change = changes.append(sql,
                    ChangeDetail.Decision.of(txnKey, List.of(ChangeDetail.Decision.Field.CATEGORY)));
            stores.overrides().append(sql, new OverrideVersion(txnKey, change, current.map(Stored::id).orElse(null),
                    reasonId, null, current.map(o -> o.value().merchant()).orElse(null),
                    current.map(o -> o.value().note()).orElse(null),
                    current.map(o -> o.value().hiddenCount()).orElse(0), null));
            return categorizer.recomputeAll(sql);
        });
    }

    static RuleSpec rule(Long categoryId, String merchantName, Condition... conditions) {
        return new RuleSpec(List.of(conditions), categoryId, merchantName, null);
    }

    static Condition description(String contains) {
        return new TextMatch(Field.DESCRIPTION, TextOp.CONTAINS, contains);
    }

    /** The condition every transaction meets: a rule with it alone is as broad as a rule gets. */
    static Condition anything() {
        return new RegexMatch(Field.DESCRIPTION, ".");
    }

    List<Stored<TxnVersion>> all() {
        return db.read(sql -> txns.all(sql));
    }

    /** The versions one change wrote, as {@code op description}, in id order. */
    List<String> versions(long changeId) {
        return all().stream().map(Stored::value).filter(v -> v.changeId() == changeId)
                .map(v -> v.op() + " " + v.description()).toList();
    }

    /**
     * The months of {@code range} in which the invariant of 03 §4.2 does not hold: what the budgets and
     * discretionary have left together is the totals less the spending of every month of the plan so far.
     * {@code range} begins in the plan's first month or before it; a month without a total is before the plan.
     */
    List<YearMonth> monthsOffThePlan(MonthRange range) {
        List<YearMonth> off = new ArrayList<>();
        long left = 0;
        for (MonthView view : budgets.months(range)) {
            if (view.total() != null) {
                left += view.total() - view.summary().spending();
                if (view.summary().budgets().remaining() + view.discretionary().remaining() != left) {
                    off.add(view.month());
                }
            }
        }
        return off;
    }

    /** Every row of every table as text, by table: for showing that nothing at all was written. */
    Map<String, List<String>> everyRow() {
        return everyRow(db);
    }

    /** The same of any database, such as a snapshot. */
    static Map<String, List<String>> everyRow(Db db) {
        return db.read(sql -> {
            Map<String, List<String>> out = new LinkedHashMap<>();
            for (String table : sql.query("SELECT name FROM sqlite_schema WHERE type = 'table' ORDER BY name",
                    r -> r.str("name"))) {
                List<String> columns = sql.query("SELECT name FROM pragma_table_info(?)", r -> r.str("name"), table);
                out.put(table, sql.query("SELECT " + String.join(" || '|' || ", columns.stream()
                        .map(c -> "quote(\"" + c + "\")").toList()) + " AS v FROM \"" + table + "\" ORDER BY rowid",
                        r -> r.str("v")));
            }
            return out;
        });
    }

    long count(String table) {
        return db.read(sql -> sql.one("SELECT COUNT(*) AS n FROM " + table, r -> r.lng("n")).orElseThrow());
    }

    /** How many files the archive holds, not counting their sidecars. */
    long archived() {
        return Folders.files(home.resolve("archive")).stream().filter(f -> !f.endsWith(".meta.json")).count();
    }

    /** The names of what is in the backups folder, sorted; none when there is no such folder yet. */
    List<String> backups() {
        Path folder = home.resolve("backups");
        return Files.isDirectory(folder) ? Folders.names(folder) : List.of();
    }

    long lastChange() {
        return db.read(sql -> sql.one("SELECT MAX(id) AS n FROM change_log", r -> r.lng("n")).orElseThrow());
    }

    /** A Citi export: the header and the given rows, newest first as the bank writes them. */
    static byte[] citi(String... rows) {
        StringBuilder sb = new StringBuilder(CITI_HEADER).append('\n');
        for (String r : rows) {
            sb.append(r).append('\n');
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public void close() {
        db.close();
    }

    /**
     * A home that a pipeline fills once in a test run, for the tests of a class that all start from it: each
     * works on a copy, so none sees what another wrote.
     */
    static final class Built {
        private final BuiltHome home;
        private Instant left;

        /** {@code fill} is given a new pipeline, and is not run until the first copy is asked for. */
        Built(String name, Consumer<Pipeline> fill) {
            home = new BuiltHome(name, folder -> {
                try (Pipeline p = new Pipeline(folder)) {
                    fill.accept(p);
                    left = p.clock.now;
                }
            });
        }

        /** A pipeline over a copy of the home in the empty folder {@code to}, its clock where the filling left it. */
        synchronized Pipeline copyTo(Path to) {
            home.copyTo(to);
            Pipeline p = new Pipeline(to);
            p.clock.set(left);
            return p;
        }
    }

    static final class SetClock extends Clock {
        private final ZoneId zone;
        private Instant now;

        SetClock(Instant now) {
            this(now, ZoneOffset.UTC);
        }

        SetClock(Instant now, ZoneId zone) {
            this.now = now;
            this.zone = zone;
        }

        void set(Instant instant) {
            now = instant;
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
