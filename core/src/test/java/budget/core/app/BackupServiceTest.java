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

package budget.core.app;

import static budget.core.app.Pipeline.CITI;
import static budget.core.app.Pipeline.citi;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.LogCapture;
import budget.core.Modes;
import budget.core.app.BackupService.Nightly;
import budget.core.app.Pipeline.SetClock;
import budget.core.store.Db;
import budget.core.store.Migrator;
import budget.core.store.StoreException;
import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class BackupServiceTest {
    private static final String SNAPSHOT = "budget-\\d{8}-\\d{4}-(nightly|migration|manual)(-\\d+)?\\.sqlite3";

    @TempDir
    Path home;

    Pipeline p;
    Path folder;

    /** Half past eleven at night on 7 December in New York, which is already the 8th in UTC. */
    final SetClock clock = new SetClock(Instant.parse("2026-12-08T04:30:20Z"), ZoneId.of("America/New_York"));

    private final LogCapture logs = LogCapture.of(BackupService.class);

    /** The card and one invented file of two transactions, made once for the class. */
    private static final Pipeline.Built IMPORTED = new Pipeline.Built("backup-service", p -> {
        p.citiCard();
        p.upload("2026-12-01T20:00:00Z",
                citi("Cleared,11/05/2026,WILLOW KETTLE,12.50,", "Cleared,11/03/2026,CORNER SHOP,5.00,"),
                "invented.csv");
    });

    @BeforeEach
    void open() {
        p = IMPORTED.copyTo(home);
        folder = home.resolve("backups");
    }

    @AfterEach
    void close() throws IOException {
        logs.close();
        if (Files.exists(folder)) {
            Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("rwx------"));
        }
        Files.setPosixFilePermissions(home, PosixFilePermissions.fromString("rwx------"));
        p.close();
    }

    private ConfigExportService exportOf(Db db) {
        return new ConfigExportService(db, p.stores, clock);
    }

    /** A backup service over {@code db} that keeps its files in {@code home}. */
    private BackupService backupsOf(Db db, Path home, Retention retention) {
        return new BackupService(db, p.stores, home, clock, retention, exportOf(db));
    }

    private BackupService service(int keepDaily, int keepMonthly) {
        return backupsOf(p.db, home, new Retention(keepDaily, keepMonthly));
    }

    private List<String> snapshots() {
        return p.backups().stream().filter(name -> name.endsWith(".sqlite3")).toList();
    }

    private List<String> exports() {
        return p.backups().stream().filter(name -> name.endsWith(".yaml")).toList();
    }

    /** Something is decided, as of the pipeline's clock: one more row in the log. */
    private void change() {
        p.decisions.setNote(p.key(CITI, "CORNER SHOP"), "note " + p.lastChange());
    }

    /** A nightly run that must take a snapshot. */
    private static Snapshot taken(BackupService backups) {
        return assertInstanceOf(Nightly.Taken.class, backups.nightly()).snapshot();
    }

    private void nextDay() {
        clock.set(clock.instant().plus(Duration.ofDays(1)));
    }

    @Test
    void aSnapshotIsAWholeCopyNamedForTheLocalMinuteAndClosedToOthers() throws IOException {
        Snapshot taken = service(14, 24).snapshot(SnapshotReason.MANUAL);

        assertEquals(folder.resolve("budget-20261207-2330-manual.sqlite3"), taken.file());
        assertEquals(Files.size(taken.file()), taken.sizeBytes());
        assertEquals(Instant.parse("2026-12-08T04:30:00Z"), taken.takenAt());
        assertEquals(SnapshotReason.MANUAL, taken.reason());
        assertEquals(List.of("budget-20261207-2330-manual.sqlite3"), p.backups());
        assertEquals("rw-------", Modes.of(taken.file()));
        assertEquals("rwx------", Modes.of(folder));

        Map<String, List<String>> live = p.everyRow();
        assertTrue(live.size() > 10 && live.get("txn").size() == 2 && !live.get("raw_record").isEmpty(),
                live::toString);
        try (Db copy = Db.readOnly(taken.file())) {
            assertEquals(live, Pipeline.everyRow(copy));
            assertEquals(new Migrator().target(), Migrator.versionOf(copy));
        }
        assertEquals(p.stores.snapshots().tally(p.db), p.stores.snapshots().check(taken.file()));
    }

    @Test
    void snapshotsOfTheSameMinuteGetDistinctNamesAndNoneIsOverwritten() throws IOException {
        BackupService backups = service(14, 24);
        Snapshot first = backups.snapshot(SnapshotReason.MIGRATION);
        byte[] bytes = Files.readAllBytes(first.file());
        p.upload("2026-12-02T20:00:00Z", citi("Cleared,11/09/2026,HARBOR BOOKS,20.00,"), "more.csv");
        clock.set(clock.instant().plusSeconds(30));
        Snapshot second = backups.snapshot(SnapshotReason.MANUAL);
        Snapshot third = backups.snapshot(SnapshotReason.MANUAL);
        clock.set(clock.instant().plusSeconds(30));
        Snapshot nextMinute = backups.snapshot(SnapshotReason.MANUAL);

        assertEquals(List.of("budget-20261207-2330-manual-2.sqlite3", "budget-20261207-2330-manual-3.sqlite3",
                "budget-20261207-2330-migration.sqlite3", "budget-20261207-2331-manual.sqlite3"), p.backups());
        assertEquals(List.of("budget-20261207-2330-manual-2.sqlite3", "budget-20261207-2330-manual-3.sqlite3",
                "budget-20261207-2331-manual.sqlite3"), Stream.of(second, third, nextMinute)
                        .map(s -> s.file().getFileName().toString()).toList());
        assertEquals(first.takenAt(), third.takenAt());
        assertArrayEquals(bytes, Files.readAllBytes(first.file()));
        assertEquals(2, p.stores.snapshots().check(first.file()).txns());
        assertEquals(3, p.stores.snapshots().check(second.file()).txns());
        assertEquals(nextMinute, backups.status().newest().orElseThrow());
        assertEquals(4, backups.status().kept());
    }

    @Test
    void aFolderLeftOpenToOthersIsClosedAndWhatAKilledSnapshotLeftIsRemoved() throws IOException {
        Files.createDirectory(folder);
        Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("rwxr-xr-x"));
        Files.writeString(folder.resolve(".part-123"), "half a copy");
        Files.writeString(folder.resolve(".part-123-journal"), "its journal");
        Files.writeString(folder.resolve("notes.txt"), "mine");

        service(14, 24).snapshot(SnapshotReason.MANUAL);

        assertEquals("rwx------", Modes.of(folder));
        assertEquals(List.of("budget-20261207-2330-manual.sqlite3", "notes.txt"), p.backups());
    }

    @Test
    void aFolderThatCannotBeWrittenFailsCleanlyAndTheNextSnapshotClearsTheFailure() throws IOException {
        BackupService backups = service(14, 24);
        backups.snapshot(SnapshotReason.MANUAL);
        List<String> before = p.backups();
        Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("r-x------"));
        clock.set(clock.instant().plus(Duration.ofMinutes(5)));

        BackupFailed e = assertThrows(BackupFailed.class, () -> backups.snapshot(SnapshotReason.NIGHTLY));

        assertEquals("the snapshot in " + folder + " failed: permission denied", e.getMessage());
        assertEquals(before, p.backups());
        BackupStatus status = backups.status();
        assertEquals(1, status.kept());
        assertEquals(Optional.of(new BackupStatus.Failure(clock.instant(), SnapshotReason.NIGHTLY, "permission denied")),
                status.lastFailure());

        Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("rwx------"));
        backups.snapshot(SnapshotReason.NIGHTLY);
        assertEquals(Optional.empty(), backups.status().lastFailure());
        assertEquals(2, backups.status().kept());
    }

    @Test
    void aFolderThatCannotBeMadeFailsCleanly() throws IOException {
        BackupService backups = service(14, 24);
        Files.setPosixFilePermissions(home, PosixFilePermissions.fromString("r-x------"));
        BackupFailed denied = assertThrows(BackupFailed.class, () -> backups.snapshot(SnapshotReason.MANUAL));
        assertTrue(denied.getMessage().endsWith("failed: permission denied"), denied.getMessage());
        assertFalse(Files.exists(folder));

        Files.setPosixFilePermissions(home, PosixFilePermissions.fromString("rwx------"));
        Files.writeString(folder, "a file where the folder belongs");
        BackupFailed inTheWay = assertThrows(BackupFailed.class, () -> backups.snapshot(SnapshotReason.MANUAL));
        assertTrue(inTheWay.getMessage().endsWith("backups is in the way"), inTheWay.getMessage());
        assertEquals("a file where the folder belongs", Files.readString(folder));
        assertEquals(new BackupStatus(Optional.empty(), 0, 0, backups.status().lastFailure()), backups.status());
        Files.delete(folder);
    }

    /** The temporary file is there by the time the copy fails: asked for inside a write, and of a closed database. */
    @Test
    void aSnapshotThatFailsPartWayLeavesNoFile() {
        BackupService backups = service(14, 24);
        backups.snapshot(SnapshotReason.MANUAL);
        List<String> before = p.backups();

        assertThrows(IllegalStateException.class, () -> p.db.write(sql -> backups.snapshot(SnapshotReason.MANUAL)));
        assertEquals(before, p.backups());
        assertEquals(Optional.empty(), backups.status().lastFailure());

        try (Db closed = new Db(home.resolve("budget.sqlite3"))) {
            BackupService onClosed = backupsOf(closed, home, new Retention(0, 0));
            closed.close();
            assertThrows(BackupFailed.class, onClosed::nightly);
            assertEquals(before, p.backups());
            assertTrue(onClosed.status().lastFailure().isPresent());
        }
    }

    /**
     * A migration snapshot in August, then a nightly and a manual one a day from 30 October; New York's clocks
     * go back on 1 November, so the later names are an hour earlier. Two days and two months of nightly ones
     * are kept; the others are not the rule's to delete, and neither is anything that is not a snapshot.
     */
    @Test
    void theNightlyRunDeletesTheNightlySnapshotsTheRuleNoLongerKeepsAndNothingElse() throws IOException {
        BackupService backups = service(2, 2);
        clock.set(Instant.parse("2026-08-15T16:00:00Z"));
        backups.snapshot(SnapshotReason.MIGRATION);
        Instant start = Instant.parse("2026-10-30T07:00:00Z");
        for (int day = 0; day < 4; day++) {
            clock.set(start.plus(Duration.ofDays(day)));
            backups.snapshot(SnapshotReason.NIGHTLY);
            clock.set(start.plus(Duration.ofDays(day)).plus(Duration.ofHours(6)));
            backups.snapshot(SnapshotReason.MANUAL);
        }
        assertEquals(9, backups.status().kept());
        assertEquals(4, backups.status().nightly());
        Files.writeString(folder.resolve("notes.txt"), "mine");
        Files.writeString(folder.resolve("budget-20200101-0300.sqlite3"), "an older naming");
        Files.writeString(folder.resolve("budget-20200101-0300-nightly.sqlite3.bak"), "a copy by hand");
        Files.writeString(folder.resolve("budget-20200101-0300-weekly.sqlite3"), "another program's");
        Files.writeString(folder.resolve("budget-20991231-0300-weekly.sqlite3"), "and newer than any snapshot");
        Files.createDirectory(folder.resolve("budget-20200102-0300-nightly.sqlite3"));
        Files.createSymbolicLink(folder.resolve("budget-20200103-0300-nightly.sqlite3"), folder.resolve("notes.txt"));
        List<String> foreign = List.of("budget-20200101-0300-nightly.sqlite3.bak", "budget-20200101-0300-weekly.sqlite3",
                "budget-20200101-0300.sqlite3", "budget-20200102-0300-nightly.sqlite3",
                "budget-20200103-0300-nightly.sqlite3", "budget-20991231-0300-weekly.sqlite3", "notes.txt");
        List<String> others = List.of("budget-20260815-1200-migration.sqlite3", "budget-20261030-0900-manual.sqlite3",
                "budget-20261031-0900-manual.sqlite3", "budget-20261101-0800-manual.sqlite3",
                "budget-20261102-0800-manual.sqlite3");

        change();
        clock.set(start.plus(Duration.ofDays(4)));
        Snapshot taken = taken(backups);

        assertEquals("budget-20261103-0200-nightly.sqlite3", taken.file().getFileName().toString());
        List<String> expected = new ArrayList<>(foreign);
        expected.addAll(others);
        expected.addAll(List.of("budget-20261031-0300-nightly.sqlite3", "budget-20261102-0200-nightly.sqlite3",
                "budget-20261103-0200-nightly.sqlite3", "budget-20261103-0200-nightly.yaml"));
        assertEquals(expected.stream().sorted().toList(), p.backups());
        assertEquals("mine", Files.readString(folder.resolve("notes.txt")));
        assertEquals(8, backups.status().kept());
        assertEquals(3, backups.status().nightly());
        assertEquals(taken, backups.status().newest().orElseThrow());
        assertEquals(List.of("snapshot budget-20261030-0300-nightly.sqlite3 deleted",
                "snapshot budget-20261101-0200-nightly.sqlite3 deleted"),
                logs.lines().stream().filter(l -> l.endsWith("deleted")).toList());
    }

    @Test
    void zeroAndZeroKeepOnlyTheNewestNightlyAndOnlyTheNightlyRunDeletes() {
        BackupService backups = service(0, 0);
        for (int i = 0; i < 3; i++) {
            clock.set(clock.instant().plus(Duration.ofHours(7)));
            backups.snapshot(SnapshotReason.NIGHTLY);
        }
        clock.set(clock.instant().plus(Duration.ofHours(7)));
        Snapshot manual = backups.snapshot(SnapshotReason.MANUAL);
        assertEquals(4, p.backups().size());

        change();
        clock.set(clock.instant().plus(Duration.ofHours(7)));
        Snapshot taken = taken(backups);
        assertEquals(Stream.of(manual, taken).map(s -> s.file().getFileName().toString()).sorted().toList(),
                snapshots());

        clock.set(clock.instant().plus(Duration.ofHours(7)));
        Snapshot later = backups.snapshot(SnapshotReason.MANUAL);
        assertEquals(new BackupStatus(Optional.of(later), 3, 1, Optional.empty()), backups.status());
    }

    @Test
    void aNightlyRunThatFailsDeletesNothing() {
        BackupService backups = service(0, 0);
        for (int i = 0; i < 3; i++) {
            clock.set(clock.instant().plus(Duration.ofDays(1)));
            backups.snapshot(SnapshotReason.NIGHTLY);
        }
        List<String> before = p.backups();
        change();
        nextDay();

        assertThrows(IllegalStateException.class, () -> p.db.write(sql -> backups.nightly()));
        assertEquals(before, p.backups());

        try (Db closed = new Db(home.resolve("budget.sqlite3"))) {
            BackupService onClosed = backupsOf(closed, home, new Retention(0, 0));
            closed.close();
            assertThrows(BackupFailed.class, onClosed::nightly);
        }
        assertEquals(before, p.backups());
    }

    @Test
    void theStatusOfAHomeWithoutBackupsIsEmptyAndReadingItMakesNothing() {
        BackupService backups = service(14, 24);
        assertEquals(new BackupStatus(Optional.empty(), 0, 0, Optional.empty()), backups.status());
        assertFalse(Files.exists(folder));
    }

    @Test
    void twoRunsWithNothingBetweenGiveOneSnapshotAndAChangeOfAnyKindBetweenThemGivesAnother() {
        Map<String, Runnable> changes = new LinkedHashMap<>();
        changes.put("an import", () -> p.upload("2026-12-02T20:00:00Z", citi("Cleared,11/09/2026,HARBOR BOOKS,20.00,"),
                "more.csv"));
        changes.put("a decision", this::change);
        changes.put("a rule", () -> p.rules.add(Pipeline.rule(null, "The kettle", Pipeline.description("KETTLE"))));
        BackupService backups = service(14, 24);
        Snapshot newest = taken(backups);
        assertEquals(List.of("budget-20261207-2330-nightly.sqlite3", "budget-20261207-2330-nightly.yaml"), p.backups());

        for (Map.Entry<String, Runnable> change : changes.entrySet()) {
            nextDay();
            List<String> before = p.backups();
            assertEquals(new Nightly.Unchanged(newest), backups.nightly(), "before " + change.getKey());
            assertEquals(before, p.backups(), "before " + change.getKey());

            change.getValue().run();
            newest = taken(backups);
            assertEquals(before.size() + 2, p.backups().size(), "after " + change.getKey());
        }
        assertEquals(4, snapshots().size());
        assertEquals(4, exports().size());
        assertEquals(3, logs.lines().stream().filter(l -> l.startsWith("nothing has changed since snapshot ")).count());
    }

    /** The rule would keep only the newest of the three, and the run that finds nothing changed does not ask it. */
    @ParameterizedTest
    @EnumSource(SnapshotReason.class)
    void aSnapshotOfAnyReasonTakenAfterTheLastChangeLeavesTheRunNothingToDo(SnapshotReason reason) {
        BackupService backups = service(0, 0);
        for (int night = 0; night < 2; night++) {
            backups.snapshot(SnapshotReason.NIGHTLY);
            nextDay();
        }
        change();
        Snapshot holdsIt = backups.snapshot(reason);
        List<String> before = p.backups();
        nextDay();

        assertEquals(new Nightly.Unchanged(holdsIt), backups.nightly());

        assertEquals(before, p.backups());
        assertEquals(Optional.empty(), backups.unsavedSince());
        assertEquals(List.of("nothing has changed since snapshot " + holdsIt.file().getFileName() + ": none taken"),
                logs.lines().stream().filter(l -> !l.endsWith("transactions")).toList());
    }

    /** The migration added no row to the log: nothing is unsaved, and the database is not the snapshot's. */
    @Test
    void aMigrationBetweenTwoRunsGivesASnapshot() throws IOException {
        Path older = Files.createDirectory(home.resolve("older"));
        try (Db db = new Db(older.resolve("budget.sqlite3"))) {
            int shipped = new Migrator().migrate(db);
            Migrator later = new Migrator().then("CREATE TABLE later (x INTEGER) STRICT;");
            BackupService backups = backupsOf(db, older, new Retention(14, 24));
            Snapshot first = taken(backups);
            nextDay();
            assertEquals(new Nightly.Unchanged(first), backups.nightly());

            later.migrate(db);
            assertEquals(Optional.empty(), backups.unsavedSince());
            assertEquals(later.target(), p.stores.snapshots().check(taken(backups).file()).schemaVersion());
            assertEquals(shipped, p.stores.snapshots().check(first.file()).schemaVersion());
        }
    }

    /**
     * The first row of the log is the account, made at the pipeline's first time; the import after it is dated
     * 1 December. A database that only has what the core gave it is not worth a snapshot before the hour, until
     * it has had one.
     */
    @Test
    void whatNoSnapshotHoldsIsUnsavedSinceTheOldestOfItHoweverOldTheSnapshotThatHoldsTheRest() throws IOException {
        Instant firstRow = Instant.parse("2026-12-07T12:00:00Z");
        BackupService backups = service(14, 24);
        assertEquals(Optional.of(firstRow), backups.unsavedSince());

        backups.snapshot(SnapshotReason.MIGRATION);
        assertEquals(Optional.empty(), backups.unsavedSince());
        clock.set(clock.instant().plus(Duration.ofDays(400)));
        assertEquals(Optional.empty(), backups.unsavedSince());

        p.clock.set(Instant.parse("2026-12-05T09:00:00Z"));
        change();
        p.clock.set(Instant.parse("2026-12-06T09:00:00Z"));
        change();
        assertEquals(Optional.of(Instant.parse("2026-12-05T09:00:00Z")), backups.unsavedSince());

        Files.write(folder.resolve("budget-20290101-0000-manual.sqlite3"), new byte[5000]);
        assertEquals(List.of(), logs.warnings());
        assertEquals(Optional.of(firstRow), backups.unsavedSince(), "a newest snapshot that cannot be read");
        assertEquals(List.of("snapshot budget-20290101-0000-manual.sqlite3 cannot be read, so it counts as holding "
                + "nothing"), logs.warnings());
        assertInstanceOf(StoreException.class, logs.thrown().getFirst());

        Path newHome = Files.createDirectory(home.resolve("new-home"));
        try (Db fresh = new Db(home.resolve("fresh.sqlite3"))) {
            BackupService onFresh = backupsOf(fresh, newHome, new Retention(14, 24));
            assertEquals(Optional.empty(), onFresh.unsavedSince());
        }
        try (Pipeline q = new Pipeline(newHome)) {
            q.categories.seedDefaults();
            assertEquals(Optional.empty(), q.backups.unsavedSince());
            q.backups.snapshot(SnapshotReason.MANUAL);
            q.clock.set(Instant.parse("2026-12-09T08:00:00Z"));
            q.categories.setArchived(q.category("Clothing"), true);
            assertEquals(Optional.of(Instant.parse("2026-12-09T08:00:00Z")), q.backups.unsavedSince());
        }
    }

    @Test
    void aNightlySnapshotHasTheExportBesideItAndTheyAreDeletedTogether() throws IOException {
        p.categories.seedDefaults();
        p.rules.add(Pipeline.rule(p.category("Dining Out"), null, Pipeline.description("KETTLE")));
        BackupService backups = service(1, 0);
        Snapshot manual = backups.snapshot(SnapshotReason.MANUAL);
        assertEquals(List.of(), exports(), "only the nightly run exports");

        change();
        nextDay();
        String text = exportOf(p.db).export();
        Snapshot first = taken(backups);
        assertEquals(folder.resolve("budget-20261208-2330-nightly.sqlite3"), first.file());
        Path beside = folder.resolve("budget-20261208-2330-nightly.yaml");
        assertEquals(List.of("budget-20261208-2330-nightly.yaml"), exports());
        assertEquals("rw-------", Modes.of(beside));
        assertEquals(text, Files.readString(beside));
        assertInstanceOf(ConfigYaml.Read.Valid.class, ConfigYaml.read(Files.readString(beside)));

        // An export whose snapshot is gone, and one that was never the nightly run's: neither is touched.
        Files.writeString(folder.resolve("budget-20200101-0300-nightly.yaml"), "left behind");
        Files.writeString(folder.resolve("budget-20261207-2330-manual.yaml"), "written by hand");
        for (int night = 2; night <= 3; night++) {
            change();
            nextDay();
            taken(backups);
        }
        assertEquals(List.of(manual.file().getFileName().toString(), "budget-20261210-2330-nightly.sqlite3"),
                snapshots());
        assertEquals(List.of("budget-20200101-0300-nightly.yaml", "budget-20261207-2330-manual.yaml",
                "budget-20261210-2330-nightly.yaml"), exports());
        assertEquals(List.of("snapshot budget-20261208-2330-nightly.sqlite3 deleted",
                "snapshot budget-20261209-2330-nightly.sqlite3 deleted"),
                logs.lines().stream().filter(l -> l.endsWith("deleted")).toList());
        assertTrue(logs.lines().stream().noneMatch(l -> l.contains("KETTLE") || l.contains("Dining")));
    }

    @Test
    void theExportIsWrittenWhenNothingIsAuthored() throws IOException {
        service(14, 24).nightly();
        String text = Files.readString(folder.resolve("budget-20261207-2330-nightly.yaml"));
        assertTrue(text.endsWith("categories: []\n\nrules: []\n\nplan: []\n\nbudgets: []\n\ndecisions: []\n"), text);
    }

    @Test
    void anExportThatCannotBeWrittenIsLoggedAndTheRunNeitherFailsNorDeletes() throws IOException {
        BackupService backups = service(0, 0);
        taken(backups);
        change();
        nextDay();
        Path inTheWay = Files.createDirectory(folder.resolve("budget-20261208-2330-nightly.yaml"));
        Files.writeString(inTheWay.resolve("kept"), "a folder that is not empty cannot be replaced");

        Snapshot taken = taken(backups);

        assertEquals(folder.resolve("budget-20261208-2330-nightly.sqlite3"), taken.file());
        assertEquals(List.of("budget-20261207-2330-nightly.sqlite3", "budget-20261208-2330-nightly.sqlite3"),
                snapshots());
        assertEquals(List.of("budget-20261207-2330-nightly.yaml", "budget-20261208-2330-nightly.yaml"), exports());
        assertTrue(Files.isDirectory(inTheWay));
        assertEquals(Optional.empty(), backups.status().lastFailure());
        assertEquals(List.of("export budget-20261208-2330-nightly.yaml not written, and no old snapshot deleted"),
                logs.warnings());
        assertInstanceOf(IOException.class, logs.thrown().getLast());
        assertTrue(logs.thrown().getLast().getMessage().contains(inTheWay.toString()), "the path that was in the way");
        assertTrue(p.backups().stream().noneMatch(name -> name.startsWith(".")), "nothing half-written is left");

        // The next night's export is written, and the rule deletes again: the snapshot without one goes alone.
        change();
        nextDay();
        taken(backups);
        assertEquals(List.of("budget-20261209-2330-nightly.sqlite3"), snapshots());
        assertEquals(List.of("budget-20261208-2330-nightly.yaml", "budget-20261209-2330-nightly.yaml"), exports());
    }

    @Test
    void routineLinesCarryNamesOfSnapshotsSizesAndCountsOnlyAndAFailureWhatWasThrown() throws IOException {
        BackupService backups = service(0, 0);
        Snapshot first = backups.snapshot(SnapshotReason.NIGHTLY);
        change();
        nextDay();
        Snapshot second = taken(backups);
        nextDay();
        assertEquals(new Nightly.Unchanged(second), backups.nightly());
        Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("r-x------"));
        assertThrows(BackupFailed.class, () -> backups.snapshot(SnapshotReason.MANUAL));

        assertEquals(List.of(
                "snapshot budget-20261207-2330-nightly.sqlite3 written: " + first.sizeBytes()
                        + " bytes, 2 changes, 2 transactions",
                "snapshot budget-20261208-2330-nightly.sqlite3 written: " + second.sizeBytes()
                        + " bytes, 3 changes, 2 transactions",
                "export budget-20261208-2330-nightly.yaml written: "
                        + Files.size(folder.resolve("budget-20261208-2330-nightly.yaml")) + " bytes",
                "snapshot budget-20261207-2330-nightly.sqlite3 deleted",
                "nothing has changed since snapshot budget-20261208-2330-nightly.sqlite3: none taken",
                "snapshot failed, reason manual, in " + folder), logs.lines());
        assertEquals(List.of("snapshot failed, reason manual, in " + folder), logs.warnings());
        assertInstanceOf(AccessDeniedException.class, logs.thrown().getFirst());
        assertNotEquals(0, first.sizeBytes());
        for (String line : logs.routine()) {
            assertTrue(line.matches("snapshot " + SNAPSHOT + " (written: \\d+ bytes, \\d+ changes, \\d+ transactions"
                    + "|deleted)"
                    + "|nothing has changed since snapshot " + SNAPSHOT + ": none taken"
                    + "|export budget-\\d{8}-\\d{4}-nightly\\.yaml written: \\d+ bytes"), line);
        }
    }
}
