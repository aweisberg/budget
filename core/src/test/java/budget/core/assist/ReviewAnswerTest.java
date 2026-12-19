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

import static budget.core.assist.InventedAsked.DINING;
import static budget.core.assist.InventedAsked.KIDS;
import static budget.core.assist.InventedAsked.REVIEWED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.assist.Material.ConditionLine;
import budget.core.assist.ReviewAnswer.Added;
import budget.core.assist.ReviewAnswer.Change;
import budget.core.assist.ReviewAnswer.Refused;
import budget.core.assist.ReviewAnswer.SaidAdded;
import budget.core.classify.Condition;
import budget.core.classify.Field;
import budget.core.classify.Rule;
import budget.core.classify.RuleSpec;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class ReviewAnswerTest {
    private static final String KETTLE = """
            {"conditions": [{"field": "description", "op": "contains", "value": "KETTLE"}], \
            "category": "Dining", "merchant": "Willow Kettle"}""";
    private static final String WHY = "One rule does the work of both.";

    private static String suggestion(String remove, String add) {
        return "{\"remove\": [" + remove + "], \"add\": [" + add + "], \"why\": \"" + WHY + "\"}";
    }

    private static String added(String before, String rule) {
        return "{\"before\": " + before + ", \"rule\": " + rule + "}";
    }

    private static ReviewAnswer read(String... suggestions) {
        return ReviewAnswer.read("{\"suggestions\": [" + String.join(", ", suggestions) + "], \"notes\": \"\"}",
                REVIEWED);
    }

    private static Rule rule(int n) {
        return REVIEWED.rules().get(n - 1).rule();
    }

    private static RuleSpec spec(Long categoryId, String merchant, Condition... conditions) {
        return new RuleSpec(List.of(conditions), categoryId, merchant, null);
    }

    @Test
    void aSuggestionIsTheRulesThatGoAsTheyWereSentAndTheRulesThatComeEachBeforeARuleOrLast() {
        ReviewAnswer answer = ReviewAnswer.read("""
                {"suggestions": [
                  {"remove": [1, 3, 1], "why": " One rule does the work of both. ", "add": [
                    {"before": 1, "rule": %s},
                    {"before": null, "rule": {"conditions": [
                      {"field": "merchant", "op": "starts_with", "value": "Pine"},
                      {"field": "account", "op": "equals", "value": "elm checking"}], "merchant": "Pine Depot"}}]},
                  {"remove": [2], "add": [], "why": "It never matches."},
                  {"remove": [], "add": [{"before": 4, "rule": %s}], "why": ""}],
                 "notes": " Two rules matched nothing. "}
                """.formatted(KETTLE, KETTLE), REVIEWED);

        RuleSpec kettle = spec(DINING, "Willow Kettle", Condition.text(Field.DESCRIPTION, "contains", "KETTLE"));
        assertEquals(new ReviewAnswer(List.of(
                new Change(List.of(rule(1), rule(3)), List.of(new Added(rule(1), kettle),
                        new Added(null, spec(null, "Pine Depot", Condition.text(Field.MERCHANT, "starts_with", "Pine"),
                                Condition.text(Field.ACCOUNT, "equals", "elm-checking")))), WHY),
                new Change(List.of(rule(2)), List.of(), "It never matches."),
                new Change(List.of(), List.of(new Added(rule(4), kettle)), "")),
                List.of(), "Two rules matched nothing."), answer);
    }

    @Test
    void twoSuggestionsMayRemoveTheSameRule() {
        ReviewAnswer answer = read(suggestion("1, 2", ""), suggestion("2", ""));
        assertEquals(List.of(new Change(List.of(rule(1), rule(2)), List.of(), WHY),
                new Change(List.of(rule(2)), List.of(), WHY)), answer.suggestions());
    }

    @Test
    void aListLeftOutIsEmptyAndSoAreTheNotes() {
        assertEquals(new ReviewAnswer(List.of(), List.of(), ""), ReviewAnswer.read("{}", REVIEWED));
    }

    @ParameterizedTest
    @ValueSource(strings = {"not json", "[]", "{\"suggestions\": {}}", "{\"suggestions\": 3}",
            "{\"look\": \"kettle\"}"})
    void whatIsNotTheObjectAskedForCannotBeRead(String json) {
        assertThrows(Answer.Unreadable.class, () -> ReviewAnswer.read(json, REVIEWED));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            5    | null | description | contains | KETTLE | Dining     | There is no rule 5: the rules are numbered
            0    | null | description | contains | KETTLE | Dining     | There is no rule 0
            1    | 5    | description | contains | KETTLE | Dining     | There is no rule 5: the rules are numbered
            1    | null | description | contains | KETTLE # | Dining   | A condition cannot hold #
            1    | null | memo        | contains | KETTLE | Dining     | There is no field “memo”
            1    | null | description | holds    | KETTLE | Dining     | There is no operator “holds”
            1    | null | account     | contains | Harbor Card | Dining | The field account does not take “contains”
            1    | null | account     | equals   | Pier Card | Dining  | There is no account “Pier Card”
            1    | null | description | regex    | KETTLE ( | Dining   | is not a valid pattern
            1    | null | description | contains | KETTLE | Travel     | “Travel” is not a category that can be given
            1    | null | description | contains | KETTLE | Reimbursed | “Reimbursed” is not a category that can be
            1    | null | description | contains | KETTLE | Old hobby  | “Old hobby” is not a category that can be
            """)
    void aSuggestionTheCoreCannotHonourIsKeptAsRefusedWithWhy(String remove, String before, String field, String op,
            String value, String category, String refusal) {
        String said = """
                {"conditions": [{"field": "%s", "op": "%s", "value": "%s"}], "category": "%s", "merchant": "Kettle"}"""
                .formatted(field, op, value, category);
        ReviewAnswer answer = read(suggestion(remove, added(before, said)), suggestion("2", ""));

        Refused refused = assertInstanceOf(Refused.class, answer.suggestions().getFirst());
        assertEquals(new Refused(List.of(Integer.valueOf(remove)), List.of(new SaidAdded(
                before.equals("null") ? null : Integer.valueOf(before), List.of(new ConditionLine(field, op, value)),
                category, "Kettle")), WHY, refused.refusal()), refused);
        assertTrue(refused.refusal().contains(refusal), refused.refusal());
        assertInstanceOf(Change.class, answer.suggestions().get(1), "one refused does not refuse another");
    }

    @Test
    void aSuggestionOfNothingARuleOfNoNumberAndARuleTheFormWouldRefuseAreRefused() {
        String condition = "{\"field\": \"description\", \"op\": \"contains\", \"value\": \"KETTLE\"}";
        ReviewAnswer answer = read(
                suggestion("", ""),
                suggestion("\"one\"", ""),
                suggestion("1", added("null", "{\"conditions\": [], \"category\": \"Dining\"}")),
                suggestion("1", added("null", "{\"conditions\": [" + String.join(", ", List.of(condition, condition,
                        condition, condition, condition)) + "], \"category\": \"Dining\"}")),
                suggestion("1", added("null", "{\"conditions\": [" + condition + "]}")),
                suggestion("1", added("null", KETTLE) + ", " + added("null", "\"a rule\"")));

        assertEquals(List.of("A suggestion removes a rule, adds one, or both.",
                "There is no rule of that number: the rules are numbered from 1 to 4.",
                "A rule needs at least one condition.", "A rule has at most 4 conditions.",
                "A rule sets a category, a merchant name or both.", "A rule needs at least one condition."),
                answer.suggestions().stream().map(s -> ((Refused) s).refusal()).toList());
        assertEquals(Arrays.asList((Integer) null), ((Refused) answer.suggestions().get(1)).remove());
        assertEquals(2, ((Refused) answer.suggestions().get(5)).add().size(), "refused whole, with all it said");
    }

    @Test
    void aRuleInPlaceOfRulesWhoseNameWasMaskedGivesTheNameAsShownAndKeepsTheNameAsItIs() {
        ReviewAnswer answer = read(suggestion("1, 4", added("4", """
                {"conditions": [{"field": "description", "op": "contains", "value": "PLAN"}], \
                "category": "Kids 529", "merchant": " Plan # "}""")));

        assertEquals(List.of(new Change(List.of(rule(1), rule(4)), List.of(new Added(rule(4), spec(KIDS, "Plan 529",
                Condition.text(Field.DESCRIPTION, "contains", "PLAN")))), WHY)), answer.suggestions());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            ''   | Plan #
            1, 2 | Plan #
            4    | plan #
            4    | Plan # Fund
            """)
    void anyOtherMerchantNameThatHoldsTheMarkIsRefused(String remove, String merchant) {
        ReviewAnswer answer = read(suggestion(remove, added("4", """
                {"conditions": [{"field": "description", "op": "contains", "value": "PLAN"}], \
                "merchant": "%s"}""".formatted(merchant))));

        Refused refused = assertInstanceOf(Refused.class, answer.suggestions().getFirst());
        assertEquals(merchant, refused.add().getFirst().merchant(), "as it was said");
        assertTrue(refused.refusal().startsWith("A merchant name cannot hold #"), refused.refusal());
    }

    @Test
    void anAnswerThatLooksSaysNothingElseAndWithNoRoundLeftALookIsNotRead() {
        String looking = "{\"suggestions\": [" + suggestion("2", "") + "], \"notes\": \"Looking first.\", "
                + "\"look\": [{\"text\": \" fern \", \"months\": 24}]}";

        assertEquals(new ReviewAnswer(List.of(), List.of(new Look("fern", 24)), ""),
                ReviewAnswer.read(looking, REVIEWED));
        ReviewAnswer last = ReviewAnswer.read(looking, new Reviewed(REVIEWED.categories(), REVIEWED.accounts(),
                REVIEWED.rules(), REVIEWED.transactions(), 12, 0, List.of(), 0));
        assertEquals(List.of(), last.looks());
        assertEquals(List.of(new Change(List.of(rule(2)), List.of(), WHY)), last.suggestions());
        assertEquals("Looking first.", last.notes());
    }
}
