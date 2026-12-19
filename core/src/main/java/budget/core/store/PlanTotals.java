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

import budget.core.budget.Plan;
import budget.core.budget.PlanTotal;
import budget.core.budget.Until;
import budget.core.model.DomainException;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.UnaryOperator;

/**
 * {@code plan_total}: edited in place, one row per start month (03 §4.2). Each row that actually changes gets
 * a {@code change_log} row of kind {@code budget} whose rows have no category, with the row before and after
 * as {@link Budgets} logs its own, the rows of one change as one change. An applied file states rows as they
 * are to be, with {@link #put} and {@link #remove}.
 */
public final class PlanTotals {
    private static final String SELECT = "SELECT start_month, amount_cents FROM plan_total";

    private final ChangeLog changeLog;

    public PlanTotals(ChangeLog changeLog) {
        this.changeLog = changeLog;
    }

    public Plan all(Sql sql) {
        return new Plan(sql.query(SELECT + " ORDER BY start_month", PlanTotals::map));
    }

    /**
     * Writes the row as given, as a new one or in place of the one that starts in its month. Writes and logs
     * nothing when the row is already so.
     */
    public void put(Sql sql, PlanTotal after) {
        put(sql, new OneChange(changeLog), after);
    }

    private static void put(Sql sql, OneChange log, PlanTotal after) {
        Optional<PlanTotal> before = starting(sql, after.startMonth());
        if (!before.equals(Optional.of(after))) {
            sql.update("INSERT INTO plan_total (start_month, amount_cents) VALUES (?, ?) "
                            + "ON CONFLICT (start_month) DO UPDATE SET amount_cents = excluded.amount_cents",
                    Text.of(after.startMonth()), after.amountCents());
            log.append(sql, ChangeDetail.BudgetEdit.of(before.orElse(null), after));
        }
    }

    /**
     * Makes the total {@code change.amountCents} from its month to {@code until} and no longer
     * ({@link Until#total}), and returns the plan. Rows are written, replaced and removed as that takes,
     * logged as one change, and nothing is written or logged when the plan already says so.
     */
    public Plan until(Sql sql, PlanTotal change, YearMonth until) {
        return changed(sql, plan -> Until.total(plan, change, until));
    }

    /**
     * Makes the total {@code change.amountCents} from its month on ({@link Until#total}): as a new row or in
     * place of the one that starts there, and the rows that start later are removed. Logged as one change.
     * Returns the plan. Writes and logs nothing when the plan already says so.
     */
    public Plan set(Sql sql, PlanTotal change) {
        return changed(sql, plan -> Until.total(plan, change));
    }

    /** Makes the plan what {@code rule} makes of it, as one change, and returns it. */
    private Plan changed(Sql sql, UnaryOperator<Plan> rule) {
        Map<YearMonth, PlanTotal> before = byStart(all(sql));
        Plan plan = rule.apply(new Plan(List.copyOf(before.values())));
        Map<YearMonth, PlanTotal> after = byStart(plan);
        OneChange log = new OneChange(changeLog);
        for (YearMonth start : Budgets.union(before, after)) {
            if (after.containsKey(start)) {
                put(sql, log, after.get(start));
            } else {
                remove(sql, log, before.get(start));
            }
        }
        return plan;
    }

    private static Map<YearMonth, PlanTotal> byStart(Plan plan) {
        Map<YearMonth, PlanTotal> byStart = new TreeMap<>();
        plan.totals().forEach(t -> byStart.put(t.startMonth(), t));
        return byStart;
    }

    /** Removes the row that starts in {@code startMonth}, so that the row before it runs on. */
    public void remove(Sql sql, YearMonth startMonth) {
        remove(sql, new OneChange(changeLog), starting(sql, startMonth)
                .orElseThrow(() -> new DomainException("No total starts in " + startMonth + ".")));
    }

    private static void remove(Sql sql, OneChange log, PlanTotal before) {
        sql.update("DELETE FROM plan_total WHERE start_month = ?", Text.of(before.startMonth()));
        log.append(sql, ChangeDetail.BudgetEdit.of(before, null));
    }

    private static Optional<PlanTotal> starting(Sql sql, YearMonth startMonth) {
        return sql.one(SELECT + " WHERE start_month = ?", PlanTotals::map, Text.of(startMonth));
    }

    private static PlanTotal map(Row r) {
        return new PlanTotal(YearMonth.parse(r.str("start_month")), r.lng("amount_cents"));
    }
}
