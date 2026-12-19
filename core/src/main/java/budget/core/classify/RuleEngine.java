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

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * Finds the rules that apply to a transaction (03 §2). Category, exclusion and merchant name are resolved
 * separately: each comes from the first enabled rule, in the order given, whose conditions all match and that
 * sets it. A rule whose category is a reason ({@link Reasons}) sets the exclusion and no category. So a rule
 * that only names a merchant never keeps a later rule from setting the category, nor the reverse, and a rule
 * that excludes leaves the category to the first rule that gives one. Each rule's conditions are compiled
 * once, when the engine is built.
 */
public final class RuleEngine {
    /**
     * The rule that sets the category, the rule that excludes, whose category is the reason, and the rule that
     * sets the merchant name; the first and the last may be the same rule, and so may the last two.
     */
    public record Match(Optional<Rule> category, Optional<Rule> excluded, Optional<Rule> merchant) {
        public static final Match NONE = new Match(Optional.empty(), Optional.empty(), Optional.empty());

        /** Whether no rule sets anything. */
        public boolean isEmpty() {
            return category.isEmpty() && excluded.isEmpty() && merchant.isEmpty();
        }

        /** The reason the rules exclude the transaction for, null when no rule excludes it. */
        public Long excludedId() {
            return excluded.map(r -> r.spec().categoryId()).orElse(null);
        }
    }

    private record Compiled(Rule rule, boolean excludes, List<Predicate<TxnFacts>> tests) {
        boolean matches(TxnFacts facts) {
            return tests.stream().allMatch(t -> t.test(facts));
        }
    }

    private final List<Compiled> enabled = new ArrayList<>();

    /** {@code rules} in position order; {@code reasons} are the categories that exclude. */
    public RuleEngine(List<Rule> rules, Reasons reasons) {
        for (Rule r : rules) {
            if (r.enabled()) {
                enabled.add(new Compiled(r, reasons.has(r.spec().categoryId()),
                        r.spec().conditions().stream().map(Condition::compile).toList()));
            }
        }
    }

    public Match match(TxnFacts facts) {
        Rule category = null;
        Rule excluded = null;
        Rule merchant = null;
        for (Compiled c : enabled) {
            RuleSpec spec = c.rule().spec();
            boolean setsCategory = category == null && spec.categoryId() != null && !c.excludes();
            boolean setsExcluded = excluded == null && c.excludes();
            boolean setsMerchant = merchant == null && spec.merchantName() != null;
            if ((setsCategory || setsExcluded || setsMerchant) && c.matches(facts)) {
                category = setsCategory ? c.rule() : category;
                excluded = setsExcluded ? c.rule() : excluded;
                merchant = setsMerchant ? c.rule() : merchant;
            }
        }
        return new Match(Optional.ofNullable(category), Optional.ofNullable(excluded), Optional.ofNullable(merchant));
    }
}
