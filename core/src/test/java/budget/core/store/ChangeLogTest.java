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

import budget.core.classify.CategoryKind;
import budget.core.classify.CategorySpec;
import budget.core.model.ChangeKind;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class ChangeLogTest extends WithStore {
    @Test
    void thePartsOfAChangeCarryItsIdAndAreReadBackInOrder() {
        long before = s.change(ChangeKind.IMPORT);
        long parent = s.write(sql -> s.changes.append(sql, ChangeKind.APPLY, null, "{\"sha256\":\"abc\"}"));
        Stores parts = s.stores.under(parent);
        s.write(sql -> {
            parts.changes().append(sql, ChangeKind.RULE, null, "{}");
            parts.categories().insert(sql, new CategorySpec("Groceries", "Food", CategoryKind.EXPENSE, 1));
            return null;
        });
        long after = s.change(ChangeKind.CATEGORY);

        List<ChangeEntry> read = s.read(sql -> s.changes.parts(sql, parent));
        assertEquals(List.of(parent + 1, parent + 2), read.stream().map(ChangeEntry::id).toList());
        assertEquals("{\"parent\":" + parent + "}", read.get(0).detailJson());
        assertEquals("{\"before\":null,\"after\":{\"id\":1,\"name\":\"Groceries\",\"grp\":\"Food\",\"kind\":\"expense\","
                + "\"archived\":0,\"sort_order\":1},\"parent\":" + parent + "}", read.get(1).detailJson());
        assertEquals("{\"sha256\":\"abc\"}", s.read(sql -> s.changes.byId(sql, parent)).orElseThrow().detailJson());
        assertEquals(List.of(), s.read(sql -> s.changes.parts(sql, before)));
        assertEquals(List.of(), s.read(sql -> s.changes.parts(sql, after)));
        assertEquals(Store.NOW, read.get(0).at());
    }

    @Test
    void theFirstRowAfterAnotherIsTheNextThatWasAppendedAndThereIsNoneAfterTheLast() {
        assertEquals(Optional.empty(), s.read(sql -> s.changes.firstAfter(sql, 0)));
        long first = s.change(ChangeKind.IMPORT);
        long second = s.change(ChangeKind.RULE);
        long third = s.change(ChangeKind.CATEGORY);

        assertEquals(List.of(first, second, third), Stream.of(0L, first, second)
                .map(id -> s.read(sql -> s.changes.firstAfter(sql, id)).orElseThrow().id()).toList());
        assertEquals(Optional.empty(), s.read(sql -> s.changes.firstAfter(sql, third)));
    }
}
