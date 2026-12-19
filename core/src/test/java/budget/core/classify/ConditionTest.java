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

import budget.core.classify.Condition.RegexMatch;
import budget.core.classify.Condition.TextMatch;
import budget.core.classify.Condition.TextOp;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ConditionTest {
    /** Invented: a card charge whose source gave a merchant. */
    static final TxnFacts CHARGE = new TxnFacts("WILLOW KETTLE CAFE BRAMBLETON OH", "Willow Kettle", "citi-card",
            -1425);

    static final List<Field> TEXT_FIELDS = List.of(Field.DESCRIPTION, Field.MERCHANT);

    private static boolean matches(Condition c, TxnFacts facts) {
        return c.compile().test(facts);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "description     | CONTAINS    | kettle cafe          | true",
        "description     | CONTAINS    | KETTLE  CAFE         | false",
        "description     | EQUALS      | willow kettle cafe brambleton oh | true",
        "description     | EQUALS      | WILLOW KETTLE CAFE   | false",
        "description     | STARTS_WITH | Willow               | true",
        "description     | STARTS_WITH | KETTLE               | false",
        "description     | ENDS_WITH   | brambleton oh        | true",
        "description     | ENDS_WITH   | BRAMBLETON           | false",
        "merchant        | CONTAINS    | LOW KET              | true",
        "merchant        | CONTAINS    | CAFE                 | false",
        "merchant        | EQUALS      | WILLOW KETTLE        | true",
        "merchant        | EQUALS      | Willow               | false",
        "merchant        | STARTS_WITH | will                 | true",
        "merchant        | STARTS_WITH | kettle               | false",
        "merchant        | ENDS_WITH   | KETTLE               | true",
        "merchant        | ENDS_WITH   | Willow               | false",
        "account         | EQUALS      | citi-card            | true",
        "account         | EQUALS      | Citi-Card            | true",
        "account         | EQUALS      | citi                 | false"
    })
    void textOperatorsIgnoreCase(String field, TextOp op, String value, boolean expected) {
        assertEquals(expected, matches(new TextMatch(Field.parse(field), op, value), CHARGE));
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
        "description     ; KETTLE (CAFE|DINER)  ; true",
        "description     ; ^kettle              ; false",
        "description     ; ^willow.*oh$         ; true",
        "description     ; \\d                  ; false",
        "merchant        ; w+                   ; true",
        "merchant        ; ^kettle$             ; false"
    })
    void regexFindsAnywhereIgnoringCase(String field, String pattern, boolean expected) {
        assertEquals(expected, matches(new RegexMatch(Field.parse(field), pattern), CHARGE));
    }

    @Test
    void everyTextFieldTakesEveryTextOperator() {
        for (Field f : TEXT_FIELDS) {
            for (TextOp op : TextOp.values()) {
                assertEquals(f, new TextMatch(f, op, "x").field());
            }
            assertEquals("regex", new RegexMatch(f, "x").operator());
        }
    }

    @Test
    void anOperatorTheFieldDoesNotTakeIsRefused() {
        for (TextOp op : List.of(TextOp.CONTAINS, TextOp.STARTS_WITH, TextOp.ENDS_WITH)) {
            assertEquals("The field account does not take “" + new TextMatch(Field.DESCRIPTION, op, "x").operator()
                    + "”. The field account takes equals.", invalidRule(() -> new TextMatch(Field.ACCOUNT, op, "x")));
        }
        assertEquals("The field account does not take “regex”. The field account takes equals.",
                invalidRule(() -> new RegexMatch(Field.ACCOUNT, "x")));
    }

    @Test
    void anInvalidPatternIsRefusedWithItsFault() {
        assertEquals("“(cafe” is not a valid pattern: Unclosed group.",
                invalidRule(() -> new RegexMatch(Field.DESCRIPTION, "(cafe")));
    }

    @Test
    void anEmptyValueIsRefused() {
        assertEquals("A condition on merchant needs a value.",
                invalidRule(() -> new TextMatch(Field.MERCHANT, TextOp.CONTAINS, "")));
        assertEquals("A regex condition on description needs a pattern.",
                invalidRule(() -> new RegexMatch(Field.DESCRIPTION, "")));
    }

    @Test
    void fieldsAreSpelledAsTheyAreRead() {
        for (String tag : List.of("description", "merchant", "account")) {
            assertEquals(tag, Field.parse(tag).tag());
        }
        for (String tag : List.of("amount", "attr:cardholder", "Description")) {
            assertEquals("There is no field “" + tag + "”: a condition tests description, merchant or account.",
                    invalidRule(() -> Field.parse(tag)));
        }
    }
}
