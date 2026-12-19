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

package budget.core.view.screens;

import static budget.core.view.screens.Labels.field;
import static budget.core.view.screens.Labels.right;

import budget.core.app.AssistService.Offers;
import budget.core.app.BrowseService.AccountSummary;
import budget.core.app.BrowseService.Overview;
import budget.core.app.BrowseService.TxnQuery;
import budget.core.budget.Ahead;
import budget.core.budget.BudgetFigures;
import budget.core.budget.MonthView;
import budget.core.budget.Period;
import budget.core.budget.SpendingReport;
import budget.core.classify.Category;
import budget.core.view.Action;
import budget.core.view.Block;
import budget.core.view.Call;
import budget.core.view.Cell;
import budget.core.view.ClientContext;
import budget.core.view.Formatters;
import budget.core.view.ListBlock;
import budget.core.view.ListBlock.Field.Role;
import budget.core.view.ListBlock.Row;
import budget.core.view.Screen;
import budget.core.view.Stats;
import budget.core.view.Style;
import budget.core.view.Text;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * {@code ui.home {from, to}}: the dashboard of a period, and the way to everything else. Without a period it
 * is of the current month (the clock's, or the newest with a transaction when that is earlier).
 *
 * <p>Of a calendar month it is the month's budget in brief: the month's totals; under a plan, in the current
 * month, one line of what would be left of discretionary a few months on (03 §4.2); its budgets, the most
 * overspent first, as many as the client's size is sent. A month without a budget shows what was spent by
 * category instead, the largest first, and says how to set a budget.
 *
 * <p>Of any other period (03 §4.3) it is the spending report of that period in brief, from the same figures
 * as {@link SpendingScreen#over}: whole months against what they were budgeted, with nothing rolled over, the
 * same totals and list; anything else what was spent, by category.
 *
 * <p>Then the accounts and what needs attention, which are of everything. {@code p} chooses the period and
 * {@code [} and {@code ]} move it, as on every screen of a period, and what the dashboard opens, it opens in
 * its period: the transactions, of everything, of an account, of a category or of none; the spending report;
 * and the budget, which is of the month the period ends in. {@code /} opens the search form of the
 * transactions over all accounts, on its period, and what is found goes on top. Looking ahead is from the
 * current month whatever the period. While nothing is imported it shows the accounts and how to import.
 */
public final class HomeScreen {
    public static final String METHOD = "ui.home";
    public static final String RANGE_FORM = "home.range.form";
    /** Under the tiles while transactions of the period have no category: the ways to give them one. */
    public static final String WAITING = "To give the uncategorized a category, open Uncategorized or Patterns.";
    public static final String WAITING_OR_ASK = "To give the uncategorized a category, open Uncategorized or "
            + "Patterns, or choose Ask Claude for suggestions.";
    /** How many months on the dashboard's line of what is ahead looks. */
    public static final int AHEAD = 3;
    static final String NO_CARRY = "A period is shown without what rolled over: that is on the budget of a month.";

    /** What the dashboard shows of its period. */
    public sealed interface Figures {
        Period period();
    }

    /** A calendar month by its budget; {@code ahead} looks on from it and is null unless it is the current month. */
    public record OfMonth(MonthView view, Ahead ahead) implements Figures {
        @Override
        public Period period() {
            return Period.of(view.month());
        }
    }

    /** Any other period by the spending report of it. */
    public record Over(SpendingReport report) implements Figures {
        @Override
        public Period period() {
            return report.periods().getFirst();
        }
    }

    /** A category against its budget, and one by what it spent. */
    private record Budget(Category category, BudgetFigures figures) {}

    private record Spent(Category category, long cents) {}

    private final ZoneId zone;

    public HomeScreen(ZoneId zone) {
        this.zone = zone;
    }

    /** The ref that names one account. */
    public static Map<String, Object> account(String id) {
        return Map.of("account", id);
    }

    /** The call of the dashboard of a period that takes the place of the one shown. */
    private static Call replacing(Period period) {
        return Call.replacing(METHOD, Labels.in(period));
    }

    /** How many budgets, or categories with spending, a client of this size is sent. */
    public static int most(ClientContext.Size size) {
        return switch (size) {
            case COMPACT -> 5;
            case REGULAR -> 8;
            case WIDE -> 12;
        };
    }

    /**
     * {@code figures} are of the period the dashboard is of; {@code uncategorized} is how many of the period's
     * transactions have no category and an amount; {@code reach} is from the first to the last date with a
     * transaction, null when there is none; {@code chosen} says the call named the period, which a dashboard
     * of the current month does not.
     */
    public Screen build(Overview o, Figures figures, int uncategorized, Period reach, boolean chosen,
            ClientContext.Size size, Offers claude) {
        Period period = figures.period();
        List<Block> blocks = new ArrayList<>();
        if (o.files() == 0) {
            blocks.add(new Text(List.of(Cell.of("Nothing is imported yet.", Style.STRONG),
                    Cell.of("Choose Import files and pick your bank exports, or run budget import with the files."))));
            blocks.add(accounts(o, period));
        } else {
            switch (figures) {
                case OfMonth m -> month(blocks, m.view(), uncategorized, m.ahead(), most(size), claude);
                case Over r -> over(blocks, r.report(), uncategorized, most(size), claude);
            }
            blocks.add(new Text(List.of(Cell.of("Accounts", Style.STRONG))));
            blocks.add(accounts(o, period));
        }
        blocks.add(new Stats(List.of(
                new Stats.Item("Transactions", "Every transaction imported, in all accounts and all months.",
                        Cell.of(Formatters.number(o.transactions())), null),
                new Stats.Item(o.files() == 0 ? Labels.UNCATEGORIZED : "Uncategorized, all months",
                        "Transactions of any month that count as spending and wait for a category.",
                        Cell.of(Formatters.number(o.uncategorized()), o.uncategorized() > 0 ? Style.WARN : null), null),
                new Stats.Item("Files", "Every file given to an import, whatever state it is in now.",
                        Cell.of(Formatters.number(o.files())), null),
                new Stats.Item("Files needing attention",
                        "Imported files that failed their checks, were not recognized, or wait for an account.",
                        Cell.of(Formatters.number(o.needingAttention()),
                                o.needingAttention() > 0 ? Style.WARN : null), null))));
        // What is used most comes first: a phone shows the first three and puts the rest behind More (10 §5).
        boolean any = o.files() > 0;
        List<Action> actions = new ArrayList<>();
        actions.add(Labels.importFiles());
        actions.add(BudgetScreen.open(
                Call.of(BudgetScreen.METHOD, BudgetScreen.params(YearMonth.from(period.last())))));
        actions.add(new Action("transactions", "All transactions",
                "Lists every transaction of the period shown, over all accounts.",
                Action.Role.NORMAL, "t", Action.Scope.SCREEN, Call.of(TransactionsScreen.METHOD, Labels.in(period))));
        if (any) {
            actions.addAll(Labels.period(Call.of(RANGE_FORM, Labels.in(period)), period, reach,
                    HomeScreen::replacing));
        }
        actions.add(new Action("spending", "Spending",
                "Compares what each category spent, month beside month or year beside year.",
                Action.Role.NORMAL, "s", Action.Scope.SCREEN, SpendingScreen.of(period)));
        actions.add(Labels.uncategorized(period));
        ClaudeNote.ask(claude).ifPresent(actions::add);
        if (any) {
            actions.add(TransactionsScreen.search(TransactionsScreen.searching(TxnQuery.of(period), null)));
        }
        actions.addAll(List.of(
                TransactionsScreen.ofRow("Open"),
                AheadScreen.open(),
                SpreadScreen.open(),
                Labels.imports(),
                new Action("rules", "Rules",
                        "Lists the rules that give transactions their category and merchant name.",
                        Action.Role.NORMAL, "l", Action.Scope.SCREEN, Call.of(RulesScreen.METHOD))));
        ClaudeNote.review(claude).ifPresent(actions::add);
        actions.addAll(List.of(
                PatternsScreen.open(),
                new Action("categories", "Categories",
                        "Lists the categories, to add one, rename it, change its kind or retire it.",
                        Action.Role.NORMAL, "c", Action.Scope.SCREEN, Call.of(CategoriesScreen.METHOD)),
                new Action("accounts", "Accounts",
                        "Lists the accounts: how many transactions each has, and when it last imported.",
                        Action.Role.NORMAL, "A", Action.Scope.SCREEN, Call.of(AccountsScreen.METHOD)),
                new Action("export", "Export",
                        "Saves rules, categories, budgets and decisions to a settings file; changes nothing.",
                        Action.Role.NORMAL, "E", Action.Scope.SCREEN, Call.of("config.export")),
                new Action("apply", "Apply a file",
                        "Loads settings from a file Export saved; shows what would change before it does.",
                        Action.Role.NORMAL, "F", Action.Scope.SCREEN, Call.of("config.apply.form"))));
        return new Screen(chosen ? Call.of(METHOD, Labels.in(period)) : Call.of(METHOD), "Budget",
                o.files() == 0 ? null : Formatters.period(period), blocks, actions, null);
    }

    /**
     * The month's totals, led in a month of the plan (03 §4.2) by what is left of discretionary; then its
     * budgets or, without any, what was spent by category.
     */
    private static void month(List<Block> blocks, MonthView view, int uncategorized, Ahead ahead, int most,
            Offers claude) {
        MonthView.Summary s = view.summary();
        YearMonth month = view.month();
        List<Stats.Item> stats = new ArrayList<>();
        if (view.discretionary() != null) {
            stats.add(BudgetScreen.leftOfDiscretionary(view.discretionary(),
                    "of " + Formatters.money(view.discretionary().available())));
        }
        if (view.groups().isEmpty()) {
            stats.add(spending(s.spending()));
        } else {
            stats.add(BudgetScreen.budgeted(s.budgeted()));
            stats.add(BudgetScreen.spent(s.spent()));
            stats.add(BudgetScreen.left(s.budgets(), null));
        }
        stats.add(BudgetScreen.uncategorized(s.uncategorized(), uncategorized));
        blocks.add(new Stats(stats));
        List<Cell> under = new ArrayList<>();
        if (ahead != null && !ahead.months().isEmpty()) {
            under.add(AheadScreen.by(ahead.months().getLast()));
        }
        waiting(uncategorized, claude).ifPresent(under::add);
        if (!under.isEmpty()) {
            blocks.add(new Text(under));
        }

        if (view.groups().isEmpty()) {
            spending(blocks, view.unbudgeted().stream().map(u -> new Spent(u.category(), u.spent())).toList(),
                    Period.of(month), most, "Budget", "No budget is set for " + Formatters.month(month)
                            + ". To set one, open Budget and choose New budget.");
        } else {
            budgets(blocks, view.groups().stream().flatMap(g -> g.lines().stream())
                    .map(l -> new Budget(l.category(), l.figures())).toList(), Period.of(month), most, "Budget");
        }
    }

    /**
     * The last line under the tiles while transactions of the period wait for a category: where they get
     * one, by hand and, where it is offered, from Claude.
     */
    private static Optional<Cell> waiting(int uncategorized, Offers claude) {
        return uncategorized == 0 ? Optional.empty()
                : Optional.of(Cell.of(claude.ask() ? WAITING_OR_ASK : WAITING, Style.MUTED));
    }

    /** What was spent in a period without a budget (03 §5.5). */
    private static Stats.Item spending(long cents) {
        return new Stats.Item("Spending", "Spends less refunds in the period shown, with or without a category.",
                Cell.of(Formatters.money(cents)), null);
    }

    /**
     * A period that is no calendar month, from the report the spending screen shows of it (03 §4.3). Whole
     * months are against what they were budgeted, nothing rolled over: under a plan discretionary's three
     * figures lead, then what the budgets come to between them, and the list is the budgets. Without a budget
     * in any of the months, and for any other period, it is what was spent, by category.
     */
    private static void over(List<Block> blocks, SpendingReport report, int uncategorized, int most,
            Offers claude) {
        Period period = report.periods().getFirst();
        SpendingReport.Budgeted budgeted = report.budgeted();
        List<SpendingReport.Row> rows = report.groups().stream().flatMap(g -> g.rows().stream()).toList();
        List<Budget> budgets = new ArrayList<>();
        for (SpendingReport.Row r : rows) {
            BudgetFigures against = budgeted == null ? null : budgeted.of(r.category().id(), r.amounts().total());
            if (against != null) {
                budgets.add(new Budget(r.category(), against));
            }
        }
        List<Stats.Item> stats = new ArrayList<>();
        if (budgeted != null && budgeted.total() != null) {
            BudgetFigures d = budgeted.discretionary();
            stats.add(BudgetScreen.discretionary(d.target(), null));
            stats.add(BudgetScreen.discretionarySpent(d.spent()));
            stats.add(BudgetScreen.leftOfDiscretionary(d, null));
        }
        if (budgets.isEmpty()) {
            stats.add(spending(report.spending().total()));
        } else {
            BudgetFigures all = budgets.stream().map(Budget::figures).reduce(BudgetFigures.ZERO, BudgetFigures::plus);
            stats.add(BudgetScreen.budgeted(all.target()));
            stats.add(BudgetScreen.spent(all.spent()));
            stats.add(BudgetScreen.left(all, null));
        }
        stats.add(BudgetScreen.uncategorized(report.uncategorized().total(), uncategorized));
        blocks.add(new Stats(stats));
        List<Cell> under = new ArrayList<>(List.of(Cell.of(budgeted != null ? NO_CARRY : SpendingScreen.BY_THE_MONTH,
                Style.MUTED)));
        waiting(uncategorized, claude).ifPresent(under::add);
        blocks.add(new Text(under));

        if (budgets.isEmpty()) {
            spending(blocks, rows.stream().map(r -> new Spent(r.category(), r.amounts().total())).toList(), period,
                    most, "Spending", budgeted == null ? null : "No budget is set in " + Formatters.period(period)
                            + ". To set one, open Budget and choose New budget.");
        } else {
            budgets(blocks, budgets, period, most, "Spending");
        }
    }

    /**
     * The budgets of a period, the most overspent first, as many as {@code most}; {@code all} is the screen
     * that shows every one. A row opens the category's transactions of the period.
     */
    private static void budgets(List<Block> blocks, List<Budget> budgets, Period period, int most, String all) {
        blocks.add(new Text(List.of(Cell.of("Budgets, the most overspent first", Style.STRONG))));
        blocks.add(new ListBlock(List.of(
                field("category", "Category", Role.TITLE, 1),
                right("spent", "Spent", Role.STATUS, 3),
                right("target", "Budget", Role.META, 4),
                right("remaining", "Left", Role.VALUE, 2)),
                budgets.stream().sorted(Comparator.comparingLong(b -> b.figures().remaining())).limit(most)
                        .map(b -> Row.data(BudgetScreen.rowId(b.category().id()),
                                Labels.categoryIn(b.category().id(), period), List.of(
                                        Cell.of(b.category().name()),
                                        Labels.money(b.figures().spent()),
                                        Labels.money(b.figures().target()),
                                        BudgetScreen.remaining(b.figures(), null)))).toList(),
                ListBlock.Select.ROW, null));
        List<Cell> lines = new ArrayList<>();
        more(lines, budgets.size(), most, "budgets", all);
        if (!lines.isEmpty()) {
            blocks.add(new Text(lines));
        }
    }

    /**
     * What was spent in a period by category, the largest first, as many as {@code most}, and after it
     * {@code noBudget}, which says how to set one, when it is not null.
     */
    private static void spending(List<Block> blocks, List<Spent> spent, Period period, int most, String all,
            String noBudget) {
        if (!spent.isEmpty()) {
            blocks.add(new Text(List.of(Cell.of("Spending by category", Style.STRONG))));
            blocks.add(new ListBlock(List.of(field("category", "Category", Role.TITLE, 1),
                    right("spent", "Spent", Role.VALUE, 2)),
                    spent.stream().sorted(Comparator.comparingLong(Spent::cents).reversed()).limit(most)
                            .map(s -> Row.data(BudgetScreen.rowId(s.category().id()),
                                    Labels.categoryIn(s.category().id(), period),
                                    List.of(Cell.of(s.category().name()), Labels.money(s.cents())))).toList(),
                    ListBlock.Select.ROW, null));
        }
        List<Cell> lines = new ArrayList<>();
        more(lines, spent.size(), most, "categories with spending", all);
        if (noBudget != null) {
            lines.add(Cell.of(noBudget));
        }
        if (!lines.isEmpty()) {
            blocks.add(new Text(lines));
        }
    }

    /** Says that a list was cut short, when it was, and which screen shows all of it. */
    private static void more(List<Cell> lines, int all, int most, String what, String shown) {
        if (all > most) {
            lines.add(Cell.of("The first " + most + " of " + Formatters.number(all) + " " + what
                    + ". " + shown + " shows them all.", Style.MUTED));
        }
    }

    /** The accounts, whose figures are of everything; a row opens the account's transactions of {@code period}. */
    private ListBlock accounts(Overview o, Period period) {
        List<Row> rows = new ArrayList<>();
        for (AccountSummary a : o.accounts()) {
            Map<String, Object> ref = Labels.in(period);
            ref.putAll(account(a.id()));
            rows.add(Row.data(a.id(), ref, List.of(
                    Cell.of(a.name()),
                    Cell.of(Formatters.number(a.transactions())),
                    a.first() == null ? Cell.of("No transactions", Style.MUTED)
                            : Cell.of(Formatters.dateRange(a.first(), a.last())),
                    a.lastImport() == null ? Labels.none() : Cell.of(Labels.time(a.lastImport(), zone)),
                    a.attention() == 0 ? Cell.of("")
                            : Cell.of(AccountsScreen.needAttention(a.attention()), Style.WARN))));
        }
        return new ListBlock(List.of(
                field("account", "Account", Role.TITLE, 1),
                right("transactions", "Transactions", Role.VALUE, 2),
                field("dates", "Dates", Role.STATUS, 3),
                field("last_import", "Last import", Role.META, 4),
                field("attention", "Files", Role.SUBTITLE, 5)),
                rows, ListBlock.Select.ROW, "No accounts are configured.");
    }
}
