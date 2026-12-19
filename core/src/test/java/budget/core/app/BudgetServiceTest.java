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
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import budget.core.budget.Ahead;
import budget.core.budget.BudgetFigures;
import budget.core.budget.BudgetRow;
import budget.core.budget.Keeps;
import budget.core.budget.MonthRange;
import budget.core.budget.MonthView;
import budget.core.budget.Period;
import budget.core.budget.Plan;
import budget.core.budget.PlanTotal;
import budget.core.budget.SpendingReport;
import budget.core.classify.CategoryKind;
import budget.core.classify.CategorySpec;
import budget.core.model.DomainException;
import budget.core.model.Money;
import budget.core.store.ChangeEntry;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Budgets and reports over an invented ledger. Rules put GROCER in Groceries, CAFE in Dining Out, RENT in
 * Housing, AUTOPAY in Card Payments (a transfer) and CLINIC in Reimbursed (excluded).
 * Groceries follow the worked example of 03 §4: 350, 480 and 300 against 400 that keeps what a month leaves.
 */
class BudgetServiceTest {
    private static final YearMonth JAN = YearMonth.of(2026, 1);
    private static final YearMonth FEB = YearMonth.of(2026, 2);
    private static final YearMonth MAR = YearMonth.of(2026, 3);
    private static final YearMonth APR = YearMonth.of(2026, 4);
    private static final MonthRange JAN_TO_APR = new MonthRange(JAN, APR);
    private static final List<Period> FOUR_MONTHS = Period.of(APR).upTo(4);

    private static final byte[] HISTORY = citi(
            "Cleared,04/06/2026,CAFE REFUND,,-12.00",
            "Cleared,03/18/2026,GIFT,,-45.00",
            "Cleared,03/10/2026,CLINIC REFUND,,-200.00",
            "Cleared,03/04/2026,GROCER MAR,300.00,",
            "Cleared,03/02/2026,RENT MAR,1500.00,",
            "Cleared,02/20/2026,CAFE FEB,25.00,",
            "Cleared,02/02/2026,RENT FEB,1500.00,",
            "Cleared,02/01/2026,GROCER FEB,480.00,",
            "Cleared,01/31/2026,GROCER JAN B,50.00,",
            "Cleared,01/30/2026,BOOKS,30.00,",
            "Cleared,01/28/2026,CLINIC,200.00,",
            "Cleared,01/25/2026,AUTOPAY,,-900.00",
            "Cleared,01/10/2026,CAFE JAN,40.00,",
            "Cleared,01/05/2026,GROCER JAN A,300.00,",
            "Cleared,01/02/2026,RENT JAN,1500.00,");

    @TempDir
    Path home;

    Pipeline p;
    long groceries;
    long dining;
    long housing;
    long payments;
    long reimbursed;

    /**
     * The card, and five categories with a rule for each, made once for the class. The categories are the
     * test's own, in the groups its figures are worked out for, and not the default list.
     */
    private static final Pipeline.Built RULED = new Pipeline.Built("budget-service", p -> {
        p.citiCard();
        ruled(p, new CategorySpec("Groceries", "Food", CategoryKind.EXPENSE, 0), "grocer");
        ruled(p, new CategorySpec("Dining Out", "Food", CategoryKind.EXPENSE, 1), "cafe");
        ruled(p, new CategorySpec("Housing", "Home", CategoryKind.EXPENSE, 0), "rent");
        ruled(p, new CategorySpec("Card Payments", "Transfers", CategoryKind.TRANSFER, 0), "autopay");
        ruled(p, new CategorySpec("Reimbursed", "Excluded", CategoryKind.EXCLUDED, 0), "clinic");
    });

    private static void ruled(Pipeline p, CategorySpec category, String described) {
        p.rules.add(rule(p.categories.add(category).id(), null, description(described)));
    }

    @BeforeEach
    void open() {
        p = RULED.copyTo(home);
        groceries = p.category("Groceries");
        dining = p.category("Dining Out");
        housing = p.category("Housing");
        payments = p.category("Card Payments");
        reimbursed = p.category("Reimbursed");
    }

    @AfterEach
    void close() {
        p.close();
    }

    /** The whole invented history, with Groceries at 400 that keeps always and Housing at 1,500 that does not. */
    private void history() {
        p.upload("2026-04-10T20:00:00Z", HISTORY, "history.csv");
        p.budgets.setBudget(groceries, JAN, 40000, Keeps.ALWAYS);
        p.budgets.setBudget(housing, JAN, 150000, Keeps.MONTH);
    }

    private static String money(long cents) {
        return Money.toDecimal(cents);
    }

    /** {@code target carry-in available spent remaining}. */
    private static String figures(BudgetFigures f) {
        return money(f.target()) + " " + money(f.carryIn()) + " " + money(f.available()) + " " + money(f.spent())
                + " " + money(f.remaining());
    }

    /** Each group as {@code name: figures} followed by its categories, indented. */
    private static List<String> budgets(MonthView view) {
        List<String> out = new ArrayList<>();
        for (MonthView.Group g : view.groups()) {
            out.add(g.name() + ": " + figures(g.subtotal()));
            g.lines().forEach(l -> out.add("  " + l.category().name() + " " + figures(l.figures())));
        }
        return out;
    }

    private static List<String> unbudgeted(MonthView view) {
        return view.unbudgeted().stream().map(u -> u.category().name() + " " + money(u.spent())).toList();
    }

    private static String summary(MonthView view) {
        MonthView.Summary s = view.summary();
        return "budgeted " + money(s.budgeted()) + " spent " + money(s.spent()) + " remaining " + money(s.remaining())
                + " unbudgeted " + money(s.unbudgeted()) + " uncategorized " + money(s.uncategorized());
    }

    private static String line(SpendingReport.Line l) {
        return l.byPeriod().stream().map(BudgetServiceTest::money).collect(Collectors.joining(" ")) + " = "
                + money(l.total());
    }

    private static List<String> rows(List<SpendingReport.Row> rows) {
        return rows.stream().map(r -> r.category().name() + " " + line(r.amounts())).toList();
    }

    /** The month's transactions of a category as the list has them, newest first: {@code description total}. */
    private List<String> listed(long categoryId, YearMonth month) {
        return p.browse.transactions(Narrowed.in(Period.of(month)).category(categoryId).query()).stream()
                .map(t -> t.description() + " " + money(t.totalCents())).toList();
    }

    /** Straight from the view: per month, the sum of every amount that is uncategorised or in an expense category. */
    private Map<YearMonth, Long> counted() {
        Map<Long, CategoryKind> kinds = new HashMap<>();
        p.categories.all().forEach(c -> kinds.put(c.id(), c.kind()));
        Map<YearMonth, Long> out = new HashMap<>();
        p.db.read(sql -> sql.query("SELECT a.category_id, substr(t.date, 1, 7) AS month, a.amount_cents "
                + "FROM allocation a JOIN txn_current t ON t.key = a.txn_key", r -> {
                    Long category = r.lngOrNull("category_id");
                    if (category == null || kinds.get(category).counts()) {
                        out.merge(YearMonth.parse(r.str("month")), r.lng("amount_cents"), Long::sum);
                    }
                    return null;
                }));
        return out;
    }

    /** Spending is minus the sum of the counted amounts, in every month. */
    private void assertEveryCentIsCountedOnce() {
        Map<YearMonth, Long> counted = counted();
        for (MonthView view : p.budgets.months(JAN_TO_APR)) {
            assertEquals(-counted.getOrDefault(view.month(), 0L), view.summary().spending(), view.month().toString());
        }
    }

    @Test
    void theMonthViewOfTheWorkedExample() {
        history();
        List<MonthView> views = p.budgets.months(JAN_TO_APR);
        assertEquals(List.of(JAN, FEB, MAR, APR), views.stream().map(MonthView::month).toList());
        views.forEach(v -> assertEquals(v, p.budgets.month(v.month())));
        MonthView jan = views.get(0);
        MonthView feb = views.get(1);
        MonthView mar = views.get(2);
        MonthView apr = views.get(3);

        assertEquals(List.of(
                "Food: 400.00 0.00 400.00 350.00 50.00",
                "  Groceries 400.00 0.00 400.00 350.00 50.00",
                "Home: 1500.00 0.00 1500.00 1500.00 0.00",
                "  Housing 1500.00 0.00 1500.00 1500.00 0.00"), budgets(jan));
        assertEquals(List.of("Dining Out 40.00"), unbudgeted(jan));
        assertEquals("budgeted 1900.00 spent 1850.00 remaining 50.00 unbudgeted 40.00 uncategorized 30.00",
                summary(jan));
        assertEquals("900.00", money(jan.transfers()));
        assertEquals("-200.00", money(jan.excluded()));

        assertEquals(List.of(
                "Food: 400.00 50.00 450.00 480.00 -30.00",
                "  Groceries 400.00 50.00 450.00 480.00 -30.00",
                "Home: 1500.00 0.00 1500.00 1500.00 0.00",
                "  Housing 1500.00 0.00 1500.00 1500.00 0.00"), budgets(feb));
        assertEquals(List.of("Dining Out 25.00"), unbudgeted(feb));
        assertEquals("budgeted 1900.00 spent 1980.00 remaining -30.00 unbudgeted 25.00 uncategorized 0.00",
                summary(feb));
        assertEquals("0.00", money(feb.transfers()));
        assertEquals("0.00", money(feb.excluded()));

        assertEquals(List.of(
                "Food: 400.00 -30.00 370.00 300.00 70.00",
                "  Groceries 400.00 -30.00 370.00 300.00 70.00",
                "Home: 1500.00 0.00 1500.00 1500.00 0.00",
                "  Housing 1500.00 0.00 1500.00 1500.00 0.00"), budgets(mar));
        assertEquals(List.of(), unbudgeted(mar));
        assertEquals("budgeted 1900.00 spent 1800.00 remaining 70.00 unbudgeted 0.00 uncategorized -45.00",
                summary(mar));
        assertEquals("0.00", money(mar.transfers()));
        assertEquals("200.00", money(mar.excluded()));

        assertEquals(List.of(
                "Food: 400.00 70.00 470.00 0.00 470.00",
                "  Groceries 400.00 70.00 470.00 0.00 470.00",
                "Home: 1500.00 0.00 1500.00 0.00 1500.00",
                "  Housing 1500.00 0.00 1500.00 0.00 1500.00"), budgets(apr));
        assertEquals(List.of("Dining Out -12.00"), unbudgeted(apr), "a month with only a refund");
        assertEquals("budgeted 1900.00 spent 0.00 remaining 1970.00 unbudgeted -12.00 uncategorized 0.00",
                summary(apr));
        assertEquals("0.00", money(apr.transfers()));
        assertEquals("0.00", money(apr.excluded()));

        assertEquals(new BudgetRow(groceries, JAN, 40000L, Keeps.ALWAYS), mar.groups().get(0).lines().get(0).budget());
        assertEquals(new BudgetRow(housing, JAN, 150000L, Keeps.MONTH), mar.groups().get(1).lines().get(0).budget());
        assertEveryCentIsCountedOnce();
    }

    /** The history under a plan of 2,500 a month from {@code start}. */
    private void planned(YearMonth start) {
        history();
        assertEquals(new Plan(List.of(new PlanTotal(start, 250000))), p.budgets.setTotal(start, 250000));
    }

    /** The total of each month and the figures of discretionary, or {@code -} for a month before the plan. */
    private List<String> discretionary(MonthRange range) {
        return p.budgets.months(range).stream().map(v -> v.total() == null ? "-"
                : money(v.total()) + ": " + figures(v.discretionary())).toList();
    }

    @Test
    void underAPlanDiscretionaryIsTheTotalLessTheBudgetsAndCarriesWhatNoBudgetKeeps() {
        history();
        MonthRange toMay = new MonthRange(JAN, APR.plusMonths(1));
        List<MonthView> without = p.budgets.months(toMay);
        assertEquals(List.of("-", "-", "-", "-", "-"), discretionary(toMay));
        assertEquals(Plan.NONE, p.budgets.plan());

        assertEquals(new Plan(List.of(new PlanTotal(JAN, 250000))), p.budgets.setTotal(JAN, 250000));
        assertEquals(new Plan(List.of(new PlanTotal(JAN, 250000))), p.budgets.plan());
        List<MonthView> views = p.budgets.months(toMay);
        assertEquals(List.of(
                "2500.00: 600.00 0.00 600.00 70.00 530.00",
                "2500.00: 600.00 530.00 1130.00 25.00 1105.00",
                "2500.00: 600.00 1105.00 1705.00 -45.00 1750.00",
                "2500.00: 600.00 1750.00 2350.00 -12.00 2362.00",
                "2500.00: 600.00 3862.00 4462.00 0.00 4462.00"), discretionary(toMay));
        assertEquals("  Housing 1500.00 0.00 1500.00 0.00 1500.00", budgets(views.get(3)).get(3),
                "what Housing leaves in April is in the carry of discretionary in May");
        assertEquals("  Groceries 400.00 470.00 870.00 0.00 870.00", budgets(views.get(4)).get(1));
        for (int i = 0; i < views.size(); i++) {
            assertEquals(budgets(without.get(i)), budgets(views.get(i)), "a plan from the first budgeted month");
            assertEquals(summary(without.get(i)), summary(views.get(i)));
            assertEquals(views.get(i), p.budgets.month(views.get(i).month()));
        }
        assertEquals(List.of(), p.monthsOffThePlan(toMay));
    }

    /**
     * Looking ahead four months from February with {@code described} spread over {@code months}, beside
     * {@code base}: the usual spending, how much more discretionary has left in February, what the parts take in
     * each month ahead, and how much more is ahead at most and likely by the end of each. The spread is then
     * ended, which gives {@code base} again.
     */
    private String spread(String described, int months, Ahead base) {
        String key = p.key(CITI, described);
        p.decisions.setSpread(key, months);
        Ahead ahead = p.budgets.ahead(FEB, 4);
        List<String> more = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            Ahead.Line with = ahead.months().get(i);
            Ahead.Line without = base.months().get(i);
            more.add(money(with.spread()) + " " + money(with.ahead() - without.ahead()) + " "
                    + money(with.likely() - without.likely()));
        }
        p.decisions.setSpread(key, null);
        assertEquals(base, p.budgets.ahead(FEB, 4));
        return money(ahead.usual().cents()) + ", " + money(ahead.discretionary().remaining()
                - base.discretionary().remaining()) + ", " + String.join(", ", more);
    }

    @Test
    void lookingAheadIsLowerByThePartsThatNoBudgetHoldsAndTheUsualSpendingIsWithoutThem() {
        planned(JAN);
        Ahead base = p.budgets.ahead(FEB, 4);
        assertEquals("70.00, 0.00", money(base.usual().cents()) + ", " + money(base.months().getFirst().spread()));

        // BOOKS has no category: 30.00 as 10.00 on January 30, February 28 and March 30. January spent 20.00
        // less and that part of it is not usual. By the end of March all of it is spent either way.
        assertEquals("40.00, 10.00, 10.00 0.00 30.00, 0.00 0.00 60.00, 0.00 0.00 90.00, 0.00 0.00 120.00",
                spread("BOOKS", 3, base));
        // CAFE JAN is in Dining Out, which has no budget: 40.00 as 10.00 from January to April.
        assertEquals("30.00, 20.00, 10.00 10.00 50.00, 10.00 0.00 80.00, 0.00 0.00 120.00, 0.00 0.00 160.00",
                spread("CAFE JAN", 4, base));
        // GROCER JAN A is in Groceries, which has a budget: its parts are what that budget is taken to spend.
        String nothing = "70.00, 0.00, 0.00 0.00 0.00, 0.00 0.00 0.00, 0.00 0.00 0.00, 0.00 0.00 0.00";
        assertEquals(nothing, spread("GROCER JAN A", 3, base));
        // CLINIC is excluded: it counts for nothing, spread or not.
        assertEquals(nothing, spread("CLINIC", 2, base));
        // The last month with a transaction is by the transactions' own dates.
        p.decisions.setSpread(p.key(CITI, "GROCER MAR"), 12);
        assertEquals(Optional.of(JAN_TO_APR), p.budgets.span());
    }

    @Test
    void aTotalChangedFromALaterMonthLeavesTheEarlierMonthsAndMayBeLessThanTheBudgets() {
        planned(JAN);
        List<MonthView> before = p.budgets.months(JAN_TO_APR);
        p.budgets.setTotal(MAR, 100000);
        assertEquals(before.subList(0, 2), p.budgets.months(new MonthRange(JAN, FEB)));
        assertEquals(List.of(
                "1000.00: -900.00 1105.00 205.00 -45.00 250.00",
                "1000.00: -900.00 250.00 -650.00 -12.00 -638.00"), discretionary(new MonthRange(MAR, APR)));
        assertEquals(List.of(), p.monthsOffThePlan(JAN_TO_APR));
    }

    @Test
    void aCorrectedTransactionInAnOldMonthChangesTheCarryOfEveryLaterMonth() {
        planned(JAN);
        p.decisions.setCategory(p.key(CITI, "CAFE JAN"), reimbursed);
        assertEquals(List.of(
                "2500.00: 600.00 0.00 600.00 30.00 570.00",
                "2500.00: 600.00 570.00 1170.00 25.00 1145.00",
                "2500.00: 600.00 1145.00 1745.00 -45.00 1790.00",
                "2500.00: 600.00 1790.00 2390.00 -12.00 2402.00"), discretionary(JAN_TO_APR));

        p.decisions.setHiddenCount(p.key(CITI, "GROCER JAN B"), 1);
        assertEquals(List.of(
                "  Groceries 400.00 0.00 400.00 300.00 100.00",
                "  Groceries 400.00 100.00 500.00 480.00 20.00",
                "  Groceries 400.00 20.00 420.00 300.00 120.00",
                "  Groceries 400.00 120.00 520.00 0.00 520.00"),
                p.budgets.months(JAN_TO_APR).stream().map(v -> budgets(v).get(1)).toList());
        assertEquals(List.of(
                "2500.00: 600.00 0.00 600.00 30.00 570.00",
                "2500.00: 600.00 570.00 1170.00 25.00 1145.00",
                "2500.00: 600.00 1145.00 1745.00 -45.00 1790.00",
                "2500.00: 600.00 1790.00 2390.00 -12.00 2402.00"), discretionary(JAN_TO_APR),
                "what a budget keeps for good never reaches discretionary");
        assertEquals(List.of(), p.monthsOffThePlan(JAN_TO_APR));
    }

    @Test
    void beforeThePlanBeginsThereIsNoDiscretionaryAndNothingIsCarriedIntoItsFirstMonth() {
        planned(FEB);
        List<MonthView> views = p.budgets.months(JAN_TO_APR);
        assertEquals(List.of(
                "-",
                "2500.00: 600.00 0.00 600.00 25.00 575.00",
                "2500.00: 600.00 575.00 1175.00 -45.00 1220.00",
                "2500.00: 600.00 1220.00 1820.00 -12.00 1832.00"), discretionary(JAN_TO_APR));
        assertEquals(List.of(
                "  Groceries 400.00 0.00 400.00 350.00 50.00",
                "  Groceries 400.00 0.00 400.00 480.00 -80.00",
                "  Groceries 400.00 -80.00 320.00 300.00 20.00",
                "  Groceries 400.00 20.00 420.00 0.00 420.00"), views.stream().map(v -> budgets(v).get(1)).toList());
        assertEquals(List.of(), p.monthsOffThePlan(JAN_TO_APR));
    }

    @Test
    void aTotalIsLoggedAsABudgetEditAndOneThatChangesNothingIsNot() {
        long before = p.count("change_log");
        p.budgets.setTotal(JAN, 250000);
        p.budgets.setTotal(JAN, 250000);
        p.budgets.setTotal(JAN, 0);
        assertEquals(before + 2, p.count("change_log"));
        assertEquals("budget", p.db.read(sql -> sql.one("SELECT kind FROM change_log ORDER BY id DESC LIMIT 1",
                r -> r.str("kind"))).orElseThrow());
        assertEquals("A total cannot be less than zero.", assertThrows(DomainException.class,
                () -> p.budgets.setTotal(JAN, -1)).getMessage());
    }

    @Test
    void theSpendingReportIsExpenseCategoriesByMonthWithTotalsAndItsTotalsAreTheMonthSummaries() {
        history();
        SpendingReport report = p.budgets.spending(FOUR_MONTHS);
        assertEquals(JAN_TO_APR.months().stream().map(Period::of).toList(), report.periods());
        assertEquals(List.of("Food", "Home"), report.groups().stream().map(SpendingReport.Group::name).toList());
        assertEquals(List.of("Groceries 350.00 480.00 300.00 0.00 = 1130.00",
                "Dining Out 40.00 25.00 0.00 -12.00 = 53.00"), rows(report.groups().get(0).rows()));
        assertEquals("390.00 505.00 300.00 -12.00 = 1183.00", line(report.groups().get(0).subtotal()));
        assertEquals(List.of("Housing 1500.00 1500.00 1500.00 0.00 = 4500.00"), rows(report.groups().get(1).rows()));
        assertEquals("1500.00 1500.00 1500.00 0.00 = 4500.00", line(report.groups().get(1).subtotal()));
        assertEquals("30.00 0.00 -45.00 0.00 = -15.00", line(report.uncategorized()));
        assertEquals("1920.00 2005.00 1755.00 -12.00 = 5668.00", line(report.spending()));

        List<MonthView> views = p.budgets.months(JAN_TO_APR);
        assertEquals(views.stream().map(v -> v.summary().spending()).toList(), report.spending().byPeriod());
        assertEquals(views.stream().map(v -> v.summary().uncategorized()).toList(), report.uncategorized().byPeriod());

        assertEquals("900.00 0.00 0.00 0.00 = 900.00", line(report.transfers()));
        assertEquals("-200.00 0.00 200.00 0.00 = 0.00", line(report.excluded()));
        assertEquals(views.stream().map(MonthView::transfers).toList(), report.transfers().byPeriod());
        assertEquals(views.stream().map(MonthView::excluded).toList(), report.excluded().byPeriod());

        SpendingReport february = p.budgets.spending(Period.of(FEB).upTo(1));
        assertEquals(List.of("Groceries 480.00 = 480.00", "Dining Out 25.00 = 25.00"),
                rows(february.groups().get(0).rows()));
        assertEquals("2005.00 = 2005.00", line(february.spending()));
        assertEquals("0.00 = 0.00", line(february.excluded()), "nothing excluded is dated in February");
    }

    @Test
    void transferAndExcludedCategoriesAreInNoBudgetNoSpendingAndNoMatrix() {
        history();
        p.decisions.setCategory(p.key(CITI, "RENT FEB"), payments);
        p.decisions.setCategory(p.key(CITI, "CAFE FEB"), reimbursed);

        MonthView feb = p.budgets.month(FEB);
        assertEquals("budgeted 1900.00 spent 480.00 remaining 1470.00 unbudgeted 0.00 uncategorized 0.00",
                summary(feb));
        assertEquals("-1500.00", money(feb.transfers()));
        assertEquals("-25.00", money(feb.excluded()));

        SpendingReport report = p.budgets.spending(FOUR_MONTHS);
        List<String> named = new ArrayList<>();
        report.groups().forEach(g -> g.rows().forEach(r -> named.add(r.category().name())));
        assertEquals(List.of("Groceries", "Dining Out", "Housing"), named);
        assertEquals("1920.00 480.00 1755.00 -12.00 = 4143.00", line(report.spending()));
        assertEveryCentIsCountedOnce();

        assertEquals("Only an expense category can have a budget, and “Card Payments” is not one.",
                assertThrows(DomainException.class, () -> p.budgets.setBudget(payments, JAN, 1000, Keeps.MONTH))
                        .getMessage());
    }

    @Test
    void aCorrectionToAnOldTransactionChangesEveryLaterCarry() {
        history();
        p.decisions.setCategory(p.key(CITI, "GROCER JAN A"), dining);

        List<MonthView> views = p.budgets.months(JAN_TO_APR);
        assertEquals(List.of("  Groceries 400.00 0.00 400.00 50.00 350.00",
                "  Groceries 400.00 350.00 750.00 480.00 270.00",
                "  Groceries 400.00 270.00 670.00 300.00 370.00",
                "  Groceries 400.00 370.00 770.00 0.00 770.00"),
                views.stream().map(v -> budgets(v).get(1)).toList());
        assertEquals(List.of("Dining Out 340.00"), unbudgeted(views.get(0)));
        assertEveryCentIsCountedOnce();
    }

    @Test
    void anAmountLandsWhereItsCategorysKindSaysAndACardsUncategorisedCreditReducesUncategorisedSpending() {
        history();
        assertEquals("budgeted 1900.00 spent 1800.00 remaining 70.00 unbudgeted 0.00 uncategorized -45.00",
                summary(p.budgets.month(MAR)));

        String gift = p.key(CITI, "GIFT");
        p.decisions.setCategory(gift, groceries);
        assertEquals("budgeted 1900.00 spent 1755.00 remaining 115.00 unbudgeted 0.00 uncategorized 0.00",
                summary(p.budgets.month(MAR)), "a credit in an expense category is a refund");
        assertEveryCentIsCountedOnce();

        p.decisions.setCategory(gift, payments);
        assertEquals("budgeted 1900.00 spent 1800.00 remaining 70.00 unbudgeted 0.00 uncategorized 0.00",
                summary(p.budgets.month(MAR)), "in a transfer category it counts for nothing");

        p.decisions.setCategory(p.key(CITI, "BOOKS"), payments);
        assertEquals("budgeted 1900.00 spent 1850.00 remaining 50.00 unbudgeted 40.00 uncategorized 0.00",
                summary(p.budgets.month(JAN)), "a debit in a transfer category");
        assertEveryCentIsCountedOnce();
    }

    @Test
    void pendingCountsACountContributesItsTotalAndHiddenCopiesDoNot() {
        YearMonth may = YearMonth.of(2026, 5);
        p.upload("2026-05-10T20:00:00Z", citi(
                "Pending,05/09/2026,GROCER PENDING,20.00,",
                "Cleared,05/08/2026,CAFE TWICE,14.25,",
                "Cleared,05/08/2026,CAFE TWICE,14.25,",
                "Cleared,05/04/2026,RENT BACK,,-75.00",
                "Cleared,05/03/2026,RENT MAY,75.00,",
                "Cleared,05/02/2026,GROCER MAY,100.00,",
                "Cleared,05/01/2026,GROCER REFUND,,-30.00"), "may.csv");
        p.budgets.setBudget(groceries, may, 40000, Keeps.ALWAYS);

        MonthView view = p.budgets.month(may);
        assertEquals(List.of("Food: 400.00 0.00 400.00 90.00 310.00", "  Groceries 400.00 0.00 400.00 90.00 310.00"),
                budgets(view));
        assertEquals(List.of("Dining Out 28.50", "Housing 0.00"), unbudgeted(view), "a charge and its refund cancel");
        assertEquals(List.of("Housing 0.00 = 0.00"),
                rows(p.budgets.spending(Period.of(may).upTo(1)).groups().get(1).rows()));
        assertEquals(List.of("CAFE TWICE -28.50"), listed(dining, may));
        assertEquals(Optional.of(MonthRange.of(may)), p.budgets.span());

        String cafe = p.key(CITI, "CAFE TWICE");
        p.decisions.setHiddenCount(cafe, 1);
        assertEquals(List.of("Dining Out 14.25", "Housing 0.00"), unbudgeted(p.budgets.month(may)));
        assertEquals(List.of("CAFE TWICE -14.25"), listed(dining, may));
        p.decisions.setHiddenCount(cafe, 2);
        assertEquals(List.of("Housing 0.00"), unbudgeted(p.budgets.month(may)));
        assertEquals(List.of(), listed(dining, may));
        assertEquals("budgeted 400.00 spent 90.00 remaining 310.00 unbudgeted 0.00 uncategorized 0.00",
                summary(p.budgets.month(may)));
    }

    @Test
    void theLastDayOfAMonthAndTheFirstOfTheNextAreInDifferentMonths() {
        history();
        assertEquals(List.of("GROCER JAN B -50.00", "GROCER JAN A -300.00"), listed(groceries, JAN));
        assertEquals(List.of("GROCER FEB -480.00"), listed(groceries, FEB));
        p.decisions.setHiddenCount(p.key(CITI, "GROCER JAN B"), 1);
        assertEquals("  Groceries 400.00 0.00 400.00 300.00 100.00", budgets(p.budgets.month(JAN)).get(1));
        assertEquals("  Groceries 400.00 100.00 500.00 480.00 20.00", budgets(p.budgets.month(FEB)).get(1));
    }

    @Test
    void aBudgetChangeLeavesEarlierMonthsAndEndsAndStartsAgain() {
        history();
        p.budgets.setBudget(groceries, MAR, 20000, Keeps.ALWAYS);
        p.budgets.endBudget(housing, FEB);
        p.budgets.setBudget(housing, APR, 100000, Keeps.ALWAYS);
        assertEquals(List.of(new BudgetRow(housing, JAN, 150000L, Keeps.MONTH), BudgetRow.end(housing, FEB),
                new BudgetRow(housing, APR, 100000L, Keeps.ALWAYS)), p.budgets.budgets(housing));

        List<MonthView> views = p.budgets.months(JAN_TO_APR);
        assertEquals(List.of(
                "Food: 400.00 50.00 450.00 480.00 -30.00",
                "  Groceries 400.00 50.00 450.00 480.00 -30.00"), budgets(views.get(1)));
        assertEquals(List.of("Dining Out 25.00", "Housing 1500.00"), unbudgeted(views.get(1)));
        assertEquals("budgeted 400.00 spent 480.00 remaining -30.00 unbudgeted 1525.00 uncategorized 0.00",
                summary(views.get(1)));
        assertEquals(List.of(
                "Food: 200.00 -30.00 170.00 300.00 -130.00",
                "  Groceries 200.00 -30.00 170.00 300.00 -130.00"), budgets(views.get(2)));
        assertEquals(List.of(
                "Food: 200.00 -130.00 70.00 0.00 70.00",
                "  Groceries 200.00 -130.00 70.00 0.00 70.00",
                "Home: 1000.00 0.00 1000.00 0.00 1000.00",
                "  Housing 1000.00 0.00 1000.00 0.00 1000.00"), budgets(views.get(3)));
        assertEquals(new BudgetRow(groceries, MAR, 20000L, Keeps.ALWAYS),
                views.get(3).groups().get(0).lines().get(0).budget());
        assertEveryCentIsCountedOnce();
    }

    @Test
    void anArchivedCategoryKeepsItsBudgetAndOneThatIsNoLongerAnExpenseCategoryLeavesTheBudgets() {
        history();
        p.categories.setArchived(housing, true);
        assertEquals("  Housing 1500.00 0.00 1500.00 1500.00 0.00", budgets(p.budgets.month(FEB)).get(3));
        assertEquals("“Housing” is archived and takes no new budget.", assertThrows(DomainException.class,
                () -> p.budgets.setBudget(housing, MAR, 100000, Keeps.MONTH)).getMessage());

        p.categories.update(housing, new CategorySpec("Housing", "Home", CategoryKind.TRANSFER, 0));
        MonthView feb = p.budgets.month(FEB);
        assertEquals(List.of(
                "Food: 400.00 50.00 450.00 480.00 -30.00",
                "  Groceries 400.00 50.00 450.00 480.00 -30.00"), budgets(feb));
        assertEquals("-1500.00", money(feb.transfers()));
        assertEquals(1, p.budgets.budgets(housing).size());
        assertEquals(2, p.budgets.endBudget(housing, MAR).size());
        assertEveryCentIsCountedOnce();
    }

    @Test
    void budgetEditsAreLoggedAndAnEditThatChangesNothingIsNot() {
        long before = p.count("change_log");
        p.budgets.setBudget(groceries, JAN, 40000, Keeps.ALWAYS);
        p.budgets.setBudget(groceries, JAN, 40000, Keeps.ALWAYS);
        p.budgets.endBudget(groceries, MAR);
        p.budgets.endBudget(groceries, MAR);
        p.budgets.endBudget(dining, MAR);
        assertEquals(before + 2, p.count("change_log"));
        assertEquals("budget", p.db.read(sql -> sql.one("SELECT kind FROM change_log ORDER BY id DESC LIMIT 1",
                r -> r.str("kind"))).orElseThrow());
        assertEquals("A budget cannot be less than zero.", assertThrows(DomainException.class,
                () -> p.budgets.setBudget(groceries, JAN, -1, Keeps.ALWAYS)).getMessage());
    }

    @Test
    void withoutTransactionsABudgetStillHasItsFiguresAndTheReportIsEmpty() {
        p.budgets.setBudget(groceries, JAN, 40000, Keeps.ALWAYS);
        assertEquals(Optional.empty(), p.budgets.span());
        MonthView feb = p.budgets.month(FEB);
        assertEquals(List.of("Food: 400.00 400.00 800.00 0.00 800.00", "  Groceries 400.00 400.00 800.00 0.00 800.00"),
                budgets(feb));
        assertEquals("budgeted 400.00 spent 0.00 remaining 800.00 unbudgeted 0.00 uncategorized 0.00", summary(feb));
        assertEquals("0.00", money(feb.transfers()));
        assertEquals(List.of(), budgets(p.budgets.month(JAN.minusMonths(1))));

        SpendingReport report = p.budgets.spending(Period.of(FEB).upTo(2));
        assertEquals(List.of(), report.groups());
        assertEquals("0.00 0.00 = 0.00", line(report.spending()));
    }

    private static final MonthRange FEB_TO_MAR = new MonthRange(FEB, MAR);

    /**
     * What the category has in each month from January to April, from the month's figures: its target and
     * what the budget then keeps, or {@code none} in a month without a budget.
     */
    private List<String> targets(long category) {
        return p.budgets.months(JAN_TO_APR).stream().map(v -> v.groups().stream().flatMap(g -> g.lines().stream())
                .filter(l -> l.category().id() == category).findFirst()
                .map(l -> money(l.figures().target()) + " " + l.budget().keeps()).orElse("none")).toList();
    }

    /** The figures of the category in a month. */
    private String budgetOf(String category, YearMonth month) {
        return budgets(p.budgets.month(month)).stream().filter(l -> l.startsWith("  " + category + " ")).findFirst()
                .orElseThrow();
    }

    /** The total of each month from January to April, {@code none} in a month before the plan. */
    private List<String> totals() {
        return p.budgets.months(JAN_TO_APR).stream().map(v -> v.total() == null ? "none" : money(v.total())).toList();
    }

    @Test
    void aBudgetOverARangeOfMonthsHoldsForThemAndTheMonthAfterIsAsItWas() {
        history();
        List<MonthView> before = p.budgets.months(JAN_TO_APR);
        p.budgets.setBudget(housing, FEB_TO_MAR, 100000, Keeps.ALWAYS);

        assertEquals(List.of("1500.00 MONTH", "1000.00 ALWAYS", "1000.00 ALWAYS", "1500.00 MONTH"), targets(housing));
        assertEquals(budgets(before.get(0)), budgets(p.budgets.month(JAN)));
        assertEquals("  Housing 1000.00 0.00 1000.00 1500.00 -500.00", budgetOf("Housing", FEB));
        assertEquals("  Housing 1000.00 -500.00 500.00 1500.00 -1000.00", budgetOf("Housing", MAR));
        assertEquals(budgets(before.get(3)), budgets(p.budgets.month(APR)), "April is the month it was");
        assertEquals("  Housing 1500.00 0.00 1500.00 0.00 1500.00", budgetOf("Housing", APR));
        assertEveryCentIsCountedOnce();

        // One month is a range too: the month after it is the range above again.
        p.budgets.setBudget(housing, MonthRange.of(FEB), 90000, Keeps.MONTH);
        assertEquals(List.of("1500.00 MONTH", "900.00 MONTH", "1000.00 ALWAYS", "1500.00 MONTH"), targets(housing));
        assertEquals("  Housing 1000.00 -600.00 400.00 1500.00 -1100.00", budgetOf("Housing", MAR),
                "March keeps what is left, so it starts from what February left of its 900");
    }

    @Test
    void aRangeTakesTheRowsThatStartInsideItAndTheMonthAfterIsWhatTheyMadeIt() {
        history();
        p.budgets.setBudget(groceries, MAR, 20000, Keeps.MONTH);
        p.budgets.setBudget(groceries, FEB_TO_MAR, 30000, Keeps.YEAR);
        assertEquals(List.of("400.00 ALWAYS", "300.00 YEAR", "300.00 YEAR", "200.00 MONTH"), targets(groceries));
        assertEquals(List.of(new BudgetRow(groceries, JAN, 40000L, Keeps.ALWAYS),
                new BudgetRow(groceries, FEB, 30000L, Keeps.YEAR), new BudgetRow(groceries, APR, 20000L, Keeps.MONTH)),
                p.budgets.budgets(groceries), "the row that started in March is gone, and April says what it said");

        // A change that starts in the month after is what follows already: the range writes its own row only.
        long logged = p.count("change_log");
        p.budgets.setBudget(groceries, FEB_TO_MAR, 35000, Keeps.YEAR);
        assertEquals(List.of("400.00 ALWAYS", "350.00 YEAR", "350.00 YEAR", "200.00 MONTH"), targets(groceries));
        assertEquals(logged + 1, p.count("change_log"));

        // A range that says what follows it needs no row after it, and said again it changes nothing.
        p.budgets.setBudget(housing, FEB_TO_MAR, 150000, Keeps.MONTH);
        assertEquals(List.of(new BudgetRow(housing, JAN, 150000L, Keeps.MONTH),
                new BudgetRow(housing, FEB, 150000L, Keeps.MONTH)), p.budgets.budgets(housing));
        assertEquals(logged + 2, p.count("change_log"));
        p.budgets.setBudget(housing, FEB_TO_MAR, 150000, Keeps.MONTH);
        assertEquals(logged + 2, p.count("change_log"));
        assertEquals(List.of("1500.00 MONTH", "1500.00 MONTH", "1500.00 MONTH", "1500.00 MONTH"), targets(housing));
    }

    @Test
    void aRangeWhereThereWasNoBudgetEndsWithItAndABudgetEndedForARangeComesBack() {
        history();
        p.budgets.setBudget(dining, FEB_TO_MAR, 10000, Keeps.MONTH);
        assertEquals(List.of("none", "100.00 MONTH", "100.00 MONTH", "none"), targets(dining));
        assertEquals(List.of("Dining Out -12.00"), unbudgeted(p.budgets.month(APR)));

        p.budgets.endBudget(housing, FEB_TO_MAR);
        assertEquals(List.of("1500.00 MONTH", "none", "none", "1500.00 MONTH"), targets(housing));
        assertEquals(List.of("Housing 1500.00"), unbudgeted(p.budgets.month(MAR)));
        assertEquals("  Housing 1500.00 0.00 1500.00 0.00 1500.00", budgetOf("Housing", APR));

        // Ended from a month in which it does not run, it takes no row there: the row inside the range is
        // gone, and the one that starts after it stays.
        p.budgets.setBudget(dining, APR, 5000, Keeps.ALWAYS);
        p.budgets.endBudget(dining, new MonthRange(JAN, MAR));
        assertEquals(List.of("none", "none", "none", "50.00 ALWAYS"), targets(dining));
        assertEquals(List.of(new BudgetRow(dining, APR, 5000L, Keeps.ALWAYS)), p.budgets.budgets(dining));
        long logged = p.count("change_log");
        p.budgets.endBudget(dining, FEB_TO_MAR);
        assertEquals(logged, p.count("change_log"), "there is nothing to end");
        assertEveryCentIsCountedOnce();

        assertEquals("Only an expense category can have a budget, and “Card Payments” is not one.",
                assertThrows(DomainException.class,
                        () -> p.budgets.setBudget(payments, FEB_TO_MAR, 100, Keeps.MONTH)).getMessage());
        p.categories.setArchived(housing, true);
        assertEquals("“Housing” is archived and takes no new budget.", assertThrows(DomainException.class,
                () -> p.budgets.setBudget(housing, FEB_TO_MAR, 100, Keeps.MONTH)).getMessage());
        p.budgets.endBudget(housing, MonthRange.of(APR));
        assertEquals(List.of("1500.00 MONTH", "none", "none", "none"), targets(housing));
    }

    @Test
    void theTotalOverARangeOfMonthsHoldsForThemAndTheMonthAfterHasTheTotalItHad() {
        planned(JAN);
        List<String> before = discretionary(JAN_TO_APR);
        p.budgets.setTotal(FEB_TO_MAR, 300000);
        assertEquals(List.of("2500.00", "3000.00", "3000.00", "2500.00"), totals());
        assertEquals(List.of(before.get(0),
                "3000.00: 1100.00 530.00 1630.00 25.00 1605.00",
                "3000.00: 1100.00 1605.00 2705.00 -45.00 2750.00",
                "2500.00: 600.00 2750.00 3350.00 -12.00 3362.00"), discretionary(JAN_TO_APR));
        assertEquals(List.of(), p.monthsOffThePlan(JAN_TO_APR));

        // One month, inside the range: March is the range again.
        p.budgets.setTotal(MonthRange.of(FEB), 320000);
        assertEquals(List.of("2500.00", "3200.00", "3000.00", "2500.00"), totals());

        // Over the rows that start inside it, to the month before a change: that change is what follows.
        long logged = p.count("change_log");
        assertEquals(new Plan(List.of(new PlanTotal(JAN, 200000), new PlanTotal(APR, 250000))),
                p.budgets.setTotal(new MonthRange(JAN, MAR), 200000));
        assertEquals(List.of("2000.00", "2000.00", "2000.00", "2500.00"), totals());
        assertEquals(logged + 3, p.count("change_log"), "January replaced, February and March removed");

        // What a row inside the range made of the month after, that month has.
        p.budgets.removeTotal(APR);
        p.budgets.setTotal(MAR, 280000);
        p.budgets.setTotal(FEB_TO_MAR, 260000);
        assertEquals(List.of("2000.00", "2600.00", "2600.00", "2800.00"), totals());

        // A range that says what follows it needs no row after it, and said again it changes nothing.
        p.budgets.removeTotal(APR);
        p.budgets.removeTotal(FEB);
        logged = p.count("change_log");
        p.budgets.setTotal(FEB_TO_MAR, 200000);
        p.budgets.setTotal(FEB_TO_MAR, 200000);
        assertEquals(new Plan(List.of(new PlanTotal(JAN, 200000), new PlanTotal(FEB, 200000))), p.budgets.plan());
        assertEquals(logged + 1, p.count("change_log"));
        assertEquals(List.of(), p.monthsOffThePlan(JAN_TO_APR));
    }

    /**
     * That the rows logged after the first {@code logged} are one change (04 §3): so many, the first of them
     * the change and the others its parts.
     */
    private void assertOneChange(long logged, int size) {
        List<ChangeEntry> all = p.db.read(p.changes::all);
        List<ChangeEntry> rows = all.subList((int) logged, all.size());
        assertEquals(List.of(size, -1L), List.of(rows.size(), rows.getFirst().parent()));
        assertEquals(rows.subList(1, size), p.db.read(sql -> p.changes.parts(sql, rows.getFirst().id())));
    }

    /**
     * A change without a last month holds for every month after (03 §4.2): the user set a budget from
     * December, then the right amount from November, and December kept the old one.
     */
    @Test
    void aChangeFromAnEarlierMonthReplacesWhatStartedLaterAndOneFromALaterMonthLeavesTheEarlier() {
        history();
        List<MonthView> before = p.budgets.months(JAN_TO_APR);
        p.budgets.setBudget(groceries, MAR, 20000, Keeps.MONTH);
        p.budgets.setBudget(groceries, APR, 10000, Keeps.MONTH);
        long logged = p.count("change_log");

        p.budgets.setBudget(groceries, FEB, 30000, Keeps.YEAR);
        assertEquals(List.of("400.00 ALWAYS", "300.00 YEAR", "300.00 YEAR", "300.00 YEAR"), targets(groceries));
        assertEquals(List.of(new BudgetRow(groceries, JAN, 40000L, Keeps.ALWAYS),
                new BudgetRow(groceries, FEB, 30000L, Keeps.YEAR)), p.budgets.budgets(groceries));
        assertEquals(budgets(before.get(0)), budgets(p.budgets.month(JAN)));
        assertEquals("  Groceries 300.00 50.00 350.00 480.00 -130.00", budgetOf("Groceries", FEB));
        assertEquals("  Groceries 300.00 -130.00 170.00 300.00 -130.00", budgetOf("Groceries", MAR));
        assertEquals("  Groceries 300.00 -130.00 170.00 0.00 170.00", budgetOf("Groceries", APR));
        assertOneChange(logged, 3);
        p.budgets.setBudget(groceries, FEB, 30000, Keeps.YEAR);
        assertEquals(logged + 3, p.count("change_log"), "said again it changes nothing");

        p.budgets.setBudget(groceries, APR, 10000, Keeps.MONTH);
        assertEquals(List.of("400.00 ALWAYS", "300.00 YEAR", "300.00 YEAR", "100.00 MONTH"), targets(groceries));
        assertEquals(logged + 4, p.count("change_log"));
        assertEveryCentIsCountedOnce();
    }

    @Test
    void aBudgetEndedFromAMonthHasNoneInAnyMonthAfterWhateverStartedLater() {
        history();
        p.budgets.setBudget(housing, MAR, 100000, Keeps.ALWAYS);
        p.budgets.setBudget(housing, APR, 120000, Keeps.ALWAYS);
        long logged = p.count("change_log");
        p.budgets.endBudget(housing, FEB);
        assertEquals(List.of("1500.00 MONTH", "none", "none", "none"), targets(housing));
        assertEquals(List.of(new BudgetRow(housing, JAN, 150000L, Keeps.MONTH), BudgetRow.end(housing, FEB)),
                p.budgets.budgets(housing));
        assertEquals(List.of("Housing 1500.00"), unbudgeted(p.budgets.month(MAR)));
        assertOneChange(logged, 3);
        p.budgets.endBudget(housing, FEB);
        assertEquals(logged + 3, p.count("change_log"), "said again it changes nothing");

        // Ended from before it began, a budget is no row at all: the rows that start later are what goes.
        p.budgets.setBudget(dining, MAR, 10000, Keeps.MONTH);
        p.budgets.setBudget(dining, APR, 5000, Keeps.ALWAYS);
        p.budgets.endBudget(dining, FEB);
        assertEquals(List.of("none", "none", "none", "none"), targets(dining));
        assertEquals(List.of(), p.budgets.budgets(dining));
        assertOneChange(logged + 5, 2);
        assertEveryCentIsCountedOnce();
    }

    @Test
    void aTotalFromAnEarlierMonthReplacesTheTotalsThatStartLater() {
        planned(JAN);
        List<String> before = discretionary(JAN_TO_APR);
        p.budgets.setTotal(MAR, 100000);
        p.budgets.setTotal(APR, 120000);
        long logged = p.count("change_log");

        assertEquals(new Plan(List.of(new PlanTotal(JAN, 250000), new PlanTotal(FEB, 300000))),
                p.budgets.setTotal(FEB, 300000));
        assertEquals(List.of("2500.00", "3000.00", "3000.00", "3000.00"), totals());
        assertEquals(List.of(before.get(0),
                "3000.00: 1100.00 530.00 1630.00 25.00 1605.00",
                "3000.00: 1100.00 1605.00 2705.00 -45.00 2750.00",
                "3000.00: 1100.00 2750.00 3850.00 -12.00 3862.00"), discretionary(JAN_TO_APR));
        assertOneChange(logged, 3);
        p.budgets.setTotal(FEB, 300000);
        assertEquals(logged + 3, p.count("change_log"), "said again it changes nothing");

        p.budgets.setTotal(APR, 200000);
        assertEquals(List.of("2500.00", "3000.00", "3000.00", "2000.00"), totals());
        assertEquals(logged + 4, p.count("change_log"));
        assertEquals(List.of(), p.monthsOffThePlan(JAN_TO_APR));
    }

    /**
     * A range is the rows it comes to and nothing else (04 §4): the authored file states them as any others,
     * and applied to a database that has none of them it gives the same months.
     */
    @Test
    void aRangeIsExportedAsItsRowsAndTheFileAppliedGivesTheSameMonths(@TempDir Path other) {
        history();
        p.budgets.setTotal(JAN, 250000);
        p.budgets.setTotal(FEB_TO_MAR, 300000);
        p.budgets.setBudget(groceries, FEB_TO_MAR, 30000, Keeps.YEAR);
        p.budgets.endBudget(housing, MonthRange.of(MAR));
        p.budgets.setBudget(dining, FEB_TO_MAR, 10000, Keeps.MONTH);

        String file = p.export.export();
        assertEquals("""
                plan:
                  - {from: "2026-01", total: "2500.00"}
                  - {from: "2026-02", total: "3000.00"}
                  - {from: "2026-04", total: "2500.00"}

                budgets:
                  - {category: "Dining Out", start: "2026-02", amount: "100.00", keeps: "month"}
                  - {category: "Dining Out", start: "2026-04", amount: null}
                  - {category: "Groceries", start: "2026-01", amount: "400.00", keeps: "always"}
                  - {category: "Groceries", start: "2026-02", amount: "300.00", keeps: "year"}
                  - {category: "Groceries", start: "2026-04", amount: "400.00", keeps: "always"}
                  - {category: "Housing", start: "2026-01", amount: "1500.00", keeps: "month"}
                  - {category: "Housing", start: "2026-03", amount: null}
                  - {category: "Housing", start: "2026-04", amount: "1500.00", keeps: "month"}

                """, file.substring(file.indexOf("\nplan:") + 1, file.indexOf("\ndecisions:") + 1));
        try (Pipeline fresh = RULED.copyTo(other)) {
            fresh.upload("2026-04-10T20:00:00Z", HISTORY, "history.csv");
            assertNotEquals(p.budgets.months(JAN_TO_APR), fresh.budgets.months(JAN_TO_APR));
            fresh.config.apply(file.getBytes(StandardCharsets.UTF_8));
            assertEquals(p.budgets.months(JAN_TO_APR), fresh.budgets.months(JAN_TO_APR));
            assertEquals(file.substring(file.indexOf("version:")),
                    fresh.export.export().substring(file.indexOf("version:")));
        }
        assertNull(p.config.apply(file.getBytes(StandardCharsets.UTF_8)).changeId(), "its own file changes nothing");
    }

    @Test
    void aRangeOfTheTotalThatNoTotalFollowsIsRefused() {
        history();
        String refused = "2026-03, the month after, has no total to go back to. Set the total from 2026-03 first.";
        assertEquals(refused, assertThrows(DomainException.class,
                () -> p.budgets.setTotal(new MonthRange(JAN, FEB), 250000)).getMessage());
        p.budgets.setTotal(APR, 240000);
        assertEquals(refused, assertThrows(DomainException.class,
                () -> p.budgets.setTotal(new MonthRange(JAN, FEB), 250000)).getMessage(), "the plan begins later");
        assertEquals(new Plan(List.of(new PlanTotal(APR, 240000))), p.budgets.plan());
        assertEquals("A total cannot be less than zero.", assertThrows(DomainException.class,
                () -> p.budgets.setTotal(FEB_TO_MAR, -1)).getMessage());

        // With the total that follows given, the plan begins with the range.
        p.budgets.setTotal(new MonthRange(JAN, MAR), 250000);
        assertEquals(List.of("2500.00", "2500.00", "2500.00", "2400.00"), totals());
        assertEquals(List.of(), p.monthsOffThePlan(JAN_TO_APR));
    }
}
