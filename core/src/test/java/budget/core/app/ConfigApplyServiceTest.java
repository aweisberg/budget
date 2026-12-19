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

import static budget.core.app.Pipeline.CITI;
import static budget.core.app.Pipeline.citi;
import static budget.core.app.Pipeline.description;
import static budget.core.app.Pipeline.rule;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.LogCapture;
import budget.core.Modes;
import budget.core.app.ConfigApplyService.Applied;
import budget.core.app.ConfigApplyService.Outcome;
import budget.core.app.ConfigDocument.BudgetEntry;
import budget.core.app.ConfigDocument.CategoryEntry;
import budget.core.app.ConfigDocument.DecisionEntry;
import budget.core.app.ConfigDocument.RuleEntry;
import budget.core.app.ConfigPlan.BudgetChange;
import budget.core.app.ConfigPlan.CategoryChange;
import budget.core.app.ConfigPlan.Counts;
import budget.core.app.ConfigPlan.DecisionChange;
import budget.core.app.ConfigPlan.Effect;
import budget.core.app.ConfigPlan.Effects;
import budget.core.app.ConfigPlan.RuleChange;
import budget.core.app.ConfigPlan.TotalChange;
import budget.core.app.ConfigYaml.Problem;
import budget.core.budget.BudgetRow;
import budget.core.budget.Keeps;
import budget.core.budget.PlanTotal;
import budget.core.classify.Category;
import budget.core.classify.CategoryKind;
import budget.core.classify.CategorySpec;
import budget.core.classify.Condition.TextMatch;
import budget.core.classify.DefaultCategories;
import budget.core.classify.Rule;
import budget.core.classify.RuleSpec;
import budget.core.ingest.formats.citi.CitiCardCsv;
import budget.core.model.ChangeKind;
import budget.core.model.DomainException;
import budget.core.store.AppliedFiles;
import budget.core.store.ChangeEntry;
import budget.core.store.ChangeLog;
import budget.core.store.Json;
import budget.core.store.Logged;
import budget.core.store.OverrideVersion;
import budget.core.store.Stored;
import budget.core.store.Stores;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Export, plan and apply on an invented ledger: a kettle and a bakery under one rule, a market, a bus fare
 * charged twice, a bookshop decided by hand, and a tea house that is still pending. It is 7 December 2026.
 */
class ConfigApplyServiceTest {
    private static final YearMonth JAN = YearMonth.of(2026, 1);
    private static final YearMonth JUN = YearMonth.of(2026, 6);
    private static final YearMonth OCT = YearMonth.of(2026, 10);
    private static final YearMonth DEC = YearMonth.of(2026, 12);
    private static final LocalDateTime NOON = LocalDateTime.of(2026, 12, 7, 12, 0);
    private static final int DEFAULTS = DefaultCategories.list().size();
    private static final String WILLOW_RULE = """
              - conditions:
                  - {field: "description", op: "contains", value: "WILLOW"}
                category: "Dining Out"
                merchant: "Willow"
                enabled: true
            """;
    private static final String MARKET_RULE = """
              - conditions:
                  - {field: "description", op: "contains", value: "MARKET"}
                category: "Groceries"
                enabled: true
            """;
    private static final String BUS_RULE = """
              - conditions:
                  - {field: "description", op: "contains", value: "BUS"}
                category: "Miscellaneous"
                enabled: true
            """;

    @TempDir
    Path home;

    Pipeline p;
    String kettle;
    String market;
    String bus;
    String books;
    String tea;

    private final LogCapture logs = LogCapture.of(ConfigApplyService.class);

    /** The invented ledger, made once for the class; each test has a copy. */
    private static final Pipeline.Built LEDGER = new Pipeline.Built("config-apply", p -> {
        p.citiCard();
        p.categories.seedDefaults();
        p.upload("2026-11-25T20:00:00Z", citi(
                "Pending,11/22/2026,TEA HOUSE,5.00,",
                "Cleared,11/20/2026,WILLOW KETTLE,12.50,",
                "Cleared,11/18/2026,WILLOW BAKERY,9.00,",
                "Cleared,11/15/2026,CORNER MARKET,45.10,",
                "Cleared,11/12/2026,NIGHT BUS,3.00,",
                "Cleared,11/12/2026,NIGHT BUS,3.00,",
                "Cleared,11/10/2026,HARBOR BOOKS,20.00,"), "invented.csv");
        p.rules.add(rule(p.category("Miscellaneous"), null, description("BUS")));
        p.rules.add(rule(p.category("Groceries"), null, description("MARKET")));
        p.rules.add(rule(p.category("Dining Out"), "Willow", description("WILLOW")));
        p.budgets.setBudget(p.category("Groceries"), JAN, 40000, Keeps.ALWAYS);
        p.budgets.setBudget(p.category("Dining Out"), JUN, 15000, Keeps.MONTH);
        p.budgets.setBudget(p.category("Dining Out"), OCT, 17500, Keeps.MONTH);
        p.decisions.set(p.key(CITI, "HARBOR BOOKS"), List.of(
                new DecisionService.Setting.Category(p.category("Gifts and Donations")),
                new DecisionService.Setting.Note("for Sam")));
        p.clock.set(Instant.parse("2026-12-07T12:00:00Z"));
    });

    @BeforeEach
    void open() {
        p = LEDGER.copyTo(home);
        kettle = p.key(CITI, "WILLOW KETTLE");
        market = p.key(CITI, "CORNER MARKET");
        bus = p.key(CITI, "NIGHT BUS");
        books = p.key(CITI, "HARBOR BOOKS");
        tea = p.key(CITI, "TEA HOUSE");
    }

    @AfterEach
    void close() {
        logs.close();
        p.close();
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static String edit(String text, String from, String to) {
        assertTrue(text.contains(from), () -> "the file has no " + from);
        return text.replace(from, to);
    }

    private ConfigDocument exported() {
        return ((ConfigYaml.Read.Valid) ConfigYaml.read(p.export.export())).document();
    }

    /** The export with each list as {@code edit} leaves it. */
    private static byte[] file(ConfigDocument d, UnaryOperator<List<CategoryEntry>> categories,
            UnaryOperator<List<RuleEntry>> rules, UnaryOperator<List<BudgetEntry>> budgets,
            UnaryOperator<List<DecisionEntry>> decisions) {
        return bytes(ConfigYaml.write(new ConfigDocument(categories.apply(new ArrayList<>(d.categories())),
                rules.apply(new ArrayList<>(d.rules())), d.plan(), budgets.apply(new ArrayList<>(d.budgets())),
                decisions.apply(new ArrayList<>(d.decisions()))), NOON));
    }

    private static <T> UnaryOperator<List<T>> same() {
        return list -> list;
    }

    private ConfigPlan plan(byte[] file) {
        return assertInstanceOf(Outcome.Planned.class, p.config.plan(file, Page.WHOLE)).plan();
    }

    private List<Problem> problems(byte[] file) {
        return assertInstanceOf(Outcome.Refused.class, p.config.plan(file, Page.WHOLE)).problems();
    }

    private static List<Counts> counts(ConfigPlan plan) {
        return List.of(Counts.of(plan.categories()), Counts.of(plan.rules()), Counts.of(plan.budgets()),
                Counts.of(plan.decisions()));
    }

    @Test
    void whatARewriteOfTheRulesWouldDoIsWhatPlanningAFileWithThoseRulesSays() {
        List<Rule> saved = p.rules.all();
        Rule willow = saved.get(0);
        Rule marketRule = saved.get(1);
        Rule busRule = saved.get(2);
        RuleSpec wider = rule(p.category("Dining Out"), "Willow", description("WILL"));
        RuleSpec named = rule(null, "Owl Line", description("NIGHT"));
        List<RuleRewrite> rewrites = List.of(
                new RuleRewrite(List.of(new RuleRewrite.Add(willow.id(), wider)), Set.of(willow.id())),
                new RuleRewrite(List.of(), Set.of(marketRule.id())),
                new RuleRewrite(List.of(new RuleRewrite.Add(busRule.id(), named)), Set.of(willow.id())));
        ConfigDocument d = exported();
        RuleEntry widerEntry = new RuleEntry(wider.conditions(), "Dining Out", "Willow", null, true);
        RuleEntry namedEntry = new RuleEntry(named.conditions(), null, "Owl Line", null, true);
        List<List<RuleEntry>> asFiles = List.of(
                List.of(widerEntry, d.rules().get(1), d.rules().get(2)),
                List.of(d.rules().get(0), d.rules().get(2)),
                List.of(d.rules().get(1), namedEntry, d.rules().get(2)));

        List<ConfigPlan.Effects> would = p.config.effects(rewrites, Page.WHOLE);

        for (int i = 0; i < rewrites.size(); i++) {
            List<RuleEntry> rules = asFiles.get(i);
            assertEquals(plan(file(d, same(), r -> rules, same(), same())).effects(), would.get(i), "rewrite " + i);
        }
        assertEquals(List.of(List.of(0, 0, 0), List.of(1, 1, 0), List.of(3, 2, 3)), would.stream()
                .map(e -> List.of(e.changed(), e.categoryChanges(), e.merchantChanges())).toList());
        assertEquals(0, p.config.effects(rewrites, Page.NONE).get(2).listed().size());
        assertEquals(saved, p.rules.all(), "nothing is written");
    }

    private Category category(String name) {
        return p.categories.all().stream().filter(c -> c.name().equals(name)).findFirst().orElseThrow();
    }

    private Rule ruleOn(String text) {
        return p.rules.all().stream().filter(r -> r.spec().conditions().equals(List.of(description(text))))
                .findFirst().orElseThrow();
    }

    private List<String> ruleOrder() {
        return p.rules.all().stream().map(r -> ((TextMatch) r.spec().conditions().getFirst()).value()).toList();
    }

    private List<BudgetRow> budgets(String category) {
        return p.budgets.budgets(p.category(category));
    }

    private OverrideVersion decision(String key) {
        return p.db.read(sql -> p.stores.overrides().current(sql, key)).map(Stored::value).orElse(null);
    }

    /** The files kept in {@code applied/}. */
    private List<Path> kept() throws IOException {
        try (Stream<Path> files = Files.list(home.resolve("applied"))) {
            return files.sorted().toList();
        }
    }

    private List<ChangeEntry> log() {
        return p.db.read(p.changes::all);
    }

    @Test
    void theExportHoldsEverythingAuthoredWithCategoriesByName() {
        String text = p.export.export();
        assertTrue(text.startsWith("# Budget: everything you have authored. Generated 2026-12-07 12:00.\n"), text);
        String body = text.substring(text.indexOf("version: 1"));
        assertEquals(DEFAULTS, p.categories.all().size());
        assertEquals(DEFAULTS, body.lines().filter(l -> l.startsWith("  - {name: ")).count());
        assertTrue(body.contains("  - {name: \"Groceries\", group: \"Living\", kind: \"expense\", order: 4, archived: "
                + "false}\n"), body);
        assertEquals("\nrules:\n" + WILLOW_RULE + MARKET_RULE + BUS_RULE + """

                plan: []

                budgets:
                  - {category: "Dining Out", start: "2026-06", amount: "150.00", keeps: "month"}
                  - {category: "Dining Out", start: "2026-10", amount: "175.00", keeps: "month"}
                  - {category: "Groceries", start: "2026-01", amount: "400.00", keeps: "always"}

                decisions:
                  - key: "%s"
                    category: "Gifts and Donations"
                    note: "for Sam"
                """.formatted(books), body.substring(body.indexOf("\nrules:")));
    }

    @Test
    void whatDecidesNothingIsNotExported() {
        p.decisions.setNote(kettle, "a note");
        p.decisions.setNote(kettle, null);
        p.categories.update(p.category("Dining Out"), new CategorySpec("Dining Out", "Food", CategoryKind.TRANSFER, 1));
        ConfigDocument d = exported();
        assertEquals(List.of(books), d.decisions().stream().map(DecisionEntry::txnKey).toList());
        assertEquals(List.of("Groceries"), d.budgets().stream().map(BudgetEntry::category).toList());
        assertTrue(plan(bytes(p.export.export())).isEmpty());
    }

    @Test
    void nothingAuthoredIsAValidExportThatAppliesToItself(@TempDir Path other) {
        try (Pipeline bare = new Pipeline(other)) {
            String text = bare.export.export();
            assertTrue(text.endsWith(
                    "version: 1\n\ncategories: []\n\nrules: []\n\nplan: []\n\nbudgets: []\n\ndecisions: []\n"), text);
            Outcome outcome = bare.config.plan(bytes(text), Page.WHOLE);
            assertTrue(assertInstanceOf(Outcome.Planned.class, outcome).plan().isEmpty());
        }
    }

    @Test
    void theExportOfADatabasePlansNothingAndAppliesNothing() {
        byte[] file = bytes(p.export.export());
        Map<String, List<String>> rows = p.everyRow();

        ConfigPlan plan = plan(file);
        assertTrue(plan.isEmpty());
        assertFalse(plan.removes());
        assertEquals(List.of(), plan.skipped());
        assertEquals(new Effects(0, 0, 0, List.of()), plan.effects());

        Applied applied = p.config.apply(file);
        assertNull(applied.changeId());
        assertTrue(applied.plan().isEmpty());
        assertEquals(rows, p.everyRow());
        assertEquals(List.of(), p.backups());
        assertFalse(Files.exists(home.resolve("applied")), "a file that changes nothing is not kept");
        assertEquals(List.of(), logs.lines());
    }

    @Test
    void aHandEditedFilePlansExactlyWhatWasEditedAndApplyingMakesThoseChanges() throws IOException {
        String text = p.export.export();
        text = edit(text, "\"Dining Out\"", "\"Restaurants\"");
        text = edit(text, MARKET_RULE + BUS_RULE, BUS_RULE + MARKET_RULE);
        text = edit(text, "amount: \"400.00\"", "amount: \"425.00\"");
        text += "  - key: \"" + bus + "\"\n    category: \"Travel\"\n    note: \"the late one\"\n";
        byte[] file = bytes(text);
        Category dining = category("Dining Out");
        Rule marketRule = ruleOn("MARKET");
        Map<String, List<String>> rows = p.everyRow();

        ConfigPlan plan = plan(file);
        DecisionEntry late = new DecisionEntry(bus, "Travel", null, null, "the late one", 0, null);
        assertEquals(List.of(new CategoryChange.Alter(dining,
                new CategoryEntry(new CategorySpec("Restaurants", "Lifestyle", CategoryKind.EXPENSE, 0), false))),
                plan.categories());
        assertEquals(List.of(new RuleChange.Move(marketRule, 3)), plan.rules());
        assertEquals(List.of(new BudgetChange.Alter(new BudgetRow(p.category("Groceries"), JAN, 40000L, Keeps.ALWAYS),
                new BudgetEntry("Groceries", JAN, 42500L, Keeps.ALWAYS))), plan.budgets());
        assertEquals(List.of(new DecisionChange.Add(late)), plan.decisions());
        assertEquals(List.of(), plan.skipped());
        assertEquals(new Effects(1, 1, 0, List.of(new Effect(bus, LocalDate.of(2026, 11, 12), -300, "NIGHT BUS",
                "Miscellaneous", "Travel", "Night Bus", "Night Bus", null, null, false, false))), plan.effects());
        assertFalse(plan.isEmpty());
        assertFalse(plan.removes());
        assertEquals(rows, p.everyRow(), "a plan writes nothing");
        assertEquals(List.of(), p.backups());

        long before = p.lastChange();
        Applied applied = p.config.apply(file);

        assertEquals(plan.categories(), applied.plan().categories());
        assertEquals(plan.rules(), applied.plan().rules());
        assertEquals(before + 1, applied.changeId());
        assertEquals(new CategorySpec("Restaurants", "Lifestyle", CategoryKind.EXPENSE, 0),
                p.categories.required(dining.id()).spec());
        assertEquals(List.of("WILLOW", "BUS", "MARKET"), ruleOrder());
        assertEquals(marketRule.createdAt(), ruleOn("MARKET").createdAt());
        assertEquals(marketRule.id(), ruleOn("MARKET").id());
        assertEquals(List.of(new BudgetRow(p.category("Groceries"), JAN, 42500L, Keeps.ALWAYS)), budgets("Groceries"));
        assertEquals("Travel | Night Bus | manual | " + ruleOn("BUS").id(), p.classified(CITI).get("NIGHT BUS"));
        assertEquals("Restaurants | Willow | rule | " + ruleOn("WILLOW").id(), p.classified(CITI).get("WILLOW KETTLE"));
        assertEquals(List.of("budget-20261207-1200-apply.sqlite3"), p.backups());

        // One row for the file, then each change as it is logged from a screen, as a part of it.
        ChangeEntry row = p.db.read(sql -> p.changes.byId(sql, applied.changeId())).orElseThrow();
        assertEquals(ChangeKind.APPLY, row.kind());
        assertEquals("{\"sha256\":\"" + applied.sha256() + "\",\"file\":\"applied/"
                + applied.sha256() + ".yaml\",\"categories\":{\"add\":0,\"change\":1,\"remove\":0},"
                + "\"rules\":{\"add\":0,\"change\":1,\"remove\":0},\"budgets\":{\"add\":0,\"change\":1,\"remove\":0},"
                + "\"decisions\":{\"add\":1,\"change\":0,\"remove\":0},\"skipped\":0,\"transactions_changed\":1}",
                row.detailJson());
        assertEquals(64, applied.sha256().length());
        List<ChangeEntry> parts = p.db.read(sql -> p.changes.parts(sql, applied.changeId()));
        assertEquals(List.of(ChangeKind.CATEGORY, ChangeKind.RULE, ChangeKind.BUDGET, ChangeKind.DECISION),
                parts.stream().map(ChangeEntry::kind).toList());
        assertEquals(log().subList(log().size() - 4, log().size()), parts);
        assertTrue(parts.get(0).detailJson().contains("\"name\":\"Dining Out\"")
                && parts.get(0).detailJson().contains("\"name\":\"Restaurants\""), parts.get(0).detailJson());
        assertTrue(parts.get(1).detailJson().contains("\"position\":2") && parts.get(1).detailJson()
                .contains("\"position\":3"), parts.get(1).detailJson());
        assertEquals("{\"txn_key\":\"" + bus + "\",\"fields\":[\"category\",\"note\"],\"parent\":" + applied.changeId()
                + "}", parts.get(3).detailJson());
        assertEquals(parts.get(3).id(), decision(bus).changeId());
        assertEquals(List.of("change " + applied.changeId() + ": file " + applied.sha256().substring(0, 16)
                + " applied: categories +0 ~1 -0, rules +0 ~1 -0, budgets +0 ~1 -0, decisions +1 ~0 -0; "
                + "0 decisions passed over; 1 transactions changed"), logs.lines());
        // The file is kept as it was sent, for the history to say exactly what was applied.
        Path kept = home.resolve("applied").resolve(applied.sha256() + ".yaml");
        assertEquals(List.of(kept), kept());
        assertArrayEquals(file, Files.readAllBytes(kept));
        assertEquals("r--------", Modes.of(kept));
        assertEquals("rwx------", Modes.of(home.resolve("applied")));

        assertTrue(plan(file).isEmpty(), "applied, the same file plans nothing");
        assertNull(p.config.apply(file).changeId());
        assertEquals(List.of("budget-20261207-1200-apply.sqlite3"), p.backups());
    }

    @Test
    void whatTheFileLeavesOutIsArchivedEndedOrRemovedAndNoCategoryIsDeleted() {
        p.budgets.setBudget(p.category("Shopping"), YearMonth.of(2027, 3), 5000, Keeps.MONTH);
        p.budgets.setBudget(p.category("Car"), JAN, 9000, Keeps.MONTH);
        p.budgets.endBudget(p.category("Car"), JUN);
        ConfigDocument d = exported();
        Category miscellaneous = category("Miscellaneous");
        Category clothing = category("Clothing");
        Category gifts = category("Gifts and Donations");
        Category car = category("Car");
        Rule busRule = ruleOn("BUS");
        List<String> gone = List.of("Miscellaneous", "Clothing", "Gifts and Donations", "Car");
        byte[] file = file(d,
                categories -> categories.stream().filter(c -> !gone.contains(c.name())).toList(),
                rules -> rules.stream().filter(r -> !"Miscellaneous".equals(r.category())).toList(),
                budgets -> budgets.stream().filter(b -> b.category().equals("Dining Out") && b.startMonth().equals(JUN))
                        .toList(),
                decisions -> List.of());

        ConfigPlan plan = plan(file);
        // Whether or not anything refers to them: nothing does to Clothing, and to Miscellaneous only the rule
        // that goes.
        assertEquals(List.of(new CategoryChange.Archive(clothing), new CategoryChange.Archive(gifts),
                new CategoryChange.Archive(miscellaneous), new CategoryChange.Archive(car)), plan.categories());
        assertEquals(new Counts(0, 0, 4), Counts.of(plan.categories()));
        assertEquals(List.of(new RuleChange.Remove(busRule)), plan.rules());
        assertEquals(List.of(
                new BudgetChange.End("Groceries", DEC),
                new BudgetChange.Remove("Dining Out",
                        new BudgetRow(p.category("Dining Out"), OCT, 17500L, Keeps.MONTH)),
                new BudgetChange.Remove("Shopping",
                        new BudgetRow(p.category("Shopping"), YearMonth.of(2027, 3), 5000L, Keeps.MONTH))),
                plan.budgets());
        assertEquals(List.of(), plan.decisions());
        assertEquals(1, plan.effects().changed());
        assertEquals("Miscellaneous", plan.effects().listed().getFirst().categoryNow());
        assertNull(plan.effects().listed().getFirst().categoryAfter());
        assertTrue(plan.removes());

        Applied applied = p.config.apply(file);
        assertEquals(DEFAULTS, p.categories.all().size());
        assertEquals(gone.stream().sorted().toList(), p.categories.all().stream().filter(Category::archived)
                .map(Category::name).sorted().toList());
        assertEquals(List.of(miscellaneous.spec(), clothing.spec()), List.of(category("Miscellaneous").spec(),
                category("Clothing").spec()));
        assertEquals(List.of("WILLOW", "MARKET"), ruleOrder());
        assertEquals(List.of(new BudgetRow(p.category("Groceries"), JAN, 40000L, Keeps.ALWAYS),
                BudgetRow.end(p.category("Groceries"), DEC)), budgets("Groceries"));
        assertEquals(List.of(new BudgetRow(p.category("Dining Out"), JUN, 15000L, Keeps.MONTH)), budgets("Dining Out"));
        assertEquals(List.of(), budgets("Shopping"));
        assertEquals(2, budgets("Car").size());
        assertEquals("none | Night Bus | none | -", p.classified(CITI).get("NIGHT BUS"));
        assertEquals(gifts.id(), decision(books).categoryId(), "a decision the file does not list is left alone");
        List<ChangeEntry> parts = p.db.read(sql -> p.changes.parts(sql, applied.changeId()));
        assertEquals(List.of(ChangeKind.CATEGORY, ChangeKind.CATEGORY, ChangeKind.CATEGORY, ChangeKind.CATEGORY,
                ChangeKind.RULE, ChangeKind.BUDGET, ChangeKind.BUDGET, ChangeKind.BUDGET),
                parts.stream().map(ChangeEntry::kind).toList());
        assertTrue(parts.getFirst().detailJson().contains("\"name\":\"Clothing\",\"grp\":\"Lifestyle\",\"kind\":"
                + "\"expense\",\"archived\":1"), parts.getFirst().detailJson());
        // Archived and left out again: nothing to do. Nor does the next export, which lists them, change anything.
        assertTrue(plan(file).isEmpty());
        assertTrue(plan(bytes(p.export.export())).isEmpty());
    }

    /** What the core does with the categories each time it starts. */
    private int seededAtStart() {
        return p.categories.seedDefaults();
    }

    @Test
    void aFileWithoutTheExcludedCategoryArchivesItAndAStartOfTheCoreAddsNone() {
        ConfigDocument d = exported();
        byte[] file = file(d, categories -> categories.stream()
                .filter(c -> c.spec().kind() != CategoryKind.EXCLUDED).toList(), same(), same(), same());
        assertEquals(List.of(new CategoryChange.Archive(category("Reimbursed"))), plan(file).categories());

        p.config.apply(file);

        assertTrue(category("Reimbursed").archived());
        assertEquals(0, seededAtStart());
        assertEquals(DEFAULTS, p.categories.all().size());
        assertTrue(plan(file).isEmpty());
    }

    @Test
    void aFileWithoutAnyCategoryArchivesEveryOneAndAStartOfTheCoreAddsNone() {
        byte[] file = bytes("version: 1\ncategories: []\nrules: []\nplan: []\nbudgets: []\n");
        ConfigPlan plan = plan(file);
        assertEquals(List.of(new Counts(0, 0, DEFAULTS), new Counts(0, 0, 3), new Counts(0, 0, 2),
                new Counts(0, 0, 0)), counts(plan));
        long changes = p.count("change_log");

        Applied applied = p.config.apply(file);

        assertEquals(DEFAULTS, p.categories.all().size());
        assertTrue(p.categories.all().stream().allMatch(Category::archived));
        assertEquals(List.of(), p.rules.all());
        assertEquals(p.category("Gifts and Donations"), decision(books).categoryId());
        assertEquals("Gifts and Donations | Harbor Books | manual | -", p.classified(CITI).get("HARBOR BOOKS"));
        assertEquals(changes + 1 + DEFAULTS + 3 + 2, p.count("change_log"));
        assertEquals(DEFAULTS + 3 + 2, p.db.read(sql -> p.changes.parts(sql, applied.changeId())).size());
        assertEquals(0, seededAtStart());
        assertEquals(DEFAULTS, p.categories.all().size());
        assertEquals(changes + 1 + DEFAULTS + 3 + 2, p.count("change_log"));
        assertTrue(plan(file).isEmpty());
    }

    @Test
    void namesThatChangePlacesAreTheSameCategoriesWithTheOthersPlaceAndNoNameIsEverTaken() {
        // Dining Out and Entertainment swap names in the list, and Housing, Property Taxes and Insurance each take
        // the next one's. A category is the saved one of its name, so each keeps its name and gets another's place.
        String text = p.export.export();
        text = edit(text, "{name: \"Dining Out\", group: \"Lifestyle\", kind: \"expense\", order: 0",
                "{name: \"Entertainment\", group: \"Lifestyle\", kind: \"expense\", order: 0");
        text = edit(text, "{name: \"Entertainment\", group: \"Lifestyle\", kind: \"expense\", order: 1",
                "{name: \"Dining Out\", group: \"Lifestyle\", kind: \"expense\", order: 1");
        text = edit(text, "name: \"Housing\", group: \"Living\", kind: \"expense\", order: 0",
                "name: \"Property Taxes\", group: \"Living\", kind: \"expense\", order: 0");
        text = edit(text, "name: \"Property Taxes\", group: \"Living\", kind: \"expense\", order: 1",
                "name: \"Insurance\", group: \"Living\", kind: \"expense\", order: 1");
        text = edit(text, "name: \"Insurance\", group: \"Living\", kind: \"expense\", order: 2",
                "name: \"Housing\", group: \"Living\", kind: \"expense\", order: 2");
        byte[] file = bytes(text);
        long dining = p.category("Dining Out");

        ConfigPlan plan = plan(file);
        assertEquals(List.of(new Counts(0, 5, 0), new Counts(0, 0, 0), new Counts(0, 0, 0), new Counts(0, 0, 0)),
                counts(plan));
        assertEquals(0, plan.effects().changed());

        p.config.apply(file);

        assertEquals(dining, p.category("Dining Out"));
        assertEquals(List.of(1, 0, 2, 0, 1), Stream.of("Dining Out", "Entertainment", "Housing", "Property Taxes",
                "Insurance").map(name -> category(name).sortOrder()).toList());
        assertEquals(text.substring(text.indexOf("\nrules:")), p.export.export().substring(text.indexOf("\nrules:")),
                "by name, the rules, budgets and decisions are as they were");
        assertTrue(plan(file).isEmpty());
    }

    @Test
    void aCategoryTheFileLeavesOutAndStillNamesIsRefused() {
        ConfigDocument d = exported();
        byte[] file = file(d,
                categories -> categories.stream().filter(c -> !c.name().equals("Miscellaneous")).toList(),
                same(), same(), same());
        assertEquals(List.of(new Problem("rules[2].category", "The file has no category “Miscellaneous”. Every "
                + "category that is referred to is listed under categories.")), problems(file));
        ConfigRefused refused = assertThrows(ConfigRefused.class, () -> p.config.apply(file));
        assertEquals("The file cannot be applied. rules[2].category: The file has no category “Miscellaneous”. "
                + "Every category that is referred to is listed under categories.", refused.getMessage());
    }

    @Test
    void aNewNameIsARenameOnlyWhenExactlyOneSavedCategoryIsAlike() {
        ConfigDocument d = exported();
        CategoryEntry bills = new CategoryEntry(new CategorySpec("Bills", "Living", CategoryKind.EXPENSE, 3), false);
        ConfigPlan renamed = plan(file(d, categories -> categories.stream()
                .map(c -> c.name().equals("Utilities") ? bills : c).toList(), same(), same(), same()));
        assertEquals(List.of(new CategoryChange.Alter(category("Utilities"), bills)), renamed.categories());

        // Another order: a new category, and Utilities is left out.
        CategoryEntry moved = new CategoryEntry(new CategorySpec("Bills", "Living", CategoryKind.EXPENSE, 12), false);
        ConfigPlan replaced = plan(file(d, categories -> categories.stream()
                .map(c -> c.name().equals("Utilities") ? moved : c).toList(), same(), same(), same()));
        assertEquals(List.of(new CategoryChange.Add(moved), new CategoryChange.Archive(category("Utilities"))),
                replaced.categories());

        // Two new names for one that is gone: neither is it.
        CategoryEntry twin = new CategoryEntry(new CategorySpec("Power", "Living", CategoryKind.EXPENSE, 3), false);
        ConfigPlan two = plan(file(d, categories -> Stream.concat(categories.stream()
                .map(c -> c.name().equals("Utilities") ? bills : c), Stream.of(twin)).toList(), same(), same(), same()));
        assertEquals(List.of(new CategoryChange.Add(bills), new CategoryChange.Add(twin),
                new CategoryChange.Archive(category("Utilities"))), two.categories());

        // Only capitals differ: the same category.
        CategoryEntry capitals =
                new CategoryEntry(new CategorySpec("UTILITIES", "Living", CategoryKind.EXPENSE, 3), true);
        ConfigPlan sameName = plan(file(d, categories -> categories.stream()
                .map(c -> c.name().equals("Utilities") ? capitals : c).toList(), same(), same(), same()));
        assertEquals(List.of(new CategoryChange.Alter(category("Utilities"), capitals)), sameName.categories());
    }

    @Test
    void rulesAreAddedChangedAndRemovedKeepingTheOnesThatStay() {
        ConfigDocument d = exported();
        RuleEntry tea = new RuleEntry(List.of(description("TEA")), "Dining Out", null, null, false);
        RuleEntry willow = new RuleEntry(List.of(description("WILLOW")), "Groceries", "Willow", "now groceries", true);
        Rule was = ruleOn("WILLOW");
        Rule marketRule = ruleOn("MARKET");
        byte[] file = file(d, same(), rules -> List.of(tea, willow, rules.get(2)), same(), same());

        ConfigPlan plan = plan(file);
        assertEquals(List.of(new RuleChange.Add(1, tea), new RuleChange.Alter(was, 2, willow),
                new RuleChange.Remove(marketRule)), plan.rules());
        // The kettle and the bakery change category, and the market loses its rule.
        assertEquals(new Effects(3, 3, 0, List.of(
                new Effect(kettle, LocalDate.of(2026, 11, 20), -1250, "WILLOW KETTLE", "Dining Out", "Groceries",
                        "Willow", "Willow", null, null, false, false),
                new Effect(p.key(CITI, "WILLOW BAKERY"), LocalDate.of(2026, 11, 18), -900, "WILLOW BAKERY",
                        "Dining Out", "Groceries", "Willow", "Willow", null, null, false, false),
                new Effect(market, LocalDate.of(2026, 11, 15), -4510, "CORNER MARKET", "Groceries", null,
                        "Corner Market", "Corner Market", null, null, false, false))), plan.effects());

        Applied applied = p.config.apply(file);
        assertEquals(List.of("TEA", "WILLOW", "BUS"), ruleOrder());
        Rule now = ruleOn("WILLOW");
        assertEquals(List.of(was.id(), was.createdAt(), 2, "now groceries"),
                List.of(now.id(), now.createdAt(), now.position(), now.spec().note()));
        assertFalse(ruleOn("TEA").enabled());
        assertEquals(Instant.parse("2026-12-07T12:00:00Z"), ruleOn("TEA").createdAt());
        assertEquals("none | Tea House | none | -", p.classified(CITI).get("TEA HOUSE"));
        assertEquals("Groceries | Willow | rule | " + was.id(), p.classified(CITI).get("WILLOW KETTLE"));
        // Deleted; changed; added at the top and disabled. Nothing had to move.
        assertEquals(List.of(ChangeKind.RULE, ChangeKind.RULE, ChangeKind.RULE, ChangeKind.RULE),
                p.db.read(sql -> p.changes.parts(sql, applied.changeId())).stream().map(ChangeEntry::kind).toList());
        assertTrue(plan(file).isEmpty());
    }

    @Test
    void decisionsAreAddedToAndOnlyTheListedTransactionsAreTouched() {
        p.decisions.setNote(kettle, "kept as it is");
        ConfigDocument d = exported();
        String unknown = "tzzzzzzzzzzzzzzzzzzzzzzzz";
        DecisionEntry named = new DecisionEntry(market, "Groceries", null, "Corner Market Co", null, 0, null);
        DecisionEntry hide = new DecisionEntry(bus, null, null, null, null, 2, null);
        byte[] file = file(d,
                categories -> categories.stream().map(c -> c.name().equals("Home Care")
                        ? new CategoryEntry(c.spec(), true) : c).toList(),
                same(), same(),
                decisions -> List.of(new DecisionEntry(books, null, null, null, null, 0, null), named, hide,
                        new DecisionEntry(tea, "Dining Out", null, null, null, 0, null),
                        new DecisionEntry(unknown, null, null, null, "nowhere", 0, null)));

        ConfigPlan plan = plan(file);
        assertEquals(List.of(new DecisionChange.Clear(new DecisionEntry(books, "Gifts and Donations", null, null,
                "for Sam", 0, null)), new DecisionChange.Add(named), new DecisionChange.Add(hide)), plan.decisions());
        assertEquals(List.of(tea, unknown), plan.skipped());
        assertEquals(new Counts(2, 0, 1), Counts.of(plan.decisions()));
        // The books lose their category and the market gets a name. Hiding the fares changes neither.
        assertEquals(List.of(2, 1, 1), List.of(plan.effects().changed(), plan.effects().categoryChanges(),
                plan.effects().merchantChanges()));

        Applied applied = p.config.apply(file);
        assertEquals("Corner Market Co", decision(market).merchant());
        assertEquals(2, decision(bus).hiddenCount());
        OverrideVersion cleared = decision(books);
        assertEquals(List.of(0, true, true), List.of(cleared.hiddenCount(), cleared.categoryId() == null,
                cleared.note() == null));
        assertEquals("kept as it is", decision(kettle).note());
        assertNull(decision(tea));
        assertEquals("none | Harbor Books | none | -", p.classified(CITI).get("HARBOR BOOKS"));
        assertEquals("Groceries | Corner Market Co | manual | " + ruleOn("MARKET").id(),
                p.classified(CITI).get("CORNER MARKET"));
        List<ChangeEntry> parts = p.db.read(sql -> p.changes.parts(sql, applied.changeId()));
        assertEquals(List.of(ChangeKind.CATEGORY, ChangeKind.DECISION, ChangeKind.DECISION, ChangeKind.DECISION),
                parts.stream().map(ChangeEntry::kind).toList());
        assertEquals("{\"txn_key\":\"" + market + "\",\"fields\":[\"category\",\"merchant\"],\"parent\":"
                + applied.changeId() + "}", parts.get(2).detailJson());
        assertEquals(List.of("change " + applied.changeId() + ": file " + applied.sha256().substring(0, 16)
                + " applied: categories +0 ~1 -0, rules +0 ~0 -0, budgets +0 ~0 -0, decisions +2 ~0 -1; "
                + "2 decisions passed over; 2 transactions changed"), logs.lines());

        ConfigPlan again = plan(file);
        assertTrue(again.isEmpty());
        assertEquals(List.of(tea, unknown), again.skipped());
        // What was applied is what the next export says, the transaction that was cleared left out.
        assertEquals(List.of(kettle, market, bus).stream().sorted().toList(),
                exported().decisions().stream().map(DecisionEntry::txnKey).toList());
        assertEquals(named, exported().decisions().stream().filter(e -> e.txnKey().equals(market)).findFirst()
                .orElseThrow());
    }

    @Test
    void anExclusionIsExportedBesideTheCategoryAndAFileGivesOne() {
        long reimbursed = p.category("Reimbursed");
        p.decisions.setExcluded(books, reimbursed);
        String text = p.export.export();
        assertTrue(text.endsWith("""
                decisions:
                  - key: "%s"
                    category: "Gifts and Donations"
                    excluded: "Reimbursed"
                    note: "for Sam"
                """.formatted(books)), text);
        assertTrue(plan(bytes(text)).isEmpty());

        // The file excludes what a rule categorizes: the market keeps Groceries and counts under the reason.
        DecisionEntry excluded = new DecisionEntry(market, null, "Reimbursed", null, null, 0, null);
        byte[] file = file(exported(), same(), same(), same(), decisions -> {
            decisions.add(excluded);
            return decisions;
        });
        ConfigPlan plan = plan(file);
        assertEquals(List.of(new DecisionChange.Add(excluded)), plan.decisions());
        assertEquals(List.of(1, 1, 0), List.of(plan.effects().changed(), plan.effects().categoryChanges(),
                plan.effects().merchantChanges()));
        assertEquals(List.of("Groceries", "Reimbursed"), List.of(plan.effects().listed().getFirst().categoryNow(),
                plan.effects().listed().getFirst().categoryAfter()));

        Applied applied = p.config.apply(file);
        assertEquals("Groceries | Corner Market | rule | " + ruleOn("MARKET").id() + " | excluded as Reimbursed",
                p.classified(CITI).get("CORNER MARKET"));
        assertEquals(List.of(reimbursed, true), List.of(decision(market).excludedId(),
                decision(market).categoryId() == null));
        assertEquals("{\"txn_key\":\"" + market + "\",\"field\":\"excluded\",\"parent\":" + applied.changeId() + "}",
                p.db.read(sql -> p.changes.parts(sql, applied.changeId())).getLast().detailJson());
        assertTrue(plan(file).isEmpty());

        // What is no reason is refused where it is written.
        assertEquals(List.of(new Problem("decisions[0].excluded", "The category “Groceries” is not of kind excluded, "
                + "so it is no reason to exclude a transaction.")),
                problems(bytes(edit(text, "excluded: \"Reimbursed\"", "excluded: \"Groceries\""))));
    }

    @Test
    void aSpreadIsExportedWithItsMonthsAndAFileGivesChangesAndEndsOne() {
        p.decisions.setSpread(books, 6);
        String text = p.export.export();
        assertTrue(text.endsWith("""
                decisions:
                  - key: "%s"
                    category: "Gifts and Donations"
                    note: "for Sam"
                    spread: 6
                """.formatted(books)), text);
        assertTrue(plan(bytes(text)).isEmpty());

        // A spread changes what no transaction is: the file's effects are none, and its decisions are two.
        DecisionEntry before = exported().decisions().getFirst();
        DecisionEntry longer = new DecisionEntry(books, before.category(), null, null, before.note(), 0, 24);
        DecisionEntry given = new DecisionEntry(market, null, null, null, null, 0, 3);
        byte[] file = file(exported(), same(), same(), same(), decisions -> List.of(longer, given));
        ConfigPlan plan = plan(file);
        assertEquals(List.of(new DecisionChange.Alter(before, longer), new DecisionChange.Add(given)),
                plan.decisions());
        assertEquals(0, plan.effects().changed());
        Applied applied = p.config.apply(file);
        assertEquals(List.of(24, 3), List.of(decision(books).spreadMonths(), decision(market).spreadMonths()));
        assertEquals(List.of(24L, 3L), Stream.of(books, market).map(key -> p.db.read(sql -> sql.one(
                "SELECT COUNT(*) AS n FROM allocation WHERE txn_key = ?", r -> r.lng("n"), key)).orElseThrow())
                .toList());
        assertEquals("{\"txn_key\":\"" + market + "\",\"field\":\"spread_months\",\"parent\":" + applied.changeId()
                + "}", p.db.read(sql -> p.changes.parts(sql, applied.changeId())).getLast().detailJson());
        assertTrue(plan(file).isEmpty());

        // A file without the months ends the spread, and one that says nothing else clears the decision.
        p.config.apply(file(exported(), same(), same(), same(), decisions -> List.of(
                new DecisionEntry(books, before.category(), null, null, before.note(), 0, null),
                new DecisionEntry(market, null, null, null, null, 0, null))));
        assertEquals(Arrays.asList(null, null), Arrays.asList(decision(books).spreadMonths(),
                decision(market).spreadMonths()));
        assertEquals(List.of(new Problem("decisions[0].spread", "A purchase is spread over 2 to 120 months.")),
                problems(bytes(edit(text, "spread: 6", "spread: 500"))));
    }

    /** A reason may be written as the category, in a version of a decision and in a file. */
    @Test
    void aReasonWrittenAsTheCategoryIsReadAsTheReasonFromADecisionAndFromAFile() {
        long reimbursed = p.category("Reimbursed");
        p.reasonAsCategory(kettle, reimbursed);
        assertEquals("Dining Out | Willow | rule | " + ruleOn("WILLOW").id() + " | excluded as Reimbursed",
                p.classified(CITI).get("WILLOW KETTLE"));
        // It is exported as the reason, and the stored version is not rewritten for it.
        assertEquals(new DecisionEntry(kettle, null, "Reimbursed", null, null, 0, null),
                exported().decisions().stream().filter(e -> e.txnKey().equals(kettle)).findFirst().orElseThrow());
        assertTrue(plan(bytes(p.export.export())).isEmpty());
        assertEquals(List.of(reimbursed, true), List.of(decision(kettle).categoryId(),
                decision(kettle).excludedId() == null));

        byte[] file = file(exported(), same(), same(), same(), decisions -> {
            decisions.add(new DecisionEntry(market, "Reimbursed", null, null, null, 0, null));
            return decisions;
        });
        assertTrue(new String(file, StandardCharsets.UTF_8).contains("    category: \"Reimbursed\"\n"));
        DecisionEntry read = new DecisionEntry(market, null, "Reimbursed", null, null, 0, null);
        assertEquals(List.of(new DecisionChange.Add(read)), plan(file).decisions());
        p.config.apply(file);
        assertEquals(List.of(reimbursed, true), List.of(decision(market).excludedId(),
                decision(market).categoryId() == null));
        assertEquals("Groceries | Corner Market | rule | " + ruleOn("MARKET").id() + " | excluded as Reimbursed",
                p.classified(CITI).get("CORNER MARKET"));
        assertTrue(plan(file).isEmpty());
        assertEquals(read,
                exported().decisions().stream().filter(e -> e.txnKey().equals(market)).findFirst().orElseThrow());
    }

    @Test
    void hidingMoreCopiesThanThereAreIsRefusedWithItsPath() {
        ConfigDocument d = exported();
        byte[] file = file(d, same(), same(), same(), decisions -> List.of(decisions.getFirst(),
                new DecisionEntry(bus, null, null, null, null, 3, null),
                new DecisionEntry(market, null, null, null, null, 2, null)));
        assertEquals(List.of(
                new Problem("decisions[1].hidden", "This transaction has 2 copies: hide from 0 to 2."),
                new Problem("decisions[2].hidden", "This transaction has one copy: hide 0 or 1.")), problems(file));
    }

    @Test
    void aFileThatIsNotReadableSaysSoAndChangesNothing() {
        Map<String, List<String>> rows = p.everyRow();
        assertEquals(List.of(new Problem("", "The file is not text in UTF-8, which is how an export is written.")),
                problems(new byte[] {(byte) 0xff, (byte) 0xfe, 0x00}));
        Outcome.Refused refused = assertInstanceOf(Outcome.Refused.class,
                p.config.plan(bytes("version: 2\ncategories: []\nrules: []\nplan: []\nbudgets: []\n"), Page.WHOLE));
        assertEquals(List.of("version"), refused.problems().stream().map(Problem::path).toList());
        assertEquals(64, refused.sha256().length());
        assertEquals(List.of(), logs.lines(), "a plan that is refused is an answer");

        byte[] unfit = bytes("version: 2\n");
        ConfigRefused stopped = assertThrows(ConfigRefused.class, () -> p.config.apply(unfit));
        assertEquals(rows, p.everyRow());
        assertTrue(stopped.problems().size() > 1, "the user is shown the first; the log has them all");
        assertEquals(1, logs.warnings().size());
        String line = logs.warnings().getFirst();
        assertTrue(line.startsWith("file " + ConfigApplyService.sha256(unfit).substring(0, 16) + " not applied, "
                + "problems " + stopped.problems().size() + ":\n"), line);
        for (Problem problem : stopped.problems()) {
            assertTrue(line.contains("\n    " + problem.path() + ": " + problem.message()), line);
        }
    }

    /** The pipeline's clock until it has been read {@code readings} times, and then a failure. */
    private Clock failingAfter(int readings) {
        int[] left = {readings};
        return new Clock() {
            @Override
            public ZoneId getZone() {
                return p.clock.getZone();
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                if (left[0]-- <= 0) {
                    throw new IllegalStateException("injected");
                }
                return p.clock.instant();
            }
        };
    }

    @Test
    void aFailureHalfWayLeavesEveryTableAsItWas() throws IOException {
        String text = p.export.export();
        text = edit(text, "\"Dining Out\"", "\"Restaurants\"");
        text = edit(text, MARKET_RULE + BUS_RULE, BUS_RULE + MARKET_RULE);
        text = edit(text, "amount: \"400.00\"", "amount: \"425.00\"");
        byte[] file = bytes(text + "  - key: \"" + bus + "\"\n    category: \"Travel\"\n");
        Map<String, List<String>> rows = p.everyRow();

        // The log reads the clock once for each row: the file's own, then the category's, the rule's, the
        // budget's and the decision's.
        for (int readings = 0; readings < 5; readings++) {
            ConfigApplyService failing = new ConfigApplyService(p.db,
                    Stores.over(new ChangeLog(failingAfter(readings))), p.categorizer, p.export, p.decisions,
                    p.backups, new AppliedFiles(home), p.clock);
            assertEquals("injected", assertThrows(IllegalStateException.class, () -> failing.apply(file)).getMessage());
            assertEquals(rows, p.everyRow(), "after " + readings + " rows");
        }
        assertEquals(5, p.backups().size(), "each attempt took its snapshot first");
        assertEquals(1, kept().size(), "and kept the file, the same each time");
        assertEquals(List.of(), logs.lines());

        assertEquals(4, p.db.read(sql -> p.changes.parts(sql, p.config.apply(file).changeId())).size());
    }

    @Test
    void withoutASnapshotNothingIsApplied() throws IOException {
        Files.writeString(home.resolve("backups"), "in the way");
        byte[] file = bytes(edit(p.export.export(), "amount: \"400.00\"", "amount: \"425.00\""));
        Map<String, List<String>> rows = p.everyRow();

        BackupFailed failed = assertThrows(BackupFailed.class, () -> p.config.apply(file));
        assertTrue(failed.getMessage().startsWith("the snapshot in "), failed.getMessage());
        assertEquals(rows, p.everyRow());
        assertFalse(Files.exists(home.resolve("applied")));
        assertEquals(List.of(), logs.lines());
    }

    @Test
    void theSameBytesAppliedAgainAfterAChangeInBetweenAreKeptOnce() throws IOException {
        byte[] file = bytes(edit(p.export.export(), "amount: \"400.00\"", "amount: \"425.00\""));
        Applied first = p.config.apply(file);
        Path kept = home.resolve("applied").resolve(first.sha256() + ".yaml");
        FileTime then = FileTime.fromMillis(1_000_000);
        Files.setLastModifiedTime(kept, then);
        p.budgets.setBudget(p.category("Groceries"), JAN, 40000, Keeps.ALWAYS);

        Applied second = p.config.apply(file);

        assertEquals(List.of(new Counts(0, 0, 0), new Counts(0, 0, 0), new Counts(0, 1, 0), new Counts(0, 0, 0)),
                counts(second.plan()));
        assertTrue(second.changeId() > first.changeId());
        assertEquals(List.of(kept), kept());
        assertEquals(then, Files.getLastModifiedTime(kept));
        assertArrayEquals(file, Files.readAllBytes(kept));
        String named = "\"file\":\"applied/" + first.sha256() + ".yaml\"";
        for (Applied applied : List.of(first, second)) {
            String detail = p.db.read(sql -> p.changes.byId(sql, applied.changeId())).orElseThrow().detailJson();
            assertTrue(detail.contains(named), detail);
        }
    }

    @Test
    void aFileThatCannotBeKeptIsNotApplied() throws IOException {
        byte[] file = bytes(edit(p.export.export(), "amount: \"400.00\"", "amount: \"425.00\""));
        String sha256 = ConfigApplyService.sha256(file);
        Map<String, List<String>> rows = p.everyRow();
        Files.writeString(home.resolve("applied"), "in the way");

        DomainException failed = assertThrows(DomainException.class, () -> p.config.apply(file));

        assertTrue(failed.getMessage().startsWith("The file could not be kept in applied/, so nothing was applied: "),
                failed.getMessage());
        assertEquals(rows, p.everyRow());
        assertEquals("in the way", Files.readString(home.resolve("applied")));
        assertEquals(1, p.backups().size(), "the snapshot comes before the file is kept");
        assertEquals(List.of("file " + sha256.substring(0, 16) + " not kept and not applied"), logs.lines());
        assertInstanceOf(IOException.class, logs.thrown().getFirst());
        assertTrue(failed.getMessage().endsWith(logs.thrown().getFirst().getMessage()), failed.getMessage());

        // Other bytes where the file belongs: nothing is applied either, and they are left alone.
        Files.delete(home.resolve("applied"));
        Files.createDirectory(home.resolve("applied"));
        Path other = Files.writeString(home.resolve("applied").resolve(sha256 + ".yaml"), "something else");
        assertThrows(DomainException.class, () -> p.config.apply(file));
        assertEquals(rows, p.everyRow());
        assertEquals("something else", Files.readString(other));

        Files.delete(other);
        assertNotNull(p.config.apply(file).changeId());
        assertArrayEquals(file, Files.readAllBytes(other));
    }

    @Test
    void aBudgetRowIsSetAlsoForAnArchivedCategoryAndAnEndingRowIsWrittenAsItIs() {
        ConfigDocument d = exported();
        byte[] file = file(d,
                categories -> categories.stream().map(c -> c.name().equals("Travel")
                        ? new CategoryEntry(c.spec(), true) : c).toList(),
                same(),
                budgets -> Stream.concat(budgets.stream(), Stream.of(
                        new BudgetEntry("Travel", JAN, 30000L, Keeps.ALWAYS),
                        new BudgetEntry("Travel", JUN, null, Keeps.MONTH),
                        new BudgetEntry("Health", OCT, null, Keeps.MONTH))).toList(),
                same());
        ConfigPlan plan = plan(file);
        assertEquals(new Counts(3, 0, 0), Counts.of(plan.budgets()));
        p.config.apply(file);
        assertTrue(category("Travel").archived());
        assertEquals(List.of(new BudgetRow(p.category("Travel"), JAN, 30000L, Keeps.ALWAYS),
                BudgetRow.end(p.category("Travel"), JUN)), budgets("Travel"));
        assertEquals(List.of(BudgetRow.end(p.category("Health"), OCT)), budgets("Health"));
        assertTrue(plan(file).isEmpty());
        assertTrue(plan(bytes(p.export.export())).isEmpty());
    }

    @Test
    void theTotalsOfThePlanAreExportedAndAFileAddsChangesAndRemovesThem() {
        p.budgets.setTotal(JAN, 300000);
        p.budgets.setTotal(JUN, 320000);
        String text = p.export.export();
        assertTrue(text.contains("""

                plan:
                  - {from: "2026-01", total: "3000.00"}
                  - {from: "2026-06", total: "3200.00"}

                budgets:
                """), text);
        assertTrue(plan(bytes(text)).isEmpty());

        // January's is changed, June's is left out and October's is new.
        byte[] file = bytes(edit(edit(text, "total: \"3000.00\"", "total: \"3100.00\""),
                "{from: \"2026-06\", total: \"3200.00\"}", "{from: \"2026-10\", total: \"3500.00\"}"));
        ConfigPlan plan = plan(file);
        assertEquals(List.of(new TotalChange.Alter(new PlanTotal(JAN, 300000), new PlanTotal(JAN, 310000)),
                new TotalChange.Add(new PlanTotal(OCT, 350000)), new TotalChange.Remove(new PlanTotal(JUN, 320000))),
                plan.totals());
        assertEquals(List.of(3, true, 0), List.of(plan.changes(), plan.removes(), plan.effects().changed()));
        assertEquals(List.of(new Counts(0, 0, 0), new Counts(0, 0, 0), new Counts(0, 0, 0), new Counts(0, 0, 0)),
                counts(plan));

        Applied applied = p.config.apply(file);

        assertEquals(List.of(new PlanTotal(JAN, 310000), new PlanTotal(OCT, 350000)), p.budgets.plan().totals());
        // In the log each is a budget row without a category, and the file's row counts them with the budgets.
        assertTrue(p.db.read(sql -> p.changes.byId(sql, applied.changeId())).orElseThrow().detailJson()
                .contains("\"budgets\":{\"add\":1,\"change\":1,\"remove\":1}"));
        List<ChangeEntry> parts = p.db.read(sql -> p.changes.parts(sql, applied.changeId()));
        assertEquals(List.of(ChangeKind.BUDGET), parts.stream().map(ChangeEntry::kind).distinct().toList());
        assertEquals(List.of(Logged.total(new PlanTotal(JAN, 300000), new PlanTotal(JAN, 310000)),
                Logged.total(null, new PlanTotal(OCT, 350000)), Logged.total(new PlanTotal(JUN, 320000), null)),
                parts.stream().map(ChangeEntry::detail).toList());
        assertTrue(plan(file).isEmpty());
        assertEquals(new String(file, StandardCharsets.UTF_8), p.export.export());
    }

    /**
     * The format of the log, on rows the services wrote: this ledger and a file applied to it hold seven of
     * the kinds, parts among them; an assignment, a withdrawal and a reparse add the rest that anything writes.
     */
    @Test
    void everyRowOfTheHistoryIsWhatItsKindHoldsWrittenAgain() {
        String text = edit(p.export.export(), "\"Dining Out\"", "\"Restaurants\"");
        text += "  - key: \"" + bus + "\"\n    category: \"Travel\"\n    note: \"the late one\"\n";
        long applied = p.config.apply(bytes(text)).changeId();
        p.accounts(CITI + ":" + CitiCardCsv.ID, "second:" + CitiCardCsv.ID);
        long waiting = p.upload("2026-12-07T13:00:00Z", citi("Cleared,12/01/2026,LATE TEA,4.00,"), "late.csv")
                .file().id();
        p.ingest.assign(waiting, CITI);
        p.ingest.withdraw(waiting);
        p.reparse.reparse();

        List<ChangeEntry> log = log();
        assertEquals(EnumSet.allOf(ChangeKind.class), log.stream().map(ChangeEntry::kind).collect(Collectors.toSet()));
        assertTrue(log.stream().anyMatch(row -> row.parent() == applied));
        for (ChangeEntry row : log) {
            String itself = row.parent() < 0 ? row.detailJson()
                    : row.detailJson().replace(",\"parent\":" + row.parent() + "}", "}");
            assertEquals(itself, Json.write(row.detail()), "change " + row.id());
        }
    }
}
