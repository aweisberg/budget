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

import budget.core.model.TxnKey;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What to append to the transaction log to go from the current ledger to the computed one (02 §4.1).
 * {@code add} and {@code change} carry the computed transaction, {@code remove} the current one. A key is a
 * {@code change} only when what the log stores differs: {@code seq}, {@code newestFileRef} and {@code sources}
 * are not compared. {@code newSources} lists, per computed key, the sources the current version does not have.
 */
public record LedgerDiff(List<LedgerTxn> add, List<LedgerTxn> change, List<LedgerTxn> remove,
        Map<TxnKey, List<Source>> newSources) {
    public LedgerDiff {
        add = List.copyOf(add);
        change = List.copyOf(change);
        remove = List.copyOf(remove);
        newSources = Collections.unmodifiableMap(new LinkedHashMap<>(newSources));
    }

    public boolean isEmpty() {
        return add.isEmpty() && change.isEmpty() && remove.isEmpty() && newSources.isEmpty();
    }

    public static LedgerDiff diff(List<LedgerTxn> current, List<LedgerTxn> computed) {
        Map<TxnKey, LedgerTxn> before = byKey(current);
        Map<TxnKey, LedgerTxn> after = byKey(computed);
        List<LedgerTxn> add = new ArrayList<>();
        List<LedgerTxn> change = new ArrayList<>();
        List<LedgerTxn> remove = new ArrayList<>();
        Map<TxnKey, List<Source>> newSources = new LinkedHashMap<>();
        for (LedgerTxn t : after.values()) {
            LedgerTxn old = before.get(t.key());
            if (old == null) {
                add.add(t);
            } else if (!stored(old).equals(stored(t))) {
                change.add(t);
            }
            Set<Source> known = old == null ? Set.of() : new HashSet<>(old.sources());
            List<Source> fresh = t.sources().stream().filter(s -> !known.contains(s)).toList();
            if (!fresh.isEmpty()) {
                newSources.put(t.key(), fresh);
            }
        }
        for (LedgerTxn t : before.values()) {
            if (!after.containsKey(t.key())) {
                remove.add(t);
            }
        }
        return new LedgerDiff(add, change, remove, newSources);
    }

    private static LedgerTxn stored(LedgerTxn t) {
        return new LedgerTxn(t.key(), t.accountId(), t.status(), t.date(), t.amountCents(), t.count(), t.description(),
                t.merchantHint(), t.attrs(), "", 0, List.of());
    }

    private static Map<TxnKey, LedgerTxn> byKey(List<LedgerTxn> ledger) {
        Map<TxnKey, LedgerTxn> map = new LinkedHashMap<>();
        for (LedgerTxn t : ledger) {
            if (map.put(t.key(), t) != null) {
                throw new IllegalArgumentException("a ledger lists one key twice");
            }
        }
        return map;
    }
}
