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

import budget.core.budget.BudgetRow;
import budget.core.budget.Keeps;
import budget.core.classify.CategoryKind;
import budget.core.classify.CategorySpec;
import budget.core.model.ChangeKind;
import java.time.YearMonth;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class BudgetsTest extends WithStore {
    private static final YearMonth JAN = YearMonth.of(2026, 1);
    private static final YearMonth MAR = YearMonth.of(2026, 3);
    private static final YearMonth JUN = YearMonth.of(2026, 6);

    long groceries;
    long dining;
    long payments;
    long reimbursed;

    @BeforeEach
    void aCategoryOfEachKind() {
        groceries = category("Groceries", CategoryKind.EXPENSE);
        dining = category("Dining Out", CategoryKind.EXPENSE);
        payments = category("Card Payments", CategoryKind.TRANSFER);
        reimbursed = category("Reimbursed", CategoryKind.EXCLUDED);
    }

    private long category(String name, CategoryKind kind) {
        return s.write(sql -> s.categories.insert(sql, new CategorySpec(name, "", kind, 0))).id();
    }

    private List<BudgetRow> set(long category, YearMonth start, long cents, Keeps keeps) {
        return s.write(sql -> s.budgets.set(sql, category, start, cents, keeps));
    }

    private List<BudgetRow> end(long category, YearMonth start) {
        return s.write(sql -> s.budgets.end(sql, category, start));
    }

    /** Writes the row as an applied file does. */
    private void put(BudgetRow row) {
        s.write(sql -> {
            s.budgets.put(sql, row);
            return null;
        });
    }

    /** The detail of each budget change, in order. */
    private List<ChangeDetail> log() {
        return s.log().stream().filter(e -> e.kind() == ChangeKind.BUDGET).map(ChangeEntry::detail).toList();
    }

    @Test
    void setReplaceAndEndEachLogBeforeAndAfter() {
        BudgetRow first = new BudgetRow(groceries, JAN, 40000L, Keeps.ALWAYS);
        BudgetRow replaced = new BudgetRow(groceries, JAN, 45000L, Keeps.MONTH);
        BudgetRow later = new BudgetRow(groceries, MAR, 50000L, Keeps.ALWAYS);
        assertEquals(List.of(first), set(groceries, JAN, 40000, Keeps.ALWAYS));
        assertEquals(List.of(replaced), set(groceries, JAN, 45000, Keeps.MONTH));
        assertEquals(List.of(replaced, later), set(groceries, MAR, 50000, Keeps.ALWAYS));
        assertEquals(List.of(replaced, later, BudgetRow.end(groceries, JUN)), end(groceries, JUN));
        assertEquals(List.of(replaced, later, BudgetRow.end(groceries, JUN)),
                s.read(sql -> s.budgets.of(sql, groceries)));

        assertEquals(List.of(Logged.budget(null, first), Logged.budget(first, replaced), Logged.budget(null, later),
                Logged.budget(null, BudgetRow.end(groceries, JUN))), log());
        assertEquals(Store.NOW, s.log().getLast().at());
    }

    /**
     * A change holds for every month after its own (03 §4.2): the rows that start later are removed with it,
     * logged as one change, the first row as it would be by itself and the others as its parts (04 §3).
     */
    @Test
    void aChangeFromAMonthOnRemovesTheRowsThatStartLaterAsOneChange() {
        YearMonth feb = JAN.plusMonths(1);
        BudgetRow january = new BudgetRow(groceries, JAN, 40000L, Keeps.ALWAYS);
        BudgetRow march = new BudgetRow(groceries, MAR, 50000L, Keeps.MONTH);
        BudgetRow change = new BudgetRow(groceries, feb, 30000L, Keeps.YEAR);
        set(groceries, JAN, 40000, Keeps.ALWAYS);
        set(groceries, MAR, 50000, Keeps.MONTH);
        end(groceries, JUN);
        int before = s.log().size();

        assertEquals(List.of(january, change), set(groceries, feb, 30000, Keeps.YEAR));
        List<ChangeEntry> rows = s.log().subList(before, s.log().size());
        assertEquals(List.of(Logged.budget(null, change), Logged.budget(march, null),
                Logged.budget(BudgetRow.end(groceries, JUN), null)), rows.stream().map(ChangeEntry::detail).toList());
        long id = rows.getFirst().id();
        assertEquals(List.of(-1L, id, id), rows.stream().map(ChangeEntry::parent).toList());
        assertEquals(rows.subList(1, 3), s.read(sql -> s.changes.parts(sql, id)));
        assertEquals(List.of(january, change), set(groceries, feb, 30000, Keeps.YEAR), "said again");
        assertEquals(before + 3, s.log().size());

        // Where the row of its month says it already, the row removed is the change.
        put(march);
        set(groceries, feb, 30000, Keeps.YEAR);
        assertEquals(List.of(Logged.budget(march, null)),
                s.log().subList(before + 4, s.log().size()).stream().map(ChangeEntry::detail).toList());
        assertEquals(-1, s.log().getLast().parent());

        // An end takes the later rows with it, and from before the budget began it is their removal alone.
        assertEquals(List.of(january, BudgetRow.end(groceries, feb)), end(groceries, feb));
        put(march);
        assertEquals(List.of(january, BudgetRow.end(groceries, feb)), end(groceries, feb));
        assertEquals(List.of(), end(groceries, JAN.minusMonths(1)), "nothing to end there, and nothing after it");
        assertEquals(List.of(Logged.budget(change, BudgetRow.end(groceries, feb)), Logged.budget(null, march),
                Logged.budget(march, null), Logged.budget(january, null),
                Logged.budget(BudgetRow.end(groceries, feb), null)),
                s.log().subList(before + 5, s.log().size()).stream().map(ChangeEntry::detail).toList());
        assertEquals(s.log().get(s.log().size() - 2).id(), s.log().getLast().parent());
    }

    /**
     * A change for a range of months (03 §4.2) is the rows it comes to, logged as one change: the first row
     * as it would be by itself, and the others as its parts (04 §3).
     */
    @Test
    void theRowsOfAChangeForARangeOfMonthsAreOneChangeTheFirstRowWithTheOthersAsItsParts() {
        YearMonth feb = JAN.plusMonths(1);
        BudgetRow march = new BudgetRow(groceries, MAR, 50000L, Keeps.MONTH);
        BudgetRow range = new BudgetRow(groceries, feb, 30000L, Keeps.YEAR);
        set(groceries, JAN, 40000, Keeps.ALWAYS);
        set(groceries, MAR, 50000, Keeps.MONTH);
        int before = s.log().size();

        assertEquals(List.of(new BudgetRow(groceries, JAN, 40000L, Keeps.ALWAYS), range, march.from(MAR.plusMonths(1))),
                s.write(sql -> s.budgets.until(sql, range, MAR)));
        List<ChangeEntry> rows = s.log().subList(before, s.log().size());
        assertEquals(List.of(Logged.budget(null, range), Logged.budget(march, null),
                Logged.budget(null, march.from(MAR.plusMonths(1)))), rows.stream().map(ChangeEntry::detail).toList());
        long change = rows.getFirst().id();
        assertEquals(List.of(-1L, change, change), rows.stream().map(ChangeEntry::parent).toList());
        assertEquals(rows.subList(1, 3), s.read(sql -> s.changes.parts(sql, change)));

        // A range that comes to one row is that row and no more, and one that changes nothing is no row.
        BudgetRow shorter = new BudgetRow(groceries, feb, 35000L, Keeps.YEAR);
        s.write(sql -> s.budgets.until(sql, shorter, MAR));
        s.write(sql -> s.budgets.until(sql, shorter, MAR));
        assertEquals(List.of(Logged.budget(range, shorter)),
                s.log().subList(before + 3, s.log().size()).stream().map(ChangeEntry::detail).toList());
        assertEquals(-1, s.log().getLast().parent());

        // An end for January alone is one row too: February starts a row already, which brings the budget back.
        s.write(sql -> s.budgets.until(sql, BudgetRow.end(groceries, JAN), JAN));
        assertEquals(List.of(Logged.budget(new BudgetRow(groceries, JAN, 40000L, Keeps.ALWAYS),
                BudgetRow.end(groceries, JAN))),
                s.log().subList(before + 4, s.log().size()).stream().map(ChangeEntry::detail).toList());
    }

    @Test
    void whatABudgetKeepsIsStoredAsItsWordAndLogged() {
        set(groceries, JAN, 40000, Keeps.MONTH);
        set(groceries, MAR, 40000, Keeps.YEAR);
        set(groceries, JUN, 40000, Keeps.ALWAYS);
        assertEquals(List.of("month", "year", "always"), s.rows("SELECT keeps AS v FROM budget ORDER BY start_month"));
        assertEquals(List.of(Keeps.MONTH, Keeps.YEAR, Keeps.ALWAYS),
                s.read(sql -> s.budgets.of(sql, groceries)).stream().map(BudgetRow::keeps).toList());
        assertEquals(List.of(Logged.budget(null, new BudgetRow(groceries, JAN, 40000L, Keeps.MONTH)),
                Logged.budget(null, new BudgetRow(groceries, MAR, 40000L, Keeps.YEAR)),
                Logged.budget(null, new BudgetRow(groceries, JUN, 40000L, Keeps.ALWAYS))), log());
    }

    @Test
    void anAppliedFilePutsRowsAsTheyAreAndRemovesThem() {
        s.write(sql -> s.categories.setArchived(sql, groceries, true));
        BudgetRow first = new BudgetRow(groceries, JAN, 40000L, Keeps.ALWAYS);
        BudgetRow stray = BudgetRow.end(groceries, JUN.plusMonths(3));
        s.write(sql -> {
            s.budgets.put(sql, first);
            s.budgets.put(sql, first);
            s.budgets.put(sql, BudgetRow.end(groceries, MAR));
            s.budgets.put(sql, stray);
            s.budgets.remove(sql, groceries, MAR);
            return null;
        });
        assertEquals(List.of(first, stray), s.read(sql -> s.budgets.of(sql, groceries)));
        assertEquals(List.of(Logged.budget(null, first), Logged.budget(null, BudgetRow.end(groceries, MAR)),
                Logged.budget(null, stray), Logged.budget(BudgetRow.end(groceries, MAR), null)), log());

        assertEquals("There is no such budget row.", refusal(() -> s.write(sql -> {
            s.budgets.remove(sql, groceries, MAR);
            return null;
        })));
        assertEquals("There is no category 99.",
                refusal(() -> s.write(sql -> {
                    s.budgets.put(sql, new BudgetRow(99, JAN, 1L, Keeps.MONTH));
                    return null;
                })));
    }

    @Test
    void aChangeThatChangesNothingWritesNothing() {
        List<BudgetRow> rows = set(groceries, JAN, 40000, Keeps.ALWAYS);
        assertEquals(rows, set(groceries, JAN, 40000, Keeps.ALWAYS));
        assertEquals(1, log().size());

        assertEquals(List.of(), end(dining, MAR), "no budget at all");
        end(groceries, MAR);
        assertEquals(2, log().size());
        assertEquals(s.read(sql -> s.budgets.of(sql, groceries)), end(groceries, MAR), "ended there already");
        assertEquals(s.read(sql -> s.budgets.of(sql, groceries)), end(groceries, JUN), "ended before");
        assertEquals(2, log().size());
        assertEquals(2, s.read(sql -> s.budgets.of(sql, groceries)).size());
    }

    @Test
    void theRowsInForceAreEachCategorysLatestStartedOneUnlessItEnded() {
        set(groceries, JAN, 40000, Keeps.ALWAYS);
        set(groceries, MAR, 50000, Keeps.MONTH);
        set(dining, MAR, 12000, Keeps.ALWAYS);
        end(dining, JUN);
        set(dining, JUN.plusMonths(2), 9000, Keeps.MONTH);

        assertEquals(List.of(), s.read(sql -> s.budgets.inForce(sql, JAN.minusMonths(1))));
        assertEquals(List.of(new BudgetRow(groceries, JAN, 40000L, Keeps.ALWAYS)),
                s.read(sql -> s.budgets.inForce(sql, JAN.plusMonths(1))));
        assertEquals(List.of(new BudgetRow(groceries, MAR, 50000L, Keeps.MONTH),
                        new BudgetRow(dining, MAR, 12000L, Keeps.ALWAYS)),
                s.read(sql -> s.budgets.inForce(sql, MAR)));
        assertEquals(List.of(new BudgetRow(groceries, MAR, 50000L, Keeps.MONTH)),
                s.read(sql -> s.budgets.inForce(sql, JUN.plusMonths(1))));
        assertEquals(List.of(new BudgetRow(groceries, MAR, 50000L, Keeps.MONTH),
                        new BudgetRow(dining, JUN.plusMonths(2), 9000L, Keeps.MONTH)),
                s.read(sql -> s.budgets.inForce(sql, YearMonth.of(2031, 12))));
        assertEquals(5, s.read(s.budgets::all).size());
    }

    @Test
    void onlyAnExpenseCategoryThatIsNotArchivedTakesABudgetOfZeroOrMore() {
        assertEquals("Only an expense category can have a budget, and “Card Payments” is not one.",
                refusal(() -> set(payments, JAN, 40000, Keeps.MONTH)));
        assertEquals("Only an expense category can have a budget, and “Reimbursed” is not one.",
                refusal(() -> set(reimbursed, JAN, 40000, Keeps.MONTH)));
        assertEquals("A budget cannot be less than zero.", refusal(() -> set(groceries, JAN, -1, Keeps.MONTH)));
        assertEquals("There is no category 99.", refusal(() -> set(99, JAN, 40000, Keeps.MONTH)));
        assertEquals("There is no category 99.", refusal(() -> end(99, JAN)));
        assertEquals(List.of(new BudgetRow(groceries, JAN, 0L, Keeps.ALWAYS)), set(groceries, JAN, 0, Keeps.ALWAYS));

        s.write(sql -> s.categories.setArchived(sql, groceries, true));
        assertEquals("“Groceries” is archived and takes no new budget.",
                refusal(() -> set(groceries, MAR, 40000, Keeps.MONTH)));
        assertEquals("“Groceries” is archived and takes no new budget.",
                refusal(() -> set(groceries, JAN, 10000, Keeps.ALWAYS)));
        assertEquals(List.of(new BudgetRow(groceries, JAN, 0L, Keeps.ALWAYS)), s.read(s.budgets::all));
        assertEquals(1, log().size());
    }

    @Test
    void anArchivedCategoryKeepsItsRowsAndItsBudgetCanBeEnded() {
        set(groceries, JAN, 40000, Keeps.ALWAYS);
        s.write(sql -> s.categories.setArchived(sql, groceries, true));
        assertEquals(List.of(new BudgetRow(groceries, JAN, 40000L, Keeps.ALWAYS)),
                s.read(sql -> s.budgets.inForce(sql, MAR)));
        assertEquals(List.of(new BudgetRow(groceries, JAN, 40000L, Keeps.ALWAYS), BudgetRow.end(groceries, MAR)),
                end(groceries, MAR));
        assertEquals(List.of(), s.read(sql -> s.budgets.inForce(sql, MAR)));
    }
}
