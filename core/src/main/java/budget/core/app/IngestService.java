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
import static budget.core.model.Words.word;

import budget.core.app.ImportReport.AccountInfo;
import budget.core.app.ImportReport.Dates;
import budget.core.app.ImportReport.FileInfo;
import budget.core.app.ImportReport.FormatInfo;
import budget.core.app.ImportReport.Ledger;
import budget.core.app.ImportReport.Outcome;
import budget.core.app.ImportReport.Rows;
import budget.core.ingest.AcceptedFile;
import budget.core.ingest.Check;
import budget.core.ingest.FileProbe;
import budget.core.ingest.FormatRegistry;
import budget.core.ingest.Observation;
import budget.core.ingest.ParsedFile;
import budget.core.ingest.RecordKind;
import budget.core.ingest.Severity;
import budget.core.ingest.SourceFormat;
import budget.core.ingest.Status;
import budget.core.model.FileStatus;
import budget.core.model.TxnKey;
import budget.core.store.Account;
import budget.core.store.Accounts;
import budget.core.store.ArchiveStore;
import budget.core.store.ArchivedFile;
import budget.core.store.ChangeDetail;
import budget.core.store.ChangeLog;
import budget.core.store.Channel;
import budget.core.store.CurrentFile;
import budget.core.store.Db;
import budget.core.store.FileState;
import budget.core.store.ImportFile;
import budget.core.store.ImportFiles;
import budget.core.store.RawRecords;
import budget.core.store.RawRow;
import budget.core.store.Sha256;
import budget.core.store.Sql;
import budget.core.store.Stored;
import budget.core.store.Stores;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The import pipeline (02 §2), account assignment and withdrawal. Each step that settles a file is one
 * {@code db.write}: it lands whole or not at all, the ledger change together with the classification of the
 * transactions it added, changed or removed (step 7).
 *
 * <p>A new file is archived first, then its {@code import_file} row and its {@code import} change are written
 * together, so the change can name the file. Steps 3 to 6 follow in a second write. If that one fails, the
 * file and the change stay without a state; offering the same bytes again resumes the file under a new
 * {@code import} change instead of calling it a duplicate. Offering the bytes of a withdrawn file restores it:
 * steps 5 and 6 again, into the account it was withdrawn from.
 *
 * <p>Bytes come in one way, {@link #upload}, and a file's format decides its account. Where two accounts read
 * the format, the file waits for {@link #assign}.
 */
public final class IngestService {
    private static final System.Logger LOG = System.getLogger(IngestService.class.getName());
    private static final int SHORT_SHA = 16;

    private final Db db;
    private final ArchiveStore archive;
    private final FormatRegistry formats;
    private final ChangeLog changes;
    private final LedgerService ledger;
    private final Categorizer categorizer;
    private final Accounts accounts;
    private final ImportFiles files;
    private final RawRecords raw;

    public IngestService(Db db, Stores stores, ArchiveStore archive, FormatRegistry formats, LedgerService ledger,
            Categorizer categorizer) {
        this.db = db;
        this.archive = archive;
        this.formats = formats;
        this.changes = stores.changes();
        this.ledger = ledger;
        this.categorizer = categorizer;
        this.accounts = stores.accounts();
        this.files = stores.files();
        this.raw = stores.raw();
    }

    /** A file a client sent: its name and its bytes. */
    public record Upload(String name, byte[] bytes) {
        public Upload {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(bytes, "bytes");
        }
    }

    /** What became of one file that was sent: its report, or why it was refused before anything was written. */
    public sealed interface Uploaded {
        record Reported(ImportReport report) implements Uploaded {}

        record Refused(String name, String why) implements Uploaded {}
    }

    /**
     * Imports the files a client sent, one or several, as one import (02 §7): each by itself, so one that fails
     * or is refused does not stop the others, and in the order of {@link #inOrder}, each received later than
     * the one before it. Answers what became of each, in the order they were imported.
     */
    public List<Uploaded> upload(List<Upload> uploads) {
        List<Uploaded> done = new ArrayList<>();
        Instant last = null;
        for (Offer offer : inOrder(uploads.stream()
                .map(u -> new Offer(u.name(), u.bytes(), detect(formats, u.bytes()))).toList())) {
            try {
                ImportReport report = ingest(offer, last);
                Instant received = report.file().receivedAt();
                last = last == null || received.isAfter(last) ? received : last;
                done.add(new Uploaded.Reported(report));
            } catch (ImportRefused e) {
                LOG.log(System.Logger.Level.WARNING, "import of {0} refused, sha256 {1}, format {2}: {3}",
                        plain(offer.name, offer.sha.substring(0, SHORT_SHA), id(offer.format), e.getMessage()));
                done.add(new Uploaded.Refused(offer.name, e.getMessage()));
            }
        }
        return done;
    }

    /**
     * The order several files are imported in (02 §7): of two that are of one account, the one whose rows reach
     * the later date comes later, and two that tie keep the order given. The files of an account change places
     * among themselves only, so every other file keeps its place: one whose account or last date is not
     * known before it is imported (no one format or account for it, a parse that fails, no dated row), and one
     * whose bytes the database knows or an earlier file of the list has, which is not received now and so
     * ranks where it did.
     *
     * <p>The account is the one the format resolves to, and the last date is read from the parse, which
     * {@link #parseAndAccept} then takes from the same {@link Offer}: no file is parsed twice.
     */
    private List<Offer> inOrder(List<Offer> given) {
        Map<String, List<Integer>> places = new LinkedHashMap<>();
        Map<Offer, LocalDate> reaches = new IdentityHashMap<>();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < given.size(); i++) {
            Offer offer = given.get(i);
            if (!seen.add(offer.sha) || offer.format == null
                    || db.read(sql -> files.bySha256(sql, offer.sha)).isPresent()) {
                continue;
            }
            Account account = db.read(sql -> resolve(sql, offer.format));
            LocalDate last = account == null || errorFailed(offer.parsed().checks()) ? null
                    : max(offer.parsed().observations());
            if (last != null) {
                reaches.put(offer, last);
                places.computeIfAbsent(account.id(), id -> new ArrayList<>()).add(i);
            }
        }
        List<Offer> ordered = new ArrayList<>(given);
        for (List<Integer> ofAccount : places.values()) {
            List<Offer> byDate = ofAccount.stream().map(given::get).sorted(Comparator.comparing(reaches::get)).toList();
            for (int k = 0; k < ofAccount.size(); k++) {
                ordered.set(ofAccount.get(k), byDate.get(k));
            }
        }
        return ordered;
    }

    /**
     * The bytes a caller offered under a name, their hash, the one format that claims them (null when none or
     * several do), and their parse, which is made when first asked for and once.
     */
    private static final class Offer {
        final String name;
        final byte[] bytes;
        final String sha;
        final SourceFormat format;
        private ParsedFile parsed;

        Offer(String name, byte[] bytes, SourceFormat format) {
            this.name = Objects.requireNonNull(name, "originalName");
            this.bytes = bytes;
            this.sha = Sha256.hex(bytes);
            this.format = format;
        }

        ParsedFile parsed() {
            if (parsed == null) {
                parsed = format.parse(bytes);
            }
            return parsed;
        }
    }

    /** {@code after}: the time the file before this one in the same import was received at, if there was one. */
    private ImportReport ingest(Offer offer, Instant after) {
        SourceFormat format = offer.format;
        ChangeDetail.Import detail = ChangeDetail.Import.offered(offer.name, Channel.UPLOAD);

        Optional<ImportFile> known = db.read(sql -> files.bySha256(sql, offer.sha));
        if (known.isPresent()) {
            ImportFile file = known.get();
            Optional<CurrentFile> settled = db.read(sql -> files.current(sql, file.id()));
            FileState was = settled.map(c -> c.state().value()).orElse(null);
            if (was != null && was.status() == FileStatus.WITHDRAWN && format != null) {
                return db.write(sql -> {
                    Account account = usable(sql, was.accountId(), format);
                    long changeId = changes.append(sql, file.id(), detail.asRestored());
                    return parseAndAccept(sql, file, changeId, offer, account);
                });
            }
            if (settled.isPresent()) {
                db.write(sql -> changes.append(sql, file.id(), detail.asDuplicate()));
                LOG.log(System.Logger.Level.INFO, "file {0}: duplicate", plain(file.id()));
                return ImportReport.fromJson(settled.get().state().value().reportJson()).asDuplicate();
            }
            return db.write(sql -> settle(sql, file, changes.append(sql, file.id(), detail.asResumed()), offer));
        }

        ArchivedFile archived;
        try {
            archived = archive.store(offer.bytes, offer.name, Channel.UPLOAD, after).file();
        } catch (IOException e) {
            throw new UncheckedIOException("cannot archive the file", e);
        }
        long[] ids = db.write(sql -> {
            long fileId = files.insert(sql, archived);
            return new long[] {fileId, changes.append(sql, fileId, detail)};
        });
        ImportFile file = new ImportFile(ids[0], archived);
        return db.write(sql -> settle(sql, file, ids[1], offer));
    }

    /** Gives a file in {@code needs_account} its account, then parses and reconciles it (steps 5 and 6). */
    public ImportReport assign(long fileId, String accountId) {
        try {
            return assigned(fileId, accountId);
        } catch (ImportRefused e) {
            LOG.log(System.Logger.Level.WARNING, "file {0} not given account {1}: {2}",
                    plain(fileId, accountId, e.getMessage()));
            throw e;
        }
    }

    private ImportReport assigned(long fileId, String accountId) {
        return db.write(sql -> {
            CurrentFile current = settled(sql, fileId, FileStatus.NEEDS_ACCOUNT);
            String formatId = current.state().value().formatId();
            SourceFormat format = formats.byId(formatId)
                    .orElseThrow(() -> new ImportRefused("format " + formatId + " is no longer registered"));
            Account account = usable(sql, accountId, format);
            byte[] bytes;
            try {
                bytes = archive.read(current.file().file().path());
            } catch (IOException e) {
                throw new UncheckedIOException("cannot read the archived file", e);
            }
            long changeId = changes.append(sql, fileId, new ChangeDetail.Assign(accountId));
            return parseAndAccept(sql, current.file(), changeId,
                    new Offer(current.file().file().originalName(), bytes, format), account);
        });
    }

    /**
     * Takes an accepted file out of its account's ledger. Its bytes and parse stay; a {@code withdrawn} state
     * keeps the file's last report.
     */
    public LedgerChange withdraw(long fileId) {
        return db.write(sql -> {
            FileState s = settled(sql, fileId, FileStatus.ACCEPTED).state().value();
            long changeId = changes.append(sql, fileId, new ChangeDetail.Withdraw());
            files.appendState(sql, new FileState(fileId, changeId, FileStatus.WITHDRAWN, s.accountId(), s.formatId(),
                    s.parserVersion(), s.minDate(), s.maxDate(), s.minPostedDate(), s.maxPostedDate(),
                    s.reportJson()));
            LOG.log(System.Logger.Level.INFO, "file {0}: withdrawn", plain(fileId));
            return reconcile(sql, s.accountId(), changeId);
        });
    }

    /** Steps 3 to 6 for a file whose {@code import} change is written. */
    private ImportReport settle(Sql sql, ImportFile file, long changeId, Offer offer) {
        SourceFormat format = offer.format;
        if (format == null) {
            ImportReport report = new ImportReport(info(file), Outcome.UNRECOGNIZED, null, null, null, null, null,
                    List.of());
            return finish(sql, file, changeId, FileStatus.UNRECOGNIZED, null, null, null, report);
        }
        Account account = resolve(sql, format);
        if (account == null) {
            ImportReport report = new ImportReport(info(file), Outcome.NEEDS_ACCOUNT, formatInfo(format), null, null,
                    null, null, List.of());
            return finish(sql, file, changeId, FileStatus.NEEDS_ACCOUNT, null, format, null, report);
        }
        return parseAndAccept(sql, file, changeId, offer, account);
    }

    /** Steps 5 to 7. */
    private ImportReport parseAndAccept(Sql sql, ImportFile file, long changeId, Offer offer, Account account) {
        SourceFormat format = offer.format;
        ParsedFile parsed = offer.parsed();
        List<Check> checks = new ArrayList<>(parsed.checks());
        if (!errorFailed(checks)) {
            List<AcceptedFile> existing = ledger.load(sql, account.id()).stream()
                    .map(l -> new AcceptedFile(l.file().file().originalName(), l.ledgerFile().observations()))
                    .toList();
            checks.addAll(format.crossCheck(existing, parsed));
        }
        List<RawRow> rows = ledger.rawRows(parsed);
        List<RawRow> stored = raw.currentParse(sql, file.id())
                .map(p -> p.records().stream().map(Stored::value).toList()).orElse(null);
        if (!rows.equals(stored)) {
            raw.appendParse(sql, file.id(), changeId, rows);
        }
        AccountInfo accountInfo = new AccountInfo(account.id(), account.name());
        Dates dates = dates(parsed.observations());
        Rows counted = rows(parsed);
        if (errorFailed(checks)) {
            ImportReport report = new ImportReport(info(file), Outcome.FAILED, formatInfo(format), accountInfo, dates,
                    counted, null, checks);
            LOG.log(System.Logger.Level.WARNING,
                    FailedChecks.warning(file.id(), format.id(), account.id(), checks, offer.bytes));
            return finish(sql, file, changeId, FileStatus.FAILED, account, format, parsed, report);
        }
        LedgerChange expected = ledger.preview(sql, account.id(), file.id());
        Map<TxnKey, Integer> copies = new HashMap<>();
        for (Observation o : parsed.observations()) {
            String txnClass = o.status() == Status.POSTED ? TxnKey.POSTED : TxnKey.PENDING;
            copies.merge(TxnKey.of(account.id(), txnClass, o.identity()), 1, Integer::sum);
        }
        Ledger counts = new Ledger(expected.chargesAdded(), expected.known(copies), expected.pendingReplaced(),
                expected.chargesSuperseded());
        ImportReport report = new ImportReport(info(file), Outcome.ACCEPTED, formatInfo(format), accountInfo, dates,
                counted, counts, checks);
        finish(sql, file, changeId, FileStatus.ACCEPTED, account, format, parsed, report);
        LedgerChange done = reconcile(sql, account.id(), changeId);
        if (!done.equals(expected)) {
            throw new IllegalStateException("the ledger of " + account.id() + " changed differently from its preview "
                    + "for file " + file.id() + ": expected " + expected + ", done " + done);
        }
        return report;
    }

    private static String id(SourceFormat format) {
        return format == null ? "none" : format.id();
    }

    /** Step 6, then step 7. */
    private LedgerChange reconcile(Sql sql, String accountId, long changeId) {
        LedgerChange done = ledger.reconcile(sql, accountId, changeId);
        categorizer.recomputeAll(sql);
        return done;
    }

    private ImportReport finish(Sql sql, ImportFile file, long changeId, FileStatus status, Account account,
            SourceFormat format, ParsedFile parsed, ImportReport report) {
        files.appendState(sql, state(file, changeId, status, account, format, parsed, report));
        LOG.log(System.Logger.Level.INFO, "file {0}: {1}, format {2}, {3} records",
                plain(file.id(), word(status), id(format), parsed == null ? 0 : parsed.records().size()));
        return report;
    }

    /** The state row that says what a change made of a file; {@code parsed} is null when it was not parsed. */
    static FileState state(ImportFile file, long changeId, FileStatus status, Account account, SourceFormat format,
            ParsedFile parsed, ImportReport report) {
        List<Observation> obs = parsed == null ? List.of() : parsed.observations();
        List<Observation> posted = obs.stream().filter(o -> o.status() == Status.POSTED).toList();
        return new FileState(file.id(), changeId, status, account == null ? null : account.id(),
                format == null ? null : format.id(), format == null ? null : format.parserVersion(), min(obs),
                max(obs), min(posted), max(posted), report.toJson());
    }

    private CurrentFile settled(Sql sql, long fileId, FileStatus required) {
        CurrentFile current = files.current(sql, fileId)
                .orElseThrow(() -> new ImportRefused("file " + fileId + " has no status"));
        FileStatus status = current.state().value().status();
        if (status != required) {
            throw new ImportRefused("file " + fileId + " is " + word(status) + ", not "
                    + word(required));
        }
        return current;
    }

    /** An active account that reads {@code format}. */
    private Account usable(Sql sql, String accountId, SourceFormat format) {
        Account a = accounts.byId(sql, accountId)
                .orElseThrow(() -> new ImportRefused("There is no account " + accountId + "."));
        if (!a.active()) {
            throw new ImportRefused("Account " + accountId + " is not active.");
        }
        if (!a.formatId().equals(format.id())) {
            throw new ImportRefused("Account " + accountId + " reads " + a.formatId() + " files, but this file is "
                    + format.id() + ".");
        }
        return a;
    }

    /** The one active account that reads the format, or null when there are none or several. */
    private Account resolve(Sql sql, SourceFormat format) {
        List<Account> using = accounts.all(sql).stream()
                .filter(a -> a.active() && a.formatId().equals(format.id())).toList();
        return using.size() == 1 ? using.getFirst() : null;
    }

    /** The one format that claims the bytes, or null when none or several do. */
    static SourceFormat detect(FormatRegistry formats, byte[] bytes) {
        FileProbe probe = FileProbe.of(bytes);
        List<SourceFormat> claiming = formats.formats().stream().filter(f -> f.detect(probe)).toList();
        if (claiming.size() > 1) {
            LOG.log(System.Logger.Level.WARNING, "{0} formats claim one file, which is read as none: {1}",
                    plain(claiming.size(),
                            claiming.stream().map(SourceFormat::id).collect(Collectors.joining(", "))));
        }
        return claiming.size() == 1 ? claiming.getFirst() : null;
    }

    static boolean errorFailed(List<Check> checks) {
        return checks.stream().anyMatch(c -> !c.passed() && c.severity() == Severity.ERROR);
    }

    static FileInfo info(ImportFile f) {
        ArchivedFile a = f.file();
        return new FileInfo(f.id(), a.originalName(), a.sizeBytes(), a.sha256().substring(0, SHORT_SHA),
                a.receivedAt(), a.channel());
    }

    static FormatInfo formatInfo(SourceFormat format) {
        return new FormatInfo(format.id(), format.parserVersion());
    }

    static Dates dates(List<Observation> obs) {
        return obs.isEmpty() ? null : new Dates(min(obs), max(obs));
    }

    static Rows rows(ParsedFile parsed) {
        int posted = (int) parsed.observations().stream().filter(o -> o.status() == Status.POSTED).count();
        int pending = parsed.observations().size() - posted;
        int voided = (int) parsed.records().stream().filter(r -> r.kind() == RecordKind.VOID).count();
        int total = (int) parsed.records().stream().filter(r -> r.kind() != RecordKind.META).count();
        return new Rows(total, posted, pending, voided);
    }

    private static LocalDate min(List<Observation> obs) {
        return obs.stream().map(Observation::date).min(LocalDate::compareTo).orElse(null);
    }

    private static LocalDate max(List<Observation> obs) {
        return obs.stream().map(Observation::date).max(LocalDate::compareTo).orElse(null);
    }
}
