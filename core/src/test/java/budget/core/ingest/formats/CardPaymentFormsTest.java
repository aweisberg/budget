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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.Samples;
import budget.core.Samples.Sample;
import budget.core.ingest.Observation;
import budget.core.ingest.ParsedFile;
import budget.core.ingest.RawRecord;
import budget.core.ingest.RecordKind;
import budget.core.ingest.SourceFormat;
import budget.core.ingest.formats.apple.AppleCardCsv;
import budget.core.ingest.formats.bofa.BofaCheckingCsv;
import budget.core.ingest.formats.citi.CitiCardCsv;
import budget.core.ingest.formats.robinhood.RobinhoodCardCsv;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;

/** Each format tells the card side of a card payment from what is stored of a transaction (03 §5.1). */
class CardPaymentFormsTest {
    /** What makes a row of a sample a payment, read from the row as the file has it. */
    private static final Map<String, Predicate<Map<String, String>>> IN_THE_FILE = Map.of(
            BofaCheckingCsv.ID, row -> false,
            CitiCardCsv.ID, row -> row.get("Description").endsWith(" AUTO-PMT"),
            RobinhoodCardCsv.ID, row -> row.get("Type").equals("Payment"),
            AppleCardCsv.ID, row -> row.get("Type").equals("Payment"));

    @Test
    void citiTellsAPaymentByItsDescription() {
        SourceFormat citi = new CitiCardCsv();
        assertTrue(citi.cardPayment("AUTOPAY 480922317745013RAUTOPAY AUTO-PMT", Map.of()));
        for (String other : List.of("Thankyou Points Redeemed TY OR55120934", "HARBOR OUTFITTERS DOVER DE",
                "AUTOPAY RAUTOPAY AUTO-PMT", "AUTOPAY 480922317745013RAUTOPAY AUTO-PMT null XXXXXXXXXXXX9030",
                "PINEGATE AUTOPAY 480922317745013RAUTOPAY AUTO-PMT")) {
            assertFalse(citi.cardPayment(other, Map.of("type", "Payment")), other);
        }
    }

    @Test
    void robinhoodAndAppleTellAPaymentByItsType() {
        for (SourceFormat format : List.of(new RobinhoodCardCsv(), new AppleCardCsv())) {
            assertTrue(format.cardPayment("WILLOW KETTLE CAFE", Map.of("type", "Payment")), format.id());
            for (Map<String, String> other : List.of(Map.of("type", "Purchase"), Map.of("type", "Refund"),
                    Map.of("type", "Credit"), Map.of("merchant", "Payment"), Map.<String, String>of())) {
                assertFalse(format.cardPayment("PAYMENT - THANK YOU", other), format.id() + " " + other);
            }
        }
    }

    @Test
    void aCheckingRowIsNeverTheCardSide() {
        assertFalse(new BofaCheckingCsv().cardPayment("PINEGATE AUTOPAY DES:PAYMENT ID:1 INDN:A SAMPLE CO ID:2 WEB",
                Map.of("type", "Payment", "ach_des", "PAYMENT")));
    }

    @Test
    void everyPaymentOfTheSamplesIsIdentifiedAndNothingElseIs() {
        Map<String, Integer> found = new LinkedHashMap<>();
        for (SourceFormat format : Formats.all()) {
            for (Sample sample : Samples.of(format.id())) {
                ParsedFile file = format.parse(sample.bytes());
                List<Integer> inTheFile = file.records().stream()
                        .filter(r -> r.kind() == RecordKind.TXN && IN_THE_FILE.get(format.id()).test(r.fields()))
                        .map(RawRecord::lineNo).sorted().toList();
                assertEquals(inTheFile, file.observations().stream()
                        .filter(o -> format.cardPayment(o.description(), o.attrs())).map(Observation::lineNo)
                        .sorted().toList(), format.id() + " " + sample.name());
                found.merge(format.id(), inTheFile.size(), Integer::sum);
            }
        }
        assertEquals(Map.of(BofaCheckingCsv.ID, 0, CitiCardCsv.ID, 28, RobinhoodCardCsv.ID, 48, AppleCardCsv.ID, 33),
                found);
    }
}
