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

package budget.core.assist;

import budget.core.assist.Answer.Unreadable;
import budget.core.assist.SpecReader.Said;
import budget.core.classify.InvalidRule;
import budget.core.classify.Rule;
import budget.core.classify.RuleSpec;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * What Claude answered to a review of all rules, read against what was sent (03 §7.1): each rule number is
 * that rule as it was then, from here on. A suggestion the core cannot honour is kept, as refused and with
 * why, and does not refuse the others.
 *
 * <p>An answer that looks ({@code looks} is not empty) says nothing else, as in {@link Answer}.
 */
public record ReviewAnswer(List<Suggestion> suggestions, List<Look> looks, String notes)
        implements Reply {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    public ReviewAnswer {
        suggestions = List.copyOf(suggestions);
        looks = List.copyOf(looks);
    }

    /** One suggestion. {@code why} is Claude's reason, empty where it gave none. */
    public sealed interface Suggestion {
        String why();
    }

    /**
     * One change that stands by itself: the rules that go, as they were when Claude was asked, and the rules
     * that come. Two suggestions may remove the same rule.
     */
    public record Change(List<Rule> removes, List<Added> adds, String why) implements Suggestion {
        public Change {
            removes = List.copyOf(removes);
            adds = List.copyOf(adds);
        }
    }

    /**
     * A rule that comes, without a note. {@code before} is the rule it is to be tested before, as it was when
     * Claude was asked; null puts it at the end.
     */
    public record Added(Rule before, RuleSpec spec) {}

    /**
     * A suggestion that is refused, as it was answered: the numbers it gave, null for what was no number,
     * what could be read of its rules, and why the core does not take it.
     */
    public record Refused(List<Integer> remove, List<SaidAdded> add, String why, String refusal)
            implements Suggestion {
        public Refused {
            remove = Collections.unmodifiableList(new ArrayList<>(remove));
            add = List.copyOf(add);
        }
    }

    /** A rule to add as the answer said it; {@code category} and {@code merchant} are null where it gave none. */
    public record SaidAdded(Integer before, List<Material.ConditionLine> conditions, String category,
            String merchant) {
        public SaidAdded {
            conditions = List.copyOf(conditions);
        }
    }

    /**
     * Reads the structured answer, the suggestions in the order given. While a round of looking is left, an
     * answer with {@code look} is only that, the first {@link Look#MOST} of them as they were said; with
     * none left, {@code look} is not read.
     *
     * @throws Unreadable when it is not a JSON object whose {@code suggestions} and {@code look} are lists
     */
    public static ReviewAnswer read(String json, Reviewed reviewed) {
        JsonNode root;
        try {
            root = JSON.readTree(json);
        } catch (JacksonException e) {
            throw new Unreadable("The answer is not JSON.");
        }
        if (!root.isObject() || !Stream.of("suggestions", "look").allMatch(name -> Answer.list(root, name))) {
            throw new Unreadable("The answer is not an object whose suggestions and look are lists.");
        }
        if (reviewed.looksLeft() > 0 && !root.path("look").isEmpty()) {
            return new ReviewAnswer(List.of(), Answer.looks(root), "");
        }
        SpecReader specs = new SpecReader(reviewed.offered(), reviewed.accounts());
        List<Suggestion> suggestions = new ArrayList<>();
        root.path("suggestions").forEach(node -> suggestions.add(suggestion(node, reviewed, specs)));
        return new ReviewAnswer(suggestions, List.of(), SpecReader.text(root, "notes"));
    }

    private static Suggestion suggestion(JsonNode node, Reviewed reviewed, SpecReader specs) {
        List<Integer> remove = new ArrayList<>();
        node.path("remove").forEach(n -> remove.add(SpecReader.number(n)));
        List<Integer> before = new ArrayList<>();
        List<Said> said = new ArrayList<>();
        node.path("add").forEach(a -> {
            before.add(SpecReader.number(a, "before"));
            said.add(SpecReader.said(a.path("rule")));
        });
        String why = SpecReader.text(node, "why");
        try {
            if (remove.isEmpty() && said.isEmpty()) {
                throw new InvalidRule("A suggestion removes a rule, adds one, or both.");
            }
            List<Rule> removes = remove.stream().distinct().map(n -> numbered(n, reviewed)).toList();
            List<Added> adds = new ArrayList<>();
            for (int i = 0; i < said.size(); i++) {
                adds.add(new Added(before.get(i) == null ? null : numbered(before.get(i), reviewed),
                        specs.spec(said.get(i), removes)));
            }
            return new Change(removes, adds, why);
        } catch (InvalidRule e) {
            List<SaidAdded> add = new ArrayList<>();
            for (int i = 0; i < said.size(); i++) {
                Said s = said.get(i);
                add.add(new SaidAdded(before.get(i), s.conditions(), s.categoryOrNull(), s.merchantOrNull()));
            }
            return new Refused(remove, add, why, e.getMessage());
        }
    }

    private static Rule numbered(Integer n, Reviewed reviewed) {
        return reviewed.rule(n).orElseThrow(() -> new InvalidRule("There is no rule "
                + (n == null ? "of that number" : n) + ": the rules are numbered from 1 to "
                + reviewed.rules().size() + "."));
    }
}
