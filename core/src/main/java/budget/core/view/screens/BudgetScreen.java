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

import static budget.core.model.Words.word;
import static budget.core.view.screens.Labels.field;
import static budget.core.view.screens.Labels.right;

import budget.core.budget.BudgetFigures;
import budget.core.budget.Keeps;
import budget.core.budget.MonthRange;
import budget.core.budget.MonthView;
import budget.core.budget.Period;
import budget.core.budget.WhatIfMonth;
import budget.core.classify.Kind;
import budget.core.view.Action;
import budget.core.view.Block;
import budget.core.view.Call;
import budget.core.view.Cell;
import budget.core.view.ClientContext;
import budget.core.view.Formatters;
import budget.core.view.ListBlock;
import budget.core.view.ListBlock.Field;
import budget.core.view.ListBlock.Field.Role;
import budget.core.view.ListBlock.Row;
import budget.core.view.Screen;
import budget.core.view.Stats;
import budget.core.view.Style;
import budget.core.view.Text;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * {@code screen.budget {month}}: one month against its budgets (03 §4). The month's totals; the budgeted
 * categories under their groups, each group row carrying its subtotal; the expense categories that were spent
 * in without a budget, and what has no category; and apart, muted, what the month's transfers and its excluded
 * amounts come to, a line each (03 §5.5). Opening a row lists its transactions of the month; a line of what
 * is not counted lists the whole month, where they are in their kind's colour under a total of the same name.
 * A client that is not compact is also sent how much of each budget is used, as a meter.
 *
 * <p>In a month of the plan (03 §4.2) the totals lead with the total, what is budgeted and what discretionary
 * has, spent and has left, and {@code Discretionary} is a row of the budgets, as a group is: under it are the
 * categories without a budget and what has no category, which is what it was spent on, and the list's total
 * is the month's whole plan. The row itself opens nothing. A month without a total says how to set one.
 *
 * <p>{@code p} opens the form that chooses a period (03 §4.3). The budget is of a calendar month, the only
 * screen with what rolled over: a month chosen there is its budget, and any other period is answered with the
 * spending table of that period, where {@code b} comes back to the budget of the month it ends in.
 *
 * <p>A month with transactions marked what if (03 §4.4) says after its budgets what would be left without
 * them. Nothing above or below that is changed by a mark, and a month without one has no such blocks.
 */
public final class BudgetScreen {
    public static final String METHOD = "screen.budget";
    public static final String FORM = "budget.form";
    public static final String RANGE_FORM = "budget.range.form";
    /** What the period form says when it is opened from the budget. */
    public static final String OTHER_PERIODS = "Any period but a month shows its spending.";
    public static final String TOTAL_FORM = "plan.form";
    public static final String DISCRETIONARY = "Discretionary";
    private static final String WITHOUT_THEM = "Without them";

    private BudgetScreen() {}

    /** The action that opens the screen by {@code call}, the same wherever it is offered. */
    static Action open(Call call) {
        return new Action("budget", "Budget",
                "Shows each category's budget for a month: what it may spend, has spent and has left.",
                Action.Role.NORMAL, "b", Action.Scope.SCREEN, call);
    }

    /** The params that name the month. */
    public static Map<String, Object> params(YearMonth month) {
        return Map.of("month", month.toString());
    }

    /** The call of the budget of a month that takes the place of the screen it is made from. */
    static Call replacing(YearMonth month) {
        return Call.replacing(METHOD, params(month));
    }

    /** The call of the form that chooses a period from the budget of {@code month}. */
    public static Call choosing(YearMonth month) {
        return Call.of(RANGE_FORM, params(month));
    }

    /** The row id of a category, the same in every list of a screen. */
    static String rowId(long categoryId) {
        return "c" + categoryId;
    }

    /**
     * What was spent without a category in a month or a period: a warning while {@code count} of its
     * transactions have none.
     */
    static Stats.Item uncategorized(long cents, int count) {
        return new Stats.Item(Labels.UNCATEGORIZED, "What was spent in the period shown without a category.",
                Labels.money(cents, count > 0 ? Style.WARN : null),
                count > 0 ? Formatters.transactions(count) : null);
    }

    static Stats.Item budgeted(long cents) {
        return new Stats.Item("Budgeted", "What the categories' budgets allow in the period shown, added up.",
                Cell.of(Formatters.money(cents)), null);
    }

    static Stats.Item spent(long cents) {
        return new Stats.Item("Spent", "Spends less refunds in the categories that have a budget.",
                Cell.of(Formatters.money(cents)), null);
    }

    /** What the budgets have left between them; {@code note} says what rolled over, null when nothing did. */
    static Stats.Item left(BudgetFigures budgets, String note) {
        return new Stats.Item("Left", "What the budgets still allow: budgeted and rolled over, less what was spent.",
                remaining(budgets, null), note);
    }

    static Stats.Item discretionary(long cents, String note) {
        return new Stats.Item(DISCRETIONARY, "What the total allows beyond the budgets, to spend on anything else.",
                Cell.of(Formatters.money(cents)), note);
    }

    static Stats.Item discretionarySpent(long cents) {
        return new Stats.Item(DISCRETIONARY + " spent",
                "Spends less refunds outside the budgets: in a category without one, or in none.",
                Cell.of(Formatters.money(cents)), null);
    }

    /** What is left of a budget, bad when it is overspent. */
    static Cell remaining(BudgetFigures f, Style otherwise) {
        return Labels.money(f.remaining(), f.remaining() < 0 ? Style.BAD : otherwise);
    }

    /**
     * {@code uncategorized} is how many transactions of the month have no category and an amount;
     * {@code reach} is the months the month keys go to, null when there is nothing to go to. {@code whatIf} is
     * null unless a transaction of the month is marked what if (03 §4.4), and with null the screen is what it
     * was before there were marks.
     */
    public static Screen build(MonthView view, int uncategorized, MonthRange reach, ClientContext.Size size,
            WhatIfMonth whatIf) {
        YearMonth month = view.month();
        String name = Formatters.month(month);
        MonthView.Summary s = view.summary();
        BudgetFigures discretionary = view.discretionary();
        boolean listed = !view.groups().isEmpty() || discretionary != null;
        Stats.Item leftWithout = whatIf != null && listed ? leftWithout(whatIf) : null;
        List<Block> blocks = new ArrayList<>();
        if (discretionary == null) {
            blocks.add(headline(leftWithout,
                    budgeted(s.budgeted()), spent(s.spent()), left(s.budgets(), rolledOver(s.budgets())),
                    uncategorized(s.uncategorized(), uncategorized),
                    new Stats.Item("Unbudgeted", "Spends less refunds in the categories without a budget this month.",
                            Cell.of(Formatters.money(s.unbudgeted())), null)));
            blocks.add(new Text(List.of(Cell.of(name + " has no total. Choose Set total to say what may be spent "
                    + "in a month: what the budgets do not take of it is discretionary."))));
        } else {
            blocks.add(headline(leftWithout,
                    new Stats.Item("Total", "What may be spent in the month in all, as Set total says.",
                            Cell.of(Formatters.money(view.total())), null),
                    budgeted(s.budgeted()),
                    discretionary(discretionary.available(), rolledOver(discretionary)),
                    discretionarySpent(discretionary.spent()),
                    leftOfDiscretionary(discretionary, null),
                    uncategorized(s.uncategorized(), uncategorized)));
        }

        List<Outside> outside = new ArrayList<>();
        for (MonthView.Unbudgeted u : view.unbudgeted()) {
            outside.add(new Outside(rowId(u.category().id()), Labels.categoryIn(u.category().id(), Period.of(month)),
                    Cell.of(u.category().name()), u.spent()));
        }
        if (uncategorized > 0) {
            outside.add(new Outside("uncategorized", Labels.uncategorizedIn(Period.of(month)),
                    Cell.of(Labels.UNCATEGORIZED, Style.WARN), s.uncategorized()));
        }

        if (view.groups().isEmpty()) {
            blocks.add(new Text(List.of(Cell.of("No budget is set for " + name + ".", Style.STRONG),
                    Cell.of("Choose New budget, or Set budget on a category that has spending."))));
        }
        if (listed) {
            blocks.add(budgets(view, outside, size != ClientContext.Size.COMPACT));
            List<Cell> archived = view.groups().stream().flatMap(g -> g.lines().stream())
                    .filter(l -> l.category().archived())
                    .map(l -> Cell.of(l.category().name() + " is archived and still has a budget. Choose Set budget "
                            + "on its row to end it.", Style.WARN)).toList();
            if (!archived.isEmpty()) {
                blocks.add(new Text(archived));
            }
        }
        if (whatIf != null) {
            blocks.addAll(withoutMarked(whatIf, listed, size == ClientContext.Size.COMPACT));
        }

        if (discretionary == null && !outside.isEmpty()) {
            blocks.add(new Text(List.of(Cell.of("Not budgeted", Style.STRONG))));
            blocks.add(new ListBlock(List.of(field("category", "Category", Role.TITLE, 1),
                    right("spent", "Spent", Role.VALUE, 2)),
                    outside.stream().map(o -> Row.data(o.id(), o.ref(), List.of(o.name(), Labels.money(o.spent()))))
                            .toList(), ListBlock.Select.ROW, null));
        }

        List<Row> apart = new ArrayList<>();
        notCounted(apart, Kind.TRANSFER, view.transfers(), month);
        notCounted(apart, Kind.EXCLUDED, view.excluded(), month);
        if (!apart.isEmpty()) {
            blocks.add(new ListBlock(List.of(field("category", "Category", Role.TITLE, 1),
                    right("amount", "This month", Role.VALUE, 2)), apart, ListBlock.Select.ROW, null));
        }

        List<Action> actions = new ArrayList<>();
        actions.add(TransactionsScreen.ofRow("Transactions"));
        actions.addAll(Labels.period(choosing(month), Period.of(month), reach == null ? null : Period.of(reach),
                p -> replacing(YearMonth.from(p.first()))));
        actions.add(new Action("set", "Set budget",
                "Changes this category's budget from a month you choose, or ends it.",
                Action.Role.NORMAL, "e", Action.Scope.ROW, Call.of(FORM, params(month))));
        actions.add(new Action("new", "New budget",
                "Gives a category without a budget an amount to spend each month or year.",
                Action.Role.PRIMARY, "+", Action.Scope.SCREEN, Call.of(FORM, params(month))));
        actions.add(new Action("total", "Set total",
                "Sets what may be spent in a month in all; what budgets leave of it is discretionary.",
                Action.Role.NORMAL, "t", Action.Scope.SCREEN, Call.of(TOTAL_FORM, params(month))));
        actions.add(AheadScreen.open());
        actions.add(SpreadScreen.open());
        long lines = view.groups().stream().mapToLong(g -> g.lines().size()).sum();
        long overspent = view.groups().stream().flatMap(g -> g.lines().stream())
                .filter(l -> l.figures().remaining() < 0).count();
        String status = lines == 0 ? "No budgets"
                : Formatters.counted(lines, "budget", "budgets")
                        + (overspent == 0 ? "" : ", " + Formatters.number(overspent) + " overspent");
        return new Screen(Call.of(METHOD, params(month)), "Budget", name, blocks, actions, status);
    }

    /**
     * What would be left without the spending marked what if (03 §4.4), after the budgets and beside them: how
     * many transactions are marked and what they come to; then, when the month has a list of budgets, each of
     * its rows that holds some of that spending and its total, with what is left as it is and what would be
     * left without them. It gives the figures and no opinion of them. A compact client draws a row as two
     * lines under no headings, so it is also sent, for the second line, the words that the second figure's
     * heading says to the others.
     */
    private static List<Block> withoutMarked(WhatIfMonth whatIf, boolean budgets, boolean compact) {
        List<Block> blocks = new ArrayList<>();
        blocks.add(new Text(List.of(Cell.of("Without " + WhatIf.count(whatIf.count()) + " ("
                + Formatters.money(whatIf.spent()) + ")", Style.STRONG))));
        if (budgets) {
            List<Field> fields = new ArrayList<>(List.of(field("category", "Category", Role.TITLE, 1),
                    right("remaining", "Left", Role.VALUE, 2), right("without", WITHOUT_THEM, Role.STATUS, 3)));
            if (compact) {
                fields.add(field("second", "Second line", Role.SUBTITLE, 4));
            }
            List<Row> rows = new ArrayList<>();
            whatIf.lines().forEach(l -> rows.add(Row.data(rowId(l.category().id()), null,
                    left(l.category().name(), l.left(), compact))));
            if (whatIf.discretionary() != null) {
                rows.add(Row.data("discretionary", null, left(DISCRETIONARY, whatIf.discretionary(), compact)));
            }
            rows.add(Row.total(left("Total", whatIf.total(), compact)));
            blocks.add(new ListBlock(fields, rows, ListBlock.Select.NONE, null));
        }
        return blocks;
    }

    /** The headline numbers of the month, and last what would be left without the marked, when that is known. */
    private static Stats headline(Stats.Item leftWithout, Stats.Item... items) {
        return new Stats(Stream.concat(Stream.of(items), Stream.ofNullable(leftWithout)).toList());
    }

    /**
     * What the whole list of a month's budgets would have left, for the headline: the rows that say where it
     * comes from are after the list, which fills a small terminal.
     */
    private static Stats.Item leftWithout(WhatIfMonth whatIf) {
        return new Stats.Item("Left without " + WhatIf.count(whatIf.count()),
                "What the month would have left had the transactions marked as what-ifs not been spent.",
                without(whatIf.total()), null);
    }

    /** What would be left without the marked spending: bad when that is still overspent. */
    private static Cell without(WhatIfMonth.Left left) {
        return Labels.money(left.without(), left.without() < 0 ? Style.BAD : WhatIf.STYLE);
    }

    /** A row of what is left as it is and without the marked spending: either is bad when it is overspent. */
    private static List<Cell> left(String name, WhatIfMonth.Left left, boolean compact) {
        List<Cell> cells = new ArrayList<>(List.of(Cell.of(name),
                Labels.money(left.asItIs(), left.asItIs() < 0 ? Style.BAD : null), without(left)));
        if (compact) {
            cells.add(Cell.of(WITHOUT_THEM, Style.MUTED));
        }
        return cells;
    }

    /** What rolled over into the month, as a note; none when nothing did. */
    private static String rolledOver(BudgetFigures f) {
        return f.carryIn() == 0 ? null : Formatters.money(f.carryIn()) + " rolled over";
    }

    /** What is left of discretionary this month: what can still be spent. */
    static Stats.Item leftOfDiscretionary(BudgetFigures discretionary, String note) {
        return new Stats.Item(DISCRETIONARY + " left",
                "What can still be spent outside the budgets before the month's total is reached.",
                remaining(discretionary, null), note);
    }

    /** What was spent outside the budgets: in a category that has none, or in no category. */
    private record Outside(String id, Map<String, Object> ref, Cell name, long spent) {}

    /**
     * The budgets, and in a month of the plan discretionary after them, with {@code outside} under it as what
     * it was spent on.
     */
    private static ListBlock budgets(MonthView view, List<Outside> outside, boolean meters) {
        BudgetFigures discretionary = view.discretionary();
        boolean carries = discretionary != null || view.groups().stream().flatMap(g -> g.lines().stream())
                .anyMatch(l -> l.budget().keeps() != Keeps.MONTH);
        List<Field> fields = new ArrayList<>();
        fields.add(field("category", "Category", Role.TITLE, 1));
        // When a list is too narrow, the meter goes first, then what is available, then what rolled over.
        fields.add(right("target", "Budget", Role.META, 4));
        if (carries) {
            fields.add(right("carry_in", "Rolled over", Role.META, 5));
        }
        fields.add(right("available", "Available", Role.META, 6));
        fields.add(right("spent", "Spent", Role.STATUS, 3));
        fields.add(right("remaining", "Left", Role.VALUE, 2));
        if (meters) {
            fields.add(right("used", "Used", Role.SUBTITLE, 7));
        }
        List<Row> rows = new ArrayList<>();
        for (MonthView.Group g : view.groups()) {
            rows.add(Row.group(figures(Cell.of(g.name().isEmpty() ? CategoriesScreen.NO_GROUP : g.name()),
                    g.subtotal(), null, carries, meters)));
            for (MonthView.Line l : g.lines()) {
                Cell category = l.category().archived() ? Cell.of(l.category().name() + " (archived)", Style.WARN)
                        : Cell.of(l.category().name(), untouched(l.figures()));
                rows.add(Row.data(rowId(l.category().id()),
                        Labels.categoryIn(l.category().id(), Period.of(view.month())),
                        figures(category, l.figures(), untouched(l.figures()), carries, meters)));
            }
        }
        BudgetFigures total = view.summary().budgets();
        if (discretionary != null) {
            rows.add(Row.group(figures(Cell.of(DISCRETIONARY), discretionary, null, carries, meters)));
            for (Outside o : outside) {
                rows.add(Row.data(o.id(), o.ref(), fields.stream().map(f -> switch (f.name()) {
                    case "category" -> o.name();
                    case "spent" -> Labels.money(o.spent());
                    default -> Cell.of("");
                }).toList()));
            }
            total = total.plus(discretionary);
        }
        rows.add(Row.total(figures(Cell.of("Total"), total, null, carries, meters)));
        return new ListBlock(fields, rows, ListBlock.Select.ROW, null);
    }

    /** A budget nothing was spent against is muted. */
    private static Style untouched(BudgetFigures f) {
        return f.spent() == 0 ? Style.MUTED : null;
    }

    /** The cells of one budget row after its first, in field order. */
    private static List<Cell> figures(Cell first, BudgetFigures f, Style style, boolean carries, boolean meters) {
        List<Cell> cells = new ArrayList<>();
        cells.add(first);
        cells.add(Labels.money(f.target(), style));
        if (carries) {
            cells.add(Labels.money(f.carryIn(), style));
        }
        cells.add(Labels.money(f.available(), style));
        cells.add(Labels.money(f.spent(), style));
        cells.add(remaining(f, style));
        if (meters) {
            cells.add(new Cell(Formatters.percent(f.spent(), f.available()), f.remaining() < 0 ? Style.BAD : style,
                    Formatters.meter(f.spent(), f.available())));
        }
        return cells;
    }

    /** Adds the line of a kind that is not counted, unless it comes to nothing this month. */
    private static void notCounted(List<Row> rows, Kind kind, long cents, YearMonth month) {
        if (cents != 0) {
            rows.add(Row.data(word(kind), Labels.in(Period.of(month)),
                    List.of(Cell.of(Labels.notCounted(kind), Style.MUTED), Labels.money(cents, Style.MUTED))));
        }
    }
}
