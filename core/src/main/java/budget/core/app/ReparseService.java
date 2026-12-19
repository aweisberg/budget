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

import budget.core.app.ImportReport.AccountInfo;
import budget.core.app.ImportReport.Outcome;
import budget.core.ingest.AcceptedFile;
import budget.core.ingest.Check;
import budget.core.ingest.FormatRegistry;
import budget.core.ingest.ParsedFile;
import budget.core.ingest.SourceFormat;
import budget.core.ledger.LedgerFile;
import budget.core.model.ChangeKind;
import budget.core.model.DomainException;
import budget.core.model.FileStatus;
import budget.core.model.TxnKey;
import budget.core.store.Account;
import budget.core.store.Accounts;
import budget.core.store.ArchiveStore;
import budget.core.store.ChangeDetail;
import budget.core.store.ChangeEntry;
import budget.core.store.ChangeLog;
import budget.core.store.CurrentFile;
import budget.core.store.Db;
import budget.core.store.FileState;
import budget.core.store.ImportFile;
import budget.core.store.ImportFiles;
import budget.core.store.RawRecords;
import budget.core.store.RawRow;
import budget.core.store.Sql;
import budget.core.store.Stored;
import budget.core.store.Stores;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * Reparse (02 §8.1): how a parser fix reaches files that are imported already. Every file that is not
 * withdrawn is read again from the archive with the formats registered now, and whatever comes out
 * differently is appended to the history: a new parse beside the old one, a new state, new versions of the
 * transactions. Nothing is deleted, and a file that reads as it did gets nothing new.
 *
 * <p>{@link #preview} says what a reparse would change and writes nothing. {@link #reparse} takes a snapshot
 * and then does everything in one transaction under one {@code change_log} row of kind {@code reparse}, so it
 * lands whole or not at all.
 *
 * <p>A file is read as the import pipeline would read it now, with two things kept from when it was
 * settled. Its account stays, as long as that account reads the format the file is found to be; a file that
 * waits for an account keeps waiting. And its cross-file checks are run against the files that were accepted
 * in its account when the pipeline last settled it, each as it reads now, so that a file is asked the question
 * it was asked then and, with unchanged parsers, gives the answer it gave then.
 */
public final class ReparseService {
    private static final System.Logger LOG = System.getLogger(ReparseService.class.getName());

    private final Db db;
    private final ArchiveStore archive;
    private final FormatRegistry formats;
    private final ChangeLog changes;
    private final LedgerService ledger;
    private final Categorizer categorizer;
    private final BackupService backups;
    private final Stores stores;
    private final Accounts accounts;
    private final ImportFiles files;
    private final RawRecords raw;

    public ReparseService(Db db, Stores stores, ArchiveStore archive, FormatRegistry formats, LedgerService ledger,
            Categorizer categorizer, BackupService backups) {
        this.db = db;
        this.archive = archive;
        this.formats = formats;
        this.changes = stores.changes();
        this.ledger = ledger;
        this.categorizer = categorizer;
        this.backups = backups;
        this.stores = stores;
        this.accounts = stores.accounts();
        this.files = stores.files();
        this.raw = stores.raw();
    }

    /**
     * A registered format whose parser is newer than the one {@code files} files were last read with. A file
     * was last read by the change that wrote its state, or by a reparse since.
     */
    public record Newer(String formatId, int parserVersion, int files) {}

    /**
     * What a reparse would do: of the {@code files} it would read, {@code filesChanged} read differently, and
     * the ledger would get that many new versions of each kind.
     */
    public record Preview(int files, int filesChanged, int added, int changed, int removed, List<Newer> newer) {
        public Preview {
            newer = List.copyOf(newer);
        }

        /** Transactions that would be added, changed or removed. */
        public int transactionsChanged() {
            return added + changed + removed;
        }

        public boolean changesNothing() {
            return filesChanged == 0 && transactionsChanged() == 0;
        }
    }

    /** What a reparse did. {@code snapshot} is the snapshot taken first, as a path under the home. */
    public record Report(long changeId, String snapshot, Preview done, LedgerComparison ledger) {}

    /** What the row of a reparse says it did, for as long as the row is in the log. */
    public record Done(long changeId, Instant at, int files, int filesChanged, int added, int changed, int removed,
            LedgerComparison.Counts ledger) {}

    /** The newest reparse in the log. */
    public Optional<Done> last() {
        List<ChangeEntry> reparses = db.read(sql -> changes.ofKind(sql, ChangeKind.REPARSE));
        return reparses.isEmpty() ? Optional.empty() : Optional.of(done(reparses.getLast()));
    }

    private Done done(ChangeEntry row) {
        ChangeDetail.Reparse detail = row.detail(ChangeDetail.Reparse.class);
        ChangeDetail.Counts versions = detail.versions();
        return new Done(row.id(), row.at(), detail.files(), detail.filesChanged(), versions.add(),
                versions.change(), versions.remove(), LedgerComparison.Counts.of(detail.ledger()));
    }

    /** The formats whose parser is newer than what some file was last read with, in the registry's order. */
    public List<Newer> newer() {
        return db.read(this::newer);
    }

    /** What {@link #reparse} would do now. Reads every file and writes nothing. */
    public Preview preview() {
        return db.read(sql -> plan(sql).preview(newer(sql)));
    }

    /**
     * Reads every file again and appends what differs.
     *
     * @throws BackupFailed when the snapshot cannot be taken; nothing is written then
     * @throws DomainException when an archived file cannot be read, is no longer the file that was imported,
     *     or is accepted with no records where it had some, which cannot be stored yet (04 §3: a file's
     *     parse is the rows of its newest change); nothing is written then, and the message names the file
     *     by its id. {@link #preview} refuses the same.
     */
    public Report reparse() {
        String snapshot = BackupService.FOLDER + "/" + backups.snapshot(SnapshotReason.REPARSE).file().getFileName();
        return db.write(sql -> {
            Plan plan = plan(sql);
            Preview planned = plan.preview(List.of());
            Set<String> before = LedgerComparison.keys(stores, sql);
            LedgerComparison comparison = LedgerComparison.planned(before, plan.gone(), planned.added(), stores, sql);
            long changeId = changes.append(sql, detail(snapshot, planned, comparison));
            for (Reread r : plan.rereads()) {
                if (r.recordsDiffer()) {
                    raw.appendParse(sql, r.file().id(), changeId, r.rows());
                }
                if (r.differs()) {
                    files.appendState(sql, IngestService.state(r.file(), changeId, r.status(), r.account(),
                            r.format(), r.parsed(), r.report()));
                }
                r.failure().ifPresent(warning -> LOG.log(System.Logger.Level.WARNING, warning));
            }
            plan.ledger().forEach((accountId, expected) -> {
                LedgerChange done = ledger.reconcile(sql, accountId, changeId);
                if (!done.equals(expected)) {
                    throw new IllegalStateException("the ledger of " + accountId + " changed differently from its "
                            + "preview: expected " + expected + ", done " + done);
                }
            });
            LedgerComparison compared = LedgerComparison.between(before, stores, sql);
            if (!compared.equals(comparison)) {
                throw new IllegalStateException("the ledger compares differently from its preview: expected "
                        + comparison + ", done " + compared);
            }
            categorizer.recomputeAll(sql);
            LOG.log(System.Logger.Level.INFO, "change {0}: reparse read {1} files, {2} differ; {3} add, {4} change, "
                            + "{5} remove",
                    plain(changeId, planned.files(), planned.filesChanged(), planned.added(), planned.changed(),
                            planned.removed()));
            return new Report(changeId, snapshot, planned, comparison);
        });
    }

    /** One file as it reads now, before its cross-file checks: it has a parse only when it has an account. */
    private record Reading(CurrentFile current, byte[] bytes, SourceFormat format, Account account,
            ParsedFile parsed) {
        ImportFile file() {
            return current.file();
        }
    }

    /**
     * One file as a reparse leaves it, and whether that differs from what is stored. {@code failure} is what
     * the log says when the reparse is applied and the file fails its checks as it did not before
     * ({@link FailedChecks}); a preview logs nothing.
     */
    private record Reread(ImportFile file, FileStatus status, Account account, SourceFormat format, ParsedFile parsed,
            List<RawRow> rows, ImportReport report, boolean recordsDiffer, boolean differs,
            Optional<String> failure) {}

    /** Every file as a reparse leaves it, in the order they were received, and what each account's ledger does. */
    private record Plan(List<Reread> rereads, Map<String, LedgerChange> ledger) {
        Preview preview(List<Newer> newer) {
            return new Preview(rereads.size(), (int) rereads.stream().filter(Reread::differs).count(),
                    ledger.values().stream().mapToInt(LedgerChange::adds).sum(),
                    ledger.values().stream().mapToInt(LedgerChange::changes).sum(),
                    ledger.values().stream().mapToInt(LedgerChange::removes).sum(), newer);
        }

        /** The keys that leave the ledger. */
        List<String> gone() {
            return ledger.values().stream().flatMap(c -> c.gone().stream()).map(TxnKey::value).toList();
        }
    }

    private Plan plan(Sql sql) {
        Map<Long, Reading> readings = new LinkedHashMap<>();
        files.currentAll(sql).stream()
                .filter(f -> f.state().value().status() != FileStatus.WITHDRAWN)
                .sorted(Comparator.comparing((CurrentFile f) -> f.file().file().receivedAt())
                        .thenComparing(f -> f.file().id()))
                .forEach(f -> readings.put(f.file().id(), read(sql, f)));
        List<Reread> rereads = readings.values().stream().map(r -> settle(sql, r, readings)).toList();
        Map<String, LedgerChange> changes = new LinkedHashMap<>();
        for (Account a : accounts.all(sql)) {
            List<LedgerFile> accepted = rereads.stream()
                    .filter(r -> r.status() == FileStatus.ACCEPTED && r.account().id().equals(a.id()))
                    .sorted(Comparator.comparing((Reread r) -> r.file().id()))
                    .map(r -> LedgerService.ledgerFile(r.file(), r.parsed().observations())).toList();
            changes.put(a.id(), ledger.previewOf(sql, a.id(), accepted));
        }
        return new Plan(rereads, changes);
    }

    /** Steps 3 and 4 of the pipeline and the parse, for a file that was settled before. */
    private Reading read(Sql sql, CurrentFile current) {
        FileState stored = current.state().value();
        byte[] bytes = bytes(current.file());
        SourceFormat format = IngestService.detect(formats, bytes);
        if (format == null) {
            return new Reading(current, bytes, null, null, null);
        }
        Account account = stored.accountId() == null ? null
                : accounts.byId(sql, stored.accountId()).filter(a -> a.formatId().equals(format.id())).orElse(null);
        boolean waits = stored.status() == FileStatus.NEEDS_ACCOUNT && format.id().equals(stored.formatId());
        if (account == null && !waits) {
            List<Account> reading = accounts.all(sql).stream()
                    .filter(a -> a.active() && a.formatId().equals(format.id())).toList();
            account = reading.size() == 1 ? reading.getFirst() : null;
        }
        return new Reading(current, bytes, format, account, account == null ? null : format.parse(bytes));
    }

    private byte[] bytes(ImportFile file) {
        return switch (Archived.read(archive, file, LOG)) {
            case Archived.Intact(byte[] bytes) -> bytes;
            case Archived.Lost.UNREADABLE -> throw new DomainException("File " + file.id()
                    + " could not be read from the archive. Nothing was reparsed.");
            case Archived.Lost.CHANGED -> throw new DomainException("File " + file.id()
                    + " in the archive is no longer the file that was imported: its SHA-256 differs. Nothing was "
                    + "reparsed.");
        };
    }

    /** Step 5 of the pipeline without the ledger: the checks, the status they give, and the comparison. */
    private Reread settle(Sql sql, Reading r, Map<Long, Reading> readings) {
        ImportFile file = r.file();
        FileState stored = r.current().state().value();
        FileStatus status;
        List<Check> checks = List.of();
        ImportReport report;
        if (r.format() == null) {
            status = FileStatus.UNRECOGNIZED;
            report = new ImportReport(IngestService.info(file), Outcome.UNRECOGNIZED, null, null, null, null, null,
                    checks);
        } else if (r.account() == null) {
            status = FileStatus.NEEDS_ACCOUNT;
            report = new ImportReport(IngestService.info(file), Outcome.NEEDS_ACCOUNT,
                    IngestService.formatInfo(r.format()), null, null, null, null, checks);
        } else {
            checks = new ArrayList<>(r.parsed().checks());
            if (!IngestService.errorFailed(checks)) {
                checks.addAll(r.format().crossCheck(acceptedThen(sql, r, readings), r.parsed()));
            }
            status = IngestService.errorFailed(checks) ? FileStatus.FAILED : FileStatus.ACCEPTED;
            // The ledger section says what one import did; what a reparse does is in its own report.
            report = new ImportReport(IngestService.info(file),
                    status == FileStatus.FAILED ? Outcome.FAILED : Outcome.ACCEPTED,
                    IngestService.formatInfo(r.format()), new AccountInfo(r.account().id(), r.account().name()),
                    IngestService.dates(r.parsed().observations()), IngestService.rows(r.parsed()), null, checks);
        }
        List<RawRow> rows = r.parsed() == null ? List.of() : ledger.rawRows(r.parsed());
        List<RawRow> storedRows = raw.currentParse(sql, file.id())
                .map(p -> p.records().stream().map(Stored::value).toList()).orElse(List.of());
        List<Check> storedChecks = stored.reportJson() == null ? List.of()
                : ImportReport.fromJson(stored.reportJson()).checks();
        if (status == FileStatus.ACCEPTED && rows.isEmpty() && !storedRows.isEmpty()) {
            LOG.log(System.Logger.Level.WARNING, "file {0} had {1} records and reads as none, "
                    + "format {2}, parser version {3}",
                    plain(file.id(), storedRows.size(), r.format().id(), r.format().parserVersion()));
            throw new DomainException("File " + file.id() + " had records and now reads as none at all, and a "
                    + "reparse cannot store an empty parse yet. Nothing was reparsed.");
        }
        // A file that is not accepted and gives no records keeps the parse it has: there is nothing to put
        // beside it, and the ledger reads only accepted files.
        boolean recordsDiffer = !rows.equals(storedRows) && !(rows.isEmpty() && status != FileStatus.ACCEPTED);
        boolean settledAnew = status != stored.status() || !report.checks().equals(storedChecks);
        boolean differs = recordsDiffer || settledAnew
                || !Objects.equals(r.account() == null ? null : r.account().id(), stored.accountId())
                || !Objects.equals(r.format() == null ? null : r.format().id(), stored.formatId());
        Optional<String> failure = status == FileStatus.FAILED && settledAnew
                ? Optional.of(FailedChecks.warning(file.id(), r.format().id(), r.account().id(), checks, r.bytes()))
                : Optional.empty();
        return new Reread(file, status, r.account(), r.format(), r.parsed(), rows, report, recordsDiffer, differs,
                failure);
    }

    /**
     * What the file's cross-file checks compare it with: the files that were accepted in its account when the
     * pipeline last settled it, in file id order, each with the observations it gives now. One that is
     * withdrawn since is not read again and stands with its stored parse.
     */
    private List<AcceptedFile> acceptedThen(Sql sql, Reading r, Map<Long, Reading> readings) {
        long settledBy = files.lastSettledBy(sql, r.file().id()).orElseThrow();
        List<AcceptedFile> then = new ArrayList<>();
        for (ImportFile other : files.acceptedBefore(sql, r.account().id(), settledBy)) {
            if (other.id() == r.file().id()) {
                continue;
            }
            Reading now = readings.get(other.id());
            if (now == null) {
                then.add(new AcceptedFile(other.file().originalName(),
                        ledger.load(sql, other).ledgerFile().observations()));
            } else if (now.parsed() != null && now.account().id().equals(r.account().id())) {
                then.add(new AcceptedFile(other.file().originalName(), now.parsed().observations()));
            }
        }
        return then;
    }

    private List<Newer> newer(Sql sql) {
        Map<Long, Map<String, Integer>> reparses = new LinkedHashMap<>();
        changes.ofKind(sql, ChangeKind.REPARSE)
                .forEach(row -> reparses.put(row.id(), row.detail(ChangeDetail.Reparse.class).formats()));
        Map<String, Integer> behind = new TreeMap<>();
        for (CurrentFile f : files.currentAll(sql)) {
            FileState s = f.state().value();
            if (s.status() == FileStatus.WITHDRAWN || s.formatId() == null || s.parserVersion() == null) {
                continue;
            }
            int readWith = s.parserVersion();
            for (Map.Entry<Long, Map<String, Integer>> reparse : reparses.entrySet()) {
                Integer version = reparse.getValue().get(s.formatId());
                if (reparse.getKey() > s.changeId() && version != null) {
                    readWith = Math.max(readWith, version);
                }
            }
            int registered = formats.byId(s.formatId()).map(SourceFormat::parserVersion).orElse(readWith);
            if (registered > readWith) {
                behind.merge(s.formatId(), 1, Integer::sum);
            }
        }
        return formats.formats().stream().filter(f -> behind.containsKey(f.id()))
                .map(f -> new Newer(f.id(), f.parserVersion(), behind.get(f.id()))).toList();
    }

    /**
     * What the {@code reparse} row holds: the snapshot, the parser version of every registered format, which
     * is what says later that a file was read with it though it got no new state, and counts: of the files,
     * of the versions the ledger gets, and of the ledger before and after.
     */
    private ChangeDetail.Reparse detail(String snapshot, Preview planned, LedgerComparison comparison) {
        Map<String, Integer> versions = new LinkedHashMap<>();
        formats.formats().forEach(f -> versions.put(f.id(), f.parserVersion()));
        return new ChangeDetail.Reparse(snapshot, versions, planned.files(), planned.filesChanged(),
                new ChangeDetail.Counts(planned.added(), planned.changed(), planned.removed()), comparison.detail());
    }
}
