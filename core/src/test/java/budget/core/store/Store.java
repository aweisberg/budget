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

import budget.core.ingest.Status;
import budget.core.model.AccountConfig;
import budget.core.model.AccountType;
import budget.core.model.ChangeKind;
import budget.core.model.TxnOp;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** A migrated database in a temporary folder with every repository, on a fixed clock. */
final class Store implements AutoCloseable {
    static final Instant NOW = Instant.parse("2026-12-07T15:30:00Z");
    static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    final Db db;
    final ChangeLog changes = new ChangeLog(CLOCK);
    final Stores stores = Stores.over(changes);
    final ImportFiles files = stores.files();
    final RawRecords raw = stores.raw();
    final Txns txns = stores.txns();
    final TxnSources sources = stores.sources();
    final Overrides overrides = stores.overrides();
    final Accounts accounts = stores.accounts();
    final Categories categories = stores.categories();
    final Rules rules = stores.rules();
    final TxnClasses classes = stores.classes();
    final Budgets budgets = stores.budgets();
    final PlanTotals plan = stores.plan();
    final Allocations allocations = stores.allocations();
    final Snapshots snapshots = stores.snapshots();

    Store(Path dir) {
        db = new Db(dir.resolve("budget.sqlite3"));
        new Migrator().migrate(db);
    }

    <T> T read(Function<Sql, T> fn) {
        return db.read(fn);
    }

    <T> T write(Function<Sql, T> fn) {
        return db.write(fn);
    }

    long change(ChangeKind kind) {
        return write(sql -> changes.append(sql, kind, null, "{}"));
    }

    void account(String id) {
        write(sql -> accounts.sync(sql, List.of(new AccountConfig(id, "Checking", AccountType.CHECKING, "fmt"))));
    }

    long file(String sha) {
        return write(sql -> files.insert(sql, new ArchivedFile(sha, "export.csv", 10, NOW, Channel.UPLOAD,
                "archive/2026-12/" + sha.substring(0, 16) + "_export.csv")));
    }

    List<ChangeEntry> log() {
        return read(changes::all);
    }

    /** What a query answers in its column {@code v}, as text. */
    List<String> rows(String query) {
        return rows(db, query);
    }

    static List<String> rows(Db db, String query) {
        return db.read(sql -> sql.query(query, r -> r.str("v")));
    }

    /** The number a query answers in its column {@code n}. */
    static long count(Db db, String query) {
        return db.<Long>read(sql -> sql.one(query, r -> r.lng("n")).orElseThrow());
    }

    static TxnVersion txn(String key, long changeId, TxnOp op, Long prevId, long amountCents) {
        return new TxnVersion(key, changeId, op, prevId, "chk", Status.POSTED, LocalDate.of(2026, 11, 3),
                amountCents, 1, "Corner Shop", "CORNER SHOP", "{}");
    }

    /** Every table and view by name: its rows as quoted values, sorted. */
    static Map<String, List<String>> contents(Db db) {
        return db.read(sql -> {
            Map<String, List<String>> out = new LinkedHashMap<>();
            for (String name : sql.query("SELECT name FROM sqlite_schema WHERE type IN ('table', 'view') "
                    + "ORDER BY name", r -> r.str("name"))) {
                out.put(name, contents(sql, name));
            }
            return out;
        });
    }

    /** The rows of one table or view as quoted values, sorted. */
    List<String> contents(String table) {
        return read(sql -> contents(sql, table));
    }

    private static List<String> contents(Sql sql, String table) {
        List<String> columns = sql.query(
                "SELECT name FROM pragma_table_info(?) ORDER BY cid", r -> r.str("name"), table);
        String row = String.join(" || '|' || ", columns.stream().map(c -> "quote(\"" + c + "\")").toList());
        return sql.query("SELECT " + row + " AS v FROM " + table + " ORDER BY 1", r -> r.str("v"));
    }

    static String sha(char c) {
        return String.valueOf(c).repeat(64);
    }

    @Override
    public void close() {
        db.close();
    }
}
