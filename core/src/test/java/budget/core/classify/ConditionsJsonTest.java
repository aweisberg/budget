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
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.classify.Condition.RegexMatch;
import budget.core.classify.Condition.TextMatch;
import budget.core.classify.Condition.TextOp;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ConditionsJsonTest {
    /** The example of 03 §2.1, without its condition on the amount, which is no field any more. */
    static final String DESIGN = "{\"all\":["
            + "{\"field\":\"description\",\"op\":\"contains\",\"value\":\"WILLOW KETTLE\"},"
            + "{\"field\":\"account\",\"op\":\"equals\",\"value\":\"citi-card\"}]}";

    @Test
    void theDesignsExampleReadsAndWritesBack() {
        List<Condition> read = ConditionsJson.read(DESIGN);
        assertEquals(List.of(new TextMatch(Field.DESCRIPTION, TextOp.CONTAINS, "WILLOW KETTLE"),
                new TextMatch(Field.ACCOUNT, TextOp.EQUALS, "citi-card")), read);
        assertEquals(DESIGN, ConditionsJson.write(read));
    }

    @Test
    void everyOperatorOnEveryFieldRoundTrips() {
        List<Condition> all = new ArrayList<>();
        for (Field f : ConditionTest.TEXT_FIELDS) {
            for (TextOp op : TextOp.values()) {
                all.add(new TextMatch(f, op, "Kettle \"quoted\" \\ é"));
            }
            all.add(new RegexMatch(f, "^a\\d+ (b|c)$"));
        }
        all.add(new TextMatch(Field.ACCOUNT, TextOp.EQUALS, "citi-card"));
        String json = ConditionsJson.write(all);
        assertEquals(all, ConditionsJson.read(json));
        assertEquals(json, ConditionsJson.write(ConditionsJson.read(json)));
        assertTrue(json.contains("{\"field\":\"merchant\",\"op\":\"starts_with\",\"value\":"), json);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
        "{'field':'amount','op':'lt','value':-5000} | There is no field “amount”: a condition tests description, "
                + "merchant or account.",
        "{'field':'attr:cardholder','op':'equals','value':'x'} | There is no field “attr:cardholder”: a condition "
                + "tests description, merchant or account.",
        "{'field':'merchant','op':'like','value':'x'} | There is no operator “like”. The field merchant takes "
                + "contains, equals, starts_with, ends_with, regex.",
        "{'field':'account','op':'contains','value':'citi'} | The field account does not take “contains”. The "
                + "field account takes equals.",
        "{'field':'description','op':'regex','value':'[a-'} | “[a-” is not a valid pattern: Illegal character "
                + "range.",
        "{'field':'merchant','op':'equals','value':'x','note':'y'} | A condition is written with a field, an op "
                + "and a value, and nothing else.",
        "{'field':'merchant','op':'equals','min':'x'} | A condition is written with a field, an op and a value, "
                + "and nothing else.",
        "{'field':'merchant','op':'equals','value':5} | The value of a condition on merchant is text.",
        "{'field':'merchant','op':'equals','value':''} | A condition on merchant needs a value.",
        "{'op':'equals','value':'x'} | Each condition needs a field and an op.",
        "'x' | Each condition needs a field and an op."
    })
    void aConditionThatCannotBeMeantIsRefused(String condition, String message) {
        String json = "{\"all\":[" + condition.replace('\'', '"') + "]}";
        assertEquals(message, invalidRule(() -> ConditionsJson.read(json)));
    }

    @Test
    void aRuleWithoutConditionsOrWithoutTheShapeIsRefused() {
        assertEquals("A rule needs at least one condition.", invalidRule(() -> ConditionsJson.read("{\"all\":[]}")));
        for (String json : List.of("[]", "{}", "{\"any\":[]}", "{\"all\":{}}", "{\"all\":[],\"any\":[]}")) {
            assertEquals("Conditions are written as {\"all\": [ ... ]}.", invalidRule(() -> ConditionsJson.read(json)));
        }
        assertEquals("The conditions are not valid JSON.", invalidRule(() -> ConditionsJson.read("{\"all\":[")));
    }
}
