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

import static budget.core.app.Pipeline.A;
import static budget.core.app.Pipeline.A_AT;
import static budget.core.app.Pipeline.B;
import static budget.core.app.Pipeline.B_AT;
import static budget.core.app.Pipeline.CITI;
import static budget.core.app.Pipeline.citi;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.LogCapture;
import budget.core.app.ImportReport.Ledger;
import budget.core.app.ImportReport.Outcome;
import budget.core.ingest.Check;
import budget.core.ingest.Identity;
import budget.core.ingest.Severity;
import budget.core.ingest.formats.FormatFixtures;
import budget.core.ingest.formats.citi.CitiCardCsv;
import budget.core.ingest.formats.robinhood.RobinhoodCardCsv;
import budget.core.ledger.Reconciler;
import budget.core.model.ChangeKind;
import budget.core.model.FileStatus;
import budget.core.model.TxnKey;
import budget.core.model.TxnOp;
import budget.core.store.ChangeEntry;
import budget.core.store.CurrentFile;
import budget.core.store.ImportFile;
import budget.core.store.Sql;
import budget.core.store.Stored;
import budget.core.store.TxnVersion;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.text.MessageFormat;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class IngestServiceTest {
    @TempDir
    Path home;

    Pipeline p;

    @BeforeEach
    void open() {
        p = Pipeline.withCiti(home);
    }

    @AfterEach
    void close() {
        p.close();
    }

    static TxnKey posted(String account, String date, String description, String debit) {
        LocalDate d = LocalDate.of(2024, Integer.parseInt(date.substring(0, 2)), Integer.parseInt(date.substring(3)));
        return TxnKey.of(account, TxnKey.POSTED, Identity.v1(d, description, debit, ""));
    }

    @Test
    void workedExampleThroughThePipeline() {
        ImportReport a = p.upload(A_AT, A, "a.csv");
        assertEquals(Outcome.ACCEPTED, a.outcome());
        assertEquals(new Ledger(4, 0, 0, 0), a.ledger());
        List<Stored<TxnVersion>> afterA = p.current(CITI);
        assertEquals(3, afterA.size());

        ImportReport b = p.upload(B_AT, B, "b.csv");
        long changeB = p.lastChange();
        assertEquals(Outcome.ACCEPTED, b.outcome());
        assertEquals(new Ledger(3, 3, 0, 1), b.ledger());
        assertEquals(new ImportReport.Rows(6, 6, 0, 0), b.rows());
        assertEquals(new ImportReport.Dates(LocalDate.of(2024, 3, 9), LocalDate.of(2024, 3, 28)), b.dates());
        assertEquals(List.of("CAFE", "BOOKSHOP", "GROCER", "FUEL"),
                p.current(CITI).stream().map(s -> s.value().description()).toList());

        assertEquals(List.of("ADD BOOKSHOP", "ADD FUEL", "CHANGE GROCER", "REMOVE BOOKS"), p.versions(changeB));
        TxnKey books = posted(CITI, "03/12", "BOOKS", "30.00");
        List<Stored<TxnVersion>> history = p.db.read(sql -> p.txns.history(sql, books.value()));
        assertEquals(List.of(TxnOp.ADD, TxnOp.REMOVE), history.stream().map(s -> s.value().op()).toList());
        assertEquals(changeB, history.getLast().value().changeId());

        long fileB = b.file().id();
        LedgerChange withdrawn = p.ingest.withdraw(fileB);
        long changeW = p.lastChange();
        assertEquals(List.of(1, 1, 2), List.of(withdrawn.adds(), withdrawn.changes(), withdrawn.removes()));
        assertEquals(List.of("ADD BOOKS", "CHANGE GROCER", "REMOVE BOOKSHOP", "REMOVE FUEL"), p.versions(changeW));
        Stored<TxnVersion> back = p.db.read(sql -> p.txns.latest(sql, books.value())).orElseThrow();
        assertEquals(TxnOp.ADD, back.value().op());
        assertEquals(changeW, back.value().changeId());
        assertEquals(history.getLast().id(), back.value().prevId());
        for (TxnKey gone : List.of(posted(CITI, "03/12", "BOOKSHOP", "30.00"),
                posted(CITI, "03/28", "FUEL", "41.00"))) {
            TxnVersion v = p.db.read(sql -> p.txns.latest(sql, gone.value())).orElseThrow().value();
            assertEquals(TxnOp.REMOVE, v.op());
            assertEquals(changeW, v.changeId());
        }
        assertEquals(values(afterA), values(p.current(CITI)));
        CurrentFile state = p.db.read(sql -> p.files.current(sql, fileB)).orElseThrow();
        assertEquals(FileStatus.WITHDRAWN, state.state().value().status());
        assertEquals(b, ImportReport.fromJson(state.state().value().reportJson()));
    }

    @Test
    void rowsAlreadyKnownInANewerOverlappingFileWriteNoVersion() {
        p.upload(A_AT, A, "a.csv");
        p.upload(B_AT, citi(
                "Cleared,03/20/2024,TEA,3.00,",
                "Cleared,03/16/2024,GROCER,52.10,",
                "Cleared,03/12/2024,BOOKS,30.00,",
                "Cleared,03/09/2024,CAFE,14.25,",
                "Cleared,03/09/2024,CAFE,14.25,"), "a-and-more.csv");
        assertEquals(List.of("ADD TEA"), p.versions(p.lastChange()));
    }

    @Test
    void aTransactionDatedBeforeTheOthersWritesOneVersion() {
        p.upload(A_AT, A, "a.csv");
        p.upload(B_AT, citi("Cleared,03/01/2024,EARLY,9.00,"), "early.csv");
        assertEquals(List.of("ADD EARLY"), p.versions(p.lastChange()));
        assertEquals(List.of("EARLY", "CAFE", "BOOKS", "GROCER"),
                p.current(CITI).stream().map(s -> s.value().description()).toList());
    }

    /** ZETA's file ranks lower, so the reconciler puts it first; ALPHA was stored first, so the ledger does. */
    @Test
    void currentOrderIsDateThenFirstVersion() {
        ImportReport alpha = p.upload(B_AT, citi("Cleared,03/05/2024,ALPHA,2.00,"), "alpha.csv");
        p.upload(A_AT, citi("Cleared,03/05/2024,ZETA,1.00,", "Cleared,03/04/2024,EARLIER,1.00,"), "zeta.csv");
        List<String> order = List.of("EARLIER", "ALPHA", "ZETA");
        assertEquals(order, p.current(CITI).stream().map(s -> s.value().description()).toList());
        p.ingest.withdraw(alpha.file().id());
        p.upload(B_AT, citi("Cleared,03/05/2024,ALPHA,2.00,"), "alpha.csv");
        assertEquals(order, p.current(CITI).stream().map(s -> s.value().description()).toList());
    }

    @Test
    void offeringAWithdrawnFileRestoresIt() {
        p.upload(A_AT, A, "a.csv");
        ImportReport b = p.upload(B_AT, B, "b.csv");
        List<Stored<TxnVersion>> beforeWithdrawal = p.current(CITI);
        p.ingest.withdraw(b.file().id());
        long withdrawal = p.lastChange();
        long rawRecords = p.count("raw_record");

        ImportReport restored = p.upload("2026-12-07T12:00:00Z", B, "b-again.csv");
        long change = p.lastChange();
        assertEquals(Outcome.ACCEPTED, restored.outcome());
        assertEquals(b.file(), restored.file());
        assertEquals(b.ledger(), restored.ledger());
        assertEquals(FileStatus.ACCEPTED, state(b.file().id()));
        assertEquals(rawRecords, p.count("raw_record"));
        ChangeEntry entry = p.db.read(sql -> p.changes.byId(sql, change)).orElseThrow();
        assertEquals(ChangeKind.IMPORT, entry.kind());
        assertTrue(entry.detailJson().contains("\"restored\":true"));

        assertEquals(values(beforeWithdrawal), values(p.current(CITI)));
        assertEquals(List.of("ADD BOOKSHOP", "ADD FUEL", "CHANGE GROCER", "REMOVE BOOKS"), p.versions(change));
        for (Stored<TxnVersion> v : p.all()) {
            if (v.value().changeId() == change && v.value().op() == TxnOp.ADD) {
                TxnVersion removal = p.all().stream().filter(x -> x.id() == v.value().prevId()).findFirst()
                        .orElseThrow().value();
                assertEquals(TxnOp.REMOVE, removal.op());
                assertEquals(withdrawal, removal.changeId());
            }
        }
    }

    @Test
    void everyCurrentTransactionLeadsToItsArchivedBytes() throws IOException {
        p.upload(A_AT, A, "a.csv");
        p.upload(B_AT, B, "b.csv");
        Map<Long, byte[]> sent = Map.of(1L, A, 2L, B);
        for (Stored<TxnVersion> t : p.current(CITI)) {
            TxnVersion first = p.db.read(sql -> p.txns.history(sql, t.value().key())).getFirst().value();
            ChangeEntry change = p.db.read(sql -> p.changes.byId(sql, first.changeId())).orElseThrow();
            assertEquals(ChangeKind.IMPORT, change.kind());
            ImportFile file = p.db.read(sql -> p.files.byId(sql, change.fileId())).orElseThrow();
            assertArrayEquals(sent.get(file.id()), p.archive.read(file.file().path()));
        }
    }

    @Test
    void theSameBytesTwiceAreADuplicate() {
        ImportReport first = p.upload(A_AT, A, "a.csv");
        long versions = p.count("txn");
        ImportReport second = p.upload(B_AT, A, "again.csv");
        assertEquals(first.asDuplicate(), second);
        assertEquals(1, p.archived());
        List<ChangeEntry> imports = p.db.read(p.changes::all).stream()
                .filter(c -> c.kind() == ChangeKind.IMPORT).toList();
        assertEquals(2, imports.size());
        assertEquals(first.file().id(), imports.getLast().fileId());
        assertTrue(imports.getLast().detailJson().contains("\"duplicate\":true"));
        assertTrue(imports.getLast().detailJson().contains("again.csv"));
        assertEquals(1, p.count("import_file"));
        assertEquals(1, p.count("import_file_state"));
        assertEquals(versions, p.count("txn"));
    }

    @Test
    void aFailedErrorCheckLeavesTheLedgerAloneAndIsLoggedInItsOwnWords() {
        try (LogCapture logs = LogCapture.of(IngestService.class)) {
            ImportReport r = p.upload(A_AT, citi("Cleared,03/02/2024,CAFE,4.00,", "Cleared,13/45/2024,TEA,1.00,"),
                    "bad.csv");
            assertEquals(Outcome.FAILED, r.outcome());
            assertNull(r.ledger());
            Check first = r.checks().getFirst();
            assertEquals(CitiCardCsv.DATE, first.id());
            assertFalse(first.passed());
            assertEquals(Severity.ERROR, first.severity());
            assertEquals(1, p.archived());
            assertEquals(FileStatus.FAILED, state(r.file().id()));
            assertTrue(p.count("raw_record") >= 1);
            assertEquals(0, p.count("txn"));
            assertEquals(r, ImportReport.fromJson(stored(r.file().id())));
            assertEquals(List.of("file " + r.file().id() + " failed its checks, format " + CitiCardCsv.ID + ", account "
                    + CITI + ":\n    " + CitiCardCsv.DATE + " (error, line " + first.lineNo() + "): "
                    + first.message() + "\n          1  " + Pipeline.CITI_HEADER
                    + "\n          2  Cleared,03/02/2024,CAFE,4.00,"
                    + "\n        > 3  Cleared,13/45/2024,TEA,1.00,"), logs.warnings());
        }
    }

    @Test
    void aFailedWarningStillImports() {
        ImportReport r = p.upload(A_AT, citi("Pending,03/03/2024,TEA,5.00,", "Cleared,03/02/2024,CAFE,4.00,"),
                "pending.csv");
        assertEquals(Outcome.ACCEPTED, r.outcome());
        Check first = r.checks().getFirst();
        assertEquals(CitiCardCsv.STATUS, first.id());
        assertFalse(first.passed());
        assertTrue(r.checks().stream().skip(1).allMatch(Check::passed));
        assertEquals(new ImportReport.Rows(2, 1, 1, 0), r.rows());
        assertEquals(2, p.current(CITI).size());
    }

    @Test
    void anUnrecognisedFileIsArchivedOnly() {
        ImportReport r = p.upload(A_AT, "not an export\n".getBytes(StandardCharsets.UTF_8), "notes.txt");
        assertEquals(Outcome.UNRECOGNIZED, r.outcome());
        assertNull(r.format());
        assertEquals(1, p.archived());
        assertEquals(FileStatus.UNRECOGNIZED, state(r.file().id()));
        assertEquals(0, p.count("raw_record"));
        assertEquals(0, p.count("txn"));
    }

    @Test
    void twoAccountsOnOneFormatNeedAnAssignmentAndEachRefusalIsLoggedInItsOwnWords() {
        try (LogCapture logs = LogCapture.of(IngestService.class)) {
            p.accounts("c1:" + CitiCardCsv.ID, "c2:" + CitiCardCsv.ID, "rh:" + RobinhoodCardCsv.ID);
            ImportReport r = p.upload(A_AT, A, "a.csv");
            long file = r.file().id();
            assertEquals(Outcome.NEEDS_ACCOUNT, r.outcome());
            assertEquals(CitiCardCsv.ID, r.format().id());
            assertEquals(FileStatus.NEEDS_ACCOUNT, state(file));
            assertEquals(0, p.count("raw_record"));

            assertRefusedWritingNothing(() -> p.ingest.assign(file, "rh"));
            assertRefusedWritingNothing(() -> p.ingest.assign(file, "nobody"));
            ImportReport assigned = p.ingest.assign(file, "c2");
            assertEquals(Outcome.ACCEPTED, assigned.outcome());
            assertEquals("c2", assigned.account().id());
            assertEquals(new Ledger(4, 0, 0, 0), assigned.ledger());
            assertEquals(3, p.current("c2").size());
            assertEquals(0, p.current("c1").size());
            ChangeEntry change = p.db.read(sql -> p.changes.byId(sql, p.lastChange())).orElseThrow();
            assertEquals(ChangeKind.ASSIGN, change.kind());
            assertEquals(file, change.fileId());
            assertEquals(change.id(), p.current("c2").getFirst().value().changeId());

            assertRefusedWritingNothing(() -> p.ingest.assign(file, "c1"));

            assertEquals(List.of("file " + file + " not given account rh: Account rh reads " + RobinhoodCardCsv.ID
                    + " files, but this file is " + CitiCardCsv.ID + ".",
                    "file " + file + " not given account nobody: There is no account nobody.",
                    "file " + file + " not given account c1: file " + file + " is accepted, not needs_account"),
                    logs.warnings());
        }
    }

    @Test
    void onlyAnAcceptedFileCanBeWithdrawn() {
        ImportReport bad = p.upload(A_AT, citi("Cleared,13/45/2024,TEA,1.00,"), "bad.csv");
        assertRefusedWritingNothing(() -> p.ingest.withdraw(bad.file().id()));
        ImportReport a = p.upload(A_AT, A, "a.csv");
        p.ingest.withdraw(a.file().id());
        assertEquals(0, p.current(CITI).size());
        assertRefusedWritingNothing(() -> p.ingest.withdraw(a.file().id()));
        assertRefusedWritingNothing(() -> p.ingest.assign(a.file().id(), CITI));
    }

    @Test
    void aRobinhoodExportShiftedThreeHoursFails() {
        p.accounts("rh:" + RobinhoodCardCsv.ID);
        byte[] history = robinhoodFixture("history");
        assertEquals(Outcome.ACCEPTED, p.upload(A_AT, history, "history.csv").outcome());
        List<Stored<TxnVersion>> before = p.all();
        ImportReport r = p.upload(B_AT, shift(history, -180), "shifted.csv");
        assertEquals(Outcome.FAILED, r.outcome());
        Check first = r.checks().getFirst();
        assertEquals(RobinhoodCardCsv.TIME_SHIFT, first.id());
        assertFalse(first.passed());
        assertTrue(first.message().contains("history.csv"));
        assertEquals(before, p.all());
    }

    @Test
    void aPendingRowReplacedByItsPostedRow() {
        ImportReport first = p.upload(A_AT, citi(
                "Pending,03/20/2024,TEA,5.00,",
                "Cleared,03/18/2024,CAFE,4.00,",
                "Cleared,03/17/2024,CAFE,4.00,"), "p1.csv");
        assertEquals(new Ledger(3, 0, 0, 0), first.ledger());
        ImportReport second = p.upload(B_AT, citi(
                "Cleared,03/22/2024,FUEL,40.00,",
                "Cleared,03/20/2024,TEA,5.00,",
                "Cleared,03/18/2024,CAFE,4.00,"), "p2.csv");
        assertEquals(new Ledger(2, 1, 1, 0), second.ledger());
        assertEquals(List.of("CAFE", "CAFE", "TEA", "FUEL"),
                p.current(CITI).stream().map(s -> s.value().description()).toList());
        assertEquals(second, ImportReport.fromJson(second.toJson()));
        assertEquals(second, ImportReport.fromJson(stored(second.file().id())));
    }

    @Test
    void aNumberInALogLineIsWrittenWithoutGroupingWhereTheLocaleGroups() {
        String[] rows = IntStream.rangeClosed(1, 1200).mapToObj(n -> "Cleared,03/09/2024,SHOP " + n + ",1.00,")
                .toArray(String[]::new);
        Locale before = Locale.getDefault();
        try (LogCapture logs = LogCapture.of(IngestService.class, LedgerService.class, Categorizer.class)) {
            Locale.setDefault(Locale.US);
            assertEquals("1,200", MessageFormat.format("{0}", 1200), "the locale groups");
            p.upload(A_AT, citi(rows), "many.csv");
            assertEquals(List.of("file 1: accepted, format citi-card-csv, 1200 records",
                    "change 2: 1200 add, 0 change, 0 remove, 1200 sources",
                    "classified 1200 transactions, 0 of them card payments and 0 money in: 1200 rows written, "
                            + "0 removed"), logs.routine());
        } finally {
            Locale.setDefault(before);
        }
    }

    @Test
    void aFailingReconcileLeavesOnlyTheFileAndItsImportChange() {
        LedgerService failing = new LedgerService(p.stores, new Reconciler()) {
            @Override
            public LedgerChange reconcile(Sql sql, String accountId, long changeId) {
                super.reconcile(sql, accountId, changeId);
                throw new IllegalStateException("injected");
            }
        };
        long accountChanges = p.count("change_log");
        p.clock.set(Instant.parse(A_AT));
        assertThrows(IllegalStateException.class,
                () -> Sent.one(p.ingest(failing), "a.csv", A));
        List<ChangeEntry> log = p.db.read(p.changes::all);
        assertEquals(accountChanges + 1, log.size());
        assertEquals(ChangeKind.IMPORT, log.getLast().kind());
        assertEquals(1L, log.getLast().fileId());
        assertEquals(1, p.count("import_file"));
        for (String table : List.of("import_file_state", "raw_record", "txn", "txn_source")) {
            assertEquals(0, p.count(table), table);
        }
        assertEquals(1, p.archived());

        ImportReport resumed = Sent.one(p.ingest, "a.csv", A);
        assertEquals(Outcome.ACCEPTED, resumed.outcome());
        assertEquals(1L, resumed.file().id());
        assertTrue(p.db.read(p.changes::all).getLast().detailJson().contains("\"resumed\":true"));
        assertEquals(3, p.current(CITI).size());
    }

    private void assertRefusedWritingNothing(Runnable action) {
        Map<String, List<String>> before = p.everyRow();
        assertThrows(ImportRefused.class, action::run);
        assertEquals(before, p.everyRow());
    }

    private FileStatus state(long file) {
        return p.db.read(sql -> p.files.current(sql, file)).orElseThrow().state().value().status();
    }

    private String stored(long file) {
        String json = p.db.read(sql -> p.files.current(sql, file)).orElseThrow().state().value().reportJson();
        assertNotNull(json);
        return json;
    }

    /** The ledger without the log's bookkeeping: what a version says, not which change wrote it. */
    static List<TxnVersion> values(List<Stored<TxnVersion>> rows) {
        return rows.stream().map(Stored::value).map(v -> new TxnVersion(v.key(), 0, TxnOp.ADD, null, v.accountId(),
                v.status(), v.date(), v.amountCents(), v.count(), v.description(), v.merchantHint(), v.attrsJson()))
                .toList();
    }

    private static byte[] robinhoodFixture(String name) {
        return FormatFixtures.bytes(RobinhoodCardCsv.ID, name);
    }

    private static final Pattern DATE_TIME = Pattern.compile("(\\d{4}-\\d\\d-\\d\\d),\"(\\d+):(\\d\\d) (AM|PM)\"");

    /** Moves the date and time of every data line by {@code minutes}. */
    private static byte[] shift(byte[] bytes, long minutes) {
        List<String> lines = new String(bytes, StandardCharsets.UTF_8).lines().toList();
        List<String> out = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            Matcher m = DATE_TIME.matcher(lines.get(i));
            if (i == 0 || !m.lookingAt()) {
                out.add(lines.get(i));
                continue;
            }
            int hour = Integer.parseInt(m.group(2)) % 12 + (m.group(4).equals("PM") ? 12 : 0);
            LocalDateTime at = LocalDate.parse(m.group(1)).atTime(LocalTime.of(hour, Integer.parseInt(m.group(3))))
                    .plusMinutes(minutes);
            int h12 = at.getHour() % 12 == 0 ? 12 : at.getHour() % 12;
            String time = h12 + ":" + (at.getMinute() < 10 ? "0" : "") + at.getMinute()
                    + (at.getHour() < 12 ? " AM" : " PM");
            out.add(at.toLocalDate() + ",\"" + time + "\"" + lines.get(i).substring(m.end()));
        }
        return (String.join("\n", out) + "\n").getBytes(StandardCharsets.UTF_8);
    }
}
