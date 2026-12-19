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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.model.ChangeKind;
import budget.core.model.TxnOp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class TxnLogTest extends WithStore {
    long file;

    @BeforeEach
    void anAccountAndAFile() {
        s.account("chk");
        file = s.file(Store.sha('a'));
    }

    @Test
    void addChangeRemoveAddAgain() {
        long v1 = append(txn("tA", s.change(ChangeKind.IMPORT), TxnOp.ADD, null, -500));
        assertEquals(-500, current().orElseThrow().value().amountCents());

        long v2 = append(txn("tA", s.change(ChangeKind.IMPORT), TxnOp.CHANGE, v1, -700));
        assertEquals(v2, current().orElseThrow().id());
        assertEquals(-700, current().orElseThrow().value().amountCents());

        long v3 = append(txn("tA", s.change(ChangeKind.WITHDRAW), TxnOp.REMOVE, v2, -700));
        assertTrue(current().isEmpty());
        assertEquals(List.of(), s.read(sql -> s.txns.current(sql, "chk")));

        long v4 = append(txn("tA", s.change(ChangeKind.IMPORT), TxnOp.ADD, v3, -700));
        assertEquals(v4, current().orElseThrow().id());
        assertEquals(List.of(v4), s.read(sql -> s.txns.current(sql, "chk")).stream().map(Stored::id).toList());

        List<Stored<TxnVersion>> history = s.read(sql -> s.txns.history(sql, "tA"));
        assertEquals(List.of(v1, v2, v3, v4), history.stream().map(Stored::id).toList());
        assertNull(history.get(0).value().prevId());
        for (int i = 1; i < history.size(); i++) {
            assertEquals(history.get(i - 1).id(), history.get(i).value().prevId());
        }
        assertEquals(List.of(TxnOp.ADD, TxnOp.CHANGE, TxnOp.REMOVE, TxnOp.ADD),
                history.stream().map(h -> h.value().op()).toList());
        assertEquals(txn("tA", history.get(0).value().changeId(), TxnOp.ADD, null, -500), history.get(0).value());
    }

    @Test
    void aVersionIsReplacedOnce() {
        long v1 = append(txn("tA", s.change(ChangeKind.IMPORT), TxnOp.ADD, null, -500));
        long c = s.change(ChangeKind.IMPORT);
        append(txn("tA", c, TxnOp.CHANGE, v1, -600));
        assertThrows(StoreException.class, () -> append(txn("tA", c, TxnOp.CHANGE, v1, -800)));
        assertEquals(-600, current().orElseThrow().value().amountCents());
    }

    @Test
    void sourcesAreAddedOnly() {
        long c = s.change(ChangeKind.IMPORT);
        List<Long> raw = s.write(sql -> s.raw.appendParse(sql, file, c, List.of(RawLogTest.row(2, -500),
                RawLogTest.row(3, -500))));
        s.write(sql -> {
            s.sources.add(sql, "tA", raw.get(1));
            s.sources.add(sql, "tA", raw.get(0));
            s.sources.add(sql, "tA", raw.get(1));
            return null;
        });
        assertEquals(raw, s.read(sql -> s.sources.byKey(sql, "tA")));
    }

    private long append(TxnVersion v) {
        return s.write(sql -> s.txns.append(sql, v));
    }

    private Optional<Stored<TxnVersion>> current() {
        return s.read(sql -> s.txns.currentByKey(sql, "tA"));
    }
}
