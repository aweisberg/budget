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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.budget.Period;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.StreamSupport;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * What a method answered, as a test reads it: what was said, the form with its errors and what it is filled
 * with, the screen with its actions and blocks, and a list as rows whose cells are read by field name. Each
 * view is over the JSON the dispatcher wrote, which {@code node()} gives for what has no method here, and two
 * views are equal when their JSON is.
 */
record Shown(JsonNode node) {
    String nav() {
        return node.get("nav").stringValue();
    }

    Screen screen() {
        return new Screen(Objects.requireNonNull(node.get("screen"), () -> "no screen in " + node));
    }

    /** The form of a result that leaves the screen as it is. */
    Form form() {
        assertEquals("none", nav());
        return new Form(Objects.requireNonNull(node.get("form"), () -> "no form in " + node));
    }

    JsonNode message() {
        return node.get("message");
    }

    /** The file of a result that is nothing else (05 §4). */
    Download download() {
        assertEquals(List.of("nav", "download"), List.copyOf(node.propertyNames()));
        assertEquals("none", nav());
        JsonNode file = node.get("download");
        return new Download(file.get("name").stringValue(), file.get("media_type").stringValue(),
                new String(Base64.getDecoder().decode(file.get("data_b64").stringValue()), StandardCharsets.UTF_8));
    }

    record Download(String name, String mediaType, String text) {}

    /** What a list's {@code more} call answers (05 §12): rows, and nothing else but the call for the next. */
    Rows rows() {
        assertEquals(List.of("nav", "rows"), List.copyOf(node.propertyNames()));
        assertEquals("none", nav());
        return new Rows(node.get("rows"));
    }

    /** The rows after those a list has, and the call that answers the ones after these, null at the end. */
    record Rows(JsonNode node) {
        List<JsonNode> rows() {
            return each(node.get("rows"));
        }

        JsonNode more() {
            return node.get("more");
        }
    }

    /** What a change answers: {@code reload} and one line. */
    String said() {
        return said("reload");
    }

    /** The one line of a result that says something and navigates as {@code nav}. */
    String said(String nav) {
        return said(nav, "info");
    }

    /** The one line of a result that warns and navigates as {@code nav}. */
    String warned(String nav) {
        return said(nav, "warn");
    }

    private String said(String nav, String level) {
        assertEquals(nav, nav());
        assertEquals(level, message().get("level").stringValue());
        return message().get("text").stringValue();
    }

    static String text(JsonNode cell) {
        return cell.isString() ? cell.stringValue() : cell.get("text").stringValue();
    }

    /** What each of {@code cells} shows, in order. */
    static List<String> texts(JsonNode cells) {
        return each(cells).stream().map(Shown::text).toList();
    }

    /** A cell that shows money, in cents. */
    static long cents(JsonNode cell) {
        String t = text(cell);
        long v = Long.parseLong(t.replaceAll("[-$,.]", ""));
        return t.startsWith("-") ? -v : v;
    }

    /** A cell that shows a count. */
    static long number(JsonNode cell) {
        return Long.parseLong(text(cell).replace(",", ""));
    }

    private static List<JsonNode> each(JsonNode array) {
        return StreamSupport.stream(array.spliterator(), false).toList();
    }

    private static List<String> names(JsonNode array, String property) {
        return each(array).stream().map(x -> x.get(property).stringValue()).toList();
    }

    /** The text under {@code name}, null when there is none. */
    private static String string(JsonNode node, String name) {
        JsonNode value = node.get(name);
        return value == null ? null : value.stringValue();
    }

    record Screen(JsonNode node) {
        String title() {
            return string(node, "title");
        }

        String subtitle() {
            return string(node, "subtitle");
        }

        String status() {
            return string(node, "status");
        }

        /** The call that makes the screen again. */
        JsonNode source() {
            return node.get("source");
        }

        /** The params of {@link #source}. */
        JsonNode params() {
            return source().get("params");
        }

        /** The period the params name by {@code from} and {@code to}. */
        Period period() {
            return new Period(LocalDate.parse(params().get("from").stringValue()),
                    LocalDate.parse(params().get("to").stringValue()));
        }

        /** The calendar month that the period of the params is, as {@code 2026-03}. */
        String month() {
            assertTrue(period().isMonth(), () -> period() + " is no month");
            return YearMonth.from(period().first()).toString();
        }

        /** The calendar year that the period of the params is. */
        int year() {
            assertTrue(period().isYear(), () -> period() + " is no year");
            return period().first().getYear();
        }

        /** The action with that id, null when the screen has none. */
        JsonNode action(String id) {
            return each(node.get("actions")).stream().filter(a -> a.get("id").stringValue().equals(id)).findFirst()
                    .orElse(null);
        }

        /** The call of the action with that id. */
        JsonNode call(String action) {
            return action(action).get("call");
        }

        List<String> actionIds() {
            return names(node.get("actions"), "id");
        }

        /** The label of the action with that id. */
        String label(String action) {
            return action(action).get("label").stringValue();
        }

        /** How many transactions the status counts: the number it starts with. */
        int counted() {
            return Integer.parseInt(status().split(" ")[0].replace(",", ""));
        }

        /** The key of each action, in order. */
        List<String> keys() {
            return names(node.get("actions"), "key");
        }

        List<JsonNode> blocks() {
            return each(node.get("blocks"));
        }

        List<JsonNode> blocks(String type) {
            return blocks().stream().filter(b -> b.get("type").stringValue().equals(type)).toList();
        }

        /** The type of each block, in order. */
        List<String> types() {
            return names(node.get("blocks"), "type");
        }

        List<ListView> lists() {
            return blocks("list").stream().map(ListView::new).toList();
        }

        /** The first list. */
        ListView list() {
            return lists().getFirst();
        }

        /** What the screen says of Claude: the lines of its text blocks that begin with the name. */
        List<String> ofClaude() {
            return blocks("text").stream().map(b -> Shown.texts(b.get("lines")))
                    .filter(lines -> lines.getFirst().startsWith("Claude")).flatMap(List::stream).toList();
        }

        /** The refresh the screen asks for, as it is written; empty where it asks for none. */
        Optional<String> refresh() {
            return Optional.ofNullable(node.get("refresh")).map(Object::toString);
        }

        /** The {@code more} call of the screen's list that has one: the first, if several do. */
        JsonNode more() {
            return lists().stream().map(ListView::more).filter(Objects::nonNull).findFirst()
                    .orElseThrow(() -> new AssertionError("no list with more in " + node));
        }

        /** The first list with a field of that name, null when the screen has none. */
        ListView listWith(String field) {
            return lists().stream().filter(l -> l.has(field)).findFirst().orElse(null);
        }

        /** The items of the first stats block, by label. */
        Map<String, JsonNode> stats() {
            Map<String, JsonNode> out = new LinkedHashMap<>();
            blocks("stats").getFirst().get("items").forEach(i -> out.put(i.get("label").stringValue(), i));
            return out;
        }

        /** The amount of the item with that label in the first stats block, in cents. */
        long stat(String label) {
            return cents(stats().get(label).get("value"));
        }

        /** What the item with that label in the first stats block shows. */
        String statText(String label) {
            return text(stats().get(label).get("value"));
        }

        /** The count the item with that label in the first stats block shows. */
        long statCount(String label) {
            return number(stats().get(label).get("value"));
        }

        /**
         * What the month of a budget screen spent: with a budget, without one, and without a category. Under
         * a plan that is what the total of its list spent.
         */
        long spending() {
            return stats().containsKey("Total") ? listWith("target").totals().getFirst().cents("spent")
                    : stat("Spent") + stat("Unbudgeted") + stat("Uncategorized");
        }

        /** The total rows of a list of transactions, label to cents, in order. */
        Map<String, Long> totals() {
            Map<String, Long> out = new LinkedHashMap<>();
            list().totals().forEach(r -> out.put(r.text("merchant"), r.cents("amount")));
            return out;
        }

        /** The lines of every text block, in order. */
        List<String> texts() {
            return blocks("text").stream().flatMap(b -> Shown.texts(b.get("lines")).stream()).toList();
        }

        /** The items of the first detail block, label to text, over every group. */
        Map<String, String> detail() {
            Map<String, String> out = new LinkedHashMap<>();
            for (JsonNode group : blocks("detail").getFirst().get("groups")) {
                group.get("items").forEach(i -> out.put(i.get("label").stringValue(), text(i.get("value"))));
            }
            return out;
        }

        /** The values of the detail group with that title, by label, whichever detail block it is in. */
        Map<String, JsonNode> group(String title) {
            Map<String, JsonNode> out = new LinkedHashMap<>();
            blocks("detail").stream().flatMap(b -> each(b.get("groups")).stream())
                    .filter(g -> g.has("title") && g.get("title").stringValue().equals(title))
                    .forEach(g -> g.get("items").forEach(i -> out.put(i.get("label").stringValue(), i.get("value"))));
            return out;
        }
    }

    /** A list block. */
    record ListView(JsonNode node) {
        /** The name of each field, in order. */
        List<String> fields() {
            return names(node.get("fields"), "name");
        }

        /** The heading of each field, in order. */
        List<String> titles() {
            return names(node.get("fields"), "title");
        }

        boolean has(String field) {
            return fields().contains(field);
        }

        /** The call that answers the rows after these, null for a list that is whole. */
        JsonNode more() {
            return node.get("more");
        }

        private JsonNode field(String name) {
            return each(node.get("fields")).stream().filter(f -> f.get("name").stringValue().equals(name))
                    .findFirst().orElseThrow();
        }

        /** The call that sorts the list by that field. */
        JsonNode sort(String field) {
            return field(field).get("sort").get("call");
        }

        /** What the field says a click on its header does. */
        String sortHint(String field) {
            return field(field).get("sort").get("hint").stringValue();
        }

        /** Each field the list says it is sorted by, with the way: one at most. */
        Map<String, String> sorted() {
            Map<String, String> out = new LinkedHashMap<>();
            each(node.get("fields")).stream().filter(f -> f.has("sorted"))
                    .forEach(f -> out.put(f.get("name").stringValue(), f.get("sorted").stringValue()));
            return out;
        }

        /** The list with {@code rows} after its last row that is no total, and {@code more} as its call. */
        ListView with(Rows rows) {
            ObjectNode out = (ObjectNode) node.deepCopy();
            ArrayNode all = (ArrayNode) out.get("rows");
            int at = all.size();
            while (at > 0 && all.get(at - 1).get("kind").stringValue().equals("total")) {
                at--;
            }
            for (JsonNode row : rows.rows()) {
                all.insert(at++, row);
            }
            if (rows.more() == null) {
                out.remove("more");
            } else {
                out.set("more", rows.more());
            }
            return new ListView(out);
        }

        /** Every row, in order. */
        List<Line> lines() {
            List<String> names = fields();
            List<Line> out = new ArrayList<>();
            for (JsonNode row : node.get("rows")) {
                Map<String, JsonNode> cells = new LinkedHashMap<>();
                for (int i = 0; i < names.size(); i++) {
                    cells.put(names.get(i), row.get("cells").get(i));
                }
                out.add(new Line(row.get("kind").stringValue(), row.path("id").asString(null), row.get("ref"), cells));
            }
            return out;
        }

        private List<Line> ofKind(String kind) {
            return lines().stream().filter(l -> l.kind().equals(kind)).toList();
        }

        List<Line> data() {
            return ofKind("data");
        }

        List<Line> totals() {
            return ofKind("total");
        }

        /** The id of each data row, in order. */
        List<String> ids() {
            return data().stream().map(Line::id).toList();
        }

        /** The data row with that id, null when the list does not hold it. */
        Line row(String id) {
            return data().stream().filter(l -> id.equals(l.id())).findFirst().orElse(null);
        }

        Line row(long id) {
            return row(Long.toString(id));
        }

        /** What the data rows show in that field, in order. */
        List<String> column(String field) {
            return data().stream().map(l -> l.text(field)).toList();
        }
    }

    /** One row of a list: its cells by field name. */
    record Line(String kind, String id, JsonNode ref, Map<String, JsonNode> cells) {
        JsonNode cell(String field) {
            return cells.get(field);
        }

        String text(String field) {
            return Shown.text(cell(field));
        }

        long cents(String field) {
            return Shown.cents(cell(field));
        }

        long number(String field) {
            return Shown.number(cell(field));
        }

        /** The style of the cell, empty when it has none. */
        String style(String field) {
            return cell(field).path("style").asString("");
        }

        /** What every cell shows, in order. */
        List<String> texts() {
            return cells.values().stream().map(Shown::text).toList();
        }

        /** The category the row names, null when it names none. */
        Long category() {
            return ref == null || !ref.has("category") ? null : ref.get("category").asLong();
        }
    }

    record Form(JsonNode node) {
        String title() {
            return string(node, "title");
        }

        String submitLabel() {
            return string(node, "submit_label");
        }

        /** The call that sends the form. */
        JsonNode submit() {
            return node.get("submit");
        }

        /** The name of each field, in order. */
        List<String> fields() {
            return names(node.get("fields"), "name");
        }

        JsonNode field(String name) {
            return each(node.get("fields")).stream().filter(x -> x.get("name").stringValue().equals(name)).findFirst()
                    .orElseThrow(() -> new AssertionError("no field " + name + " in " + fields()));
        }

        /** What the field holds, null when it holds nothing. */
        JsonNode value(String field) {
            return field(field).get("value");
        }

        /** The errors, field name to message. */
        Map<String, String> errors() {
            Map<String, String> out = new LinkedHashMap<>();
            for (JsonNode field : node.get("fields")) {
                if (field.has("error")) {
                    out.put(field.get("name").stringValue(), field.get("error").stringValue());
                }
            }
            return out;
        }

        /** What each field holds as text, by name; empty for a field that holds nothing. */
        Map<String, String> filled() {
            Map<String, String> out = new LinkedHashMap<>();
            node.get("fields").forEach(x -> out.put(x.get("name").stringValue(), x.path("value").asString("")));
            return out;
        }

        /** What each field holds as the form would send it, by name. */
        ObjectNode values() {
            ObjectNode out = JsonNodeFactory.instance.objectNode();
            node.get("fields").forEach(x -> out.set(x.get("name").stringValue(), x.get("value")));
            return out;
        }

        /** The values a choice field offers, in order. */
        List<String> options(String field) {
            return names(field(field).get("options"), "value");
        }

        /** The label of each option of a choice field, in order. */
        List<String> labels(String field) {
            return names(field(field).get("options"), "label");
        }

        /** The hint of each option of a choice field, in order. */
        List<String> hints(String field) {
            return names(field(field).get("options"), "hint");
        }

        /** The lines of text above the fields. */
        List<String> lines() {
            return Shown.texts(node.get("text"));
        }
    }
}
