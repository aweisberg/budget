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

import static org.junit.jupiter.api.Assertions.assertEquals;

import budget.core.classify.Classification;
import budget.core.classify.Classification.Source;
import budget.core.ingest.Status;
import budget.core.model.ChangeKind;
import budget.core.model.TxnOp;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class TxnClassesTest extends WithStore {
    @Test
    void putReplacesAndRemoveForgets() {
        s.write(sql -> sql.update("INSERT INTO category (id, name, kind) VALUES (1, 'Dining Out', 'expense')"));
        Classification none = new Classification(null, "Corner Shop", Source.NONE, null);
        Classification ruled = new Classification(1L, "Willow Kettle", Source.RULE, 4L);
        Classification manual = new Classification(1L, "Corner Shop", Source.MANUAL, null);
        s.write(sql -> {
            s.classes.put(sql, "tA", none);
            s.classes.put(sql, "tB", ruled);
            s.classes.put(sql, "tA", manual);
            return null;
        });
        assertEquals(Map.of("tA", manual, "tB", ruled), s.read(s.classes::all));
        assertEquals(Optional.of(ruled), s.read(sql -> s.classes.byKey(sql, "tB")));
        s.write(sql -> {
            s.classes.remove(sql, "tB");
            s.classes.remove(sql, "tZ");
            return null;
        });
        assertEquals(Map.of("tA", manual), s.read(s.classes::all));
        assertEquals(Optional.empty(), s.read(sql -> s.classes.byKey(sql, "tB")));

        // A card payment names the card it pays, and a row that stops being one no longer does.
        s.account("card");
        Classification payment = new Classification(null, null, "Autopay", Source.PAYMENT, 4L, "card");
        s.write(sql -> {
            s.classes.put(sql, "tA", payment);
            return null;
        });
        assertEquals(Optional.of(payment), s.read(sql -> s.classes.byKey(sql, "tA")));
        s.write(sql -> {
            s.classes.put(sql, "tA", none);
            return null;
        });
        assertEquals(Map.of("tA", none), s.read(s.classes::all));
        assertEquals(1, s.log().size(), "the account, and nothing for the cache");
    }

    private List<Long> used(String merchantHint, String description, String exceptKey) {
        return s.read(sql -> s.classes.categoriesUsedWith(sql, merchantHint, description, exceptKey));
    }

    @Test
    void theCategoriesUsedWithAMerchantTextAreTheMostUsedFirstAndOnlyOfCurrentTransactions() {
        s.account("chk");
        long change = s.change(ChangeKind.IMPORT);
        s.write(sql -> sql.update("INSERT INTO category (id, name, kind) VALUES (1, 'Dining Out', 'expense'), "
                + "(2, 'Groceries', 'expense'), (3, 'Household', 'expense')"));
        String[][] txns = {
            {"tA", "CORNER SHOP", "CORNER SHOP 0412", "2"}, {"tB", "CORNER SHOP", "CORNER SHOP 0419", "1"},
            {"tC", "CORNER SHOP", "CORNER SHOP 0426", "1"}, {"tD", "CORNER SHOP", "CORNER SHOP 0503", null},
            {"tE", "WILLOW KETTLE", "WILLOW KETTLE", "3"}, {"tF", "CORNER SHOP", "CORNER SHOP 0510", "3"},
            {"tG", "", "CHECK 1041", "2"}, {"tH", "", "CHECK 1041", "2"}, {"tI", "", "CHECK 1042", "1"}};
        s.write(sql -> {
            for (String[] t : txns) {
                long id = s.txns.append(sql, new TxnVersion(t[0], change, TxnOp.ADD, null, "chk", Status.POSTED,
                        LocalDate.of(2026, 11, 3), -1200, 1, t[2], t[1], "{}"));
                s.classes.put(sql, t[0], new Classification(t[3] == null ? null : Long.valueOf(t[3]), t[1],
                        t[3] == null ? Source.NONE : Source.MANUAL, null));
                if (t[0].equals("tF")) {
                    s.txns.append(sql, new TxnVersion("tF", change, TxnOp.REMOVE, id, "chk", Status.POSTED,
                            LocalDate.of(2026, 11, 3), -1200, 1, t[2], t[1], "{}"));
                }
            }
            return null;
        });
        assertEquals(List.of(1L, 2L), used("CORNER SHOP", null, "tD"));
        assertEquals(List.of(1L), used("CORNER SHOP", null, "tA"));
        assertEquals(List.of(1L, 2L), used("CORNER SHOP", null, "tB"));
        assertEquals(List.of(), used("WILLOW KETTLE", null, "tE"));
        assertEquals(List.of(), used("NO SUCH", null, "tA"));
        // With no merchant text the description stands in, or every such transaction would be alike.
        assertEquals(List.of(2L), used("", "CHECK 1041", "tG"));
        assertEquals(List.of(), used("", "CHECK 1042", "tI"));
        assertEquals(List.of(2L, 1L), used("", null, "tZ"));
    }
}
