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

import budget.core.classify.Rule;
import budget.core.classify.RuleSpec;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Rule edits that are made together: rules to add, and saved rules to remove by id. The rules are added
 * first, in the order given, each just before the saved rule it names where that rule is then, and last when
 * it names none or that rule is not there; then the removed rules go. So a rule added before a rule that is
 * removed takes its place.
 */
public record RuleRewrite(List<Add> adds, Set<Long> removes) {
    public RuleRewrite {
        adds = List.copyOf(adds);
        removes = Set.copyOf(removes);
    }

    /** {@code before} is the id of the rule the new one is tested just before, null for last. */
    public record Add(Long before, RuleSpec spec) {}

    /** A rule of the rules as rewritten: a saved rule that stays, or one that is added. */
    public sealed interface Slot {
        record Kept(Rule rule) implements Slot {}

        record Added(RuleSpec spec) implements Slot {}
    }

    /** Several rewrites made as one: every rule any of them adds, in their order, and every rule any removes. */
    public static RuleRewrite together(List<RuleRewrite> rewrites) {
        List<Add> adds = new ArrayList<>();
        Set<Long> removes = new LinkedHashSet<>();
        for (RuleRewrite r : rewrites) {
            adds.addAll(r.adds());
            removes.addAll(r.removes());
        }
        return new RuleRewrite(adds, removes);
    }

    /** The rules as they would be, in the order they would be tested; {@code saved} are in that order. */
    public List<Slot> over(List<Rule> saved) {
        List<Slot> slots = new ArrayList<>();
        saved.forEach(r -> slots.add(new Slot.Kept(r)));
        for (Add add : adds) {
            int at = slots.size();
            for (int i = 0; i < slots.size(); i++) {
                if (add.before() != null && slots.get(i) instanceof Slot.Kept(Rule r) && r.id() == add.before()) {
                    at = i;
                }
            }
            slots.add(at, new Slot.Added(add.spec()));
        }
        slots.removeIf(s -> s instanceof Slot.Kept(Rule r) && removes.contains(r.id()));
        return slots;
    }
}
