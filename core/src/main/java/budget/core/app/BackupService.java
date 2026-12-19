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

import static budget.core.model.LogParams.plain;

import budget.core.app.BackupStatus.Failure;
import budget.core.store.ChangeEntry;
import budget.core.store.ChangeLog;
import budget.core.store.Db;
import budget.core.store.OwnerOnly;
import budget.core.store.Snapshots;
import budget.core.store.Snapshots.Tally;
import budget.core.store.StoreException;
import budget.core.store.Stores;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Snapshots of the database in {@code $BUDGET_HOME/backups} (04 §4). The log lives only in the database, so
 * these are what preserve the history.
 *
 * <p>A snapshot is written under a temporary name, checked, and renamed to a {@link SnapshotName} only then,
 * so a file of that naming is always a whole, verified copy. The folder and the files are their owner's alone
 * ({@link OwnerOnly}). One snapshot is taken at a time. It cannot be taken inside {@code db.write}: see
 * {@link Snapshots#write}.
 *
 * <p>A nightly snapshot has the export of what the user authored beside it, under the same name ending
 * {@code .yaml}: the pair is written together and deleted together. The nightly run takes one only when the
 * database has changed since the newest snapshot, so the folder does not fill with copies of one database.
 */
public final class BackupService {
    public static final String FOLDER = OwnerOnly.BACKUPS;

    private static final System.Logger LOG = System.getLogger(BackupService.class.getName());

    private final Db db;
    private final Path folder;
    private final Clock clock;
    private final Retention retention;
    private final ConfigExportService export;
    private final ChangeLog changes;
    private final Snapshots snapshots;
    private final Object oneAtATime = new Object();
    private volatile Optional<Failure> lastFailure = Optional.empty();

    public BackupService(Db db, Stores stores, Path home, Clock clock, Retention retention,
            ConfigExportService export) {
        this.db = db;
        this.changes = stores.changes();
        this.snapshots = stores.snapshots();
        this.folder = home.toAbsolutePath().normalize().resolve(FOLDER);
        this.clock = clock;
        this.retention = retention;
        this.export = export;
    }

    /** The name of the export that belongs beside a snapshot. */
    public static String exportName(SnapshotName snapshot) {
        String name = snapshot.fileName();
        return name.substring(0, name.lastIndexOf('.')) + ".yaml";
    }

    /** Takes a snapshot and returns what was written. */
    public Snapshot snapshot(SnapshotReason reason) throws BackupFailed {
        synchronized (oneAtATime) {
            try {
                Snapshot taken = write(reason);
                lastFailure = Optional.empty();
                return taken;
            } catch (IOException | StoreException e) {
                String why = why(e);
                lastFailure = Optional.of(new Failure(clock.instant(), reason, why));
                LOG.log(System.Logger.Level.WARNING, "snapshot failed, reason " + reason.text() + ", in " + folder, e);
                throw new BackupFailed("the snapshot in " + folder + " failed: " + why, e);
            }
        }
    }

    /** What a nightly run did. */
    public sealed interface Nightly {
        /** The database had changed since the newest snapshot, or there was none: this one was taken. */
        record Taken(Snapshot snapshot) implements Nightly {}

        /** The newest snapshot holds the database as it is: nothing was written and nothing deleted. */
        record Unchanged(Snapshot newest) implements Nightly {}
    }

    /**
     * The nightly run (04 §4). A database that has not changed since the newest snapshot, whatever the reason
     * that one was taken for, is not copied again: the run writes nothing, deletes nothing and says so.
     * Otherwise it takes the nightly snapshot and writes the export beside it, and then the retention rule
     * deletes the nightly snapshots it no longer keeps, each with its export. Nothing is deleted when the
     * snapshot fails or its export cannot be written, and the run does not fail for the export. A snapshot of
     * another reason is never deleted, and no file that is not a snapshot by name, or the export of one that
     * is being deleted, is ever touched.
     */
    public Nightly nightly() throws BackupFailed {
        synchronized (oneAtATime) {
            Optional<Snapshot> holdsIt = newestIfUnchanged();
            if (holdsIt.isPresent()) {
                LOG.log(System.Logger.Level.INFO, "nothing has changed since snapshot {0}: none taken",
                        plain(holdsIt.get().file().getFileName()));
                return new Nightly.Unchanged(holdsIt.get());
            }
            Snapshot taken = snapshot(SnapshotReason.NIGHTLY);
            if (exportedBeside(taken)) {
                deleteExpired();
            }
            return new Nightly.Taken(taken);
        }
    }

    private boolean exportedBeside(Snapshot taken) {
        String yaml = exportName(SnapshotName.parse(taken.file().getFileName().toString()).orElseThrow());
        try {
            byte[] text = export.export().getBytes(StandardCharsets.UTF_8);
            OwnerOnly.write(folder.resolve(yaml), text, OwnerOnly.Mode.WRITTEN);
            LOG.log(System.Logger.Level.INFO, "export {0} written: {1} bytes", plain(yaml, text.length));
            return true;
        } catch (IOException | RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "export " + yaml + " not written, and no old snapshot deleted", e);
            return false;
        }
    }

    private void deleteExpired() {
        try {
            for (SnapshotName name : retention.expired(names())) {
                Path beside = folder.resolve(exportName(name));
                if (Files.isRegularFile(beside, LinkOption.NOFOLLOW_LINKS)) {
                    Files.delete(beside);
                }
                Files.delete(folder.resolve(name.fileName()));
                LOG.log(System.Logger.Level.INFO, "snapshot {0} deleted", plain(name.fileName()));
            }
        } catch (IOException e) {
            LOG.log(System.Logger.Level.WARNING, "old snapshots could not be deleted", e);
        }
    }

    /**
     * When the oldest change that the newest snapshot does not hold was made: the time of the first row of the
     * log beyond the newest row in that snapshot, or of the first row of all when there is no snapshot or the
     * newest cannot be read. Empty when the log has no row beyond it, however old that snapshot is, and when
     * there is neither a snapshot nor a transaction: categories and accounts alone are not worth a snapshot
     * before the nightly hour.
     *
     * <p>This is not the rule of {@link #nightly}, which compares everything a snapshot is tallied by. A
     * migration that adds no row leaves nothing unsaved here, and the nightly run still takes a snapshot.
     */
    public Optional<Instant> unsavedSince() {
        Optional<SnapshotName> newest = list().stream().max(SnapshotName::compareTo);
        Tally live = snapshots.tally(db);
        if (live.changes() == 0 || live.txns() == 0 && newest.isEmpty()) {
            return Optional.empty();
        }
        long held = newest.map(this::newestChangeIn).orElse(0L);
        return db.read(sql -> changes.firstAfter(sql, held)).map(ChangeEntry::at);
    }

    /** The id of the newest row of the log in a snapshot; 0 for one that cannot be read, which holds nothing. */
    private long newestChangeIn(SnapshotName name) {
        try {
            return snapshots.tallyOf(folder.resolve(name.fileName())).newestChange();
        } catch (StoreException e) {
            LOG.log(System.Logger.Level.WARNING, "snapshot " + name.fileName() + " cannot be read, so it counts as "
                    + "holding nothing", e);
            return 0;
        }
    }

    /**
     * The newest snapshot, of any reason, if the database is still as that snapshot holds it. What the
     * snapshot holds is read from the file, which was checked when it was written: a few counts, not the
     * integrity check again. A snapshot or a database that cannot be read counts as a change, and is logged.
     */
    private Optional<Snapshot> newestIfUnchanged() {
        try {
            Optional<SnapshotName> newest = names().stream().max(SnapshotName::compareTo);
            if (newest.isEmpty()
                    || !snapshots.tallyOf(folder.resolve(newest.get().fileName())).equals(snapshots.tally(db))) {
                return Optional.empty();
            }
            return Optional.of(describe(newest.get()));
        } catch (IOException | StoreException e) {
            LOG.log(System.Logger.Level.WARNING, "cannot tell whether the database has changed since the newest "
                    + "snapshot in " + folder + ", so it counts as changed", e);
            return Optional.empty();
        }
    }

    public BackupStatus status() {
        List<SnapshotName> names = list();
        Optional<Snapshot> newest = names.stream().max(SnapshotName::compareTo).map(name -> {
            try {
                return describe(name);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
        int nightly = (int) names.stream().filter(Retention::manages).count();
        return new BackupStatus(newest, names.size(), nightly, lastFailure);
    }

    private Snapshot write(SnapshotReason reason) throws IOException {
        // What a snapshot cut short by a kill left goes first.
        OwnerOnly.folder(folder);
        OwnerOnly.clearParts(folder);
        LocalDateTime minute = LocalDateTime.ofInstant(clock.instant(), clock.getZone()).truncatedTo(ChronoUnit.MINUTES);
        Path part = OwnerOnly.part(folder);
        try {
            Tally tally = snapshots.write(db, part);
            OwnerOnly.sync(part);
            List<SnapshotName> sameMinute = names().stream().filter(n -> n.minute().equals(minute)).toList();
            SnapshotName name = new SnapshotName(minute,
                    1 + sameMinute.stream().mapToInt(SnapshotName::sequence).max().orElse(0), reason);
            Files.move(part, folder.resolve(name.fileName()));
            OwnerOnly.syncFolder(folder);
            Snapshot taken = describe(name);
            LOG.log(System.Logger.Level.INFO, "snapshot {0} written: {1} bytes, {2} changes, {3} transactions",
                    plain(name.fileName(), taken.sizeBytes(), tally.changes(), tally.txns()));
            return taken;
        } finally {
            Files.deleteIfExists(part);
        }
    }

    /**
     * In words fit for the status and the message shown: the file system's reason, which may name a path in
     * the folder, or the store's message. The log has the throwable.
     */
    private static String why(Exception e) {
        return switch (e) {
            case AccessDeniedException _ -> "permission denied";
            case FileAlreadyExistsException exists -> exists.getFile() + " is in the way";
            case FileSystemException fs when fs.getReason() != null -> fs.getReason();
            case IOException io -> io.getClass().getSimpleName() + (io.getMessage() == null ? "" : " " + io.getMessage());
            default -> e.getMessage();
        };
    }

    private Snapshot describe(SnapshotName name) throws IOException {
        Path file = folder.resolve(name.fileName());
        return new Snapshot(file, Files.size(file), takenAt(name), name.reason());
    }

    private Instant takenAt(SnapshotName name) {
        return name.minute().atZone(clock.getZone()).toInstant();
    }

    private List<SnapshotName> list() {
        try {
            return names();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The snapshots in the folder: regular files named as {@link SnapshotName} writes them. */
    private List<SnapshotName> names() throws IOException {
        if (!Files.isDirectory(folder)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(folder)) {
            return files.filter(f -> Files.isRegularFile(f, LinkOption.NOFOLLOW_LINKS))
                    .flatMap(f -> SnapshotName.parse(f.getFileName().toString()).stream())
                    .toList();
        }
    }
}
