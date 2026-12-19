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

import budget.core.store.ChangeDetail;
import budget.core.store.OverrideVersion;
import budget.core.store.Sql;
import budget.core.store.Stored;
import budget.core.store.Stores;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The ledger after a reparse against the ledger before it (02 §8.1 step 5): how many transactions
 * each holds, the keys that {@code disappeared} (in the ledger before and not after), and of those the
 * {@code orphans}, which carry a manual decision. An orphan's decision is kept: it applies again if the
 * transaction comes back.
 */
public record LedgerComparison(int before, int after, List<String> disappeared, List<String> orphans) {
    public LedgerComparison {
        disappeared = List.copyOf(disappeared);
        orphans = List.copyOf(orphans);
    }

    /** The keys of the transactions in the ledger. */
    static Set<String> keys(Stores stores, Sql sql) {
        return stores.txns().currentAll(sql).stream().map(t -> t.value().key()).collect(Collectors.toSet());
    }

    /** The numbers alone, which are what the row of a reparse keeps of its comparison. */
    public record Counts(int before, int after, int disappeared, int orphans) {
        static Counts of(ChangeDetail.Ledger kept) {
            return new Counts(kept.before(), kept.after(), kept.disappeared(), kept.orphans());
        }
    }

    ChangeDetail.Ledger detail() {
        return new ChangeDetail.Ledger(before, after, disappeared.size(), orphans.size());
    }

    /** Compares the ledger that held {@code before} with the one {@code after} reads, decisions included. */
    static LedgerComparison between(Set<String> before, Stores stores, Sql after) {
        Set<String> now = keys(stores, after);
        return of(before.size(), now.size(), before.stream().filter(key -> !now.contains(key)).toList(), stores,
                after);
    }

    /**
     * What {@link #between} will say once a change that is planned is made: one that takes the keys
     * {@code gone} out of the ledger that holds {@code before} and brings {@code added} new ones in.
     */
    static LedgerComparison planned(Set<String> before, Collection<String> gone, int added, Stores stores,
            Sql sql) {
        return of(before.size(), before.size() - gone.size() + added, gone, stores, sql);
    }

    private static LedgerComparison of(int before, int after, Collection<String> disappeared, Stores stores,
            Sql sql) {
        Set<String> decided = stores.overrides().currentAll(sql).stream().map(Stored::value)
                .filter(LedgerComparison::saysSomething).map(OverrideVersion::txnKey).collect(Collectors.toSet());
        List<String> sorted = disappeared.stream().sorted().toList();
        return new LedgerComparison(before, after, sorted, sorted.stream().filter(decided::contains).toList());
    }

    private static boolean saysSomething(OverrideVersion o) {
        return o.categoryId() != null || o.excludedId() != null || o.merchant() != null || o.note() != null
                || o.hiddenCount() > 0 || o.spreadMonths() != null;
    }
}
