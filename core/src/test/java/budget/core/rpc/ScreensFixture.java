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

package budget.core.rpc;

import budget.core.BuiltHome;
import budget.core.Samples;
import budget.core.app.AssistService;
import budget.core.app.BackupService;
import budget.core.app.BrowseService;
import budget.core.app.BudgetService;
import budget.core.app.CategoryService;
import budget.core.app.ConfigApplyService;
import budget.core.app.ConfigExportService;
import budget.core.app.DecisionService;
import budget.core.app.DecisionService.Setting;
import budget.core.app.FixedCiti;
import budget.core.app.HeldAssistant;
import budget.core.app.IngestService;
import budget.core.app.IngestService.Upload;
import budget.core.app.Page;
import budget.core.app.ReparseService;
import budget.core.app.ReviewService;
import budget.core.app.Retention;
import budget.core.app.RuleService;
import budget.core.app.SampleRules;
import budget.core.app.SamplesHome;
import budget.core.app.Sent;
import budget.core.app.Services;
import budget.core.app.WhatIfMarks;
import budget.core.budget.Keeps;
import budget.core.classify.CategoryKind;
import budget.core.classify.CategorySpec;
import budget.core.classify.Condition;
import budget.core.classify.Field;
import budget.core.classify.RuleSpec;
import budget.core.ingest.FormatRegistry;
import budget.core.ingest.formats.FormatFixtures;
import budget.core.ingest.formats.Formats;
import budget.core.ingest.formats.apple.AppleCardCsv;
import budget.core.ingest.formats.bofa.BofaCheckingCsv;
import budget.core.ingest.formats.citi.CitiCardCsv;
import budget.core.ingest.formats.robinhood.RobinhoodCardCsv;
import budget.core.model.AccountConfig;
import budget.core.model.AccountType;
import budget.core.model.Money;
import budget.core.store.ArchiveStore;
import budget.core.store.ChangeLog;
import budget.core.store.Db;
import budget.core.store.Migrator;
import budget.core.store.Stores;
import budget.core.view.ProtocolJson;
import budget.core.view.screens.Ending;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * A database in a temporary folder built from the committed samples with fixed receipt times, and a dispatcher
 * over every UI method. Five accounts: the four of the samples and a second Citi card, so a Citi file offered
 * without an account waits for one. The default categories and a second reason for excluding, Points, which
 * is the home's own; {@link SampleRules}, and before them a rule with a note that excludes redeemed points as
 * Points. Files, in id order: both cuts of {@code bofa-checking-csv/1}
 * and {@code apple-card-csv/1} interleaved, {@code citi-card-csv/2-early} into {@code citi-card}, then three
 * invented ones: unrecognized, failing a check, needing an account. Then the early BofA cut is withdrawn.
 *
 * <p>Then the decisions, all on the Citi card in August 2024, each a minute after the one before: the charge of
 * the 6th that came twice is Groceries, renamed, has a note and one copy hidden; the one of the 14th is
 * Housing, and the same merchant's of the 28th is left alone, so it has history; the one of the 16th is
 * renamed; the one of the 23rd is Groceries and excluded as Reimbursed with a note, in one edit; the second of
 * the 5th is hidden whole.
 *
 * <p>Then the budgets: Groceries 250.00 a month, kept always, from January 2023 and 300.00 from May 2023, so
 * that March 2023 carries an overspent February in; Dining Out 150.00 from January 2023, ended from June 2023;
 * Subscriptions 15.00, kept always, from February 2023, untouched in March; Housing 700.00 from August 2024;
 * and Film Club 20.00 from March 2023, set before the category was archived. No month before 2023 has a budget.
 * Then the plan (03 §4.2): a total of 240,000.00 a month from January 2025, the month from which Subscriptions
 * keeps what it has left until the end of the year. No month before 2025 has a total.
 * A sixth account, Old Savings, is no longer configured.
 */
final class ScreensFixture implements AutoCloseable {
    static final List<AccountConfig> ACCOUNTS = List.of(
            new AccountConfig("bofa-checking", "BofA Checking", AccountType.CHECKING, BofaCheckingCsv.ID),
            new AccountConfig("citi-card", "Citi Card", AccountType.CREDIT_CARD, CitiCardCsv.ID),
            new AccountConfig("robinhood-card", "Robinhood Card", AccountType.CREDIT_CARD, RobinhoodCardCsv.ID),
            new AccountConfig("apple-card", "Apple Card", AccountType.CREDIT_CARD, AppleCardCsv.ID),
            new AccountConfig("citi-card-2", "Citi Card 2", AccountType.CREDIT_CARD, CitiCardCsv.ID));
    /** Configured once and then taken out of the configuration: inactive, with no transactions. */
    static final AccountConfig CLOSED =
            new AccountConfig("old-savings", "Old Savings", AccountType.SAVINGS, BofaCheckingCsv.ID);
    static final byte[] UNRECOGNIZED = "Invented notes, not a bank export.\n".getBytes(StandardCharsets.UTF_8);
    static final byte[] FAILING = ("Transaction Date,Clearing Date,Description,Merchant,Category,Type,Amount (USD),"
            + "Purchased By\n13/45/2025,05/02/2025,\"INVENTED SHOP\",\"Invented Shop\",\"Other\",\"Purchase\","
            + "\"12.00\",\"Invented Person\"\n").getBytes(StandardCharsets.UTF_8);
    static final byte[] NEEDS_ACCOUNT = ("Status,Date,Description,Debit,Credit\n"
            + "Cleared,05/03/2025,\"INVENTED DINER\",21.50,\n").getBytes(StandardCharsets.UTF_8);
    static final FormatRegistry FORMATS = Formats.registry();
    /** As {@link #FORMATS}, with a Citi parser one version on that reads INVENTED CAFE as INVENTED COFFEE HOUSE. */
    static final FormatRegistry FIXED = FixedCiti.registry("INVENTED CAFE", "INVENTED COFFEE HOUSE");
    static final byte[] CAFES = ("Status,Date,Description,Debit,Credit\n"
            + "Cleared,05/09/2025,\"INVENTED GROCER\",64.20,\n"
            + "Cleared,05/06/2025,\"INVENTED CAFE\",4.75,\n"
            + "Cleared,05/03/2025,\"INVENTED DINER\",21.50,\n").getBytes(StandardCharsets.UTF_8);
    /**
     * Invented Citi rows whose date on line 10 is none: its excerpt is lines 7 to 13, where the numbers get
     * wider, line 8 is wider than most terminals and line 11 has a run of spaces.
     */
    static final byte[] MISTYPED = ("Status,Date,Description,Debit,Credit\n"
            + "Cleared,05/20/2025,\"INVENTED CAFE\",5.10,\n"
            + "Cleared,05/19/2025,\"INVENTED GROCER\",58.90,\n"
            + "Cleared,05/16/2025,\"INVENTED CINEMA\",18.00,\n"
            + "Cleared,05/15/2025,\"INVENTED PHARMACY\",12.00,\n"
            + "Cleared,05/14/2025,\"INVENTED BOOKSHOP\",30.00,\n"
            + "Cleared,05/13/2025,\"INVENTED BAKERY\",6.00,\n"
            + "Cleared,05/12/2025,\"INVENTED HARDWARE AND GARDEN SUPPLY OF THE NORTH SHORE 0042\",118.40,\n"
            + "Cleared,05/09/2025,\"INVENTED FUEL STOP\",41.00,\n"
            + "Cleared,13/45/2025,\"INVENTED TEA ROOM\",9.25,\n"
            + "Cleared,05/06/2025,\"INVENTED   CAFE\",4.75,\n"
            + "Cleared,05/05/2025,\"INVENTED GROCER\",64.20,\n"
            + "Cleared,05/03/2025,\"INVENTED DINER\",21.50,\n"
            + "Cleared,05/02/2025,\"INVENTED FLORIST\",15.00,\n").getBytes(StandardCharsets.UTF_8);
    /** One line of an invented checking export. */
    record Entry(String date, String description, long cents) {}

    private static Entry ach(String date, String company, String type, long cents) {
        return new Entry(date, company + " DES:" + type + " ID:99812 INDN:JORDAN SAMPLE CO ID:5550142 PPD", cents);
    }

    /**
     * Invented checking rows from January to April 2026. What goes out is in five patterns: rent three times,
     * two cheques, a transfer, a tax payment and the fee for a wire. What comes in is money in and in no
     * pattern: pay three times and an expense claim from the same company, interest twice and a transfer back.
     */
    static final List<Entry> PATTERNED = List.of(
            ach("01/05/2026", "HARBOR PROPERTY", "RENT", -80000),
            ach("01/15/2026", "PINEGATE MILLS", "PAYROLL", 250000),
            new Entry("01/20/2026", "Check 1041", -3000),
            new Entry("01/30/2026", "Interest Earned", 12),
            ach("02/05/2026", "HARBOR PROPERTY", "RENT", -80000),
            ach("02/13/2026", "PINEGATE MILLS", "PAYROLL", 250000),
            ach("02/17/2026", "FERNWAY BROKERAGE", "TRANSFER", -100000),
            ach("02/20/2026", "PINEGATE MILLS", "EXPENSE RE", 4120),
            new Entry("02/27/2026", "Interest Earned", 15),
            ach("03/05/2026", "HARBOR PROPERTY", "RENT", -80000),
            ach("03/13/2026", "PINEGATE MILLS", "PAYROLL", 251000),
            new Entry("03/16/2026", "Check 1042", -4500),
            ach("03/18/2026", "FERNWAY BROKERAGE", "TRANSFER", 25000),
            ach("04/15/2026", "IRS TREAS 310", "USATAXPYMT", -31200),
            new Entry("04/20/2026", "Wire Transfer Fee", -3000));
    /**
     * Invented Citi rows of the second card: one merchant four times, as three lines spell it (a branch in
     * another town, a payment processor's tag before it, a store number after it), and a cinema once, whose
     * line begins as those of the first card do ({@link #CAFES}).
     */
    static final byte[] SECOND_CARD = ("Status,Date,Description,Debit,Credit\n"
            + "Cleared,06/10/2025,\"WILLOW KETTLE NORTHTOWN\",6.20,\n"
            + "Cleared,06/08/2025,\"WILLOW KETTLE NORTHTOWN\",5.90,\n"
            + "Cleared,06/06/2025,\"SQ *WILLOW KETTLE\",4.40,\n"
            + "Cleared,06/04/2025,\"INVENTED CINEMA\",18.00,\n"
            + "Cleared,06/02/2025,\"Willow Kettle #12\",5.10,\n").getBytes(StandardCharsets.UTF_8);
    /**
     * Invented rows of March 2026 with every kind of transaction (03 §5.5). Checking: rent, the debit that
     * pays the card, pay, a transfer to a broker, a return that comes back to checking, and interest.
     */
    static final List<Entry> KINDS_CHECKING = List.of(
            ach("03/02/2026", "HARBOR PROPERTY", "RENT", -80000),
            ach("03/12/2026", "INVENTED CARD", "AUTOPAY", -12950),
            ach("03/13/2026", "PINEGATE MILLS", "PAYROLL", 251000),
            ach("03/17/2026", "FERNWAY BROKERAGE", "TRANSFER", -100000),
            new Entry("03/20/2026", "INVENTED HARDWARE RETURN", 4500),
            new Entry("03/27/2026", "Interest Earned", 15));
    /** The card of {@link #KINDS_CHECKING}: three purchases, its payment, a refund, a dinner and a reward. */
    static final byte[] KINDS_CARD = ("Status,Date,Description,Debit,Credit\n"
            + "Cleared,03/18/2026,\"INVENTED DINER\",21.50,\n"
            + "Cleared,03/14/2026,\"INVENTED BOOKSHOP\",,-30.00\n"
            + "Cleared,03/10/2026,\"AUTOPAY 480922317745013RAUTOPAY AUTO-PMT\",,-129.50\n"
            + "Cleared,03/09/2026,\"INVENTED BOOKSHOP\",30.00,\n"
            + "Cleared,03/06/2026,\"INVENTED CAFE\",4.75,\n"
            + "Cleared,03/03/2026,\"INVENTED GROCER\",64.20,\n").getBytes(StandardCharsets.UTF_8);
    static final Upload ROBINHOOD =
            new Upload("robinhood-invented.csv", FormatFixtures.bytes(RobinhoodCardCsv.ID, "good"));
    /**
     * One import of a file of each outcome: accepted into checking, a duplicate where {@link #ROBINHOOD} is
     * held, failing a check, unrecognized, needing an account, and accepted into the Apple card.
     */
    static final List<Upload> SEVERAL = List.of(
            new Upload("checking-invented.csv", checking(PATTERNED)),
            ROBINHOOD,
            new Upload("apple-broken.csv", FAILING),
            new Upload("notes.txt", UNRECOGNIZED),
            new Upload("citi-invented.csv", NEEDS_ACCOUNT),
            new Upload("apple-invented.csv", FormatFixtures.bytes(AppleCardCsv.ID, "good")));
    /** The ids of the files of {@link #SEVERAL} in {@link #several}, in the order imported. */
    static final List<Long> SEVERAL_FILES = List.of(2L, 1L, 3L, 4L, 5L, 6L);
    /** In {@link #mistyped}: {@link #MISTYPED}, and the file whose archived bytes are gone. */
    static final long MISTYPED_FILE = 1;
    static final long LOST_FILE = 2;
    static final long BOFA_EARLY = 1;
    static final long APPLE_LATE = 4;
    static final long CITI = 5;
    static final long UNRECOGNIZED_FILE = 6;
    static final long FAILED = 7;
    static final long WAITING = 8;
    static final String MONTH = "2024-08";
    /** The month the plan begins in. */
    static final YearMonth PLAN = YearMonth.parse("2025-01");
    static final long TOTAL = 24_000_000;
    /** A month of the plan that carries in, with spending in a category without a budget and in no category. */
    static final YearMonth PLANNED = YearMonth.parse("2025-03");
    static final String CARD = "citi-card";
    private static final Instant SAMPLES_LEFT_AT = Instant.parse("2026-11-30T14:00:00Z");
    private static final BuiltHome SAMPLES = new BuiltHome("screens-samples", home -> buildSamples(home).close());

    final SetClock clock = new SetClock(Instant.parse("2026-11-01T12:00:00Z"));
    private final Path home;
    final Db db;
    private final Stores stores;
    private final BackupService backups;
    private final Services services;
    final IngestService ingest;
    final BrowseService browse;
    final CategoryService categories;
    final RuleService rules;
    final DecisionService decisions;
    final BudgetService budgets;
    final ConfigExportService export;
    final ConfigApplyService config;
    final ReparseService reparse;
    final MethodRegistry registry;
    final JsonRpcDispatcher dispatcher;
    /** A client of {@link #dispatcher}. */
    final Rpc rpc;
    private final List<Core> cores = new ArrayList<>();

    /** Over the home as it is: a new one is empty, a copy goes on from where the one it copies was left. */
    private ScreensFixture(Path home, FormatRegistry current) {
        this.home = home;
        db = new Db(home.resolve("budget.sqlite3"));
        new Migrator().migrate(db);
        stores = Stores.over(new ChangeLog(clock));
        export = new ConfigExportService(db, stores, clock);
        backups = new BackupService(db, stores, home, clock, new Retention(14, 24), export);
        services = Services.over(db, stores, home, FORMATS, clock, export, backups, Optional.empty());
        ingest = services.ingest();
        browse = services.browse();
        categories = services.categories();
        rules = services.rules();
        decisions = services.decisions();
        budgets = services.budgets();
        config = services.config();
        reparse = new ReparseService(db, stores, new ArchiveStore(home, clock), current, services.ledger(),
                services.categorizer(), backups);
        registry = methods(ProtocolGoldenTest.CLOCK, Page.SIZE, Optional.empty()).registry();
        dispatcher = new JsonRpcDispatcher(registry, new ProtocolJson(), ProtocolGoldenTest.CLOCK, "1.0.0");
        rpc = Rpc.of(dispatcher);
    }

    /**
     * A core over the fixture's database with what a core keeps in memory of its own: its what-if marks
     * (03 §4.4), and the question to Claude and the proposal that waits (03 §7.1). {@code paged} is a client
     * of it that is sent the lists that page {@code size} rows at a time.
     */
    final class Core {
        final WhatIfMarks whatIf;
        final AssistService assist;
        final ReviewService review;
        /** What answers as Claude, when the test says what; nothing is asked of it unless the core has it. */
        final HeldAssistant claude = new HeldAssistant();
        final JsonRpcDispatcher dispatcher;
        final Rpc rpc;
        private final Services its;

        private Core(boolean withClaude) {
            its = Services.over(db, stores, home, FORMATS, clock, export, backups,
                    withClaude ? Optional.of(claude) : Optional.empty());
            whatIf = its.whatIf();
            assist = its.assist();
            review = its.review();
            dispatcher = dispatcher(its, Page.SIZE, Optional.empty());
            rpc = Rpc.of(dispatcher);
            cores.add(this);
        }

        /** The job's thread is gone: it answered, failed or was cancelled. */
        void settled() {
            if (!assist.awaitEnd(Duration.ofSeconds(30))) {
                throw new AssertionError("the question to Claude is still being asked");
            }
        }

        Rpc paged(int size) {
            return Rpc.of(sending(size));
        }

        /** A dispatcher of this core that sends the lists that page {@code size} rows at a time. */
        JsonRpcDispatcher sending(int size) {
            return dispatcher(its, size, Optional.empty());
        }

        /** A dispatcher of this core that was told of {@code ending}. */
        JsonRpcDispatcher toldOf(Ending ending) {
            return dispatcher(its, Page.SIZE, Optional.of(ending));
        }

        private JsonRpcDispatcher dispatcher(Services of, int pageSize, Optional<Ending> ending) {
            return new JsonRpcDispatcher(
                    new UiMethods(of, export, reparse, ProtocolGoldenTest.CLOCK, pageSize, ending).registry(),
                    new ProtocolJson(), ProtocolGoldenTest.CLOCK, "1.0.0");
        }
    }

    /**
     * Another core over the same database, as one started on this home again: it has no mark, and those set
     * in it are not the fixture's own core's, nor another's. A test of marks takes one, so it copies no home.
     */
    Core restarted() {
        return new Core(false);
    }

    /** Another core over the same database on which Claude is set up, as {@link Core#claude}. */
    Core withClaude() {
        return new Core(true);
    }

    /**
     * A new home with the accounts and the default categories. {@code current} are the formats a reparse
     * reads with; the imports read with {@link #FORMATS}.
     */
    static ScreensFixture started(Path home, FormatRegistry current) {
        ScreensFixture f = new ScreensFixture(home, current);
        f.services.accounts().sync(Stream.concat(ACCOUNTS.stream(), Stream.of(CLOSED)).toList());
        f.services.accounts().sync(ACCOUNTS);
        f.categories.seedDefaults();
        return f;
    }

    /** Takes one account out of the configuration, which leaves it inactive. */
    void without(String accountId) {
        services.accounts().sync(ACCOUNTS.stream().filter(a -> !a.id().equals(accountId)).toList());
    }

    /** A dispatcher over the same database whose clock stands at {@code instant}, in the golden clock's zone. */
    JsonRpcDispatcher at(String instant) {
        return at(Clock.fixed(Instant.parse(instant), ProtocolGoldenTest.CLOCK.getZone()), Optional.empty());
    }

    /** A dispatcher over the same database by the clock {@code then}, told of what is {@code ending}. */
    JsonRpcDispatcher at(Clock then, Optional<Ending> ending) {
        return at(then, Page.SIZE, ending);
    }

    /** A dispatcher over the same database that sends the lists that page {@code size} rows at a time. */
    JsonRpcDispatcher paged(int size) {
        return at(ProtocolGoldenTest.CLOCK, size, Optional.empty());
    }

    private JsonRpcDispatcher at(Clock then, int pageSize, Optional<Ending> ending) {
        return new JsonRpcDispatcher(methods(then, pageSize, ending).registry(), new ProtocolJson(), then, "1.0.0");
    }

    private UiMethods methods(Clock then, int pageSize, Optional<Ending> ending) {
        return new UiMethods(services, export, reparse, then, pageSize, ending);
    }

    /** Accounts and the default categories only. */
    static ScreensFixture empty(Path home) {
        return started(home, FORMATS);
    }

    /**
     * The samples home of the class comment, in the empty folder {@code home}: a copy of one that is built
     * once in a test run, with the clock where the build left it. What a test writes stays in its copy.
     */
    static ScreensFixture samples(Path home) {
        SAMPLES.copyTo(home);
        ScreensFixture f = new ScreensFixture(home, FORMATS);
        f.clock.set(SAMPLES_LEFT_AT);
        return f;
    }

    /**
     * {@link #samples} with four purchases spread over months (03 §3), a minute apart. May 2025 is the current
     * month. Checking's 5,566.23 of April 28, 2025, over 24 months, to March 2027; its 4,475.75 of
     * May 6, 2025, over 3, to July 2025; the card's 621.77 of August 14, 2024, which is Housing and budgeted,
     * over 12, to July 2025; and the card's 82.05 of August 5, 2024, over 3, whose parts are all behind.
     */
    static ScreensFixture spread(Path home) {
        ScreensFixture f = samples(home);
        f.clock.set(Instant.parse("2026-11-29T15:00:00Z"));
        f.spreadOver(f.dated("2025-04-28", -556623), 24);
        f.spreadOver(f.dated("2025-05-06", -447575), 3);
        f.spreadOver(f.august(14, "KUTEB"), 12);
        f.spreadOver(f.august(5, "ZEBUMUS"), 3);
        f.clock.set(SAMPLES_LEFT_AT);
        return f;
    }

    private void spreadOver(String key, int months) {
        clock.set(clock.instant().plusSeconds(60));
        decisions.setSpread(key, months);
    }

    /**
     * The home of {@link SamplesHome} as it was imported, in the empty folder {@code home}: an account for each
     * of the four formats, named after it, and no rule, decision or budget.
     */
    static ScreensFixture unruled(Path home) {
        SamplesHome.copyImported(home);
        ScreensFixture f = new ScreensFixture(home, FORMATS);
        f.clock.set(SAMPLES_LEFT_AT);
        return f;
    }

    /** The one place the samples home is made. */
    private static ScreensFixture buildSamples(Path home) {
        ScreensFixture f = started(home, FORMATS);
        f.categories.add(new CategorySpec("Points", "Excluded", CategoryKind.EXCLUDED, 1));
        SampleRules.install(f.categories, f.rules);
        f.rules.add(new RuleSpec(List.of(new Condition.TextMatch(Field.DESCRIPTION, Condition.TextOp.STARTS_WITH,
                "Thankyou Points Redeemed")), f.category("Points"), null, "Points redeemed"));
        long broad = f.rules.add(new RuleSpec(List.of(Condition.text(Field.DESCRIPTION, "contains", "zuv")),
                f.category("Housing"), null, "Too broad")).rule().id();
        f.rules.setEnabled(broad, false);
        f.rules.move(broad, f.rules.all().size());
        f.categories.setArchived(f.categories.add(
                new CategorySpec("Film Club", "Lifestyle", CategoryKind.EXPENSE, 9)).id(), true);
        f.sample("2026-11-02T14:00:00Z", "bofa-checking-csv/1-early.csv");
        f.sample("2026-11-03T14:00:00Z", "apple-card-csv/1-early.csv");
        f.sample("2026-11-16T14:00:00Z", "bofa-checking-csv/1-late.csv");
        f.sample("2026-11-17T14:00:00Z", "apple-card-csv/1-late.csv");
        f.offer("2026-11-20T14:00:00Z", Samples.bytes("citi-card-csv/2-early.csv"), "citi-card-csv-2-early.csv", CARD);
        f.offer("2026-11-21T14:00:00Z", UNRECOGNIZED, "notes.txt");
        f.offer("2026-11-22T14:00:00Z", FAILING, "apple-broken.csv");
        f.offer("2026-11-23T14:00:00Z", NEEDS_ACCOUNT, "citi-invented.csv");
        f.clock.set(Instant.parse("2026-11-25T14:00:00Z"));
        f.ingest.withdraw(BOFA_EARLY);
        f.decide();
        f.clock.set(Instant.parse("2026-11-28T14:00:00Z"));
        f.budget();
        f.clock.set(SAMPLES_LEFT_AT);
        return f;
    }

    /**
     * Accounts, the default categories with the excluded one archived, and one invented Robinhood file: posted
     * transactions and a pending one, in March 2026.
     */
    static ScreensFixture small(Path home) {
        ScreensFixture f = started(home, FORMATS);
        f.categories.setArchived(f.category("Reimbursed"), true);
        f.robinhood("2026-11-02T14:00:00Z");
        return f;
    }

    /** The invented Robinhood file: posted transactions and a pending one. */
    private void robinhood(String at) {
        offer(at, ROBINHOOD.bytes(), ROBINHOOD.name());
    }

    /**
     * Accounts, the default categories, the invented Robinhood file, and a week later {@link #SEVERAL} sent as
     * one import (02 §7), whose files are {@link #SEVERAL_FILES}. Nothing has a category.
     */
    static ScreensFixture several(Path home) {
        ScreensFixture f = started(home, FORMATS);
        f.robinhood("2026-11-02T14:00:00Z");
        f.clock.set(Instant.parse("2026-11-09T14:00:00Z"));
        f.ingest.upload(SEVERAL);
        f.clock.set(Instant.parse("2026-11-30T14:00:00Z"));
        return f;
    }

    /**
     * A database whose Citi file was read by a parser that has been fixed since ({@link #FIXED}): two invented
     * files, a Citi one with three charges and a Robinhood one. The cafe's charge has a category by decision,
     * and under the fixed parser it is another transaction.
     */
    static ScreensFixture behind(Path home) {
        ScreensFixture f = started(home, FIXED);
        f.offer("2026-11-02T14:00:00Z", CAFES, "citi-invented.csv", "citi-card");
        f.robinhood("2026-11-03T14:00:00Z");
        f.clock.set(Instant.parse("2026-11-05T14:00:00Z"));
        f.decisions.setCategory(f.text("SELECT key AS v FROM txn_current WHERE description = 'INVENTED CAFE'"),
                f.category("Dining Out"));
        f.clock.set(Instant.parse("2026-11-30T14:00:00Z"));
        return f;
    }

    /**
     * Two invented Citi files that failed a check naming a line: {@link #MISTYPED}, and one that the archive
     * has lost since.
     */
    static ScreensFixture mistyped(Path home) {
        ScreensFixture f = started(home, FORMATS);
        f.offer("2026-11-02T14:00:00Z", MISTYPED, "citi-mistyped.csv", CARD);
        f.offer("2026-11-03T14:00:00Z", ("Status,Date,Description,Debit,Credit\n"
                + "Cleared,13/45/2025,\"INVENTED DINER\",21.50,\n").getBytes(StandardCharsets.UTF_8),
                "citi-lost.csv", CARD);
        try {
            Files.delete(f.archived(LOST_FILE));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        f.clock.set(Instant.parse("2026-11-30T14:00:00Z"));
        return f;
    }

    /** A checking export of the entries, in their order, after a balance of 1,000.00 on 2 January 2026. */
    static byte[] checking(List<Entry> entries) {
        long balance = 100000;
        StringBuilder rows = new StringBuilder("01/02/2026,Beginning balance as of 01/02/2026,,\"1000.00\"\n");
        for (Entry e : entries) {
            balance += e.cents();
            rows.append("%s,\"%s\",\"%s\",\"%s\"\n".formatted(e.date(), e.description(),
                    Money.toDecimal(e.cents()), Money.toDecimal(balance)));
        }
        return ("Description,,Summary Amt.\nBeginning balance as of 01/02/2026,,\"1000.00\"\n"
                + "Total credits,,\"%s\"\nTotal debits,,\"%s\"\nEnding balance as of %s,,\"%s\"\n\n"
                + "Date,Description,Amount,Running Bal.\n%s").formatted(
                        Money.toDecimal(entries.stream().mapToLong(Entry::cents).filter(c -> c > 0).sum()),
                        Money.toDecimal(entries.stream().mapToLong(Entry::cents).filter(c -> c < 0).sum()),
                        entries.getLast().date(), Money.toDecimal(balance), rows).getBytes(StandardCharsets.UTF_8);
    }

    /**
     * Invented files with nothing categorised, for the patterns (03 §7): checking with {@link #PATTERNED},
     * the first Citi card with {@link #CAFES} and the second with {@link #SECOND_CARD}.
     */
    static ScreensFixture patterned(Path home) {
        ScreensFixture f = started(home, FORMATS);
        f.offer("2026-11-02T14:00:00Z", checking(PATTERNED), "checking-invented.csv");
        f.offer("2026-11-03T14:00:00Z", CAFES, "citi-invented.csv", CARD);
        f.offer("2026-11-04T14:00:00Z", SECOND_CARD, "citi-2-invented.csv", "citi-card-2");
        f.clock.set(Instant.parse("2026-11-30T14:00:00Z"));
        return f;
    }

    /**
     * {@link #KINDS_CHECKING} and {@link #KINDS_CARD} with what makes a transaction of every kind on each
     * account: a rule that makes the broker's a transfer, and two decisions. The return to checking is
     * Home Care, so a refund; the dinner is excluded as Reimbursed. The rest is left to itself: checking's pay
     * and interest are money in, the card's credit is a refund, and the payment is found on both sides.
     */
    static ScreensFixture kinds(Path home) {
        ScreensFixture f = started(home, FORMATS);
        f.offer("2026-11-02T14:00:00Z", checking(KINDS_CHECKING), "checking-invented.csv");
        f.offer("2026-11-03T14:00:00Z", KINDS_CARD, "citi-invented.csv", CARD);
        f.clock.set(Instant.parse("2026-11-05T14:00:00Z"));
        f.rules.add(new RuleSpec(List.of(
                new Condition.TextMatch(Field.DESCRIPTION, Condition.TextOp.STARTS_WITH, "FERNWAY BROKERAGE"),
                new Condition.TextMatch(Field.DESCRIPTION, Condition.TextOp.CONTAINS, "DES:TRANSFER")),
                f.category("Account Transfers"), null, null));
        f.decisions.setCategory(f.described("INVENTED HARDWARE RETURN"), f.category("Home Care"));
        f.decisions.setExcluded(f.described("INVENTED DINER"), f.category("Reimbursed"));
        f.clock.set(Instant.parse("2026-11-30T14:00:00Z"));
        return f;
    }

    /** {@link #behind} after a reparse. */
    static ScreensFixture reparsed(Path home) {
        ScreensFixture f = behind(home);
        f.reparse.reparse();
        f.clock.set(Instant.parse("2026-12-01T14:00:00Z"));
        return f;
    }

    private void decide() {
        Instant[] at = {Instant.parse("2026-11-26T15:00:00Z")};
        Runnable next = () -> {
            clock.set(at[0]);
            at[0] = at[0].plusSeconds(60);
        };
        String twice = august(6, "GAGEHIMELERU");
        next.run();
        decisions.setCategory(twice, category("Groceries"));
        next.run();
        decisions.setMerchant(twice, "Gagehimeleru Market");
        next.run();
        decisions.setNote(twice, "The weekly shop");
        next.run();
        decisions.setHiddenCount(twice, 1);
        next.run();
        decisions.setCategory(august(14, "KUTEB"), category("Housing"));
        next.run();
        decisions.setMerchant(august(16, "ZODUTE"), "Zodute Books");
        next.run();
        decisions.set(august(23, "GU UNOLIFIF"), List.of(new Setting.Category(category("Groceries")),
                new Setting.Excluded(category("Reimbursed")), new Setting.Note("Dana paid half back")));
        next.run();
        decisions.setHiddenCount(august(5, "ROFUDACAF"), 1);
    }

    private void budget() {
        budgets.setBudget(category("Groceries"), YearMonth.parse("2023-01"), 25000, Keeps.ALWAYS);
        budgets.setBudget(category("Groceries"), YearMonth.parse("2023-05"), 30000, Keeps.ALWAYS);
        budgets.setBudget(category("Dining Out"), YearMonth.parse("2023-01"), 15000, Keeps.MONTH);
        budgets.endBudget(category("Dining Out"), YearMonth.parse("2023-06"));
        budgets.setBudget(category("Subscriptions"), YearMonth.parse("2023-02"), 1500, Keeps.ALWAYS);
        budgets.setBudget(category("Housing"), YearMonth.parse("2024-08"), 70000, Keeps.MONTH);
        long club = category("Film Club");
        categories.setArchived(club, false);
        budgets.setBudget(club, YearMonth.parse("2023-03"), 2000, Keeps.MONTH);
        categories.setArchived(club, true);
        budgets.setBudget(category("Subscriptions"), PLAN, 1500, Keeps.YEAR);
        budgets.setTotal(PLAN, TOTAL);
    }

    /** The key of the Citi card's transaction of that day of August 2024 whose description starts so. */
    String august(int day, String description) {
        return text("SELECT key AS v FROM txn_current WHERE account_id = '" + CARD + "' AND date = '" + MONTH
                + "-%02d' AND description LIKE '%s%%'".formatted(day, description));
    }

    /**
     * The key of checking's debit of 13 August 2024, which pays the Citi card: the other side of the card's
     * {@code august(13, "AUTOPAY")}.
     */
    String augustPayment() {
        return text("SELECT key AS v FROM txn_current WHERE account_id = 'bofa-checking' AND date = '" + MONTH
                + "-13' AND amount_cents = -32845");
    }

    /** The key of the one current transaction whose description starts so. */
    String described(String description) {
        return text("SELECT key AS v FROM txn_current WHERE description LIKE '" + description + "%'");
    }

    /** The key of the one current transaction of that date and amount. */
    String dated(String date, long cents) {
        return text("SELECT key AS v FROM txn_current WHERE date = '" + date + "' AND amount_cents = " + cents);
    }

    long category(String name) {
        return categories.all().stream().filter(c -> c.name().equals(name)).findFirst().orElseThrow().id();
    }

    private void sample(String at, String path) {
        offer(at, Samples.bytes(path), path.replace('/', '-'));
    }

    /** One file sent at {@code at}, as a client sends it: its format decides its account. */
    void offer(String at, byte[] bytes, String name) {
        clock.set(Instant.parse(at));
        Sent.one(ingest, name, bytes);
    }

    /** The same for a Citi file, whose format two accounts read: sent, then assigned. */
    void offer(String at, byte[] bytes, String name, String account) {
        clock.set(Instant.parse(at));
        Sent.into(ingest, name, bytes, account);
    }

    /** Where the archive keeps the bytes of a file. */
    Path archived(long fileId) {
        return home.resolve(text("SELECT archive_path AS v FROM import_file WHERE id = " + fileId));
    }

    long count(String sql) {
        return db.read(s -> s.one(sql, r -> r.lng("n")).orElseThrow());
    }

    /** What the tables hold of the money in that has no category, in one month. */
    long moneyIn(YearMonth month) {
        return count("SELECT COALESCE(SUM(t.amount_cents * tt.copies), 0) AS n FROM txn_current t "
                + "JOIN txn_total tt ON tt.txn_key = t.key JOIN txn_class k ON k.txn_key = t.key "
                + "WHERE k.source = 'money_in' AND t.date LIKE '" + month + "-%'");
    }

    String text(String sql) {
        return db.read(s -> s.one(sql, r -> r.str("v")).orElseThrow());
    }

    @Override
    public void close() {
        for (Core core : cores) {
            core.assist.close();
            core.settled();
        }
        db.close();
    }

    static final class SetClock extends Clock {
        private Instant now;

        SetClock(Instant now) {
            this.now = now;
        }

        void set(Instant instant) {
            now = instant;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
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
