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

import budget.core.model.AccountType;

/**
 * The precedence of 03 §2, for category, exclusion and merchant separately. Category: the manual decision's,
 * else none for a side of a card payment, else that of the first matching rule that sets a category, else
 * none: and then a credit on an account that is no credit card is money in (03 §5.5), unless it is excluded.
 * Merchant: the manual decision's, else that of the first matching rule that sets a merchant name, else the
 * normalised merchant hint, or the normalised description for a source that gives no hint.
 *
 * <p>Exclusion: the reason of a manual decision that gives a category or a reason, which is none when it
 * gives a category alone: a decision on what the transaction counts as wins over the rules whole, so a
 * category given by hand includes again what a rule excludes. Else none for a side of a card payment, else
 * the reason of the first matching rule that excludes.
 */
public final class Classifier {
    private final RuleEngine engine;
    private final MerchantNormalizer normalizer;

    public Classifier(RuleEngine engine, MerchantNormalizer normalizer) {
        this.engine = engine;
        this.normalizer = normalizer;
    }

    /** A transaction that is no side of a card payment, on an account of type {@code account}. */
    public Classification classify(TxnFacts facts, AccountType account, Manual manual) {
        return classify(facts, account, engine.match(facts), manual, null);
    }

    /**
     * For a caller that already has the rules that apply. {@code paidAccount} is the card the transaction
     * pays as a side of a card payment (03 §5.1), null when it is none: a transaction whose decision
     * {@link Manual#decides} is none.
     */
    public Classification classify(TxnFacts facts, AccountType account, RuleEngine.Match match, Manual manual,
            String paidAccount) {
        String merchant = manual.merchant() != null ? manual.merchant()
                : match.merchant().map(r -> r.spec().merchantName()).orElseGet(() -> normalizer.normalize(
                        facts.merchantHint().isBlank() ? facts.description() : facts.merchantHint()));
        Long ruleId = match.category().or(match::excluded).or(match::merchant).map(Rule::id).orElse(null);
        if (paidAccount != null && !manual.decides()) {
            return new Classification(null, null, merchant, Classification.Source.PAYMENT, ruleId, paidAccount);
        }
        Long excludedId = manual.decides() ? manual.excludedId() : match.excludedId();
        Long categoryId = manual.categoryId() != null ? manual.categoryId()
                : match.category().map(r -> r.spec().categoryId()).orElse(null);
        Classification.Source source = manual.categoryId() != null ? Classification.Source.MANUAL
                : categoryId != null ? Classification.Source.RULE
                : excludedId == null && facts.amountCents() > 0 && account != AccountType.CREDIT_CARD
                        ? Classification.Source.MONEY_IN : Classification.Source.NONE;
        return new Classification(categoryId, excludedId, merchant, source, ruleId, null);
    }
}
