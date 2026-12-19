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

import static budget.core.rpc.ScreenCases.draft;
import static budget.core.rpc.ScreenCases.ref;
import static budget.core.rpc.ScreenCases.rule;
import static budget.core.rpc.ScreenCases.ruleId;
import static budget.core.rpc.ScreenCases.ruleValues;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.classify.Condition;
import budget.core.classify.Field;
import budget.core.classify.Rule;
import budget.core.classify.RuleSpec;
import budget.core.rpc.Shown.Form;
import budget.core.rpc.Shown.Line;
import budget.core.rpc.Shown.ListView;
import budget.core.rpc.Shown.Screen;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;

/**
 * The rules screens and the way a rule is made, through the dispatcher. Tests that only read share one copy of
 * the golden fixture; each test that changes a rule works on a copy of its own.
 */
class RuleScreensTest {
    private static final List<String> TABLES = List.of("change_log", "rule", "category", "txn", "txn_override",
            "txn_class", "txn_source", "raw_record", "import_file", "import_file_state", "account");
    private static final String LOGGED = "SELECT COUNT(*) AS n FROM change_log WHERE kind = 'rule'";
    private static final List<String> MARKET = List.of("description", "contains", "GAGEHIMELERU");

    @TempDir
    static Path shared;
    static ScreensFixture f;

    @TempDir
    Path tmp;

    @BeforeAll
    static void build() {
        f = ScreensFixture.samples(shared);
    }

    @AfterAll
    static void close() {
        f.close();
    }

    /** The rule form's fields that hold something, name to value; an operator left at the first is not one. */
    static Map<String, String> filled(Form form) {
        Map<String, String> out = new LinkedHashMap<>(form.filled());
        out.entrySet().removeIf(x -> x.getValue().isEmpty()
                || x.getKey().startsWith("op") && x.getValue().equals("contains"));
        return out;
    }

    private static Screen rules(ScreensFixture fixture) {
        return fixture.rpc.ask("screen.rules").screen();
    }

    /** The headline numbers of a preview, in order. */
    private static List<Long> stats(Screen preview) {
        return preview.stats().values().stream().map(i -> Shown.number(i.get("value"))).toList();
    }

    /** The lines of a preview that say what the numbers do not, the list's heading left out. */
    private static List<String> notes(Screen preview) {
        List<JsonNode> texts = preview.blocks("text");
        return texts.isEmpty() ? List.of() : Shown.texts(texts.getFirst().get("lines"));
    }

    private static Map<String, Long> rowCounts(ScreensFixture fixture) {
        Map<String, Long> out = new LinkedHashMap<>();
        TABLES.forEach(t -> out.put(t, fixture.count("SELECT COUNT(*) AS n FROM " + t)));
        return out;
    }

    /** Category and merchant name of every transaction that shows, by key. */
    private static Map<String, String> classes(ScreensFixture fixture) {
        Map<String, String> out = new LinkedHashMap<>();
        fixture.db.read(sql -> sql.query("SELECT c.txn_key AS k, COALESCE(c.category_id, 0) || ' | ' || c.merchant "
                + "AS v FROM txn_class c JOIN txn_total t ON t.txn_key = c.txn_key WHERE t.copies > 0 "
                + "ORDER BY c.txn_key", r -> out.put(r.str("k"), r.str("v"))));
        return out;
    }

    private static long differing(Map<String, String> before, Map<String, String> after) {
        assertEquals(before.keySet(), after.keySet());
        return before.keySet().stream().filter(k -> !before.get(k).equals(after.get(k))).count();
    }

    private static List<Integer> positions(ScreensFixture fixture) {
        return fixture.rules.all().stream().map(Rule::position).toList();
    }

    private static String id(ScreensFixture fixture, String category) {
        return Long.toString(fixture.category(category));
    }

    @Test
    void aRuleFromATransactionStartsFromItsKeyWhateverItsSourceAndFromItsName() {
        // An Apple Card transaction, which a rule of the samples gives a category and no name.
        String apple = ScreenCases.overlapKey(f);
        Form fromApple = f.rpc.ask("rule.form", ref(apple)).form();
        assertEquals("New rule", fromApple.title());
        assertEquals(Map.of("field1", "description", "value1", "ukejo.jak/abag", "category", id(f, "Dining Out"),
                "merchant", "Ukejo.jak/Abag"), filled(fromApple));
        assertEquals("rule.preview", fromApple.submit().get("method").stringValue());
        assertEquals(apple, fromApple.submit().get("params").get("ref").get("txn").stringValue());
        assertTrue(fromApple.lines().getFirst().startsWith("From Ukejo · "), fromApple.lines().getFirst());

        // Citi: the category it has now, the name given by hand; without one, the key's name; and a rule's
        // name where a rule gives one.
        Form citi = f.rpc.ask("rule.form", ref(f.august(6, "GAGEHIMELERU"))).form();
        assertEquals(Map.of("field1", "description", "value1", "gagehimeleru", "category", id(f, "Groceries"),
                "merchant", "Gagehimeleru Market"), filled(citi));
        assertEquals(Map.of("field1", "description", "value1", "gagehimeleru", "merchant", "Gagehimeleru"),
                filled(f.rpc.ask("rule.form", ref(f.august(13, "GAGEHIMELERU"))).form()));
        assertEquals(Map.of("field1", "description", "value1", "autopay", "merchant", "Citi autopay"),
                filled(f.rpc.ask("rule.form", ref(f.august(13, "AUTOPAY"))).form()));
        assertTrue(citi.lines().contains(
                "Every condition must match. Text is compared ignoring case, and a shorter text matches more."));
        assertTrue(citi.lines().contains(
                "A merchant name is optional: left empty, each transaction keeps the name it shows now."));
        // The key ends at a star.
        Form plain = f.rpc.ask("rule.form", ref(f.august(5, "ZEBUMUS"))).form();
        assertEquals(Map.of("field1", "description", "value1", "zebumus", "merchant", "Zebumus"), filled(plain));
        // An excluded transaction's rule starts from its category, and a reason is one a rule may give.
        Form excluded = f.rpc.ask("rule.form", ref(f.august(23, "GU UNOLIFIF"))).form();
        assertEquals(id(f, "Groceries"), filled(excluded).get("category"));
        assertTrue(excluded.options("category").contains(id(f, "Reimbursed")));

        // Both transaction screens offer it, on the same key.
        Screen month = f.rpc.ask("screen.transactions",
                Params.month(ScreensFixture.MONTH).with("account", ScreensFixture.CARD)).screen();
        JsonNode onRow = month.action("rule");
        assertEquals(List.of("Rule from this", "+", "row", "rule.form"), List.of(onRow.get("label").stringValue(),
                onRow.get("key").stringValue(), onRow.get("scope").stringValue(),
                onRow.get("call").get("method").stringValue()));
        Screen one = f.rpc.ask("screen.transaction", ref(apple)).screen();
        assertEquals(List.of("+", "screen"), List.of(one.action("rule").get("key").stringValue(),
                one.action("rule").get("scope").stringValue()));
        assertEquals(fromApple, f.rpc.follow(one.call("rule")).form());
        assertEquals(fromApple, f.rpc.follow(onRow.get("call"), Params.of("txn", apple).node()).form());
    }

    @Test
    void theFormOffersWhatARuleCanTestAndGive() {
        Form blank = f.rpc.ask("rule.form").form();
        assertEquals(Map.of(), filled(blank));
        assertNull(blank.submit().get("params").get("ref"));
        assertEquals(15, blank.fields().size());
        List<String> tested = blank.options("field1");
        assertEquals(List.of("", "description", "merchant", "account"), tested);
        assertEquals(tested, blank.options("field4"));
        assertEquals(List.of("contains", "equals", "starts_with", "ends_with", "regex"), blank.options("op1"));
        List<String> offered = new ArrayList<>(List.of(""));
        f.categories.choices().forEach(c -> offered.add(Long.toString(c.id())));
        assertEquals(offered, blank.options("category"));
        assertFalse(offered.contains(id(f, "Film Club")));

        Form edit = f.rpc.ask("rule.form", rule(ruleId(f, "Citi autopay"))).form();
        assertEquals("Edit rule 8", edit.title());
        assertEquals(Map.of("field1", "description", "op1", "starts_with", "value1", "AUTOPAY ", "field2", "account",
                "op2", "equals", "value2", "citi-card", "category", id(f, "Account Transfers"), "merchant",
                "Citi autopay"), filled(edit));
    }

    @Test
    void thePreviewWritesNothingAndItsCountsAreWhatSavingChanges() {
        try (ScreensFixture e = ScreensFixture.samples(tmp)) {
            String txn = e.august(6, "GAGEHIMELERU");
            Form start = e.rpc.ask("rule.form", ref(txn)).form();
            Map<String, Long> rowsBefore = rowCounts(e);
            Map<String, String> before = classes(e);

            Shown shown = e.rpc.submit(start.submit(),
                    ruleValues(MARKET, id(e, "Groceries"), "Gagehimeleru Market", "The weekly shop"));
            assertEquals("push", shown.nav());
            Screen preview = shown.screen();
            assertEquals(List.of("Rule preview", "A new rule, tested first",
                    "Not saved yet. Saving changes 10 transactions."),
                    List.of(preview.title(), preview.subtitle(), preview.status()));
            assertEquals(List.of(11L, 10L, 10L), stats(preview));
            assertEquals(List.of("1 of the matches keeps what you decided by hand."), notes(preview));
            assertEquals(11, preview.list().data().size());
            assertEquals(List.of("GAGEHIMELERU AGI CAZOKUBEJ PU", "-$49.18", "Groceries", "Gagehimeleru Market",
                    "Aug 6, 2024"), preview.list().row(txn).texts());
            Line newest = preview.list().data().getFirst();
            assertEquals(List.of("Uncategorized → Groceries", "Gagehimeleru Agi Cazokubej Pu → Gagehimeleru Market"),
                    List.of(newest.text("category"), newest.text("name")));
            assertEquals(rowsBefore, rowCounts(e));
            assertEquals(before, classes(e));
            assertEquals(preview, e.rpc.follow(preview.source()).screen());

            // Edit opens the form with what was typed, and its preview takes the place of this one.
            Form again = e.rpc.follow(preview.call("edit")).form();
            assertEquals(Map.of("field1", "description", "value1", "GAGEHIMELERU", "category", id(e, "Groceries"),
                    "merchant", "Gagehimeleru Market", "note", "The weekly shop"), filled(again));
            assertEquals("replace",
                    e.rpc.submit(again.submit(), ruleValues(MARKET, id(e, "Groceries"), "", "")).nav());
            assertEquals(rowsBefore, rowCounts(e));

            long logged = e.count(LOGGED);
            Shown saved = e.rpc.follow(preview.call("save"));
            assertEquals("Saved as rule 1. 10 transactions changed.", saved.said("pop"));
            assertEquals(10, differing(before, classes(e)));
            Rule first = e.rules.all().getFirst();
            assertEquals(List.of(1, true, "The weekly shop", "Gagehimeleru Market"), List.of(first.position(),
                    first.enabled(), first.spec().note(), first.spec().merchantName()));
            assertEquals(IntStream.rangeClosed(1, 13).boxed().toList(), positions(e));
            assertEquals(logged + 1, e.count(LOGGED));
            // The decision of the 6th stands.
            assertEquals(before.get(txn), classes(e).get(txn));
            Line listed = rules(e).list().row(first.id());
            assertEquals(List.of("10", "10"), List.of(listed.text("decides"), listed.text("names")));
        }
    }

    @Test
    void anEditKeepsThePositionAndLetsGoOfWhatNoLongerMatches() {
        try (ScreensFixture e = ScreensFixture.samples(tmp)) {
            long autopay = e.rules.all().get(6).id();
            Map<String, String> before = classes(e);
            Map<String, Long> rowsBefore = rowCounts(e);
            Params narrower = ruleValues(ScreenCases.LETS_GO, id(e, "Account Transfers"), "", "");
            Form start = e.rpc.ask("rule.form", rule(autopay)).form();
            Screen preview = e.rpc.submit(start.submit(), narrower).screen();
            assertEquals("Rule 7, as edited", preview.subtitle());
            assertEquals(List.of(2L, 0L, 0L), stats(preview));
            assertEquals(List.of("1 of the matches is a card payment and stays one: no rule gives a payment a "
                    + "category.", "4 transactions that the rule decides now would no longer match, and change too."),
                    notes(preview));
            assertEquals("Not saved yet. Saving changes 4 transactions.", preview.status());
            assertEquals(rowsBefore, rowCounts(e));

            long logged = e.count(LOGGED);
            assertEquals("Rule 7 saved. 4 transactions changed.", e.rpc.follow(preview.call("save")).said("pop"));
            assertEquals(4, differing(before, classes(e)));
            assertEquals(7, e.rules.byId(autopay).orElseThrow().position());
            assertEquals(3, e.rules.byId(autopay).orElseThrow().spec().conditions().size());
            assertEquals(logged + 1, e.count(LOGGED));

            // Saved again as it is: nothing is written.
            assertEquals("Nothing changed.", e.rpc.follow(preview.call("save")).said("pop"));
            assertEquals(logged + 1, e.count(LOGGED));

            // Broadened at the bottom of the list, the rules above it keep what they give.
            long last = e.rules.all().get(10).id();
            Screen broad = e.rpc.ask("rule.preview", rule(last).with(
                    draft(List.of("merchant", "contains", "ukejo"), id(e, "Dining Out"), "", ""))).screen();
            assertEquals(List.of(136L, 0L, 0L), stats(broad));
            assertEquals(List.of("25 of the matches keep what a rule tested before this one gives."),
                    notes(broad));
            assertEquals("Not saved yet. Saving changes no transactions.", broad.status());
        }
    }

    @Test
    void aPreviewSaysWhenTheRuleMatchesNothingOrIsDisabled() {
        Screen nothing = f.rpc.ask("rule.preview",
                draft(List.of("merchant", "equals", "No Such Shop"), "", "Nowhere", "")).screen();
        assertEquals(List.of(0L, 0L, 0L), stats(nothing));
        assertEquals(List.of("It matches no transactions now. It can still be saved for those to come."),
                notes(nothing));
        assertEquals(List.of(), nothing.blocks("list"));
        assertEquals("rule.save", nothing.call("save").get("method").stringValue());

        Screen disabled = f.rpc.ask("rule.preview", rule(ruleId(f, "Too broad")).with(
                draft(ScreenCases.NARROWER, id(f, "Housing"), "", "Too broad"))).screen();
        assertEquals(List.of(77L, 0L, 0L), stats(disabled));
        assertEquals("This rule is disabled: it changes nothing until it is enabled.", notes(disabled).getFirst());
        // Every match is listed.
        assertEquals(77, disabled.list().data().size());
        assertNull(disabled.list().more());
        assertEquals("The transactions it matches",
                Shown.text(disabled.blocks("text").getLast().get("lines").get(0)));
    }

    @Test
    void whatARuleRefusesIsAnErrorOnTheFieldThatIsWrong() {
        String groceries = id(f, "Groceries");
        Map<Params, Map<String, String>> refused = new LinkedHashMap<>();
        refused.put(ruleValues(List.of(), groceries, "", ""),
                Map.of("field1", "A rule needs at least one condition."));
        refused.put(ruleValues(MARKET, "", " ", "A note is not enough"),
                Map.of("category", "A rule sets a category, a merchant name or both."));
        refused.put(ruleValues(List.of("account", "starts_with", "citi", "merchant", "between", "5"), groceries, "",
                ""), Map.of(
                "op1", "For account choose equals.",
                "op2", "For merchant choose contains, equals, starts with, ends with or matches."));
        refused.put(ruleValues(List.of("description", "regex", "(unclosed", "account", "equals", "savings", "merchant",
                "contains", "", "", "contains", "left behind"), groceries, "", ""), Map.of(
                "value1", "“(unclosed” is not a valid pattern: Unclosed group.",
                "value2", "There is no account “savings”. The accounts are bofa-checking, citi-card, "
                        + "robinhood-card, apple-card, citi-card-2.",
                "value3", "A condition on merchant needs a value.",
                "field4", "Choose what this condition tests, or clear its value."));
        refused.put(ruleValues(List.of("amount", "lt", "-50.00", "attr:type", "equals", "Payment", "account", "equals",
                " "), groceries, "", ""), Map.of(
                "field1", "There is no field “amount”: a condition tests description, merchant or account.",
                "field2", "There is no field “attr:type”: a condition tests description, merchant or account.",
                "value3", "A condition on account needs a value."));
        refused.put(ruleValues(MARKET, "99", "", ""), Map.of("category", "There is no category 99."));
        refused.put(ruleValues(MARKET, "food", "", ""), Map.of("category", "Choose one of the categories listed."));
        refused.put(ruleValues(MARKET, id(f, "Film Club"), "", ""),
                Map.of("category", "The category “Film Club” is archived. Bring it back to use it in a rule."));

        Map<String, Long> rowsBefore = rowCounts(f);
        Params edited = rule(ruleId(f, "Citi autopay"));
        refused.forEach((values, errors) -> {
            for (String method : List.of("rule.preview", "rule.save")) {
                for (Params from : List.of(Params.of(), edited)) {
                    Form form = f.rpc.ask(method, from.with("values", values)).form();
                    assertEquals(errors, form.errors(), method + " " + values);
                    assertEquals("rule.preview", form.submit().get("method").stringValue());
                    // What was typed is kept.
                    JsonNode typed = values.node();
                    form.filled().forEach((name, value) -> assertEquals(typed.get(name).stringValue().strip(),
                            value.strip(), values.toString()));
                    // A save that is refused shows the form over the preview, so its preview replaces that one.
                    assertEquals(method.equals("rule.save"), form.submit().get("params").has("nav"));
                }
            }
        });
        assertEquals(rowsBefore, rowCounts(f));
        // A preview with nothing typed, or with fields sent as null, is the first refusal.
        for (Params nothing : List.of(Params.of(), Params.of("values", Params.of()), Params.of("values", Params.of(
                "field1", null, "op1", null, "value1", null, "category", null, "merchant", null, "note", null)))) {
            assertEquals(Map.of("field1", "A rule needs at least one condition."),
                    f.rpc.ask("rule.preview", nothing).form().errors(), nothing.toString());
        }
        // A rule that is gone is a refusal to show, not a crash.
        for (String method : List.of("screen.rule", "rule.form", "rule.toggle", "rule.delete", "rule.preview",
                "rule.save")) {
            JsonNode error = f.rpc.error(method, rule(99).with(draft(MARKET, groceries, "", "")));
            assertEquals(-32000, error.get("code").asInt(), method);
            assertEquals("There is no such rule.", error.get("message").stringValue(), method);
        }
    }

    @Test
    void theListShowsEveryRuleInOrderWithWhatItDecides() {
        Screen screen = rules(f);
        ListView list = screen.list();
        List<Rule> all = f.rules.all();
        assertEquals(all.stream().map(r -> Long.toString(r.id())).toList(), list.ids());
        assertEquals(IntStream.rangeClosed(1, 12).mapToObj(Integer::toString).toList(), list.column("position"));
        assertEquals("12 rules, 1 disabled", screen.status());
        // Every match of the autopay rule is a card payment: the rule names them and decides none.
        assertEquals(List.of("8", "description starts with “AUTOPAY ” and account equals “citi-card”",
                "Account Transfers, named “Citi autopay”", "0", "5", "Enabled", ""), list.data().get(7).texts());
        // A rule sets a dash where it sets nothing, and a disabled one is muted all through.
        Line third = list.data().get(2);
        assertEquals(List.of("named “Safojekiles”", "—", "12"),
                List.of(third.text("sets"), third.text("decides"), third.text("names")));
        Line off = list.row(ruleId(f, "Too broad"));
        assertEquals(List.of("12", "description contains “zuv”", "Housing", "0", "—", "Disabled", "Too broad"),
                off.texts());
        for (String field : List.of("position", "when", "sets", "decides", "state", "note")) {
            assertEquals("muted", off.cell(field).get("style").stringValue());
        }
        assertFalse(list.row(all.getFirst().id()).cell("when").has("style"));

        // Opening a rule lists the transactions it acts on: as many as the list says, each decided by it.
        for (Rule r : all) {
            Line row = list.row(r.id());
            Shown opened = f.rpc.follow(screen.call("open"), row.ref());
            assertEquals("push", opened.nav());
            Screen one = opened.screen();
            List<String> gives = one.list().column("gives");
            String decides = row.text("decides");
            String names = row.text("names");
            // The fixture's one rule that excludes gives Points as the reason.
            String decided = Long.valueOf(f.category("Points")).equals(r.spec().categoryId()) ? "Exclusion"
                    : "Category";
            assertEquals(decides.equals("—") ? 0 : Long.parseLong(decides),
                    gives.stream().filter(g -> g.startsWith(decided)).count(), one.title());
            assertEquals(names.equals("—") ? 0 : Long.parseLong(names),
                    gives.stream().filter(g -> g.endsWith("ame")).count(), one.title());
            for (Line x : one.list().data()) {
                var history = f.browse.transaction(x.id()).orElseThrow();
                assertTrue(r.equals(history.rules().categoryRule()) || r.equals(history.rules().excludedRule())
                        || r.equals(history.rules().merchantRule()), x.toString());
            }
            assertEquals(one, f.rpc.follow(one.source()).screen());
        }
        Screen autopay = f.rpc.ask("screen.rule", rule(ruleId(f, "Citi autopay"))).screen();
        assertEquals("Rule 8", autopay.title());
        assertEquals("screen.transaction", autopay.call("open").get("method").stringValue());
        assertEquals(List.of("Nov 13, 2024", "Oct 13, 2024", "Aug 13, 2024", "Jul 16, 2024", "Jun 15, 2024"),
                autopay.list().column("date"));
    }

    @Test
    void movesKeepThePositionsDenseAndChangeWhatTheRulesDecide() {
        try (ScreensFixture e = ScreensFixture.samples(tmp)) {
            Screen screen = rules(e);
            long subscriptions = e.rules.all().get(1).id();
            long dining = e.rules.all().get(10).id();
            assertEquals(List.of("2", "111"), List.of(screen.list().row(subscriptions).text("decides"),
                    screen.list().row(dining).text("decides")));
            long logged = e.count(LOGGED);
            Map<String, String> before = classes(e);

            // To the top, the broader rule takes what the two narrower ones above it decided: 2 and 23.
            Shown top = e.rpc.follow(screen.call("top"), screen.list().row(dining).ref());
            assertEquals("Now rule 1. 25 transactions changed.", top.said());
            assertEquals(25, differing(before, classes(e)));
            screen = rules(e);
            JsonNode moved = screen.list().row(dining).ref();
            assertEquals(List.of("1", "0", "136"), List.of(screen.list().row(dining).text("position"),
                    screen.list().row(subscriptions).text("decides"), screen.list().row(dining).text("decides")));
            assertEquals(IntStream.rangeClosed(1, 12).boxed().toList(), positions(e));
            assertEquals(logged + 1, e.count(LOGGED));

            // Down twice puts it under the narrower rule again.
            for (String now : List.of("Now rule 2. No transactions changed.", "Now rule 3. 2 transactions changed.")) {
                assertEquals(now, e.rpc.follow(screen.call("down"), moved).said());
            }
            assertEquals(List.of(3, 2), List.of(e.rules.byId(dining).orElseThrow().position(),
                    e.rules.byId(subscriptions).orElseThrow().position()));
            assertEquals(IntStream.rangeClosed(1, 12).boxed().toList(), positions(e));
            assertEquals(23, differing(before, classes(e)));
            assertEquals("Now rule 2. 2 transactions changed.", e.rpc.follow(screen.call("up"), moved).said());
            assertEquals(logged + 4, e.count(LOGGED));

            // A move that has nowhere to go changes and logs nothing.
            long first = e.rules.all().getFirst().id();
            long last = e.rules.all().getLast().id();
            record Nowhere(String action, long rule) {}
            for (Nowhere nowhere : List.of(new Nowhere("up", first), new Nowhere("top", first),
                    new Nowhere("down", last))) {
                assertEquals("Nothing changed.", e.rpc.follow(screen.call(nowhere.action()),
                        Params.of("rule", nowhere.rule()).node()).said());
            }
            assertEquals(logged + 4, e.count(LOGGED));
            assertEquals(List.of("<", ">", "^"), List.of(screen.action("up").get("key").stringValue(),
                    screen.action("down").get("key").stringValue(), screen.action("top").get("key").stringValue()));
        }
    }

    @Test
    void aRuleIsDisabledEnabledAndDeletedWithACountOfWhatChanges() {
        try (ScreensFixture e = ScreensFixture.samples(tmp)) {
            Screen screen = rules(e);
            long dining = e.rules.all().get(10).id();
            JsonNode ref = screen.list().row(dining).ref();
            long logged = e.count(LOGGED);
            Map<String, String> before = classes(e);

            assertEquals("Rule 11 disabled. 111 transactions changed.",
                    e.rpc.follow(screen.call("toggle"), ref).said());
            assertEquals(111, differing(before, classes(e)));
            Line off = rules(e).list().row(dining);
            assertEquals(List.of("0", "Disabled", "muted"), List.of(off.text("decides"), off.text("state"),
                    off.cell("when").get("style").stringValue()));
            assertEquals("12 rules, 2 disabled", rules(e).status());
            // The rule's own screen toggles it too.
            Screen one = e.rpc.ask("screen.rule", rule(dining)).screen();
            assertEquals(List.of(), one.list().data());
            assertEquals("Rule 11 enabled. 111 transactions changed.", e.rpc.follow(one.call("toggle")).said());
            assertEquals(before, classes(e));
            assertEquals(logged + 2, e.count(LOGGED));

            // Deleting asks first, saying what the rule decides, and changes nothing until confirmed.
            Form confirm = e.rpc.follow(screen.call("delete"), ref).form();
            assertEquals(List.of("Delete rule 11?", "Delete"), List.of(confirm.title(), confirm.submitLabel()));
            assertTrue(confirm.node().get("destructive").asBoolean());
            assertEquals(0, confirm.fields().size());
            assertEquals(List.of("merchant starts with “Ukejo”", "Sets: Dining Out",
                    "Now it decides the category of 111 transactions. They go back to what the other rules say."),
                    confirm.lines().subList(0, 3));
            assertEquals(logged + 2, e.count(LOGGED));
            assertEquals(12, e.rules.all().size());

            assertEquals("Rule 11 deleted. 111 transactions changed.",
                    e.rpc.submit(confirm.submit(), Params.of()).said());
            assertEquals(111, differing(before, classes(e)));
            assertEquals(IntStream.rangeClosed(1, 11).boxed().toList(), positions(e));
            assertTrue(e.rules.byId(dining).isEmpty());
            assertEquals(logged + 3, e.count(LOGGED));
            assertEquals(-32000,
                    e.rpc.error("rule.delete", rule(dining).with("values", Params.of())).get("code").asInt());

            // One that acts on nothing says so.
            assertEquals("Now it decides the category of no transactions.",
                    e.rpc.ask("rule.delete", rule(ruleId(e, "Too broad"))).form().lines().get(2));
        }
    }

    @Test
    void aRuleKeepsAnArchivedCategoryItHasAndTheFormSaysSo() {
        try (ScreensFixture e = ScreensFixture.samples(tmp)) {
            long autopay = ruleId(e, "Citi autopay");
            String payments = id(e, "Account Transfers");
            e.categories.setArchived(e.category("Account Transfers"), true);
            Form edit = e.rpc.ask("rule.form", rule(autopay)).form();
            assertTrue(edit.options("category").contains(payments));
            assertFalse(e.rpc.ask("rule.form").form().options("category").contains(payments));
            Params kept = ruleValues(List.of("description", "starts_with", "AUTOPAY "), payments, "Citi autopay", "");
            Screen preview = e.rpc.submit(edit.submit(), kept).screen();
            assertEquals("Account Transfers (archived)", Shown.text(preview.blocks("detail").getFirst().get("groups")
                    .get(1).get("items").get(0).get("value")));
            assertEquals("Rule 8 saved. No transactions changed.", e.rpc.follow(preview.call("save")).said("pop"));
            assertEquals(Map.of("category",
                    "The category “Account Transfers” is archived. Bring it back to use it in a rule."),
                    e.rpc.ask("rule.save", Params.of("values", kept)).form().errors());
        }
    }

    @Test
    void aRuleWithMoreConditionsThanTheFormHoldsIsNotEditedHere() {
        try (ScreensFixture e = ScreensFixture.samples(tmp)) {
            List<Condition> five = List.of(Condition.text(Field.DESCRIPTION, "contains", "a"),
                    Condition.text(Field.DESCRIPTION, "contains", "b"),
                    Condition.text(Field.DESCRIPTION, "contains", "c"),
                    Condition.text(Field.DESCRIPTION, "contains", "d"),
                    Condition.text(Field.DESCRIPTION, "contains", "e"));
            long id = e.rules.add(new RuleSpec(five, e.category("Groceries"), null, null)).rule().id();
            JsonNode error = e.rpc.error("rule.form", rule(id));
            assertEquals(-32000, error.get("code").asInt());
            assertEquals("This rule has 5 conditions and the form holds 4, so it cannot be edited here.",
                    error.get("message").stringValue());
            // It is still listed, moved, disabled and deleted like any other.
            assertEquals("1", rules(e).list().row(id).text("position"));
            assertEquals("push", e.rpc.ask("screen.rule", rule(id)).nav());
        }
    }
}
