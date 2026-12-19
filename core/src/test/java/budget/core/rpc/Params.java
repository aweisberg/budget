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

package budget.core.rpc;

import budget.core.budget.Period;
import budget.core.view.ProtocolJson;
import java.time.YearMonth;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The params of a request, or an object within them, made from values: names and values in turn, kept in
 * the order given. Jackson writes the JSON. A value is text, a number, a boolean, null, a list, another
 * {@code Params} or a node the core sent, such as a row's ref.
 */
final class Params {
    private static final ProtocolJson JSON = new ProtocolJson();

    private final ObjectNode node;

    private Params(ObjectNode node) {
        this.node = node;
    }

    static Params of(Object... namesAndValues) {
        return new Params(JSON.mapper().createObjectNode()).with(namesAndValues);
    }

    /** The period (03 §4.3) as params name it: {@code from} and {@code to}. */
    static Params of(Period period) {
        return of("from", period.first().toString(), "to", period.last().toString());
    }

    /** A calendar month's two dates. */
    static Params month(YearMonth month) {
        return of(Period.of(month));
    }

    /** {@code month} is as {@code 2026-03}. */
    static Params month(String month) {
        return month(YearMonth.parse(month));
    }

    /** A calendar year's two dates. */
    static Params year(int year) {
        return of(Period.ofYear(year));
    }

    /** The params of a call the core wrote. */
    static Params from(JsonNode object) {
        return new Params(((ObjectNode) object).deepCopy());
    }

    /** These and then {@code namesAndValues}; a name that is here already keeps its place and takes the new value. */
    Params with(Object... namesAndValues) {
        if (namesAndValues.length % 2 != 0) {
            throw new IllegalArgumentException("a name without a value");
        }
        ObjectNode out = node.deepCopy();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            out.set((String) namesAndValues[i], tree(namesAndValues[i + 1]));
        }
        return new Params(out);
    }

    /** These and then those of {@code more}. */
    Params with(Params more) {
        ObjectNode out = node.deepCopy();
        more.node.properties().forEach(p -> out.set(p.getKey(), p.getValue().deepCopy()));
        return new Params(out);
    }

    /** The object, as a tree of its own. */
    ObjectNode node() {
        return node.deepCopy();
    }

    private static JsonNode tree(Object value) {
        return switch (value) {
            case null -> JSON.mapper().nullNode();
            case Params p -> p.node();
            case JsonNode n -> n.deepCopy();
            case List<?> list -> JSON.mapper().createArrayNode().addAll(list.stream().map(Params::tree).toList());
            default -> JSON.mapper().valueToTree(value);
        };
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Params p && node.equals(p.node);
    }

    @Override
    public int hashCode() {
        return node.hashCode();
    }

    /** The object as JSON. */
    @Override
    public String toString() {
        return JSON.write(node);
    }
}
