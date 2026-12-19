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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.view.Action;
import budget.core.view.ProtocolJson;
import budget.core.view.UiResult;
import budget.core.view.screens.HomeScreen;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.io.TempDir;
import org.opentest4j.AssertionFailedError;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

class ProtocolGoldenTest {
    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-03-09T17:04:05.123Z"), ZoneOffset.ofHours(-5));
    private static final ProtocolJson JSON = new ProtocolJson();
    private static final JsonRpcDispatcher DEMO = new JsonRpcDispatcher(Demo.registry(), JSON, CLOCK, "1.0.0");
    private final ProtocolJson json = JSON;
    private final JsonRpcDispatcher dispatcher = DEMO;

    @TempDir
    static Path home;
    static ScreensFixture screens;
    static ScreensFixture empty;
    static ScreensFixture small;
    static ScreensFixture applied;
    static ScreenCases.Upkeep upkeep;
    static ScreensFixture mistyped;
    static ScreensFixture patterned;
    static ScreensFixture kinds;
    static ScreensFixture spread;
    static ScreensFixture several;
    static Suggested.Cores claude;
    /** The screens' cases, made once: making them reads the fixtures. */
    private static Map<String, ScreenCases.Case> ofScreens;
    /** Every case: the demo's, then the screens'. */
    private static Map<String, ScreenCases.Case> all;
    /** The screens' golden results, read once by the first test that asks for them. */
    private static Map<String, Result> results;

    @BeforeAll
    static void build() throws IOException {
        screens = ScreensFixture.samples(Files.createDirectory(home.resolve("samples")));
        empty = ScreensFixture.empty(Files.createDirectory(home.resolve("empty")));
        small = ScreensFixture.small(Files.createDirectory(home.resolve("small")));
        applied = ScreensFixture.small(Files.createDirectory(home.resolve("applied")));
        upkeep = ScreenCases.Upkeep.in(home);
        mistyped = ScreensFixture.mistyped(Files.createDirectory(home.resolve("mistyped")));
        patterned = ScreensFixture.patterned(Files.createDirectory(home.resolve("patterned")));
        kinds = ScreensFixture.kinds(Files.createDirectory(home.resolve("kinds")));
        spread = ScreensFixture.spread(Files.createDirectory(home.resolve("spread")));
        several = ScreensFixture.several(Files.createDirectory(home.resolve("several")));
        claude = Suggested.Cores.in(home);
        ofScreens = ScreenCases.cases(screens, empty, small, applied, upkeep, mistyped, patterned, kinds, spread,
                several, claude);
        all = new LinkedHashMap<>();
        demoCases().forEach((name, request) -> all.put(name, new ScreenCases.Case(DEMO, request)));
        all.putAll(ofScreens);
    }

    @AfterAll
    static void close() {
        screens.close();
        empty.close();
        small.close();
        applied.close();
        upkeep.close();
        mistyped.close();
        patterned.close();
        kinds.close();
        spread.close();
        several.close();
        claude.close();
    }

    private static Map<String, String> demoCases() {
        Map<String, String> cases = new LinkedHashMap<>();
        cases.put("system.hello", Rpc.request(1, "system.hello", Params.of()));
        int id = 2;
        for (String size : List.of("compact", "regular", "wide")) {
            cases.put("demo.screen." + size,
                    Rpc.request(id++, "demo.screen", Params.of("client", Rpc.client(size))));
        }
        Params regular = Params.of("client", Rpc.client("regular"));
        cases.put("demo.form", Rpc.request(id++, "demo.form", regular));
        cases.put("demo.export", Rpc.request(id++, "demo.export", regular));
        // Not JSON, and JSON that is not a request: neither can be made as one.
        cases.put("error.parse", "{\"jsonrpc\": \"2.0\", \"id\": 20, \"method\": ");
        cases.put("error.invalid-request", Params.of("jsonrpc", "2.0", "id", 21, "method", 7).toString());
        cases.put("error.method-not-found", Rpc.request(22, "screen.nowhere", regular));
        cases.put("error.invalid-params", Rpc.request(23, "demo.echo", Params.of("count", "three").with(regular)));
        cases.put("error.internal", Rpc.request(24, "demo.fail", Params.of("kind", "crash").with(regular)));
        cases.put("error.domain", Rpc.request(25, "demo.fail", Params.of("kind", "domain").with(regular)));
        cases.put("error.unsupported-protocol", Rpc.request(26, "demo.screen",
                Params.of("client", Rpc.client("regular").with("protocol", 2))));
        return cases;
    }

    @TestFactory
    Stream<DynamicTest> goldenPairs() {
        return all.entrySet().stream().map(e -> DynamicTest.dynamicTest(e.getKey(),
                () -> Golden.check(e.getValue().dispatcher(), e.getKey(), e.getValue().request())));
    }

    @Test
    void noFileWithoutACase() throws IOException {
        TreeSet<String> expected = new TreeSet<>();
        all.keySet().forEach(n -> expected.addAll(List.of(n + ".request.json", n + ".response.json")));
        TreeSet<String> found = new TreeSet<>();
        try (Stream<Path> files = Files.list(Golden.dir())) {
            files.forEach(f -> found.add(f.getFileName().toString()));
        }
        assertEquals(expected, found);
    }

    /** A method that is added comes with a case: what it answers is then on file for every client to read. */
    @Test
    void everyRegisteredMethodHasAGoldenCase() throws IOException {
        TreeSet<String> called = new TreeSet<>();
        for (String name : ofScreens.keySet()) {
            called.add(onFile(name + ".request.json").get("method").stringValue());
        }
        TreeSet<String> without = new TreeSet<>(screens.registry.names());
        without.removeAll(called);
        assertEquals(new TreeSet<String>(), without);
    }

    @Test
    void missingFileNamesTheProperty() {
        Assumptions.assumeFalse(Boolean.getBoolean(Golden.UPDATE));
        AssertionFailedError e = assertThrows(AssertionFailedError.class,
                () -> Golden.check(dispatcher, "no.such.case", Rpc.request(1, "system.hello", Params.of())));
        assertTrue(e.getMessage().contains("-Dbudget.golden.update=true"), e.getMessage());
    }

    private static JsonNode onFile(String file) throws IOException {
        return JSON.readTree(Files.readString(Golden.dir().resolve(file), StandardCharsets.UTF_8));
    }

    /**
     * Golden JSON to object to JSON is byte-identical for every UiResult on file: every response is an error,
     * the hello's, or a UiResult.
     */
    @Test
    void goldenResultsRoundTrip() throws IOException {
        for (String name : all.keySet()) {
            JsonNode response = onFile(name + ".response.json");
            JsonNode result = response.get("result");
            if (result == null) {
                assertTrue(response.has("error"), name);
            } else if (!name.equals(JsonRpcDispatcher.HELLO)) {
                assertTrue(result.has("nav"), name + " answers something that is not a UiResult");
                assertEquals(Golden.pretty(result), Golden.pretty(json.toTree(json.fromTree(result, UiResult.class))),
                        name);
            }
        }
    }

    /** A golden {@code UiResult}, the method and the client of its request, and the dispatcher that answered it. */
    private record Result(JsonNode result, String method, JsonNode client, JsonRpcDispatcher dispatcher) {}

    private static Map<String, Result> screenResults() throws IOException {
        if (results == null) {
            Map<String, Result> read = new LinkedHashMap<>();
            for (Map.Entry<String, ScreenCases.Case> c : ofScreens.entrySet()) {
                String name = c.getKey();
                JsonNode result = onFile(name + ".response.json").get("result");
                if (result != null) {
                    JsonNode request = onFile(name + ".request.json");
                    read.put(name, new Result(result, request.get("method").stringValue(),
                            request.get("params").get("client"), c.getValue().dispatcher()));
                }
            }
            results = read;
        }
        return results;
    }

    /**
     * Every screen on file is made again by its source, and every case of a method that shows a screen has
     * one, or the rows that follow a list's where the method is its {@code more}.
     */
    @Test
    void everySourceRegeneratesItsScreen() throws IOException {
        for (Map.Entry<String, Result> e : screenResults().entrySet()) {
            Result r = e.getValue();
            JsonNode screen = r.result().get("screen");
            if (r.method().endsWith(".more")) {
                assertEquals(List.of("nav", "rows"), List.copyOf(r.result().propertyNames()), e.getKey());
            } else if (r.method().equals(HomeScreen.METHOD) || r.method().startsWith("screen.")) {
                assertNotNull(screen, e.getKey());
            }
            if (screen != null) {
                JsonNode again = Rpc.of(r.dispatcher()).as(r.client()).response(screen.get("source"), Params.of())
                        .get("result");
                assertEquals(screen, again == null ? null : again.get("screen"), e.getKey());
            }
        }
    }

    /**
     * Each action and submit, with the merges a client makes (05 §8), and each {@code more} names a method
     * whose params bind.
     */
    @Test
    void everyCallNamesARegisteredMethodAndBinds() throws IOException {
        int more = 0;
        for (Map.Entry<String, Result> e : screenResults().entrySet()) {
            JsonNode result = e.getValue().result();
            List<ObjectNode> calls = new ArrayList<>();
            if (result.path("rows").has("more")) {
                calls.add((ObjectNode) result.get("rows").get("more"));
            }
            if (result.has("screen")) {
                JsonNode ref = null;
                for (JsonNode block : result.get("screen").get("blocks")) {
                    for (JsonNode row : block.path("rows")) {
                        ref = ref == null ? row.get("ref") : ref;
                    }
                    if (block.has("more")) {
                        calls.add((ObjectNode) block.get("more"));
                        more++;
                    }
                }
                for (JsonNode a : result.get("screen").get("actions")) {
                    ObjectNode call = (ObjectNode) a.get("call").deepCopy();
                    if (a.get("scope").stringValue().equals("row")) {
                        if (ref == null) {
                            assertTrue(screens.registry.find(call.get("method").stringValue()).isPresent());
                            continue;
                        }
                        ((ObjectNode) call.get("params")).set("ref", ref);
                    }
                    calls.add(call);
                }
            }
            if (result.has("form")) {
                ObjectNode values = JsonNodeFactory.instance.objectNode();
                for (JsonNode f : result.get("form").get("fields")) {
                    String name = f.get("name").stringValue();
                    switch (f.get("type").stringValue()) {
                        case "file" -> values.putObject(name).put("name", "a.csv").put("data_b64", "");
                        case "files" -> values.putArray(name).addObject().put("name", "a.csv").put("data_b64", "");
                        case "choice" -> {
                            if (!f.get("options").isEmpty()) {
                                values.set(name, f.get("options").get(0).get("value"));
                            }
                        }
                        case "toggle" -> values.put(name, f.path("value").asBoolean());
                        default -> values.put(name, f.path("value").asString(""));
                    }
                }
                ObjectNode call = (ObjectNode) result.get("form").get("submit").deepCopy();
                ((ObjectNode) call.get("params")).set("values", values);
                calls.add(call);
            }
            for (ObjectNode call : calls) {
                String method = call.get("method").stringValue();
                RpcMethod<?> m = screens.registry.find(method).orElseThrow(() -> new AssertionFailedError(
                        e.getKey() + " calls unregistered " + method));
                JSON.fromTree(call.get("params"), m.paramsType());
            }
        }
        assertTrue(more > 3, "a first page of each list that pages is on file");
    }

    /**
     * The keys that mean more than one thing, each with the ids of its actions: a screen has one of them, or
     * one at a time. Any other key has one id on every screen, so a second meaning is written here before a
     * screen gives it.
     */
    private static final Map<String, Set<String>> KEYS_OF_SEVERAL = Map.ofEntries(
            Map.entry("+", Set.of("new", "rule")),
            Map.entry("P", Set.of("patterns", "other_side")),
            Map.entry("c", Set.of("categories", "categorize")),
            Map.entry("e", Set.of("edit", "merchant", "set")),
            Map.entry("o", Set.of("accept", "archive", "sort", "toggle")),
            Map.entry("s", Set.of("assign", "spending", "spread")),
            Map.entry("t", Set.of("total", "transactions")),
            Map.entry("w", Set.of("what_if", "withdraw")),
            Map.entry("x", Set.of("exclude", "include")),
            Map.entry("y", Set.of("apply", "by_month", "by_year", "save")));

    @Test
    void aKeyHasOneMeaningOnEveryScreenButForThoseListed() throws IOException {
        Map<String, Set<String>> ids = new TreeMap<>();
        for (Result r : screenResults().values()) {
            for (JsonNode action : r.result().path("screen").path("actions")) {
                if (action.hasNonNull("key")) {
                    ids.computeIfAbsent(action.get("key").stringValue(), key -> new TreeSet<>())
                            .add(action.get("id").stringValue());
                }
            }
        }
        ids.values().removeIf(of -> of.size() == 1);
        assertEquals(new TreeMap<>(KEYS_OF_SEVERAL), ids);
    }

    /** Words that say nothing of what an action does. */
    private static final Set<String> SMALL = Set.of("a", "an", "and", "as", "by", "for", "from", "in", "it", "its",
            "of", "on", "or", "that", "the", "this", "to", "with", "you", "your");
    private static final Pattern ONE_SENTENCE = Pattern.compile("\\p{Lu}[^.!?]*\\.");

    private static List<String> words(String text) {
        return Stream.of(text.toLowerCase().split("[^\\p{L}\\p{N}]+")).filter(w -> !w.isEmpty() && !SMALL.contains(w))
                .toList();
    }

    /** What a hint says beyond its label: its words that are no word of the label, in any of its forms. */
    private static List<String> beyond(String label, String hint) {
        List<String> named = words(label);
        return words(hint).stream()
                .filter(w -> named.stream().noneMatch(n -> w.startsWith(n) || n.startsWith(w))).toList();
    }

    @Test
    void aHintSaysMoreThanItsLabel() {
        assertEquals(List.of(), beyond("Import files", "Imports the files."));
        assertEquals(List.of(), beyond("Budget", "The budget."));
        assertEquals(List.of("opens"), beyond("Budget", "Opens the budget."));
        assertEquals(List.of("reads", "bank", "exports", "choose", "adds", "their", "transactions"),
                beyond("Import files", "Reads bank exports you choose and adds their transactions."));
    }

    /**
     * What a screen holds that says something of itself in a hint (05 §5.4): an action, a tile of a stats
     * block, a column's sort. {@code what} is the kind, with an action's id, and {@code label} what it is
     * called on the screen.
     */
    private record Hinted(String what, String label, String hint) {
        static Hinted of(String what, JsonNode labelled, String label, JsonNode hinted) {
            return new Hinted(what, labelled.get(label).stringValue(), hinted.path("hint").asString(""));
        }
    }

    private static Stream<Hinted> hinted(JsonNode result) {
        return Stream.of(
                result.findValues("actions").stream().flatMap(JsonNode::valueStream)
                        .map(action -> Hinted.of(action.get("id").stringValue(), action, "label", action)),
                result.findValues("blocks").stream().flatMap(JsonNode::valueStream)
                        .filter(block -> block.get("type").stringValue().equals("stats"))
                        .flatMap(block -> block.get("items").valueStream())
                        .map(tile -> Hinted.of("tile", tile, "label", tile)),
                result.findValues("fields").stream().flatMap(JsonNode::valueStream).filter(field -> field.has("sort"))
                        .map(field -> Hinted.of("sort", field, "title", field.get("sort"))))
                .flatMap(of -> of);
    }

    /**
     * Every action of every screen on file says what it does, every tile what its figure counts and every
     * column's sort what a click does (05 §5.4): in one sentence no longer than a client can show, with at
     * least three words that its label does not have. An action and a tile say it in the same words wherever
     * they are under that label; a sort's words go by the way the list is sorted.
     */
    @Test
    void everyActionTileAndSortHasAHintThatSaysMoreThanItsLabel() throws IOException {
        List<String> wrong = new ArrayList<>();
        Map<String, Set<String>> hints = new TreeMap<>();
        Map<String, Integer> several = new TreeMap<>();
        Map<String, Integer> found = new TreeMap<>();
        for (Map.Entry<String, Result> e : screenResults().entrySet()) {
            for (Hinted said : hinted(e.getValue().result()).toList()) {
                String kind = Set.of("tile", "sort").contains(said.what()) ? said.what() : "action";
                found.merge(kind, 1, Integer::sum);
                String where = e.getKey() + " " + said.what() + " \"" + said.label() + "\": ";
                if (!ONE_SENTENCE.matcher(said.hint()).matches()) {
                    wrong.add(where + "not one sentence: \"" + said.hint() + "\"");
                } else if (said.hint().length() > Action.HINT_MOST) {
                    wrong.add(where + said.hint().length() + " characters: \"" + said.hint() + "\"");
                } else if (beyond(said.label(), said.hint()).size() < 3) {
                    wrong.add(where + "repeats its label: \"" + said.hint() + "\"");
                }
                if (!kind.equals("sort")) {
                    hints.computeIfAbsent((e.getValue().method().startsWith("demo.") ? "demo" : said.what()) + " "
                            + said.label(), of -> new TreeSet<>()).add(said.hint());
                }
            }
        }
        assertTrue(found.get("action") > 300 && found.get("tile") > 300 && found.get("sort") > 200,
                "the screens on file hold " + found);
        assertEquals(List.of(), wrong);
        hints.forEach((named, of) -> {
            if (of.size() > 1) {
                several.put(named, of.size());
            }
        });
        assertEquals(new TreeMap<>(HINTS_OF_SEVERAL), several, hints.toString());
    }

    /**
     * The actions, by id and label, and the tiles, by label, whose hint depends on what they are on, and how
     * many hints each has: a row's {@code Open} says what the row opens, and one word on several screens
     * says what it does on each (a file's changes, a review's and a proposal's are applied; a rule and a
     * category are edited). {@code Uncategorized} is a count of the transactions an import added and an
     * amount of what a period spent; the dashboard counts everything under it only while nothing is imported.
     */
    private static final Map<String, Integer> HINTS_OF_SEVERAL = Map.of("apply Apply", 3, "dismiss Dismiss", 2,
            "edit Edit", 2, "open Open", 5, "tile Uncategorized", 3);

    /**
     * The columns of free text of any length, by the method that shows them (05 §5.2): a merchant's name, a
     * statement's text, a note, a file's name, a rule's conditions and what it sets, a reason, a message. A
     * column a screen calls elastic is written here first. No amount, date, count, kind, category, account or
     * status is one; {@code accounts} is every account a pattern was seen in, a list of any length.
     */
    private static final Map<String, Set<String>> ELASTIC = Map.ofEntries(
            Map.entry("config.apply", Set.of("name", "statement")),
            Map.entry("review.open", Set.of("name", "statement")),
            Map.entry("rule.preview", Set.of("name", "statement")),
            Map.entry("screen.import", Set.of("message")),
            Map.entry("screen.imported", Set.of("file", "result")),
            Map.entry("screen.imports", Set.of("file")),
            Map.entry("screen.patterns", Set.of("accounts", "pattern")),
            Map.entry("screen.proposal", Set.of("sets", "text", "when", "why")),
            Map.entry("screen.review", Set.of("comes", "goes", "why")),
            Map.entry("screen.rule", Set.of("merchant", "statement")),
            Map.entry("screen.rules", Set.of("note", "sets", "when")),
            Map.entry("screen.spread", Set.of("merchant")),
            Map.entry("screen.transaction", Set.of("decision", "file")),
            Map.entry("screen.transactions", Set.of("description", "merchant")));

    @Test
    void theElasticColumnsAreThoseListedAndNoOtherCarriesTheKey() throws IOException {
        Map<String, Set<String>> elastic = new TreeMap<>();
        for (Map.Entry<String, Result> e : screenResults().entrySet()) {
            JsonNode screen = e.getValue().result().path("screen");
            for (JsonNode block : screen.path("blocks")) {
                for (JsonNode field : block.path("fields")) {
                    if (field.has("elastic")) {
                        assertEquals("true", field.get("elastic").toString(), e.getKey());
                        assertEquals("left", field.get("align").stringValue(), e.getKey());
                        elastic.computeIfAbsent(screen.get("source").get("method").stringValue(),
                                method -> new TreeSet<>()).add(field.get("name").stringValue());
                    }
                }
            }
        }
        assertEquals(new TreeMap<>(ELASTIC), elastic);
    }

    /**
     * Numbers appear only as a meter, a field priority, the seconds of a refresh, or inside a ref or call
     * params, which are not shown.
     */
    @Test
    void screensHoldNumbersOnlyAsText() throws IOException {
        for (Map.Entry<String, Result> e : screenResults().entrySet()) {
            numbersOnlyAsText(e.getKey(), e.getValue().result(), "");
        }
    }

    private static void numbersOnlyAsText(String where, JsonNode node, String key) {
        if (List.of("meter", "priority", "after", "ref", "params").contains(key)) {
            return;
        }
        assertTrue(!node.isNumber(), where + ": number under " + key);
        if (node.isObject()) {
            node.properties().forEach(p -> numbersOnlyAsText(where, p.getValue(), p.getKey()));
        } else if (node.isArray()) {
            node.forEach(c -> numbersOnlyAsText(where, c, key));
        }
    }
}
