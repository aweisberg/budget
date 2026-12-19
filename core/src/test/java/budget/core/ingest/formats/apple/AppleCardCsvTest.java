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

package budget.core.ingest.formats.apple;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.Samples;
import budget.core.ingest.FileProbe;
import budget.core.ingest.Observation;
import budget.core.ingest.ParsedFile;
import budget.core.ingest.RawRecord;
import budget.core.ingest.RecordKind;
import budget.core.ingest.Status;
import budget.core.ingest.formats.FormatContract;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AppleCardCsvTest extends FormatContract {
    private static final String HEADER =
            "Transaction Date,Clearing Date,Description,Merchant,Category,Type,Amount (USD),Purchased By\n";

    AppleCardCsvTest() {
        super(new AppleCardCsv(), 10, 4);
    }

    @Override
    protected List<String> checksBeforeTheRows() {
        return List.of(AppleCardCsv.CSV, AppleCardCsv.HEADER);
    }

    @Override
    protected List<String> checksOfTheRows() {
        return List.of(AppleCardCsv.FIELD_COUNT, AppleCardCsv.DATE, AppleCardCsv.AMOUNT, AppleCardCsv.TEXT);
    }

    @Override
    protected List<Tripped> errorFixtures() {
        return List.of(
                new Tripped("header-wrong", "apple.header", 1, 0),
                new Tripped("csv-malformed", "apple.csv", 3, 1),
                new Tripped("field-count", "apple.field-count", 3, 1),
                new Tripped("date-bad", "apple.date", 3, 1),
                new Tripped("amount-bad", "apple.amount", 3, 1),
                new Tripped("text-separator", "apple.text", 3, 1));
    }

    @Override
    protected List<Warned> warnFixtures() {
        return List.of(
                new Warned("clearing-before", "apple.clearing-date", 3, "before the transaction date"),
                new Warned("sign-wrong", "apple.sign", 3, "Purchase has amount -52.75"),
                new Warned("clearing-increasing", "apple.date-order", 3, "later than the row before"),
                new Warned("type-unknown", "apple.type", 3, "'Installment'"));
    }

    @Test
    void goodFileParsesWithEveryCheckPassed() {
        ParsedFile f = format.parse(fixture("good"));
        assertAllPassed(f);
        assertEquals("apple-card-csv", f.formatId());
        assertEquals(1, f.parserVersion());
        assertEquals(Map.of(), f.fileFacts());

        assertEquals(List.of(2, 3, 4, 5), f.records().stream().map(RawRecord::lineNo).toList());
        assertTrue(f.records().stream().allMatch(r -> r.kind() == RecordKind.TXN));
        assertEquals(List.of("Transaction Date=03/09/2026", "Clearing Date=03/09/2026",
                "Description=DAILY CASH ADJUSTMENT", "Merchant=Daily Cash Adjustment", "Category=Debit",
                "Type=Debit", "Amount (USD)=0.84", "Purchased By=Jordan Sample"),
                entries(f.records().get(2).fields()));

        List<Observation> obs = f.observations();
        assertEquals(List.of(5, 4, 3, 2), obs.stream().map(Observation::lineNo).toList());
        assertEquals(List.of(12000L, -84L, -5275L, 5275L), obs.stream().map(Observation::amountCents).toList());
        assertTrue(obs.stream().allMatch(o -> o.status() == Status.POSTED));
        Observation refund = obs.getFirst();
        assertEquals(LocalDate.of(2026, 3, 2), refund.date());
        assertEquals("PINEGATE, INC. 9 MILL LN LARKSPUR 94939 CA USA", refund.description());
        assertEquals("Pinegate, Inc.", refund.merchantHint());
        assertEquals(List.of("clearing_date=2026-03-04", "type=Credit", "apple_category=Shopping",
                "merchant=Pinegate, Inc.", "purchased_by=Jordan Sample"), entries(refund.attrs()));
        Observation payment = obs.get(3);
        assertEquals("Ach Deposit Internet Transfer From Account Ending In 0000", payment.merchantHint());
        assertEquals("Payment", payment.attrs().get("type"));
    }

    @Test
    void finalNewlineParsesTheSame() {
        assertEquals(format.parse(fixture("good")), format.parse(fixture("good-final-newline")));
    }

    /** Identity is frozen once real data is imported: if this fails, the change needs a migration. */
    @Test
    void identityIsPinned() {
        List<Observation> obs = format.parse(fixture("good")).observations();
        assertEquals("v1\u001F2026-03-20\u001F2026-03-21\u001FLANTERN PARKING 12 ELM ST BRAMBLETON 43001 OH USA"
                + "\u001FPurchase\u001F-5275\u001FJordan Sample", obs.get(2).identity());
        assertEquals("v1\u001F2026-03-02\u001F2026-03-04\u001FPINEGATE, INC. 9 MILL LN LARKSPUR 94939 CA USA"
                + "\u001FCredit\u001F12000\u001FJordan Sample", obs.get(0).identity());
    }

    @Test
    void signAndTypeRules() {
        assertEquals(5275, format.parse(fixture("sign-wrong")).observations().get(2).amountCents());
        Observation unknown = format.parse(fixture("type-unknown")).observations().get(2);
        assertEquals(-5275, unknown.amountCents());
        assertEquals("Installment", unknown.attrs().get("type"));

        ParsedFile positiveCredit = format.parse(bytes(HEADER
                + "03/02/2026,03/04/2026,\"PINEGATE\",\"Pinegate\",\"Shopping\",\"Credit\",\"1.00\",\"Jordan Sample\""));
        assertEquals(List.of(AppleCardCsv.SIGN), failedIds(positiveCredit));
        assertTrue(failure(positiveCredit).message().contains("Credit has amount 1.00"));
        ParsedFile negativeDebit = format.parse(bytes(HEADER + "03/09/2026,03/09/2026,\"DAILY CASH ADJUSTMENT\","
                + "\"Daily Cash Adjustment\",\"Debit\",\"Debit\",\"-0.84\",\"Jordan Sample\""));
        assertEquals(List.of(AppleCardCsv.SIGN), failedIds(negativeDebit));
        assertEquals(84, negativeDebit.observations().getFirst().amountCents());
    }

    @Test
    void headerOnlyFile() {
        ParsedFile f = format.parse(fixture("header-only"));
        assertAllPassed(f);
        assertEquals(List.of(), f.records());
        assertEquals(List.of(), f.observations());
        assertTrue(format.detect(FileProbe.of(fixture("header-only"))));
    }

    @Test
    void identicalRowsAgreeAndClearingDateSeparates() {
        ParsedFile f = format.parse(fixture("shapes"));
        assertAllPassed(f);
        List<Observation> obs = f.observations();
        assertEquals(List.of(7, 6, 5, 4, 3, 2), obs.stream().map(Observation::lineNo).toList());
        List<Observation> same = obs.subList(2, 6);
        assertTrue(same.stream().allMatch(o -> o.identity().equals(same.getFirst().identity())));
        assertEquals("v1\u001F2026-03-14\u001F2026-03-15\u001FSKYLARK AIR 100 PIER RD DOVER 19901 DE USA"
                + "\u001FPurchase\u001F-4000\u001FJordan Sample", same.getFirst().identity());
        assertNotEquals(obs.get(0).identity(), obs.get(1).identity());
        assertEquals("Riley Sample", obs.get(0).attrs().get("purchased_by"));
    }

    @Test
    void samplesParseCleanAndCutsAgreeOnIdentity() {
        Map<List<String>, String> early = identities("1-early");
        Map<List<String>, String> late = identities("1-late");
        assertCutsAgree(early, late, "1");
        assertRowsOfOneCutHaveTheirOwnIdentity(early, late);
    }

    /** Raw row values to identity, of a sample; checks the file on the way. */
    private Map<List<String>, String> identities(String sample) {
        return identitiesNewestFirst(Samples.bytes(AppleCardCsv.ID + "/" + sample + ".csv"),
                o -> o.attrs().get("clearing_date"));
    }
}
