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

package budget.core.ingest.formats;

import static budget.core.ingest.formats.FormatContract.bytes;
import static budget.core.ingest.formats.FormatContract.entries;
import static budget.core.ingest.formats.FormatContract.failedIds;
import static budget.core.ingest.formats.FormatContract.reportedIds;
import static org.junit.jupiter.api.Assertions.assertEquals;

import budget.core.csv.CsvRecord;
import budget.core.ingest.Check;
import budget.core.ingest.CheckList;
import budget.core.ingest.FileProbe;
import budget.core.ingest.Observation;
import budget.core.ingest.ParsedFile;
import budget.core.ingest.RawRecord;
import budget.core.ingest.RecordKind;
import budget.core.ingest.Severity;
import budget.core.ingest.SourceFormat;
import budget.core.ingest.Status;
import budget.core.ingest.formats.CsvTable.Rows;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The table by itself, under a format invented here: a word and a number, the words in order. */
class CsvTableTest {
    private static final String CSV = "words.csv";
    private static final String ABOVE = "words.above";
    private static final String HEADER = "words.header";
    private static final String FIELD_COUNT = "words.field-count";
    private static final String WORD = "words.word";
    private static final String NUMBER = "words.number";
    private static final String TOTAL = "words.total";
    private static final String ORDER = "words.order";
    private static final List<String> STRUCTURE = List.of(CSV, HEADER, FIELD_COUNT, WORD, NUMBER);
    private static final List<String> ALL = List.of(CSV, HEADER, FIELD_COUNT, WORD, NUMBER, TOTAL, ORDER);

    private record Row(int lineNo, String word, long cents) {}

    private static final CsvTable<Row> TABLE = new CsvTable<>(List.of("Word", "Number"), CSV, HEADER, FIELD_COUNT,
            List.of(WORD, NUMBER), CsvTableTest::row, row -> row.cents() == 0 ? RecordKind.VOID : RecordKind.TXN);

    /** The invented format: its file is the table and nothing else. */
    private record Words() implements SourceFormat {
        @Override
        public String id() {
            return "words-csv";
        }

        @Override
        public int parserVersion() {
            return 3;
        }

        @Override
        public boolean detect(FileProbe probe) {
            return false;
        }

        @Override
        public ParsedFile parse(byte[] bytes) {
            return TABLE.parse(this, checks(), bytes, CsvTableTest::selfChecks, CsvTableTest::observations);
        }
    }

    private final Words format = new Words();

    @Test
    void aGoodFileGivesARecordForEachRowByHeaderNameAndWhatTheFormatMakesOfThem() {
        ParsedFile f = format.parse(bytes("Word,Number\nash,1.00\n\"elm, old\",0.00\noak,2.50\n"));
        assertEquals(ALL, reportedIds(f));
        assertEquals(List.of(), failedIds(f));
        assertEquals("words-csv", f.formatId());
        assertEquals(3, f.parserVersion());
        assertEquals(Map.of(), f.fileFacts());
        assertEquals(List.of(2, 3, 4), f.records().stream().map(RawRecord::lineNo).toList());
        assertEquals(List.of(RecordKind.TXN, RecordKind.VOID, RecordKind.TXN),
                f.records().stream().map(RawRecord::kind).toList());
        assertEquals(List.of("Word=elm, old", "Number=0.00"), entries(f.records().get(1).fields()));
        assertEquals(List.of(2, 4), f.observations().stream().map(Observation::lineNo).toList());
    }

    @Test
    void recordsStopAtTheFirstProblemAndTheRowsUnderItAreStillChecked() {
        ParsedFile f = format.parse(bytes("Word,Number\nash,1.00\nelm\noak,2.00\n,x\n"));
        assertEquals(List.of(
                Check.pass(CSV, Severity.ERROR),
                Check.pass(HEADER, Severity.ERROR),
                Check.fail(FIELD_COUNT, Severity.ERROR, "expected 2 fields, found 1", 3),
                Check.fail(WORD, Severity.ERROR, "no word", 5),
                Check.fail(NUMBER, Severity.ERROR, "not a number", 5)), f.checks());
        assertEquals(List.of(2), f.records().stream().map(RawRecord::lineNo).toList());
        assertEquals(List.of(), f.observations());
    }

    @Test
    void theHeaderIsExactlyTheColumnsAndUnderAnotherNoRowIsKept() {
        ParsedFile f = format.parse(bytes("word,Number\nash,1.00\nelm,x\n"));
        assertEquals(STRUCTURE, reportedIds(f));
        assertEquals(List.of(HEADER, NUMBER), failedIds(f));
        assertEquals(Check.fail(HEADER, Severity.ERROR, "line 1 is not Word,Number", 1), f.checks().get(1));
        assertEquals(List.of(), f.records());

        CheckList under = checks();
        assertEquals(new Rows<Row>(List.of(), List.of()), below("a summary\n\nNumber,Word\nash,1.00\n", under));
        assertEquals(Check.fail(HEADER, Severity.ERROR, "header line is not Word,Number", 3), under.list().get(1));
    }

    @Test
    void noHeaderLineFailsTheHeaderUnlessMalformedCsvCutTheFileShort() {
        ParsedFile empty = format.parse(new byte[0]);
        assertEquals(List.of(Check.pass(CSV, Severity.ERROR),
                Check.fail(HEADER, Severity.ERROR, "no header line", null)), empty.checks());

        ParsedFile cut = format.parse(bytes("\"Word\"x,Number\nash,1.00\n"));
        assertEquals(List.of(CSV), reportedIds(cut));
        assertEquals(1, cut.checks().getFirst().lineNo());
    }

    @Test
    void malformedCsvKeepsTheRowsAboveItAndLeavesTheRowChecksUnreportedUnlessOneFailed() {
        ParsedFile f = format.parse(bytes("Word,Number\nash,1.00\n\"elm\"x,2.00\noak,3.00\n"));
        assertEquals(List.of(CSV, HEADER), reportedIds(f));
        assertEquals(List.of(CSV), failedIds(f));
        assertEquals(List.of(2), f.records().stream().map(RawRecord::lineNo).toList());
        assertEquals(List.of(), f.observations());

        ParsedFile broken = format.parse(bytes("Word,Number\nash,x\n\"elm\"x,2.00\n"));
        assertEquals(List.of(CSV, HEADER, NUMBER), reportedIds(broken));
        assertEquals(List.of(CSV, NUMBER), failedIds(broken));
        assertEquals(List.of(), broken.records());
    }

    @Test
    void selfChecksRunAndObservationsAreMadeOnlyWithoutAFailedError() {
        ParsedFile warned = format.parse(bytes("Word,Number\nelm,1.00\nash,2.00\n"));
        assertEquals(ALL, reportedIds(warned));
        assertEquals(List.of(ORDER), failedIds(warned));
        assertEquals(2, warned.observations().size());

        ParsedFile failed = format.parse(bytes("Word,Number\nash,60.00\nelm,60.00\n"));
        assertEquals(ALL, reportedIds(failed));
        assertEquals(List.of(TOTAL), failedIds(failed));
        assertEquals(2, failed.records().size());
        assertEquals(List.of(), failed.observations());
    }

    @Test
    void aTableUnderSomethingKeepsItsRowsOnlyIfWhatIsAboveWasSound() {
        String text = "a summary\n\nWord,Number\nash,1.00\nelm,2.00\n";
        CheckList sound = checks();
        sound.pass(ABOVE);
        Rows<Row> rows = below(text, sound);
        assertEquals(List.of(new Row(4, "ash", 100), new Row(5, "elm", 200)), rows.data());
        assertEquals(List.of(4, 5), rows.records().stream().map(RawRecord::lineNo).toList());
        ParsedFile f = CsvTable.parsed(format, sound, rows, Map.of("summary", "a summary"),
                CsvTableTest::selfChecks, CsvTableTest::observations);
        assertEquals(Map.of("summary", "a summary"), f.fileFacts());
        assertEquals(rows.records(), f.records());
        assertEquals(2, f.observations().size());
        assertEquals(List.of(), failedIds(f));

        CheckList unsound = checks();
        unsound.fail(ABOVE, "not a summary", 1);
        assertEquals(new Rows<Row>(List.of(), List.of()), below(text.replace("2.00", "x"), unsound));
        assertEquals(List.of(CSV, ABOVE, HEADER, FIELD_COUNT, WORD, NUMBER),
                unsound.list().stream().map(Check::id).toList());
        assertEquals(List.of(ABOVE, NUMBER),
                unsound.list().stream().filter(c -> !c.passed()).map(Check::id).toList());
    }

    /** The rows of the table that starts at line 3 of {@code text}. */
    private static Rows<Row> below(String text, CheckList checks) {
        List<CsvRecord> lines = FormatSupport.readRows(bytes(text), checks, CSV);
        return TABLE.below(lines.subList(2, lines.size()), checks);
    }

    private static CheckList checks() {
        return new CheckList().declare(Severity.ERROR, CSV, ABOVE, HEADER, FIELD_COUNT, WORD, NUMBER, TOTAL)
                .declare(Severity.WARN, ORDER);
    }

    private static Row row(int line, Map<String, String> fields, CheckList checks) {
        String word = fields.get("Word");
        if (word.isEmpty()) {
            checks.fail(WORD, "no word", line);
        }
        Long cents = FormatSupport.cents(fields.get("Number"));
        if (cents == null) {
            checks.fail(NUMBER, "not a number", line);
        }
        return word.isEmpty() || cents == null ? null : new Row(line, word, cents);
    }

    private static void selfChecks(List<Row> data, CheckList checks) {
        if (data.stream().mapToLong(Row::cents).sum() > 100_00) {
            checks.fail(TOTAL, "more than 100.00", null);
        }
        for (int i = 1; i < data.size(); i++) {
            if (data.get(i).word().compareTo(data.get(i - 1).word()) < 0) {
                checks.fail(ORDER, "word is before the one above", data.get(i).lineNo());
            }
        }
        checks.pass(TOTAL);
        checks.pass(ORDER);
    }

    private static List<Observation> observations(List<Row> data) {
        return data.stream().filter(r -> r.cents() != 0).map(r -> new Observation(r.lineNo(), Status.POSTED,
                LocalDate.of(2026, 3, 1), r.cents(), r.word(), r.word(), r.word(), Map.of())).toList();
    }
}
