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

import static budget.core.classify.PatternsTest.member;
import static budget.core.classify.PatternsTest.patterns;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.classify.Patterns.Member;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Every example is invented: no line here names a real company. */
class StructuralCategoryTest {
    private static final String ACH = " ID:99812 INDN:Dana Example CO ID:5550142 PPD";

    /** What is suggested for a pattern of that description on the 15th of two months, each of {@code cents}. */
    private static Optional<String> twoMonths(String description, long cents) {
        return suggested(member("a", "2026-01-15", cents, description), member("b", "2026-02-15", cents, description));
    }

    /** What is suggested for the one pattern that the members, which have one key, are. */
    private static Optional<String> suggested(Member... members) {
        List<Patterns.Pattern> one = patterns(members);
        assertEquals(1, one.size());
        return StructuralCategory.of(one.getFirst());
    }

    @Test
    void aTaxPaymentToTheTreasuryIsTaxes() {
        for (String type : StructuralCategory.TAX_TYPES) {
            assertEquals(Optional.of(StructuralCategory.TAXES), suggested(member("a", "2026-04-20", -80_000,
                    StructuralCategory.TREASURY + " TREAS 310 DES:" + type + ACH)), type);
            assertEquals(Optional.of(StructuralCategory.TAXES), suggested(member("a", "2026-04-20", -80_000,
                    StructuralCategory.TREASURY + " DES:" + type.toLowerCase(Locale.ROOT) + ACH)), type);
            assertEquals(Optional.empty(), suggested(member("a", "2026-04-20", -80_000, "PINEGATE DES:" + type + ACH)),
                    type + " to someone else");
        }
        assertEquals(Optional.empty(), suggested(member("a", "2026-04-20", -80_000,
                StructuralCategory.TREASURY + " TREAS 310 DES:SOMETHING" + ACH)));
        assertEquals(Optional.empty(), suggested(member("a", "2026-04-20", -80_000,
                "F" + StructuralCategory.TREASURY + "T DES:" + StructuralCategory.TAX_TYPES.getFirst() + ACH)));
    }

    @Test
    void aTransferWordInTheTypeOrTheTextIsATransferEitherWayButNotItsFee() {
        for (String word : StructuralCategory.TRANSFER_WORDS) {
            for (long cents : List.of(50_000L, -50_000L)) {
                assertEquals(Optional.of(StructuralCategory.TRANSFERS),
                        suggested(member("a", "2026-01-31", cents, "FERNWAY BROKERAGE DES:" + word + ACH)), word);
                assertEquals(Optional.of(StructuralCategory.TRANSFERS),
                        suggested(member("a", "2026-01-31", cents,
                                "Online " + word.toLowerCase(Locale.ROOT) + " to SAV 4417")),
                        word);
            }
            assertEquals(Optional.empty(), suggested(member("a", "2026-01-31", -50_000, "PRE" + word + "RED 12")),
                    word);
            for (String fee : StructuralCategory.FEE_WORDS) {
                assertEquals(Optional.empty(), suggested(member("a", "2026-01-31", -3_000, "Wire " + word + " " + fee)),
                        word);
            }
        }
    }

    @Test
    void aPatternIsWhatAllOfItsTransactionsAre() {
        String tax = StructuralCategory.TREASURY + " DES:" + StructuralCategory.TAX_TYPES.getFirst() + ACH;
        String other = StructuralCategory.TREASURY + " DES:SOMETHING" + ACH;
        assertEquals(Optional.of(StructuralCategory.TAXES),
                suggested(member("a", "2026-04-20", -80_000, tax), member("b", "2026-06-15", -20_000, tax)));
        assertEquals(Optional.empty(),
                suggested(member("a", "2026-04-20", -80_000, tax), member("b", "2026-06-15", -20_000, other)),
                "one key, and only one of the two is a tax payment");
    }

    @Test
    void nothingElseHasASuggestion() {
        assertEquals(Optional.empty(), twoMonths("WILLOW KETTLE 0042 LARKSPUR OH", -1_250));
        assertEquals(Optional.empty(), twoMonths("PINEGATE MILLS DES:EXPENSE RE" + ACH, 4_120));
        assertEquals(Optional.empty(), twoMonths("PINEGATE MILLS DES:PAYROLL" + ACH, 250_000), "pay is in no pattern");
        assertEquals(Optional.empty(), twoMonths("INTEREST CHARGED", -12));
        assertEquals(Optional.empty(), suggested(member("a", "2026-01-31", -100, " ")));
    }

    @Test
    void everySuggestionIsADefaultCategory() {
        List<String> defaults = DefaultCategories.list().stream().map(CategorySpec::name).toList();
        assertTrue(defaults.containsAll(List.of(StructuralCategory.TAXES, StructuralCategory.TRANSFERS)));
    }
}
