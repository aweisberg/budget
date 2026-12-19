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

import static budget.core.Refusals.refusal;
import static org.junit.jupiter.api.Assertions.assertEquals;

import budget.core.budget.Plan;
import budget.core.budget.PlanTotal;
import budget.core.model.ChangeKind;
import java.time.YearMonth;
import java.util.List;
import org.junit.jupiter.api.Test;

class PlanTotalsTest extends WithStore {
    private static final YearMonth JAN = YearMonth.of(2026, 1);
    private static final YearMonth MAR = YearMonth.of(2026, 3);

    private Plan put(YearMonth start, long cents) {
        return s.write(sql -> {
            s.plan.put(sql, new PlanTotal(start, cents));
            return s.plan.all(sql);
        });
    }

    @Test
    void aTotalIsSetReplacedAndRemovedEachLoggedAsABudgetRowWithoutACategory() {
        assertEquals(Plan.NONE, s.read(s.plan::all));
        assertEquals(new Plan(List.of(new PlanTotal(MAR, 600_000))), put(MAR, 600_000));
        assertEquals(new Plan(List.of(new PlanTotal(JAN, 550_000), new PlanTotal(MAR, 600_000))), put(JAN, 550_000));
        put(MAR, 600_000);
        assertEquals(new Plan(List.of(new PlanTotal(JAN, 550_000), new PlanTotal(MAR, 0))), put(MAR, 0));
        s.write(sql -> {
            s.plan.remove(sql, MAR);
            return null;
        });
        assertEquals(new Plan(List.of(new PlanTotal(JAN, 550_000))), s.read(s.plan::all));

        assertEquals(List.of(Logged.total(null, new PlanTotal(MAR, 600_000)),
                Logged.total(null, new PlanTotal(JAN, 550_000)),
                Logged.total(new PlanTotal(MAR, 600_000), new PlanTotal(MAR, 0)),
                Logged.total(new PlanTotal(MAR, 0), null)),
                s.log().stream().map(ChangeEntry::detail).toList());
        assertEquals(List.of(ChangeKind.BUDGET), s.log().stream().map(ChangeEntry::kind).distinct().toList());

        assertEquals("No total starts in 2026-03.", refusal(() -> s.write(sql -> {
            s.plan.remove(sql, MAR);
            return null;
        })));
        assertEquals("A total cannot be less than zero.", refusal(() -> put(MAR, -1)));
    }

    /** A total from a month on (03 §4.2) replaces those that start later, as {@link Budgets} does. */
    @Test
    void aTotalFromAMonthOnRemovesTheTotalsThatStartLaterAsOneChange() {
        PlanTotal change = new PlanTotal(JAN.plusMonths(1), 500_000);
        put(JAN, 550_000);
        put(MAR, 600_000);
        put(MAR.plusMonths(2), 650_000);
        int before = s.log().size();
        Plan plan = s.write(sql -> s.plan.set(sql, change));
        assertEquals(new Plan(List.of(new PlanTotal(JAN, 550_000), change)), plan);
        assertEquals(plan, s.read(s.plan::all));
        assertEquals(plan, s.write(sql -> s.plan.set(sql, change)), "said again");

        List<ChangeEntry> rows = s.log().subList(before, s.log().size());
        assertEquals(List.of(Logged.total(null, change), Logged.total(new PlanTotal(MAR, 600_000), null),
                Logged.total(new PlanTotal(MAR.plusMonths(2), 650_000), null)),
                rows.stream().map(ChangeEntry::detail).toList());
        long id = rows.getFirst().id();
        assertEquals(List.of(-1L, id, id), rows.stream().map(ChangeEntry::parent).toList());
        assertEquals(List.of(ChangeKind.BUDGET), rows.stream().map(ChangeEntry::kind).distinct().toList());
        assertEquals("A total cannot be less than zero.",
                refusal(() -> s.write(sql -> s.plan.set(sql, new PlanTotal(JAN, -1)))));
    }

    /** As {@link Budgets} logs a budget for a range: the first row, and the others as its parts. */
    @Test
    void theRowsOfATotalForARangeOfMonthsAreOneChange() {
        YearMonth feb = JAN.plusMonths(1);
        put(JAN, 550_000);
        put(MAR, 600_000);
        int before = s.log().size();
        Plan plan = s.write(sql -> s.plan.until(sql, new PlanTotal(feb, 500_000), MAR));
        assertEquals(new Plan(List.of(new PlanTotal(JAN, 550_000), new PlanTotal(feb, 500_000),
                new PlanTotal(MAR.plusMonths(1), 600_000))), plan);
        assertEquals(plan, s.read(s.plan::all));

        List<ChangeEntry> rows = s.log().subList(before, s.log().size());
        assertEquals(List.of(Logged.total(null, new PlanTotal(feb, 500_000)),
                Logged.total(new PlanTotal(MAR, 600_000), null),
                Logged.total(null, new PlanTotal(MAR.plusMonths(1), 600_000))),
                rows.stream().map(ChangeEntry::detail).toList());
        long change = rows.getFirst().id();
        assertEquals(List.of(-1L, change, change), rows.stream().map(ChangeEntry::parent).toList());
        assertEquals(List.of(ChangeKind.BUDGET), rows.stream().map(ChangeEntry::kind).distinct().toList());

        assertEquals("2025-12, the month after, has no total to go back to. Set the total from 2025-12 first.",
                refusal(() -> s.write(sql -> s.plan.until(sql, new PlanTotal(JAN.minusMonths(3), 1),
                        JAN.minusMonths(2)))));
        assertEquals(before + 3, s.log().size());
    }
}
