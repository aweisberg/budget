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
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.app.BackupService;
import budget.core.app.ConfigExportService;
import budget.core.app.Retention;
import budget.core.app.SnapshotReason;
import budget.core.store.ChangeLog;
import budget.core.store.Db;
import budget.core.store.Migrator;
import budget.core.store.Snapshots;
import budget.core.store.Stores;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The scheduler with a real {@link BackupService} over a database in a temporary folder, on a clock that its
 * own waiting moves. The backup hour is 3 unless a test says otherwise; the zone is New York's.
 */
class BackupSchedulerTest {
    private static final ZoneId ZONE = ZoneId.of("America/New_York");
    private static final Duration GRACE = Duration.ofSeconds(20);

    @TempDir
    Path home;

    private final LogCapture logs = new LogCapture();
    private Db db;
    private DrivenTime time;
    private BackupService backups;
    private BackupScheduler scheduler;

    private static Instant local(String dateTime) {
        return LocalDateTime.parse(dateTime).atZone(ZONE).toInstant();
    }

    private void open(boolean transactions) {
        db = new Db(home.resolve(Core.DATABASE));
        new Migrator().migrate(db);
        if (transactions) {
            TestHome.addRows(db);
        }
    }

    /** A database, with or without transactions, and a scheduler for {@code hour} started at that local time. */
    private void start(String dateTime, boolean transactions, int hour) throws InterruptedException {
        if (db == null) {
            open(transactions);
        }
        if (time == null) {
            time = new DrivenTime(local(dateTime), ZONE);
            backups = backupsAt(time);
        }
        scheduler = new BackupScheduler(backups, hour, time, time);
        scheduler.start();
        time.runTo(local(dateTime));
    }

    private void start(String dateTime, boolean transactions) throws InterruptedException {
        start(dateTime, transactions, 3);
    }

    private boolean stopped() {
        scheduler.stop();
        return scheduler.awaitEnd(GRACE);
    }

    /** The snapshots; each nightly one has its export beside it, which {@code BackupServiceTest} is about. */
    private List<String> snapshots() throws IOException {
        return TestHome.backups(home).stream().filter(name -> name.endsWith(".sqlite3")).toList();
    }

    @AfterEach
    void tidy() throws IOException {
        logs.close();
        if (scheduler != null) {
            assertTrue(stopped());
        }
        if (Files.exists(home.resolve("backups"))) {
            Files.setPosixFilePermissions(home.resolve("backups"), PosixFilePermissions.fromString("rwx------"));
        }
        if (db != null) {
            db.close();
        }
    }

    @Test
    void itFiresAtTheHourOnceADayAndTakesASnapshotOnlyWhenSomethingChanged() throws Exception {
        start("2026-12-07T20:00:00", false);
        time.runTo(local("2026-12-08T02:59:59"));
        assertEquals(List.of(), snapshots());

        time.runTo(local("2026-12-08T03:00:00"));
        assertEquals(List.of("budget-20261208-0300-nightly.sqlite3"), snapshots());

        time.runTo(local("2026-12-09T12:00:00"));
        assertEquals(List.of("budget-20261208-0300-nightly.sqlite3"), snapshots());
        assertEquals(List.of("nothing has changed since snapshot budget-20261208-0300-nightly.sqlite3: none taken"),
                logs.lines("nothing has changed"));

        change();
        time.runTo(local("2026-12-10T12:00:00"));
        assertEquals(List.of("budget-20261208-0300-nightly.sqlite3", "budget-20261210-0300-nightly.sqlite3"),
                snapshots());
        assertEquals(2, logs.lines(".sqlite3 written: ").size());
        assertEquals(2, logs.lines(".yaml written: ").size());
        assertEquals(1, logs.lines("nothing has changed").size());
    }

    /** The rows are from November: no snapshot holds them, and the hour of the 7th passed without the core. */
    @Test
    void aNightThatWasMissedIsMadeUpAMinuteAfterStart() throws Exception {
        start("2026-12-07T10:00:30", true);
        time.run(Duration.ofSeconds(59));
        assertEquals(List.of(), snapshots());

        time.run(Duration.ofSeconds(1));
        assertEquals(List.of("budget-20261207-1001-nightly.sqlite3"), snapshots());

        time.runTo(local("2026-12-08T03:00:00"));
        assertEquals(List.of("budget-20261207-1001-nightly.sqlite3"), snapshots());
    }

    @Test
    void aNewDatabaseWaitsForTheHour() throws Exception {
        start("2026-12-07T10:00:30", false);
        time.runTo(local("2026-12-08T02:59:59"));
        assertEquals(List.of(), snapshots());
    }

    @Test
    void aSnapshotThatHoldsEveryChangeIsEnoughHoweverOldItIs() throws Exception {
        earlier("2026-11-06T09:59:00");
        start("2026-12-07T10:00:00", true);
        time.runTo(local("2026-12-09T12:00:00"));
        assertEquals(List.of("budget-20261106-0959-manual.sqlite3"), snapshots());
    }

    @Test
    void aChangeFromBeforeTheLastHourThatNoSnapshotHoldsIsMadeUpAtStart() throws Exception {
        earlier("2026-12-06T10:00:00");
        TestHome.change(db, local("2026-12-07T02:59:59"));
        start("2026-12-07T10:00:00", true);
        time.run(Duration.ofMinutes(1));
        assertEquals(List.of("budget-20261206-1000-manual.sqlite3", "budget-20261207-1001-nightly.sqlite3"), snapshots());
    }

    /** The core ran for a while after the hour it missed, and something changed then: the night is still owed. */
    @Test
    void aMissedNightIsMadeUpAtStartThoughSomethingHasChangedSinceTheHour() throws Exception {
        earlier("2026-12-06T10:00:00");
        TestHome.change(db, local("2026-12-07T02:59:59"));
        TestHome.change(db, local("2026-12-07T08:00:00"));
        start("2026-12-07T10:00:00", true);
        time.run(Duration.ofMinutes(1));
        assertEquals(List.of("budget-20261206-1000-manual.sqlite3", "budget-20261207-1001-nightly.sqlite3"), snapshots());
    }

    @Test
    void aChangeMadeSinceTheLastHourWaitsForTheNext() throws Exception {
        earlier("2026-12-06T10:00:00");
        TestHome.change(db, local("2026-12-07T03:00:00"));
        start("2026-12-07T10:00:00", true);
        time.runTo(local("2026-12-08T02:59:59"));
        assertEquals(List.of("budget-20261206-1000-manual.sqlite3"), snapshots());

        time.runTo(local("2026-12-08T03:00:00"));
        assertEquals(List.of("budget-20261206-1000-manual.sqlite3", "budget-20261208-0300-nightly.sqlite3"), snapshots());
    }

    /** A manual snapshot of a database with transactions, taken at that local time before the scheduler starts. */
    private void earlier(String dateTime) {
        open(true);
        Clock then = Clock.fixed(local(dateTime), ZONE);
        backupsAt(then).snapshot(SnapshotReason.MANUAL);
    }

    private BackupService backupsAt(Clock clock) {
        Stores stores = Stores.over(new ChangeLog(clock));
        return new BackupService(db, stores, home, clock, new Retention(14, 24),
                new ConfigExportService(db, stores, clock));
    }

    /** Something changes now, by the clock the scheduler reads. It is waiting, so the database is free. */
    private void change() {
        TestHome.change(db, time.instant());
    }

    @Test
    void aRestartDoesNotRepeatTheNight() throws Exception {
        start("2026-12-07T20:00:00", true);
        time.runTo(local("2026-12-07T23:00:00"));
        change();
        time.runTo(local("2026-12-08T03:00:00"));
        List<String> afterTheNight = List.of("budget-20261207-2001-nightly.sqlite3", "budget-20261208-0300-nightly.sqlite3");
        assertEquals(afterTheNight, snapshots());

        assertTrue(stopped());
        start("2026-12-08T03:00:00", true);
        time.runTo(local("2026-12-09T02:59:59"));
        assertEquals(afterTheNight, snapshots());

        assertTrue(stopped());
        change();
        start("2026-12-09T02:59:59", true);
        time.runTo(local("2026-12-09T03:00:00"));
        assertEquals(3, snapshots().size());
        assertTrue(snapshots().contains("budget-20261209-0300-nightly.sqlite3"));
        time.runTo(local("2026-12-09T23:00:00"));
        assertEquals(3, snapshots().size());
    }

    @Test
    void aMissedNightFoundJustBeforeTheHourIsMadeUpOnceAtTheHour() throws Exception {
        start("2026-12-08T02:59:30", true);
        time.runTo(local("2026-12-08T03:00:00"));
        assertEquals(List.of("budget-20261208-0300-nightly.sqlite3"), snapshots());
        time.runTo(local("2026-12-08T23:00:00"));
        assertEquals(List.of("budget-20261208-0300-nightly.sqlite3"), snapshots());
    }

    /** The clock reads a later time than any wait led to: the missed night is made up at once, and only once. */
    @Test
    void aNightThatWasSleptThroughIsMadeUpOnWaking() throws Exception {
        start("2026-12-07T20:00:00", false);
        time.runTo(local("2026-12-07T23:00:00"));
        time.jumpTo(local("2026-12-08T08:17:10"));
        time.runTo(local("2026-12-08T08:17:10"));
        assertEquals(List.of("budget-20261208-0817-nightly.sqlite3"), snapshots());

        change();
        time.runTo(local("2026-12-09T03:00:00"));
        assertEquals(List.of("budget-20261208-0817-nightly.sqlite3", "budget-20261209-0300-nightly.sqlite3"), snapshots());
    }

    /**
     * Something changes every day, so every run shows. In March 02:00 does not exist on the 14th and the run is
     * at 03:00; in November 01:00 comes twice on the 7th and the run does not, though something changed between
     * the two.
     */
    @Test
    void theHourIsTheLocalClocksAcrossAChangeOfOffset() throws Exception {
        start("2027-03-12T12:00:00", false, 2);
        for (String noon : List.of("2027-03-13T12:00:00", "2027-03-14T12:00:00", "2027-03-15T12:00:00")) {
            change();
            time.runTo(local(noon));
        }
        assertEquals(List.of("budget-20270313-0200-nightly.sqlite3", "budget-20270314-0300-nightly.sqlite3",
                "budget-20270315-0200-nightly.sqlite3"), snapshots());

        assertTrue(stopped());
        time.jumpTo(local("2027-11-05T12:00:00"));
        start("2027-11-05T12:00:00", false, 1);
        List<String> before = snapshots();
        for (String until : List.of("2027-11-06T12:00:00", "2027-11-07T01:30:00", "2027-11-07T12:00:00",
                "2027-11-08T12:00:00")) {
            change();
            time.runTo(local(until));
        }
        List<String> added = snapshots().stream().filter(n -> !before.contains(n)).toList();
        assertEquals(List.of("budget-20271106-0100-nightly.sqlite3", "budget-20271107-0100-nightly.sqlite3",
                "budget-20271108-0100-nightly.sqlite3"), added);
    }

    @Test
    void stopEndsAWaitAtOnceAndNothingRunsAfterwards() throws Exception {
        start("2026-12-08T02:59:59", true);
        assertTrue(stopped());
        assertTrue(stopped());
        time.release(local("2026-12-09T12:00:00"));
        assertEquals(List.of(), snapshots());
    }

    /**
     * The test holds the database, so the snapshot of the hour is stuck with its temporary file made. Stop does
     * not interrupt it: it reports that the thread is still running, and once the database is free the snapshot
     * finishes, whole and checked, and the thread ends.
     */
    @Test
    void aSnapshotBeingTakenWhenStopIsAskedFinishes() throws Exception {
        start("2026-12-08T02:59:59", false);
        Path folder = home.resolve("backups");
        boolean ended = db.write(sql -> {
            time.release(local("2026-12-08T03:00:00"));
            long giveUp = System.nanoTime() + GRACE.toNanos();
            while (!partFile(folder) && System.nanoTime() < giveUp) {
                Thread.onSpinWait();
            }
            assertTrue(partFile(folder), "the snapshot did not begin");
            scheduler.stop();
            return scheduler.awaitEnd(Duration.ofMillis(200));
        });
        assertFalse(ended);
        assertTrue(scheduler.awaitEnd(GRACE));
        assertEquals(List.of("budget-20261208-0300-nightly.sqlite3"), snapshots());
        assertEquals(new Snapshots().tally(db), new Snapshots().check(folder.resolve(snapshots().getFirst())));
    }

    private static boolean partFile(Path folder) {
        try {
            return TestHome.backups(folder.getParent()).stream().anyMatch(n -> n.startsWith(".part-"));
        } catch (IOException e) {
            return false;
        }
    }

    @Test
    void aFailedNightIsLoggedAndTheNextNightStillRuns() throws Exception {
        start("2026-12-07T20:00:00", false);
        Path folder = Files.createDirectory(home.resolve("backups"));
        Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("r-x------"));
        time.runTo(local("2026-12-08T12:00:00"));
        assertEquals(List.of(), snapshots());
        List<String> failed = logs.lines("failed");
        assertEquals(1, failed.size());
        assertTrue(failed.getFirst().startsWith("snapshot failed, reason nightly, in " + folder
                + " java.nio.file.AccessDeniedException: " + folder.resolve(".part-")), failed.getFirst());

        Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("rwx------"));
        time.runTo(local("2026-12-09T03:00:00"));
        assertEquals(List.of("budget-20261209-0300-nightly.sqlite3"), snapshots());
        assertEquals(1, logs.lines("failed").size());
    }

    /** A database that cannot be read at all: neither the question at start nor the night ends the thread. */
    @Test
    void anUnexpectedFailureIsLoggedAndTheThreadGoesOn() throws Exception {
        open(false);
        db.close();
        start("2026-12-07T20:00:00", false);
        time.runTo(local("2026-12-09T12:00:00"));

        List<String> asked = logs.lines("cannot tell whether a night was missed");
        assertEquals(1, asked.size());
        assertTrue(asked.getFirst().matches("(?s)cannot tell whether a night was missed budget\\.core\\.store\\."
                + "StoreException: \\S.*"), asked.getFirst());
        assertEquals(2, logs.lines("snapshot failed, reason nightly").size());
        assertEquals(List.of(), snapshots());
    }

    @Test
    void logLinesCarryNamesSizesAndCountsOnly() throws Exception {
        start("2026-12-07T10:00:00", true);
        time.runTo(local("2026-12-08T03:00:00"));
        assertEquals(1, snapshots().size());
        assertEquals(3, logs.lines().size(), logs.lines()::toString);
        for (String line : logs.lines()) {
            assertTrue(line.matches("snapshot budget-\\d{8}-\\d{4}-nightly\\.sqlite3 written: \\d+ bytes, 2 changes, "
                    + "2 transactions|export budget-\\d{8}-\\d{4}-nightly\\.yaml written: \\d+ bytes"
                    + "|nothing has changed since snapshot budget-\\d{8}-\\d{4}-nightly\\.sqlite3: none taken"), line);
        }
    }
}
