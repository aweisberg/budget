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

package budget.core.app;

import static budget.core.app.Pipeline.description;
import static budget.core.app.Pipeline.rule;
import static org.junit.jupiter.api.Assertions.assertEquals;

import budget.core.app.RuleRewrite.Add;
import budget.core.app.RuleRewrite.Slot;
import budget.core.classify.Rule;
import budget.core.classify.RuleSpec;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class RuleRewriteTest {
    private static final List<Rule> SAVED = List.of(saved(11, 1, "KETTLE"), saved(7, 2, "MARKET"),
            saved(30, 3, "BUS"));
    private static final RuleSpec TEA = rule(null, "Tea", description("TEA"));
    private static final RuleSpec BOOKS = rule(null, "Books", description("BOOKS"));

    private static Rule saved(long id, int position, String text) {
        return new Rule(id, position, true, rule(null, text, description(text)), Instant.EPOCH);
    }

    /** The rules as rewritten: a saved rule by its id, an added one by its merchant name. */
    private static List<String> over(RuleRewrite rewrite) {
        return rewrite.over(SAVED).stream().map(slot -> switch (slot) {
            case Slot.Kept kept -> String.valueOf(kept.rule().id());
            case Slot.Added added -> added.spec().merchantName();
        }).toList();
    }

    @Test
    void aRuleIsAddedBeforeTheRuleItNamesOrLastAndThenTheRemovedRulesGo() {
        assertEquals(List.of("11", "Tea", "7", "30", "Books"), over(new RuleRewrite(
                List.of(new Add(7L, TEA), new Add(null, BOOKS)), Set.of())));
        assertEquals(List.of("11", "Tea", "Books", "30"), over(new RuleRewrite(
                List.of(new Add(7L, TEA), new Add(7L, BOOKS)), Set.of(7L))), "in the place of the rule that goes");
        assertEquals(List.of("7", "Tea"), over(new RuleRewrite(List.of(new Add(999L, TEA)), Set.of(11L, 30L, 999L))),
                "a rule that is not there: last, and nothing to remove");
        assertEquals(List.of("11", "7", "30"), over(new RuleRewrite(List.of(), Set.of())));
    }

    @Test
    void severalRewritesMadeAsOneAddEveryRuleInTheirOrderAndRemoveARuleOnce() {
        RuleRewrite together = RuleRewrite.together(List.of(
                new RuleRewrite(List.of(new Add(11L, TEA)), Set.of(11L, 7L)),
                new RuleRewrite(List.of(new Add(null, BOOKS)), Set.of(7L))));

        assertEquals(new RuleRewrite(List.of(new Add(11L, TEA), new Add(null, BOOKS)), Set.of(11L, 7L)), together);
        assertEquals(List.of("Tea", "30", "Books"), over(together));
    }
}
