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

import static budget.core.Refusals.invalidRule;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import budget.core.classify.Condition.TextMatch;
import budget.core.classify.Condition.TextOp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class RuleEngineTest {
    static final Instant AT = Instant.parse("2026-12-07T12:00:00Z");

    static Rule rule(long id, int position, boolean enabled, Long categoryId, Condition... conditions) {
        return new Rule(id, position, enabled, new RuleSpec(List.of(conditions), categoryId, null, null), AT);
    }

    /** An enabled rule that only names the merchant. */
    static Rule naming(long id, int position, String merchantName, Condition... conditions) {
        return new Rule(id, position, true, new RuleSpec(List.of(conditions), null, merchantName, null), AT);
    }

    /** An enabled rule that sets both. */
    static Rule both(long id, int position, long categoryId, String merchantName, Condition... conditions) {
        return new Rule(id, position, true, new RuleSpec(List.of(conditions), categoryId, merchantName, null), AT);
    }

    static Condition description(String contains) {
        return new TextMatch(Field.DESCRIPTION, TextOp.CONTAINS, contains);
    }

    /** The id of the rule that sets the category. */
    private static Optional<Long> match(Rule... rules) {
        return new RuleEngine(List.of(rules), Reasons.NONE).match(ConditionTest.CHARGE).category().map(Rule::id);
    }

    /** The ids of the rules that set the category, the exclusion and the merchant name, where 30 is a reason. */
    private static List<Long> three(Rule... rules) {
        RuleEngine.Match m = new RuleEngine(List.of(rules), new Reasons(Set.of(30L))).match(ConditionTest.CHARGE);
        return List.of(m.category().map(Rule::id).orElse(0L), m.excluded().map(Rule::id).orElse(0L),
                m.merchant().map(Rule::id).orElse(0L));
    }

    /** The ids of the rule that sets the category and of the rule that sets the merchant name; 0 for none. */
    private static List<Long> both(Rule... rules) {
        RuleEngine.Match m = new RuleEngine(List.of(rules), Reasons.NONE).match(ConditionTest.CHARGE);
        return List.of(m.category().map(Rule::id).orElse(0L), m.merchant().map(Rule::id).orElse(0L));
    }

    @Test
    void theFirstMatchInTheOrderGivenWins() {
        Rule broad = rule(1, 2, true, 10L, description("willow"));
        Rule narrow = rule(2, 1, true, 20L, description("kettle cafe"));
        assertEquals(Optional.of(2L), match(narrow, broad));
        assertEquals(Optional.of(1L), match(broad, narrow));
    }

    @Test
    void aDisabledRuleIsSkipped() {
        Rule off = rule(1, 1, false, 10L, description("willow"));
        Rule on = rule(2, 2, true, 20L, description("willow"));
        assertEquals(Optional.of(2L), match(off, on));
        assertEquals(Optional.empty(), match(off));
    }

    @Test
    void allConditionsMustMatch() {
        Condition itsCard = new TextMatch(Field.ACCOUNT, TextOp.EQUALS, "citi-card");
        Condition another = new TextMatch(Field.ACCOUNT, TextOp.EQUALS, "apple-card");
        assertEquals(Optional.of(1L), match(rule(1, 1, true, 10L, description("willow"), itsCard)));
        assertEquals(Optional.empty(), match(rule(1, 1, true, 10L, description("willow"), another)));
        assertEquals(Optional.empty(), match(rule(1, 1, true, 10L, description("harbor"), itsCard)));
        assertEquals(Optional.empty(), match());
    }

    @Test
    void aNamingRuleDoesNotKeepALaterRuleFromSettingTheCategory() {
        Rule name = naming(1, 1, "Willow Kettle Café", description("kettle"));
        Rule category = rule(2, 2, true, 10L, description("willow"));
        assertEquals(List.of(2L, 1L), both(name, category));
        assertEquals(List.of(2L, 1L), both(category, name));
        assertEquals(List.of(0L, 1L), both(name));
        assertEquals(List.of(2L, 0L), both(category));
    }

    @Test
    void aCategoryRuleDoesNotKeepALaterRuleFromNamingTheMerchant() {
        Rule category = rule(1, 1, true, 10L, description("kettle"));
        Rule full = both(2, 2, 20L, "Willow Kettle Café", description("willow"));
        assertEquals(List.of(1L, 2L), both(category, full));
        assertEquals(List.of(2L, 2L), both(full, category));
    }

    @Test
    void eachIsTheFirstInOrderThatSetsIt() {
        Rule nameA = naming(1, 1, "A", description("willow"));
        Rule nameB = naming(2, 2, "B", description("willow"));
        Rule categoryA = rule(3, 3, true, 10L, description("willow"));
        Rule categoryB = rule(4, 4, true, 20L, description("willow"));
        assertEquals(List.of(3L, 1L), both(nameA, nameB, categoryA, categoryB));
        assertEquals(List.of(4L, 2L), both(nameB, categoryB, categoryA, nameA));
        Rule off = rule(5, 1, false, 30L, description("willow"));
        Rule other = naming(6, 1, "C", description("harbor"));
        assertEquals(List.of(3L, 1L), both(off, other, nameA, categoryA));
        assertEquals(List.of(0L, 0L), both(off, other));
    }

    @Test
    void aRuleWhoseCategoryIsAReasonExcludesAndLeavesTheCategoryToTheFirstRuleOfAnotherKind() {
        Rule excludes = rule(1, 1, true, 30L, description("kettle"));
        Rule category = rule(2, 2, true, 10L, description("willow"));
        Rule later = rule(3, 3, true, 30L, description("willow"));
        assertEquals(List.of(2L, 1L, 0L), three(excludes, category));
        assertEquals(List.of(2L, 1L, 0L), three(category, excludes), "the order of the two kinds does not matter");
        assertEquals(List.of(0L, 1L, 0L), three(excludes, later), "the first that excludes");
        assertEquals(List.of(0L, 3L, 0L), three(later, excludes));
        assertEquals(List.of(2L, 0L, 0L), three(category, rule(4, 4, false, 30L, description("willow"))));
        Rule full = both(5, 5, 30L, "Willow Kettle Café", description("willow"));
        assertEquals(List.of(2L, 5L, 5L), three(full, category), "it may name the merchant too");
        assertEquals(List.of(1L, 0L), both(excludes), "with no reasons the same rule sets the category");
        assertEquals(Optional.of(1L), match(excludes));

        RuleEngine.Match m = new RuleEngine(List.of(excludes, category), new Reasons(Set.of(30L)))
                .match(ConditionTest.CHARGE);
        assertEquals(30L, m.excludedId());
        assertNull(RuleEngine.Match.NONE.excludedId());
        assertEquals(List.of(false, true), List.of(m.isEmpty(), RuleEngine.Match.NONE.isEmpty()));
    }

    @Test
    void aRuleNeedsAConditionAndSomethingToSet() {
        assertEquals("A rule needs at least one condition.",
                invalidRule(() -> new RuleSpec(List.of(), 10L, null, null)));
        assertEquals("A rule sets a category, a merchant name or both.",
                invalidRule(() -> new RuleSpec(List.of(description("x")), null, "  ", "a note")));
        RuleSpec named = new RuleSpec(List.of(description("x")), null, " Willow Kettle ", " ");
        assertEquals("Willow Kettle", named.merchantName());
        assertNull(named.note());
    }
}
