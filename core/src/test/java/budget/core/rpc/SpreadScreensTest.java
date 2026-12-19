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

import budget.core.budget.Period;
import budget.core.rpc.Shown.Form;
import budget.core.rpc.Shown.Line;
import budget.core.rpc.Shown.Screen;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;

/**
 * A purchase spread over months (03 §3) through the dispatcher: the form, what the lists, the purchase's own
 * screen, the budget and the months ahead show of its parts, and that ending the spread puts every screen back.
 * Each test spreads something, so each works on a copy of its own.
 */
class SpreadScreensTest {
    private static final String RANGE = "A purchase is spread over 2 to 120 months.";
    private static final String DECISIONS = "SELECT COUNT(*) AS n FROM change_log WHERE kind = 'decision'";

    @TempDir
    Path tmp;

    private static Params card(String month) {
        return Params.month(month).with("account", ScreensFixture.CARD);
    }

    /** The amount, the kind and the date of a row, and what it opens. */
    private static String row(Screen list, String id) {
        Line row = list.list().row(id);
        return row == null ? null : row.text("amount") + " | " + row.text("kind") + " | " + row.text("date") + " | "
                + row.ref().get("txn").stringValue();
    }

    /** The lists of the Citi card from August to November 2024, the last month it has. */
    private static List<Screen> months(Rpc rpc) {
        return List.of("2024-08", "2024-09", "2024-10", "2024-11").stream()
                .map(month -> rpc.transactions(card(month))).toList();
    }

    @Test
    void aSpreadPurchaseIsARowForEachPartInTheListsOfItsMonthsAndEndingTheSpreadPutsThemBack() {
        try (ScreensFixture e = ScreensFixture.samples(tmp)) {
            // 82.05 on August 5, 2024.
            String key = e.august(5, "ZEBUMUS");
            List<Screen> before = months(e.rpc);
            long logged = e.count(DECISIONS);
            Screen august = before.getFirst();
            assertEquals("-$82.05 | Spend | Aug 5 | " + key, row(august, key));
            assertEquals(List.of("s", "row"), List.of(august.action("spread").get("key").stringValue(),
                    august.action("spread").get("scope").stringValue()));

            Form form = e.rpc.follow(august.call("spread"), august.list().row(key).ref()).form();
            assertEquals(List.of("Spread", List.of("months"), "", "Save"),
                    List.of(form.title(), form.fields(), form.value("months").stringValue(), form.submitLabel()));
            assertEquals(List.of("Counts it as equal parts, one a month from the month it was bought, in place of "
                    + "all of it on its date. Nothing else about it changes.",
                    "Leave it blank to count it whole again."),
                    form.lines().subList(1, 3));
            assertEquals("Nothing changed.", e.rpc.submit(form.submit(), Params.of("months", " ")).said());
            for (String wrong : List.of("1", "121", "twelve", "-3", "2.5", "0012")) {
                Form again = e.rpc.submit(form.submit(), Params.of("months", wrong)).form();
                assertEquals(List.of(Map.of("months", RANGE), wrong),
                        List.of(again.errors(), again.value("months").stringValue()));
            }
            assertEquals(logged, e.count(DECISIONS));

            assertEquals("$82.05 over 3 months: $27.35 a month, Aug 2024 to Oct 2024.",
                    e.rpc.submit(form.submit(), Params.of("months", " 3 ")).said());
            List<Screen> spread = months(e.rpc);
            assertNull(row(spread.get(0), key));
            assertEquals(List.of("-$27.35 | Spend, part 1 of 3 | Aug 5, 1 of 3 | " + key,
                    "-$27.35 | Spend, part 2 of 3 | Sep 5, 2 of 3 | " + key,
                    "-$27.35 | Spend, part 3 of 3 | Oct 5, 3 of 3 | " + key),
                    List.of(row(spread.get(0), key + "#1"), row(spread.get(1), key + "#2"),
                            row(spread.get(2), key + "#3")));
            // The rows of a month still add up to its Total, and the month after the last part is as it was.
            assertEquals(List.of(5470L, -2735L, -2735L), List.of(
                    spread.get(0).totals().get("Total") - before.get(0).totals().get("Total"),
                    spread.get(1).totals().get("Total") - before.get(1).totals().get("Total"),
                    spread.get(2).totals().get("Total") - before.get(2).totals().get("Total")));
            for (Screen month : spread) {
                assertEquals(month.totals().get("Total"), month.list().data().stream()
                        .filter(r -> r.text("kind").startsWith("Spend") || r.text("kind").equals("Refund"))
                        .mapToLong(r -> r.cents("amount")).sum(), month.subtitle());
            }
            assertEquals(List.of(before.get(0).status(), "1", before.get(3)), List.of(spread.get(0).status(),
                    Long.toString(spread.get(1).list().data().size() - before.get(1).list().data().size()),
                    spread.get(3)));
            assertNull(spread.get(3).action("next"), "the months the card reaches to are its transactions' own");

            // A row that is a part opens the purchase, whose screen says what it was spread into.
            Screen opened = e.rpc.follow(spread.get(1).call("open"), spread.get(1).list().row(key + "#2").ref())
                    .screen();
            assertEquals(e.rpc.transaction(key), opened);
            assertEquals("Aug 5, 2024 · Citi Card · -$82.05", opened.subtitle());
            Map<String, String> said = new LinkedHashMap<>();
            opened.group("Spread over months").forEach((label, value) -> said.put(label, Shown.text(value)));
            assertEquals("{Total=$82.05, Months=3, Counts=$27.35 a month, First month=August 2024, "
                    + "Last month=October 2024}", said.toString());
            assertEquals(List.of("-$82.05", "Spend", "Aug 5, 2024", "s"), List.of(opened.detail().get("Amount"),
                    opened.detail().get("Kind"), opened.detail().get("Date"),
                    opened.action("spread").get("key").stringValue()));
            assertEquals(List.of("Spread over 3 months"), opened.listWith("decision").column("decision"));

            // A period typed by hand lists the parts dated in it, the newest first; a search tests a part's
            // amount and date, not the purchase's.
            Params threeMonths = Params.of(new Period(LocalDate.parse("2024-08-06"), LocalDate.parse("2024-10-05")))
                    .with("account", ScreensFixture.CARD);
            assertEquals(List.of(key + "#3", key + "#2"), e.rpc.transactions(threeMonths).list().ids().stream()
                    .filter(id -> id.startsWith(key)).toList());
            Params found = card("2024-09").with("search", true, "kind", "spend", "amount_from", 2735,
                    "amount_to", 2735);
            assertEquals(List.of(key + "#2"), e.rpc.transactions(found).list().ids());
            assertEquals(List.of(), e.rpc.transactions(card("2024-08").with("search", true, "amount_from", 8205,
                    "amount_to", 8205)).list().ids());
            assertEquals(key + "#1", e.rpc.transactions(card("2024-08").with("sort", "amount")).list().ids().stream()
                    .filter(id -> id.startsWith(key)).findFirst().orElseThrow());

            // A mark is on the purchase: a list is without its parts dated in the period, counted once.
            assertEquals("Marked as a what-if.", e.rpc.ask("txn.whatif", ref(key)).said());
            Screen marked = e.rpc.transactions(card("2024-09"));
            assertEquals(List.of("Spend, what if, part 2 of 3", spread.get(1).totals().get("Total") + 2735),
                    List.of(marked.list().row(key + "#2").text("kind"),
                            marked.totals().get("Without 1 what-if (-$27.35)")));
            assertEquals("Without 1 what-if (-$54.70)",
                    List.copyOf(e.rpc.transactions(threeMonths).totals().keySet()).getLast());
            assertEquals("No longer a what-if.", e.rpc.ask("txn.whatif", ref(key)).said());

            // The form opens on the months it has. Other months move the parts; what rounding leaves is in the last.
            Form filled = e.rpc.ask("txn.spread.form", ref(key)).form();
            assertEquals("3", filled.value("months").stringValue());
            assertEquals("Nothing changed.", e.rpc.submit(filled.submit(), Params.of("months", "3")).said());
            assertEquals("$82.05 over 12 months: $6.83 a month, $6.92 the last, Aug 2024 to Jul 2025.",
                    e.rpc.submit(filled.submit(), Params.of("months", "12")).said());
            assertEquals("-$6.83 | Spend, part 4 of 12 | Nov 5, 4 of 12 | " + key,
                    row(e.rpc.transactions(card("2024-11")), key + "#4"));
            assertEquals("$6.83 a month, $6.92 the last",
                    Shown.text(e.rpc.transaction(key).group("Spread over months").get("Counts")));

            assertEquals("No longer spread: all of $82.05 counts on Aug 5, 2024.",
                    e.rpc.submit(filled.submit(), Params.of("months", "")).said());
            assertEquals(before, months(e.rpc));
            Screen ended = e.rpc.transaction(key);
            assertEquals(Map.of(), ended.group("Spread over months"));
            assertEquals(List.of("Spread over 3 months", "Spread over 12 months", "No longer spread"),
                    ended.listWith("decision").column("decision"));
            assertEquals(logged + 3, e.count(DECISIONS));
        }
    }

    /** Every row of the list of spread purchases, its cells joined. */
    private static List<String> purchases(Screen spread) {
        return spread.list().lines().stream().map(line -> String.join(" | ", line.texts())).toList();
    }

    @Test
    void theSpreadScreenListsThePurchasesThatStillHaveAPartTheOneThatEndsLastFirst() {
        try (ScreensFixture e = ScreensFixture.spread(tmp)) {
            Screen screen = e.rpc.ask("screen.spread").screen();
            assertEquals(List.of("Spread purchases", "from May 2025", "3 purchases",
                    "{\"method\":\"screen.spread\",\"params\":{}}"),
                    List.of(screen.title(), screen.subtitle(), screen.status(), screen.source().toString()));
            assertEquals(List.of("Merchant", "This month", "Months left", "Total", "Last month", "Category", "Bought"),
                    screen.list().titles());
            String long24 = e.dated("2025-04-28", -556623);
            String housing = e.august(14, "KUTEB");
            // Of the two that end in July 2025, the one whose last part is on the 14th is before the one whose
            // last part is on the 6th. The purchase of August 5, 2024 ended in October 2024.
            assertEquals(List.of(long24, housing, e.dated("2025-05-06", -447575)), screen.list().ids());
            List<String> rows = purchases(screen);
            assertEquals(List.of("$231.92 | 22 | $5,566.23 | Mar 2027 | Uncategorized | Apr 28, 2025",
                    "$51.81 | 2 | $621.77 | Jul 2025 | Housing | Aug 14, 2024",
                    "$1,491.91 | 2 | $4,475.75 | Jul 2025 | Uncategorized | May 6, 2025",
                    "Total | $1,775.64 |  |  |  |  | "),
                    List.of(rows.get(0).substring(rows.get(0).indexOf(" | ") + 3),
                            rows.get(1).substring(rows.get(1).indexOf(" | ") + 3),
                            rows.get(2).substring(rows.get(2).indexOf(" | ") + 3), rows.get(3)));
            // The Total is what the lists of May hold of them: their parts dated in it.
            assertEquals(-177564, e.rpc.transactions(Params.month("2025-05")).list().data().stream()
                    .filter(r -> r.text("kind").contains(", part ")).mapToLong(r -> r.cents("amount")).sum());

            assertEquals(List.of("open", "spread"), screen.actionIds());
            assertEquals(e.rpc.transaction(housing),
                    e.rpc.follow(screen.call("open"), screen.list().row(housing).ref()).screen());
            assertEquals("12", e.rpc.follow(screen.call("spread"), screen.list().row(housing).ref()).form()
                    .value("months").stringValue());
            for (Screen from : List.of(e.rpc.ask("ui.home").screen(), e.rpc.ask("screen.budget").screen())) {
                assertEquals(List.of("S", "screen", "Spread purchases"), List.of(
                        from.action("spread_purchases").get("key").stringValue(),
                        from.action("spread_purchases").get("scope").stringValue(), from.label("spread_purchases")));
                assertEquals(screen, e.rpc.follow(from.call("spread_purchases")).screen());
            }

            // Ended, a purchase leaves the list; so does one whose every part is behind the clock's month.
            e.decisions.setSpread(long24, null);
            assertEquals(List.of("2 purchases", "$1,543.72"), List.of(e.rpc.ask("screen.spread").screen().status(),
                    e.rpc.ask("screen.spread").screen().list().totals().getFirst().text("month")));
        }
    }

    @Test
    void spreadingAPurchaseOfTheCurrentMonthMovesTheBudgetAndTheMonthsAheadAndEndingItPutsThemBack(
            @TempDir Path other) {
        try (ScreensFixture e = ScreensFixture.samples(tmp); ScreensFixture fresh = ScreensFixture.samples(other)) {
            // 4,475.75 from checking on May 6, 2025, the current month; it has no category.
            String key = e.dated("2025-05-06", -447575);
            List<Screen> before = figures(e.rpc);
            Screen may = before.get(0);
            Screen ahead = before.get(2);
            assertEquals(List.of("No purchase has a part in May 2025 or after it. To spread one over months, open "
                    + "it or select it in a list of transactions and choose Spread."),
                    List.of(before.get(4).list().node().get("empty_text").stringValue()));

            assertEquals("$4,475.75 over 3 months: $1,491.91 a month, $1,491.93 the last, May 2025 to Jul 2025.",
                    e.rpc.submit(e.rpc.ask("txn.spread.form", ref(key)).form().submit(), Params.of("months", "3"))
                            .said());
            List<Screen> spread = figures(e.rpc);
            // May counts one part where it counted the whole; June, which has no transaction, counts one.
            assertEquals(List.of(-298384L, -298384L, 149191L, 149191L), List.of(
                    spread.get(0).spending() - may.spending(),
                    spread.get(0).stat("Uncategorized") - may.stat("Uncategorized"),
                    spread.get(1).spending() - before.get(1).spending(),
                    spread.get(1).stat("Uncategorized") - before.get(1).stat("Uncategorized")));
            assertEquals(List.of("-$1,491.91 | Spend, part 2 of 3 | Jun 6, 2 of 3 | " + key),
                    List.of(row(e.rpc.transactions(Params.month("2025-06")), key + "#2")));
            assertNull(e.rpc.transactions(Params.month("2025-05")).action("next"), "June has no transaction");

            // Looking ahead: May has 2,983.84 more left, which June and July spend. By the end of July the
            // whole purchase is spent either way, and what is usual, which it was never part of, is the same.
            Screen now = spread.get(2);
            assertEquals(List.of(298384L, 0L), List.of(
                    now.stat("Discretionary left") - ahead.stat("Discretionary left"),
                    now.stat("Usually spent") - ahead.stat("Usually spent")));
            assertEquals(List.of(149193L, 0L, 0L, 149193L, 0L), List.of(
                    more(now, ahead, 0, "ahead"), more(now, ahead, 1, "ahead"), more(now, ahead, 11, "ahead"),
                    more(now, ahead, 0, "likely"), more(now, ahead, 1, "likely")));
            assertEquals("Purchases spread over months take $2,983.84 of it in these months, which is spent "
                    + "already: At most and Likely are after their parts, and Usually spent is without them.",
                    now.texts().get(1));
            assertEquals(ahead.texts().size() + 1, now.texts().size());
            assertEquals(before.get(3).texts().getFirst(), spread.get(3).texts().getFirst(),
                    "the dashboard looks to the end of August");
            assertEquals(List.of(key), spread.get(4).list().ids());

            // The exported file carries the spread, and applied to a copy without it gives the same screens.
            String file = e.export.export();
            assertEquals(1, file.lines().filter(line -> line.equals("    spread: 3")).count());
            assertEquals(before, figures(fresh.rpc));
            fresh.config.apply(file.getBytes(StandardCharsets.UTF_8));
            assertEquals(spread.subList(0, 3), figures(fresh.rpc).subList(0, 3));
            assertEquals(purchases(spread.get(4)), purchases(figures(fresh.rpc).get(4)));

            assertEquals("No longer spread: all of $4,475.75 counts on May 6, 2025.",
                    e.rpc.submit(e.rpc.ask("txn.spread.form", ref(key)).form().submit(), Params.of("months", ""))
                            .said());
            assertEquals(before, figures(e.rpc));
        }
    }

    /** The budget of May 2025, the current month, and of June; the months ahead; the dashboard; the spread. */
    private static List<Screen> figures(Rpc rpc) {
        return List.of(rpc.ask("screen.budget").screen(),
                rpc.ask("screen.budget", Params.of("month", "2025-06")).screen(), rpc.ask("screen.ahead").screen(),
                rpc.ask("ui.home").screen(), rpc.ask("screen.spread").screen());
    }

    /** How much more a month ahead has in a column of {@code now} than of {@code before}, in cents. */
    private static long more(Screen now, Screen before, int month, String column) {
        return now.list().data().get(month).cents(column) - before.list().data().get(month).cents(column);
    }

    @Test
    void onlyASpendIsSpreadAndOneThatHasStoppedBeingASpendCanOnlyHaveItsSpreadEnded() {
        try (ScreensFixture kinds = ScreensFixture.kinds(tmp)) {
            String only = "Only a spend can be spread over months, and this transaction ";
            long logged = kinds.count(DECISIONS);
            Map<String, String> refused = new LinkedHashMap<>();
            refused.put(kinds.dated("2026-03-14", 3000), only + "is a refund.");
            refused.put(kinds.described("INVENTED CARD"), only + "is a card payment.");
            refused.put(kinds.described("FERNWAY BROKERAGE"), only + "is a transfer.");
            refused.put(kinds.described("INVENTED DINER"), only + "is excluded.");
            refused.put(kinds.described("PINEGATE MILLS"), only + "is money in.");
            refused.forEach((key, why) -> {
                for (Params sent : List.of(ref(key), ref(key).with("values", Params.of("months", "6")))) {
                    JsonNode error = kinds.rpc.error(
                            sent.node().has("values") ? "txn.spread" : "txn.spread.form", sent);
                    assertEquals(List.of(-32000, why),
                            List.of(error.get("code").asInt(), error.get("message").stringValue()));
                }
            });
            assertEquals(-32602, kinds.rpc.error("txn.spread", Params.of("values", Params.of("months", "6")))
                    .get("code").asInt());
            assertEquals(logged, kinds.count(DECISIONS));

            // The cafe is spread, then excluded: it counts for nothing, its parts are struck through in their
            // months, and the form takes nothing but the end of the spread.
            String cafe = kinds.described("INVENTED CAFE");
            assertEquals("$4.75 over 2 months: $2.37 a month, $2.38 the last, Mar 2026 to Apr 2026.",
                    kinds.rpc.submit(kinds.rpc.ask("txn.spread.form", ref(cafe)).form().submit(),
                            Params.of("months", "2")).said());
            Screen march = kinds.rpc.ask("screen.budget", Params.of("month", "2026-03")).screen();
            kinds.decisions.setExcluded(cafe, kinds.category("Reimbursed"));
            assertEquals(237, march.spending()
                    - kinds.rpc.ask("screen.budget", Params.of("month", "2026-03")).screen().spending());
            Line part = kinds.rpc.transactions(Params.month("2026-04")).list().row(cafe + "#2");
            assertEquals(List.of("-$2.38", "Excluded: Reimbursed, part 2 of 2", "struck"),
                    List.of(part.text("amount"), part.text("kind"), part.style("merchant")));
            Form form = kinds.rpc.ask("txn.spread.form", ref(cafe)).form();
            assertEquals("2", form.value("months").stringValue());
            assertEquals(Map.of("months", only + "is excluded."),
                    kinds.rpc.submit(form.submit(), Params.of("months", "3")).form().errors());
            assertEquals("No longer spread: all of $4.75 counts on Mar 6, 2026.",
                    kinds.rpc.submit(form.submit(), Params.of("months", "")).said());
            assertEquals(only + "is excluded.",
                    kinds.rpc.error("txn.spread.form", ref(cafe)).get("message").stringValue());
        }
    }

    @Test
    void aPendingTransactionAndOneOfNoAmountAreNotSpread() {
        try (ScreensFixture small = ScreensFixture.small(tmp)) {
            String pending = ScreenCases.smallKey(small, "pending");
            for (String method : List.of("txn.spread.form", "txn.spread")) {
                assertEquals("This transaction has not posted yet. A pending transaction is replaced by a new one "
                        + "when it posts, so it cannot keep a decision.",
                        small.rpc.error(method, ref(pending)).get("message").stringValue());
            }
            assertEquals(List.of("open", "what_if"), small.rpc.transaction(pending).actionIds());
        }
    }
}
