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

import static budget.core.model.Words.word;

import budget.core.assist.Material.CategoryLine;
import budget.core.assist.Material.FoundLine;
import budget.core.assist.Material.LookedLine;
import budget.core.assist.Material.RuleLine;
import budget.core.classify.Field;
import budget.core.classify.Mask;
import budget.core.classify.RuleSpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import tools.jackson.databind.json.JsonMapper;

/**
 * How the lines that both materials have are written, in a prompt and in a schema: a section of lines of
 * JSON, a category, a rule, a transaction with what decides it, what was looked for; and the parts of an
 * answer's schema that say what a rule and a look may be.
 */
final class Wire {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private Wire() {}

    static void section(StringBuilder out, String name, List<Map<String, Object>> items) {
        out.append('<').append(name).append(">\n")
                .append(items.isEmpty() ? "(none)"
                        : items.stream().map(JSON::writeValueAsString).collect(Collectors.joining("\n")))
                .append("\n</").append(name).append(">\n\n");
    }

    static String json(Map<String, Object> object) {
        return JSON.writeValueAsString(object);
    }

    static List<Map<String, Object>> categories(List<CategoryLine> categories) {
        return categories.stream().map(c -> ordered("name", c.name(), "group", c.group(), "kind", word(c.kind())))
                .toList();
    }

    static List<Map<String, Object>> rules(List<RuleLine> rules) {
        return rules.stream().map(Wire::line).toList();
    }

    private static Map<String, Object> line(RuleLine r) {
        Map<String, Object> out = ordered("n", r.n(), "conditions", r.conditions().stream()
                .map(c -> ordered("field", c.field(), "op", c.op(), "value", c.value())).toList());
        putText(out, "category", r.category());
        putText(out, "merchant", r.merchant());
        if (!r.enabled()) {
            out.put("enabled", false);
        }
        out.put("decides", r.decides());
        if (r.names() != null) {
            out.put("names", r.names());
        }
        return out;
    }

    /** A line for each look, each followed by the lines of what it found. */
    static List<Map<String, Object>> looked(List<LookedLine> looked) {
        List<Map<String, Object>> lines = new ArrayList<>();
        for (LookedLine l : looked) {
            Map<String, Object> line = ordered("looked_for", l.text(), "months", l.months(), "found", l.inAll());
            if (l.found().size() < l.inAll()) {
                line.put("shown", l.found().size());
            }
            putText(line, "why", l.trouble());
            lines.add(line);
            l.found().forEach(f -> lines.add(line(f)));
        }
        return lines;
    }

    static Map<String, Object> line(FoundLine f) {
        Map<String, Object> out = ordered("date", f.date().toString(), "amount", f.amount(), "account", f.account(),
                "description", f.description());
        putText(out, "merchant", f.merchant());
        out.put("decided", f.decided());
        putText(out, "category", f.category());
        return out;
    }

    static void putText(Map<String, Object> out, String name, String text) {
        if (text != null) {
            out.put(name, text);
        }
    }

    /** The rule whose text still holds a digit after the mask, as {@code rule n}. */
    static Optional<String> digitLeftInRules(List<RuleLine> rules) {
        for (RuleLine r : rules) {
            List<String> texts = new ArrayList<>(r.conditions().stream().map(Material.ConditionLine::value).toList());
            texts.add(r.merchant() == null ? "" : r.merchant());
            if (texts.stream().anyMatch(Mask::holdsDigit)) {
                return Optional.of("rule " + r.n());
            }
        }
        return Optional.empty();
    }

    /** The look that found a transaction whose text still holds a digit after the mask. */
    static Optional<String> digitLeftInLooked(List<LookedLine> looked) {
        for (LookedLine l : looked) {
            if (l.found().stream().anyMatch(Wire::digitLeft)) {
                return Optional.of("a transaction found for look " + (looked.indexOf(l) + 1));
            }
        }
        return Optional.empty();
    }

    static boolean digitLeft(FoundLine f) {
        return Mask.holdsDigit(f.description()) || f.merchant() != null && Mask.holdsDigit(f.merchant());
    }

    static Map<String, Object> text() {
        return ordered("type", "string", "minLength", 1);
    }

    /** A number of one of {@code rules} rules, or null. With none sent no number is valid. */
    static Map<String, Object> ruleNumberOrNull(int rules) {
        return ordered("type", List.of("integer", "null"), "minimum", 1, "maximum", rules);
    }

    /**
     * A rule as an answer gives one: a category that is one of those listed, as many conditions as the rule
     * form holds, and no condition that holds the mask's mark.
     */
    static Map<String, Object> rule(List<CategoryLine> categories) {
        Map<String, Object> condition = closed(Map.of(), ordered(
                "field", ordered("type", "string", "enum", Arrays.stream(Field.values()).map(Field::tag).toList()),
                "op", ordered("type", "string", "enum", Field.DESCRIPTION.operators()),
                "value", unmarked()));
        return closed(ordered("category", category(categories), "merchant", text()), ordered(
                "conditions", ordered("type", "array", "items", condition, "minItems", 1,
                        "maxItems", RuleSpec.FORM_CONDITIONS)));
    }

    static Map<String, Object> category(List<CategoryLine> categories) {
        return ordered("type", "string", "enum", categories.stream().map(CategoryLine::name).toList());
    }

    /** At most {@link Look#MOST} looks, each a text without the mask's mark and a number of months. */
    static Map<String, Object> looks() {
        return ordered("type", "array", "items", closed(Map.of(), ordered("text", unmarked(),
                "months", ordered("type", "integer", "minimum", 1, "maximum", Look.MOST_MONTHS))),
                "maxItems", Look.MOST);
    }

    private static Map<String, Object> unmarked() {
        return ordered("type", "string", "minLength", 1, "pattern", "^[^" + Mask.DIGITS + "]*$");
    }

    /** An object with exactly these properties, the required ones first. */
    static Map<String, Object> closed(Map<String, Object> optional, Map<String, Object> required) {
        Map<String, Object> properties = new LinkedHashMap<>(required);
        properties.putAll(optional);
        return ordered("type", "object", "properties", properties, "required", List.copyOf(required.keySet()),
                "additionalProperties", false);
    }

    static Map<String, Object> ordered(Object... namesAndValues) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            out.put((String) namesAndValues[i], namesAndValues[i + 1]);
        }
        return out;
    }
}
