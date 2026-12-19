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

import static budget.core.model.Words.word;

import java.util.Locale;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * One test of a rule (03 §2.1), one record per operator family. A record refuses what could never be saved: an
 * operator its field does not take, an empty value, a pattern that does not compile.
 */
public sealed interface Condition {
    Field field();

    /** The operator as JSON spells it. */
    String operator();

    /** What the field is compared with, as it is written: a text, or a pattern. */
    String value();

    /** The test, built once per rule: a pattern is compiled here and not per transaction. */
    Predicate<TxnFacts> compile();

    enum TextOp { CONTAINS, EQUALS, STARTS_WITH, ENDS_WITH }

    /** The test that {@code operator}, as JSON spells it, names. */
    static Condition text(Field field, String operator, String value) {
        field.requireOperator(operator);
        return operator.equals(RegexMatch.OPERATOR) ? new RegexMatch(field, value)
                : new TextMatch(field, TextOp.valueOf(operator.toUpperCase(Locale.ROOT)), value);
    }

    /** Compares text ignoring case. */
    record TextMatch(Field field, TextOp op, String value) implements Condition {
        public TextMatch {
            Objects.requireNonNull(field, "field");
            Objects.requireNonNull(op, "op");
            field.requireOperator(word(op));
            requireText(value, "A condition on " + field.tag() + " needs a value.");
        }

        @Override
        public String operator() {
            return word(op);
        }

        @Override
        public Predicate<TxnFacts> compile() {
            String want = fold(value);
            Predicate<String> test = switch (op) {
                case CONTAINS -> text -> text.contains(want);
                case EQUALS -> text -> text.equals(want);
                case STARTS_WITH -> text -> text.startsWith(want);
                case ENDS_WITH -> text -> text.endsWith(want);
            };
            return facts -> test.test(fold(field.text(facts)));
        }

        private static String fold(String s) {
            return s.toLowerCase(Locale.ROOT);
        }
    }

    /** {@code java.util.regex} with {@code find}, ignoring case. */
    record RegexMatch(Field field, String pattern) implements Condition {
        public static final String OPERATOR = "regex";

        public RegexMatch {
            Objects.requireNonNull(field, "field");
            field.requireOperator(OPERATOR);
            requireText(pattern, "A regex condition on " + field.tag() + " needs a pattern.");
            try {
                compile(pattern);
            } catch (PatternSyntaxException e) {
                throw new InvalidRule("“" + pattern + "” is not a valid pattern: " + e.getDescription() + ".");
            }
        }

        @Override
        public String operator() {
            return OPERATOR;
        }

        @Override
        public String value() {
            return pattern;
        }

        @Override
        public Predicate<TxnFacts> compile() {
            Pattern compiled = compile(pattern);
            return facts -> compiled.matcher(field.text(facts)).find();
        }

        private static Pattern compile(String pattern) {
            return Pattern.compile(pattern, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        }
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isEmpty()) {
            throw new InvalidRule(message);
        }
    }
}
