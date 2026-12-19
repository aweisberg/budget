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

import budget.core.ingest.Status;
import budget.core.model.TxnKey;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What one reconcile did to an account's ledger: the versions it appended, the keys they belong to ({@code
 * touched}: added, changed or removed) and, for every key current before or after, its count before and after
 * (0 when absent).
 */
public record LedgerChange(int adds, int changes, int removes, Set<TxnKey> touched, Map<TxnKey, Tally> tallies) {
    public record Tally(Status status, int before, int after) {}

    public LedgerChange {
        touched = Collections.unmodifiableSet(new LinkedHashSet<>(touched));
        tallies = Collections.unmodifiableMap(new LinkedHashMap<>(tallies));
    }

    /** Copies new to the ledger, posted or pending. */
    public int chargesAdded() {
        return tallies.values().stream().mapToInt(t -> Math.max(0, t.after() - t.before())).sum();
    }

    /** Posted copies whose count was lowered or that left the ledger. */
    public int chargesSuperseded() {
        return left(Status.POSTED);
    }

    /** Pending copies that left the ledger. */
    public int pendingReplaced() {
        return left(Status.PENDING);
    }

    /** The keys that were in the ledger before and are not in it after. */
    public List<TxnKey> gone() {
        return tallies.entrySet().stream().filter(e -> e.getValue().before() > 0 && e.getValue().after() == 0)
                .map(Map.Entry::getKey).toList();
    }

    /** Of {@code copies} offered per key, how many the ledger already had before. */
    public int known(Map<TxnKey, Integer> copies) {
        int n = 0;
        for (Map.Entry<TxnKey, Integer> e : copies.entrySet()) {
            Tally t = tallies.get(e.getKey());
            n += t == null ? 0 : Math.min(e.getValue(), t.before());
        }
        return n;
    }

    private int left(Status status) {
        return tallies.values().stream().filter(t -> t.status() == status)
                .mapToInt(t -> Math.max(0, t.before() - t.after())).sum();
    }
}
