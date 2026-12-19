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

package budget.core.view.forms;

import static budget.core.model.Words.word;

import budget.core.budget.BudgetRow;
import budget.core.budget.Keeps;
import budget.core.budget.Per;
import budget.core.budget.Plan;
import budget.core.budget.PlanTotal;
import budget.core.budget.SpendingReport;
import budget.core.classify.Category;
import budget.core.model.Money;
import budget.core.view.Call;
import budget.core.view.Cell;
import budget.core.view.Form;
import budget.core.view.Form.Field;
import budget.core.view.Form.Option;
import budget.core.view.Formatters;
import budget.core.view.Style;
import budget.core.view.screens.BudgetScreen;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * The budget form, the form of the plan's total (03 §4.2), and what each change says when it is done.
 *
 * <p>Opened from a category's row the budget form is about that category; opened without one it starts with a
 * choice among the expense categories that have no budget in the month on screen. Its fields are
 * {@code category} (only then), {@code amount} and {@code per} (money for a month or for a year),
 * {@code month} (the month the change applies from), {@code until} (the last month it holds for, empty for a
 * change that holds for every month after), {@code keeps} (what becomes of what a month leaves), and {@code end},
 * offered where the category has ever had a budget: set, it ends the budget from that month and the amount
 * is not read. The form of the total has {@code amount}, {@code per}, {@code month} and {@code until}. Each
 * submit carries the month on screen, so that the form comes back as it was when a field is refused.
 */
public final class BudgetForms {
    public static final String CATEGORY = "category";
    public static final String AMOUNT = "amount";
    public static final String PER = "per";
    public static final String MONTH = "month";
    public static final String UNTIL = "until";
    public static final String KEEPS = "keeps";
    public static final String END = "end";
    public static final String REMOVE = "remove";
    public static final String METHOD = "budget.set";
    public static final String TOTAL_METHOD = "plan.set";
    public static final String NO_CATEGORY = "Choose a category.";
    public static final String NO_AMOUNT = "Type an amount, such as 250.00.";
    public static final String BAD_AMOUNT = "Type an amount such as 250.00 or 250.";
    public static final String BAD_MONTH = "Type a month as YYYY-MM, such as 2026-03.";
    public static final String UNTIL_BEFORE = "Until month is before From month.";
    public static final String UNTIL_REMOVES = "Removing takes no Until month: it removes the total that starts "
            + "in From month.";
    /** What both forms say first of an amount (03 §4.2): it is not set month by month. */
    public static final String HOLDS = "The amount holds from From month on and replaces any change that started "
            + "later.";
    /** What both forms say of a change that holds for a range of months (03 §4.2). */
    public static final String UNTIL_HOLDS = "Until month is its last month; later ones stay as they were.";

    private BudgetForms() {}

    /** What is typed into the budget form. {@code category} is an id as text, empty when none is chosen. */
    public record Draft(String category, String amount, Per per, String month, String until, Keeps keeps,
            boolean end) {
        /**
         * How the form opens for a category in a month: on the budget in force there, or empty without one.
         * An archived category takes no new budget, so its form opens on ending the one it has.
         */
        public static Draft of(Category category, BudgetRow inForce, YearMonth month) {
            return new Draft("", inForce == null ? "" : Money.toDecimal(inForce.amountCents()), Per.MONTH,
                    month.toString(), "", inForce == null ? Keeps.MONTH : inForce.keeps(),
                    inForce != null && category.archived());
        }

        /** How the form opens when the category is still to be chosen. */
        public static Draft choosing(YearMonth month) {
            return new Draft("", "", Per.MONTH, month.toString(), "", Keeps.MONTH, false);
        }
    }

    /** What is typed into the form of the total. */
    public record TotalDraft(String amount, Per per, String month, String until, boolean remove) {
        /** How the form opens in a month: on the total in force there, or empty without one. */
        public static TotalDraft of(PlanTotal inForce, YearMonth month) {
            return new TotalDraft(inForce == null ? "" : Money.toDecimal(inForce.amountCents()), Per.MONTH,
                    month.toString(), "", false);
        }
    }

    /**
     * What the form shows beside the fields.
     *
     * @param month the month on screen
     * @param category the category the form is about, null when it is chosen in the form
     * @param inForce the row that gives the category its target in {@code month}, null without one
     * @param endable whether the category has ever had a budget, so that there may be one to end
     * @param choices the categories offered when {@code category} is null
     * @param recent what was spent in the three months before {@code month}
     */
    public record Setting(YearMonth month, Category category, BudgetRow inForce, boolean endable,
            List<Category> choices, SpendingReport recent) {}

    /** {@code errors} are by field name. */
    public static Form form(Setting s, Draft draft, Map<String, String> errors) {
        Category c = s.category();
        String months = s.recent().periods().stream().map(Formatters::periodShort).collect(Collectors.joining(", "));
        List<Cell> text = new ArrayList<>();
        List<Field> fields = new ArrayList<>();
        if (c == null) {
            text.add(Cell.of("For an expense category that has no budget in " + Formatters.month(s.month()) + "."));
            text.add(Cell.of("Beside each category: what it spent in " + months + "."));
            if (s.choices().isEmpty()) {
                text.add(Cell.of("Every expense category has a budget in that month. Change one from its row.",
                        Style.WARN));
            }
            fields.add(new Field(CATEGORY, "Category", Field.Type.CHOICE, draft.category(), s.choices().stream()
                    .map(o -> new Option(Long.toString(o.id()), o.name(), spent(s.recent(), o)
                            .map(BudgetForms::amounts).orElse("nothing spent"))).toList(),
                    true, errors.get(CATEGORY)));
        } else {
            text.add(Cell.of(s.inForce() == null ? "No budget in " + Formatters.month(s.month()) + "."
                    : "Now " + Formatters.money(s.inForce().amountCents()) + " a month since "
                            + Formatters.month(s.inForce().startMonth()) + ". " + kept(s.inForce().keeps())));
            text.add(Cell.of(spent(s.recent(), c).map(l -> "Spent in " + months + ": " + amounts(l) + ".")
                    .orElse("Nothing spent in " + months + "."), Style.MUTED));
            if (c.archived()) {
                text.add(Cell.of(c.name() + " is archived: its budget can be ended, not changed.", Style.WARN));
            }
        }
        text.add(Cell.of(HOLDS + " Earlier months keep the budget they had."));
        text.add(Cell.of(UNTIL_HOLDS));
        text.add(Cell.of("What is left is what a month does not spend of its budget, or overspends."));
        boolean endable = c != null && s.endable();
        if (endable) {
            text.add(Cell.of("End the budget: the category has none from the month given."));
        }
        fields.addAll(amount(draft.amount(), draft.per(), draft.month(), draft.until(), !endable, errors));
        fields.add(new Field(KEEPS, "Keeps what is left", Field.Type.CHOICE, word(draft.keeps()), List.of(
                new Option(word(Keeps.MONTH), "No: each month it goes back to discretionary", null),
                new Option(word(Keeps.YEAR), "Until the end of the year", null),
                new Option(word(Keeps.ALWAYS), "For good", null)), true, null));
        if (endable) {
            fields.add(new Field(END, "End the budget", Field.Type.TOGGLE, draft.end(), null, false, null));
        }
        Map<String, Object> params = new LinkedHashMap<>(BudgetScreen.params(s.month()));
        if (c != null) {
            params.put("ref", Map.of("category", c.id()));
        }
        Call submit = Call.of(METHOD, params);
        return new Form(c == null ? "New budget" : "Budget for " + c.name(), text, fields, submit, "Save", false);
    }

    /**
     * What the form of the total shows beside the fields.
     *
     * @param month the month on screen
     * @param inForce the row that gives {@code month} its total, null without one
     * @param planned whether any month has a total
     */
    public record TotalSetting(YearMonth month, PlanTotal inForce, boolean planned) {}

    /** {@code errors} are by field name. */
    public static Form total(TotalSetting s, TotalDraft draft, Map<String, String> errors) {
        List<Cell> text = new ArrayList<>();
        text.add(Cell.of(s.inForce() == null ? "No total in " + Formatters.month(s.month()) + "."
                : "Now " + Formatters.money(s.inForce().amountCents()) + " a month since "
                        + Formatters.month(s.inForce().startMonth()) + "."));
        text.add(Cell.of("The total is what may be spent in a month, over all accounts. What the budgets do not "
                + "take of it is discretionary, and what a month leaves of that rolls over to the next."));
        text.add(Cell.of(HOLDS + " Earlier months keep the total they had."));
        text.add(Cell.of(UNTIL_HOLDS));
        if (s.planned()) {
            text.add(Cell.of("Remove the total that starts in the month given, and the one before it runs on."));
        } else {
            text.add(Cell.of("The plan begins in that month: nothing rolls over into it, so every budget starts "
                    + "there from its amount, whatever it had left before.", Style.WARN));
        }
        List<Field> fields = new ArrayList<>(
                amount(draft.amount(), draft.per(), draft.month(), draft.until(), !s.planned(), errors));
        if (s.planned()) {
            fields.add(new Field(REMOVE, "Remove the total", Field.Type.TOGGLE, draft.remove(), null, false, null));
        }
        return new Form("Total", text, fields, Call.of(TOTAL_METHOD, BudgetScreen.params(s.month())), "Save", false);
    }

    /** The fields of an amount for a month or a year, from a month on, or to a month when one is given. */
    private static List<Field> amount(String amount, Per per, String month, String until, boolean required,
            Map<String, String> errors) {
        return List.of(
                new Field(AMOUNT, "Amount", Field.Type.MONEY, amount, null, required, errors.get(AMOUNT)),
                new Field(PER, "For each", Field.Type.CHOICE, word(per), List.of(
                        new Option(word(Per.MONTH), "Month", null),
                        new Option(word(Per.YEAR), "Year", "a twelfth of it each month")), true, null),
                new Field(MONTH, "From month", Field.Type.MONTH, month, null, true, errors.get(MONTH)),
                new Field(UNTIL, "Until month", Field.Type.MONTH, until, null, false, errors.get(UNTIL)));
    }

    /** What a budget does with what is left, as a sentence. */
    private static String kept(Keeps keeps) {
        return switch (keeps) {
            case MONTH -> "What is left goes back to discretionary each month.";
            case YEAR -> "It keeps what is left until the end of the year.";
            case ALWAYS -> "It keeps what is left for good.";
        };
    }

    /** What the category spent in each period of the report; empty when it has nothing dated in them. */
    private static Optional<SpendingReport.Line> spent(SpendingReport recent, Category c) {
        return recent.groups().stream().flatMap(g -> g.rows().stream())
                .filter(r -> r.category().id() == c.id()).map(SpendingReport.Row::amounts).findFirst();
    }

    private static String amounts(SpendingReport.Line line) {
        return line.byPeriod().stream().map(Formatters::money).collect(Collectors.joining(", "));
    }

    /** Why the form does not open for a category of another kind. */
    public static String notExpense(Category c) {
        return c.name() + " is not an expense category, so it takes no budget.";
    }

    /**
     * What a budget that was set says.
     *
     * @param cents the amount as typed, for a month or for a year as {@code per} says
     * @param until the last month the change holds for, null when it holds for every month after
     * @param replaced the months in which the changes it replaced started, oldest first
     */
    public static String set(Category c, long cents, Per per, YearMonth from, YearMonth until, Keeps keeps,
            List<YearMonth> replaced) {
        return c.name() + ": " + amount(cents, per) + " " + months(from, until) + "." + replaces(replaced) + " "
                + kept(keeps) + after(until);
    }

    /** What a total that was set says, of the same things as {@link #set}. */
    public static String totalSet(long cents, Per per, YearMonth from, YearMonth until, List<YearMonth> replaced) {
        return "The total is " + amount(cents, per) + " " + months(from, until) + "." + replaces(replaced)
                + after(until);
    }

    /** An amount a month, and one typed for a year as both: the year's, and the month's it comes to. */
    private static String amount(long cents, Per per) {
        String monthly = Formatters.money(per.monthly(cents)) + " a month";
        return per == Per.MONTH ? monthly : Formatters.money(cents) + " a year, " + monthly + ",";
    }

    /** Of a change that holds for every month after: the changes that started later, which it replaced. */
    private static String replaces(List<YearMonth> replaced) {
        List<String> months = replaced.stream().map(Formatters::month).toList();
        return switch (months.size()) {
            case 0 -> "";
            case 1 -> " It replaces the change from " + months.getFirst() + ".";
            default -> " It replaces the changes from " + String.join(", ", months.subList(0, months.size() - 1))
                    + " and " + months.getLast() + ".";
        };
    }

    /** The months a change holds for. */
    private static String months(YearMonth from, YearMonth until) {
        return from.equals(until) ? "in " + Formatters.month(from)
                : "from " + Formatters.month(from) + (until == null ? "" : " to " + Formatters.month(until));
    }

    /** Of a change that holds to a month: that the month after is as it was. */
    private static String after(YearMonth until) {
        return until == null ? "" : " " + Formatters.month(until.plusMonths(1)) + " is as it was.";
    }

    /** {@code after} is the plan without the total that started in {@code from}. */
    public static String totalRemoved(YearMonth from, Plan after) {
        String removed = "Removed the total that started in " + Formatters.month(from) + ". ";
        return removed + after.inForce(from)
                .map(t -> Formatters.money(t.amountCents()) + " a month runs on from "
                        + Formatters.month(t.startMonth()) + ".")
                .or(() -> after.start().map(p -> "The plan now begins in " + Formatters.month(p) + "."))
                .orElse("No month has a total now.");
    }

    /** {@code replaced} as {@link #set} has it. */
    public static String ended(Category c, YearMonth from, YearMonth until, List<YearMonth> replaced) {
        return c.name() + " has no budget " + months(from, until) + "." + replaces(replaced) + after(until);
    }
}
