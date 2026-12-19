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
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.classify.Condition.TextMatch;
import budget.core.classify.Condition.TextOp;
import java.util.Optional;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Every example is invented. */
class MerchantKeyTest {
    private final MerchantNormalizer normalizer = new MerchantNormalizer();

    @ParameterizedTest
    @CsvSource(delimiter = '|', ignoreLeadingAndTrailingWhitespace = false, value = {
        "WILLOW KETTLE CAFE #12 LARKSPUR OH|willow|Willow",
        "Willow Kettle 0042|willow|Willow",
        "  HARBOR   OUTFITTERS|harbor|Harbor",
        "SQ *MOSSY OAK BAKERY|mossy|Mossy",
        "TST* THE QUILLFEATHER INN|the quillfeather|The Quillfeather",
        "TKX HARBOR STORE 0042|tkx harbor|TKX Harbor",
        "THE  QUILLFEATHER INN|the  quillfeather|The Quillfeather",
        "IN *IN HOUSE CAFE|in house|In House",
        "24 HOUR GYM 0042|24 hour|24 Hour",
        "LARKWAY *RIDE 12 LARKSPUR|larkway|Larkway",
        "CRAFTLY.COM*LUMENBEADS 8005550142|craftly.com|Craftly.com",
        "ZO *PEBBLEWORK VEND|zo *pebblework|Zo *Pebblework",
        "ZO*PEBBLEWORK VEND|zo*pebblework|Zo*Pebblework",
        "FERN*QUILL AND INK|fern|Fern",
        "*HARBOR OUTFITTERS|harbor|Harbor",
        "PINEGATE MILLS DES:PAYROLL ID:99812 INDN:Dana Example CO ID:5550142 PPD|pinegate|Pinegate",
        "IRS DES:USATAXPYMT ID:99812 INDN:Dana Example CO ID:5550142 PPD|irs|IRS",
        "Fernway Books null XXXXXXXXXXXX4417|fernway|Fernway",
        "ELM AVE, LARKSPUR OH|elm ave|Elm Ave",
        "MOSSY, OAK AND FERN|mossy|Mossy",
        "QUILL. LARKSPUR OH|quill|Quill",
        "-- LARKSPUR|larkspur|Larkspur",
        "OH|oh|Oh",
        "OH 12|oh 12|Oh 12",
        "1041|1041|1041",
        "MOSSY|mossy|Mossy"
    })
    void theKeyIsTheFirstWordsThatHoldFourLettersAsTheDescriptionHasThemAndTheRuleMatchesItsTransaction(
            String description, String key, String name) {
        MerchantKey found = MerchantKey.of(description, normalizer).orElseThrow();
        assertEquals(new MerchantKey(key, name), found);
        assertEquals(new TextMatch(Field.DESCRIPTION, TextOp.CONTAINS, key), found.condition());
        assertTrue(found.condition().compile().test(new TxnFacts(description, "", "checking", -100)),
                "the suggested rule matches the transaction it is made from");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  ", "\t"})
    void aDescriptionWithoutTextHasNoKey(String description) {
        assertEquals(Optional.empty(), MerchantKey.of(description, normalizer));
    }
}
