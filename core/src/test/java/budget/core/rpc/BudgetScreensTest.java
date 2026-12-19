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

import static budget.core.model.Words.word;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.app.BrowseService.AccountList;
import budget.core.app.BrowseService.AccountSummary;
import budget.core.app.Narrowed;
import budget.core.budget.BudgetFigures;
import budget.core.budget.BudgetRow;
import budget.core.budget.Keeps;
import budget.core.budget.MonthRange;
import budget.core.budget.MonthView;
import budget.core.budget.Period;
import budget.core.budget.Plan;
import budget.core.budget.PlanTotal;
import budget.core.budget.SpendingReport;
import budget.core.classify.Category;
import budget.core.classify.CategoryKind;
import budget.core.classify.Kind;
import budget.core.classify.NoCategory;
import budget.core.model.ChangeKind;
import budget.core.rpc.Shown.Form;
import budget.core.rpc.Shown.Line;
import budget.core.rpc.Shown.ListView;
import budget.core.rpc.Shown.Screen;
import budget.core.store.Allocations;
import budget.core.store.ChangeDetail;
import budget.core.store.Logged;
import budget.core.view.Formatters;
import budget.core.view.forms.BudgetForms;
import budget.core.view.screens.HomeScreen;
import budget.core.view.screens.Labels;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;

/**
 * The dashboard, the budget screen and its form, the spending report and the accounts screen, through the
 * dispatcher. Every amount on a screen is compared with the one {@code BudgetService} gives. Tests that only
 * read share one copy of the golden fixture; each test that changes a budget works on a copy of its own.
 */
class BudgetScreensTest {
    private static final String LOGGED = "SELECT COUNT(*) AS n FROM change_log WHERE kind = 'budget'";
    /** Groceries carries an overspent February in, Dining Out is overspent, Subscriptions is untouched. */
    private static final YearMonth MARCH = YearMonth.parse("2023-03");
    /** Housing has a budget, and there are excluded amounts. */
    private static final YearMonth AUGUST = YearMonth.parse(ScreensFixture.MONTH);
    private static final String IN_MARCH = "2023-03-20T15:00:00Z";
    private static final YearMonth PLANNED = ScreensFixture.PLANNED;
    private static final String NO_TOTAL = "%s has no total. Choose Set total to say what may be spent in a month: "
            + "what the budgets do not take of it is discretionary.";
    private static final String KEPT_FOR_GOOD = "It keeps what is left for good.";
    private static final String NOT_KEPT = "What is left goes back to discretionary each month.";

    @TempDir
    static Path shared;
    static ScreensFixture f;

    @TempDir
    Path tmp;

    @BeforeAll
    static void build() {
        f = ScreensFixture.samples(shared);
    }

    @AfterAll
    static void close() {
        f.close();
    }

    private static Params month(YearMonth month) {
        return Params.of("month", month.toString());
    }

    private static Screen budget(Rpc rpc, YearMonth month) {
        return rpc.ask("screen.budget", month(month)).screen();
    }

    /** The budget screen's list of what was spent without a budget, null when it has none. */
    private static ListView unbudgeted(Screen screen) {
        return screen.lists().stream().filter(l -> l.has("spent") && !l.has("target")).findFirst().orElse(null);
    }

    /** A line of what is not counted as {@code label amount}. */
    private static String notCounted(Kind kind, long cents) {
        return Labels.notCounted(kind) + " " + cents;
    }

    /** The rows of a list a screen leaves out when it would be empty. */
    private static List<Line> rows(ListView list) {
        return list == null ? List.of() : list.data();
    }

    private static List<Long> figures(BudgetFigures x) {
        return List.of(x.target(), x.carryIn(), x.available(), x.spent(), x.remaining());
    }

    private static List<Long> figures(Line l) {
        return List.of(l.cents("target"), l.cents("carry_in"), l.cents("available"), l.cents("spent"),
                l.cents("remaining"));
    }

    /** What the budget form sends; without {@code category} it is the form of one category. */
    private static Params values(String category, String amount, String month, Keeps keeps, boolean end) {
        Params typed = Params.of("amount", amount, "month", month, "keeps", word(keeps), "end", end);
        return category == null ? typed : Params.of("category", category).with(typed);
    }

    /**
     * The total of the transactions screen a row opens: nothing when it lists none. What is excluded in the
     * category is listed there, struck through, and is in the other total.
     */
    private static long opened(Rpc rpc, Screen screen, Line row) {
        Shown result = rpc.follow(screen.call("open"), row.ref());
        assertEquals("push", result.nav());
        Map<String, Long> totals = result.screen().totals();
        String excluded = Labels.notCounted(Kind.EXCLUDED);
        assertTrue(Set.of("Total", excluded).containsAll(totals.keySet()),
                "a list narrowed to one category has one total, and one of what is excluded in it");
        Map<Boolean, Long> sums = result.screen().list().data().stream().collect(Collectors.partitioningBy(
                l -> "struck".equals(l.style("amount")), Collectors.summingLong(l -> l.cents("amount"))));
        assertEquals(sums.get(false), totals.getOrDefault("Total", 0L));
        assertEquals(sums.get(true), totals.getOrDefault(excluded, 0L));
        return sums.get(false);
    }

    /** What the tables hold behind a row of a month: its category's allocations. */
    private static long behind(ScreensFixture fixture, Line row, YearMonth month) {
        return fixture.db.read(sql -> new Allocations().monthly(sql, MonthRange.of(month)))
                .cents(row.category(), month);
    }

    /** How many transactions with an amount the list of the month's uncategorised holds. */
    private static long uncategorized(ScreensFixture fixture, YearMonth month) {
        return fixture.browse.transactions(Narrowed.in(Period.of(month)).noCategory(NoCategory.UNCATEGORIZED)
                .query()).stream().filter(t -> t.totalCents() != 0).count();
    }

    @Test
    void theBudgetScreenShowsTheMonthAsTheServiceGivesIt() {
        MonthView view = f.budgets.month(MARCH);
        MonthView.Summary s = view.summary();
        Screen screen = budget(f.rpc, MARCH);
        assertEquals(List.of("Budget", "March 2023", "4 budgets, 2 overspent"),
                List.of(screen.title(), screen.subtitle(), screen.status()));
        Map<String, JsonNode> stats = screen.stats();
        assertEquals(List.of("Budgeted", "Spent", "Left", "Uncategorized", "Unbudgeted"),
                List.copyOf(stats.keySet()));
        assertEquals(List.of(s.budgeted(), s.spent(), s.remaining(), s.uncategorized(), s.unbudgeted()),
                stats.keySet().stream().map(screen::stat).toList());
        assertTrue(s.remaining() < 0 && s.budgets().carryIn() < 0, "the month is overspent and carries a debt in");
        assertEquals("bad", stats.get("Left").get("value").get("style").stringValue());
        assertEquals(Formatters.money(s.budgets().carryIn()) + " rolled over",
                stats.get("Left").get("note").stringValue());
        assertEquals(uncategorized(f, MARCH) + " transactions",
                stats.get("Uncategorized").get("note").stringValue());
        assertEquals("warn", stats.get("Uncategorized").get("value").get("style").stringValue());

        List<Line> rows = screen.listWith("target").lines();
        List<String> expected = new ArrayList<>();
        List<String> shown = new ArrayList<>();
        for (MonthView.Group g : view.groups()) {
            expected.add("group " + g.name() + " " + figures(g.subtotal()));
            g.lines().forEach(l -> expected.add("data " + l.category().id() + " " + figures(l.figures())));
        }
        expected.add("total Total " + figures(s.budgets()));
        rows.forEach(r -> shown.add(r.kind() + " " + (r.kind().equals("data") ? r.category() : r.text("category"))
                + " " + figures(r)));
        assertEquals(expected, shown);

        Map<String, Line> byName = screen.listWith("target").data().stream()
                .collect(Collectors.toMap(l -> l.text("category"), l -> l));
        Line groceries = byName.get("Groceries");
        assertTrue(groceries.cents("carry_in") < 0, "February's overspending is carried in");
        assertEquals(List.of("bad", "bad", "517%"),
                List.of(groceries.style("remaining"), groceries.style("used"), groceries.text("used")));
        assertEquals(Formatters.meter(36872, 7134), groceries.cell("used").get("meter").asDouble());
        Line untouched = byName.get("Subscriptions");
        assertEquals(0, untouched.cents("spent"));
        untouched.cells().keySet().forEach(name -> assertEquals("muted", untouched.style(name), name));
        Line archived = byName.get("Film Club (archived)");
        assertEquals("warn", archived.style("category"));
        assertTrue(screen.texts().contains(
                "Film Club is archived and still has a budget. Choose Set budget on its row to end it."));

        // A compact client is sent the same rows without the meter.
        ListView compact = budget(f.rpc.as("compact"), MARCH).listWith("target");
        assertFalse(compact.has("used"));
        assertEquals(rows.stream().map(BudgetScreensTest::figures).toList(),
                compact.lines().stream().map(BudgetScreensTest::figures).toList());
    }

    @Test
    void whatWasSpentWithoutABudgetAndWhatIsNotCountedAreListedApart() {
        for (YearMonth month : List.of(YearMonth.parse("2022-08"), MARCH, AUGUST, YearMonth.parse("2024-12"))) {
            MonthView view = f.budgets.month(month);
            Screen screen = budget(f.rpc, month);
            long uncategorized = uncategorized(f, month);

            List<String> expected = new ArrayList<>();
            view.unbudgeted().forEach(u -> expected.add(u.category().id() + " " + u.spent()));
            if (uncategorized > 0) {
                expected.add("null " + view.summary().uncategorized());
            }
            ListView list = unbudgeted(screen);
            assertEquals(expected, list == null ? List.of()
                    : list.data().stream().map(l -> l.category() + " " + l.cents("spent")).toList(), month.toString());

            List<String> apart = new ArrayList<>();
            if (view.transfers() != 0) {
                apart.add(notCounted(Kind.TRANSFER, view.transfers()));
            }
            if (view.excluded() != 0) {
                apart.add(notCounted(Kind.EXCLUDED, view.excluded()));
            }
            ListView notCounted = screen.listWith("amount");
            assertEquals(apart, rows(notCounted).stream()
                    .map(l -> l.text("category") + " " + l.cents("amount")).toList(), month.toString());
            if (notCounted != null) {
                assertEquals(notCounted.data(), notCounted.lines(), "a line each and nothing under it");
                notCounted.lines().forEach(l -> assertEquals("muted", l.style("category")));
            }
        }
    }

    @Test
    void aMonthWithoutABudgetSaysHowToSetOne() {
        YearMonth month = YearMonth.parse("2022-08");
        Screen screen = budget(f.rpc, month);
        assertNull(screen.listWith("target"));
        assertEquals(List.of(NO_TOTAL.formatted("August 2022"), "No budget is set for August 2022.",
                "Choose New budget, or Set budget on a category that has spending."), screen.texts().subList(0, 3));
        assertEquals("No budgets", screen.status());
        assertEquals(List.of(0L, 0L, 0L), List.of(screen.stat("Budgeted"), screen.stat("Spent"),
                screen.stat("Left")));
        assertEquals(f.budgets.month(month).summary().unbudgeted(), screen.stat("Unbudgeted"));
    }

    @Test
    void inAMonthOfThePlanTheTotalsLeadAndDiscretionaryIsARowOverWhatItWasSpentOn() {
        MonthView view = f.budgets.month(PLANNED);
        MonthView.Summary s = view.summary();
        BudgetFigures d = view.discretionary();
        Screen screen = budget(f.rpc, PLANNED);
        Map<String, JsonNode> stats = screen.stats();
        assertEquals(List.of("Total", "Budgeted", "Discretionary", "Discretionary spent", "Discretionary left",
                "Uncategorized"), List.copyOf(stats.keySet()));
        assertEquals(
                List.of(ScreensFixture.TOTAL, s.budgeted(), d.available(), d.spent(), d.remaining(), s.uncategorized()),
                stats.keySet().stream().map(screen::stat).toList());
        assertTrue(d.carryIn() != 0, "the months before left something");
        assertEquals(Formatters.money(d.carryIn()) + " rolled over",
                stats.get("Discretionary").get("note").stringValue());
        assertFalse(screen.texts().contains(NO_TOTAL.formatted(Formatters.month(PLANNED))));
        assertNull(unbudgeted(screen), "what has no budget is under Discretionary");

        ListView list = screen.listWith("target");
        assertTrue(list.has("carry_in"));
        List<String> expected = new ArrayList<>();
        for (MonthView.Group g : view.groups()) {
            expected.add("group " + g.name() + " " + figures(g.subtotal()));
            g.lines().forEach(l -> expected.add("data " + l.category().id() + " " + figures(l.figures())));
        }
        expected.add("group Discretionary " + figures(d));
        view.unbudgeted().forEach(u -> expected.add("spent " + u.category().id() + " " + u.spent()));
        assertTrue(uncategorized(f, PLANNED) > 0 && !view.unbudgeted().isEmpty());
        expected.add("spent null " + s.uncategorized());
        expected.add("total Total " + figures(s.budgets().plus(d)));
        List<String> shown = new ArrayList<>();
        List<Line> spentOn = new ArrayList<>();
        for (Line r : list.lines()) {
            if (r.kind().equals("data") && r.text("target").isEmpty()) {
                assertEquals(List.of("", "", "", ""), List.of(r.text("carry_in"), r.text("available"),
                        r.text("remaining"), r.text("used")), "a row under Discretionary says only what was spent");
                shown.add("spent " + r.category() + " " + r.cents("spent"));
                spentOn.add(r);
            } else {
                shown.add(r.kind() + " " + (r.kind().equals("data") ? r.category() : r.text("category")) + " "
                        + figures(r));
            }
        }
        assertEquals(expected, shown);
        Line total = list.totals().getFirst();
        assertEquals(List.of(view.total(), s.spending()), List.of(total.cents("target"), total.cents("spent")),
                "the list's total is the month's plan and everything it spent");
        assertEquals(d.spent(), spentOn.stream().mapToLong(r -> r.cents("spent")).sum());

        // Discretionary itself opens nothing; each row under it opens its transactions, as a budget's does.
        Line discretionary = list.lines().stream().filter(r -> r.text("category").equals("Discretionary"))
                .findFirst().orElseThrow();
        assertNull(discretionary.ref());
        assertNull(discretionary.id());
        for (Line row : spentOn) {
            assertEquals(row.cents("spent"), -opened(f.rpc, screen, row), row.text("category"));
        }
        assertEquals(List.of("Set total", "t", "{\"method\":\"plan.form\",\"params\":{\"month\":\"" + PLANNED + "\"}}"),
                List.of(screen.label("total"), screen.action("total").get("key").stringValue(),
                        screen.call("total").toString()));

        // A compact client is sent the same rows without the meter.
        ListView compact = budget(f.rpc.as("compact"), PLANNED).listWith("target");
        assertFalse(compact.has("used"));
        assertEquals(list.lines().stream().map(l -> l.text("spent")).toList(),
                compact.lines().stream().map(l -> l.text("spent")).toList());

        // A month before the plan has the totals it had, and says how to set a total.
        Screen march = budget(f.rpc, MARCH);
        assertTrue(march.texts().contains(NO_TOTAL.formatted("March 2023")));
        assertNotNull(unbudgeted(march));
        assertNotNull(march.action("total"));
    }

    private static Params total(String amount, String per, String month) {
        return Params.of("amount", amount, "per", per, "month", month);
    }

    /** What the newest budget row of the log says. */
    private static ChangeDetail logged(ScreensFixture e) {
        return ChangeDetail.read(ChangeKind.BUDGET,
                e.text("SELECT detail_json AS v FROM change_log WHERE kind = 'budget' ORDER BY id DESC LIMIT 1"));
    }

    @Test
    void theTotalIsSetFromAMonthForAMonthOrAYearAndWhatIsNoAmountOrNoMonthIsRefused() {
        try (ScreensFixture e = ScreensFixture.samples(tmp)) {
            long logged = e.count(LOGGED);
            Screen march = budget(e.rpc, MARCH);
            Form form = e.rpc.follow(march.call("total")).form();
            assertEquals(List.of("Total", "Save"), List.of(form.title(), form.submitLabel()));
            assertEquals("{\"amount\":\"\",\"per\":\"month\",\"month\":\"2023-03\",\"until\":\"\","
                    + "\"remove\":false}", form.values().toString());
            assertEquals(List.of("money", "choice", "month", "month", "toggle"),
                    form.fields().stream().map(name -> form.field(name).get("type").stringValue()).toList());
            assertEquals(List.of("No total in March 2023.",
                    "The total is what may be spent in a month, over all accounts. What the budgets do not take of it "
                            + "is discretionary, and what a month leaves of that rolls over to the next.",
                    BudgetForms.HOLDS + " Earlier months keep the total they had.",
                    BudgetForms.UNTIL_HOLDS,
                    "Remove the total that starts in the month given, and the one before it runs on."),
                    form.lines());
            assertEquals("{\"method\":\"plan.set\",\"params\":{\"month\":\"2023-03\"}}", form.submit().toString());
            assertEquals(form, e.rpc.follow(form.submit()).form(), "without values it is the form again");

            Form nothing = e.rpc.submit(form.submit(), total(" ", "month", "soon")).form();
            assertEquals(Map.of("amount", "Type an amount, such as 250.00.", "month",
                    "Type a month as YYYY-MM, such as 2026-03."), nothing.errors());
            assertEquals("soon", nothing.value("month").stringValue());
            Form negative = e.rpc.submit(form.submit(), total("-1", "year", "2023-03")).form();
            assertEquals(Map.of("amount", "A total cannot be less than zero."), negative.errors());
            assertEquals(List.of("-1", "year"),
                    List.of(negative.value("amount").stringValue(), negative.value("per").stringValue()));
            assertEquals(Map.of("amount", "Type an amount such as 250.00 or 250."),
                    e.rpc.submit(form.submit(), total("12.5", "month", "2023-03")).form().errors());
            assertEquals(-32602, e.rpc.error("plan.set", Params.of("month", "2023-03", "values",
                    total("1", "week", "2023-03"))).get("code").asInt());

            // The form of a month of the plan opens on its total, and the same total again changes nothing.
            Form planned = e.rpc.follow(budget(e.rpc, PLANNED).call("total")).form();
            assertEquals("Now $240,000.00 a month since January 2025.", planned.lines().getFirst());
            assertEquals("{\"amount\":\"240000.00\",\"per\":\"month\",\"month\":\"" + PLANNED + "\",\"until\":\"\","
                    + "\"remove\":false}", planned.values().toString());
            assertEquals("Nothing changed.",
                    e.rpc.submit(planned.submit(), total("2880000", "year", ScreensFixture.PLAN.toString())).said());
            assertEquals(logged, e.count(LOGGED));

            // For a year from March 2023: a twelfth of it a month, and the plan begins there. It holds for
            // every month after, so the total that started in January 2025 is replaced.
            long carried = march.listWith("target").row("c" + e.category("Groceries")).cents("carry_in");
            assertTrue(carried < 0, "without a total there, Groceries carries February in");
            Shown done = e.rpc.submit(form.submit(), total("40000", "year", "2023-03"));
            assertEquals(List.of("reload", "The total is $40,000.00 a year, $3,333.33 a month, from March 2023. "
                    + "It replaces the change from January 2025."), List.of(done.nav(), done.said()));
            assertEquals(logged + 2, e.count(LOGGED));
            assertEquals(Logged.total(new PlanTotal(ScreensFixture.PLAN, ScreensFixture.TOTAL), null), logged(e));
            assertEquals(List.of(new PlanTotal(MARCH, 333333)), e.budgets.plan().totals());
            Screen set = e.rpc.follow(march.source()).screen();
            MonthView view = e.budgets.month(MARCH);
            assertEquals(List.of(333333L, view.discretionary().remaining()),
                    List.of(set.stat("Total"), set.stat("Discretionary left")));
            assertEquals(333333 - view.summary().budgeted(), view.discretionary().target());
            assertEquals(0, set.listWith("target").row("c" + e.category("Groceries")).cents("carry_in"),
                    "nothing is carried into the month the plan begins in");
            assertEquals(333333, budget(e.rpc, PLANNED).stat("Total"));
            assertFalse(budget(e.rpc, MARCH.minusMonths(1)).stats().containsKey("Total"));
        }
    }

    @Test
    void aTotalIsRemovedByTheMonthItStartsInAndTheOneBeforeItRunsOn() {
        try (ScreensFixture e = ScreensFixture.samples(tmp)) {
            YearMonth first = ScreensFixture.PLAN;
            PlanTotal total = new PlanTotal(first, ScreensFixture.TOTAL);
            PlanTotal later = new PlanTotal(PLANNED, 25_000_000);
            Form form = e.rpc.follow(budget(e.rpc, PLANNED).call("total")).form();
            assertEquals("Remove the total that starts in the month given, and the one before it runs on.",
                    form.lines().getLast());
            assertEquals(List.of("Remove the total", "toggle", false, false), List.of(
                    form.field("remove").get("label").stringValue(), form.field("remove").get("type").stringValue(),
                    form.field("remove").get("required").booleanValue(),
                    form.field("amount").get("required").booleanValue()));
            long logged = e.count(LOGGED);

            // No total starts in March 2025: the one in force there started in January. The amount is not read.
            Params remove = total("", "month", PLANNED.toString()).with("remove", true);
            Form refused = e.rpc.submit(form.submit(), remove).form();
            assertEquals(Map.of("month", "No total starts in 2025-03."), refused.errors());
            assertTrue(refused.value("remove").booleanValue());
            assertEquals(Map.of("month", "Type a month as YYYY-MM, such as 2026-03."),
                    e.rpc.submit(form.submit(), total("", "month", "March").with("remove", true)).form().errors());
            assertEquals(logged, e.count(LOGGED));

            // With a total from March, removing it lets January's run on.
            e.budgets.setTotal(later.startMonth(), later.amountCents());
            Shown done = e.rpc.submit(form.submit(), remove);
            assertEquals(List.of("reload", "Removed the total that started in March 2025. $240,000.00 a month runs "
                    + "on from January 2025."), List.of(done.nav(), done.said()));
            assertEquals(Logged.total(later, null), logged(e));
            assertEquals(List.of(total), e.budgets.plan().totals());
            assertEquals(ScreensFixture.TOTAL, budget(e.rpc, PLANNED).stat("Total"));

            // Removing the first of two moves the beginning of the plan; removing the last ends it.
            e.budgets.setTotal(later.startMonth(), later.amountCents());
            assertEquals("Removed the total that started in January 2025. The plan now begins in March 2025.",
                    e.rpc.submit(form.submit(), total("12", "year", first.toString()).with("remove", true)).said());
            assertFalse(budget(e.rpc, first).stats().containsKey("Total"));
            assertEquals(0, budget(e.rpc, PLANNED).listWith("target").row("c" + e.category("Groceries"))
                    .cents("carry_in"), "the plan begins in March now, with nothing rolled over into it");
            assertEquals("Removed the total that started in March 2025. No month has a total now.",
                    e.rpc.submit(form.submit(), remove).said());
            assertEquals(Plan.NONE, e.budgets.plan());
            Screen without = budget(e.rpc, PLANNED);
            assertTrue(without.texts().contains(NO_TOTAL.formatted("March 2025")));
            assertFalse(e.rpc.follow(without.call("total")).form().fields().contains("remove"),
                    "without a plan there is no total to remove");
            assertEquals(logged + 5, e.count(LOGGED));
        }
    }

    private static final String LOOK_AHEAD = "{\"method\":\"screen.ahead\",\"params\":{}}";

    /** The screen that looks ahead, on the fixture's data as the clock of {@code instant} sees it. */
    private static Screen ahead(String instant) {
        return Rpc.of(f.at(instant)).ask("screen.ahead").screen();
    }

    @Test
    void lookingAheadListsTheTwelveMonthsAfterTheCurrentOneWithWhatEachAddsAndWhatWouldBeLeft() {
        // The fixture's clock is months past May 2025, the newest month with a transaction and so the current one.
        YearMonth may = YearMonth.parse("2025-05");
        Rpc rpc = f.rpc;
        Screen screen = rpc.ask("screen.ahead").screen();
        assertEquals(List.of("Looking ahead", "from May 2025", LOOK_AHEAD),
                List.of(screen.title(), screen.subtitle(), screen.source().toString()));
        assertEquals(ahead("2025-05-20T15:00:00Z").node(), screen.node(), "the clock in May 2025 sees the same");
        Screen budget = budget(rpc, may);
        assertEquals(List.of(LOOK_AHEAD, "a", LOOK_AHEAD, "a", "{\"method\":\"screen.budget\",\"params\":{}}"), List.of(
                budget.call("ahead").toString(), budget.action("ahead").get("key").stringValue(),
                rpc.ask("ui.home").screen().call("ahead").toString(),
                rpc.ask("ui.home").screen().action("ahead").get("key").stringValue(),
                screen.call("budget").toString()));

        // What is left now is the budget screen's figure; the usual is the mean of the plan's four whole months.
        List<MonthView> behind = f.budgets.months(new MonthRange(ScreensFixture.PLAN, may.minusMonths(1)));
        long usual = Math.round(behind.stream().mapToLong(v -> v.discretionary().spent()).sum() / 4.0);
        assertEquals(List.of("Discretionary left", "Usually spent"), List.copyOf(screen.stats().keySet()));
        assertEquals(List.of(budget.stat("Discretionary left"), usual),
                List.of(screen.stat("Discretionary left"), screen.stat("Usually spent")));
        assertEquals(List.of("in May 2025", "a month, the mean of Jan 2025 to Apr 2025"), List.of(
                screen.stats().get("Discretionary left").get("note").stringValue(),
                screen.stats().get("Usually spent").get("note").stringValue()));

        // Each row, worked out here from the month views: Subscriptions keeps for the year, so what it has
        // left in May comes back in January.
        ListView list = screen.list();
        assertEquals(List.of("month", "total", "budgeted", "adds", "ahead", "likely"), list.fields());
        assertEquals(List.of("Month", "Total", "Budgeted", "Adds", "At most", "Likely"), list.titles());
        MonthView now = f.budgets.month(may);
        long held = now.groups().stream().flatMap(g -> g.lines().stream())
                .filter(l -> l.budget().keeps() == Keeps.YEAR).mapToLong(l -> l.figures().remaining()).sum();
        assertTrue(held > 0, "Subscriptions has something left in May");
        List<String> expected = new ArrayList<>();
        long left = now.discretionary().remaining() + now.groups().stream().flatMap(g -> g.lines().stream())
                .filter(l -> l.budget().keeps() == Keeps.MONTH).mapToLong(l -> Math.min(0, l.figures().remaining()))
                .sum();
        for (int n = 1; n <= 12; n++) {
            MonthView view = f.budgets.month(may.plusMonths(n));
            left += view.total() - view.summary().budgeted() + (view.month().getMonthValue() == 1 ? held : 0);
            expected.add(String.join(" | ", Formatters.month(view.month()), Formatters.money(view.total()),
                    Formatters.money(view.summary().budgeted()),
                    Formatters.money(view.total() - view.summary().budgeted()), Formatters.money(left),
                    Formatters.money(left - usual * n)));
        }
        assertEquals(expected, list.data().stream().map(l -> String.join(" | ", l.texts())).toList());
        assertEquals(List.of("June 2025", "May 2026"),
                List.of(list.column("month").getFirst(), list.column("month").getLast()));
        assertNull(list.data().getFirst().ref(), "a month ahead opens nothing");

        // The dashboard says the third of them in a line, under its totals.
        Screen home = rpc.ask("ui.home").screen();
        Line august = list.data().get(HomeScreen.AHEAD - 1);
        assertEquals("Discretionary by the end of August 2025: at most " + august.text("ahead") + ", likely "
                + august.text("likely") + ".", home.texts().getFirst());
        assertEquals(List.of("stats", "text"), home.types().subList(0, 2));

        // The same data with the clock a month before the newest transaction: another month to look from, and
        // another first row.
        Screen april = ahead("2025-04-20T15:00:00Z");
        assertEquals(List.of("from April 2025", "May 2025", "a month, the mean of Jan 2025 to Mar 2025"),
                List.of(april.subtitle(), april.list().column("month").getFirst(),
                        april.stats().get("Usually spent").get("note").stringValue()));
    }

    @Test
    void aPlanWithoutAWholeMonthBehindItHasNoLikelyColumnAndAMonthWithoutATotalNothingToLookAheadFrom() {
        Screen young = ahead("2025-01-20T15:00:00Z");
        assertEquals(List.of("Discretionary left"), List.copyOf(young.stats().keySet()));
        assertEquals(List.of("month", "total", "budgeted", "adds", "ahead"), young.list().fields());
        assertEquals(12, young.list().data().size());
        assertEquals("The plan began in January 2025. Once a whole month of it is behind, a column says what is "
                + "likely to be left at the rate discretionary is spent.", young.texts().getLast());
        assertEquals("Discretionary by the end of April 2025: at most " + young.list().data().get(2).text("ahead")
                + ".", Rpc.of(f.at("2025-01-20T15:00:00Z")).ask("ui.home").screen().texts().getFirst());

        Screen before = ahead("2024-12-20T15:00:00Z");
        assertEquals(List.of("The plan begins in January 2025. Until then there is nothing to look ahead from."),
                before.texts());
        assertEquals(List.of("text"), before.types());
        assertEquals(List.of(HomeScreen.WAITING, "Budgets, the most overspent first"),
                Rpc.of(f.at("2024-12-20T15:00:00Z")).ask("ui.home").screen().texts().subList(0, 2),
                "a dashboard without discretionary has no line of what is ahead");
    }

    @Test
    void theFirstTotalSaysThatThePlanBeginsWithNothingCarriedIn() {
        try (ScreensFixture e = ScreensFixture.empty(tmp)) {
            assertEquals(List.of("No month has a total yet. Open Budget and choose Set total to say what may be "
                    + "spent in a month: what the budgets do not take of it is discretionary, and this screen shows "
                    + "what it comes to in the months ahead."), e.rpc.ask("screen.ahead").screen().texts());
            Screen budget = e.rpc.ask("screen.budget").screen();
            Form form = e.rpc.follow(budget.call("total")).form();
            assertEquals("The plan begins in that month: nothing rolls over into it, so every budget starts there "
                    + "from its amount, whatever it had left before.", form.lines().getLast());
            assertEquals("warn", form.node().get("text").get(form.lines().size() - 1).get("style").stringValue());
            String month = form.value("month").stringValue();
            assertEquals("The total is $0.00 a month from " + Formatters.month(YearMonth.parse(month)) + ".",
                    e.rpc.submit(form.submit(), total("0", "month", month)).said());
            Screen planned = e.rpc.follow(budget.source()).screen();
            assertEquals(List.of(0L, 0L, 0L), List.of(planned.stat("Total"), planned.stat("Discretionary"),
                    planned.stat("Discretionary left")));
            // The dashboard of a plan without a budget still leads with what is left.
            e.offer("2026-03-02T14:00:00Z", ScreensFixture.CAFES, "cafes.csv", ScreensFixture.CARD);
            e.budgets.setTotal(YearMonth.parse("2025-05"), 20000);
            Screen home = e.rpc.ask("ui.home").screen();
            assertEquals(List.of("Discretionary left", "Spending", "Uncategorized"),
                    List.copyOf(home.stats().keySet()));
            assertEquals(List.of(20000 - home.stat("Spending"), "of $200.00"), List.of(
                    home.stat("Discretionary left"), home.stats().get("Discretionary left").get("note").stringValue()));
            assertEquals(List.of("group Discretionary", "total Total"), planned.listWith("target").lines().stream()
                    .map(l -> l.kind() + " " + l.text("category")).toList());
            assertFalse(form.fields().contains("remove"));
            Form second = e.rpc.follow(budget.call("total")).form();
            assertEquals(List.of(5, true), List.of(second.lines().size(), second.fields().contains("remove")),
                    "with a plan, the line of the first total gives way to the one about removing");
        }
    }

    @Test
    void theDashboardIsTheClocksMonthAndAgreesWithTheBudgetScreen() {
        Rpc march = Rpc.of(f.at(IN_MARCH));
        Screen home = march.ask("ui.home").screen();
        Screen budget = march.ask("screen.budget").screen();
        assertEquals(List.of("March 2023", "March 2023"), List.of(home.subtitle(), budget.subtitle()));
        assertEquals("{\"month\":\"2023-03\"}", budget.params().toString());
        assertEquals(List.of("Budgeted", "Spent", "Left", "Uncategorized"), List.copyOf(home.stats().keySet()));
        for (String label : home.stats().keySet()) {
            assertEquals(budget.stats().get(label).get("value"), home.stats().get(label).get("value"), label);
        }
        assertEquals(budget.stats().get("Uncategorized").get("note"), home.stats().get("Uncategorized").get("note"));

        MonthView view = f.budgets.month(MARCH);
        List<MonthView.Line> all = view.groups().stream().flatMap(g -> g.lines().stream()).toList();
        List<Line> rows = home.listWith("remaining").data();
        assertEquals(all.size(), rows.size());
        Map<Long, Line> onBudget = budget.listWith("target").data().stream()
                .collect(Collectors.toMap(Line::category, l -> l));
        for (Line row : rows) {
            Line same = onBudget.get(row.category());
            assertEquals(List.of(same.cents("spent"), same.cents("target"), same.cents("remaining")),
                    List.of(row.cents("spent"), row.cents("target"), row.cents("remaining")), row.text("category"));
            assertEquals(same.ref(), row.ref());
        }
        List<Long> remaining = rows.stream().map(r -> r.cents("remaining")).toList();
        assertEquals(remaining.stream().sorted().toList(), remaining, "the most overspent first");
        assertEquals(List.of("bad", "bad", "", ""), rows.stream().map(r -> r.style("remaining")).toList());

        // The accounts and what needs attention are as before.
        assertEquals(f.browse.overview().accounts().stream().map(AccountSummary::id).toList(),
                home.listWith("account").ids());
        JsonNode counts = home.blocks("stats").getLast().get("items");
        List<String> labels = new ArrayList<>();
        counts.forEach(i -> labels.add(i.get("label").stringValue()));
        assertEquals(List.of("Transactions", "Uncategorized, all months", "Files", "Files needing attention"), labels);
        assertEquals(f.browse.overview().needingAttention(), Shown.number(counts.get(3).get("value")));
        assertEquals("Imported files that failed their checks, were not recognized, or wait for an account.",
                counts.get(3).get("hint").stringValue());
        for (String id : List.of("budget", "ahead", "spending", "accounts", "rules", "categories", "imports")) {
            assertEquals("push", march.follow(home.call(id)).nav(), id);
        }
        assertEquals(List.of("u", "b", "t", "p", "[", "]", "s", "z", "/", "enter", "a", "S", "i", "l", "P", "c", "A",
                "E", "F"), home.keys());
    }

    @Test
    void theDashboardIsOfTheNewestMonthWithATransactionWhenTheClocksMonthIsLater() {
        YearMonth newest = f.budgets.span().orElseThrow().last();
        assertEquals(YearMonth.parse("2025-05"), newest);
        record At(String clock, YearMonth month) {}
        List<At> cases = List.of(
                new At("2023-03-20T15:00:00Z", MARCH), // the clock's month has transactions
                new At("2025-05-31T15:00:00Z", newest), // and it is the newest that has
                new At("2025-06-01T15:00:00Z", newest), // the clock's month is later than the last transaction
                new At("2026-03-09T15:00:00Z", newest));
        for (At at : cases) {
            Rpc rpc = Rpc.of(f.at(at.clock()));
            Screen home = rpc.ask("ui.home").screen();
            assertEquals(Formatters.month(at.month()), home.subtitle(), at.clock());
            assertEquals(f.budgets.month(at.month()).summary().uncategorized(), home.stat("Uncategorized"),
                    at.clock());
            assertEquals(uncategorized(f, at.month()) + " transactions",
                    home.stats().get("Uncategorized").get("note").stringValue(), at.clock());
            // Budget, from the dashboard or by a call that names no month, is of the month the dashboard shows.
            Screen budget = rpc.follow(home.call("budget")).screen();
            assertEquals(home.subtitle(), budget.subtitle(), at.clock());
            assertEquals("{\"month\":\"" + at.month() + "\"}", budget.params().toString());
            assertEquals(budget, rpc.ask("screen.budget").screen());
            boolean planned = !at.month().isBefore(ScreensFixture.PLAN);
            assertEquals(planned ? List.of("Discretionary left", "Budgeted", "Spent", "Left", "Uncategorized")
                    : List.of("Budgeted", "Spent", "Left", "Uncategorized"), List.copyOf(home.stats().keySet()));
            for (String label : home.stats().keySet()) {
                // Under a plan the budget screen says what the budgets spent and have left in its list alone.
                if (!planned || budget.stats().containsKey(label)) {
                    assertEquals(budget.stats().get(label).get("value"), home.stats().get(label).get("value"), label);
                }
            }
            if (planned) {
                BudgetFigures d = f.budgets.month(at.month()).discretionary();
                assertEquals(d.remaining(), home.stat("Discretionary left"), at.clock());
                assertEquals("of " + Formatters.money(d.available()),
                        home.stats().get("Discretionary left").get("note").stringValue());
                MonthView.Summary s = f.budgets.month(at.month()).summary();
                assertEquals(List.of(s.spent(), s.remaining()), List.of(home.stat("Spent"), home.stat("Left")));
            }
        }
        // The months on to the clock's are a key away.
        Screen budget = f.rpc.ask("screen.budget").screen();
        assertEquals("June 2025", f.rpc.follow(budget.call("next")).screen().subtitle());
        // A clock before the first transaction keeps its own month, which is empty.
        Screen early = Rpc.of(f.at("2022-01-15T15:00:00Z")).ask("ui.home").screen();
        assertEquals("January 2022", early.subtitle());
        assertEquals(0, early.stat("Spending"));
    }

    @Test
    void theDashboardOfAMonthWithoutABudgetShowsWhatWasSpentByCategory() {
        YearMonth month = YearMonth.parse("2022-08");
        Screen home = Rpc.of(f.at("2022-08-20T15:00:00Z")).ask("ui.home").screen();
        MonthView view = f.budgets.month(month);
        assertEquals(List.of("Spending", "Uncategorized"), List.copyOf(home.stats().keySet()));
        assertEquals(List.of(view.summary().spending(), view.summary().uncategorized()),
                home.stats().keySet().stream().map(home::stat).toList());
        assertNull(home.listWith("remaining"));
        List<Line> rows = home.listWith("spent").data();
        assertEquals(view.unbudgeted().stream().map(MonthView.Unbudgeted::spent).sorted((a, b) -> Long.compare(b, a))
                .toList(), rows.stream().map(r -> r.cents("spent")).toList(), "the largest first");
        assertEquals(view.unbudgeted().stream().map(u -> u.category().id()).collect(Collectors.toSet()),
                rows.stream().map(Line::category).collect(Collectors.toSet()));
        assertTrue(home.texts().contains(
                "No budget is set for August 2022. To set one, open Budget and choose New budget."));
    }

    @Test
    void anEmptyDatabaseShowsHowToImportAndEmptyScreens() {
        try (ScreensFixture e = ScreensFixture.empty(tmp)) {
            Screen home = e.rpc.ask("ui.home").screen();
            assertNull(home.node().get("subtitle"));
            assertEquals("Nothing is imported yet.", home.texts().getFirst());
            assertEquals(List.of("text", "list", "stats"), home.types());
            // With nothing imported the budget of a call that names no month is the clock's.
            Screen budget = e.rpc.ask("screen.budget").screen();
            assertEquals("March 2026", budget.subtitle());
            assertEquals(List.of(), budget.blocks("list"));
            assertNull(budget.action("previous"));
            assertNull(budget.action("next"));
            Screen spending = e.rpc.ask("screen.spending").screen();
            assertEquals(List.of("Nothing is imported yet.", "The report fills in once there are transactions."),
                    spending.texts());
            assertEquals(List.of("open", "range", "by_year"), spending.actionIds());
            // By year it is the clock's year, and its way back is to the year's last month.
            Screen byYear = e.rpc.follow(spending.call("by_year")).screen();
            assertEquals(List.of("2023 – 2026", spending.texts(), List.of("open", "range", "by_month"),
                    "{\"month\":\"2026-12\",\"nav\":\"replace\"}"),
                    List.of(byYear.subtitle(), byYear.texts(), byYear.actionIds(),
                            byYear.call("by_month").get("params").toString()));
        }
    }

    @Test
    void theReportIsTheSpendingOfEachMonthAndItsColumnsAreTheMonthsOfTheBudgetScreen() {
        Map<String, Integer> bySize = Map.of("compact", 3, "regular", 6, "wide", 12);
        for (Map.Entry<String, Integer> size : bySize.entrySet()) {
            YearMonth last = YearMonth.parse("2023-08");
            MonthRange range = new MonthRange(last.minusMonths(size.getValue() - 1), last);
            SpendingReport report = f.budgets.spending(Period.of(last).upTo(size.getValue()));
            Screen screen = f.rpc.as(size.getKey()).ask("screen.spending", month(last)).screen();
            assertEquals("{\"month\":\"2023-08\"}", screen.params().toString());
            assertEquals(Formatters.month(range.first()) + " – August 2023", screen.subtitle());
            assertEquals("A row opens its transactions of August 2023.", screen.status());
            ListView list = screen.list();
            List<String> names = new ArrayList<>(List.of("category"));
            range.months().forEach(m -> names.add("m" + m));
            names.add("total");
            assertEquals(names, list.fields());
            assertEquals("value", list.node().get("fields").get(size.getValue()).get("role").stringValue());

            List<String> expected = new ArrayList<>();
            for (SpendingReport.Group g : report.groups()) {
                expected.add("group " + g.name() + " " + amounts(g.subtotal()));
                g.rows().forEach(r -> expected.add("data " + r.category().id() + " " + amounts(r.amounts())));
            }
            expected.add("data null " + amounts(report.uncategorized()));
            expected.add("total Total " + amounts(report.spending()));
            assertEquals(expected, list.lines().stream().map(l -> l.kind() + " "
                    + (l.kind().equals("data") ? l.category() : l.text("category")) + " " + amounts(l)).toList(),
                    size.getKey());

            // Each column against the budget screen of its month.
            for (YearMonth m : range.months()) {
                Screen budget = budget(f.rpc, m);
                Map<String, Long> column = new LinkedHashMap<>();
                list.lines().forEach(l -> column.put(l.kind().equals("data") && l.category() != null
                        ? "c" + l.category() : l.text("category"), l.cents("m" + m)));
                assertEquals(budget.stat("Uncategorized"), column.get("Uncategorized"), m.toString());
                assertEquals(budget.stat("Spent") + budget.stat("Unbudgeted") + budget.stat("Uncategorized"),
                        column.get("Total"), m.toString());
                List<Line> spent = new ArrayList<>();
                if (budget.listWith("target") != null) {
                    spent.addAll(budget.listWith("target").data());
                }
                if (unbudgeted(budget) != null) {
                    spent.addAll(unbudgeted(budget).data().stream().filter(l -> l.category() != null).toList());
                }
                for (Line l : spent) {
                    assertEquals(l.cents("spent"), column.getOrDefault("c" + l.category(), 0L),
                            m + " " + l.text("category"));
                }
            }
        }
    }

    private static List<Long> amounts(SpendingReport.Line line) {
        List<Long> out = new ArrayList<>(line.byPeriod());
        out.add(line.total());
        return out;
    }

    private static List<Long> amounts(Line line) {
        return line.cells().entrySet().stream().filter(c -> !c.getKey().equals("category"))
                .map(c -> Shown.cents(c.getValue())).toList();
    }

    @Test
    void theReportTakesItsMonthsFromTheCallAndWalksTheWholeLedger() {
        Screen screen = f.rpc.ask("screen.spending").screen();
        assertEquals("{\"month\":\"2025-05\"}", screen.params().toString());
        assertEquals("December 2024 – May 2025", screen.subtitle());
        assertNull(screen.action("next"));

        screen = f.rpc.ask("screen.spending", Params.of("months", 2)).screen();
        assertEquals("{\"months\":2,\"month\":\"2025-05\"}", screen.params().toString());
        assertEquals(4, screen.list().fields().size());
        List<String> walked = new ArrayList<>();
        while (true) {
            walked.add(screen.params().get("month").stringValue());
            assertEquals(2, screen.params().get("months").asInt());
            JsonNode previous = screen.action("previous");
            if (previous == null) {
                break;
            }
            Shown result = f.rpc.follow(previous.get("call"));
            assertEquals("replace", result.nav());
            screen = result.screen();
        }
        MonthRange span = f.budgets.span().orElseThrow();
        assertEquals(span.months().reversed().stream().map(YearMonth::toString).toList(), walked);
        assertEquals("May 2022 – June 2022", screen.subtitle());
        assertEquals("2022-07", f.rpc.follow(screen.call("next")).screen().params().get("month").stringValue());
    }

    @Test
    void transfersAndExcludedAmountsAreOnlyInTheirOwnRows() {
        // The month's card payments are no transfers (03 §5), so a debit of checking is made one by hand.
        try (ScreensFixture e = ScreensFixture.samples(tmp)) {
            e.decisions.setCategory(e.text("SELECT key AS v FROM txn_current WHERE account_id = 'bofa-checking' "
                    + "AND date = '2024-08-05' AND description LIKE 'SEHIDEROL%'"), e.category("Account Transfers"));
            Map<Long, Category> categories = e.categories.all().stream()
                    .collect(Collectors.toMap(Category::id, c -> c));
            Screen budget = budget(e.rpc, AUGUST);
            Screen report = e.rpc.ask("screen.spending", Params.of("months", 3).with(month(AUGUST))).screen();
            Screen home = Rpc.of(e.at("2024-08-20T15:00:00Z")).ask("ui.home").screen();
            MonthView view = e.budgets.month(AUGUST);
            assertTrue(view.transfers() != 0 && view.excluded() != 0, "the month has both");

            Map<String, ListView> lists = Map.of("budgets", budget.listWith("target"),
                    "not budgeted", unbudgeted(budget), "report", report.lists().get(0),
                    "dashboard", home.listWith("remaining"));
            lists.forEach((where, list) -> {
                assertFalse(list.data().isEmpty(), where);
                for (Line row : list.data()) {
                    assertTrue(row.category() == null || categories.get(row.category()).kind().counts(),
                            where + ": " + row.text("category"));
                }
            });
            // The totals that count hold nothing of them: they are the service's, which leaves them out.
            MonthView.Summary s = view.summary();
            assertEquals(List.of(s.spent(), s.unbudgeted(), s.uncategorized()),
                    List.of(budget.stat("Spent"), budget.stat("Unbudgeted"), budget.stat("Uncategorized")));
            assertEquals(List.of(notCounted(Kind.TRANSFER, view.transfers()),
                    notCounted(Kind.EXCLUDED, view.excluded())), budget.listWith("amount").lines().stream()
                            .map(l -> l.text("category") + " " + l.cents("amount")).toList());
            List<Line> apart = report.lists().get(1).lines();
            SpendingReport three = e.budgets.spending(Period.of(AUGUST).upTo(3));
            assertEquals(List.of(Labels.notCounted(Kind.TRANSFER) + " " + amounts(three.transfers()),
                    Labels.notCounted(Kind.EXCLUDED) + " " + amounts(three.excluded())),
                    apart.stream().map(l -> l.text("category") + " " + amounts(l)).toList());
            assertEquals(view.transfers(), apart.getFirst().cents("m" + AUGUST));
        }
    }

    @Test
    void aRowOpensTheTransactionsBehindItsAmount() {
        Rpc march = Rpc.of(f.at(IN_MARCH));
        int opened = 0;
        for (YearMonth month : List.of(MARCH, AUGUST)) {
            Screen budget = budget(f.rpc, month);
            for (Line row : budget.listWith("target").data()) {
                long total = opened(f.rpc, budget, row);
                assertEquals(row.cents("spent"), -total, month + " " + row.text("category"));
                assertEquals(behind(f, row, month), total);
                opened++;
            }
            for (Line row : unbudgeted(budget).data()) {
                long total = opened(f.rpc, budget, row);
                assertEquals(row.cents("spent"), -total, month + " " + row.text("category"));
                assertEquals(behind(f, row, month), total);
                opened++;
            }
            // March has nothing that is not counted: its card payments are in no list of a budget or a report.
            // A line of what is not counted opens the whole month, which totals its kind under the same name.
            for (Line row : rows(budget.listWith("amount"))) {
                Screen whole = f.rpc.follow(budget.call("open"), row.ref()).screen();
                assertEquals(Params.month(month).with("sort", "date").toString(), whole.params().toString());
                assertEquals(row.cents("amount"), whole.totals().get(row.text("category")), month.toString());
                opened++;
            }
            Screen report = f.rpc.ask("screen.spending", Params.of("months", 4).with(month(month))).screen();
            for (Line row : report.lists().get(0).data()) {
                assertEquals(row.cents("m" + month), -opened(f.rpc, report, row),
                        "report " + month + " " + row.text("category"));
                opened++;
            }
            for (Line row : rows(report.lists().size() > 1 ? report.lists().get(1) : null)) {
                assertEquals(row.cents("m" + month), f.rpc.follow(report.call("open"), row.ref()).screen().totals()
                        .get(row.text("category")), "report " + month + " " + row.text("category"));
                opened++;
            }
        }
        Screen home = march.ask("ui.home").screen();
        for (Line row : home.listWith("remaining").data()) {
            assertEquals(row.cents("spent"), -opened(march, home, row), row.text("category"));
            opened++;
        }
        assertTrue(opened > 20, "rows of every list were opened");

        // The uncategorised row opens the uncategorised transactions of its month, and an account of the
        // dashboard its transactions of the dashboard's month, also when it has none there.
        Screen budget = budget(f.rpc, MARCH);
        Line none = unbudgeted(budget).data().getLast();
        assertEquals(Params.month(MARCH).with("uncategorized", true, "sort", "date").toString(),
                f.rpc.follow(budget.call("open"), none.ref()).screen().params().toString());
        Line account = home.listWith("account").data().get(1);
        Screen card = march.follow(home.call("open"), account.ref()).screen();
        assertEquals(List.of(Params.month(MARCH).with("account", "citi-card", "sort", "date").toString(),
                "0 transactions, newest first"), List.of(card.params().toString(), card.status()));
    }

    @Test
    void theMonthsOfTheBudgetWalkFromTheFirstTransactionToTheClocksMonth() {
        Screen screen = budget(f.rpc, YearMonth.parse("2026-03"));
        assertEquals("March 2026", screen.subtitle());
        assertNull(screen.action("next"));
        int steps = 0;
        while (screen.action("previous") != null) {
            Shown result = f.rpc.follow(screen.call("previous"));
            assertEquals("replace", result.nav());
            screen = result.screen();
            assertFalse(screen.params().has("nav"));
            steps++;
        }
        assertEquals("June 2022", screen.subtitle());
        assertEquals(new MonthRange(YearMonth.parse("2022-06"), YearMonth.parse("2026-03")).months().size() - 1, steps);
        assertEquals("July 2022", f.rpc.follow(screen.call("next")).screen().subtitle());
    }

    @Test
    void theFormOpensOnTheBudgetInForceWithTheLastThreeMonthsAsGuidance() {
        Screen budget = budget(f.rpc, MARCH);
        Map<String, Line> rows = budget.listWith("target").data().stream()
                .collect(Collectors.toMap(l -> l.text("category"), l -> l));
        JsonNode set = budget.call("set");

        Form form = f.rpc.follow(set, rows.get("Groceries").ref()).form();
        assertEquals("Budget for Groceries", form.title());
        assertEquals(List.of("amount", "per", "month", "until", "keeps", "end"), form.fields());
        assertEquals(List.of("money", "choice", "month", "month", "choice", "toggle"),
                form.fields().stream().map(name -> form.field(name).get("type").stringValue()).toList());
        assertEquals("{\"amount\":\"250.00\",\"per\":\"month\",\"month\":\"2023-03\",\"until\":\"\","
                + "\"keeps\":\"always\",\"end\":false}", form.values().toString());
        assertEquals(List.of(true, false), Stream.of("month", "until")
                .map(name -> form.field(name).get("required").asBoolean()).toList());
        assertEquals(List.of("month", "year"), form.options("per"));
        assertEquals(List.of("Month", "Year"), form.labels("per"));
        assertEquals(List.of("month", "year", "always"), form.options("keeps"));
        assertEquals(List.of("No: each month it goes back to discretionary", "Until the end of the year", "For good"),
                form.labels("keeps"));
        SpendingReport recent = f.budgets.spending(Period.of(MARCH.minusMonths(1)).upTo(3));
        String spent = recent.groups().stream().flatMap(g -> g.rows().stream())
                .filter(r -> r.category().name().equals("Groceries")).findFirst().orElseThrow().amounts().byPeriod()
                .stream()
                .map(Formatters::money).collect(Collectors.joining(", "));
        assertEquals(List.of("Now $250.00 a month since January 2023. " + KEPT_FOR_GOOD,
                "Spent in Dec 2022, Jan 2023, Feb 2023: " + spent + ".",
                BudgetForms.HOLDS + " Earlier months keep the budget they had.",
                BudgetForms.UNTIL_HOLDS,
                "What is left is what a month does not spend of its budget, or overspends.",
                "End the budget: the category has none from the month given."), form.lines());
        assertEquals("{\"method\":\"budget.set\",\"params\":{\"month\":\"2023-03\",\"ref\":{\"category\":"
                + f.category("Groceries") + "}}}", form.submit().toString());

        // An archived category takes no new budget: its form opens on ending the one it has.
        Form archived = f.rpc.follow(set, rows.get("Film Club (archived)").ref()).form();
        assertEquals(true, archived.value("end").asBoolean());
        assertTrue(archived.lines().stream()
                .anyMatch("Film Club is archived: its budget can be ended, not changed."::equals));

        // Without a row the category is chosen among the expense categories without a budget that month.
        Form chosen = f.rpc.follow(budget.call("new")).form();
        assertEquals("New budget", chosen.title());
        assertEquals(List.of("category", "amount", "per", "month", "until", "keeps"), chosen.fields());
        List<String> offered = chosen.options("category");
        List<Long> budgeted = rows.values().stream().map(Line::category).toList();
        assertEquals(f.categories.choices().stream().filter(c -> c.kind().counts() && !budgeted.contains(c.id()))
                .filter(c -> c.kind() == CategoryKind.EXPENSE)
                .map(c -> Long.toString(c.id())).toList(), offered);
        assertFalse(offered.contains(Long.toString(f.category("Film Club"))));
        // The row of what has no category has no category to budget, so it opens the same choice.
        Line none = unbudgeted(budget).data().getLast();
        assertEquals(chosen, f.rpc.follow(set, none.ref()).form());
    }

    @Test
    void whatTheServiceRefusesIsAnErrorOnTheFieldAndChangesNothing() {
        long logged = f.count(LOGGED);
        Screen budget = budget(f.rpc, MARCH);
        Map<String, Line> rows = budget.listWith("target").data().stream()
                .collect(Collectors.toMap(l -> l.text("category"), l -> l));
        JsonNode fixed = f.rpc.follow(budget.call("set"), rows.get("Groceries").ref()).form().submit();
        JsonNode club = f.rpc.follow(budget.call("set"), rows.get("Film Club (archived)").ref()).form().submit();
        JsonNode choosing = f.rpc.follow(budget.call("new")).form().submit();

        Shown negative = f.rpc.submit(fixed, values(null, "-5.00", "2023-03", Keeps.ALWAYS, false));
        assertEquals("none", negative.nav());
        assertEquals(Map.of("amount", "A budget cannot be less than zero."), negative.form().errors());
        assertEquals("-5.00", negative.form().value("amount").stringValue());
        assertEquals(Map.of("amount", "“Film Club” is archived and takes no new budget."),
                f.rpc.submit(club, values(null, "25", "2023-04", Keeps.MONTH, false)).form().errors());
        assertEquals(Map.of("category",
                "Only an expense category can have a budget, and “Account Transfers” is not one."),
                f.rpc.submit(choosing, values(Long.toString(f.category("Account Transfers")), "100.00", "2023-03",
                        Keeps.MONTH, false)).form().errors());
        assertEquals(Map.of("category", "“Film Club” is archived and takes no new budget."),
                f.rpc.submit(choosing, values(Long.toString(f.category("Film Club")), "100.00", "2023-03",
                        Keeps.MONTH, false)).form().errors());
        Form nothing = f.rpc.submit(choosing, values("", " ", "soon", Keeps.MONTH, false)).form();
        assertEquals(Map.of("category", "Choose a category.", "amount", "Type an amount, such as 250.00.", "month",
                "Type a month as YYYY-MM, such as 2026-03."), nothing.errors());
        assertEquals(Map.of("amount", "A budget cannot be less than zero."), f.rpc.submit(fixed,
                values(null, "-0.01", "2023-03", Keeps.ALWAYS, false).with("per", "year")).form().errors());
        assertEquals(Map.of("amount", "Type an amount such as 250.00 or 250."),
                f.rpc.submit(fixed, values(null, "12.5", "2023-03", Keeps.ALWAYS, false)).form().errors());
        // What Groceries' last change says already: one from an earlier month would replace it.
        assertEquals("Nothing changed.",
                f.rpc.submit(fixed, values(null, "300", "2023-05", Keeps.ALWAYS, false)).said());
        assertEquals("Nothing changed.",
                f.rpc.submit(fixed, values(null, "3600", "2023-05", Keeps.ALWAYS, false).with("per", "year")).said());
        JsonNode badKeeps = f.rpc.error("budget.set", Params.from(fixed.get("params"))
                .with("values", values(null, "250", "2023-01", Keeps.ALWAYS, false).with("keeps", "forever")));
        assertEquals(-32602, badKeeps.get("code").asInt());
        assertEquals(logged, f.count(LOGGED));

        JsonNode notExpense = f.rpc.error("budget.form",
                Params.of("ref", Params.of("category", f.category("Account Transfers"), "month", "2023-03")));
        assertEquals("Account Transfers is not an expense category, so it takes no budget.",
                notExpense.get("message").stringValue());
    }

    @Test
    void settingChangingAndEndingABudgetChangesTheNextScreenAndIsLogged() {
        try (ScreensFixture e = ScreensFixture.samples(tmp)) {
            YearMonth august = YearMonth.parse("2022-08");
            long groceries = e.category("Groceries");
            long logged = e.count(LOGGED);
            Screen before = budget(e.rpc, august);
            Line row = unbudgeted(before).data().stream().filter(l -> l.category() == groceries).findFirst()
                    .orElseThrow();
            long spent = row.cents("spent");

            // Set: the category had no budget in the month. Its changes of 2023 started later and are replaced.
            Form form = e.rpc.follow(before.call("set"), row.ref()).form();
            assertEquals("No budget in August 2022.", form.lines().getFirst());
            assertEquals("{\"amount\":\"\",\"per\":\"month\",\"month\":\"2022-08\",\"until\":\"\","
                    + "\"keeps\":\"month\",\"end\":false}", form.values().toString());
            assertEquals("Groceries: $100.00 a month from August 2022. It replaces the changes from January 2023 "
                    + "and May 2023. " + KEPT_FOR_GOOD,
                    e.rpc.submit(form.submit(), values(null, "100", "2022-08", Keeps.ALWAYS, false)).said());
            assertEquals(List.of(new BudgetRow(groceries, august, 10000L, Keeps.ALWAYS)), e.budgets.budgets(groceries));
            assertEquals(logged + 3, e.count(LOGGED), "the row written and the two removed");
            Screen set = e.rpc.follow(before.source()).screen();
            Line budgeted = set.listWith("target").data().getFirst();
            assertEquals(List.of(groceries, 10000L, 0L, 10000L, spent, 10000 - spent), List.of(budgeted.category(),
                    budgeted.cents("target"), budgeted.cents("carry_in"), budgeted.cents("available"),
                    budgeted.cents("spent"), budgeted.cents("remaining")));
            assertEquals(figures(e.budgets.month(august).summary().budgets()),
                    figures(set.listWith("target").lines().getLast()));
            assertEquals(10000, set.stat("Budgeted"));
            assertTrue(unbudgeted(set).data().stream().noneMatch(l -> Long.valueOf(groceries).equals(l.category())));
            assertTrue(spent > 10000, "the month spends more than the budget set");
            assertEquals("1 budget, 1 overspent", set.status());

            // Change from September: August keeps what it had.
            form = e.rpc.follow(set.call("set"), budgeted.ref()).form();
            assertEquals("Now $100.00 a month since August 2022. " + KEPT_FOR_GOOD, form.lines().getFirst());
            assertEquals("Groceries: $120.00 a month from September 2022. " + NOT_KEPT,
                    e.rpc.submit(form.submit(), values(null, "120.00", "2022-09", Keeps.MONTH, false)).said());
            assertEquals(logged + 4, e.count(LOGGED));
            assertEquals(10000, budget(e.rpc, august).stat("Budgeted"));
            Screen september = budget(e.rpc, august.plusMonths(1));
            assertEquals(12000, september.stat("Budgeted"));
            assertFalse(september.listWith("target").has("carry_in"), "no budget of the month rolls over");

            // End from October: the category is spent in without a budget again.
            assertEquals("Groceries has no budget from October 2022.",
                    e.rpc.submit(form.submit(), values(null, "", "2022-10", Keeps.MONTH, true)).said());
            assertEquals(logged + 5, e.count(LOGGED));
            Screen october = budget(e.rpc, august.plusMonths(2));
            assertNull(october.listWith("target"));
            assertTrue(unbudgeted(october).data().stream()
                    .anyMatch(l -> Long.valueOf(groceries).equals(l.category())));
            assertEquals(12000, budget(e.rpc, august.plusMonths(1)).stat("Budgeted"));
            assertEquals("Nothing changed.",
                    e.rpc.submit(form.submit(), values(null, "", "2022-11", Keeps.MONTH, true)).said());
            assertEquals(logged + 5, e.count(LOGGED));
            assertEquals(Logged.budget(null, BudgetRow.end(groceries, YearMonth.parse("2022-10"))), logged(e));
            // Ended from September, the end that started in October is replaced.
            assertEquals("Groceries has no budget from September 2022. It replaces the change from October 2022.",
                    e.rpc.submit(form.submit(), values(null, "", "2022-09", Keeps.MONTH, true)).said());
            assertEquals(List.of(new BudgetRow(groceries, august, 10000L, Keeps.ALWAYS),
                    BudgetRow.end(groceries, august.plusMonths(1))), e.budgets.budgets(groceries));

            // A budget for a category chosen in the form, and the dashboard of that month.
            Form chosen = e.rpc.follow(set.call("new")).form();
            assertEquals("{\"method\":\"budget.set\",\"params\":{\"month\":\"2022-08\"}}",
                    chosen.submit().toString());
            assertEquals("Dining Out: $50.00 a month from August 2022. It replaces the changes from January 2023 "
                    + "and June 2023. " + NOT_KEPT, e.rpc.submit(chosen.submit(),
                    values(Long.toString(e.category("Dining Out")), "50.00", "2022-08", Keeps.MONTH, false)).said());

            // An amount for the year is kept as a twelfth of it, to the nearest cent, and both are said.
            long health = e.category("Health");
            assertEquals("Health: $1,000.00 a year, $83.33 a month, from August 2022. It keeps what is left until "
                    + "the end of the year.", e.rpc.submit(chosen.submit(),
                            values(Long.toString(health), "1000", "2022-08", Keeps.YEAR, false).with("per", "year"))
                    .said());
            assertEquals(List.of(new BudgetRow(health, august, 8333L, Keeps.YEAR)), e.budgets.budgets(health));
            e.budgets.endBudget(health, august);
            Screen home = Rpc.of(e.at("2022-08-20T15:00:00Z")).ask("ui.home").screen();
            assertEquals(List.of("Dining Out", "Groceries"), home.listWith("remaining").column("category"));
            assertEquals(15000, home.stat("Budgeted"));
            assertEquals(e.budgets.month(august).summary().remaining(), home.stat("Left"));
        }
    }

    /**
     * A change with an Until month (03 §4.2) holds from its month to that one, and the month after has what
     * it had, in the figures of each month's screen. What cannot be is an error on that field.
     */
    @Test
    void untilAMonthAChangeHoldsToItAndWhatCannotBeIsRefusedAtTheField() {
        try (ScreensFixture e = ScreensFixture.samples(tmp)) {
            long groceries = e.category("Groceries");
            long logged = e.count(LOGGED);
            Function<YearMonth, List<Long>> budgeted = month -> {
                Line row = budget(e.rpc, month).listWith("target").row("c" + groceries);
                return row == null ? List.of() : List.of(row.cents("target"));
            };
            Screen march = budget(e.rpc, MARCH);
            Form form = e.rpc.follow(march.call("set"), march.listWith("target").row("c" + groceries).ref()).form();
            // Groceries are 250.00 from January 2023 and 300.00 from May, each kept for good.
            Params typed = values(null, "275", "2023-04", Keeps.MONTH, false);

            assertEquals(Map.of("until", BudgetForms.UNTIL_BEFORE),
                    e.rpc.submit(form.submit(), typed.with("until", "2023-03")).form().errors());
            Form bad = e.rpc.submit(form.submit(), typed.with("until", " June ")).form();
            assertEquals(List.of(Map.of("until", BudgetForms.BAD_MONTH), "June"),
                    List.of(bad.errors(), bad.value("until").stringValue()));
            assertEquals(logged, e.count(LOGGED));

            assertEquals("Groceries: $275.00 a month from April 2023 to May 2023. " + NOT_KEPT
                    + " June 2023 is as it was.", e.rpc.submit(form.submit(), typed.with("until", "2023-05")).said());
            assertEquals(List.of(List.of(25000L), List.of(27500L), List.of(27500L), List.of(30000L)),
                    Stream.of(0, 1, 2, 3).map(n -> budgeted.apply(MARCH.plusMonths(n))).toList());
            assertEquals(new BudgetRow(groceries, YearMonth.parse("2023-06"), 30000L, Keeps.ALWAYS),
                    e.budgets.budgets(groceries).getLast(), "what May made of June, June has");
            assertEquals("Groceries has no budget in May 2023. June 2023 is as it was.",
                    e.rpc.submit(form.submit(), values(null, "", "2023-05", Keeps.MONTH, true).with("until", "2023-05"))
                            .said());
            assertEquals(List.of(List.of(27500L), List.of(), List.of(30000L)),
                    Stream.of(1, 2, 3).map(n -> budgeted.apply(MARCH.plusMonths(n))).toList());

            // The total: 240,000.00 a month from January 2025 in the samples.
            Form total = e.rpc.follow(budget(e.rpc, PLANNED).call("total")).form();
            logged = e.count(LOGGED);
            assertEquals(Map.of("until", BudgetForms.UNTIL_BEFORE), e.rpc.submit(total.submit(),
                    total("1000", "month", "2025-03").with("until", "2025-02")).form().errors());
            assertEquals(Map.of("until", BudgetForms.UNTIL_REMOVES), e.rpc.submit(total.submit(),
                    total("", "month", "2025-01").with("until", "2025-02", "remove", true)).form().errors());
            assertEquals(Map.of("until", "2024-12, the month after, has no total to go back to. Set the total "
                    + "from 2024-12 first."), e.rpc.submit(total.submit(),
                            total("1000", "month", "2024-10").with("until", "2024-11")).form().errors());
            assertEquals(logged, e.count(LOGGED));
            assertEquals("The total is $12,000.00 a year, $1,000.00 a month, from March 2025 to April 2025. "
                    + "May 2025 is as it was.",
                    e.rpc.submit(total.submit(), total("12000", "year", "2025-03").with("until", "2025-04")).said());
            assertEquals(List.of(ScreensFixture.TOTAL, 100000L, 100000L, ScreensFixture.TOTAL), Stream.of(-1, 0, 1, 2)
                    .map(n -> budget(e.rpc, PLANNED.plusMonths(n)).stat("Total")).toList());
        }
    }

    @Test
    void theDashboardSendsAsManyBudgetsAsTheSizeTakes() {
        try (ScreensFixture e = ScreensFixture.samples(tmp)) {
            List<Category> expense = e.categories.choices().stream()
                    .filter(c -> c.kind() == CategoryKind.EXPENSE).limit(13).toList();
            expense.forEach(c -> e.budgets.setBudget(c.id(), MARCH, 1000 * c.id(), Keeps.MONTH));
            Rpc march = Rpc.of(e.at(IN_MARCH));
            int all = (int) e.budgets.month(MARCH).groups().stream().mapToLong(g -> g.lines().size()).sum();
            assertEquals(15, all);
            for (Map.Entry<String, Integer> size : Map.of("compact", 5, "regular", 8, "wide", 12).entrySet()) {
                Screen home = march.as(size.getKey()).ask("ui.home").screen();
                List<Line> rows = home.listWith("remaining").data();
                assertEquals(size.getValue(), rows.size(), size.getKey());
                assertEquals(e.budgets.month(MARCH).groups().stream().flatMap(g -> g.lines().stream())
                        .map(l -> l.figures().remaining()).sorted().limit(size.getValue()).toList(),
                        rows.stream().map(r -> r.cents("remaining")).toList());
                assertTrue(home.texts().contains("The first " + size.getValue() + " of 15 budgets. Budget shows them "
                        + "all."), size.getKey());
                assertEquals(e.budgets.month(MARCH).summary().budgeted(), home.stat("Budgeted"));

                // Of the quarter that ends with March as many, and the headline is still of them all.
                Params quarter = Params.of(new Period(LocalDate.parse("2023-01-01"), MARCH.atEndOfMonth()));
                Screen over = march.as(size.getKey()).ask("ui.home", quarter).screen();
                assertEquals(List.of(size.getValue(), true, march.ask("screen.spending", quarter).screen().list()
                        .data().stream().filter(l -> !l.text("target").isEmpty()).mapToLong(l -> l.cents("target"))
                        .sum()), List.of(over.listWith("remaining").data().size(), over.texts().contains("The first "
                                + size.getValue() + " of 15 budgets. Spending shows them all."),
                                over.stat("Budgeted")), size.getKey());
            }
        }
    }

    @Test
    void theAccountsScreenListsEveryAccountWithItsFreshness() {
        AccountList list = f.browse.accounts();
        assertEquals(List.of("bofa-checking", "citi-card", "robinhood-card", "apple-card", "citi-card-2",
                "old-savings"), list.accounts().stream().map(AccountSummary::id).toList());
        assertEquals(List.of(false), list.accounts().stream().filter(a -> a.id().equals("old-savings"))
                .map(AccountSummary::active).toList());
        assertEquals(List.of(0, 0, 0, 1, 0, 0), list.accounts().stream().map(AccountSummary::attention).toList());
        assertEquals(2, list.unassigned());
        assertEquals(f.browse.overview().needingAttention(),
                list.unassigned() + list.accounts().stream().mapToInt(AccountSummary::attention).sum());
        assertEquals(list.accounts().subList(0, 5), f.browse.overview().accounts(),
                "the overview leaves out an account that is no longer configured and holds nothing");

        Rpc later = Rpc.of(f.at("2026-12-03T15:00:00Z"));
        Screen screen = later.ask("screen.accounts").screen();
        List<Line> rows = screen.list().data();
        assertEquals(list.accounts().stream().map(a -> a.id() + " " + a.transactions() + " " + a.formatId()).toList(),
                rows.stream().map(r -> r.id() + " " + r.number("transactions") + " " + r.text("format")).toList());
        Line checking = rows.getFirst();
        assertEquals(List.of("BofA Checking", "Checking", "17 days ago", "", "Jun 11, 2024 – May 9, 2025",
                "Nov 16, 2026, 9:00 AM"), List.of(checking.text("account"), checking.text("type"),
                checking.text("imported"), checking.text("attention"), checking.text("dates"),
                checking.text("last_import")));
        assertEquals(List.of("1 file needs attention", "warn"),
                List.of(rows.get(3).text("attention"), rows.get(3).style("attention")));
        Line closed = rows.getLast();
        assertEquals(List.of("Old Savings (inactive)", "Savings", "Never"),
                List.of(closed.text("account"), closed.text("type"), closed.text("imported")));
        closed.cells().keySet().forEach(name -> assertTrue(closed.text(name).isEmpty()
                || closed.style(name).equals("muted"), name));
        assertEquals("6 accounts, 1 inactive", screen.status());
        assertEquals("2 files need attention and belong to no account. Imports lists them.", screen.texts().getFirst());
        assertEquals(Params.month("2025-01").with("account", "apple-card", "sort", "date").toString(),
                later.follow(screen.call("open"), rows.get(3).ref()).screen().params().toString());
        assertNotNull(screen.action("imports"));
        // A clock before the imports reads them as of today rather than as days to come.
        assertEquals("today", f.rpc.ask("screen.accounts").screen().list().data().getFirst().text("imported"));
    }
}
