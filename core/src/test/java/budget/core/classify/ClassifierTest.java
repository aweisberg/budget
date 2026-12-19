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

import static budget.core.classify.RuleEngineTest.description;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.classify.Classification.Source;
import budget.core.model.AccountType;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The precedence of 03 §2, for category and merchant separately, and money in (03 §5.5). */
class ClassifierTest {
    static final long GROCERIES = 10;
    static final long DINING = 20;
    static final long REIMBURSED = 30;
    static final long POINTS = 31;
    static final Reasons REASONS = new Reasons(Set.of(REIMBURSED, POINTS));
    static final Rule DINING_RULE = new Rule(7, 1, true,
            new RuleSpec(List.of(description("kettle")), DINING, "Willow Kettle Café", null), RuleEngineTest.AT);
    static final Rule CATEGORY_ONLY = new Rule(8, 1, true,
            new RuleSpec(List.of(description("kettle")), DINING, null, null), RuleEngineTest.AT);
    static final Rule MERCHANT_ONLY = new Rule(9, 1, true,
            new RuleSpec(List.of(description("kettle")), null, "Willow Kettle Café", null), RuleEngineTest.AT);

    /** No rule and no reason. */
    private static final Classifier PLAIN = classifier(List.of());

    private static Classifier classifier(List<Rule> rules) {
        return new Classifier(new RuleEngine(rules, REASONS), new MerchantNormalizer());
    }

    private static Classification classify(List<Rule> rules, Long manualCategory, String manualMerchant) {
        return classifier(rules).classify(ConditionTest.CHARGE, AccountType.CREDIT_CARD,
                new Manual(manualCategory, null, manualMerchant));
    }

    @Test
    void withoutRuleOrDecisionThereIsNoCategoryAndTheNormalisedHint() {
        assertEquals(new Classification(null, "Willow Kettle", Source.NONE, null), classify(List.of(), null, null));
        assertEquals(new Classification(null, "Corner Shop", Source.NONE, null),
                PLAIN.classify(
                        new TxnFacts("CORNER SHOP 8005550142 NJ", "CORNER SHOP 8005550142 NJ", "citi-card", -500),
                        AccountType.CREDIT_CARD, Manual.NONE));
    }

    @Test
    void aSourceWithoutAHintIsNamedFromItsDescription() {
        assertEquals("Lantern Parking", PLAIN
                .classify(new TxnFacts("LANTERN PARKING", "", "chk", -500), AccountType.CHECKING, Manual.NONE)
                .merchant());
    }

    @Test
    void aRuleSetsCategoryAndMerchant() {
        assertEquals(new Classification(DINING, "Willow Kettle Café", Source.RULE, 7L),
                classify(List.of(DINING_RULE), null, null));
        assertEquals(new Classification(DINING, "Willow Kettle", Source.RULE, 8L),
                classify(List.of(CATEGORY_ONLY), null, null));
    }

    @Test
    void aMerchantOnlyRuleNamesTheMerchantAndLeavesTheCategoryNone() {
        assertEquals(new Classification(null, "Willow Kettle Café", Source.NONE, 9L),
                classify(List.of(MERCHANT_ONLY), null, null));
        assertEquals(new Classification(GROCERIES, "Willow Kettle Café", Source.MANUAL, 9L),
                classify(List.of(MERCHANT_ONLY), GROCERIES, null));
        assertEquals(new Classification(null, "The Kettle", Source.NONE, 9L),
                classify(List.of(MERCHANT_ONLY), null, "The Kettle"));
    }

    @Test
    void categoryAndMerchantComeFromTheFirstRuleThatSetsEach() {
        Classification split = new Classification(DINING, "Willow Kettle Café", Source.RULE, 8L);
        assertEquals(split, classify(List.of(MERCHANT_ONLY, CATEGORY_ONLY), null, null));
        assertEquals(split, classify(List.of(CATEGORY_ONLY, MERCHANT_ONLY), null, null));

        Rule groceries = new Rule(5, 1, true, new RuleSpec(List.of(description("willow")), GROCERIES, "Willow",
                null), RuleEngineTest.AT);
        assertEquals(new Classification(DINING, "Willow", Source.RULE, 8L),
                classify(List.of(CATEGORY_ONLY, groceries, MERCHANT_ONLY), null, null));
        assertEquals(new Classification(GROCERIES, "Willow Kettle Café", Source.RULE, 5L),
                classify(List.of(MERCHANT_ONLY, groceries, CATEGORY_ONLY), null, null));
        assertEquals(new Classification(GROCERIES, "Willow", Source.RULE, 5L),
                classify(List.of(groceries, MERCHANT_ONLY, CATEGORY_ONLY), null, null));
    }

    @Test
    void underAManualCategoryTheRuleIdIsTheCategoryRuleItOverrides() {
        assertEquals(new Classification(GROCERIES, "Willow Kettle Café", Source.MANUAL, 8L),
                classify(List.of(MERCHANT_ONLY, CATEGORY_ONLY), GROCERIES, null));
    }

    @Test
    void aManualCategoryBeatsTheRulesAndKeepsItsMerchant() {
        assertEquals(new Classification(GROCERIES, "Willow Kettle Café", Source.MANUAL, 7L),
                classify(List.of(DINING_RULE), GROCERIES, null));
        assertEquals(new Classification(GROCERIES, "Willow Kettle", Source.MANUAL, null),
                classify(List.of(), GROCERIES, null));
    }

    @Test
    void aManualMerchantBeatsTheRulesAndKeepsItsCategory() {
        assertEquals(new Classification(DINING, "The Kettle", Source.RULE, 7L),
                classify(List.of(DINING_RULE), null, "The Kettle"));
        assertEquals(new Classification(null, "The Kettle", Source.NONE, null),
                classify(List.of(), null, "The Kettle"));
        assertEquals(new Classification(GROCERIES, "The Kettle", Source.MANUAL, 7L),
                classify(List.of(DINING_RULE), GROCERIES, "The Kettle"));
    }

    /** A side of a card payment that pays the account {@code card}, under {@code rules}. */
    private static Classification payment(List<Rule> rules, Long manualCategory, String manualMerchant) {
        RuleEngine engine = new RuleEngine(rules, REASONS);
        return new Classifier(engine, new MerchantNormalizer()).classify(ConditionTest.CHARGE,
                AccountType.CREDIT_CARD, engine.match(ConditionTest.CHARGE),
                new Manual(manualCategory, null, manualMerchant), "card");
    }

    @Test
    void aCardPaymentHasNoCategoryWhateverTheRulesSayAndIsNamedAsAnythingElseIs() {
        assertEquals(new Classification(null, null, "Willow Kettle", Source.PAYMENT, null, "card"),
                payment(List.of(), null, null));
        assertEquals(new Classification(null, null, "Willow Kettle Café", Source.PAYMENT, 7L, "card"),
                payment(List.of(DINING_RULE), null, null));
        assertEquals(new Classification(null, null, "Willow Kettle Café", Source.PAYMENT, 8L, "card"),
                payment(List.of(MERCHANT_ONLY, CATEGORY_ONLY), null, null));
        assertEquals(new Classification(null, null, "The Kettle", Source.PAYMENT, 7L, "card"),
                payment(List.of(DINING_RULE), null, "The Kettle"));
    }

    @Test
    void aManualCategoryBeatsACardPayment() {
        assertEquals(new Classification(GROCERIES, "Willow Kettle Café", Source.MANUAL, 7L),
                payment(List.of(DINING_RULE), GROCERIES, null));
    }

    @Test
    void onlyACardPaymentNamesTheCardItPaysAndItHasNoCategory() {
        assertTrue(new Classification(null, null, "Willow Kettle", Source.PAYMENT, null, "card").payment());
        assertFalse(new Classification(null, "Willow Kettle", Source.NONE, null).payment());
        assertThrows(IllegalArgumentException.class,
                () -> new Classification(null, "Willow Kettle", Source.PAYMENT, null));
        assertThrows(IllegalArgumentException.class,
                () -> new Classification(DINING, null, "Willow Kettle", Source.RULE, 7L, "card"));
        assertThrows(IllegalArgumentException.class,
                () -> new Classification(DINING, null, "Willow Kettle", Source.PAYMENT, 7L, "card"));
    }

    static final Rule EXCLUDING = new Rule(4, 1, true,
            new RuleSpec(List.of(description("willow")), REIMBURSED, null, null), RuleEngineTest.AT);

    private static Classification decided(List<Rule> rules, Long manualCategory, Long manualReason) {
        return classifier(rules).classify(ConditionTest.CHARGE, AccountType.CREDIT_CARD,
                new Manual(manualCategory, manualReason, null));
    }

    @Test
    void aRuleThatExcludesGivesTheReasonAndALaterRuleTheCategory() {
        Classification both = new Classification(DINING, REIMBURSED, "Willow Kettle", Source.RULE, 8L, null);
        assertEquals(both, classify(List.of(EXCLUDING, CATEGORY_ONLY), null, null));
        assertEquals(both, classify(List.of(CATEGORY_ONLY, EXCLUDING), null, null));
        assertEquals(new Classification(null, REIMBURSED, "Willow Kettle", Source.NONE, 4L, null),
                classify(List.of(EXCLUDING), null, null), "excluded with no category, and the rule that excludes");
        assertEquals(new Classification(null, REIMBURSED, "Willow Kettle Café", Source.NONE, 4L, null),
                classify(List.of(MERCHANT_ONLY, EXCLUDING), null, null));
        assertTrue(both.excluded());
        assertFalse(classify(List.of(CATEGORY_ONLY), null, null).excluded());
        assertEquals(List.of(REIMBURSED, DINING), List.of(both.countedId(),
                classify(List.of(CATEGORY_ONLY), null, null).countedId()), "a report counts it under its reason");
        assertNull(classify(List.of(), null, null).countedId());
    }

    @Test
    void aDecisionGivesTheReasonBesideItsCategoryOrTheRules() {
        assertEquals(new Classification(GROCERIES, POINTS, "Willow Kettle", Source.MANUAL, 8L, null),
                decided(List.of(CATEGORY_ONLY), GROCERIES, POINTS), "a category and a reason by hand");
        assertEquals(new Classification(DINING, POINTS, "Willow Kettle", Source.RULE, 8L, null),
                decided(List.of(CATEGORY_ONLY), null, POINTS), "the reason by hand and the category by rule");
        assertEquals(new Classification(null, POINTS, "Willow Kettle", Source.NONE, null, null),
                decided(List.of(), null, POINTS));
        assertEquals(new Classification(DINING, POINTS, "Willow Kettle", Source.RULE, 8L, null),
                decided(List.of(EXCLUDING, CATEGORY_ONLY), null, POINTS), "the decision's reason, not the rule's");
    }

    /** As before the reason had a field of its own: giving a category by hand counts what a rule excludes. */
    @Test
    void aCategoryByHandWinsOverARuleThatExcludes() {
        assertEquals(new Classification(GROCERIES, "Willow Kettle", Source.MANUAL, 4L),
                decided(List.of(EXCLUDING), GROCERIES, null));
        assertEquals(new Classification(GROCERIES, "Willow Kettle", Source.MANUAL, 8L),
                decided(List.of(EXCLUDING, CATEGORY_ONLY), GROCERIES, null));
        assertEquals(new Classification(null, REIMBURSED, "The Kettle", Source.NONE, 4L, null),
                classify(List.of(EXCLUDING), null, "The Kettle"), "a name by hand decides nothing else");
    }

    @Test
    void aDecisionIsReadByTheKindOfWhatItNames() {
        assertEquals(new Manual(GROCERIES, POINTS, "Shop"), REASONS.read(GROCERIES, POINTS, "Shop"));
        assertEquals(new Manual(null, REIMBURSED, null), REASONS.read(REIMBURSED, null, null),
                "a reason given as the category");
        assertEquals(new Manual(null, POINTS, null), REASONS.read(REIMBURSED, POINTS, null));
        assertEquals(new Manual(GROCERIES, null, null), REASONS.read(GROCERIES, DINING, null),
                "a category that is no reason any more excludes nothing");
        assertEquals(Manual.NONE, REASONS.read(null, null, null));
        assertEquals(new Manual(REIMBURSED, null, null), Reasons.NONE.read(REIMBURSED, null, null));
        assertEquals(List.of(true, true, false, false), List.of(new Manual(GROCERIES, null, null).decides(),
                new Manual(null, POINTS, null).decides(), new Manual(null, null, "Shop").decides(),
                Manual.NONE.decides()));
        assertEquals(REASONS, Reasons.among(List.of(
                InventedCategory.of(REIMBURSED, "Reimbursed", CategoryKind.EXCLUDED),
                InventedCategory.of(POINTS, "Points", CategoryKind.EXCLUDED),
                InventedCategory.of(DINING, "Dining Out", CategoryKind.EXPENSE),
                InventedCategory.of(40, "Account Transfers", CategoryKind.TRANSFER))));
    }

    /** A transaction of {@code cents} whose description holds "kettle", on an account of that type. */
    private static Classification on(AccountType account, long cents, List<Rule> rules, Manual manual,
            String paidAccount) {
        RuleEngine engine = new RuleEngine(rules, REASONS);
        TxnFacts facts = new TxnFacts("WILLOW KETTLE DES:PAYROLL", "WILLOW KETTLE", "acct", cents);
        return new Classifier(engine, new MerchantNormalizer()).classify(facts, account, engine.match(facts), manual,
                paidAccount);
    }


    @Test
    void aCreditThatNothingGivesACategoryIsMoneyInOnAnyAccountButACard() {
        for (AccountType account : AccountType.values()) {
            boolean card = account == AccountType.CREDIT_CARD;
            assertEquals(new Classification(null, "Willow Kettle", card ? Source.NONE : Source.MONEY_IN, null),
                    on(account, 250_000, List.of(), Manual.NONE, null), account.toString());
            assertEquals(new Classification(null, "Willow Kettle", card ? Source.NONE : Source.MONEY_IN, null),
                    on(account, 1, List.of(), Manual.NONE, null), account + ", a cent");
            assertEquals(Source.NONE, on(account, -250_000, List.of(), Manual.NONE, null).source(),
                    account + ", a debit");
            assertEquals(Source.NONE, on(account, 0, List.of(), Manual.NONE, null).source(), account + ", nothing");
        }
    }

    @Test
    void aDecisionAPaymentAndARulesCategoryEachBeatMoneyInAndARulesNameDoesNot() {
        assertEquals(new Classification(GROCERIES, "Willow Kettle", Source.MANUAL, null),
                on(AccountType.CHECKING, 250_000, List.of(), new Manual(GROCERIES, null, null), null));
        assertEquals(new Classification(null, null, "Willow Kettle", Source.PAYMENT, null, "card"),
                on(AccountType.CHECKING, 250_000, List.of(), Manual.NONE, "card"),
                "the bank side of a reversed payment");
        assertEquals(new Classification(DINING, "Willow Kettle", Source.RULE, 8L),
                on(AccountType.CHECKING, 250_000, List.of(CATEGORY_ONLY), Manual.NONE, null));
        assertEquals(new Classification(null, "Willow Kettle Café", Source.MONEY_IN, 9L),
                on(AccountType.CHECKING, 250_000, List.of(MERCHANT_ONLY), Manual.NONE, null));
        assertTrue(new Classification(null, "Willow Kettle", Source.MONEY_IN, null).moneyIn());
        assertFalse(new Classification(null, "Willow Kettle", Source.NONE, null).moneyIn());
        assertThrows(IllegalArgumentException.class,
                () -> new Classification(DINING, "Willow Kettle", Source.MONEY_IN, 8L));
    }

    @Test
    void neitherACardPaymentNorMoneyInIsExcluded() {
        assertEquals(new Classification(null, null, "Willow Kettle", Source.PAYMENT, 4L, "card"),
                on(AccountType.CHECKING, -250_000, List.of(EXCLUDING), Manual.NONE, "card"),
                "a rule that excludes is not asked about a payment");
        assertEquals(new Classification(null, REIMBURSED, "Willow Kettle", Source.NONE, 4L, null),
                on(AccountType.CHECKING, 250_000, List.of(EXCLUDING), Manual.NONE, null),
                "an excluded credit is uncategorised, not money in");
        Manual reason = new Manual(null, POINTS, null);
        assertEquals(new Classification(null, POINTS, "Willow Kettle", Source.NONE, null, null),
                on(AccountType.CHECKING, 250_000, List.of(), reason, null));
        assertEquals(new Classification(null, POINTS, "Willow Kettle", Source.NONE, null, null),
                on(AccountType.CHECKING, -250_000, List.of(), reason, "card"),
                "pairing never gives a decided transaction a card; were it to, the decision would win");
        assertThrows(IllegalArgumentException.class,
                () -> new Classification(null, POINTS, "Willow Kettle", Source.PAYMENT, null, "card"));
        assertThrows(IllegalArgumentException.class,
                () -> new Classification(null, POINTS, "Willow Kettle", Source.MONEY_IN, null, null));
    }
}
