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

import static budget.core.store.Store.txn;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.Folders;
import budget.core.model.ChangeKind;
import budget.core.model.TxnOp;
import budget.core.store.Snapshots.Tally;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SnapshotsTest extends WithStore {
    /** Four changes, three transaction versions, and a row in the other tables an import fills. */
    @BeforeEach
    void fill() {
        s.account("chk");
        long file = s.file(Store.sha('a'));
        long change = s.change(ChangeKind.IMPORT);
        s.write(sql -> s.raw.appendParse(sql, file, change, List.of(RawLogTest.row(2, -500))));
        long first = s.write(sql -> s.txns.append(sql, txn("tA", change, TxnOp.ADD, null, -500)));
        s.write(sql -> s.txns.append(sql, txn("tB", change, TxnOp.ADD, null, -1250)));
        long second = s.change(ChangeKind.IMPORT);
        s.write(sql -> s.txns.append(sql, txn("tA", second, TxnOp.CHANGE, first, -700)));
    }

    @Test
    void theCopyHoldsEveryRowOfEveryTable() {
        Path file = dir.resolve("copy.sqlite3");
        Tally tally = s.snapshots.write(s.db, file);

        assertEquals(new Tally(new Migrator().target(), 3, 3, 3), tally);
        assertEquals(tally, s.snapshots.tally(s.db));
        assertEquals(tally, s.snapshots.check(file));
        assertEquals(tally, s.snapshots.tallyOf(file));
        try (Db copy = Db.readOnly(file)) {
            assertTrue(Store.contents(copy).get("txn").size() == 3 && Store.contents(copy).size() > 10);
            assertEquals(Store.contents(s.db), Store.contents(copy));
        }
    }

    @Test
    void theCopyOpensReadOnlyAndNothingAppearsBesideIt() throws IOException {
        Path folder = Files.createDirectory(dir.resolve("copies"));
        Path file = folder.resolve("copy.sqlite3");
        s.snapshots.write(s.db, file);
        try (Db copy = Db.readOnly(file)) {
            StoreException e = assertThrows(StoreException.class,
                    () -> copy.write(sql -> sql.update("INSERT INTO meta (key, value) VALUES ('a', '1')")));
            assertTrue(e.getMessage().contains("readonly"), e.getMessage());
            assertEquals(List.of("copy.sqlite3"), Folders.names(folder));
        }
        assertEquals(List.of("copy.sqlite3"), Folders.names(folder));
    }

    @Test
    void anEmptyFileIsFilledAndAFileWithContentIsRefusedAndLeftAlone() throws IOException {
        Path empty = Files.createFile(dir.resolve("empty.part"));
        assertEquals(s.snapshots.tally(s.db), s.snapshots.write(s.db, empty));

        Path taken = Files.writeString(dir.resolve("taken.part"), "not a database");
        assertThrows(StoreException.class, () -> s.snapshots.write(s.db, taken));
        assertEquals("not a database", Files.readString(taken));
        StoreException e = assertThrows(StoreException.class, () -> s.snapshots.write(s.db, empty));
        assertTrue(e.getMessage().contains("output file already exists"), e.getMessage());
    }

    /** SQLite runs VACUUM only outside a transaction; nothing is written and the write goes on. */
    @Test
    void insideAWriteItIsRefusedBeforeAnythingIsWritten() {
        Path file = dir.resolve("copy.sqlite3");
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> s.write(sql -> {
            sql.update("INSERT INTO meta (key, value) VALUES ('a', '1')");
            return s.snapshots.write(s.db, file);
        }));
        assertTrue(e.getMessage().contains("cannot be taken inside a write"), e.getMessage());
        assertFalse(Files.exists(file));
        assertEquals(new Tally(new Migrator().target(), 3, 3, 3), s.snapshots.write(s.db, file));
    }

    @Test
    void aFolderThatIsMissingFailsWithoutAFile() {
        Path file = dir.resolve("nowhere").resolve("copy.sqlite3");
        assertThrows(StoreException.class, () -> s.snapshots.write(s.db, file));
        assertFalse(Files.exists(file.getParent()));
    }

    /**
     * Another connection commits one change and one transaction version at a time. Every copy is of one
     * moment: it holds as many of the one as of the other, and no half of a commit.
     */
    @Test
    void copiesTakenWhileAnotherConnectionWritesAreEachOfOneMoment() throws Exception {
        AtomicBoolean stop = new AtomicBoolean();
        AtomicLong written = new AtomicLong();
        List<Throwable> failures = new ArrayList<>();
        Thread writer = new Thread(() -> {
            try (Db other = new Db(dir.resolve("budget.sqlite3"))) {
                for (long i = 0; !stop.get(); i++) {
                    String key = "w" + i;
                    other.write(sql -> s.txns.append(sql,
                            txn(key, s.changes.append(sql, ChangeKind.IMPORT, null, "{}"), TxnOp.ADD, null, -100)));
                    written.incrementAndGet();
                }
            } catch (RuntimeException e) {
                failures.add(e);
            }
        }, "writer");
        writer.start();
        List<Tally> copies = new ArrayList<>();
        try {
            for (int i = 0; i < 6; i++) {
                long seen = written.get();
                while (written.get() < seen + 3 && writer.isAlive()) {
                    Thread.onSpinWait();
                }
                Path file = dir.resolve("copy-" + i + ".sqlite3");
                copies.add(s.snapshots.write(s.db, file));
                assertEquals(copies.getLast(), s.snapshots.check(file));
            }
        } finally {
            stop.set(true);
            writer.join();
        }
        assertEquals(List.of(), failures);
        for (Tally copy : copies) {
            assertEquals(copy.changes(), copy.txns(), copy.toString());
        }
        for (int i = 1; i < copies.size(); i++) {
            assertTrue(copies.get(i).txns() >= copies.get(i - 1).txns() + 3, copies.toString());
        }
        assertEquals(3 + written.get(), s.snapshots.tally(s.db).txns());
    }

    @Test
    void aCopyMustLieBetweenTheDatabaseBeforeAndAfter() {
        Tally before = new Tally(2, 10, 14, 5);
        Tally after = new Tally(2, 12, 16, 6);
        Snapshots.Around quiet = new Snapshots.Around(before, before);
        assertTrue(quiet.admits(before));
        for (Tally other : List.of(new Tally(1, 10, 14, 5), new Tally(2, 9, 14, 5), new Tally(2, 11, 14, 5),
                new Tally(2, 10, 15, 5), new Tally(2, 10, 14, 6))) {
            assertFalse(quiet.admits(other), other.toString());
        }
        Snapshots.Around busy = new Snapshots.Around(before, after);
        for (Tally within : List.of(before, after, new Tally(2, 11, 15, 5), new Tally(2, 11, 15, 6))) {
            assertTrue(busy.admits(within), within.toString());
        }
        for (Tally outside : List.of(new Tally(2, 13, 15, 6), new Tally(2, 11, 15, 7), new Tally(2, 9, 15, 5),
                new Tally(2, 11, 13, 5), new Tally(2, 11, 17, 6), new Tally(3, 11, 15, 6))) {
            assertFalse(busy.admits(outside), outside.toString());
        }
    }

    @Test
    void aDamagedOrForeignFileDoesNotPassTheCheck() throws IOException {
        Path file = dir.resolve("copy.sqlite3");
        s.snapshots.write(s.db, file);
        long size = Files.size(file);
        assertTrue(size > 3 * 4096, "the copy is too small to damage in the middle");
        try (FileChannel ch = FileChannel.open(file, StandardOpenOption.WRITE)) {
            ch.write(ByteBuffer.allocate(8192), 4096);
        }
        assertEquals(size, Files.size(file));
        assertThrows(StoreException.class, () -> s.snapshots.check(file));

        Path foreign = Files.write(dir.resolve("foreign.sqlite3"), new byte[5000]);
        assertThrows(StoreException.class, () -> s.snapshots.check(foreign));
        assertThrows(StoreException.class, () -> s.snapshots.check(dir.resolve("absent.sqlite3")));
    }

    @Test
    void aDatabaseWithNoSchemaYetTalliesAsNothing() {
        try (Db fresh = new Db(dir.resolve("fresh.sqlite3"))) {
            assertEquals(new Tally(0, 0, 0, 0), s.snapshots.tally(fresh));
        }
    }

    /** The read-only open goes through a URI; the characters a URI gives meaning to are part of the name. */
    @Test
    void aFolderNameWithSpacesQuotesAndUriCharactersWorks() throws IOException {
        Path folder = Files.createDirectory(dir.resolve("it's 100% a #1 home? yes"));
        Path file = folder.resolve("copy.sqlite3");
        assertEquals(s.snapshots.tally(s.db), s.snapshots.write(s.db, file));
        assertEquals(List.of("copy.sqlite3"), Folders.names(folder));
    }
}
