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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.ingest.Identity;
import budget.core.ingest.Observation;
import budget.core.ingest.Status;
import budget.core.model.TxnKey;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** The seven properties of 02 §4 over generated histories cut into overlapping exports. */
class ReconcilerPropertiesTest {
    private static final String ACCOUNT = "acct";
    private static final String[] TEXT = {"CAFE", "BOOKS", "FUEL", "GROCER", "TRAIN", "PHARMACY"};
    private static final long[] CENTS = {-425, -1999, -5210, 1500, -300};

    private final Reconciler reconciler = new Reconciler();

    static LongStream seeds() {
        return LongStream.rangeClosed(1, 32);
    }

    /** A true posted history, day by day in chronological order, and the export files cut from it. */
    record Generated(List<Observation> history, List<LedgerFile> files) {}

    static Generated generate(long seed) {
        Random rnd = new Random(seed);
        int days = 15 + rnd.nextInt(20);
        LocalDate start = LocalDate.of(2026, 1, 1);
        List<List<Observation>> byDay = new ArrayList<>();
        int row = 0;
        for (int d = 0; d < days; d++) {
            List<Observation> rows = new ArrayList<>();
            int n = rnd.nextInt(5);
            for (int i = 0; i < n; i++) {
                String text = TEXT[rnd.nextInt(TEXT.length)];
                long cents = CENTS[rnd.nextInt(CENTS.length)];
                int copies = rnd.nextInt(4) == 0 ? 2 + rnd.nextInt(3) : 1;
                for (int c = 0; c < copies; c++) {
                    rows.add(obs(Status.POSTED, start.plusDays(d), text, cents, row++));
                }
            }
            if (rnd.nextBoolean()) {
                Collections.shuffle(rows, rnd);
            }
            byDay.add(rows);
        }

        // Ends strictly increase and each file starts no later than the previous one ends. A file may stop
        // partway through its last day, and start partway through its first day where the previous file has
        // that day strictly inside it. So every day is complete in some file, and every day a file covers is
        // complete in it. Files are received in the order of their ends, on distinct days.
        int k = 3 + rnd.nextInt(4);
        int[] ends = rnd.ints(1, days - 1).distinct().limit(k - 1).sorted().toArray();
        ends = IntStream.concat(IntStream.of(ends), IntStream.of(days - 1)).toArray();
        List<LedgerFile> files = new ArrayList<>();
        int previousStart = 0;
        int previousEnd = 0;
        for (int i = 0; i < k; i++) {
            int from = i == 0 ? 0 : rnd.nextInt(previousEnd + 1);
            List<Observation> obs = new ArrayList<>();
            List<Observation> first = byDay.get(from);
            boolean partial = i > 0 && previousStart < from && from < previousEnd && rnd.nextBoolean();
            obs.addAll(partial ? first.subList(rnd.nextInt(first.size() + 1), first.size()) : first);
            for (int d = from + 1; d < ends[i]; d++) {
                obs.addAll(byDay.get(d));
            }
            List<Observation> last = byDay.get(ends[i]);
            obs.addAll(i == k - 1 ? last : last.subList(0, rnd.nextInt(last.size() + 1)));
            int pendings = rnd.nextInt(3);
            for (int p = 0; p < pendings; p++) {
                LocalDate date = start.plusDays(Math.max(from, ends[i] - rnd.nextInt(3)));
                obs.add(obs(Status.PENDING, date, TEXT[rnd.nextInt(TEXT.length)], CENTS[rnd.nextInt(2)], row++));
            }
            List<Observation> numbered = new ArrayList<>();
            for (Observation o : obs) {
                numbered.add(new Observation(numbered.size() + 2, o.status(), o.date(), o.amountCents(),
                        o.description(), o.merchantHint(), o.identity(), o.attrs()));
            }
            Instant received = start.plusDays(ends[i] + 1).atStartOfDay().toInstant(ZoneOffset.UTC)
                    .plusSeconds(rnd.nextInt(86_400));
            files.add(new LedgerFile("f" + i, "sha-" + seed + "-" + i, received, numbered));
            previousStart = from;
            previousEnd = ends[i];
        }
        return new Generated(byDay.stream().flatMap(List::stream).toList(), files);
    }

    private static Observation obs(Status status, LocalDate date, String text, long cents, int row) {
        return new Observation(0, status, date, cents, text, text, Identity.v1(date, text, cents),
                Map.of("row", Integer.toString(row), "kind", "card"));
    }

    private List<LedgerTxn> reconcile(List<LedgerFile> files) {
        return reconciler.reconcile(ACCOUNT, files);
    }

    private static List<LedgerTxn> posted(List<LedgerTxn> ledger) {
        return ledger.stream().filter(t -> t.status() == Status.POSTED).toList();
    }

    private static Map<String, Integer> postedCounts(List<Observation> obs) {
        Map<String, Integer> counts = new HashMap<>();
        obs.stream().filter(o -> o.status() == Status.POSTED).forEach(o -> counts.merge(o.identity(), 1, Integer::sum));
        return counts;
    }

    private static TxnKey key(String identity) {
        return TxnKey.of(ACCOUNT, TxnKey.POSTED, identity);
    }

    /** Every subset of the files, in rank-independent list order. */
    private static List<List<LedgerFile>> subsets(List<LedgerFile> files) {
        List<List<LedgerFile>> out = new ArrayList<>();
        for (int mask = 0; mask < 1 << files.size(); mask++) {
            int m = mask;
            out.add(IntStream.range(0, files.size()).filter(i -> (m & 1 << i) != 0).mapToObj(files::get).toList());
        }
        return out;
    }

    /** Everything but provenance: the sources and which file is the newest to list the transaction. */
    private static List<LedgerTxn> withoutProvenance(List<LedgerTxn> ledger) {
        return ledger.stream().map(t -> new LedgerTxn(t.key(), t.accountId(), t.status(), t.date(), t.amountCents(),
                t.count(), t.description(), t.merchantHint(), t.attrs(), "", t.seq(), List.of()))
                .toList();
    }

    @ParameterizedTest
    @MethodSource("seeds")
    void idempotent(long seed) {
        List<LedgerFile> files = generate(seed).files();
        List<LedgerTxn> ledger = reconcile(files);
        assertEquals(ledger, reconcile(files));
        List<LedgerFile> again = new ArrayList<>(files);
        again.add(files.getFirst());
        assertThrows(IllegalArgumentException.class, () -> reconcile(again));

        LedgerFile newest = files.getLast();
        List<LedgerFile> reExported = new ArrayList<>(files);
        reExported.add(new LedgerFile("copy", "sha-copy", newest.receivedAt().plusSeconds(60), newest.observations()));
        assertEquals(withoutProvenance(ledger), withoutProvenance(reconcile(reExported)));
    }

    @ParameterizedTest
    @MethodSource("seeds")
    void orderIndependent(long seed) {
        List<LedgerFile> files = generate(seed).files();
        List<LedgerTxn> expected = reconcile(files);
        List<List<LedgerFile>> orders = new ArrayList<>();
        if (files.size() <= 4) {
            permutations(new ArrayList<>(files), 0, orders);
        } else {
            Random rnd = new Random(seed);
            for (int i = 0; i < 20; i++) {
                List<LedgerFile> shuffled = new ArrayList<>(files);
                Collections.shuffle(shuffled, rnd);
                orders.add(shuffled);
            }
        }
        for (List<LedgerFile> order : orders) {
            assertEquals(expected, reconcile(order));
        }
    }

    private static void permutations(List<LedgerFile> files, int from, List<List<LedgerFile>> out) {
        if (from == files.size()) {
            out.add(List.copyOf(files));
            return;
        }
        for (int i = from; i < files.size(); i++) {
            Collections.swap(files, from, i);
            permutations(files, from + 1, out);
            Collections.swap(files, from, i);
        }
    }

    @ParameterizedTest
    @MethodSource("seeds")
    void monotoneWhereNotCovered(long seed) {
        List<LedgerFile> files = generate(seed).files();
        for (List<LedgerFile> subset : subsets(files)) {
            List<LedgerTxn> before = posted(reconcile(subset));
            for (LedgerFile added : files) {
                if (subset.contains(added)) {
                    continue;
                }
                List<LedgerFile> more = new ArrayList<>(subset);
                more.add(added);
                Map<TxnKey, Integer> after = new HashMap<>();
                posted(reconcile(more)).forEach(t -> after.put(t.key(), t.count()));
                for (LedgerTxn t : before) {
                    if (!covers(added, t.date())) {
                        assertTrue(after.getOrDefault(t.key(), 0) >= t.count(), t.key().value());
                    }
                }
            }
        }
    }

    /** Strictly inside the file's posted dates. */
    private static boolean covers(LedgerFile f, LocalDate date) {
        List<LocalDate> dates = f.observations().stream().filter(o -> o.status() == Status.POSTED)
                .map(Observation::date).sorted().toList();
        return !dates.isEmpty() && dates.getFirst().isBefore(date) && date.isBefore(dates.getLast());
    }

    /** 02 §4's count rule, written out naively: the files oldest first, as the rank orders them. */
    private static Map<TxnKey, Integer> expectedCounts(List<LedgerFile> files) {
        List<LedgerFile> ranked = files.stream().sorted(Comparator.comparing(LedgerFile::receivedAt)
                .thenComparing(LedgerFile::sha256)).toList();
        Map<String, LocalDate> dates = new HashMap<>();
        ranked.forEach(f -> f.observations().stream().filter(o -> o.status() == Status.POSTED)
                .forEach(o -> dates.put(o.identity(), o.date())));
        Map<TxnKey, Integer> expected = new HashMap<>();
        dates.forEach((id, date) -> {
            int from = -1;
            for (int i = 0; i < ranked.size(); i++) {
                if (covers(ranked.get(i), date)) {
                    from = i;
                }
            }
            int count = 0;
            for (LedgerFile f : from < 0 ? ranked : ranked.subList(from, ranked.size())) {
                count = Math.max(count, postedCounts(f.observations()).getOrDefault(id, 0));
            }
            if (count > 0) {
                expected.put(key(id), count);
            }
        });
        return expected;
    }

    @ParameterizedTest
    @MethodSource("seeds")
    void countRule(long seed) {
        for (List<LedgerFile> subset : subsets(generate(seed).files())) {
            Map<TxnKey, Integer> actual = new HashMap<>();
            List<LedgerTxn> ledger = posted(reconcile(subset));
            ledger.forEach(t -> actual.put(t.key(), t.count()));
            assertEquals(expectedCounts(subset), actual);
            for (LedgerTxn t : ledger) {
                if (subset.stream().noneMatch(f -> covers(f, t.date()))) {
                    int largest = subset.stream().mapToInt(f -> f.observations().stream()
                            .filter(o -> o.status() == Status.POSTED && key(o.identity()).equals(t.key()))
                            .mapToInt(o -> 1).sum()).max().orElse(0);
                    assertEquals(largest, t.count(), t.key().value());
                }
            }
        }
    }

    @ParameterizedTest
    @MethodSource("seeds")
    void withdrawalEqualsNeverImported(long seed) {
        List<LedgerFile> files = generate(seed).files();
        for (LedgerFile withdrawn : files) {
            List<LedgerFile> rest = files.stream().filter(f -> f != withdrawn).toList();
            List<LedgerTxn> ledger = reconcile(rest);
            assertEquals(reconcile(rest.reversed()), ledger);
            Map<TxnKey, Integer> counts = new HashMap<>();
            posted(ledger).forEach(t -> counts.put(t.key(), t.count()));
            assertEquals(expectedCounts(rest), counts);
            Set<TxnKey> withIt = new HashSet<>(reconcile(files).stream().map(LedgerTxn::key).toList());
            for (LedgerTxn t : posted(ledger)) {
                if (!withIt.contains(t.key())) {
                    assertTrue(covers(withdrawn, t.date()), "only days the file covers could be superseded");
                }
            }
            for (LedgerTxn t : ledger) {
                assertFalse(t.newestFileRef().equals(withdrawn.ref()));
                assertTrue(t.sources().stream().noneMatch(s -> s.fileRef().equals(withdrawn.ref())));
            }
        }
    }

    @ParameterizedTest
    @MethodSource("seeds")
    void singleFileTotals(long seed) {
        for (LedgerFile f : generate(seed).files()) {
            for (Status status : Status.values()) {
                long rows = f.observations().stream().filter(o -> o.status() == status)
                        .mapToLong(Observation::amountCents).sum();
                long txns = reconcile(List.of(f)).stream().filter(t -> t.status() == status)
                        .mapToLong(t -> t.amountCents() * t.count()).sum();
                assertEquals(rows, txns);
            }
        }
    }

    @ParameterizedTest
    @MethodSource("seeds")
    void newestWins(long seed) {
        for (List<LedgerFile> subset : subsets(generate(seed).files())) {
            if (subset.isEmpty()) {
                continue;
            }
            LedgerFile newest = subset.getLast(); // subsets keep download order
            Map<LocalDate, Map<TxnKey, Integer>> expected = new HashMap<>();
            newest.observations().stream().filter(o -> o.status() == Status.POSTED && covers(newest, o.date()))
                    .forEach(o -> expected.computeIfAbsent(o.date(), d -> new HashMap<>())
                            .merge(key(o.identity()), 1, Integer::sum));
            Map<LocalDate, Map<TxnKey, Integer>> actual = new HashMap<>();
            posted(reconcile(subset)).stream().filter(t -> covers(newest, t.date()))
                    .forEach(t -> actual.computeIfAbsent(t.date(), d -> new HashMap<>()).put(t.key(), t.count()));
            assertEquals(expected, actual);
        }
    }

    @ParameterizedTest
    @MethodSource("seeds")
    void allFilesGiveTheTrueHistory(long seed) {
        Generated g = generate(seed);
        Map<TxnKey, Integer> expected = new HashMap<>();
        postedCounts(g.history()).forEach((id, n) -> expected.put(key(id), n));
        Map<TxnKey, Integer> actual = new HashMap<>();
        List<LedgerTxn> ledger = reconcile(g.files());
        for (LedgerTxn t : posted(ledger)) {
            actual.put(t.key(), t.count());
        }
        assertEquals(expected, actual);
        assertEquals(IntStream.rangeClosed(1, ledger.size()).boxed().toList(),
                ledger.stream().map(LedgerTxn::seq).toList());
    }
}
