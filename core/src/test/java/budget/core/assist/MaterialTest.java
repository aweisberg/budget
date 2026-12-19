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

import static budget.core.assist.InventedAsked.AGAIN;
import static budget.core.assist.InventedAsked.ASKED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.assist.Material.ConditionLine;
import budget.core.assist.Material.FoundLine;
import budget.core.assist.Material.LookedLine;
import budget.core.assist.Material.RuleLine;
import budget.core.assist.Material.TxnLine;
import budget.core.classify.Field;
import budget.core.classify.RuleSpec;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class MaterialTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void whatIsSentIsTheCategoriesTheRulesAndTheTransactionsWithTheirTextsMasked() {
        assertEquals("""
                <categories>
                {"name":"Groceries","group":"Food","kind":"expense"}
                {"name":"Dining","group":"Food","kind":"expense"}
                {"name":"Savings","group":"","kind":"transfer"}
                {"name":"Kids 529","group":"Family","kind":"expense"}
                </categories>

                <rules>
                {"n":1,"conditions":[{"field":"description","op":"contains","value":"WILLOW KETTLE"}],\
                "category":"Dining","merchant":"Willow Kettle","decides":12}
                {"n":2,"conditions":[{"field":"description","op":"regex","value":"^FERN\\\\s+MARKET"},\
                {"field":"account","op":"equals","value":"Harbor Card"}],"category":"Groceries","decides":3}
                {"n":3,"conditions":[{"field":"merchant","op":"equals","value":"Pine Depot #"}],\
                "merchant":"Pine Depot","enabled":false,"decides":0}
                {"n":4,"conditions":[{"field":"description","op":"contains","value":"PLAN #"}],\
                "category":"Kids 529","merchant":"Plan #","decides":1}
                </rules>

                <transactions>
                {"n":1,"date":"2026-03-02","amount":"-$1,234.56","account":"Harbor Card",\
                "description":"MOSSY OAK HARDWARE # SPRINGFIELD","merchant":"Mossy Oak Hardware"}
                {"n":2,"date":"2026-03-03","amount":"$25.00","account":"Elm Checking",\
                "description":"ACH REF # BRIAR GYM"}
                {"n":3,"date":"2026-03-04","amount":"-$7.99","account":"Harbor Card","description":"TIDE POOL BOOKS"}
                </transactions>

                Suggest rules for these transactions, and the ones to categorise once.
                """, ASKED.material().prompt());
    }

    @Test
    void askedAgainTheQuestionsFollowWithTheirAnswersAndWhatWasLookedForWithWhatWasFound() {
        String prompt = AGAIN.material().prompt();
        assertTrue(prompt.startsWith(ASKED.material().prompt().substring(0,
                ASKED.material().prompt().indexOf("Suggest rules"))), prompt);
        assertEquals("""
                <questions>
                {"txns":[1,2],"question":"Is the gym for the household?",\
                "answer":"A gym, 2 visits a week for the kids."}
                {"txns":[3],"question":"What does Tide Pool sell?","answer":"Books."}
                </questions>

                <looked>
                {"looked_for":"briar","months":12,"found":73,"shown":3}
                {"date":"2026-02-03","amount":"-$45.00","account":"Elm Checking","description":"ACH REF # BRIAR GYM",\
                "merchant":"Briar Gym #","decided":"rule 2","category":"Groceries"}
                {"date":"2026-01-03","amount":"-$45.00","account":"Elm Checking","description":"BRIAR GYM",\
                "decided":"by hand","category":"Dining"}
                {"date":"2025-12-03","amount":"$45.00","account":"Harbor Card","description":"BRIAR GYM REFUND",\
                "decided":"nothing"}
                {"looked_for":"OAK #","months":6,"found":0,"why":"A text with # finds nothing: it stands for digits \
                you cannot see, and the real text has something else there."}
                </looked>

                These are the transactions of the questions the person answered, each question with its answer. \
                Suggest rules for them, and the ones to categorise once. Ask again only what an answer leaves \
                open.
                """, prompt.substring(prompt.indexOf("<questions>")));
    }

    @Test
    void theLastPromptOfAJobSaysThatNoMoreCanBeLookedForAndItsSchemaHasNoLook() {
        Material last = new Asked(ASKED.categories(), ASKED.accounts(), ASKED.rules(), ASKED.transactions(),
                List.of(), AGAIN.looked(), 0).material();
        assertTrue(last.prompt().endsWith("""
                </looked>

                Suggest rules for these transactions, and the ones to categorise once.
                You have looked as often as you may: no more can be looked for, so decide with what is here.
                """), last.prompt());
        assertEquals(List.of("rules", "once", "questions", "notes"),
                names(JSON.readTree(last.schema()).get("required")));
        assertFalse(ASKED.material().prompt().contains("looked"), "nothing is said of looking before any");
    }

    @Test
    void noKeyNoAccountIdAndNoNoteIsSentAndNoMaskedTextHoldsADigit() {
        for (Material material : List.of(ASKED.material(), AGAIN.material())) {
            String sent = material.prompt() + material.schema();
            for (String kept : List.of(InventedAsked.KEYS.get(0), InventedAsked.KEYS.get(1), "key-of", "harbor-card",
                    "elm-checking", InventedAsked.NOTE, "0042", "99812", "77120", "Briar Gym 7", "Pine Depot 42",
                    "Plan 529", "PLAN 529", "Reimbursed", "Old hobby")) {
                assertFalse(sent.contains(kept), kept);
            }
            assertEquals(Optional.empty(), material.digitLeft());
        }
        assertTrue(AGAIN.material().prompt().contains(InventedAsked.ANSWERED), "an answer is sent as it was typed");
    }

    @Test
    void aQuestionAboutNothingSaysSo() {
        String prompt = new Asked(List.of(), Map.of(), List.of(), List.of()).material().prompt();
        assertTrue(prompt.contains("<rules>\n(none)\n</rules>"), prompt);
    }

    @Test
    void aMaskedTextThatStillHoldsADigitIsNamedByItsRuleOrTransaction() {
        Material sound = ASKED.material();
        RuleLine first = sound.rules().getFirst();
        TxnLine second = sound.transactions().get(1);
        List<ConditionLine> withDigit = List.of(new ConditionLine("description", "contains", "ROUTE 9"));
        List<RuleLine> rules = List.of(first,
                new RuleLine(2, first.conditions(), first.category(), first.merchant(), true, 0));
        List<TxnLine> txns = List.of(sound.transactions().getFirst(), second);

        assertEquals(Optional.of("rule 2"),
                left(List.of(first, new RuleLine(2, withDigit, null, "Nine", true, 0)), txns));
        assertEquals(Optional.of("rule 2"),
                left(List.of(first, new RuleLine(2, first.conditions(), null, "Studio 9", true, 0)), txns));
        assertEquals(Optional.of("transaction 2"), left(rules, List.of(txns.getFirst(), new TxnLine(2,
                LocalDate.parse("2026-03-03"), "$25.00", "Elm Checking", "ACH REF 9", null))));
        assertEquals(Optional.of("transaction 2"), left(rules, List.of(txns.getFirst(), new TxnLine(2,
                LocalDate.parse("2026-03-03"), "$25.00", "Elm Checking", "ACH REF", "Briar 9"))));
        assertEquals(Optional.empty(), left(rules, txns), "a date, an amount and an account's name may hold one");
        assertEquals(Optional.empty(),
                left(List.of(first, new RuleLine(2, first.conditions(), "Plan 9", null, true, 0)), txns),
                "and so may a rule's category, which is sent whole as the list of categories gives it");
    }

    private static Optional<String> left(List<RuleLine> rules, List<TxnLine> transactions) {
        return new Material(List.of(), rules, transactions, List.of(), List.of(), Look.ROUNDS).digitLeft();
    }

    @Test
    void aFoundTransactionThatStillHoldsADigitIsNamedByItsLook() {
        Material sound = AGAIN.material();
        FoundLine found = sound.looked().getFirst().found().getFirst();
        LookedLine second = sound.looked().get(1);
        for (FoundLine withDigit : List.of(
                new FoundLine(found.date(), found.amount(), found.account(), "GYM 9", null, "nothing", null),
                new FoundLine(found.date(), found.amount(), found.account(), "GYM", "Gym 9", "nothing", null))) {
            assertEquals(Optional.of("a transaction found for look 2"), new Material(List.of(), sound.rules(),
                    sound.transactions(), sound.questions(), List.of(sound.looked().getFirst(), new LookedLine(
                            second.text(), second.months(), 1, List.of(withDigit), null)), 1).digitLeft());
        }
    }

    @Test
    void theSchemaSaysEveryBoundItCan() {
        JsonNode schema = JSON.readTree(ASKED.material().schema());
        assertEquals(List.of("rules", "once", "questions", "look", "notes"), names(schema.get("required")));
        assertFalse(schema.get("additionalProperties").asBoolean());

        JsonNode line = schema.at("/properties/rules/items");
        assertEquals(List.of("replace", "before", "rule", "why"), names(line.get("required")));
        for (String number : List.of("replace", "before")) {
            JsonNode n = line.at("/properties/" + number);
            assertEquals(List.of("integer", "null"), names(n.get("type")), number);
            assertEquals(1, n.get("minimum").asInt(), number);
            assertEquals(4, n.get("maximum").asInt(), number);
        }
        JsonNode rule = line.at("/properties/rule");
        assertEquals(List.of("conditions"), names(rule.get("required")));
        assertEquals(List.of("Groceries", "Dining", "Savings", "Kids 529"),
                names(rule.at("/properties/category/enum")));
        assertEquals(1, rule.at("/properties/merchant/minLength").asInt());
        JsonNode conditions = rule.at("/properties/conditions");
        assertEquals(1, conditions.get("minItems").asInt());
        assertEquals(RuleSpec.FORM_CONDITIONS, conditions.get("maxItems").asInt());
        JsonNode condition = conditions.get("items");
        assertEquals(List.of("description", "merchant", "account"), names(condition.at("/properties/field/enum")));
        assertEquals(Field.DESCRIPTION.operators(), names(condition.at("/properties/op/enum")));
        assertEquals("^[^#]*$", condition.at("/properties/value/pattern").stringValue());

        JsonNode once = schema.at("/properties/once/items");
        assertEquals(List.of("txn", "category", "why"), names(once.get("required")));
        assertEquals(1, once.at("/properties/txn/minimum").asInt());
        assertEquals(3, once.at("/properties/txn/maximum").asInt());
        assertEquals(rule.at("/properties/category"), once.at("/properties/category"));

        JsonNode question = schema.at("/properties/questions/items");
        assertEquals(List.of("txns", "question"), names(question.get("required")));
        assertEquals(1, question.at("/properties/txns/minItems").asInt());
        assertEquals(once.at("/properties/txn"), question.at("/properties/txns/items"));
        assertEquals(1, question.at("/properties/question/minLength").asInt());

        JsonNode look = schema.at("/properties/look");
        assertEquals(Look.MOST, look.get("maxItems").asInt());
        assertEquals(List.of("text", "months"), names(look.at("/items/required")));
        assertEquals(condition.at("/properties/value"), look.at("/items/properties/text"));
        assertEquals(List.of(1, 120), List.of(look.at("/items/properties/months/minimum").asInt(),
                look.at("/items/properties/months/maximum").asInt()));
    }

    @Test
    void withNoRuleSentNoRuleNumberIsValid() {
        JsonNode schema = JSON.readTree(new Asked(ASKED.categories(), ASKED.accounts(), List.of(),
                ASKED.transactions()).material().schema());
        assertEquals(0, schema.at("/properties/rules/items/properties/replace/maximum").asInt());
    }

    @Test
    void theSystemPromptNamesEveryFieldAndOperatorAnAnswerMayUse() {
        for (Field field : Field.values()) {
            assertTrue(Prompts.SYSTEM.contains("`" + field.tag() + "`"), field.tag());
        }
        for (String operator : Field.DESCRIPTION.operators()) {
            assertTrue(Prompts.SYSTEM.contains("`" + operator + "`"), operator);
        }
    }

    private static List<String> names(JsonNode array) {
        return array.valueStream().map(JsonNode::asString).toList();
    }
}
