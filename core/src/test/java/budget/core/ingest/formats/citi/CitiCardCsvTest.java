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

package budget.core.ingest.formats.citi;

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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CitiCardCsvTest extends FormatContract {
    private static final String HEADER = "Status,Date,Description,Debit,Credit\n";

    CitiCardCsvTest() {
        super(new CitiCardCsv(), 10, 4);
    }

    @Override
    protected List<String> checksBeforeTheRows() {
        return List.of(CitiCardCsv.CSV, CitiCardCsv.HEADER);
    }

    @Override
    protected List<String> checksOfTheRows() {
        return List.of(CitiCardCsv.FIELD_COUNT, CitiCardCsv.DATE, CitiCardCsv.AMOUNT, CitiCardCsv.TEXT,
                CitiCardCsv.ONE_AMOUNT);
    }

    @Override
    protected List<Tripped> errorFixtures() {
        return List.of(
                new Tripped("header-wrong", "citi.header", 1, 0),
                new Tripped("csv-malformed", "citi.csv", 3, 1),
                new Tripped("field-count", "citi.field-count", 3, 1),
                new Tripped("date-bad", "citi.date", 3, 1),
                new Tripped("amount-bad", "citi.amount", 3, 1),
                new Tripped("text-separator", "citi.text", 3, 1),
                new Tripped("one-amount", "citi.one-amount", 3, 1));
    }

    @Override
    protected List<Warned> warnFixtures() {
        return List.of(
                new Warned("sign-wrong", "citi.sign", 3, "Debit is negative: -5.00"),
                new Warned("dates-increasing", "citi.date-order", 3, "date is later"),
                new Warned("status-unknown", "citi.status", 3, "'Pending'"));
    }

    @Test
    void goodFileParsesWithEveryCheckPassed() {
        ParsedFile f = format.parse(fixture("good"));
        assertAllPassed(f);
        assertEquals("citi-card-csv", f.formatId());
        assertEquals(1, f.parserVersion());
        assertEquals(Map.of(), f.fileFacts());

        assertEquals(List.of(2, 3, 4, 5), f.records().stream().map(RawRecord::lineNo).toList());
        assertTrue(f.records().stream().allMatch(r -> r.kind() == RecordKind.TXN));
        assertEquals(List.of("Status=Cleared", "Date=03/10/2026",
                "Description=AUTOPAY 480922317745013RAUTOPAY AUTO-PMT", "Debit=", "Credit=-612.09"),
                entries(f.records().get(2).fields()));

        List<Observation> obs = f.observations();
        assertEquals(List.of(5, 4, 3, 2), obs.stream().map(Observation::lineNo).toList());
        assertEquals(List.of(4410L, 61209L, -500L, -1425L), obs.stream().map(Observation::amountCents).toList());
        assertTrue(obs.stream().allMatch(o -> o.status() == Status.POSTED));
        Observation token = obs.get(2);
        assertEquals(LocalDate.of(2026, 3, 28), token.date());
        assertEquals("Fernway* Membership Larkspur CA null XXXXXXXXXXXX4417", token.description());
        assertEquals("Fernway* Membership Larkspur CA", token.merchantHint());
        assertEquals(List.of("token_last4=4417"), entries(token.attrs()));
        assertEquals(Map.of(), obs.get(3).attrs());
    }

    /** Identity is frozen once real data is imported: if this fails, the change needs a migration. */
    @Test
    void identityIsPinned() {
        List<Observation> obs = format.parse(fixture("good")).observations();
        assertEquals("v1\u001F2026-03-30\u001FWILLOW KETTLE CAFE BRAMBLETON OH\u001F14.25\u001F",
                obs.get(3).identity());
        assertEquals("v1\u001F2026-03-04\u001FHARBOR OUTFITTERS DOVER DE\u001F\u001F-44.10", obs.get(0).identity());
    }

    @Test
    void signAndStatusRules() {
        Observation negativeDebit = format.parse(fixture("sign-wrong")).observations().get(2);
        assertEquals(500, negativeDebit.amountCents());

        ParsedFile positiveCredit = format.parse(bytes(HEADER + "Cleared,03/04/2026,\"HARBOR\",,44.10\n"));
        assertEquals(List.of(CitiCardCsv.SIGN), failedIds(positiveCredit));
        assertTrue(failure(positiveCredit).message().contains("Credit is positive: 44.10"));
        assertEquals(-4410, positiveCredit.observations().getFirst().amountCents());

        assertEquals(Status.PENDING, format.parse(fixture("status-unknown")).observations().get(2).status());
        ParsedFile both = format.parse(bytes(HEADER + "Cleared,03/04/2026,\"HARBOR\",1.00,-1.00\n"));
        assertEquals(List.of(CitiCardCsv.ONE_AMOUNT), failedIds(both));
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
    void descriptionShapes() {
        ParsedFile f = format.parse(fixture("shapes"));
        assertAllPassed(f);
        Map<Integer, Observation> byLine = new HashMap<>();
        f.observations().forEach(o -> byLine.put(o.lineNo(), o));
        assertEquals(13, byLine.size());

        assertShape(byLine.get(2), "Thankyou Points Redeemed TY OR55120934", 2500);
        assertShape(byLine.get(3), "QUILL & CO \"THE NOOK\" PORTLAND OR", -1840);
        assertShape(byLine.get(4), "PINEGATE, INC. 8005550142 NJ", -2760, "token_last4=9030");
        assertShape(byLine.get(5), "AUTOPAY 480922317745013RAUTOPAY AUTO-PMT", 61209);
        assertShape(byLine.get(6), "HARBOR OUTFITTERS DOVER DE", 4410);
        assertShape(byLine.get(7), "Fernway* Membership Larkspur CA", -500, "token_last4=4417");
        assertShape(byLine.get(8), "Fernway* Membership Larkspur CA", -500, "token_last4=2208");
        assertShape(byLine.get(9), "Fernway* Membership Larkspur CA", -500);
        assertShape(byLine.get(14), "TRAILHEAD GEAR null XXXXXXXXXXXX12345", -999);
        assertNotEquals(byLine.get(7).identity(), byLine.get(8).identity());

        List<Observation> same = List.of(byLine.get(10), byLine.get(11), byLine.get(12), byLine.get(13));
        assertTrue(same.stream().allMatch(o -> o.identity().equals(same.getFirst().identity())));
        assertEquals("v1\u001F2026-04-03\u001FWILLOW KETTLE CAFE BRAMBLETON OH\u001F3.50\u001F",
                same.getFirst().identity());
    }

    @Test
    void samplesParseCleanAndCutsAgreeOnIdentity() {
        for (String export : List.of("1", "2")) {
            Map<List<String>, String> early = identities(export + "-early");
            Map<List<String>, String> late = identities(export + "-late");
            assertCutsAgree(early, late, export);
            assertRowsOfOneCutHaveTheirOwnIdentity(early, late);
        }
    }

    /** Raw row values to identity, of a sample; checks the file on the way. */
    private Map<List<String>, String> identities(String sample) {
        return identitiesNewestFirst(Samples.bytes(CitiCardCsv.ID + "/" + sample + ".csv"), Observation::date);
    }

    private static void assertShape(Observation o, String hint, long cents, String... attrs) {
        assertEquals(hint, o.merchantHint(), o.description());
        assertEquals(cents, o.amountCents(), o.description());
        assertEquals(List.of(attrs), entries(o.attrs()), o.description());
    }
}
