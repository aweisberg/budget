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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.ingest.RecordKind;
import budget.core.model.ChangeKind;
import budget.core.model.FileStatus;
import budget.core.model.TxnOp;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.FieldSource;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LogIsAppendOnlyTest {
    static final List<String> LOG_TABLES = List.of("change_log", "import_file", "import_file_state", "raw_record",
            "txn", "txn_source", "txn_override");

    Store s;

    /** One row in every log table, each written through its repository. */
    @BeforeAll
    void fill(@TempDir Path dir) {
        s = new Store(dir);
        s.account("chk");
        long file = s.file(Store.sha('a'));
        long change = s.write(sql -> s.changes.append(sql, ChangeKind.IMPORT, file, "{}"));
        s.write(sql -> {
            s.files.appendState(sql, new FileState(file, change, FileStatus.ACCEPTED, "chk", "fmt", 1,
                    null, null, null, null, "{}"));
            long rawId = s.raw.appendParse(sql, file, change,
                    List.of(new RawRow(2, RecordKind.META, "{}", null, null, null, null, null, null, null, null)))
                    .getFirst();
            s.txns.append(sql, Store.txn("tA", change, TxnOp.ADD, null, -500));
            s.sources.add(sql, "tA", rawId);
            return s.overrides.append(sql,
                    new OverrideVersion("tA", change, null, null, null, "Shop", null, 0, null));
        });
    }

    @AfterAll
    void close() {
        if (s != null) {
            s.close();
        }
    }

    @ParameterizedTest
    @FieldSource("LOG_TABLES")
    void updateAndDeleteAreRefused(String table) {
        List<String> before = s.contents(table);
        assertFalse(before.isEmpty(), table + " has no row to protect");
        String column = s.read(sql -> sql.one("SELECT name FROM pragma_table_info(?) WHERE cid = 0",
                r -> r.str("name"), table)).orElseThrow();
        StoreException update = assertThrows(StoreException.class,
                () -> s.write(sql -> sql.update("UPDATE " + table + " SET " + column + " = " + column)));
        assertTrue(update.getMessage().contains(table + " is append-only"), update.getMessage());
        StoreException delete = assertThrows(StoreException.class,
                () -> s.write(sql -> sql.update("DELETE FROM " + table)));
        assertTrue(delete.getMessage().contains(table + " is append-only"), delete.getMessage());
        assertEquals(before, s.contents(table));
    }

    /** The log is change_log, import_file, every table with a change_id, and every table that hangs off those. */
    @Test
    void listCoversEveryLogTableInTheSchema() {
        Set<String> log = new TreeSet<>(List.of("change_log", "import_file"));
        log.addAll(s.read(sql -> sql.query("SELECT m.name FROM sqlite_schema m, pragma_table_info(m.name) c "
                + "WHERE m.type = 'table' AND c.name = 'change_id'", r -> r.str("name"))));
        assertTrue(new TreeSet<>(LOG_TABLES).containsAll(log), "missing from LOG_TABLES: " + log);
        List<String> tables = s.read(sql -> sql.query(
                "SELECT name FROM sqlite_schema WHERE type = 'table'", r -> r.str("name")));
        boolean grew = true;
        while (grew) {
            grew = false;
            for (String t : tables) {
                grew |= referencesLog(t, log) && log.add(t);
            }
        }
        assertEquals(new TreeSet<>(LOG_TABLES), log);
        List<String> guarded = s.read(sql -> sql.query(
                "SELECT tbl_name FROM sqlite_schema WHERE type = 'trigger' AND name = tbl_name || '_no_delete' "
                        + "AND sql LIKE '%BEFORE DELETE%RAISE(ABORT%' AND tbl_name IN (SELECT tbl_name FROM "
                        + "sqlite_schema WHERE type = 'trigger' AND name = tbl_name || '_no_update' "
                        + "AND sql LIKE '%BEFORE UPDATE%RAISE(ABORT%')", r -> r.str("tbl_name")));
        assertEquals(new TreeSet<>(LOG_TABLES), new TreeSet<>(guarded));
    }

    private boolean referencesLog(String table, Set<String> log) {
        return !log.contains(table) && s.read(sql -> sql.query(
                "SELECT \"table\" AS parent FROM pragma_foreign_key_list(?)", r -> r.str("parent"), table))
                .stream().anyMatch(log::contains);
    }
}
