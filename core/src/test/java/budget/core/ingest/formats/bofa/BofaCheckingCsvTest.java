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

package budget.core.ingest.formats.bofa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.Samples;
import budget.core.csv.CsvReader;
import budget.core.ingest.FileProbe;
import budget.core.ingest.FormatRegistry;
import budget.core.ingest.Observation;
import budget.core.ingest.ParsedFile;
import budget.core.ingest.RawRecord;
import budget.core.ingest.RecordKind;
import budget.core.ingest.Status;
import budget.core.ingest.formats.FormatContract;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BofaCheckingCsvTest extends FormatContract {
    private static final String PAYROLL =
            "NORTHWIND LABS DES:PAYROLL ID:604411 INDN:Jordan Q Sample CO ID:1900220033 PPD";

    BofaCheckingCsvTest() {
        super(new BofaCheckingCsv(), 12, 3);
    }

    @Override
    protected List<String> checksBeforeTheRows() {
        return List.of(BofaCheckingCsv.CSV, BofaCheckingCsv.PREAMBLE, BofaCheckingCsv.HEADER);
    }

    @Override
    protected List<String> checksOfTheRows() {
        return List.of(BofaCheckingCsv.FIELD_COUNT, BofaCheckingCsv.DATE, BofaCheckingCsv.AMOUNT,
                BofaCheckingCsv.TEXT);
    }

    @Override
    protected List<Tripped> errorFixtures() {
        return List.of(
                new Tripped("ending-balance-wrong", "bofa.ending-balance", null, 4),
                new Tripped("totals-wrong", "bofa.totals", null, 4),
                new Tripped("balance-chain-broken", "bofa.balance-chain", 10, 4),
                new Tripped("beginning-row-mismatch", "bofa.beginning-row", 8, 4),
                new Tripped("header-wrong", "bofa.header", 7, 0),
                new Tripped("field-count", "bofa.field-count", 10, 2),
                new Tripped("date-bad", "bofa.date", 10, 2),
                new Tripped("amount-bad", "bofa.amount", 10, 2),
                new Tripped("preamble-missing-line", "bofa.preamble", null, 0),
                new Tripped("csv-malformed", "bofa.csv", 10, 2),
                new Tripped("text-separator", "bofa.text", 10, 2));
    }

    @Override
    protected List<Warned> warnFixtures() {
        return List.of(new Warned("dates-decreasing", "bofa.date-order", 10, "date is earlier"));
    }

    @Test
    void goodFileParsesWithEveryCheckPassed() {
        ParsedFile f = format.parse(fixture("good"));
        assertAllPassed(f);
        assertEquals("bofa-checking-csv", f.formatId());
        assertEquals(1, f.parserVersion());
        assertEquals(List.of("beginning_balance=421055", "beginning_date=2026-03-01", "ending_balance=605438",
                "ending_date=2026-03-31", "total_credits=300000", "total_debits=-115617"), entries(f.fileFacts()));

        assertEquals(List.of(RecordKind.META, RecordKind.TXN, RecordKind.TXN, RecordKind.TXN),
                f.records().stream().map(RawRecord::kind).toList());
        assertEquals(List.of(8, 9, 10, 11), f.records().stream().map(RawRecord::lineNo).toList());
        assertEquals(List.of("Date=03/01/2026", "Description=Beginning balance as of 03/01/2026", "Amount=",
                "Running Bal.=4,210.55"), entries(f.records().getFirst().fields()));

        assertEquals(3, f.observations().size());
        Observation first = f.observations().getFirst();
        assertEquals(9, first.lineNo());
        assertEquals(Status.POSTED, first.status());
        assertEquals(LocalDate.of(2026, 3, 3), first.date());
        assertEquals(-30617, first.amountCents());
        assertEquals("HEARTHSTONE MUTUAL", first.merchantHint());
        assertEquals(List.of("balance_after=390438", "ach_des=debitpmt", "ach_id=#771203388",
                "ach_indn=Jordan Q Sample", "ach_co_id=F900112233", "ach_class=PPD"), entries(first.attrs()));
    }

    /** Identity is frozen once real data is imported: if this fails, the change needs a migration. */
    @Test
    void identityIsPinned() {
        List<Observation> obs = format.parse(fixture("good")).observations();
        assertEquals("v1\u001F2026-03-09\u001FCheck 1041\u001F-85000", obs.get(1).identity());
        assertEquals("v1\u001F2026-03-15\u001F" + PAYROLL + "\u001F300000", obs.get(2).identity());
    }

    @Test
    void onlyTheBeginningRow() {
        ParsedFile f = format.parse(fixture("only-beginning"));
        assertAllPassed(f);
        assertEquals(List.of(RecordKind.META), f.records().stream().map(RawRecord::kind).toList());
        assertEquals(List.of(), f.observations());
    }

    @Test
    void descriptionShapesGiveHintsAndAttrs() {
        ParsedFile f = format.parse(fixture("shapes"));
        assertAllPassed(f);
        List<Observation> obs = f.observations();
        assertEquals(11, obs.size());
        assertShape(obs.get(0), "HEARTHSTONE MUTUAL",
                "ach_des=debitpmt", "ach_id=#771203388", "ach_indn=Jordan Q Sample", "ach_co_id=F900112233",
                "ach_class=PPD");
        assertShape(obs.get(1), "PEBBLE TELECOM",
                "ach_des=BILL PAY", "ach_id=", "ach_indn=Jordan Q Sample", "ach_co_id=3300445566", "ach_class=WEB");
        assertShape(obs.get(2), "ACME TAX SVC",
                "ach_des=REFUND", "ach_id=000123", "ach_indn=Jordan Q Sample", "ach_co_id=7700112200",
                "ach_class=CCD");
        assertShape(obs.get(3), "Check", "check_number=1041");
        for (int i = 4; i <= 9; i++) {
            assertShape(obs.get(i), obs.get(i).description());
        }
        assertShape(obs.get(10), "GLOBEX REMIT");
        assertEquals("balance_after=2469383", entries(obs.get(0).attrs()).getFirst());
    }

    @Test
    void quotedCommaSpacesAndZeroAmountsKeptVerbatim() {
        ParsedFile f = format.parse(fixture("odd-values"));
        assertAllPassed(f);
        List<Observation> obs = f.observations();
        assertEquals("SMITH, JONES & CO", obs.get(0).merchantHint());
        assertEquals(123456, obs.get(0).amountCents());
        assertEquals(" Spaced  \"quoted\" text ", obs.get(1).description());
        assertEquals("v1\u001F2026-03-03\u001F Spaced  \"quoted\" text \u001F0", obs.get(1).identity());
        assertEquals(0, obs.get(2).amountCents());
        assertEquals("v1\u001F2026-03-04\u001FADJUSTMENT\u001F0", obs.get(2).identity());
        assertEquals("-0.00", f.records().get(3).fields().get("Amount"));
    }

    @Test
    void detectsOnlyItsOwnShape() {
        assertTrue(format.detect(FileProbe.of(fixture("good"))));
        assertFalse(format.detect(FileProbe.of(fixture("header-wrong"))));
        byte[] headerOnly = "Date,Description,Amount,Running Bal.\r\n".getBytes(StandardCharsets.US_ASCII);
        assertFalse(format.detect(FileProbe.of(headerOnly)));
        assertEquals(BofaCheckingCsv.ID,
                new FormatRegistry(List.of(format)).detect(fixture("only-beginning")).orElseThrow().id());
    }

    @Test
    void samplesParseCleanAndCutsAgreeOnIdentity() {
        Map<List<String>, String> early = identities("1-early");
        Map<List<String>, String> late = identities("1-late");
        assertCutsAgree(early, late, "1");
        assertRowsOfOneCutHaveTheirOwnIdentity(early, late);
        assertRowsOfOneCutHaveTheirOwnIdentity(late, early);
    }

    /** Raw row values, balance included, to identity, of a sample; checks the file on the way. */
    private Map<List<String>, String> identities(String sample) {
        byte[] bytes = Samples.bytes(BofaCheckingCsv.ID + "/" + sample + ".csv");
        ParsedFile f = clean(bytes);
        int dataRows = CsvReader.read(bytes).records().size() - 8;
        assertEquals(dataRows, f.observations().size());
        List<RawRecord> txns = f.records().stream().filter(r -> r.kind() == RecordKind.TXN).toList();
        assertEquals(dataRows, txns.size());
        Map<List<String>, String> out = new HashMap<>();
        for (int i = 0; i < txns.size(); i++) {
            assertEquals(txns.get(i).lineNo(), f.observations().get(i).lineNo());
            assertEquals(null, out.put(List.copyOf(txns.get(i).fields().values()), f.observations().get(i).identity()));
        }
        return out;
    }

    private static void assertShape(Observation o, String hint, String... achOrCheck) {
        assertEquals(hint, o.merchantHint(), o.description());
        Map<String, String> extra = new LinkedHashMap<>(o.attrs());
        assertTrue(extra.remove("balance_after") != null);
        assertEquals(List.of(achOrCheck), entries(extra), o.description());
    }
}
