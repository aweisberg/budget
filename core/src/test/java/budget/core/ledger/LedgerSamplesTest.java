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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.Samples;
import budget.core.Samples.Sample;
import budget.core.ingest.Observation;
import budget.core.ingest.ParsedFile;
import budget.core.ingest.SourceFormat;
import budget.core.ingest.Status;
import budget.core.ingest.formats.Formats;
import budget.core.ingest.formats.robinhood.RobinhoodCardCsv;
import budget.core.model.TxnKey;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** Reconciles every committed sample of each format as one account. Messages name files only, never rows. */
class LedgerSamplesTest {
    private static final String ACCOUNT = "sample";

    private final Reconciler reconciler = new Reconciler();

    static Stream<SourceFormat> formats() {
        return Formats.all().stream();
    }

    /** The format's samples in name order, received an hour apart in that order. */
    private static List<LedgerFile> samples(SourceFormat format) {
        List<LedgerFile> files = new ArrayList<>();
        for (Sample s : Samples.of(format.id())) {
            ParsedFile parsed = format.parse(s.bytes());
            assertTrue(parsed.checks().stream().allMatch(c -> c.passed()), s.name());
            files.add(new LedgerFile(s.name(), s.sha256(),
                    Instant.parse("2026-12-01T00:00:00Z").plusSeconds(3600L * files.size()), parsed.observations()));
        }
        assertTrue(files.size() >= 2, format.id());
        return files;
    }

    private static Map<String, Integer> counts(LedgerFile f, Status status) {
        Map<String, Integer> counts = new HashMap<>();
        f.observations().stream().filter(o -> o.status() == status)
                .forEach(o -> counts.merge(o.identity(), 1, Integer::sum));
        return counts;
    }

    private static TxnKey posted(String identity) {
        return TxnKey.of(ACCOUNT, TxnKey.POSTED, identity);
    }

    @ParameterizedTest
    @MethodSource("formats")
    void samplesReconcileAsOneAccount(SourceFormat format) throws Exception {
        List<LedgerFile> files = samples(format);
        List<LedgerTxn> ledger = reconciler.reconcile(ACCOUNT, files);

        Map<TxnKey, Integer> largest = new HashMap<>();
        for (LedgerFile f : files) {
            counts(f, Status.POSTED).forEach((id, n) -> largest.merge(posted(id), n, Math::max));
        }
        Map<TxnKey, Integer> actual = new HashMap<>();
        ledger.stream().filter(t -> t.status() == Status.POSTED).forEach(t -> actual.put(t.key(), t.count()));
        int superseded = 0;
        for (Map.Entry<TxnKey, Integer> e : largest.entrySet()) {
            superseded += e.getValue() - actual.getOrDefault(e.getKey(), 0);
        }
        assertEquals(0, superseded, format.id() + ": sample rows superseded");
        assertTrue(largest.equals(actual),
                format.id() + ": posted transactions are not one per identity at the largest count");

        assertTrue(ledger.equals(reconciler.reconcile(ACCOUNT, files.reversed())),
                format.id() + ": order changes the ledger");

        for (LedgerFile f : files) {
            long rows = f.observations().stream().filter(o -> o.status() == Status.POSTED)
                    .mapToLong(Observation::amountCents).sum();
            long total = reconciler.reconcile(ACCOUNT, List.of(f)).stream().filter(t -> t.status() == Status.POSTED)
                    .mapToLong(t -> t.amountCents() * t.count()).sum();
            assertTrue(rows == total, f.ref() + ": single-file total differs from its posted rows");
        }
    }

    /** Samples are received in name order, so the last one in the list ranks highest. */
    @Test
    void robinhoodPendingIsDecidedByTheNewestExportThatReachesItsDay() throws Exception {
        List<LedgerFile> files = samples(new RobinhoodCardCsv());
        Map<TxnKey, String> expected = new HashMap<>();
        Set<TxnKey> ended = new HashSet<>();
        for (LedgerFile f : files) {
            f.observations().stream().filter(o -> o.status() == Status.PENDING).forEach(o -> {
                TxnKey key = TxnKey.of(ACCOUNT, TxnKey.PENDING, o.identity());
                LedgerFile decides = files.reversed().stream().filter(g -> g.observations().stream()
                        .anyMatch(x -> !x.date().isBefore(o.date()))).findFirst().orElseThrow();
                if (counts(decides, Status.PENDING).containsKey(o.identity())) {
                    expected.put(key, decides.ref());
                } else {
                    ended.add(key);
                }
            });
        }
        assertFalse(ended.isEmpty(), "the samples should hold pending rows that a newer export no longer lists");

        Map<TxnKey, String> actual = new HashMap<>();
        reconciler.reconcile(ACCOUNT, files).stream().filter(t -> t.status() == Status.PENDING)
                .forEach(t -> actual.put(t.key(), t.newestFileRef()));
        assertTrue(actual.equals(expected), "pending transactions differ from the deciding exports' pending rows");
    }
}
