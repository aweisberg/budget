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
import static budget.core.app.Pipeline.description;
import static budget.core.app.Pipeline.rule;
import static org.junit.jupiter.api.Assertions.assertEquals;

import budget.core.app.Pipeline.AfterA;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The view every report reads (03 §3), over the ledger of 02 §9, all invented: CAFE 14.25 twice, BOOKS 30.00,
 * GROCER 52.10.
 */
class AllocationViewTest {

    @TempDir
    Path home;

    Pipeline p;
    long groceries;
    long dining;

    @BeforeEach
    void open() {
        AfterA ledger = Pipeline.afterA(home);
        p = ledger.p();
        groceries = ledger.groceries();
        dining = ledger.dining();
        p.rules.add(rule(dining, null, description("cafe")));
        p.decisions.setCategory(ledger.grocer(), groceries);
    }

    @AfterEach
    void close() {
        p.close();
    }

    /** Cents per category id; the key null is uncategorised. */
    private Map<Long, Long> totals(String query) {
        Map<Long, Long> out = new HashMap<>();
        p.db.read(sql -> sql.query(query, r -> out.put(r.lngOrNull("category_id"), r.lng("cents"))));
        return out;
    }

    private Map<Long, Long> allocated() {
        return totals("SELECT category_id, SUM(amount_cents) AS cents FROM allocation GROUP BY category_id");
    }

    /**
     * The same from {@code txn_total}, leaving out transactions with no copy left: each under its reason or
     * category.
     */
    private Map<Long, Long> expected() {
        return totals("SELECT COALESCE(c.excluded_id, c.category_id) AS category_id, SUM(t.total_cents) AS cents "
                + "FROM txn_total t JOIN txn_class c ON c.txn_key = t.txn_key WHERE t.copies > 0 GROUP BY 1");
    }

    private static Map<Long, Long> cents(Long k1, long v1, Long k2, long v2, Long k3, long v3) {
        Map<Long, Long> m = new HashMap<>();
        m.put(k1, v1);
        m.put(k2, v2);
        m.put(k3, v3);
        return m;
    }

    @Test
    void eachCategoryGetsTheTotalsOfItsTransactionsAndUncategorisedIsNull() {
        assertEquals(cents(dining, -2850, groceries, -5210, null, -3000), allocated());
        assertEquals(expected(), allocated());
    }

    @Test
    void aHiddenCopyIsLeftOutAndATransactionHiddenWholeHasNoRow() {
        String cafe = p.key(CITI, "CAFE");
        p.decisions.setHiddenCount(cafe, 1);
        assertEquals(cents(dining, -1425, groceries, -5210, null, -3000), allocated());
        assertEquals(expected(), allocated());

        p.decisions.setHiddenCount(cafe, 2);
        Map<Long, Long> withoutCafe = new HashMap<>();
        withoutCafe.put(groceries, -5210L);
        withoutCafe.put(null, -3000L);
        assertEquals(withoutCafe, allocated());
        assertEquals(expected(), allocated());
        assertEquals(3, p.classes().size());

        p.decisions.setHiddenCount(cafe, 0);
        assertEquals(cents(dining, -2850, groceries, -5210, null, -3000), allocated());
    }

    /**
     * Leaving excluded categories out is the reports' job; the view carries them like any other (03 §1). An
     * excluded transaction is under its reason there, whatever its category.
     */
    @Test
    void aReasonIsGivenByARuleOrADecisionAndTheViewHasTheAmountsUnderIt() {
        long reimbursed = p.category("Reimbursed");
        p.rules.add(rule(reimbursed, null, description("books")));
        p.decisions.setExcluded(p.key(CITI, "GROCER"), reimbursed);
        p.decisions.setExcluded(p.key(CITI, "CAFE"), reimbursed);
        assertEquals("none | Books | none | 2 | excluded as Reimbursed", p.classified(CITI).get("BOOKS"));
        assertEquals("Groceries | Grocer | manual | - | excluded as Reimbursed", p.classified(CITI).get("GROCER"));
        assertEquals("Dining Out | Cafe | rule | 1 | excluded as Reimbursed", p.classified(CITI).get("CAFE"));
        assertEquals(Map.of(reimbursed, -11060L), allocated());
        assertEquals(expected(), allocated());
        p.decisions.setExcluded(p.key(CITI, "CAFE"), null);
        assertEquals(Map.of(dining, -2850L, reimbursed, -8210L), allocated());
        assertEquals(expected(), allocated());

        Map<Long, Boolean> counts = new HashMap<>();
        p.categories.all().forEach(c -> counts.put(c.id(), c.kind().counts()));
        assertEquals(-2850, allocated().entrySet().stream().filter(e -> counts.get(e.getKey()))
                .mapToLong(Map.Entry::getValue).sum());
    }

    @Test
    void theViewFollowsRulesDecisionsAndImports() {
        p.decisions.setCategory(p.key(CITI, "BOOKS"), dining);
        assertEquals(Map.of(dining, -5850L, groceries, -5210L), allocated());

        p.upload(Pipeline.B_AT, Pipeline.B, "b.csv");
        assertEquals(cents(dining, -2850, groceries, -10420, null, -7100), allocated());
        assertEquals(expected(), allocated());
        long ledger = p.db.read(sql -> sql.one("SELECT SUM(total_cents) AS n FROM txn_total", r -> r.lng("n")))
                .orElseThrow();
        assertEquals(ledger, allocated().values().stream().mapToLong(Long::longValue).sum());
    }
}
