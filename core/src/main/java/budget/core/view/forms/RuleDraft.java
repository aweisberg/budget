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

package budget.core.view.forms;

import budget.core.classify.Condition;
import budget.core.classify.Field;
import budget.core.classify.InvalidRule;
import budget.core.classify.RuleSpec;
import budget.core.model.DomainException;
import budget.core.view.screens.RuleWords;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What is typed into the rule form, as text: {@link #ROWS} condition rows, each a field, an operator and a
 * value, then the category's id, the merchant name and the note. A row whose field is empty is not used. The
 * form's fields are named {@code field1}, {@code op1}, {@code value1} up to {@code value4}, then
 * {@code category}, {@code merchant} and {@code note}.
 */
public record RuleDraft(List<Row> rows, String category, String merchant, String note) {
    /** The form holds this many conditions: the protocol's form has no way to add a row. */
    public static final int ROWS = RuleSpec.FORM_CONDITIONS;
    public static final String CATEGORY = "category";
    public static final String MERCHANT = "merchant";
    public static final String NOTE = "note";
    /** Every operator a condition may have, as JSON spells them, in the order the form offers them. */
    public static final List<String> OPERATORS = Field.DESCRIPTION.operators();
    /** The operator a row starts on. */
    public static final String FIRST_OPERATOR = "contains";

    private static final Row UNUSED = new Row("", FIRST_OPERATOR, "");

    /** One condition as typed. */
    public record Row(String field, String op, String value) {
        boolean used() {
            return !field.isEmpty();
        }
    }

    /** The rule the draft makes, or why not: a message for each form field that is wrong, by field name. */
    public record Checked(RuleSpec spec, Map<String, String> errors) {}

    public RuleDraft {
        rows = new ArrayList<>(rows);
        if (rows.size() > ROWS) {
            throw new DomainException("This rule has " + rows.size() + " conditions and the form holds " + ROWS
                    + ", so it cannot be edited here.");
        }
        while (rows.size() < ROWS) {
            rows.add(UNUSED);
        }
        rows = List.copyOf(rows);
    }

    public static String field(int row) {
        return "field" + row;
    }

    public static String op(int row) {
        return "op" + row;
    }

    public static String value(int row) {
        return "value" + row;
    }

    /** The draft a form's submit carries; a field it leaves out, or sends as null, is empty. */
    public static RuleDraft of(Map<String, String> values) {
        List<Row> rows = new ArrayList<>();
        for (int n = 1; n <= ROWS; n++) {
            String op = text(values, op(n));
            rows.add(new Row(text(values, field(n)).strip(), op.isEmpty() ? FIRST_OPERATOR : op,
                    text(values, value(n))));
        }
        return new RuleDraft(rows, text(values, CATEGORY).strip(), text(values, MERCHANT), text(values, NOTE));
    }

    private static String text(Map<String, String> values, String name) {
        String typed = values.get(name);
        return typed == null ? "" : typed;
    }

    /** The draft that says what a rule says. */
    public static RuleDraft of(RuleSpec spec) {
        return starting(spec.conditions(), spec.categoryId(), spec.merchantName(), spec.note());
    }

    /** A draft with these conditions; {@code categoryId}, {@code merchant} and {@code note} may be null. */
    public static RuleDraft starting(List<Condition> conditions, Long categoryId, String merchant, String note) {
        return new RuleDraft(
                conditions.stream().map(c -> new Row(c.field().tag(), c.operator(), c.value())).toList(),
                categoryId == null ? "" : Long.toString(categoryId), merchant == null ? "" : merchant,
                note == null ? "" : note);
    }

    /** What the draft holds, by form field name, leaving out the rows not used and the fields left empty. */
    public Map<String, Object> values() {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int n = 1; n <= ROWS; n++) {
            Row r = rows.get(n - 1);
            if (r.used() || !r.value().isBlank()) {
                out.put(field(n), r.field());
                out.put(op(n), r.op());
                out.put(value(n), r.value());
            }
        }
        if (!category.isEmpty()) {
            out.put(CATEGORY, category);
        }
        if (!merchant.isBlank()) {
            out.put(MERCHANT, merchant);
        }
        if (!note.isBlank()) {
            out.put(NOTE, note);
        }
        return out;
    }

    /**
     * Reads the draft as a rule. Whatever a rule refuses comes back as the error of the field that is wrong, so
     * does an account that is not one of {@code accountIds}, which a rule by itself would accept and never match.
     */
    public Checked check(Collection<String> accountIds) {
        Map<String, String> errors = new LinkedHashMap<>();
        List<Condition> conditions = new ArrayList<>();
        for (int n = 1; n <= ROWS; n++) {
            Row r = rows.get(n - 1);
            if (!r.used()) {
                if (!r.value().isBlank()) {
                    errors.put(field(n), "Choose what this condition tests, or clear its value.");
                }
                continue;
            }
            Field field;
            try {
                field = Field.parse(r.field());
            } catch (InvalidRule e) {
                errors.put(field(n), e.getMessage());
                continue;
            }
            if (!field.operators().contains(r.op())) {
                errors.put(op(n), "For " + field.tag() + " choose " + oneOf(field.operators()) + ".");
                continue;
            }
            try {
                conditions.add(condition(field, r.op(), r.value(), accountIds));
            } catch (InvalidRule e) {
                errors.put(value(n), e.getMessage());
            }
        }
        Long categoryId = null;
        if (!category.isEmpty()) {
            try {
                categoryId = Long.valueOf(category);
            } catch (NumberFormatException e) {
                errors.put(CATEGORY, "Choose one of the categories listed.");
            }
        }
        if (!errors.isEmpty()) {
            return new Checked(null, errors);
        }
        try {
            return new Checked(new RuleSpec(conditions, categoryId, merchant, note), errors);
        } catch (InvalidRule e) {
            errors.put(conditions.isEmpty() ? field(1) : CATEGORY, e.getMessage());
            return new Checked(null, errors);
        }
    }

    private static Condition condition(Field field, String op, String value, Collection<String> accountIds) {
        if (field != Field.ACCOUNT) {
            return Condition.text(field, op, value.isBlank() ? "" : value);
        }
        String id = value.strip();
        if (!id.isEmpty() && !accountIds.contains(id)) {
            throw new InvalidRule("There is no account “" + id + "”. The accounts are "
                    + String.join(", ", accountIds) + ".");
        }
        return Condition.text(field, op, id);
    }

    /** {@code equals}; {@code contains, equals, starts with, ends with or matches}. */
    private static String oneOf(List<String> operators) {
        List<String> words = operators.stream().map(RuleWords::operator).toList();
        return words.size() == 1 ? words.getFirst()
                : String.join(", ", words.subList(0, words.size() - 1)) + " or " + words.getLast();
    }
}
