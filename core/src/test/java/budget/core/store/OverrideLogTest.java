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

import static budget.core.store.Store.txn;
import static org.junit.jupiter.api.Assertions.assertEquals;

import budget.core.model.ChangeKind;
import budget.core.model.TxnOp;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class OverrideLogTest extends WithStore {
    @BeforeEach
    void aTransactionAndTwoCategories() {
        s.account("chk");
        long c = s.change(ChangeKind.IMPORT);
        s.write(sql -> {
            sql.update("INSERT INTO category (id, name, kind) VALUES (1, 'Groceries', 'expense'), "
                    + "(2, 'Household', 'expense')");
            TxnVersion two = txn("tA", c, TxnOp.ADD, null, -500);
            return s.txns.append(sql, new TxnVersion(two.key(), c, two.op(), null, two.accountId(), two.status(),
                    two.date(), -500, 2, two.description(), two.merchantHint(), "{}"));
        });
    }

    @Test
    void theLastOfThreeEditsIsCurrentAndTheWholeTotalIsInItsCategory() {
        long o1 = append(
                new OverrideVersion("tA", s.change(ChangeKind.DECISION), null, 1L, null, "Shop", null, 0, null));
        long o2 = append(
                new OverrideVersion("tA", s.change(ChangeKind.DECISION), o1, 2L, null, "Shop", "two", 0, null));
        OverrideVersion third =
                new OverrideVersion("tA", s.change(ChangeKind.DECISION), o2, 2L, null, "Shop", "one", 1, null);
        long o3 = append(third);

        assertEquals(new Stored<>(o3, third), s.read(sql -> s.overrides.current(sql, "tA")).orElseThrow());
        List<Stored<OverrideVersion>> history = s.read(sql -> s.overrides.history(sql, "tA"));
        assertEquals(List.of(o1, o2, o3), history.stream().map(Stored::id).toList());

        s.write(sql -> sql.update(
                "INSERT INTO txn_class (txn_key, category_id, merchant, source) VALUES ('tA', 2, 'Shop', 'manual')"));
        assertEquals(List.of("tA 1 -500"),
                s.rows("SELECT txn_key || ' ' || copies || ' ' || total_cents AS v FROM txn_total"));
        assertEquals(List.of("tA 2 -500"),
                s.rows("SELECT txn_key || ' ' || category_id || ' ' || amount_cents AS v FROM allocation"));

        // Nothing is hidden: both copies, whole, in the one category.
        append(new OverrideVersion("tA", s.change(ChangeKind.DECISION), o3, 2L, null, "Shop", "one", 0, null));
        assertEquals(List.of("tA 2 -1000"),
                s.rows("SELECT txn_key || ' ' || category_id || ' ' || amount_cents AS v FROM allocation"));
    }

    @Test
    void hidingEveryCopyLeavesNoAllocation() {
        append(new OverrideVersion("tA", s.change(ChangeKind.DECISION), null, 1L, null, null, null, 2, null));
        s.write(sql -> sql.update(
                "INSERT INTO txn_class (txn_key, category_id, merchant, source) VALUES ('tA', 1, 'Shop', 'manual')"));
        assertEquals(List.of("tA 0 0"),
                s.rows("SELECT txn_key || ' ' || copies || ' ' || total_cents AS v FROM txn_total"));
        assertEquals(List.of(), s.rows("SELECT txn_key AS v FROM allocation"));
    }

    private long append(OverrideVersion o) {
        return s.write(sql -> s.overrides.append(sql, o));
    }
}
