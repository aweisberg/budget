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

import java.util.Objects;

/**
 * A transaction's category, the reason it is excluded for and its display merchant, and where the category
 * came from (03 §2); a {@code txn_class} row.
 *
 * <p>{@code source} describes the category only: {@code MANUAL} when the current manual decision sets it, else
 * {@code PAYMENT} for a side of a card payment (03 §5), which has no category, else {@code RULE} when a rule
 * sets it, else {@code MONEY_IN} for money that comes in and counts for nothing (03 §5.5), which has no
 * category either, else {@code NONE}; the last two also when a rule names the merchant. So a transaction is
 * uncategorised exactly when its source is {@code NONE}. {@code ruleId} is the first matching rule that sets a
 * category, which under {@code MANUAL} is the rule the decision overrides and under {@code PAYMENT} the rule
 * that is not asked; when no matching rule sets a category it is the first matching rule that sets a merchant
 * name, else null. {@code paidAccount} is the card a payment pays, on both of its sides, and null for
 * anything else.
 *
 * <p>{@code excludedId} is the reason an excluded transaction is excluded for, a category of kind
 * {@code excluded}, and null for one that is not excluded. It is beside the category: an excluded transaction
 * keeps its category, and may have none. Neither a card payment nor money in is excluded; a credit that is
 * excluded and has no category is uncategorised, not money in. Where no rule sets a category, {@code ruleId}
 * is the first matching rule that excludes before it is one that names the merchant.
 */
public record Classification(Long categoryId, Long excludedId, String merchant, Source source, Long ruleId,
        String paidAccount) {
    public enum Source { MANUAL, PAYMENT, RULE, MONEY_IN, NONE }

    public Classification {
        Objects.requireNonNull(merchant, "merchant");
        Objects.requireNonNull(source, "source");
        if ((source == Source.PAYMENT) != (paidAccount != null)) {
            throw new IllegalArgumentException("a card payment, and nothing else, names the card it pays");
        }
        if ((source == Source.PAYMENT || source == Source.MONEY_IN) && categoryId != null) {
            throw new IllegalArgumentException("a card payment has no category, and neither has money in");
        }
        if ((source == Source.PAYMENT || source == Source.MONEY_IN) && excludedId != null) {
            throw new IllegalArgumentException("a card payment is not excluded, and neither is money in");
        }
    }

    /** One that is no card payment and is not excluded. */
    public Classification(Long categoryId, String merchant, Source source, Long ruleId) {
        this(categoryId, null, merchant, source, ruleId, null);
    }

    /** Whether it is excluded: listed in its category and counted for nothing (03 §5.5). */
    public boolean excluded() {
        return excludedId != null;
    }

    /**
     * The category every report counts the transaction under, as the view {@code allocation} has it: its
     * reason when it is excluded, else its category.
     */
    public Long countedId() {
        return excludedId != null ? excludedId : categoryId;
    }

    /** Whether the transaction is a side of a card payment. */
    public boolean payment() {
        return source == Source.PAYMENT;
    }

    /** Whether it is money in that nothing gives a category (03 §5.5). */
    public boolean moneyIn() {
        return source == Source.MONEY_IN;
    }
}
