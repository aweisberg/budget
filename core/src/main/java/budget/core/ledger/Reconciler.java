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

import static budget.core.model.Words.word;

import budget.core.ingest.Observation;
import budget.core.ingest.Status;
import budget.core.model.TxnKey;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/** Computes an account's whole ledger from its accepted files (02 §4). Pure: no database, files or clock. */
public final class Reconciler {
    /** Oldest first. The dates inside a file do not affect its rank. */
    private static final Comparator<LedgerFile> RANK = Comparator.comparing(LedgerFile::receivedAt)
            .thenComparing(LedgerFile::sha256);

    public List<LedgerTxn> reconcile(String accountId, List<LedgerFile> files) {
        Objects.requireNonNull(accountId, "accountId");
        Set<String> hashes = new HashSet<>();
        Set<String> refs = new HashSet<>();
        for (LedgerFile f : files) {
            if (!hashes.add(f.sha256())) {
                throw new IllegalArgumentException("two files with the same sha256");
            }
            if (!refs.add(f.ref())) {
                throw new IllegalArgumentException("two files with the same ref");
            }
        }
        List<Ranked> ranked = new ArrayList<>();
        files.stream().sorted(RANK).forEach(f -> ranked.add(new Ranked(ranked.size(), f)));

        List<Entry> entries = new ArrayList<>();
        Set<String> postedIdentities = new TreeSet<>();
        Set<String> pendingIdentities = new TreeSet<>();
        for (Ranked r : ranked) {
            postedIdentities.addAll(r.posted.keySet());
            pendingIdentities.addAll(r.pending.keySet());
        }
        for (String identity : postedIdentities) {
            Entry e = posted(accountId, identity, ranked);
            if (e != null) {
                entries.add(e);
            }
        }
        for (String identity : pendingIdentities) {
            Entry e = pending(accountId, identity, ranked);
            if (e != null) {
                entries.add(e);
            }
        }

        entries.sort(Comparator.comparing((Entry e) -> e.txn.date())
                .thenComparingInt(e -> e.rank)
                .thenComparingInt(e -> e.position));
        List<LedgerTxn> ledger = new ArrayList<>(entries.size());
        for (Entry e : entries) {
            LedgerTxn t = e.txn;
            ledger.add(new LedgerTxn(t.key(), t.accountId(), t.status(), t.date(), t.amountCents(), t.count(),
                    t.description(), t.merchantHint(), t.attrs(), t.newestFileRef(), ledger.size() + 1,
                    t.sources()));
        }
        return List.copyOf(ledger);
    }

    /** Counted from the highest-ranked file covering the date and every file above it; null when that is 0. */
    private static Entry posted(String accountId, String identity, List<Ranked> ranked) {
        Ranked newest = null;
        List<Source> sources = new ArrayList<>();
        for (Ranked r : ranked) {
            List<Integer> copies = r.posted.get(identity);
            if (copies != null) {
                newest = r;
                sources.addAll(sources(r, copies));
            }
        }
        List<Integer> copies = newest.posted.get(identity);
        LocalDate date = newest.file.observations().get(copies.getFirst()).date();
        int from = 0;
        for (int i = ranked.size() - 1; i >= 0; i--) {
            if (ranked.get(i).covers(date)) {
                from = i;
                break;
            }
        }
        int count = 0;
        for (Ranked r : ranked.subList(from, ranked.size())) {
            count = Math.max(count, r.posted.getOrDefault(identity, List.of()).size());
        }
        return count == 0 ? null : entry(accountId, Status.POSTED, identity, newest, copies, count, sources);
    }

    /** Decided by the highest-ranked file that reaches the date; null when that file does not list it. */
    private static Entry pending(String accountId, String identity, List<Ranked> ranked) {
        LocalDate date = null;
        for (Ranked r : ranked) {
            List<Integer> copies = r.pending.get(identity);
            if (copies != null) {
                date = r.file.observations().get(copies.getFirst()).date();
            }
        }
        for (int i = ranked.size() - 1; i >= 0; i--) {
            Ranked r = ranked.get(i);
            if (r.latest != null && !r.latest.isBefore(date)) {
                List<Integer> copies = r.pending.get(identity);
                return copies == null ? null
                        : entry(accountId, Status.PENDING, identity, r, copies, copies.size(), sources(r, copies));
            }
        }
        throw new IllegalStateException("a file lists the pending row, so it reaches its date");
    }

    /** A transaction from its copies in its newest file. Where the copies disagree on an attribute, it is dropped. */
    private static Entry entry(String accountId, Status status, String identity, Ranked newest, List<Integer> copies,
            int count, List<Source> sources) {
        List<Observation> obs = copies.stream().map(newest.file.observations()::get).toList();
        Observation first = obs.getFirst();
        Map<String, String> attrs = new LinkedHashMap<>(first.attrs());
        for (Observation o : obs) {
            attrs.entrySet().removeIf(a -> !a.getValue().equals(o.attrs().get(a.getKey())));
        }
        TxnKey key = TxnKey.of(accountId, word(status), identity);
        LedgerTxn txn = new LedgerTxn(key, accountId, status, first.date(), first.amountCents(), count,
                first.description(), first.merchantHint(), attrs, newest.file.ref(), 0, sources);
        return new Entry(txn, newest.rank, copies.getFirst());
    }

    private static List<Source> sources(Ranked r, List<Integer> copies) {
        return copies.stream().map(i -> new Source(r.file.ref(), r.file.observations().get(i).lineNo())).toList();
    }

    private record Entry(LedgerTxn txn, int rank, int position) {}

    /** A file with its rank and its observations' positions grouped by identity, per class, in chronological order. */
    private static final class Ranked {
        final int rank;
        final LedgerFile file;
        final Map<String, List<Integer>> posted = new LinkedHashMap<>();
        final Map<String, List<Integer>> pending = new LinkedHashMap<>();
        LocalDate minPosted;
        LocalDate maxPosted;
        LocalDate latest;

        Ranked(int rank, LedgerFile file) {
            this.rank = rank;
            this.file = file;
            List<Observation> obs = file.observations();
            for (int i = 0; i < obs.size(); i++) {
                Observation o = obs.get(i);
                boolean isPosted = o.status() == Status.POSTED;
                (isPosted ? posted : pending).computeIfAbsent(o.identity(), k -> new ArrayList<>()).add(i);
                if (isPosted) {
                    minPosted = minPosted == null || o.date().isBefore(minPosted) ? o.date() : minPosted;
                    maxPosted = maxPosted == null || o.date().isAfter(maxPosted) ? o.date() : maxPosted;
                }
                latest = latest == null || o.date().isAfter(latest) ? o.date() : latest;
            }
        }

        /** Strictly inside the posted dates: a file's first and last day may be partial. */
        boolean covers(LocalDate date) {
            return minPosted != null && minPosted.isBefore(date) && date.isBefore(maxPosted);
        }
    }
}
