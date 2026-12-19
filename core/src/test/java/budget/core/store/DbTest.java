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
import static org.junit.jupiter.api.Assertions.assertThrows;

import budget.core.Modes;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DbTest {
    @TempDir
    Path dir;

    Db db;

    @BeforeEach
    void open() {
        db = new Db(dir.resolve("budget.sqlite3"));
        new Migrator().migrate(db);
    }

    @AfterEach
    void close() {
        db.close();
    }

    @Test
    void pragmasAreSet() {
        assertEquals("wal", db.read(sql -> sql.one("PRAGMA journal_mode", r -> r.str("journal_mode"))).orElseThrow());
        assertEquals(1L, db.read(sql -> sql.one("PRAGMA foreign_keys", r -> r.lng("foreign_keys"))).orElseThrow());
        assertEquals(2L, db.read(sql -> sql.one("PRAGMA synchronous", r -> r.lng("synchronous"))).orElseThrow());
    }

    @Test
    void theDatabaseAndWhatSqliteKeepsBesideItAreTheirOwnersAloneHoweverTheFileCameToBeThere() {
        Map<String, String> closed = Map.of("budget.sqlite3", "rw-------", "budget.sqlite3-wal", "rw-------",
                "budget.sqlite3-shm", "rw-------");
        assertEquals(closed, Modes.under(dir));

        db.close();
        Modes.set(dir.resolve("budget.sqlite3"), "rw-r--r--");
        open();
        db.write(sql -> sql.update("INSERT INTO meta (key, value) VALUES ('a', '1')"));
        assertEquals(closed, Modes.under(dir));
    }

    @Test
    void writeCommitsAndRollsBackOnException() {
        db.write(sql -> sql.update("INSERT INTO meta (key, value) VALUES ('a', '1')"));
        assertThrows(IllegalArgumentException.class, () -> db.write(sql -> {
            sql.update("INSERT INTO meta (key, value) VALUES ('b', '2')");
            throw new IllegalArgumentException("boom");
        }));
        assertEquals(1L, Store.count(db, "SELECT count(*) AS n FROM meta WHERE key IN ('a', 'b')"));
    }

    @Test
    void nestedWriteIsRefusedAndRollsBackTheOuter() {
        assertThrows(IllegalStateException.class, () -> db.write(sql -> {
            sql.update("INSERT INTO meta (key, value) VALUES ('a', '1')");
            return db.write(inner -> 1);
        }));
        assertEquals(0L, Store.count(db, "SELECT count(*) AS n FROM meta WHERE key = 'a'"));
        assertEquals(Integer.valueOf(1), db.<Integer>write(sql -> 1));
    }

    @Test
    void readInsideWriteSeesTheTransaction() {
        long n = db.write(sql -> {
            sql.update("INSERT INTO meta (key, value) VALUES ('a', '1')");
            return Store.count(db, "SELECT count(*) AS n FROM meta WHERE key = 'a'");
        });
        assertEquals(1L, n);
    }

    @Test
    void foreignKeysAreEnforced() {
        assertThrows(StoreException.class, () -> db.write(sql -> sql.insert(
                "INSERT INTO import_file_state (file_id, change_id, status) VALUES (99, 99, 'failed')")));
    }

    @Test
    void strictRejectsAWrongType() {
        assertThrows(StoreException.class, () -> db.write(sql -> sql.insert(
                "INSERT INTO account (id, name, type, format_id, sort_order) VALUES ('a', 'A', 'checking', 'f', ?)",
                "first")));
    }

    @Test
    void refusesUnsupportedParameterTypes() {
        assertThrows(IllegalArgumentException.class,
                () -> db.read(sql -> sql.query("SELECT ? AS x", r -> 1, 1.5)));
    }
}
