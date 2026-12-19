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
import budget.core.ingest.Observation;
import budget.core.ingest.SourceFormat;
import budget.core.ingest.formats.Formats;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Every example is invented. */
class MaskTest {
    @ParameterizedTest
    @CsvSource(delimiter = '|', ignoreLeadingAndTrailingWhitespace = false, value = {
        // A run of letters and digits that holds a digit goes whole, wherever the digit is.
        "0042 WILLOW KETTLE|# WILLOW KETTLE",
        "WILLOW KETTLE 0042|WILLOW KETTLE #",
        "WILLOW 0042 KETTLE|WILLOW # KETTLE",
        "A12BC|#",
        "12ABC DEF34 G5H|# # #",
        "TKX HARBOR STORE X0042Y LARKSPUR OH|TKX HARBOR STORE # LARKSPUR OH",
        // Punctuation and spaces end a run.
        "7-ELEVEN 00123|#-ELEVEN #",
        "CRAFTLY.COM*LUMENBEADS 800-555-0142|CRAFTLY.COM*LUMENBEADS #-#-#",
        "WILLOW KETTLE #12 LARKSPUR|WILLOW KETTLE ## LARKSPUR",
        "Fernway Books null XXXXXXXXXXXX4417|Fernway Books null #",
        "CAFÉ 12É ٣٤ ²|CAFÉ # # #",
        // Names stay: a person's, a company's, an address, in whatever field the bank puts them.
        "PINEGATE MILLS DES:PAYROLL ID:99812 INDN:Dana Example CO ID:5550142 PPD"
                + "|PINEGATE MILLS DES:PAYROLL ID:# INDN:Dana Example CO ID:# PPD",
        "WIRE TYPE:WIRE OUT DATE:260312 TRN:2026031200123456 BNF:DANA Q EXAMPLE ID:000123 BNF BK:FERNWAY BANK"
                + "|WIRE TYPE:WIRE OUT DATE:# TRN:# BNF:DANA Q EXAMPLE ID:# BNF BK:FERNWAY BANK",
        "Zelle payment to Dana Example for \"harbor trip\"; Conf# a1b2c3d4e"
                + "|Zelle payment to Dana Example for \"harbor trip\"; Conf# #",
        "DANA EXAMPLE dana.example@fernway.example LARKSPUR OH|DANA EXAMPLE dana.example@fernway.example LARKSPUR OH",
        "HARBOR dana42+shop@fern12.example 0042|HARBOR #+shop@#.example #",
        // The mark itself, and text without a digit, are unchanged.
        "WILLOW KETTLE # LARKSPUR ##|WILLOW KETTLE # LARKSPUR ##",
        "WILLOW KETTLE CAFE LARKSPUR OH|WILLOW KETTLE CAFE LARKSPUR OH",
        "SQ *MOSSY OAK BAKERY|SQ *MOSSY OAK BAKERY",
        "|",
    })
    void aRunWithADigitIsTheMarkAndNothingElseChangesAndAMaskedTextStaysAsItIs(String text, String masked) {
        text = text == null ? "" : text;
        masked = masked == null ? "" : masked;
        assertEquals(masked, Mask.of(text), text);
        assertEquals(masked, Mask.of(masked), "masked again: " + text);
        assertFalse(Mask.holdsDigit(masked), text);
        assertEquals(Mask.holdsDigit(text), !masked.equals(text), text);
        assertEquals(masked.contains("#"), Mask.holdsMark(masked), text);
    }

    /** The samples are invented, and have the shapes of the four sources' texts. */
    @Test
    void noMaskedTextOfTheSamplesHoldsADigitAndWhatHeldNoneIsAsItWas() {
        Set<String> texts = new TreeSet<>();
        for (SourceFormat format : Formats.all()) {
            for (Samples.Sample sample : Samples.of(format.id())) {
                for (Observation o : format.parse(sample.bytes()).observations()) {
                    texts.addAll(List.of(o.description(), o.merchantHint()));
                }
            }
        }
        assertEquals(List.of(), texts.stream().map(Mask::of).filter(Mask::holdsDigit).toList());
        assertEquals(List.of(), texts.stream().filter(t -> !Mask.holdsDigit(t) && !Mask.of(t).equals(t)).toList());
        // What the mask takes is digits, and the letters that are in one run with them.
        assertEquals(List.of(), texts.stream().filter(t -> !Mask.of(t).replace(Mask.DIGITS, "")
                .equals(t.replaceAll("[\\p{L}\\p{N}]*\\p{N}[\\p{L}\\p{N}]*", "").replace(Mask.DIGITS, ""))).toList());
        long digits = texts.stream().filter(Mask::holdsDigit).count();
        assertTrue(texts.size() > 1000 && digits > 500, texts.size() + " texts, " + digits + " with a digit");
    }
}
