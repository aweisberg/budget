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

package budget.core.classify;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.Samples;
import budget.core.Samples.Sample;
import budget.core.ingest.Observation;
import budget.core.ingest.SourceFormat;
import budget.core.ingest.formats.Formats;
import budget.core.ingest.formats.robinhood.RobinhoodCardCsv;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Every example is invented. */
class MerchantNormalizerTest {
    private final MerchantNormalizer normalizer = new MerchantNormalizer();

    private void check(String input, String expected) {
        assertEquals(expected, normalizer.normalize(input));
        assertEquals(expected, normalizer.normalize(expected), "normalising twice");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', ignoreLeadingAndTrailingWhitespace = false, value = {
        "Harbor   Outfitters|Harbor Outfitters",
        "  Harbor Outfitters  |Harbor Outfitters",
        "Harbor\t \tOutfitters|Harbor Outfitters"
    })
    void collapsesRunsOfSpaces(String input, String expected) {
        check(input, expected);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "Fernway* Membership Larkspur null XXXXXXXXXXXX4417 | Fernway* Membership Larkspur",
        "PINEGATE, INC. null XXXXXXXXXXXX9030               | Pinegate, Inc.",
        "Fernway null XXXXXXXXXXX4417                       | Fernway null XXXXXXXXXXX4417",
        "Fernway null XXXXXXXXXXXX4417 Larkspur             | Fernway null XXXXXXXXXXXX4417 Larkspur"
    })
    void dropsTheCitiSuffix(String input, String expected) {
        check(input, expected);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "SQ *MOSSY OAK BAKERY   | Mossy Oak Bakery",
        "TST* Quillfeather Inn  | Quillfeather Inn",
        "SP LUMENBEADS          | Lumenbeads",
        "PPY*Tindercroft        | Tindercroft",
        "PY *Tindercroft Books  | Tindercroft Books",
        "DNH*Hollowbrook Domains | Hollowbrook Domains",
        "WL *Driftline Travel   | Driftline Travel",
        "SC* Pebblework         | Pebblework",
        "IN *HOLLOWBROOK SUPPLY | Hollowbrook Supply",
        "FH*Driftline Tours     | Driftline Tours",
        "SPO*MOSSYOAKBAKERY     | Mossyoakbakery",
        "TMS*Quillfeather Hall  | Quillfeather Hall",
        "GDP*LUMENBEADS         | Lumenbeads",
        "CTLP*PEBBLEWORK VEND   | Pebblework Vend",
        "SQ*MOSSY OAK BAKERY    | Mossy Oak Bakery",
        "SQ * MOSSY OAK BAKERY  | Mossy Oak Bakery",
        "TST *Quillfeather Inn  | Quillfeather Inn",
        "SP * LUMENBEADS        | Lumenbeads",
        "LARKWAY *RIDE          | Larkway *Ride",
        "Tindercroft* Books     | Tindercroft* Books",
        "SPOKE & PEDAL          | Spoke & Pedal",
        "IN HOLLOWBROOK         | In Hollowbrook",
        "Sq *Mossy Oak Bakery   | Mossy Oak Bakery",
        "Tst* Quillfeather Inn  | Quillfeather Inn",
        "SQ *SQ *MOSSY OAK      | Mossy Oak",
        "SPARROW HARDWARE       | Sparrow Hardware",
        "Mossy SQ *Oak          | Mossy SQ *Oak"
    })
    void dropsLeadingProcessorTags(String input, String expected) {
        check(input, expected);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "PINEGATE, INC. 8005550142     | Pinegate, Inc.",
        "Pinegate 800-555-0142         | Pinegate",
        "Pinegate 800-5550142          | Pinegate",
        "Pinegate 1-800-555-0142       | Pinegate",
        "Pinegate 18005550142          | Pinegate",
        "Pinegate 555-0142             | Pinegate 555-0142",
        "Pinegate 80055501425          | Pinegate 80055501425",
        "Pinegate8005550142            | Pinegate8005550142",
        "Pinegate 8005550142 Larkspur  | Pinegate 8005550142 Larkspur"
    })
    void dropsATrailingPhoneNumber(String input, String expected) {
        check(input, expected);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "DELLWOOD DRUG #3318           | Dellwood Drug",
        "Dellwood Drug#3318            | Dellwood Drug",
        "Dellwood Drug #3318 Brambleton | Dellwood Drug #3318 Brambleton",
        "Dellwood Drug # 3318          | Dellwood Drug # 3318",
        "Dellwood Drug 3318            | Dellwood Drug 3318"
    })
    void dropsATrailingStoreNumber(String input, String expected) {
        check(input, expected);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "WILLOW KETTLE CAFE BRAMBLETON OH | Willow Kettle Cafe Brambleton",
        "Fernway* Membership Larkspur CA  | Fernway* Membership Larkspur",
        "Harbor Outfitters Dover De       | Harbor Outfitters Dover De",
        "HARBOR OUTFITTERS ZO             | Harbor Outfitters Zo",
        "SKYLARK AIR US                   | Skylark Air Us",
        "HARBOROH                         | Harboroh"
    })
    void dropsATrailingTwoLetterState(String input, String expected) {
        check(input, expected);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "HEARTHSTONE MUTUAL DES:debitpmt ID:#771203388 INDN:Jordan Q Sample CO ID:F900112233 PPD | Hearthstone Mutual",
        "NORTHWIND LABS DES:PAYROLL ID:604411 INDN:Jordan Q Sample CO ID:1900220033 PPD | Northwind Labs",
        "Northwind Labs DES:                    | Northwind Labs",
        "NORTHWIND DESIGN                       | Northwind Design"
    })
    void keepsTheNameBeforeTheAchDetail(String input, String expected) {
        check(input, expected);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "HARBOR OUTFITTERS        | Harbor Outfitters",
        "LARK'S DINER             | Lark's Diner",
        "LARK’S DINER             | Lark’s Diner",
        "OBO-SOKE MARKET          | Obo-Soke Market",
        "PINEGATE.COM             | Pinegate.com",
        "ROUTE 3RD & MAIN         | Route 3rd & Main",
        "CRAFTLY.COM*LUMENBEADS   | Craftly.com*Lumenbeads",
        "ÉCLAIR MAISON            | Éclair Maison",
        "A B C                    | A B C",
        "Harbor OUTFITTERS        | Harbor OUTFITTERS",
        "1041                     | 1041"
    })
    void turnsAllCapsIntoTitleCase(String input, String expected) {
        check(input, expected);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "TKX                      | TKX",
        "TKX HARBOR STORE         | TKX Harbor Store",
        "HARBOR TKX #12           | Harbor TKX",
        "PINEGATE LLC             | Pinegate LLC",
        "FERNWAY USA              | Fernway USA",
        "LARKSPUR ATM WITHDRAWAL  | Larkspur ATM Withdrawal",
        "IRS UPS AAA              | IRS UPS AAA",
        "USAGE UPSIDE             | Usage Upside",
        "SKYLARK GYM              | Skylark Gym",
        "TKX'S                    | TKX's",
        "TKX-USA.COM              | TKX-USA.com",
        "4TKX 3RD                 | 4tkx 3rd",
        "Tkx Store                | Tkx Store"
    })
    void anAcronymKeepsItsCapitals(String input, String expected) {
        check(input, expected);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "PINEGATE, INC. 8005550142 NJ null XXXXXXXXXXXX9030  | Pinegate, Inc.",
        "SQ *DELLWOOD DRUG #3318 800-555-0142 OH             | Dellwood Drug",
        "TST*  MOSSY   OAK #12 NJ                            | Mossy Oak",
        "DRIVE IN OR                                         | Drive In",
        "Drive IN OR                                         | Drive"
    })
    void theStepsWorkTogetherAndRepeatUntilNothingChanges(String input, String expected) {
        check(input, expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"OH", "#3318", "8005550142", "SQ *", "SP ", " DES:PAYROLL", "null XXXXXXXXXXXX4417",
            "TST*#1"})
    void aStepThatWouldLeaveNothingIsSkipped(String input) {
        String out = normalizer.normalize(input);
        assertFalse(out.isBlank(), input);
        assertEquals(out, normalizer.normalize(out));
        assertTrue(out.length() <= input.length());
    }

    @Test
    void blankTextIsReturnedAsItIs() {
        assertEquals("", normalizer.normalize(""));
        assertEquals("  ", normalizer.normalize("  "));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Craftly", "Dellwood Drug", "Tessel Official Store", "Gold Annual Subscription",
            "Lark’s Diner", "Orchard", "Payment", "UvoGari", "H&M"})
    void aCleanMerchantSuchAsRobinhoodsPassesThrough(String merchant) {
        check(merchant, merchant);
    }

    /**
     * Messages carry counts only, never sample text. Robinhood's merchant is mostly clean and then passes through;
     * the few it gives in capitals get Title Case like any other text, and nothing else about them changes.
     */
    @Test
    void overEverySampleItIsIdempotentNeverEmptyAndNeverLonger() {
        int texts = 0;
        int robinhoodMerchants = 0;
        int robinhoodRecased = 0;
        for (SourceFormat format : Formats.all()) {
            for (Sample sample : Samples.of(format.id())) {
                for (Observation o : format.parse(sample.bytes()).observations()) {
                    for (String text : List.of(o.description(), o.merchantHint())) {
                        if (text.isBlank()) {
                            continue;
                        }
                        String once = normalizer.normalize(text);
                        assertTrue(once.equals(normalizer.normalize(once)), "not idempotent in " + format.id());
                        assertFalse(once.isBlank(), "blank in " + format.id());
                        assertTrue(once.length() <= text.length(), "longer in " + format.id());
                        texts++;
                    }
                    if (format.id().equals(RobinhoodCardCsv.ID)) {
                        String hint = o.merchantHint();
                        String shown = normalizer.normalize(hint);
                        robinhoodMerchants++;
                        if (!shown.equals(hint)) {
                            assertTrue(shown.equalsIgnoreCase(hint), "a Robinhood merchant lost text");
                            assertTrue(hint.chars().noneMatch(Character::isLowerCase),
                                    "a mixed-case Robinhood merchant changed");
                            robinhoodRecased++;
                        }
                    }
                }
            }
        }
        assertEquals(List.of(11538, 3285, 134), List.of(texts, robinhoodMerchants, robinhoodRecased));
    }
}
