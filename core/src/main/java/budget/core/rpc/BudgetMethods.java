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
import static budget.core.rpc.UiMethods.text;

import budget.core.app.BrowseService;
import budget.core.app.BrowseService.Sort;
import budget.core.app.BrowseService.Txn;
import budget.core.app.BrowseService.TxnQuery;
import budget.core.app.BudgetService;
import budget.core.app.CategoryService;
import budget.core.budget.BudgetRow;
import budget.core.budget.Keeps;
import budget.core.budget.MonthRange;
import budget.core.budget.MonthView;
import budget.core.budget.Per;
import budget.core.budget.Period;
import budget.core.budget.Plan;
import budget.core.budget.PlanTotal;
import budget.core.classify.Category;
import budget.core.classify.CategoryKind;
import budget.core.classify.NoCategory;
import budget.core.model.DomainException;
import budget.core.model.Money;
import budget.core.view.CallNav;
import budget.core.view.ClientContext;
import budget.core.view.Message;
import budget.core.view.UiResult;
import budget.core.view.forms.BudgetForms;
import budget.core.view.forms.BudgetForms.Draft;
import budget.core.view.forms.BudgetForms.Setting;
import budget.core.view.forms.BudgetForms.TotalDraft;
import budget.core.view.forms.BudgetForms.TotalSetting;
import budget.core.view.screens.AheadScreen;
import budget.core.view.screens.BudgetScreen;
import budget.core.view.screens.SpendingScreen;
import budget.core.view.screens.SpreadScreen;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The budget of a month, the form that chooses another period from it, the form that sets or ends a category's
 * budget, the form that sets or removes a total, the months ahead, the purchases spread over months, and the
 * spending report. A budget without
 * a month is of the dashboard's month
 * ({@link #current()}), which is also the month that is looked ahead from; the report without a period ends at
 * the last month, or year, that has a transaction. {@code budget.set} and
 * {@code plan.set} answer with their form when the call has no {@code values}, as {@code budget.form} and
 * {@code plan.form} always do, and with the form and its errors when what was typed cannot be saved: what
 * {@link BudgetService} refuses is an error on the field that asked for it. A change answers {@code reload}
 * with a line saying what happened.
 */
final class BudgetMethods {
    private final BrowseService browse;
    private final BudgetService budgets;
    private final CategoryService categories;
    private final Clock clock;

    BudgetMethods(BrowseService browse, BudgetService budgets, CategoryService categories, Clock clock) {
        this.browse = browse;
        this.budgets = budgets;
        this.categories = categories;
        this.clock = clock;
    }

    public record BudgetParams(String month, CallNav nav) {
        public BudgetParams {
            requireMonth(month);
        }
    }

    /** {@code month} is the month the budget shows; {@code values} is the range form's submit. */
    public record BudgetRange(String month, RangeValues values) {
        public BudgetRange {
            if (month == null) {
                throw new IllegalArgumentException("month is required");
            }
            YearMonth.parse(month);
        }
    }

    /** The row a budget form is opened from: a category. */
    public record CellRef(Long category) {}

    /**
     * {@code category} is a category id, or empty when none is chosen; {@code per} is {@code month} or
     * {@code year} and {@code keeps} is {@code month}, {@code year} or {@code always}, each {@code month} when
     * left out; {@code until} is the last month the change holds for, empty when it holds for every month
     * after.
     */
    public record SetValues(String category, String amount, String per, String month, String until, String keeps,
            Boolean end) {
        public SetValues {
            if (category != null && !category.isEmpty()) {
                Long.parseLong(category);
            }
            named(Per.values(), per);
            named(Keeps.values(), keeps);
        }
    }

    /** {@code month} is the month on screen; {@code ref} is the row the form is opened from, when it is from one. */
    public record SetParams(CellRef ref, String month, SetValues values) {
        public SetParams {
            requireMonth(month);
        }
    }

    public record TotalValues(String amount, String per, String month, String until, Boolean remove) {
        public TotalValues {
            named(Per.values(), per);
        }
    }

    /** {@code month} is the month on screen. */
    public record TotalParams(String month, TotalValues values) {
        public TotalParams {
            requireMonth(month);
        }
    }

    /**
     * {@code months} is how many months to show and {@code month} the last of them; with {@code by: "year"}
     * (03 §4.1) they are {@code years} and {@code year}, and the months' two are refused, as the years' two
     * are without it. {@code from} and {@code to} (03 §4.3) ask for the table of one period, and then none
     * of the others is given.
     */
    public record SpendingParams(Integer months, String month, String by, Integer years, Integer year, String from,
            String to, CallNav nav) {
        public SpendingParams {
            boolean columns = months != null || month != null || by != null || years != null || year != null;
            if (UiMethods.period(from, to) != null && columns) {
                throw new IllegalArgumentException("from and to exclude the columns");
            }
            if (months != null && (months < 1 || months > SpendingScreen.MOST_MONTHS)) {
                throw new IllegalArgumentException("months is out of range");
            }
            if (years != null && (years < 1 || years > SpendingScreen.MOST_YEARS)) {
                throw new IllegalArgumentException("years is out of range");
            }
            if (by != null && !by.equals(SpendingScreen.BY_YEAR)) {
                throw new IllegalArgumentException("by must be year");
            }
            if (by == null ? years != null || year != null : months != null || month != null) {
                throw new IllegalArgumentException("months and month are by month, years and year by year");
            }
            if (month != null) {
                YearMonth.parse(month);
            }
            if (year != null && (year < 1 || year > 9999)) {
                throw new IllegalArgumentException("year is out of range");
            }
        }

        boolean byYear() {
            return by != null;
        }

        /** The one period the params ask for the table of, null when they ask for columns. */
        Period over() {
            return UiMethods.period(from, to);
        }

        /** The newest month or year the params name, null when they name none. */
        Period newest() {
            return year != null ? Period.ofYear(year) : month != null ? Period.of(YearMonth.parse(month)) : null;
        }

        /** How many periods the call asks for, null when it leaves that to the client's size. */
        Integer asked() {
            return by == null ? months : years;
        }
    }

    /** {@code from} and {@code to} are the period the screen shows; {@code values} is the range form's submit. */
    public record RangeParams(String from, String to, RangeValues values, CallNav nav) {
        public RangeParams {
            if (UiMethods.period(from, to) == null) {
                throw new IllegalArgumentException("from and to are required");
            }
        }
    }

    private static void requireMonth(String month) {
        if (month != null) {
            YearMonth.parse(month);
        }
    }

    /** The constant a client names by its word, or the first when it names none. */
    private static <E extends Enum<E>> E named(E[] constants, String word) {
        return word == null ? constants[0] : UiMethods.named(constants, word);
    }

    List<RpcMethod<?>> methods() {
        return List.of(
                RpcMethod.of(BudgetScreen.METHOD, BudgetParams.class, this::budget),
                RpcMethod.of(BudgetScreen.RANGE_FORM, BudgetRange.class, this::budgetRange),
                RpcMethod.of(BudgetScreen.FORM, SetParams.class,
                        p -> set(new SetParams(p.ref(), p.month(), null))),
                RpcMethod.of(BudgetForms.METHOD, SetParams.class, this::set),
                RpcMethod.of(BudgetScreen.TOTAL_FORM, TotalParams.class,
                        p -> setTotal(new TotalParams(p.month(), null))),
                RpcMethod.of(BudgetForms.TOTAL_METHOD, TotalParams.class, this::setTotal),
                RpcMethod.of(AheadScreen.METHOD, NoParams.class, p -> UiResult.push(
                        AheadScreen.build(budgets.ahead(current(), AheadScreen.MONTHS)))),
                RpcMethod.of(SpreadScreen.METHOD, NoParams.class, p -> UiResult.push(
                        SpreadScreen.build(current(), browse.spread(current())))),
                RpcMethod.of(SpendingScreen.METHOD, SpendingParams.class, this::spending),
                RpcMethod.of(SpendingScreen.RANGE_FORM, RangeParams.class, this::range));
    }

    private UiResult budget(BudgetParams p, ClientContext client) {
        YearMonth month = p.month() == null ? current() : YearMonth.parse(p.month());
        MonthView view = budgets.month(month);
        return UiResult.shown(p.nav(), BudgetScreen.build(view, uncategorized(Period.of(month)), reach().orElse(null),
                client.size(),
                browse.withoutMarked(view).orElse(null)));
    }

    /**
     * The period chosen on the budget of a month (03 §4.3): a calendar month is the budget of that month, and
     * any other period the spending table of it, each in place of the budget the form was opened from.
     */
    private UiResult budgetRange(BudgetRange p, ClientContext client) {
        LocalDate today = LocalDate.now(clock);
        YearMonth month = YearMonth.parse(p.month());
        return RangeValues.choose(p.values(), Period.of(month), today, BudgetScreen.choosing(month),
                BudgetScreen.OTHER_PERIODS, chosen -> chosen.isMonth()
                        ? budget(new BudgetParams(YearMonth.from(chosen.first()).toString(), CallNav.REPLACE), client)
                        : over(chosen, today, CallNav.REPLACE));
    }

    private UiResult range(RangeParams p) {
        LocalDate today = LocalDate.now(clock);
        Period shown = UiMethods.period(p.from(), p.to());
        return RangeValues.choose(p.values(), shown, today, SpendingScreen.choosing(shown, p.nav() != null), null,
                chosen -> over(chosen, today, p.nav()));
    }

    private UiResult over(Period period, LocalDate today, CallNav nav) {
        return UiResult.shown(nav, SpendingScreen.over(budgets.over(period, today)));
    }

    private UiResult spending(SpendingParams p, ClientContext client) {
        if (p.over() != null) {
            return over(p.over(), LocalDate.now(clock), p.nav());
        }
        Optional<MonthRange> span = budgets.span();
        YearMonth last = span.map(MonthRange::last).orElse(YearMonth.now(clock));
        Period newest = p.newest() != null ? p.newest() : p.byYear() ? Period.ofYear(last.getYear()) : Period.of(last);
        int count = p.asked() != null ? p.asked() : SpendingScreen.columns(p.byYear(), client.size());
        List<Period> periods = newest.upTo(count);
        if (p.byYear() && span.isPresent()) {
            // A year before the first with a transaction is no column. The monthly report stays as it was.
            Period first = Period.ofYear(span.get().first().getYear());
            periods = periods.stream().filter(c -> c.equals(newest) || !c.isBefore(first)).toList();
        }
        return UiResult.shown(p.nav(), SpendingScreen.build(budgets.spending(periods), p.asked()));
    }

    private UiResult set(SetParams p) {
        YearMonth onScreen = p.month() != null ? YearMonth.parse(p.month()) : current();
        Category fixed = p.ref() == null || p.ref().category() == null ? null
                : categories.required(p.ref().category());
        if (fixed != null && fixed.kind() != CategoryKind.EXPENSE) {
            throw new DomainException(BudgetForms.notExpense(fixed));
        }
        Setting setting = setting(onScreen, fixed);
        SetValues v = p.values();
        if (v == null) {
            return form(setting, fixed == null ? Draft.choosing(onScreen)
                    : Draft.of(fixed, setting.inForce(), onScreen), Map.of());
        }
        Draft draft = new Draft(text(v.category()), text(v.amount()), named(Per.values(), v.per()),
                text(v.month()), text(v.until()), named(Keeps.values(), v.keeps()),
                fixed != null && Boolean.TRUE.equals(v.end()));
        Map<String, String> errors = new LinkedHashMap<>();
        Category category = fixed;
        if (fixed == null && draft.category().isEmpty()) {
            errors.put(BudgetForms.CATEGORY, BudgetForms.NO_CATEGORY);
        } else if (fixed == null) {
            category = categories.required(Long.parseLong(draft.category()));
        }
        YearMonth from = month(draft.month(), errors);
        YearMonth until = until(draft.until(), from, errors);
        long typed = draft.end() ? 0 : amount(draft.amount(), BudgetRow.NEGATIVE, errors);
        if (!errors.isEmpty()) {
            return form(setting, draft, errors);
        }
        long cents = draft.per().monthly(typed);
        long id = category.id();
        List<BudgetRow> before = budgets.budgets(id);
        List<BudgetRow> after;
        if (draft.end()) {
            after = until == null ? budgets.endBudget(id, from) : budgets.endBudget(id, new MonthRange(from, until));
        } else {
            try {
                after = until == null ? budgets.setBudget(id, from, cents, draft.keeps())
                        : budgets.setBudget(id, new MonthRange(from, until), cents, draft.keeps());
            } catch (DomainException e) {
                // Only the category can be refused, where it was chosen; one the form is about, with its amount.
                return form(setting, draft,
                        Map.of(fixed != null ? BudgetForms.AMOUNT : BudgetForms.CATEGORY, e.getMessage()));
            }
        }
        List<YearMonth> replaced = replaced(before.stream().map(BudgetRow::startMonth), from, until);
        return UiResult.said(after.equals(before) ? Message.UNCHANGED
                : draft.end() ? BudgetForms.ended(category, from, until, replaced)
                : BudgetForms.set(category, typed, draft.per(), from, until, draft.keeps(), replaced));
    }

    private UiResult setTotal(TotalParams p) {
        YearMonth onScreen = p.month() != null ? YearMonth.parse(p.month()) : current();
        Plan before = budgets.plan();
        TotalSetting setting = new TotalSetting(onScreen, before.inForce(onScreen).orElse(null),
                before.start().isPresent());
        TotalValues v = p.values();
        if (v == null) {
            return totalForm(setting, TotalDraft.of(setting.inForce(), onScreen), Map.of());
        }
        TotalDraft draft = new TotalDraft(text(v.amount()), named(Per.values(), v.per()), text(v.month()),
                text(v.until()), Boolean.TRUE.equals(v.remove()));
        Map<String, String> errors = new LinkedHashMap<>();
        YearMonth from = month(draft.month(), errors);
        YearMonth until = until(draft.until(), from, errors);
        long typed = draft.remove() ? 0 : amount(draft.amount(), PlanTotal.NEGATIVE, errors);
        if (draft.remove() && !draft.until().isEmpty()) {
            errors.putIfAbsent(BudgetForms.UNTIL, BudgetForms.UNTIL_REMOVES);
        }
        if (!errors.isEmpty()) {
            return totalForm(setting, draft, errors);
        }
        if (draft.remove()) {
            try {
                return UiResult.said(BudgetForms.totalRemoved(from, budgets.removeTotal(from)));
            } catch (DomainException e) {
                // Only the month can be refused: no total starts in it.
                return totalForm(setting, draft, Map.of(BudgetForms.MONTH, e.getMessage()));
            }
        }
        long cents = draft.per().monthly(typed);
        Plan after;
        try {
            after = until == null ? budgets.setTotal(from, cents)
                    : budgets.setTotal(new MonthRange(from, until), cents);
        } catch (DomainException e) {
            // Only the last month can be refused: no total follows it.
            return totalForm(setting, draft, Map.of(BudgetForms.UNTIL, e.getMessage()));
        }
        return UiResult.said(after.equals(before) ? Message.UNCHANGED
                : BudgetForms.totalSet(typed, draft.per(), from, until,
                        replaced(before.totals().stream().map(PlanTotal::startMonth), from, until)));
    }

    /**
     * The months of {@code starts}, those in which a row started before the change, whose rows a change from
     * {@code from} replaced: with no last month every one after it, and with one none that it speaks of.
     */
    private static List<YearMonth> replaced(Stream<YearMonth> starts, YearMonth from, YearMonth until) {
        return until != null ? List.of() : starts.filter(start -> start.isAfter(from)).toList();
    }

    /**
     * The last month typed, null when none is: a change then holds for every month after. With the field's
     * error it is no month, or one before {@code from}.
     */
    private static YearMonth until(String typed, YearMonth from, Map<String, String> errors) {
        if (typed.isEmpty()) {
            return null;
        }
        try {
            YearMonth until = YearMonth.parse(typed);
            if (from != null && until.isBefore(from)) {
                errors.put(BudgetForms.UNTIL, BudgetForms.UNTIL_BEFORE);
            }
            return until;
        } catch (DateTimeException e) {
            errors.put(BudgetForms.UNTIL, BudgetForms.BAD_MONTH);
            return null;
        }
    }

    /** The month typed; null, with the field's error, when it is no month. */
    private static YearMonth month(String typed, Map<String, String> errors) {
        try {
            return YearMonth.parse(typed);
        } catch (DateTimeException e) {
            errors.put(BudgetForms.MONTH, BudgetForms.BAD_MONTH);
            return null;
        }
    }

    /**
     * The amount typed, in cents; zero, with the field's error, when none is typed, it is no amount, or it is
     * less than zero, which {@code negative} says.
     */
    private static long amount(String typed, String negative, Map<String, String> errors) {
        if (typed.isEmpty()) {
            errors.put(BudgetForms.AMOUNT, BudgetForms.NO_AMOUNT);
            return 0;
        }
        try {
            long cents = Money.parseTyped(typed);
            if (cents >= 0) {
                return cents;
            }
            errors.put(BudgetForms.AMOUNT, negative);
        } catch (IllegalArgumentException e) {
            errors.put(BudgetForms.AMOUNT, BudgetForms.BAD_AMOUNT);
        }
        return 0;
    }

    /** What the form shows for the month on screen; {@code fixed} is null when the category is chosen in it. */
    private Setting setting(YearMonth onScreen, Category fixed) {
        Map<Long, BudgetRow> inForce = budgets.month(onScreen).groups().stream().flatMap(g -> g.lines().stream())
                .collect(Collectors.toMap(l -> l.category().id(), MonthView.Line::budget));
        List<Category> choices = fixed != null ? List.of() : categories.choices().stream()
                .filter(c -> c.kind() == CategoryKind.EXPENSE && !inForce.containsKey(c.id())).toList();
        return new Setting(onScreen, fixed, fixed == null ? null : inForce.get(fixed.id()),
                fixed != null && budgets.budgets(fixed.id()).stream().anyMatch(r -> !r.ends()), choices,
                budgets.spending(Period.of(onScreen.minusMonths(1)).upTo(3)));
    }

    private static UiResult form(Setting setting, Draft draft, Map<String, String> errors) {
        return UiResult.none().withForm(BudgetForms.form(setting, draft, errors));
    }

    private static UiResult totalForm(TotalSetting setting, TotalDraft draft, Map<String, String> errors) {
        return UiResult.none().withForm(BudgetForms.total(setting, draft, errors));
    }

    /**
     * How many transactions the list of the uncategorised of the period holds, a spread one once whatever its
     * parts there, less those of no amount and those that are excluded, which count for nothing and wait for
     * no category.
     */
    int uncategorized(Period period) {
        return (int) browse.transactions(new TxnQuery(period, null, null, NoCategory.UNCATEGORIZED, false,
                null, Sort.DATE, false, false, null)).stream()
                .filter(t -> t.totalCents() != 0 && t.excluded() == null)
                .map(Txn::key).distinct().count();
    }

    /**
     * The current month (05 §9): the one the dashboard is of, the budget of a call that names none, and the one
     * that is looked ahead from. It is the clock's, or the newest month with a transaction when that is earlier.
     * Exports arrive after the month they cover, so the clock's month is often still empty.
     */
    YearMonth current() {
        YearMonth now = YearMonth.now(clock);
        return budgets.span().map(MonthRange::last).filter(last -> last.isBefore(now)).orElse(now);
    }

    /**
     * The months the month keys of the budget go to: from the first with a transaction to the last, or to the
     * clock's month when that is later. Empty while there are no transactions.
     */
    private Optional<MonthRange> reach() {
        YearMonth now = YearMonth.now(clock);
        return budgets.span().map(span -> new MonthRange(span.first(), span.last().isBefore(now) ? now : span.last()));
    }
}
