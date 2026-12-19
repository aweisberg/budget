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

package budget.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.store.Db;
import budget.core.store.Migrator;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The snapshot before a migration and the nightly backup, in a core as it starts and stops. */
class CoreBackupTest {
    private static final ZoneId ZONE = ZoneId.of("America/New_York");
    private static final int SHIPPED = new Migrator().target();
    /** The migrator of the build after this one: its schema has one table more. */
    private static final Migrator LATER = new Migrator().then("CREATE TABLE later (x INTEGER) STRICT;");
    private static final int LATEST = LATER.target();

    @TempDir
    static Path tmp;

    @TempDir
    Path home;

    private static TestPki pki;
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-08T15:04:05Z"), ZONE);
    private final LogCapture logs = new LogCapture();

    @BeforeAll
    static void issue() throws Exception {
        pki = new TestPki(tmp);
    }

    @BeforeEach
    void configure() throws Exception {
        TestHome.writeConfig(home);
    }

    @AfterEach
    void unhook() throws Exception {
        logs.close();
        if (Files.exists(home.resolve("backups"))) {
            Files.setPosixFilePermissions(home.resolve("backups"), PosixFilePermissions.fromString("rwx------"));
        }
    }

    private void startAndStop() throws Exception {
        startAndStop(new Migrator());
    }

    private void startAndStop(Migrator migrator) throws Exception {
        try (Core core = Core.start(home, pki.source(), clock, Thread::sleep, migrator)) {
            assertTrue(core.address().getPort() > 0);
        }
    }

    /** The schema version, and each of these tables' rows in id order as text. */
    private static Map<String, Object> contents(Path database) {
        try (Db db = Db.readOnly(database)) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("version", Migrator.versionOf(db));
            out.put("txn", rows(db, "SELECT id || ' ' || key || ' ' || amount_cents || ' ' || description FROM txn"));
            out.put("change_log", rows(db, "SELECT id || ' ' || at || ' ' || kind FROM change_log"));
            out.put("category", rows(db, "SELECT id || ' ' || name || ' ' || kind FROM category"));
            out.put("budget", rows(db, "SELECT category_id || ' ' || start_month || ' ' || amount_cents FROM budget"));
            return out;
        }
    }

    private static List<String> rows(Db db, String select) {
        return db.read(sql -> sql.query(select.replaceFirst(" FROM ", " AS v FROM ") + " ORDER BY 1", r -> r.str("v")));
    }

    /** The live database is in WAL mode, so it is read as it is: through a connection of its own. */
    private int liveVersion() {
        try (Db db = new Db(home.resolve(Core.DATABASE))) {
            return Migrator.versionOf(db);
        }
    }

    @Test
    void aDatabaseOfAnOlderSchemaIsSnapshottedAndThenMigrated() throws Exception {
        TestHome.database(home);
        Path old = Files.copy(home.resolve(Core.DATABASE), tmp.resolve("older-" + System.nanoTime() + ".sqlite3"));
        Map<String, Object> before = contents(old);
        assertEquals(SHIPPED, before.get("version"));
        assertEquals(List.of("1 tA -500 CORNER SHOP", "2 tB -1250 WILLOW KETTLE"), before.get("txn"));

        startAndStop(LATER);

        assertEquals(List.of("budget-20261208-1004-migration.sqlite3"), TestHome.backups(home));
        Path snapshot = home.resolve("backups").resolve("budget-20261208-1004-migration.sqlite3");
        assertEquals(before, contents(snapshot));
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(snapshot)));
        assertEquals(LATEST, liveVersion());
        try (Db db = new Db(home.resolve(Core.DATABASE))) {
            assertEquals(List.of("1 tA -500 CORNER SHOP", "2 tB -1250 WILLOW KETTLE"),
                    rows(db, "SELECT id || ' ' || key || ' ' || amount_cents || ' ' || description FROM txn"));
        }
        assertEquals(1, logs.lines("snapshot budget-20261208-1004-migration.sqlite3 written: ").size());
        assertEquals(List.of("migrating the database from schema version " + SHIPPED + " to " + LATEST),
                logs.lines("migrating"));

        startAndStop(LATER);
        assertEquals(List.of("budget-20261208-1004-migration.sqlite3"), TestHome.backups(home));
    }

    @Test
    void aSnapshotThatFailsStopsTheStartAndLeavesTheDatabaseAsItWas() throws Exception {
        TestHome.database(home);
        Path old = Files.copy(home.resolve(Core.DATABASE), tmp.resolve("older-" + System.nanoTime() + ".sqlite3"));
        Path folder = Files.createDirectory(home.resolve("backups"));
        Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("r-x------"));

        StartupException e = assertThrows(StartupException.class, () -> startAndStop(LATER));

        assertEquals("the database is at schema version " + SHIPPED + " and this build migrates it to " + LATEST
                + ", but not without a snapshot first, and the snapshot in " + folder
                + " failed: permission denied. The database is unchanged.", e.getMessage());
        assertEquals(List.of(), TestHome.backups(home));
        assertEquals(SHIPPED, liveVersion());
        Path now = Files.copy(home.resolve(Core.DATABASE), tmp.resolve("still-" + System.nanoTime() + ".sqlite3"));
        assertEquals(contents(old), contents(now));

        Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("rwx------"));
        startAndStop(LATER);
        assertEquals(List.of("budget-20261208-1004-migration.sqlite3"), TestHome.backups(home));
        assertEquals(LATEST, liveVersion());
    }

    @Test
    void aNewHomeAndAnUpToDateDatabaseTakeNone() throws Exception {
        startAndStop();
        assertFalse(Files.exists(home.resolve("backups")));
        assertEquals(SHIPPED, liveVersion());

        startAndStop();
        assertFalse(Files.exists(home.resolve("backups")));
        assertEquals(List.of(), logs.lines("snapshot"));
    }

    /** The backup hour of the example {@code core.yaml} is 3. The core's clock is moved only by the backup thread's waiting. */
    @Test
    void theCoreTakesTheNightlySnapshotWithItsExportAndCloseEndsTheThread() throws Exception {
        Instant start = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        DrivenTime time = new DrivenTime(start, ZoneOffset.UTC);
        LocalDate night = start.atZone(ZoneOffset.UTC).getHour() < 3 ? LocalDate.ofInstant(start, ZoneOffset.UTC)
                : LocalDate.ofInstant(start, ZoneOffset.UTC).plusDays(1);
        try (Core core = Core.start(home, pki.source(), time, time, new Migrator())) {
            time.runTo(night.atTime(2, 59, 59).toInstant(ZoneOffset.UTC));
            assertEquals(List.of(), TestHome.backups(home));
            time.runTo(night.atTime(3, 0).toInstant(ZoneOffset.UTC));
            String stem = "budget-" + DateTimeFormatter.BASIC_ISO_DATE.format(night) + "-0300-nightly";
            assertEquals(List.of(stem + ".sqlite3", stem + ".yaml"), TestHome.backups(home));
            assertTrue(Files.readString(home.resolve("backups").resolve(stem + ".yaml")).contains("\nversion: 1\n"));
            assertTrue(backupThreadRuns());
        }
        assertFalse(backupThreadRuns());
        assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(home.resolve("backups"))));
    }

    private static boolean backupThreadRuns() {
        return Thread.getAllStackTraces().keySet().stream().anyMatch(t -> t.getName().equals("budget-backup"));
    }
}
