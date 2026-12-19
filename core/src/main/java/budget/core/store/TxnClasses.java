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

import budget.core.classify.Classification;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * {@code txn_class}: each current transaction's category, exclusion and merchant. The one cache: recomputed from the
 * current transactions, their accounts' types, rules and manual decisions, and not logged (04 §3).
 */
public final class TxnClasses {
    private static final String SELECT =
            "SELECT txn_key, category_id, excluded_id, merchant, source, rule_id, paid_account FROM txn_class";

    /** Every row, by transaction key. */
    public Map<String, Classification> all(Sql sql) {
        Map<String, Classification> out = new HashMap<>();
        sql.query(SELECT, r -> out.put(r.str("txn_key"), map(r)));
        return out;
    }

    public Optional<Classification> byKey(Sql sql, String txnKey) {
        return sql.one(SELECT + " WHERE txn_key = ?", TxnClasses::map, txnKey);
    }

    /**
     * The categories of the other current transactions with this merchant hint, most used first. With
     * {@code description} set, only those that also have that description: for a source that gives no hint.
     */
    public List<Long> categoriesUsedWith(Sql sql, String merchantHint, String description, String exceptKey) {
        return sql.query("SELECT k.category_id, COUNT(*) AS n FROM txn_current t JOIN txn_class k ON k.txn_key = t.key "
                        + "WHERE t.merchant_hint = ? AND (? IS NULL OR t.description = ?) AND t.key <> ? "
                        + "AND k.category_id IS NOT NULL GROUP BY k.category_id ORDER BY n DESC, k.category_id",
                r -> r.lng("category_id"), merchantHint, description, description, exceptKey);
    }

    /** Inserts the key's row or replaces it. */
    public void put(Sql sql, String txnKey, Classification c) {
        sql.update("INSERT INTO txn_class (txn_key, category_id, excluded_id, merchant, source, rule_id, "
                        + "paid_account) VALUES (?, ?, ?, ?, ?, ?, ?) "
                        + "ON CONFLICT (txn_key) DO UPDATE SET category_id = excluded.category_id, "
                        + "excluded_id = excluded.excluded_id, merchant = excluded.merchant, "
                        + "source = excluded.source, rule_id = excluded.rule_id, "
                        + "paid_account = excluded.paid_account",
                txnKey, c.categoryId(), c.excludedId(), c.merchant(), Text.of(c.source()), c.ruleId(),
                c.paidAccount());
    }

    public void remove(Sql sql, String txnKey) {
        sql.update("DELETE FROM txn_class WHERE txn_key = ?", txnKey);
    }

    static Classification map(Row r) {
        return new Classification(r.lngOrNull("category_id"), r.lngOrNull("excluded_id"), r.str("merchant"),
                Text.parse(Classification.Source.class, r.str("source")), r.lngOrNull("rule_id"),
                r.str("paid_account"));
    }
}
