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
import static budget.core.assist.InventedAsked.REVIEWED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.assist.Material.FoundLine;
import budget.core.assist.ReviewMaterial.TxnLine;
import budget.core.classify.Field;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ReviewMaterialTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** The same review of everything there is, after a round of looking, with {@code looksLeft} rounds left. */
    private static Reviewed looked(int looksLeft) {
        return new Reviewed(REVIEWED.categories(), REVIEWED.accounts(), REVIEWED.rules(), REVIEWED.transactions(),
                null, 0, AGAIN.looked(), looksLeft);
    }

    @Test
    void whatIsSentIsTheCategoriesTheRulesWithWhatTheyDoAndThePeriodsTransactionsWithWhatDecidesThem() {
        assertEquals("""
                <categories>
                {"name":"Groceries","group":"Food","kind":"expense"}
                {"name":"Dining","group":"Food","kind":"expense"}
                {"name":"Savings","group":"","kind":"transfer"}
                {"name":"Kids 529","group":"Family","kind":"expense"}
                </categories>

                <rules>
                {"n":1,"conditions":[{"field":"description","op":"contains","value":"WILLOW KETTLE"}],\
                "category":"Dining","merchant":"Willow Kettle","decides":2,"names":2}
                {"n":2,"conditions":[{"field":"description","op":"regex","value":"^FERN\\\\s+MARKET"},\
                {"field":"account","op":"equals","value":"Harbor Card"}],"category":"Groceries","decides":1,"names":0}
                {"n":3,"conditions":[{"field":"merchant","op":"equals","value":"Pine Depot #"}],\
                "merchant":"Pine Depot","enabled":false,"decides":0,"names":0}
                {"n":4,"conditions":[{"field":"description","op":"contains","value":"PLAN #"}],\
                "category":"Kids 529","merchant":"Plan #","decides":0,"names":1}
                </rules>

                <transactions>
                {"n":1,"date":"2026-03-05","amount":"-$18.50","account":"Harbor Card",\
                "description":"WILLOW KETTLE #","decided":"rule 1","category":"Dining"}
                {"n":2,"date":"2026-03-04","amount":"-$61.20","account":"Harbor Card",\
                "description":"FERN MARKET PLAN #","merchant":"Fern Market #","decided":"rule 2",\
                "category":"Groceries","named":"rule 4"}
                {"n":3,"date":"2026-03-03","amount":"-$45.00","account":"Elm Checking","description":"BRIAR GYM",\
                "decided":"by hand","category":"Dining"}
                {"n":4,"date":"2026-03-02","amount":"-$200.00","account":"Elm Checking",\
                "description":"HARBOR CARD PAYMENT #","decided":"card payment"}
                {"n":5,"date":"2026-03-01","amount":"$3,100.00","account":"Elm Checking","description":"PAYROLL #",\
                "decided":"money in"}
                {"n":6,"date":"2026-02-27","amount":"-$7.99","account":"Harbor Card","description":"TIDE POOL BOOKS",\
                "decided":"nothing"}
                </transactions>

                These are the posted transactions of the last 12 months, the newest 6: 2 older ones were left out. \
                Review the rules against them.
                """, REVIEWED.material().prompt());
    }

    @Test
    void whatWasLookedForFollowsTheTransactionsAndTheLastPromptSaysThatNoMoreCanBeLookedFor() {
        String prompt = looked(0).material().prompt();
        String asked = AGAIN.material().prompt();

        assertEquals(asked.substring(asked.indexOf("<looked>"), asked.indexOf("</looked>")),
                prompt.substring(prompt.indexOf("<looked>"), prompt.indexOf("</looked>")),
                "as the import's job is shown it");
        assertTrue(prompt.endsWith("""
                </looked>

                These are the posted transactions of every month there is. Review the rules against them.
                You have looked as often as you may: no more can be looked for, so decide with what is here.
                """), prompt);
        assertEquals(List.of("suggestions", "notes"), names(JSON.readTree(looked(0).material().schema())
                .get("required")));
        assertFalse(REVIEWED.material().prompt().contains("looked"), "nothing is said of looking before any");
    }

    @Test
    void oneTransactionLeftOutIsSaidAsOne() {
        String prompt = new Reviewed(REVIEWED.categories(), REVIEWED.accounts(), REVIEWED.rules(),
                REVIEWED.transactions(), 3, 1, List.of(), Look.ROUNDS).material().prompt();
        assertTrue(prompt.contains("of the last 3 months, the newest 6: 1 older one was left out. "), prompt);
    }

    @Test
    void noAccountIdAndNoNoteIsSentAndNoMaskedTextHoldsADigit() {
        for (ReviewMaterial material : List.of(REVIEWED.material(), looked(1).material())) {
            String sent = material.prompt() + material.schema();
            for (String kept : List.of("harbor-card", "elm-checking", InventedAsked.NOTE, "0312", "4471",
                    "PAYMENT 88", "Fern Market 12", "Pine Depot 42", "Plan 529", "PLAN 529", "Reimbursed",
                    "Old hobby")) {
                assertFalse(sent.contains(kept), kept);
            }
            assertEquals(Optional.empty(), material.digitLeft());
        }
    }

    @Test
    void aMaskedTextThatStillHoldsADigitIsNamedByItsRuleTransactionOrLook() {
        ReviewMaterial sound = looked(1).material();
        FoundLine first = sound.transactions().getFirst().txn();
        FoundLine withDigit = new FoundLine(first.date(), first.amount(), first.account(), "KETTLE 9", null,
                "nothing", null);
        FoundLine named = new FoundLine(first.date(), first.amount(), first.account(), "KETTLE", "Kettle 9",
                "nothing", null);

        for (FoundLine found : List.of(withDigit, named)) {
            assertEquals(Optional.of("transaction 2"), new ReviewMaterial(sound.categories(), sound.rules(),
                    List.of(sound.transactions().getFirst(), new TxnLine(2, found, null)), null, 0, List.of(),
                    1).digitLeft());
        }
        assertEquals(Optional.of("rule 1"), new ReviewMaterial(sound.categories(),
                List.of(new Material.RuleLine(1, List.of(), null, "Studio 9", true, 0, 0)), sound.transactions(),
                null, 0, sound.looked(), 1).digitLeft());
        assertEquals(Optional.of("a transaction found for look 1"), new ReviewMaterial(sound.categories(),
                sound.rules(), sound.transactions(), null, 0, List.of(new Material.LookedLine("kettle", 3, 1,
                        List.of(withDigit), null)), 1).digitLeft());
    }

    @Test
    void theSchemaSaysEveryBoundItCanAndARuleIsWhatTheImportsAnswerMayGive() {
        JsonNode schema = JSON.readTree(REVIEWED.material().schema());
        assertEquals(List.of("suggestions", "look", "notes"), names(schema.get("required")));
        assertFalse(schema.get("additionalProperties").asBoolean());

        JsonNode suggestion = schema.at("/properties/suggestions/items");
        assertEquals(List.of("remove", "add", "why"), names(suggestion.get("required")));
        assertFalse(suggestion.get("additionalProperties").asBoolean());
        JsonNode removed = suggestion.at("/properties/remove/items");
        assertEquals("integer", removed.get("type").asString());
        assertEquals(List.of(1, 4), List.of(removed.get("minimum").asInt(), removed.get("maximum").asInt()));
        assertEquals(1, suggestion.at("/properties/why/minLength").asInt());

        JsonNode added = suggestion.at("/properties/add/items");
        assertEquals(List.of("before", "rule"), names(added.get("required")));
        JsonNode asked = JSON.readTree(new Asked(ASKED.categories(), ASKED.accounts(), ASKED.rules(),
                ASKED.transactions()).material().schema());
        assertEquals(asked.at("/properties/rules/items/properties/before"), added.at("/properties/before"));
        assertEquals(asked.at("/properties/rules/items/properties/rule"), added.at("/properties/rule"));
        assertEquals(asked.at("/properties/look"), schema.at("/properties/look"));
    }

    @Test
    void theTwoSystemPromptsSayTheSameOfHowRulesWorkOfTheMaskAndOfTheNumbersThePersonNeverSees() {
        assertEquals(between(Prompts.SYSTEM, "# How rules work", "# What you are given"),
                between(Prompts.REVIEW, "# How rules work", "# What you are given"));
        assertEquals(between(Prompts.SYSTEM, "Dates and amounts are real.", "# What to answer"),
                between(Prompts.REVIEW, "Dates and amounts are real.", "# What to answer"));
        String numbers = "- The person never sees the numbers of the rules and the transactions. The numbers are "
                + "for the fields of your answer only: ";
        assertTrue(Prompts.SYSTEM.contains(numbers) && Prompts.REVIEW.contains(numbers + "`remove` and `before`."),
                Prompts.REVIEW);
        for (Field field : Field.values()) {
            assertTrue(Prompts.REVIEW.contains("`" + field.tag() + "`"), field.tag());
        }
        for (String operator : Field.DESCRIPTION.operators()) {
            assertTrue(Prompts.REVIEW.contains("`" + operator + "`"), operator);
        }
    }

    private static String between(String text, String from, String to) {
        return text.substring(text.indexOf(from), text.indexOf(to));
    }

    private static List<String> names(JsonNode array) {
        return array.valueStream().map(JsonNode::asString).toList();
    }
}
