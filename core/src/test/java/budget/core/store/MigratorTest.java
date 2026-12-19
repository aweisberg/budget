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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MigratorTest {
    @TempDir
    Path dir;

    final int shipped = Migrator.FILES.size();

    Db db;

    @BeforeEach
    void open() {
        db = new Db(dir.resolve("budget.sqlite3"));
    }

    @AfterEach
    void close() {
        db.close();
    }

    /** A shipped script is never edited: add a new file instead. These pins never change. */
    @Test
    void checksumsArePinned() throws Exception {
        List<String> pinned = List.of("9b69012546a54700fb313fc527732613169fba8e654d181d91238e4578b66389");
        assertEquals(pinned.size(), Migrator.FILES.size());
        for (int i = 0; i < pinned.size(); i++) {
            byte[] bytes = Migrator.resource(Migrator.FILES.get(i)).getBytes(StandardCharsets.UTF_8);
            String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            assertEquals(pinned.get(i), sha, Migrator.FILES.get(i));
        }
    }

    @Test
    void freshDatabaseGetsTheWholeSchema() {
        assertEquals(shipped, new Migrator().migrate(db));
        assertEquals(shipped, db.read(Migrator::version));
        List<String> views = db.read(sql -> sql.query(
                "SELECT name FROM sqlite_schema WHERE type = 'view' ORDER BY name", r -> r.str("name")));
        assertEquals(List.of("allocation", "import_file_current", "txn_current", "txn_override_current",
                "txn_total"), views);
        assertEquals(14L, objects("trigger"));
        assertEquals(14L, objects("table"));
    }

    @Test
    void theVersionOfADatabaseAndOfAMigratorCanBeAsked() {
        assertEquals(0, Migrator.versionOf(db));
        assertEquals(shipped, new Migrator().target());
        assertEquals(shipped, new Migrator().migrate(db));
        assertEquals(shipped, Migrator.versionOf(db));
        Migrator later = with("CREATE TABLE extra (x INTEGER) STRICT;");
        assertEquals(shipped + 1, later.target());
        assertEquals(shipped + 1, later.migrate(db));
        assertEquals(shipped + 1, Migrator.versionOf(db));
    }

    @Test
    void secondRunDoesNothing() {
        new Migrator().migrate(db);
        String before = schema();
        assertEquals(shipped, new Migrator().migrate(db));
        assertEquals(before, schema());
    }

    @Test
    void appliesLaterFilesInOrderOnce() {
        new Migrator().migrate(db);
        Migrator two = with("CREATE TABLE extra (x INTEGER) STRICT;", "INSERT INTO extra (x) VALUES (3);");
        assertEquals(shipped + 2, two.migrate(db));
        assertEquals(shipped + 2, two.migrate(db));
        assertEquals(1L, Store.count(db, "SELECT count(*) AS n FROM extra"));
    }

    @Test
    void failedFileIsRolledBack() {
        new Migrator().migrate(db);
        Migrator bad = with("CREATE TABLE extra (x INTEGER) STRICT; INSERT INTO nowhere VALUES (1);");
        assertThrows(StoreException.class, () -> bad.migrate(db));
        assertEquals(shipped, db.read(Migrator::version));
        assertEquals(0L, Store.count(db, "SELECT count(*) AS n FROM sqlite_schema WHERE name = 'extra'"));
    }

    /** Deferring foreign keys puts the check off to the end of the file, not past it. */
    @Test
    void aFileThatLeavesABrokenReferenceIsRolledBack() {
        new Migrator().migrate(db);
        Migrator bad = with("PRAGMA defer_foreign_keys = ON; INSERT INTO rule (position, "
                + "conditions_json, category_id, created_at) VALUES (1, '{}', 7, '2026-12-07T15:30:00Z');");
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> bad.migrate(db));
        assertTrue(e.getMessage().contains("leaves rows of rule"), e.getMessage());
        assertEquals(shipped, db.read(Migrator::version));
        assertEquals(0L, Store.count(db, "SELECT count(*) AS n FROM rule"));
        assertEquals(0L, Store.count(db, "SELECT defer_foreign_keys AS n FROM pragma_defer_foreign_keys"));
    }

    @Test
    void newerDatabaseIsRefused() {
        new Migrator().migrate(db);
        db.write(sql -> sql.update("UPDATE meta SET value = ? WHERE key = 'schema_version'",
                Integer.toString(shipped + 1)));
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> new Migrator().migrate(db));
        assertTrue(e.getMessage().contains("version " + (shipped + 1)), e.getMessage());
    }

    /** The migrator of a later build: the shipped scripts followed by {@code more}. */
    private static Migrator with(String... more) {
        Migrator later = new Migrator();
        for (String script : more) {
            later = later.then(script);
        }
        return later;
    }

    private long objects(String type) {
        return db.read(sql -> sql.one("SELECT count(*) AS n FROM sqlite_schema WHERE type = ?",
                r -> r.lng("n"), type).orElseThrow());
    }

    private String schema() {
        List<String> ddl = db.read(sql -> sql.query(
                "SELECT sql FROM sqlite_schema WHERE sql IS NOT NULL ORDER BY name", r -> r.str("sql")));
        List<String> meta = db.read(sql -> sql.query(
                "SELECT key || '=' || value AS kv FROM meta ORDER BY key", r -> r.str("kv")));
        return ddl + "\n" + meta;
    }
}
