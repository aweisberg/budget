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

import budget.core.classify.Classification.Source;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The table of 03 §5.5, row by row and then every case there is. */
class KindTest {
    private static final List<CategoryKind> CATEGORIES = categories();

    /** No category, then each kind of one. */
    private static List<CategoryKind> categories() {
        List<CategoryKind> all = new ArrayList<>();
        all.add(null);
        all.addAll(List.of(CategoryKind.values()));
        return all;
    }

    @Test
    void theTableOfTheDesign() {
        assertEquals(Kind.CARD_PAYMENT, Kind.of(Source.PAYMENT, null, false, true), "the card side");
        assertEquals(Kind.CARD_PAYMENT, Kind.of(Source.PAYMENT, null, false, false), "the side that paid");
        assertEquals(Kind.TRANSFER, Kind.of(Source.RULE, CategoryKind.TRANSFER, false, false));
        assertEquals(Kind.TRANSFER, Kind.of(Source.MANUAL, CategoryKind.TRANSFER, false, true),
                "a transfer in, said so");
        assertEquals(Kind.EXCLUDED, Kind.of(Source.MANUAL, CategoryKind.EXPENSE, true, false), "it keeps its category");
        assertEquals(Kind.EXCLUDED, Kind.of(Source.RULE, CategoryKind.TRANSFER, true, false), "whatever the category");
        assertEquals(Kind.EXCLUDED, Kind.of(Source.NONE, null, true, true), "the reimbursement, with no category");
        assertEquals(Kind.MONEY_IN, Kind.of(Source.MONEY_IN, null, false, true), "a credit on checking");
        assertEquals(Kind.REFUND, Kind.of(Source.NONE, null, false, true), "a credit on a card");
        assertEquals(Kind.REFUND, Kind.of(Source.RULE, CategoryKind.EXPENSE, false, true));
        assertEquals(Kind.REFUND, Kind.of(Source.MANUAL, CategoryKind.EXPENSE, false, true), "a refund on checking");
        assertEquals(Kind.SPEND, Kind.of(Source.NONE, null, false, false));
        assertEquals(Kind.SPEND, Kind.of(Source.RULE, CategoryKind.EXPENSE, false, false));
        assertEquals(Kind.SPEND, Kind.of(Source.MANUAL, CategoryKind.EXPENSE, false, false));
    }

    @Test
    void onlyASpendAndARefundAreSpendingInEveryView() {
        assertEquals(List.of(Kind.SPEND, Kind.REFUND), List.of(Kind.values()).stream().filter(Kind::spending).toList());
    }

    /**
     * What the classifier can give: a category only from a decision or a rule, never one of kind excluded,
     * which is a reason, and a reason for anything but a card payment and money in.
     */
    @Test
    void everyCaseHasOneKindAndCountsExactlyWhenItIsUncategorisedOrAnExpenseAndNotExcludedAPaymentOrMoneyIn() {
        int cases = 0;
        for (Source source : Source.values()) {
            for (CategoryKind category : CATEGORIES) {
                boolean categorised = source == Source.MANUAL || source == Source.RULE;
                if (categorised != (category != null) || category == CategoryKind.EXCLUDED) {
                    continue;
                }
                for (boolean excluded : List.of(false, true)) {
                    if (excluded && (source == Source.PAYMENT || source == Source.MONEY_IN)) {
                        continue;
                    }
                    for (boolean credit : List.of(true, false)) {
                        String which = source + " " + category + " " + excluded + " " + credit;
                        Kind kind = Kind.of(source, category, excluded, credit);
                        boolean counts = !excluded && (source == Source.NONE || category == CategoryKind.EXPENSE);
                        assertEquals(counts, kind.spending(), which);
                        assertEquals(counts && credit, kind == Kind.REFUND, which);
                        assertEquals(excluded, kind == Kind.EXCLUDED, which);
                        cases++;
                    }
                }
            }
        }
        assertEquals(24, cases);
    }
}
