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
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.ingest.RecordKind;
import budget.core.ingest.Status;
import budget.core.model.ChangeKind;
import budget.core.model.FileStatus;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** {@code import_file}, {@code import_file_state}, {@code raw_record} and {@code change_log}. */
class RawLogTest extends WithStore {
    long file;

    static RawRow row(int line, long cents) {
        return new RawRow(line, RecordKind.TXN, "{\"Amount\":\"x\"}", line - 1, Status.POSTED,
                LocalDate.of(2026, 11, 3), cents, "Corner Shop", "CORNER SHOP", "2026-11-03|Corner Shop|-5.00", "{}");
    }

    @BeforeEach
    void anAccountAndAFile() {
        s.account("chk");
        file = s.file(Store.sha('a'));
    }

    @Test
    void filesAreFoundBySha256AndId() {
        ImportFile f = s.read(sql -> s.files.bySha256(sql, Store.sha('a'))).orElseThrow();
        assertEquals(file, f.id());
        assertEquals(Store.NOW, f.file().receivedAt());
        assertEquals(Channel.UPLOAD, f.file().channel());
        assertEquals(f, s.read(sql -> s.files.byId(sql, file)).orElseThrow());
        assertTrue(s.read(sql -> s.files.bySha256(sql, Store.sha('b'))).isEmpty());
    }

    @Test
    void withdrawnIsCurrentAndBothStatesRemain() {
        long imported = s.write(sql -> s.changes.append(sql, ChangeKind.IMPORT, file, "{}"));
        FileState accepted = new FileState(file, imported, FileStatus.ACCEPTED, "chk", "fmt", 3,
                LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), LocalDate.of(2026, 11, 1),
                LocalDate.of(2026, 11, 29), "{\"rows\":2}");
        state(accepted);
        long withdrawn = s.write(sql -> s.changes.append(sql, ChangeKind.WITHDRAW, file, "{}"));
        FileState gone = new FileState(file, withdrawn, FileStatus.WITHDRAWN, "chk", "fmt", 3,
                null, null, null, null, null);
        long goneId = state(gone);

        CurrentFile current = s.read(sql -> s.files.current(sql, file)).orElseThrow();
        assertEquals(new Stored<>(goneId, gone), current.state());
        assertEquals(List.of(current), s.read(sql -> s.files.currentAll(sql)));
        assertEquals(List.of(accepted, gone),
                s.read(sql -> s.files.states(sql, file)).stream().map(Stored::value).toList());
    }

    @Test
    void secondParseIsCurrentAndBothRemain() {
        long c1 = s.change(ChangeKind.IMPORT);
        long c2 = s.change(ChangeKind.REPARSE);
        RawRow meta = new RawRow(1, RecordKind.META, "{}", null, null, null, null, null, null, null, null);
        List<Long> first = s.write(sql -> s.raw.appendParse(sql, file, c1, List.of(meta, row(2, -500))));
        List<Long> second = s.write(sql -> s.raw.appendParse(sql, file, c2, List.of(row(2, -501))));

        Parse current = s.read(sql -> s.raw.currentParse(sql, file)).orElseThrow();
        assertEquals(new Parse(c2, List.of(new Stored<>(second.getFirst(), row(2, -501)))), current);
        List<Parse> parses = s.read(sql -> s.raw.parses(sql, file));
        assertEquals(List.of(c1, c2), parses.stream().map(Parse::changeId).toList());
        assertEquals(List.of(new Stored<>(first.get(0), meta), new Stored<>(first.get(1), row(2, -500))),
                parses.getFirst().records());
    }

    @Test
    void changeLogIsStampedAndOrdered() {
        long a = s.write(sql -> s.changes.append(sql, ChangeKind.IMPORT, file, "{\"duplicate\":false}"));
        long b = s.change(ChangeKind.REPARSE);
        assertEquals(new ChangeEntry(a, Store.NOW, ChangeKind.IMPORT, file, "{\"duplicate\":false}"),
                s.read(sql -> s.changes.byId(sql, a)).orElseThrow());
        List<ChangeEntry> all = s.log();
        assertEquals(List.of(a, b), all.subList(all.size() - 2, all.size()).stream().map(ChangeEntry::id).toList());
    }

    private long state(FileState st) {
        return s.write(sql -> s.files.appendState(sql, st));
    }
}
