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
import static budget.core.app.RuleDiff.Kind.ADD;
import static budget.core.app.RuleDiff.Kind.ALTER;
import static org.junit.jupiter.api.Assertions.assertEquals;

import budget.core.app.RuleDiff.Place;
import budget.core.app.RuleDiff.Result;
import budget.core.app.RuleDiff.Want;
import budget.core.classify.Rule;
import budget.core.classify.RuleSpec;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Rules written as a word: the text their one condition looks for. Each sets category 1 unless said. */
class RuleDiffTest {
    private static RuleSpec spec(String word, long category) {
        return new RuleSpec(List.of(description(word)), category, null, null);
    }

    /** Saved rules in order, with ids from 1. */
    private static List<Rule> saved(String... words) {
        List<Rule> out = new ArrayList<>();
        for (String word : words) {
            out.add(new Rule(out.size() + 1, out.size() + 1, true, spec(word, 1), Instant.EPOCH));
        }
        return out;
    }

    private static List<Want> wanted(String... words) {
        return Arrays.stream(words).map(w -> new Want(spec(w, 1), true)).toList();
    }

    /** Each place as its kind and the id of its saved rule, such as {@code KEEP 2}; {@code ADD} has none. */
    private static List<String> places(Result r) {
        return r.places().stream().map(p -> p.rule() == null ? p.kind().toString() : p.kind() + " " + p.rule().id())
                .toList();
    }

    private static List<Long> removed(Result r) {
        return r.removed().stream().map(Rule::id).toList();
    }

    @Test
    void theSameListKeepsEveryRule() {
        Result r = RuleDiff.of(saved("a", "b", "c"), wanted("a", "b", "c"));
        assertEquals(List.of("KEEP 1", "KEEP 2", "KEEP 3"), places(r));
        assertEquals(List.of(), removed(r));
        assertEquals(new Result(List.of(), List.of()), RuleDiff.of(List.of(), List.of()));
    }

    @Test
    void ofTwoRulesThatSwapOneMovesAndTheOtherStays() {
        assertEquals(List.of("KEEP 1", "KEEP 3", "MOVE 2"), places(RuleDiff.of(saved("a", "b", "c"),
                wanted("a", "c", "b"))));
    }

    @Test
    void aRuleTakenToTheOtherEndIsTheOnlyOneThatMoves() {
        assertEquals(List.of("MOVE 4", "KEEP 1", "KEEP 2", "KEEP 3"), places(RuleDiff.of(saved("a", "b", "c", "d"),
                wanted("d", "a", "b", "c"))));
        assertEquals(List.of("KEEP 2", "KEEP 3", "KEEP 4", "MOVE 1"), places(RuleDiff.of(saved("a", "b", "c", "d"),
                wanted("b", "c", "d", "a"))));
    }

    @Test
    void whatIsNotInTheNewListIsRemovedAndWhatIsNewIsAdded() {
        Result r = RuleDiff.of(saved("a", "b", "c"), wanted("x", "a", "c", "y"));
        assertEquals(List.of("ADD", "KEEP 1", "KEEP 3", "ADD"), places(r));
        assertEquals(List.of(2L), removed(r));
    }

    @Test
    void aRuleWithTheSameConditionsThatSaysSomethingElseIsThatRuleChanged() {
        List<Want> want = List.of(new Want(spec("b", 2), true), new Want(spec("a", 1), false),
                new Want(spec("c", 1), true));
        Result r = RuleDiff.of(saved("a", "b", "c"), want);
        // b changes what it sets and stays; a is disabled and has moved behind it.
        assertEquals(List.of("ALTER 2", "ALTER 1", "KEEP 3"), places(r));
        assertEquals(List.of(), removed(r));
    }

    @Test
    void aNewRuleWhereASavedOneWasBetweenTwoThatStayIsThatRuleChanged() {
        Result r = RuleDiff.of(saved("a", "b", "c", "d"), wanted("a", "x", "y", "d"));
        assertEquals(List.of("KEEP 1", "ALTER 2", "ALTER 3", "KEEP 4"), places(r));
        assertEquals(List.of(), removed(r));

        Result fewer = RuleDiff.of(saved("a", "b", "c", "d"), wanted("a", "x", "d"));
        assertEquals(List.of("KEEP 1", "ALTER 2", "KEEP 4"), places(fewer));
        assertEquals(List.of(3L), removed(fewer));

        Result more = RuleDiff.of(saved("a", "b", "d"), wanted("a", "x", "y", "d"));
        assertEquals(List.of("KEEP 1", "ALTER 2", "ADD", "KEEP 3"), places(more));
    }

    @Test
    void equalRulesAreTakenFirstToFirstAndASpareOneIsRemoved() {
        Result r = RuleDiff.of(saved("a", "a", "b", "a"), wanted("a", "b", "a"));
        assertEquals(List.of("KEEP 1", "KEEP 3", "MOVE 2"), places(r));
        assertEquals(List.of(4L), removed(r));
    }

    @Test
    void everythingReplacedPairsInOrder() {
        Result r = RuleDiff.of(saved("a", "b"), wanted("x", "y", "z"));
        assertEquals(List.of(new Place(saved("a", "b").get(0), ALTER), new Place(saved("a", "b").get(1), ALTER),
                new Place(null, ADD)), r.places());
        assertEquals(List.of(), removed(r));
    }
}
