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

import budget.core.model.AccountConfig;
import budget.core.model.AccountType;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** {@code account}: mirrors the configured accounts. Rows are deactivated, never deleted. */
public final class Accounts {
    private static final String SELECT = "SELECT id, name, type, format_id, active, sort_order FROM account";

    private final ChangeLog changeLog;

    public Accounts(ChangeLog changeLog) {
        this.changeLog = changeLog;
    }

    /** In sort order. */
    public List<Account> all(Sql sql) {
        return sql.query(SELECT + " ORDER BY sort_order, id", Accounts::map);
    }

    public Optional<Account> byId(Sql sql, String id) {
        return sql.one(SELECT + " WHERE id = ?", Accounts::map, id);
    }

    /**
     * Makes the table match {@code configured}, whose order is the sort order. Each row that actually changes
     * gets a {@code change_log} row of kind {@code account} with the row before and after. Returns how many changed.
     */
    public int sync(Sql sql, List<AccountConfig> configured) {
        Set<String> listed = new HashSet<>();
        int changes = 0;
        for (int i = 0; i < configured.size(); i++) {
            AccountConfig c = configured.get(i);
            if (!listed.add(c.id())) {
                throw new IllegalArgumentException("account listed twice: " + c.id());
            }
            Account want = new Account(c.id(), c.name(), c.type(), c.formatId(), true, i);
            Optional<Account> have = byId(sql, c.id());
            if (have.isEmpty()) {
                sql.update("INSERT INTO account (id, name, type, format_id, active, sort_order) VALUES (?, ?, ?, ?, ?, ?)",
                        want.id(), want.name(), Text.of(want.type()), want.formatId(), want.active(), want.sortOrder());
                log(sql, null, want);
                changes++;
            } else if (!have.get().equals(want)) {
                write(sql, want);
                log(sql, have.get(), want);
                changes++;
            }
        }
        for (Account a : all(sql)) {
            if (a.active() && !listed.contains(a.id())) {
                Account off = new Account(a.id(), a.name(), a.type(), a.formatId(), false, a.sortOrder());
                write(sql, off);
                log(sql, a, off);
                changes++;
            }
        }
        return changes;
    }

    private static void write(Sql sql, Account a) {
        sql.update("UPDATE account SET name = ?, type = ?, format_id = ?, active = ?, sort_order = ? WHERE id = ?",
                a.name(), Text.of(a.type()), a.formatId(), a.active(), a.sortOrder(), a.id());
    }

    private void log(Sql sql, Account before, Account after) {
        changeLog.append(sql, ChangeDetail.AccountEdit.of(before, after));
    }

    private static Account map(Row r) {
        return new Account(r.str("id"), r.str("name"), Text.parse(AccountType.class, r.str("type")),
                r.str("format_id"), r.lng("active") != 0, r.integer("sort_order"));
    }
}
