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

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** {@code txn_source}: which raw records observed a transaction. Rows are only ever added. */
public final class TxnSources {
    /** Adding a pair that is already there changes nothing. */
    public void add(Sql sql, String txnKey, long rawRecordId) {
        sql.update("INSERT OR IGNORE INTO txn_source (txn_key, raw_record_id) VALUES (?, ?)", txnKey, rawRecordId);
    }

    /** Every raw record id linked to any key the account has ever had, by key. */
    public Map<String, Set<Long>> byAccount(Sql sql, String accountId) {
        Map<String, Set<Long>> out = new HashMap<>();
        sql.query("SELECT txn_key, raw_record_id FROM txn_source "
                        + "WHERE txn_key IN (SELECT DISTINCT key FROM txn WHERE account_id = ?)",
                r -> out.computeIfAbsent(r.str("txn_key"), k -> new HashSet<>()).add(r.lng("raw_record_id")),
                accountId);
        return out;
    }

    /** Where each raw record linked to the key sits: its file and line, by raw record id. */
    public List<Line> lines(Sql sql, String txnKey) {
        return sql.query("SELECT r.id, r.file_id, r.line_no FROM txn_source s "
                        + "JOIN raw_record r ON r.id = s.raw_record_id "
                        + "WHERE s.txn_key = ? ORDER BY r.id",
                r -> new Line(r.lng("id"), r.lng("file_id"), r.integer("line_no")), txnKey);
    }

    public record Line(long rawRecordId, long fileId, int lineNo) {}

    /** Raw record ids, ascending. */
    public List<Long> byKey(Sql sql, String txnKey) {
        return sql.query("SELECT raw_record_id FROM txn_source WHERE txn_key = ? ORDER BY raw_record_id",
                r -> r.lng("raw_record_id"), txnKey);
    }
}
