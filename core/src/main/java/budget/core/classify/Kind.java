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

/**
 * What a transaction is (03 §5.5): every transaction has exactly one kind, decided here from its
 * classification, the kind of its category and its sign. Spending is the spends less the refunds, and the
 * bank side of a card payment where the view rule says so (03 §5.2); nothing else counts.
 */
public enum Kind {
    SPEND(true),
    REFUND(true),
    CARD_PAYMENT(false),
    TRANSFER(false),
    EXCLUDED(false),
    MONEY_IN(false);

    private final boolean spending;

    Kind(boolean spending) {
        this.spending = spending;
    }

    /** Whether its amount is part of spending in every view. A card payment is by the view rule. */
    public boolean spending() {
        return spending;
    }

    /**
     * {@code category} is the kind of the transaction's category, null without one; {@code excluded} says it
     * has a reason for exclusion, which whatever its category makes it excluded; {@code credit} says its
     * amount is above zero.
     */
    public static Kind of(Classification.Source source, CategoryKind category, boolean excluded, boolean credit) {
        if (source == Classification.Source.PAYMENT) {
            return CARD_PAYMENT;
        }
        if (excluded) {
            return EXCLUDED;
        }
        if (category == CategoryKind.TRANSFER) {
            return TRANSFER;
        }
        if (source == Classification.Source.MONEY_IN) {
            return MONEY_IN;
        }
        return credit ? REFUND : SPEND;
    }
}
