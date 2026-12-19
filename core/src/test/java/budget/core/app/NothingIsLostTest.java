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
import static budget.core.app.Pipeline.citi;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import budget.core.app.ImportReport.Outcome;
import budget.core.ledger.Reconciler;
import budget.core.model.TxnOp;
import budget.core.store.Stored;
import budget.core.store.TxnVersion;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Property 9 of 02 §4.1, and property 8 after every step. */
class NothingIsLostTest {

    @TempDir
    Path home;

    /** The log and the ledger as they stood right after one change. */
    private record Snapshot(long changeId, List<Stored<TxnVersion>> log, List<Stored<TxnVersion>> current) {}

    @Test
    void everyVersionStaysAndReplayGivesEachEarlierLedger() {
        byte[] bWithCrLf = new String(Pipeline.B, StandardCharsets.UTF_8).replace("\n", "\r\n")
                .getBytes(StandardCharsets.UTF_8);
        try (Pipeline p = Pipeline.withCiti(home)) {
            LedgerService check = new LedgerService(p.stores, new Reconciler());
            List<Snapshot> snapshots = new ArrayList<>();
            List<Runnable> steps = List.of(
                    () -> accepted(p.upload(Pipeline.A_AT, Pipeline.A, "a.csv")),
                    () -> accepted(p.upload(Pipeline.B_AT, Pipeline.B, "b.csv")),
                    () -> accepted(p.upload("2024-04-10T20:00:00Z", citi(
                            "Pending,04/08/2024,TEA,5.00,",
                            "Cleared,04/05/2024,CAFE,4.00,",
                            "Cleared,03/28/2024,FUEL,41.00,"), "c.csv")),
                    () -> p.ingest.withdraw(2),
                    () -> accepted(p.upload("2024-04-12T20:00:00Z", bWithCrLf, "b-again.csv")),
                    () -> accepted(p.upload("2026-12-07T12:00:00Z", Pipeline.B, "b-restored.csv")),
                    () -> accepted(p.upload("2024-04-16T20:00:00Z", citi(
                            "Cleared,04/15/2024,GAS,30.00,",
                            "Cleared,04/08/2024,TEA,5.00,",
                            "Cleared,04/05/2024,CAFE,4.00,"), "d.csv")));
            for (Runnable step : steps) {
                step.run();
                snapshots.add(new Snapshot(p.lastChange(), p.all(), p.current(CITI)));
                LedgerChange recomputed = p.db.read(sql -> check.preview(sql, CITI, 1));
                assertEquals(List.of(0, 0, 0),
                        List.of(recomputed.adds(), recomputed.changes(), recomputed.removes()), "current = computed");
            }

            List<Stored<TxnVersion>> log = p.all();
            for (Snapshot s : snapshots) {
                assertEquals(s.log(), log.subList(0, s.log().size()), "change " + s.changeId());
                assertEquals(byKey(s.current()), replay(log, s.changeId()), "change " + s.changeId());
            }
            assertNotEquals(snapshots.get(2).current(), snapshots.get(3).current());
            long books = log.stream().filter(v -> v.value().description().equals("BOOKS")).count();
            assertEquals(4, books, "added, removed by b, back on withdrawal, removed by b-again");
        }
    }

    private static void accepted(ImportReport r) {
        assertEquals(Outcome.ACCEPTED, r.outcome(), r.file().originalName());
    }

    /** The ledger after {@code changeId}: each key's newest version up to it, unless that is a removal. */
    private static List<Stored<TxnVersion>> replay(List<Stored<TxnVersion>> log, long changeId) {
        Map<String, Stored<TxnVersion>> latest = new LinkedHashMap<>();
        log.stream().filter(v -> v.value().changeId() <= changeId).forEach(v -> latest.put(v.value().key(), v));
        return byKey(latest.values().stream().filter(v -> v.value().op() != TxnOp.REMOVE).toList());
    }

    private static List<Stored<TxnVersion>> byKey(List<Stored<TxnVersion>> rows) {
        return rows.stream().sorted(Comparator.comparing((Stored<TxnVersion> v) -> v.value().key())).toList();
    }
}
