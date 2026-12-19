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

import static budget.core.assist.InventedAsked.ASKED;
import static budget.core.assist.InventedAsked.DINING;
import static budget.core.assist.InventedAsked.GROCERIES;
import static budget.core.assist.InventedAsked.KEYS;
import static budget.core.assist.InventedAsked.KIDS;
import static budget.core.assist.InventedAsked.RULE_IDS;
import static budget.core.assist.InventedAsked.SAVINGS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.assist.Answer.OnceLine;
import budget.core.assist.Answer.Question;
import budget.core.assist.Answer.RefusedOnce;
import budget.core.assist.Answer.RefusedQuestion;
import budget.core.assist.Answer.RefusedRule;
import budget.core.assist.Answer.RuleLine;
import budget.core.assist.Answer.Taken;
import budget.core.assist.Material.ConditionLine;
import budget.core.classify.Condition;
import budget.core.classify.Field;
import budget.core.classify.RuleSpec;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class AnswerTest {
    private static final String CONTAINS = """
            {"conditions": [{"field": "description", "op": "contains", "value": "MOSSY OAK"}], \
            "category": "Groceries", "merchant": "Mossy Oak"}""";

    private static String rule(String replace, String before, String rule) {
        return "{\"replace\": " + replace + ", \"before\": " + before + ", \"rule\": " + rule
                + ", \"why\": \"A hardware shop.\"}";
    }

    private static Answer read(String rules, String once) {
        return Answer.read("{\"rules\": [" + rules + "], \"once\": [" + once + "], \"notes\": \"\"}", ASKED);
    }

    private static RuleSpec spec(Long categoryId, String merchant, Condition... conditions) {
        return new RuleSpec(List.of(conditions), categoryId, merchant, null);
    }

    @Test
    void theLinesAreTheRulesThenTheOnceLinesWithNumbersReadAsIdsAndKeys() {
        Answer answer = Answer.read("""
                {"rules": [
                  {"replace": null, "before": null, "rule": %s, "why": " A hardware shop. "},
                  {"replace": null, "before": 2, "why": "Comes before the market's rule.", "rule": {"conditions": [
                    {"field": "merchant", "op": "starts_with", "value": "Briar"},
                    {"field": "account", "op": "equals", "value": "elm checking"}], "category": "kids 529"}},
                  {"replace": 3, "before": null, "why": "Any depot.", "rule": {"conditions": [
                    {"field": "description", "op": "regex", "value": "PINE\\\\s+DEPOT"}], "merchant": "Pine Depot"}}],
                 "once": [{"txn": 2, "category": "Savings", "why": "Moved to savings."}],
                 "notes": " One category seems to be missing. "}
                """.formatted(CONTAINS), ASKED);

        assertEquals(List.of(
                new RuleLine(null, null, spec(GROCERIES, "Mossy Oak",
                        Condition.text(Field.DESCRIPTION, "contains", "MOSSY OAK")), "A hardware shop."),
                new RuleLine(null, RULE_IDS.get(1), spec(KIDS, null,
                        Condition.text(Field.MERCHANT, "starts_with", "Briar"),
                        Condition.text(Field.ACCOUNT, "equals", "elm-checking")), "Comes before the market's rule."),
                new RuleLine(RULE_IDS.get(2), null, spec(null, "Pine Depot",
                        Condition.text(Field.DESCRIPTION, "regex", "PINE\\s+DEPOT")), "Any depot."),
                new OnceLine(KEYS.get(1), SAVINGS, "Moved to savings.")), answer.lines());
        assertEquals("One category seems to be missing.", answer.notes());
    }

    @Test
    void aListLeftOutIsEmptyAndSoAreTheNotes() {
        assertEquals(new Answer(List.of(), List.of(), List.of(), ""), Answer.read("{}", ASKED));
    }

    @ParameterizedTest
    @ValueSource(strings = {"not json", "[]", "{\"rules\": {}, \"once\": []}", "{\"rules\": [], \"once\": 3}",
            "{\"questions\": 1}", "{\"look\": \"briar\"}"})
    void whatIsNotTheObjectAskedForCannotBeRead(String json) {
        assertThrows(Answer.Unreadable.class, () -> Answer.read(json, ASKED));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            2    | 3    | description | contains | MOSSY OAK | Groceries  | takes the place of a rule or is put before
            5    | null | description | contains | MOSSY OAK | Groceries  | There is no rule 5: the rules are numbered
            null | 0    | description | contains | MOSSY OAK | Groceries  | There is no rule 0
            null | null | description | contains | OAK #     | Groceries  | A condition cannot hold #
            null | null | memo        | contains | MOSSY OAK | Groceries  | There is no field “memo”
            null | null | description | holds    | MOSSY OAK | Groceries  | There is no operator “holds”
            null | null | account     | contains | Harbor Card | Groceries | The field account does not take “contains”
            null | null | account     | equals   | Pier Card | Groceries  | There is no account “Pier Card”
            null | null | account     | equals   | harbor-card | Groceries | There is no account “harbor-card”
            null | null | description | regex    | MOSSY (   | Groceries  | is not a valid pattern
            null | null | description | contains | MOSSY OAK | Travel     | “Travel” is not a category that can be given
            null | null | description | contains | MOSSY OAK | Reimbursed | “Reimbursed” is not a category that can be
            null | null | description | contains | MOSSY OAK | Old hobby  | “Old hobby” is not a category that can be
            """)
    void aRuleLineTheCoreCannotHonourIsKeptAsRefusedWithWhy(String replace, String before, String field, String op,
            String value, String category, String refusal) {
        String said = """
                {"conditions": [{"field": "%s", "op": "%s", "value": "%s"}], "category": "%s", "merchant": "Oak"}"""
                .formatted(field, op, value, category);
        Answer answer = read(rule(replace, before, said) + ", " + rule("null", "null", CONTAINS), "");

        RefusedRule refused = assertInstanceOf(RefusedRule.class, answer.lines().getFirst());
        assertEquals(new RefusedRule(number(replace), number(before), List.of(new ConditionLine(field, op, value)),
                category, "Oak", "A hardware shop.", refused.refusal()), refused);
        assertTrue(refused.refusal().contains(refusal), refused.refusal());
        assertInstanceOf(RuleLine.class, answer.lines().get(1), "one line refused does not refuse another");
    }

    private static Integer number(String text) {
        return text.equals("null") ? null : Integer.valueOf(text);
    }

    @Test
    void aRuleWithNoConditionWithTooManyOrThatSetsNothingIsRefused() {
        String condition = "{\"field\": \"description\", \"op\": \"contains\", \"value\": \"OAK\"}";
        Answer answer = read(String.join(", ",
                rule("null", "null", "{\"conditions\": [], \"category\": \"Dining\"}"),
                rule("null", "null", "{\"conditions\": [" + String.join(", ", List.of(condition, condition,
                        condition, condition, condition)) + "], \"category\": \"Dining\"}"),
                rule("null", "null", "{\"conditions\": [" + condition + "]}"),
                rule("null", "null", "\"a rule\"")), "");

        assertEquals(List.of("A rule needs at least one condition.", "A rule has at most 4 conditions.",
                "A rule sets a category, a merchant name or both.", "A rule needs at least one condition."),
                answer.lines().stream().map(l -> ((RefusedRule) l).refusal()).toList());
    }

    @Test
    void aRuleInPlaceOfOneWhoseNameWasMaskedGivesTheNameAsShownAndKeepsTheNameAsItIs() {
        Answer answer = read(rule("4", "null", """
                {"conditions": [{"field": "description", "op": "contains", "value": "PLAN"}], \
                "category": "Kids 529", "merchant": " Plan # "}"""), "");

        assertEquals(List.of(new RuleLine(RULE_IDS.get(3), null, spec(KIDS, "Plan 529",
                Condition.text(Field.DESCRIPTION, "contains", "PLAN")), "A hardware shop.")), answer.lines());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            null | Plan #
            4    | plan #
            4    | Plan # Fund
            1    | Plan #
            1    | Willow Kettle #
            2    | #
            """)
    void anyOtherMerchantNameThatHoldsTheMarkIsRefused(String replace, String merchant) {
        Answer answer = read(rule(replace, "null", """
                {"conditions": [{"field": "description", "op": "contains", "value": "PLAN"}], \
                "merchant": "%s"}""".formatted(merchant)), "");

        RefusedRule refused = assertInstanceOf(RefusedRule.class, answer.lines().getFirst());
        assertEquals(merchant, refused.merchant(), "as it was said");
        assertEquals("A merchant name cannot hold #: it stands for digits that were masked. Only a rule put in"
                + " place of another may give that rule's name as it was shown.", refused.refusal());
    }

    @Test
    void aRuleIsReplacedByOneLineAndATransactionCategorisedByOne() {
        Answer answer = read(rule("1", "null", CONTAINS) + ", " + rule("1", "null", CONTAINS), """
                {"txn": 1, "category": "Dining", "why": "A meal."}, {"txn": 1, "category": "Savings", "why": "No."}""");

        assertEquals(RULE_IDS.get(0), assertInstanceOf(RuleLine.class, answer.lines().get(0)).replaces());
        assertEquals("Rule 1 is replaced by an earlier line.",
                assertInstanceOf(RefusedRule.class, answer.lines().get(1)).refusal());
        assertEquals(new OnceLine(KEYS.get(0), DINING, "A meal."), answer.lines().get(2));
        assertEquals(new RefusedOnce(1, KEYS.get(0), "Savings", "No.",
                "Transaction 1 is given a category by an earlier line."), answer.lines().get(3));
    }

    @Test
    void aQuestionIsAboutTransactionsThatWereAskedAboutAndGotNoLine() {
        Answer answer = Answer.read("""
                {"once": [{"txn": 3, "category": "Dining", "why": "A meal."}],
                 "questions": [{"txns": [2, 1, 2], "question": " Is the gym for the household? "}]}""", ASKED);

        assertEquals(List.of(new Question(List.of(KEYS.get(1), KEYS.get(0)), "Is the gym for the household?")),
                answer.questions());
        assertEquals(List.of(new OnceLine(KEYS.get(2), DINING, "A meal.")), answer.lines());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            [1]     | ''          | A question needs its words.
            []      | What is it? | A question is about at least one transaction.
            [1, 4]  | What is it? | There is no transaction 4: those asked about are numbered from 1 to 3.
            [1, 3]  | What is it? | Transaction 3 is given a category by a line, so there is nothing to ask about it.
            [2, 1]  | What is it? | Transaction 2 is asked about by an earlier question.
            """)
    void aQuestionTheCoreCannotTakeIsKeptAsRefusedWithWhy(String txns, String words, String refusal) {
        Answer answer = Answer.read("""
                {"once": [{"txn": 3, "category": "Dining", "why": "A meal."}],
                 "questions": [{"txns": [2], "question": "And this?"}, {"txns": %s, "question": "%s"},
                               {"txns": [1], "question": "And that?"}]}""".formatted(txns, words), ASKED);

        RefusedQuestion refused = assertInstanceOf(RefusedQuestion.class, answer.questions().get(1));
        assertEquals(List.of(words, refusal), List.of(refused.question(), refused.refusal()));
        assertEquals(new Question(List.of(KEYS.get(0)), "And that?"), answer.questions().get(2),
                "a question that is refused takes no transaction from a later one");
    }

    @Test
    void aRefusedQuestionKeepsTheNumbersItGaveAndTheTransactionsThatAreThere() {
        Answer answer = Answer.read("{\"questions\": [{\"txns\": [2, \"two\", 9], \"question\": \"Which?\"}]}",
                ASKED);

        assertEquals(List.of(new RefusedQuestion(Arrays.asList(2, null, 9), List.of(KEYS.get(1)), "Which?",
                "There is no transaction of that number: those asked about are numbered from 1 to 3.")),
                answer.questions());
    }

    @Test
    void anAnswerThatLooksSaysNothingElseAndOfMoreLooksThanOneAnswerMayHoldTheFirstAreKept() {
        Answer answer = Answer.read("""
                {"rules": [%s], "once": [{"txn": 1, "category": "Dining", "why": "A meal."}],
                 "questions": [{"txns": [2], "question": "What is it?"}], "notes": "Looking first.",
                 "look": [{"text": " briar gym ", "months": 12}, {"text": "OAK #", "months": 6},
                          {"text": " ", "months": 1}, {"text": "pine", "months": 0},
                          {"text": "fern", "months": "six"}, {"text": "sixth", "months": 3}]}
                """.formatted(rule("null", "null", CONTAINS)), ASKED);

        assertEquals(new Answer(List.of(), List.of(), List.of(new Look("briar gym", 12), new Look("OAK #", 6),
                new Look("", 1), new Look("pine", 0), new Look("fern", null)), ""), answer);
        String months = "months is from 1 to 120.";
        assertEquals(Arrays.asList(null, "A text with # finds nothing: it stands for digits you cannot see, and "
                + "the real text has something else there.", "There is no text to look for.", months, months),
                answer.looks().stream().map(Look::trouble).toList());
        assertEquals(Arrays.asList(null, months), Arrays.asList(new Look("sixth", 120).trouble(),
                new Look("sixth", 121).trouble()));
    }

    @Test
    void withNoRoundOfLookingLeftALookIsNotReadAndTheRestIs() {
        Asked last = new Asked(ASKED.categories(), ASKED.accounts(), ASKED.rules(), ASKED.transactions(), List.of(),
                List.of(), 0);
        String looking = "{\"rules\": [" + rule("null", "null", CONTAINS)
                + "], \"look\": [{\"text\": \"briar\", \"months\": 12}]}";

        Answer answer = Answer.read(looking, last);
        assertEquals(List.of(), answer.looks());
        assertInstanceOf(RuleLine.class, answer.lines().getFirst());
        assertEquals(1, Answer.read(looking.replace("{\"text\": \"briar\", \"months\": 12}", ""), ASKED).lines().size(),
                "an empty look is no look");
    }

    @Test
    void aLineForWhatTheProposalItJoinsHasTakenIsASecondLine() {
        Answer answer = Answer.read("""
                {"rules": [%s, %s],
                 "once": [{"txn": 2, "category": "Dining", "why": "A meal."},
                          {"txn": 1, "category": "Dining", "why": "A meal."}],
                 "questions": [{"txns": [2], "question": "What is it?"}, {"txns": [3], "question": "And this?"}]}
                """.formatted(rule("1", "null", CONTAINS), rule("2", "null", CONTAINS)), ASKED,
                new Taken(Set.of(RULE_IDS.get(0)), Set.of(KEYS.get(1))));

        assertEquals("Rule 1 is replaced by an earlier line.",
                assertInstanceOf(RefusedRule.class, answer.lines().get(0)).refusal());
        assertEquals(RULE_IDS.get(1), assertInstanceOf(RuleLine.class, answer.lines().get(1)).replaces());
        assertEquals(new RefusedOnce(2, KEYS.get(1), "Dining", "A meal.",
                "Transaction 2 is given a category by an earlier line."), answer.lines().get(2));
        assertEquals(new OnceLine(KEYS.get(0), DINING, "A meal."), answer.lines().get(3));
        assertEquals(List.of(new RefusedQuestion(List.of(2), List.of(KEYS.get(1)), "What is it?",
                        "Transaction 2 is given a category by a line, so there is nothing to ask about it."),
                new Question(List.of(KEYS.get(2)), "And this?")), answer.questions());
    }

    @Test
    void aOnceLineOfNoTransactionOrNoCategoryThatCanBeGivenIsRefused() {
        Answer answer = read("", """
                {"txn": 4, "category": "Dining", "why": "A meal."},
                {"txn": "one", "category": "Dining", "why": ""},
                {"txn": 2, "category": "Reimbursed", "why": "Paid back."},
                {"txn": 2, "why": "Unknown."},
                {"txn": 2, "category": "Dining", "why": "A meal."}""");

        assertEquals(List.of(
                new RefusedOnce(4, null, "Dining", "A meal.",
                        "There is no transaction 4: those asked about are numbered from 1 to 3."),
                new RefusedOnce(null, null, "Dining", "",
                        "There is no transaction of that number: those asked about are numbered from 1 to 3."),
                new RefusedOnce(2, KEYS.get(1), "Reimbursed", "Paid back.",
                        "“Reimbursed” is not a category that can be given."),
                new RefusedOnce(2, KEYS.get(1), null, "Unknown.",
                        "A transaction that is categorised once is given a category."),
                new OnceLine(KEYS.get(1), DINING, "A meal.")), answer.lines());
    }
}
