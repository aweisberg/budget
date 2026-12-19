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

import java.util.List;
import java.util.Optional;

/** {@code txn_override}: manual decisions, one version per edit. */
public final class Overrides {
    private static final String SELECT =
            "SELECT id, txn_key, change_id, prev_id, category_id, excluded_id, merchant, note, hidden_count, "
                    + "spread_months FROM ";

    public long append(Sql sql, OverrideVersion o) {
        return sql.insert("INSERT INTO txn_override (txn_key, change_id, prev_id, category_id, excluded_id, "
                        + "merchant, note, hidden_count, spread_months) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                o.txnKey(), o.changeId(), o.prevId(), o.categoryId(), o.excludedId(), o.merchant(), o.note(),
                o.hiddenCount(), o.spreadMonths());
    }

    public Optional<Stored<OverrideVersion>> current(Sql sql, String txnKey) {
        return sql.one(SELECT + "txn_override_current WHERE txn_key = ?", Overrides::map, txnKey);
    }

    /** The current version of every key that has one. */
    public List<Stored<OverrideVersion>> currentAll(Sql sql) {
        return sql.query(SELECT + "txn_override_current ORDER BY id", Overrides::map);
    }

    /** Every version, oldest first. */
    public List<Stored<OverrideVersion>> history(Sql sql, String txnKey) {
        return sql.query(SELECT + "txn_override WHERE txn_key = ? ORDER BY id", Overrides::map, txnKey);
    }

    private static Stored<OverrideVersion> map(Row r) {
        return new Stored<>(r.lng("id"), new OverrideVersion(r.str("txn_key"), r.lng("change_id"),
                r.lngOrNull("prev_id"), r.lngOrNull("category_id"), r.lngOrNull("excluded_id"), r.str("merchant"),
                r.str("note"), r.integer("hidden_count"), r.intOrNull("spread_months")));
    }
}
