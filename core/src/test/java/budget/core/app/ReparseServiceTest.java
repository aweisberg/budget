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

import static budget.core.app.IngestServiceTest.posted;
import static budget.core.app.Pipeline.CITI;
import static budget.core.app.Pipeline.citi;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.LogCapture;
import budget.core.Samples;
import budget.core.Samples.Sample;
import budget.core.app.ImportReport.Outcome;
import budget.core.app.ReparseService.Newer;
import budget.core.app.ReparseService.Preview;
import budget.core.app.ReparseService.Report;
import budget.core.classify.Classification;
import budget.core.ingest.FormatRegistry;
import budget.core.ingest.SourceFormat;
import budget.core.ingest.formats.apple.AppleCardCsv;
import budget.core.ingest.formats.bofa.BofaCheckingCsv;
import budget.core.ingest.formats.citi.CitiCardCsv;
import budget.core.ingest.formats.robinhood.RobinhoodCardCsv;
import budget.core.model.ChangeKind;
import budget.core.model.DomainException;
import budget.core.model.FileStatus;
import budget.core.model.TxnOp;
import budget.core.store.ArchivedFile;
import budget.core.store.ChangeEntry;
import budget.core.store.CurrentFile;
import budget.core.store.Db;
import budget.core.store.FileState;
import budget.core.store.Stored;
import budget.core.store.TxnVersion;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ReparseServiceTest {
    /** The registry after a parser fix: Citi one version on, reading BOOKS as BOOKSHOP. */
    private static final FormatRegistry FIXED = FixedCiti.registry("BOOKS", "BOOKSHOP");

    /** Received 20 April: no row that the parser stand-in reads differently. */
    private static final byte[] C = citi(
            "Cleared,04/18/2024,FUEL,41.00,",
            "Cleared,04/11/2024,PHARMACY,12.00,");

    @TempDir
    Path home;

    @TempDir
    Path samples;

    Pipeline p;
    long a;
    long c;

    /** The ledger of 02 §9 after file A, and then C: made once for the class, and it is 8 December 2026. */
    private static final Pipeline.Built A_AND_C = new Pipeline.Built("reparse-service", p -> {
        p.startWithA();
        p.upload("2024-04-20T20:00:00Z", C, "c.csv");
        p.clock.set(Instant.parse("2026-12-08T09:00:00Z"));
    });

    @BeforeEach
    void open() {
        p = A_AND_C.copyTo(home);
        a = p.file(Pipeline.A);
        c = p.file(C);
    }

    @AfterEach
    void close() {
        p.close();
    }


    @Test
    void aReparseThatChangesNothingWritesOnlyItsRow() throws IOException {
        p.upload("2024-05-01T10:00:00Z", "no format claims this\n".getBytes(StandardCharsets.UTF_8), "notes.txt");
        assertEquals(Outcome.FAILED, p.upload("2024-05-02T10:00:00Z",
                citi("Cleared,13/45/2024,NOWHERE,1.00,"), "bad.csv").outcome());
        p.clock.set(Instant.parse("2026-12-08T09:00:00Z"));
        Map<String, List<String>> before = p.everyRow();

        Report report = p.reparse.reparse();

        Map<String, List<String>> after = p.everyRow();
        ChangeEntry row = p.db.read(sql -> p.changes.byId(sql, report.changeId())).orElseThrow();
        assertEquals(ChangeKind.REPARSE, row.kind());
        assertEquals(p.clock.instant(), row.at());
        assertEquals("{\"snapshot\":\"" + report.snapshot() + "\",\"formats\":{\"bofa-checking-csv\":1,"
                + "\"citi-card-csv\":1,\"robinhood-card-csv\":1,\"apple-card-csv\":1},\"files\":4,"
                + "\"files_changed\":0,\"versions\":{\"add\":0,\"change\":0,\"remove\":0},"
                + "\"ledger\":{\"before\":5,\"after\":5,\"disappeared\":0,\"orphans\":0}}", row.detailJson());
        assertEquals(before.get("change_log").size() + 1, after.get("change_log").size());
        after.put("change_log", after.get("change_log").subList(0, before.get("change_log").size()));
        assertEquals(before, after);

        assertEquals(new Preview(4, 0, 0, 0, 0, List.of()), report.done());
        assertEquals(new LedgerComparison(5, 5, List.of(), List.of()), report.ledger());
        assertEquals("backups/budget-20261208-0900-reparse.sqlite3", report.snapshot());
        assertTrue(Files.isRegularFile(home.resolve(report.snapshot())));
    }

    @Test
    void aChangedParserAppendsWhatDiffersAndKeepsEverythingElse() {
        String books = posted(CITI, "03/12", "BOOKS", "30.00").value();
        String bookshop = posted(CITI, "03/12", "BOOKSHOP", "30.00").value();
        p.decisions.setCategory(books, p.category("Groceries"));
        p.decisions.setNote(posted(CITI, "03/16", "GROCER", "52.10").value(), "weekly shop");
        Map<String, List<String>> before = p.everyRow();
        List<Stored<TxnVersion>> versionsBefore = p.all();

        assertEquals(Optional.empty(), p.reparse.last());
        Report report = p.reparse(FIXED).reparse();

        long change = report.changeId();
        assertEquals(new Preview(2, 1, 1, 0, 1, List.of()), report.done());
        assertEquals(new LedgerComparison(5, 5, List.of(books), List.of(books)), report.ledger());
        // The row keeps what the report says, in numbers.
        assertEquals(Optional.of(new ReparseService.Done(change, p.clock.instant(), 2, 1, 1, 0, 1,
                new LedgerComparison.Counts(5, 5, 1, 1))), p.reparse(FIXED).last());

        // Exactly file A has a new parse beside the old one, and a new state; file C has neither.
        Map<String, List<String>> after = p.everyRow();
        for (String log : List.of("change_log", "import_file", "import_file_state", "raw_record", "txn",
                "txn_override")) {
            assertEquals(before.get(log), after.get(log).subList(0, before.get(log).size()), log);
        }
        assertEquals(List.of(4, 4), p.db.read(sql -> p.stores.raw().parses(sql, a)).stream()
                .map(parse -> parse.records().size()).toList());
        assertEquals(1, p.db.read(sql -> p.stores.raw().parses(sql, c)).size());
        assertEquals(List.of("accepted 1 import", "accepted 2 reparse"), states(a));
        assertEquals(List.of("accepted 1 import"), states(c));
        FileState now = p.db.read(sql -> p.files.current(sql, a)).orElseThrow().state().value();
        assertEquals(change, now.changeId());
        ImportReport stored = ImportReport.fromJson(now.reportJson());
        assertEquals(Outcome.ACCEPTED, stored.outcome());
        assertEquals(2, stored.format().parserVersion());
        assertEquals(new ImportReport.Rows(4, 4, 0, 0), stored.rows());
        assertNull(stored.ledger());

        // The transaction that read differently left as a removal and came in under its new key.
        assertEquals(versionsBefore, p.all().subList(0, versionsBefore.size()));
        assertEquals(List.of("ADD BOOKSHOP", "REMOVE BOOKS"), p.versions(change));
        Stored<TxnVersion> removal = p.all().stream()
                .filter(v -> v.value().changeId() == change && v.value().op() == TxnOp.REMOVE).findFirst()
                .orElseThrow();
        assertEquals(books, removal.value().key());
        assertEquals(List.of("BOOKSHOP", "CAFE", "FUEL", "GROCER", "PHARMACY"),
                p.current(CITI).stream().map(s -> s.value().description()).sorted().toList());

        // The decision on the key that vanished is kept, and its classification is gone with the transaction.
        assertEquals(p.category("Groceries"), p.decisions.current(books).categoryId());
        Map<String, Classification> classes = p.classes();
        assertEquals(false, classes.containsKey(books));
        assertEquals("Bookshop", classes.get(bookshop).merchant());
        assertEquals(5, classes.size());

        // Reading the files again with the same parsers finds nothing more.
        Report again = p.reparse(FIXED).reparse();
        assertEquals(new Preview(2, 0, 0, 0, 0, List.of()), again.done());
        assertEquals(new LedgerComparison(5, 5, List.of(), List.of()), again.ledger());
    }

    @Test
    void thePreviewSaysWhatTheRunThenDoesAndWritesNothing() throws IOException {
        Map<String, List<String>> before = p.everyRow();

        Preview unchanged = p.reparse.preview();
        Preview changed = p.reparse(FIXED).preview();

        assertEquals(new Preview(2, 0, 0, 0, 0, List.of()), unchanged);
        assertTrue(unchanged.changesNothing());
        assertEquals(new Preview(2, 1, 1, 0, 1, List.of(new Newer(CitiCardCsv.ID, 2, 2))), changed);
        assertEquals(2, changed.transactionsChanged());
        assertEquals(before, p.everyRow());
        assertEquals(false, Files.exists(home.resolve("backups")));

        Report report = p.reparse(FIXED).reparse();
        assertEquals(new Preview(changed.files(), changed.filesChanged(), changed.added(), changed.changed(),
                changed.removed(), List.of()), report.done());
    }

    @Test
    void aFormatNewerThanAFileWasReadWithIsNamedUntilAReparseHasReadTheFile() {
        assertEquals(List.of(), p.reparse.newer());
        assertEquals(List.of(new Newer(CitiCardCsv.ID, 2, 2)), p.reparse(FIXED).newer());

        // File C reads the same and gets no new state, yet the reparse read it with the newer parser.
        p.reparse(FIXED).reparse();
        assertEquals(List.of("accepted 1 import"), states(c));
        assertEquals(List.of(), p.reparse(FIXED).newer());

        // A file imported by the older parser after that reparse is behind again.
        p.upload("2026-12-08T10:00:00Z", citi("Cleared,05/02/2024,BAKERY,6.00,"), "d.csv");
        assertEquals(List.of(new Newer(CitiCardCsv.ID, 2, 1)), p.reparse(FIXED).newer());
    }

    @Test
    void anArchivedFileThatIsNotTheFileImportedStopsTheReparseAndNamesIt() throws IOException {
        ArchivedFile imported = p.db.read(sql -> p.files.byId(sql, c)).orElseThrow().file();
        Path archived = home.resolve(imported.path());
        Files.setPosixFilePermissions(archived, PosixFilePermissions.fromString("rw-------"));
        Files.write(archived, citi("Cleared,04/18/2024,FUEL,41.00,", "Cleared,04/11/2024,PHARMACY,21.00,"));
        Map<String, List<String>> before = p.everyRow();

        try (LogCapture logs = LogCapture.of(ReparseService.class)) {
            DomainException changed = assertThrows(DomainException.class, () -> p.reparse(FIXED).reparse());
            assertEquals("File " + c + " in the archive is no longer the file that was imported: its SHA-256 "
                    + "differs. Nothing was reparsed.", changed.getMessage());
            assertThrows(DomainException.class, () -> p.reparse.preview());
            assertEquals(before, p.everyRow());
            String notIt = "file " + c + " at " + imported.path() + " is not the file that was imported, which had "
                    + imported.sizeBytes() + " bytes and sha256 " + imported.sha256();
            assertEquals(List.of(notIt, notIt), logs.warnings());

            Files.delete(archived);
            DomainException gone = assertThrows(DomainException.class, () -> p.reparse.reparse());
            assertEquals("File " + c + " could not be read from the archive. Nothing was reparsed.",
                    gone.getMessage());
            assertEquals(before, p.everyRow());
            assertEquals("file " + c + " could not be read from " + imported.path(), logs.warnings().getLast());
            assertEquals(List.of(archived.toString()), logs.thrown().stream().map(Throwable::getMessage).toList());
            assertInstanceOf(NoSuchFileException.class, logs.thrown().getFirst());
        }
    }

    @Test
    void anAcceptedFileThatReadsAsNoRecordsWhereItHadSomeIsRefusedAndNamed() {
        FormatRegistry emptying = FixedCiti.emptying("BOOKS");
        Map<String, List<String>> before = p.everyRow();
        String refusal = "File " + a + " had records and now reads as none at all, and a reparse cannot store an "
                + "empty parse yet. Nothing was reparsed.";

        try (LogCapture logs = LogCapture.of(ReparseService.class)) {
            assertEquals(refusal,
                    assertThrows(DomainException.class, () -> p.reparse(emptying).preview()).getMessage());
            assertEquals(refusal,
                    assertThrows(DomainException.class, () -> p.reparse(emptying).reparse()).getMessage());
            String none = "file " + a + " had 4 records and reads as none, format " + CitiCardCsv.ID
                    + ", parser version 2";
            assertEquals(List.of(none, none), logs.warnings());
        }
        assertEquals(before, p.everyRow());
    }

    @Test
    void aFileThatFailsWithNoRecordsGetsANewStateOnceAndKeepsItsParseAndIsLoggedOnce() {
        FormatRegistry failing = FixedCiti.failing("BOOKS", 3);
        try (LogCapture logs = LogCapture.of(ReparseService.class)) {
            assertEquals(1, p.reparse(failing).preview().filesChanged());
            assertEquals(List.of(), logs.warnings(), "a preview fails no file");

            Report report = p.reparse(failing).reparse();

            assertEquals(new Preview(2, 1, 0, 0, 3, List.of()), report.done());
            assertEquals(List.of("accepted 1 import", "failed 2 reparse"), states(a));
            assertEquals(List.of(4), p.db.read(sql -> p.stores.raw().parses(sql, a)).stream()
                    .map(parse -> parse.records().size()).toList());
            assertEquals(List.of("FUEL", "PHARMACY"),
                    p.current(CITI).stream().map(s -> s.value().description()).sorted().toList());
            List<String> failed = List.of("file " + a + " failed its checks, format " + CitiCardCsv.ID + ", account "
                    + CITI + ":\n    stand-in (error, line 3): This file is no longer read."
                    + "\n          1  " + Pipeline.CITI_HEADER
                    + "\n          2  Cleared,03/16/2024,GROCER,52.10,"
                    + "\n        > 3  Cleared,03/12/2024,BOOKS,30.00,"
                    + "\n          4  Cleared,03/09/2024,CAFE,14.25,"
                    + "\n          5  Cleared,03/09/2024,CAFE,14.25,");
            assertEquals(failed, logs.warnings());

            // It is read again by every later reparse, gives no records again, and gets nothing more.
            Map<String, List<String>> once = p.everyRow();
            assertEquals(new Preview(2, 0, 0, 0, 0, List.of()), p.reparse(failing).reparse().done());
            assertEquals(List.of("accepted 1 import", "failed 2 reparse"), states(a));
            assertEquals(once.get("raw_record"), p.everyRow().get("raw_record"));
            assertEquals(once.get("txn"), p.everyRow().get("txn"));
            assertEquals(failed, logs.warnings(), "a failure that is the one stored is not logged again");
        }
    }

    @Test
    void aWithdrawnFileIsNotRead() throws IOException {
        p.ingest.withdraw(a);
        Path archived = home.resolve(p.db.read(sql -> p.files.byId(sql, a)).orElseThrow().file().path());
        Files.delete(archived);
        Files.delete(archived.resolveSibling(archived.getFileName() + ".meta.json"));

        Report report = p.reparse(FIXED).reparse();

        assertEquals(new Preview(1, 0, 0, 0, 0, List.of()), report.done());
        assertEquals(List.of("accepted 1 import", "withdrawn 1 withdraw"), states(a));
        assertEquals(1, p.db.read(sql -> p.stores.raw().parses(sql, a)).size());
    }

    @Test
    void aFileThatNoFormatClaimedIsAcceptedOnceOneDoes() {
        IngestService older = new IngestService(p.db, p.stores, p.archive,
                new FormatRegistry(List.of(new BofaCheckingCsv())), p.ledger, p.categorizer);
        p.clock.set(Instant.parse("2024-05-03T10:00:00Z"));
        ImportReport unread = Sent.one(older, "later.csv", citi("Cleared,05/02/2024,BAKERY,6.00,"));
        assertEquals(Outcome.UNRECOGNIZED, unread.outcome());
        p.clock.set(Instant.parse("2026-12-08T09:00:00Z"));

        Report report = p.reparse.reparse();

        assertEquals(new Preview(3, 1, 1, 0, 0, List.of()), report.done());
        assertEquals(new LedgerComparison(5, 6, List.of(), List.of()), report.ledger());
        assertEquals(List.of("unrecognized null import", "accepted 1 reparse"), states(unread.file().id()));
        CurrentFile now = p.db.read(sql -> p.files.current(sql, unread.file().id())).orElseThrow();
        assertEquals(CITI, now.state().value().accountId());
        assertEquals(List.of("ADD BAKERY"), p.versions(report.changeId()));
        assertEquals("Bakery", p.classes().get(posted(CITI, "05/02", "BAKERY", "6.00").value()).merchant());
    }

    /**
     * Every committed sample, with a file withdrawn and restored and one assigned late, so that files were
     * settled against files received after them: read again with the same parsers, each gives the checks it
     * gave, cross-file ones included.
     */
    @Test
    void theSamplesReadAgainWithTheSameParsersChangeNothing() {
        try (Pipeline s = new Pipeline(samples)) {
            s.accounts("bofa-checking:" + BofaCheckingCsv.ID, "citi-card:" + CitiCardCsv.ID,
                    "citi-two:" + CitiCardCsv.ID, "robinhood-card:" + RobinhoodCardCsv.ID,
                    "robinhood-two:" + RobinhoodCardCsv.ID, "apple-card:" + AppleCardCsv.ID);
            s.categories.seedDefaults();
            int hour = 10;
            List<Long> robinhood = new ArrayList<>();
            Long waiting = null;
            for (String format : s.formats.formats().stream().map(SourceFormat::id).toList()) {
                boolean two = format.equals(CitiCardCsv.ID) || format.equals(RobinhoodCardCsv.ID);
                for (String cut : Samples.of(format).stream().map(Sample::name).toList()) {
                    String account = format.substring(0, format.indexOf('-'))
                            + (cut.startsWith("1") ? "-card" : "-two");
                    boolean wait = format.equals(RobinhoodCardCsv.ID) && cut.equals("2-early.csv");
                    String at = "2026-12-01T" + hour++ + ":00:00Z";
                    byte[] bytes = Samples.bytes(format + "/" + cut);
                    ImportReport r = two && !wait ? s.upload(at, bytes, format + "-" + cut, account)
                            : s.upload(at, bytes, format + "-" + cut);
                    assertEquals(wait ? Outcome.NEEDS_ACCOUNT : Outcome.ACCEPTED, r.outcome());
                    if (format.equals(RobinhoodCardCsv.ID) && cut.startsWith("1")) {
                        robinhood.add(r.file().id());
                    }
                    if (wait) {
                        waiting = r.file().id();
                    }
                }
            }
            s.clock.set(Instant.parse("2026-12-02T09:00:00Z"));
            s.ingest.assign(waiting, "robinhood-two");
            s.ingest.withdraw(robinhood.getFirst());
            s.upload("2026-12-02T10:00:00Z", Samples.bytes(RobinhoodCardCsv.ID + "/1-early.csv"), "again.csv");
            Map<String, List<String>> before = s.everyRow();

            Report report = s.reparse.reparse();

            assertEquals(new Preview(12, 0, 0, 0, 0, List.of()), report.done());
            Map<String, List<String>> after = new LinkedHashMap<>(s.everyRow());
            after.put("change_log", after.get("change_log").subList(0, before.get("change_log").size()));
            assertEquals(before.keySet(), after.keySet());
            before.forEach((table, rows) -> assertEquals(rows.size(), after.get(table).size(), table));
            assertTrue(before.equals(after), "a table changed");
        }
    }

    /** The file's states, oldest first, as {@code status parser-version kind-of-change}. */
    private List<String> states(long file) {
        return p.db.read(sql -> p.files.states(sql, file).stream().map(Stored::value)
                .map(s -> s.status().name().toLowerCase(Locale.ROOT) + " " + s.parserVersion() + " " + p.changes
                        .byId(sql, s.changeId()).orElseThrow().kind().name().toLowerCase(Locale.ROOT)).toList());
    }

    @Test
    void theSnapshotIsTakenBeforeAnythingIsWritten() {
        p.reparse(FIXED).reparse();
        try (Db copy = Db.readOnly(home.resolve("backups").resolve(p.backups().getFirst()))) {
            assertEquals(0L, copy.read(sql -> sql.one("SELECT COUNT(*) AS n FROM change_log WHERE kind = "
                    + "'reparse'", r -> r.lng("n"))).orElseThrow());
            assertEquals(FileStatus.ACCEPTED, copy.read(sql -> p.files.current(sql, a)).orElseThrow().state()
                    .value().status());
        }
    }
}
