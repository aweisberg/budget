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

import static budget.core.rpc.ScreenCases.ref;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import budget.core.Folders;
import budget.core.LogCapture;
import budget.core.app.BrowseService;
import budget.core.app.BrowseService.Txn;
import budget.core.app.BrowseService.TxnQuery;
import budget.core.app.WhatIfMarks;
import budget.core.budget.MonthRange;
import budget.core.budget.Period;
import budget.core.rpc.Shown.Line;
import budget.core.rpc.Shown.ListView;
import budget.core.rpc.Shown.Screen;
import budget.core.view.screens.TransactionScreen;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * "What if I hadn't spent that" (03 §4.4) through the dispatcher. No test here writes to a database, since a
 * mark is kept in none: each takes a core of its own over a fixture the class shares, the golden one or the
 * invented month that has every kind of transaction.
 */
class WhatIfScreensTest {
    private static final Params KINDS_MONTH = Params.month("2026-03");
    private static final Params AUGUST = Params.month(ScreensFixture.MONTH);
    /** Groceries carries an overspent February in and is overspent, and so is Dining Out; there is no total yet. */
    private static final String MARCH = "2023-03";

    /** Two of March 2023's Groceries and one of its Dining Out. */
    private static List<String> markedInMarch() {
        return List.of(samples.dated("2023-03-12", -9000), samples.dated("2023-03-24", -8818),
                samples.dated("2023-03-01", -8679));
    }

    @TempDir
    static Path home;
    static ScreensFixture samples;
    static ScreensFixture kinds;

    ScreensFixture.Core ofSamples;
    ScreensFixture.Core ofKinds;

    @BeforeAll
    static void build() throws IOException {
        samples = ScreensFixture.samples(Files.createDirectory(home.resolve("samples")));
        kinds = ScreensFixture.kinds(Files.createDirectory(home.resolve("kinds")));
    }

    @AfterAll
    static void close() {
        samples.close();
        kinds.close();
    }

    @BeforeEach
    void start() {
        ofSamples = samples.restarted();
        ofKinds = kinds.restarted();
    }

    /** Marks or unmarks a transaction as the key does on a list: the action's call with the row's ref. */
    private static String toggle(Rpc rpc, Screen list, String key) {
        return rpc.follow(list.call("what_if"), list.list().row(key).ref()).said();
    }

    /** An action as {@code key scope call}. */
    private static String action(Screen screen, String id) {
        JsonNode a = screen.action(id);
        return a.get("key").stringValue() + " " + a.get("scope").stringValue() + " " + a.get("call");
    }

    /** A row of a list of transactions as its merchant, amount and kind, then the styles of those three. */
    private static String shown(Line row) {
        return row.text("merchant") + ": " + row.text("amount") + ", " + row.text("kind") + " ["
                + row.style("merchant") + "|" + row.style("amount") + "|" + row.style("kind") + "]";
    }

    /** The cells of the summary of a transaction's screen with those labels, as the client is sent them. */
    private static List<String> summary(Screen screen, String... labels) {
        Map<String, String> items = new LinkedHashMap<>();
        screen.blocks("detail").getFirst().get("groups").get(0).get("items")
                .forEach(i -> items.put(i.get("label").stringValue(), i.get("value").toString()));
        return List.of(labels).stream().map(items::get).toList();
    }

    @Test
    void wMarksASpendOnTheListAndAgainUnmarksIt() {
        String grocer = kinds.described("INVENTED GROCER");
        Screen before = ofKinds.rpc.transactions(KINDS_MONTH);
        assertEquals("w row {\"method\":\"txn.whatif\",\"params\":{}}", action(before, "what_if"));
        assertNull(before.action("clear_what_ifs"), "nothing to clear while nothing is marked");
        assertEquals("Invented Grocer: -$64.20, Spend [||]", shown(before.list().row(grocer)));

        assertEquals("Marked as a what-if.", toggle(ofKinds.rpc, before, grocer));
        Screen marked = ofKinds.rpc.transactions(KINDS_MONTH);
        assertEquals("Invented Grocer ⊘: -$64.20, Spend, what if [|accent|accent]", shown(marked.list().row(grocer)));
        assertEquals(before.list().data().stream().filter(r -> !r.id().equals(grocer)).toList(),
                marked.list().data().stream().filter(r -> !r.id().equals(grocer)).toList(),
                "every other row is as it was");
        assertEquals("W screen {\"method\":\"txn.whatif.clear\",\"params\":{\"from\":\"2026-03-01\","
                + "\"to\":\"2026-03-31\"}}", action(marked, "clear_what_ifs"));
        assertEquals(Set.of(grocer), ofKinds.whatIf.keys());

        assertEquals("No longer a what-if.", toggle(ofKinds.rpc, marked, grocer));
        assertEquals(before, ofKinds.rpc.transactions(KINDS_MONTH));
    }

    @Test
    void wMarksItOnTheTransactionsOwnScreenWhichSaysSoBesideItsKind() {
        String cafe = kinds.described("INVENTED CAFE");
        Screen before = ofKinds.rpc.transaction(cafe);
        assertEquals("w screen {\"method\":\"txn.whatif\",\"params\":{\"ref\":{\"txn\":\"" + cafe + "\"}}}",
                action(before, "what_if"));
        assertEquals(List.of("\"-$4.75\"", "\"Spend\""), summary(before, "Amount", "Kind"));

        assertEquals("Marked as a what-if.", ofKinds.rpc.follow(before.call("what_if")).said());
        Screen marked = ofKinds.rpc.transaction(cafe);
        assertEquals(List.of("{\"text\":\"-$4.75\",\"style\":\"accent\"}",
                "{\"text\":\"Spend, what if\",\"style\":\"accent\"}"), summary(marked, "Amount", "Kind"));
        assertEquals(before.actionIds(), marked.actionIds());
        assertEquals("Invented Cafe ⊘: -$4.75, Spend, what if [|accent|accent]",
                shown(ofKinds.rpc.transactions(KINDS_MONTH).list().row(cafe)), "the list shows the same mark");

        assertEquals("No longer a what-if.", ofKinds.rpc.follow(marked.call("what_if")).said());
        assertEquals(before, ofKinds.rpc.transaction(cafe));
    }

    @Test
    void onlyASpendCanBeMarkedAndAnyOtherIsToldWhyInOneLine() {
        String only = "Only a spend can be marked what if, and this transaction ";
        Map<String, String> refused = new LinkedHashMap<>();
        refused.put(kinds.dated("2026-03-14", 3000), only + "is a refund.");
        refused.put(kinds.described("INVENTED HARDWARE RETURN"), only + "is a refund.");
        refused.put(kinds.described("INVENTED CARD"), only + "is a card payment.");
        refused.put(kinds.described("AUTOPAY"), only + "is a card payment.");
        refused.put(kinds.described("FERNWAY BROKERAGE"), only + "is a transfer.");
        refused.put(kinds.described("INVENTED DINER"), only + "is excluded.");
        refused.put(kinds.described("PINEGATE MILLS"), only + "is money in.");
        refused.forEach((key, why) -> {
            JsonNode error = ofKinds.rpc.error("txn.whatif", ref(key));
            assertEquals(List.of(-32000, why), List.of(error.get("code").asInt(), error.get("message").stringValue()));
        });
        // A card payment is refused also where it counts: on the account that paid it.
        Screen checking = ofKinds.rpc.transactions(KINDS_MONTH.with("account", "bofa-checking"));
        assertEquals(only + "is a card payment.", ofKinds.rpc.response(checking.call("what_if"),
                Params.of("ref", checking.list().row(kinds.described("INVENTED CARD")).ref()))
                .get("error").get("message").stringValue());
        assertEquals(Set.of(), ofKinds.whatIf.keys());

        // The golden fixture's charge whose one copy is hidden, a transaction a withdrawal removed, and none.
        Map<String, String> ofSamplesRefused = Map.of(
                samples.august(5, "ROFUDACAF"), only + "is hidden.",
                ScreenCases.removedKey(samples), TransactionScreen.REMOVED,
                "t" + "a".repeat(24), "There is no such transaction.");
        ofSamplesRefused.forEach((key, why) -> assertEquals(why,
                ofSamples.rpc.error("txn.whatif", ref(key)).get("message").stringValue()));
        assertEquals(-32602, ofSamples.rpc.error("txn.whatif", Params.of()).get("code").asInt());
        assertEquals(Set.of(), ofSamples.whatIf.keys());
    }

    /** A mark is no decision: a pending spend counts as spending, and nothing is written for it. */
    @Test
    void aPendingSpendTakesAMarkAndOneOfNoAmountDoesNot(@TempDir Path tmp) {
        try (ScreensFixture small = ScreensFixture.small(tmp)) {
            small.offer("2026-11-04T14:00:00Z", ("Status,Date,Description,Debit,Credit\n"
                    + "Cleared,03/05/2026,\"INVENTED FREE SAMPLE\",0.00,\n").getBytes(StandardCharsets.UTF_8),
                    "citi-invented.csv", ScreensFixture.CARD);
            String pending = ScreenCases.smallKey(small, "pending");
            Screen screen = small.rpc.transaction(pending);
            assertEquals(List.of("open", "what_if"), screen.actionIds());
            assertEquals("Marked as a what-if.", small.rpc.follow(screen.call("what_if")).said());
            assertEquals("Spend, what if", small.rpc.transaction(pending).detail().get("Kind"));
            Line row = small.rpc.transactions(Params.month("2026-03")).list().row(pending);
            assertEquals(List.of("Spend, what if", "muted"), List.of(row.text("kind"), row.style("kind")),
                    "a pending row stays muted");

            assertEquals("Only a spend can be marked what if, and this transaction has no amount.",
                    small.rpc.error("txn.whatif", ref(small.described("INVENTED FREE SAMPLE")))
                            .get("message").stringValue());
        }
    }

    @Test
    void capitalWClearsEveryMarkOfThePeriodShownAndIsOfferedOnlyWhileItHasOne() {
        Rpc rpc = ofSamples.rpc;
        String march = samples.dated("2023-03-12", -9000);
        List<String> august = List.of(samples.august(5, "ZEBUMUS"), samples.dated("2024-08-08", -44342));
        ofSamples.whatIf.toggle(march);
        august.forEach(ofSamples.whatIf::toggle);

        // The Apple Card's August holds neither mark, and the period it shows holds two.
        Screen apple = rpc.transactions(AUGUST.with("account", "apple-card"));
        assertEquals(List.of(), apple.list().data().stream().filter(r -> r.text("kind").endsWith("what if")).toList());
        assertEquals("W screen {\"method\":\"txn.whatif.clear\",\"params\":{\"from\":\"2024-08-01\","
                + "\"to\":\"2024-08-31\"}}", action(apple, "clear_what_ifs"));
        assertNull(rpc.transactions(Params.month("2024-07")).action("clear_what_ifs"));

        assertEquals("Cleared 2 what-ifs in August 2024.", rpc.follow(apple.call("clear_what_ifs")).said());
        assertEquals(Set.of(march), ofSamples.whatIf.keys());
        assertNull(rpc.transactions(AUGUST).action("clear_what_ifs"));

        Screen year = rpc.transactions(Params.year(2023));
        assertEquals("Cleared 1 what-if in 2023.", rpc.follow(year.call("clear_what_ifs")).said());
        assertEquals("Nothing is marked what if in 2023.", rpc.follow(year.call("clear_what_ifs")).said());
        assertEquals(Set.of(), ofSamples.whatIf.keys());
        for (Params bad : List.of(Params.of(), Params.of("from", "2023-01-01"), Params.of("from", "x", "to", "y"))) {
            assertEquals(-32602, rpc.error("txn.whatif.clear", bad).get("code").asInt(), bad.toString());
        }
    }

    /** The total rows of a list as {@code label: amount [style]}, in order. */
    private static List<String> totals(Screen list) {
        return list.list().totals().stream()
                .map(r -> r.text("merchant") + ": " + r.text("amount") + " [" + r.style("amount") + "]").toList();
    }

    /**
     * March 2023 of the samples spent 2,307.00. Marked: 90.00 and 88.18 of Groceries and 86.79 of Dining Out,
     * 264.97 in all, which leaves 2,042.03. Groceries spent 368.72, and 190.54 without its two.
     */
    @Test
    void theListSaysHowManyAreMarkedWhatTheyComeToAndWhatWasSpentWithoutThem() {
        Params march = Params.month(MARCH);
        Params groceries = march.with("category", samples.category("Groceries"));
        Params uncategorized = march.with("uncategorized", true);
        List<String> asItIs = List.of("Total: -$2,307.00 [strong]", "Card payments (not counted): $860.07 [payment]");
        assertEquals(asItIs, totals(ofSamples.rpc.transactions(march)));
        Screen unmarked = ofSamples.rpc.transactions(uncategorized);
        markedInMarch().forEach(ofSamples.whatIf::toggle);

        Screen all = ofSamples.rpc.transactions(march);
        assertEquals(List.of(asItIs.get(0), asItIs.get(1), "Without 3 what-ifs (-$264.97): -$2,042.03 [accent]"),
                totals(all));
        assertEquals("25 transactions, newest first", all.status());
        assertEquals(List.of("Total: -$368.72 [strong]", "Without 2 what-ifs (-$178.18): -$190.54 [accent]"),
                totals(ofSamples.rpc.transactions(groceries)));
        assertEquals(List.of("Total: -$230.58 [strong]", "Without 1 what-if (-$86.79): -$143.79 [accent]"),
                totals(ofSamples.rpc.transactions(march.with("q", "ukejo"))), "of what a search finds");
        assertEquals(unmarked.list(), ofSamples.rpc.transactions(uncategorized).list(),
                "a list that holds none of them has no such row");

        // A page at a time the row is the same, and the marked rows of a later page come marked.
        Rpc paged = ofSamples.paged(4);
        Screen first = paged.transactions(march);
        assertEquals(List.of(4, totals(all)), List.of(first.list().data().size(), totals(first)));
        assertEquals(all, paged.whole(first).screen());
        assertEquals(3, all.list().data().stream().filter(r -> r.text("merchant").endsWith(" ⊘")).count());
    }

    /** The amount of a marked transaction is of its copies that are not hidden, as its row's is. */
    @Test
    void whatTheMarkedComeToIsOfTheCopiesThatShow() {
        // Twice on the 6th with one copy hidden, 49.18; twice on the 13th, 98.36.
        ofSamples.whatIf.toggle(samples.august(6, "GAGEHIMELERU"));
        ofSamples.whatIf.toggle(samples.august(13, "GAGEHIMELERU"));
        Screen card = ofSamples.rpc.transactions(AUGUST.with("account", ScreensFixture.CARD));
        assertEquals(List.of("Gagehimeleru Market ×1 of 2 ✎ ⊘: -$49.18, Spend, what if [|accent|accent]",
                "Gagehimeleru Agi Cazokubej Pu ×2 ⊘: -$98.36, Spend, what if [|accent|accent]"),
                List.of(shown(card.list().row(samples.august(6, "GAGEHIMELERU"))),
                        shown(card.list().row(samples.august(13, "GAGEHIMELERU")))));
        Map<String, Long> totals = card.totals();
        assertEquals(totals.get("Total") + 14754, totals.get("Without 2 what-ifs (-$147.54)"));
    }

    private static Screen budget(Rpc rpc, String month) {
        return rpc.ask("screen.budget", Params.of("month", month)).screen();
    }

    private static boolean saysWithout(JsonNode block) {
        return switch (block.get("type").stringValue()) {
            case "text" -> Shown.text(block.get("lines").get(0)).startsWith("Without ");
            case "list" -> new Shown.ListView(block).has("without");
            default -> false;
        };
    }

    /** Of a budget screen's headline numbers, the one that says what would be left without the marked. */
    private static boolean leftWithout(JsonNode stat) {
        return stat.get("label").stringValue().matches("Left without \\d+ what-ifs?");
    }

    /**
     * A budget screen's blocks but for what says what would be left without the marked: the blocks after the
     * budgets, and that one of the headline numbers. Every other number of the headline is kept.
     */
    private static List<JsonNode> asItIs(Screen budget) {
        return budget.blocks().stream().filter(b -> !saysWithout(b)).map(b -> {
            if (!b.get("type").stringValue().equals("stats")) {
                return b;
            }
            ObjectNode stats = (ObjectNode) b.deepCopy();
            ((ArrayNode) stats.get("items")).removeIf(WhatIfScreensTest::leftWithout);
            return (JsonNode) stats;
        }).toList();
    }

    /** The headline number of what would be left without the marked, as label, value and style: none, empty. */
    private static List<String> headline(Screen budget) {
        return budget.stats().values().stream().filter(WhatIfScreensTest::leftWithout)
                .map(i -> i.get("label").stringValue() + ": " + Shown.text(i.get("value")) + " ["
                        + i.get("value").path("style").asString("") + "]").toList();
    }

    /** The lines of a budget screen that say what is marked: the heading, then each row of what would be left. */
    private static List<String> without(Screen budget) {
        List<String> out = new ArrayList<>();
        for (JsonNode block : budget.blocks().stream().filter(WhatIfScreensTest::saysWithout).toList()) {
            if (block.get("type").stringValue().equals("text")) {
                out.addAll(Shown.texts(block.get("lines")));
            } else {
                new Shown.ListView(block).lines().forEach(l -> out.add(l.kind() + " " + l.text("category") + ": "
                        + l.text("remaining") + ", " + l.text("without") + " [" + l.style("remaining") + "|"
                        + l.style("without") + "]"));
            }
        }
        return out;
    }

    /**
     * March 2023 of the samples, before there is a total. Groceries, which keeps what it has left for good,
     * has 250.00, carries -178.66 in and spent 368.72: -297.38 left, and -119.20 without the 178.18 marked.
     * Dining Out has 150.00 and spent 230.58: -80.58 left, and 6.21 without the 86.79 marked. The budgets have
     * -327.96 left between them, and -62.99 without the 264.97. April carries Groceries' -297.38 in, as ever.
     */
    @Test
    void theBudgetSaysWhatWouldBeLeftWithoutTheMarkedAndIsOtherwiseAsItWas() {
        Screen unmarked = budget(ofSamples.rpc, MARCH);
        Screen april = budget(ofSamples.rpc, "2023-04");
        markedInMarch().forEach(ofSamples.whatIf::toggle);

        Screen marked = budget(ofSamples.rpc, MARCH);
        List<String> rows = List.of("data Dining Out: -$80.58, $6.21 [bad|accent]",
                "data Groceries: -$297.38, -$119.20 [bad|bad]", "total Total: -$327.96, -$62.99 [bad|bad]");
        assertEquals(Stream.concat(Stream.of("Without 3 what-ifs ($264.97)"), rows.stream()).toList(),
                without(marked));
        // The rows are below the budgets, so the last headline number says what the total would have left.
        assertEquals(List.of(List.of(), List.of("Left without 3 what-ifs: -$62.99 [bad]"), "Left without 3 what-ifs"),
                List.of(headline(unmarked), headline(marked), List.copyOf(marked.stats().keySet()).getLast()));
        assertEquals(List.of(List.of("Category", "Left", "Without them"), "none"),
                List.of(marked.listWith("without").titles(), marked.listWith("without").node().get("select")
                        .stringValue()));
        // A compact client has no headings, so each row says which figure its second line is.
        ListView compact = budget(ofSamples.rpc.as("compact"), MARCH).listWith("without");
        assertEquals(List.of(List.of("category", "remaining", "without", "second"),
                List.of("Without them", "Without them", "Without them"), List.of("-$80.58", "$6.21")),
                List.of(compact.fields(), compact.lines().stream().map(l -> l.text("second")).toList(),
                        List.of(compact.lines().getFirst().text("remaining"),
                                compact.lines().getFirst().text("without"))));
        // After the budgets and the note on the archived one, before what is not budgeted and not counted.
        assertEquals(List.of("stats", "text", "list", "text", "text", "list", "text", "list"), marked.types());
        assertEquals(List.of(unmarked.blocks(), unmarked.actionIds(), unmarked.status()),
                List.of(asItIs(marked), marked.actionIds(), marked.status()));

        Screen next = budget(ofSamples.rpc, "2023-04");
        assertEquals(List.of(april, "-$297.38"), List.of(next,
                next.listWith("target").row("c" + samples.category("Groceries")).text("carry_in")));

        // Before the plan nothing has anything left for spending outside the budgets to come back to.
        ofSamples.whatIf.toggle(samples.dated("2023-03-21", -40624));
        Screen four = budget(ofSamples.rpc, MARCH);
        assertEquals(Stream.concat(Stream.of("Without 4 what-ifs ($671.21)"), rows.stream()).toList(),
                without(four));
        assertEquals(List.of("Left without 4 what-ifs: -$62.99 [bad]"), headline(four));
    }

    /**
     * March 2025, the plan's third month: discretionary has 460,080.96 left and the whole plan 461,745.96.
     * Marked: 2,382.45 of Dining Out, which has no budget there, and 46.75 of no category. The 2,429.20 comes
     * back to discretionary and to the total, and no budget has a row. April is as it was.
     */
    @Test
    void underAPlanWhatNoBudgetHoldsComesBackToDiscretionary() {
        String planned = ScreensFixture.PLANNED.toString();
        Screen unmarked = budget(ofSamples.rpc, planned);
        Screen april = budget(ofSamples.rpc, "2025-04");
        ofSamples.whatIf.toggle(samples.dated("2025-03-26", -238245));
        ofSamples.whatIf.toggle(samples.dated("2025-03-05", -4675));

        Screen marked = budget(ofSamples.rpc, planned);
        assertEquals(List.of("Without 2 what-ifs ($2,429.20)",
                "data Discretionary: $460,080.96, $462,510.16 [|accent]",
                "total Total: $461,745.96, $464,175.16 [|accent]"), without(marked));
        assertEquals(List.of(List.of(), List.of("Left without 2 what-ifs: $464,175.16 [accent]"),
                "Left without 2 what-ifs"),
                List.of(headline(unmarked), headline(marked), List.copyOf(marked.stats().keySet()).getLast()));
        assertEquals(unmarked.blocks(), asItIs(marked));
        assertEquals(april, budget(ofSamples.rpc, "2025-04"));
    }

    @Test
    void aMonthWithoutBudgetsSaysOnlyHowManyAreMarkedAndWhatTheyComeTo() {
        Screen unmarked = budget(ofSamples.rpc, "2022-11");
        assertNull(unmarked.listWith("target"), "no month before 2023 has a budget");
        Screen list = ofSamples.rpc.transactions(Params.month("2022-11"));
        Line spend = list.list().data().stream().filter(r -> r.text("kind").equals("Spend")).findFirst()
                .orElseThrow();
        toggle(ofSamples.rpc, list, spend.id());

        Screen marked = budget(ofSamples.rpc, "2022-11");
        assertEquals(List.of("Without 1 what-if (" + spend.text("amount").substring(1) + ")"), without(marked));
        // Its one line is near the top, and there is no total for a headline number to be of.
        assertEquals(List.of(List.of(), unmarked.blocks()), List.of(headline(marked), marked.blocks().stream()
                .filter(b -> !saysWithout(b)).toList()));
    }

    /**
     * Nothing else moves (03 §4.4). Every transaction of the golden fixture that can be marked is marked in one
     * core, and each screen with a figure is compared with the same screen of a core without a mark: the budget
     * of every month, which has what rolls over into it, but for the blocks that say what is marked; the list
     * of every month, but for the marks on its rows and its one more total; and whole, the dashboard, the
     * months ahead and the spending tables by month, by year and over the whole span.
     */
    @Test
    void markingEverySpendOfTheSamplesMovesNoFigureOnAnyScreen() {
        MonthRange span = samples.budgets.span().orElseThrow();
        Period all = new Period(span.first().atDay(1), span.last().atEndOfMonth());
        List<Txn> spends = samples.browse.transactions(TxnQuery.of(all)).stream().filter(Txn::canBeMarked).toList();
        spends.forEach(t -> ofSamples.whatIf.toggle(t.key()));
        Rpc plain = samples.rpc;
        Rpc marked = ofSamples.rpc;

        List<String> moved = new ArrayList<>();
        int marks = 0;
        for (YearMonth month : span.months()) {
            Screen was = budget(plain, month.toString());
            Screen is = budget(marked, month.toString());
            if (!List.of(was.blocks(), was.actionIds(), was.status())
                    .equals(List.of(asItIs(is), is.actionIds(), is.status()))) {
                moved.add("the budget of " + month);
            }
            Screen list = plain.transactions(Params.month(month));
            Screen listMarked = marked.transactions(Params.month(month));
            Map<String, Long> totals = listMarked.totals();
            totals.keySet().removeIf(label -> label.startsWith("Without "));
            if (!List.of(list.totals(), list.status(), list.list().ids(), list.list().column("amount"))
                    .equals(List.of(totals, listMarked.status(), listMarked.list().ids(),
                            listMarked.list().column("amount")))) {
                moved.add("the list of " + month);
            }
            marks += (int) listMarked.list().column("kind").stream().filter(k -> k.endsWith("what if")).count();
        }
        Map<String, Params> whole = new LinkedHashMap<>();
        whole.put("ui.home", Params.of());
        whole.put("screen.ahead", Params.of());
        whole.put("screen.spending", Params.of("months", 36));
        whole.put("screen.spending by year", Params.of("by", "year"));
        whole.put("screen.spending over the span", Params.of(all));
        whole.forEach((name, params) -> {
            String method = name.split(" ")[0];
            if (!plain.ask(method, params).equals(marked.ask(method, params))) {
                moved.add(name);
            }
        });
        assertEquals(List.of(), moved);
        assertEquals(List.of(spends.size(), true), List.of(marks, marks > 500), "and every one of them is marked");
    }

    /** How many rows each table of the fixture's database holds. */
    private static Map<String, Long> rows(ScreensFixture f) {
        Map<String, Long> out = new LinkedHashMap<>();
        f.db.read(sql -> sql.query("SELECT name FROM sqlite_schema WHERE type = 'table' ORDER BY name",
                r -> r.str("name"))).forEach(table -> out.put(table, f.count("SELECT COUNT(*) AS n FROM " + table)));
        return out;
    }

    @Test
    void marksAreInTheCoresMemoryAndNowhereElse() {
        Path folder = home.resolve("samples");
        Map<String, Long> rows = rows(samples);
        List<String> files = Folders.files(folder);
        String authored = samples.export.export();
        Screen unmarked = samples.rpc.transactions(AUGUST);
        String key = samples.august(5, "ZEBUMUS");

        try (LogCapture logs = LogCapture.of(JsonRpcDispatcher.class, TxnMethods.class, BrowseService.class,
                WhatIfMarks.class)) {
            assertEquals("Marked as a what-if.", toggle(ofSamples.rpc, unmarked, key));
            assertEquals("Zebumus*Sohafotep Oko Ujoc Zuhi Mu ⊘: -$82.05, Spend, what if [|accent|accent]",
                    shown(ofSamples.rpc.transactions(AUGUST).list().row(key)));
            assertEquals(List.of(), logs.lines());
        }
        assertEquals(List.of(rows, files, authored), List.of(rows(samples), Folders.files(folder),
                samples.export.export()), "no row in any table, no file under the home, nothing in the export");

        // Every client of the core sees the mark, and a core started on the same home sees none.
        assertEquals("Spend, what if", ofSamples.paged(50).transactions(AUGUST.with("account", ScreensFixture.CARD))
                .list().row(key).text("kind"));
        assertEquals(unmarked, samples.restarted().rpc.transactions(AUGUST));
        assertEquals(unmarked, samples.rpc.transactions(AUGUST));
    }
}
