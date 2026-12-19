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

package budget.core.ledger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.ingest.Status;
import budget.core.model.TxnKey;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class LedgerDiffTest {
    private static final TxnKey K1 = TxnKey.of("acct", TxnKey.POSTED, "v1\u001Fone");
    private static final TxnKey K2 = TxnKey.of("acct", TxnKey.POSTED, "v1\u001Ftwo");
    private static final LocalDate DAY = LocalDate.of(2026, 3, 9);
    private static final List<Source> SOURCES = List.of(new Source("a", 2), new Source("a", 3));

    private static LedgerTxn txn(TxnKey key, int seq) {
        return new LedgerTxn(key, "acct", Status.POSTED, DAY, -1425, 2, "CAFE", "Cafe", Map.of("type", "Purchase"),
                "a", seq, SOURCES);
    }

    private static final LedgerTxn T = txn(K1, 1);

    @Test
    void equalLedgersGiveNothing() {
        LedgerDiff d = LedgerDiff.diff(List.of(T, txn(K2, 2)), List.of(T, txn(K2, 2)));
        assertTrue(d.isEmpty());
        assertEquals(List.of(), d.add());
        assertEquals(Map.of(), d.newSources());
        assertTrue(LedgerDiff.diff(List.of(), List.of()).isEmpty());
    }

    @Test
    void addCarriesTheComputedTransactionAndAllItsSources() {
        LedgerTxn two = txn(K2, 2);
        LedgerDiff d = LedgerDiff.diff(List.of(T), List.of(T, two));
        assertEquals(List.of(two), d.add());
        assertEquals(List.of(), d.change());
        assertEquals(List.of(), d.remove());
        assertEquals(Map.of(K2, SOURCES), d.newSources());
    }

    @Test
    void removeCarriesTheCurrentTransaction() {
        LedgerTxn two = txn(K2, 2);
        LedgerDiff d = LedgerDiff.diff(List.of(T, two), List.of(T));
        assertEquals(List.of(two), d.remove());
        assertEquals(List.of(), d.add());
        assertEquals(Map.of(), d.newSources());
    }

    @Test
    void aKeyThatComesBackIsAnAdd() {
        LedgerDiff removed = LedgerDiff.diff(List.of(T), List.of());
        LedgerDiff back = LedgerDiff.diff(List.of(), List.of(T));
        assertEquals(List.of(T), removed.remove());
        assertEquals(List.of(T), back.add());
        assertEquals(Map.of(K1, SOURCES), back.newSources());
    }

    @Test
    void everyStoredFieldIsAChange() {
        List<LedgerTxn> variants = List.of(
                new LedgerTxn(K1, "acct2", Status.POSTED, DAY, -1425, 2, "CAFE", "Cafe", T.attrs(), "a", 1,
                        SOURCES),
                new LedgerTxn(K1, "acct", Status.PENDING, DAY, -1425, 2, "CAFE", "Cafe", T.attrs(), "a", 1, SOURCES),
                new LedgerTxn(K1, "acct", Status.POSTED, DAY.plusDays(1), -1425, 2, "CAFE", "Cafe", T.attrs(), "a", 1,
                        SOURCES),
                new LedgerTxn(K1, "acct", Status.POSTED, DAY, -1426, 2, "CAFE", "Cafe", T.attrs(), "a", 1, SOURCES),
                new LedgerTxn(K1, "acct", Status.POSTED, DAY, -1425, 3, "CAFE", "Cafe", T.attrs(), "a", 1, SOURCES),
                new LedgerTxn(K1, "acct", Status.POSTED, DAY, -1425, 2, "CAFE 2", "Cafe", T.attrs(), "a", 1,
                        SOURCES),
                new LedgerTxn(K1, "acct", Status.POSTED, DAY, -1425, 2, "CAFE", "Cafe 2", T.attrs(), "a", 1,
                        SOURCES),
                new LedgerTxn(K1, "acct", Status.POSTED, DAY, -1425, 2, "CAFE", "Cafe", Map.of(), "a", 1, SOURCES));
        for (LedgerTxn v : variants) {
            LedgerDiff d = LedgerDiff.diff(List.of(T), List.of(v));
            assertEquals(List.of(v), d.change(), v.toString());
            assertEquals(List.of(), d.add());
            assertEquals(List.of(), d.remove());
            assertEquals(Map.of(), d.newSources());
        }
    }

    @Test
    void newestFileAndDisplayOrderAreNotAChange() {
        LedgerTxn other = new LedgerTxn(K1, "acct", Status.POSTED, DAY, -1425, 2, "CAFE", "Cafe", T.attrs(), "b", 7,
                SOURCES);
        assertTrue(LedgerDiff.diff(List.of(T), List.of(other)).isEmpty());
    }

    @Test
    void newSourcesAloneAreNotAChange() {
        Source fresh = new Source("b", 7);
        LedgerTxn more = T.withSources(List.of(SOURCES.get(0), fresh, SOURCES.get(1)));
        LedgerDiff d = LedgerDiff.diff(List.of(T), List.of(more));
        assertEquals(List.of(), d.change());
        assertEquals(Map.of(K1, List.of(fresh)), d.newSources());
        assertTrue(LedgerDiff.diff(List.of(more), List.of(T)).isEmpty());
    }

    @Test
    void aLedgerWithAKeyTwiceIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> LedgerDiff.diff(List.of(T, T), List.of()));
    }
}
