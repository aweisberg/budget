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

package budget.core.store;

import budget.core.budget.BudgetRow;
import budget.core.budget.Keeps;
import budget.core.budget.Until;
import budget.core.classify.Category;
import budget.core.classify.CategoryKind;
import budget.core.model.DomainException;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.UnaryOperator;

/**
 * {@code budget}: edited in place, one row per category and start month (03 §4), with what the budget keeps
 * (03 §4.2). Each row that actually changes gets a {@code change_log} row of kind
 * {@code budget} with the row before and after ({@code before} null for a new one, {@code after} null for one
 * removed); the rows of one change, which replaces those that started later or holds for a range of months,
 * are one change in the log, the first of them with the others as its parts. Only an expense category that
 * is not archived takes a budget; any category's budget can be ended. An applied file states rows as they
 * are to be, with {@link #put} and {@link #remove}.
 */
public final class Budgets {
    private static final String SELECT = "SELECT category_id, start_month, amount_cents, keeps FROM budget";

    private final ChangeLog changeLog;
    private final Categories categories;

    public Budgets(ChangeLog changeLog, Categories categories) {
        this.changeLog = changeLog;
        this.categories = categories;
    }

    /** Every row, by category and then by start month. */
    public List<BudgetRow> all(Sql sql) {
        return sql.query(SELECT + " ORDER BY category_id, start_month", Budgets::map);
    }

    /** The category's rows, oldest start month first. */
    public List<BudgetRow> of(Sql sql, long categoryId) {
        return sql.query(SELECT + " WHERE category_id = ? ORDER BY start_month", Budgets::map, categoryId);
    }

    /**
     * For each category with a target in {@code month}, the row that gives it: its latest that has started,
     * unless that one ends the budget. By category id.
     */
    public List<BudgetRow> inForce(Sql sql, YearMonth month) {
        return sql.query(SELECT + " b WHERE amount_cents IS NOT NULL AND start_month = (SELECT MAX(l.start_month) "
                        + "FROM budget l WHERE l.category_id = b.category_id AND l.start_month <= ?) "
                        + "ORDER BY category_id",
                Budgets::map, Text.of(month));
    }

    /**
     * Gives the category the target {@code amountCents} from {@code startMonth} on ({@link Until#budget}): as
     * a new row or in place of the one that starts there, and the rows that start later are removed. Logged
     * as one change. Returns the category's rows. Writes and logs nothing when the rows already say so.
     */
    public List<BudgetRow> set(Sql sql, long categoryId, YearMonth startMonth, long amountCents, Keeps keeps) {
        BudgetRow row = new BudgetRow(categoryId, startMonth, amountCents, keeps);
        budgetable(sql, categoryId);
        return changed(sql, categoryId, rows -> Until.budget(rows, row));
    }

    /**
     * Makes {@code change}, a target or the end of the budget, hold from its month to {@code until} and no
     * longer ({@link Until#budget}), and returns the category's rows. Rows are written, replaced and removed
     * as that takes, logged as one change, and nothing is written or logged when the rows already say so. A
     * target is refused as {@link #set} refuses one.
     */
    public List<BudgetRow> until(Sql sql, BudgetRow change, YearMonth until) {
        if (change.ends()) {
            categories.required(sql, change.categoryId());
        } else {
            budgetable(sql, change.categoryId());
        }
        return changed(sql, change.categoryId(), rows -> Until.budget(rows, change, until));
    }

    /** Makes the category's rows what {@code rule} makes of them, as one change, and returns them. */
    private List<BudgetRow> changed(Sql sql, long categoryId, UnaryOperator<List<BudgetRow>> rule) {
        Map<YearMonth, BudgetRow> before = byStart(of(sql, categoryId));
        Map<YearMonth, BudgetRow> after = byStart(rule.apply(List.copyOf(before.values())));
        OneChange log = new OneChange(changeLog);
        for (YearMonth start : union(before, after)) {
            if (after.containsKey(start)) {
                write(sql, log, after.get(start));
            } else {
                remove(sql, log, before.get(start));
            }
        }
        return of(sql, categoryId);
    }

    private static Map<YearMonth, BudgetRow> byStart(List<BudgetRow> rows) {
        Map<YearMonth, BudgetRow> byStart = new TreeMap<>();
        rows.forEach(r -> byStart.put(r.startMonth(), r));
        return byStart;
    }

    /** Every month a row starts in before or after a change, in order. */
    static SortedSet<YearMonth> union(Map<YearMonth, ?> before, Map<YearMonth, ?> after) {
        SortedSet<YearMonth> starts = new TreeSet<>(before.keySet());
        starts.addAll(after.keySet());
        return starts;
    }

    /** The category, which must be one that takes a budget: an expense category that is not archived. */
    private void budgetable(Sql sql, long categoryId) {
        Category category = categories.required(sql, categoryId);
        if (category.kind() != CategoryKind.EXPENSE) {
            throw new DomainException("Only an expense category can have a budget, and “" + category.name()
                    + "” is not one.");
        }
        if (category.archived()) {
            throw new DomainException("“" + category.name() + "” is archived and takes no new budget.");
        }
    }

    /**
     * Ends the category's budget from {@code startMonth} on: with a row that has no amount, where it has a
     * target in that month to end, and the rows that start later are removed. Logged as one change. Returns
     * the category's rows. Writes and logs nothing when the category has no budget from that month on.
     */
    public List<BudgetRow> end(Sql sql, long categoryId, YearMonth startMonth) {
        categories.required(sql, categoryId);
        return changed(sql, categoryId, rows -> Until.budget(rows, BudgetRow.end(categoryId, startMonth)));
    }

    /**
     * Writes the row as given, as a new one or in place of the one that starts in its month: what an applied
     * file says, also for an archived category and for a row that ends a budget that is not running. Writes
     * and logs nothing when the row is already so.
     */
    public void put(Sql sql, BudgetRow row) {
        categories.required(sql, row.categoryId());
        write(sql, new OneChange(changeLog), row);
    }

    /** Removes the category's row that starts in {@code startMonth}, so that the row before it runs on. */
    public void remove(Sql sql, long categoryId, YearMonth startMonth) {
        remove(sql, new OneChange(changeLog), starting(sql, categoryId, startMonth)
                .orElseThrow(() -> new DomainException("There is no such budget row.")));
    }

    private void remove(Sql sql, OneChange log, BudgetRow before) {
        sql.update("DELETE FROM budget WHERE category_id = ? AND start_month = ?", before.categoryId(),
                Text.of(before.startMonth()));
        log.append(sql, ChangeDetail.BudgetEdit.of(before, null));
    }

    private static Optional<BudgetRow> starting(Sql sql, long categoryId, YearMonth startMonth) {
        return sql.one(SELECT + " WHERE category_id = ? AND start_month = ?", Budgets::map, categoryId,
                Text.of(startMonth));
    }

    private void write(Sql sql, OneChange log, BudgetRow after) {
        Optional<BudgetRow> before = starting(sql, after.categoryId(), after.startMonth());
        if (!before.equals(Optional.of(after))) {
            sql.update("INSERT INTO budget (category_id, start_month, amount_cents, keeps) VALUES (?, ?, ?, ?) "
                            + "ON CONFLICT (category_id, start_month) DO UPDATE SET "
                            + "amount_cents = excluded.amount_cents, keeps = excluded.keeps",
                    after.categoryId(), Text.of(after.startMonth()), after.amountCents(), Text.of(after.keeps()));
            log.append(sql, ChangeDetail.BudgetEdit.of(before.orElse(null), after));
        }
    }

    private static BudgetRow map(Row r) {
        return new BudgetRow(r.lng("category_id"), YearMonth.parse(r.str("start_month")), r.lngOrNull("amount_cents"),
                Text.parse(Keeps.class, r.str("keeps")));
    }
}
