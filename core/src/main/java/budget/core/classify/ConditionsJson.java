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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The one reader and writer of {@code conditions_json} (03 §2.1):
 * {@code {"all": [{"field": "description", "op": "contains", "value": "WILLOW KETTLE"},
 * {"field": "account", "op": "equals", "value": "citi-card"}]}}.
 * Reading refuses anything a rule could not mean, with a message fit to show the user.
 */
public final class ConditionsJson {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String ALL = "all";
    private static final String FIELD = "field";
    private static final String OP = "op";
    private static final String VALUE = "value";

    private ConditionsJson() {}

    public static String write(List<Condition> conditions) {
        List<Map<String, Object>> all = new ArrayList<>();
        for (Condition c : conditions) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put(FIELD, c.field().tag());
            m.put(OP, c.operator());
            m.put(VALUE, c.value());
            all.add(m);
        }
        return JSON.writeValueAsString(Map.of(ALL, all));
    }

    /** The conditions in the order written. A rule with none is refused. */
    public static List<Condition> read(String json) {
        JsonNode root;
        try {
            root = JSON.readTree(json);
        } catch (JacksonException e) {
            throw new InvalidRule("The conditions are not valid JSON.");
        }
        if (!root.isObject() || root.size() != 1 || !root.path(ALL).isArray()) {
            throw new InvalidRule("Conditions are written as {\"all\": [ ... ]}.");
        }
        List<Condition> out = new ArrayList<>();
        for (JsonNode node : root.get(ALL)) {
            out.add(condition(node));
        }
        if (out.isEmpty()) {
            throw new InvalidRule(RuleSpec.NO_CONDITIONS);
        }
        return out;
    }

    private static Condition condition(JsonNode node) {
        if (!node.isObject() || !node.path(FIELD).isString() || !node.path(OP).isString()) {
            throw new InvalidRule("Each condition needs a field and an op.");
        }
        Field field = Field.parse(node.get(FIELD).stringValue());
        String op = node.get(OP).stringValue();
        field.requireOperator(op);
        if (node.size() != 3 || !node.has(VALUE)) {
            throw new InvalidRule("A condition is written with a field, an op and a value, and nothing else.");
        }
        if (!node.get(VALUE).isString()) {
            throw new InvalidRule("The value of a condition on " + field.tag() + " is text.");
        }
        return Condition.text(field, op, node.get(VALUE).stringValue());
    }
}
