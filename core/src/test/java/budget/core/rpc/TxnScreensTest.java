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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.app.BrowseService.Txn;
import budget.core.app.Narrowed;
import budget.core.budget.Period;
import budget.core.classify.Category;
import budget.core.classify.CategoryKind;
import budget.core.rpc.Shown.Form;
import budget.core.rpc.Shown.Line;
import budget.core.rpc.Shown.ListView;
import budget.core.rpc.Shown.Screen;
import java.nio.file.Path;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;

/**
 * Categories and decisions on the transaction screens, through the dispatcher. Tests that only read share one
 * copy of the golden fixture; each test that decides something works on a copy of its own.
 */
class TxnScreensTest {
    private static final YearMonth AUGUST = YearMonth.parse(ScreensFixture.MONTH);
    private static final Params CARD_IN_AUGUST =
            Params.month(ScreensFixture.MONTH).with("account", ScreensFixture.CARD);
    private static final String PAYMENTS = "Card payments (not counted)";
    private static final String TRANSFERS = "Transfers (not counted)";
    private static final String EXCLUDED = "Excluded (not counted)";
    private static final String MONEY_IN = "Money in (not counted)";
    private static final String DECISIONS = "SELECT COUNT(*) AS n FROM change_log WHERE kind = 'decision'";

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

    /** A call that is expected to be refused. */
    private record Sent(String method, Params params) {}

    /** The title of the column that names the merchant. */
    private static String heading(Screen screen) {
        return screen.list().node().get("fields").get(0).get("title").stringValue();
    }

    /** The rows of the Decisions list of a transaction screen; empty when it has none. */
    private static List<String> decisions(Screen screen) {
        ListView list = screen.listWith("decision");
        return list == null ? List.of() : list.column("decision");
    }

    /** The count of transactions on the dashboard. */
    private static long counted(Rpc rpc) {
        return Shown.number(rpc.ask("ui.home").screen().blocks("stats").getLast().get("items").get(0).get("value"));
    }

    private static String id(ScreensFixture fixture, String category) {
        return Long.toString(fixture.category(category));
    }

    @Test
    void theMerchantColumnSwitchesBetweenTheNameShownAndTheStatementText() {
        String autopay = f.august(13, "AUTOPAY");
        Screen names = f.rpc.transactions(CARD_IN_AUGUST);
        assertEquals("Merchant", heading(names));
        assertEquals("Citi autopay", names.list().row(autopay).text("merchant"));
        assertEquals("August 2024 · Citi Card", names.subtitle());
        assertEquals("Show statement text", names.action("merchant_text").get("label").stringValue());
        assertNull(names.params().get("statement_text"));

        Shown switched = f.rpc.follow(names.call("merchant_text"));
        assertEquals("replace", switched.nav());
        Screen statement = switched.screen();
        assertEquals("Statement text", heading(statement));
        assertEquals("AUTOPAY 549142659333872RAUTOPAY AUTO-PMT", statement.list().row(autopay).text("merchant"));
        assertEquals("August 2024 · Citi Card · statement text", statement.subtitle());
        assertEquals("Show merchant names", statement.action("merchant_text").get("label").stringValue());
        assertTrue(statement.params().get("statement_text").asBoolean());

        List<Txn> month = f.browse.transactions(Narrowed.in(Period.of(AUGUST)).account(ScreensFixture.CARD).query());
        assertEquals(15, month.size());
        for (Txn t : month) {
            Line named = names.list().row(t.key());
            Line stated = statement.list().row(t.key());
            assertTrue(named.text("merchant").startsWith(t.merchant()), t.description());
            assertTrue(stated.text("merchant").startsWith(t.merchantHint()), t.description());
            assertEquals(named.cell("amount"), stated.cell("amount"));
        }
        assertEquals(names.totals(), statement.totals());
        assertEquals(names, f.rpc.follow(statement.call("merchant_text")).screen());
    }

    @Test
    void theStatementTextSurvivesMonthSortFilterAndReload() {
        Screen statement = f.rpc.transactions(CARD_IN_AUGUST.with("statement_text", true));
        for (JsonNode step : List.of(statement.call("previous"), statement.call("next"),
                statement.list().sort("amount"), statement.list().sort("merchant"))) {
            Screen next = f.rpc.follow(step).screen();
            assertTrue(next.params().get("statement_text").asBoolean(), step.toString());
            assertEquals("Statement text", heading(next), step.toString());
            assertTrue(next.subtitle().endsWith(" · statement text"), step.toString());
        }
        assertEquals(statement, f.rpc.follow(statement.source()).screen());

        Form form = f.rpc.follow(statement.call("search")).form();
        assertTrue(form.submit().get("params").get("screen").get("statement_text").asBoolean());
        Screen found = f.rpc.submit(form, "q", "kuteb").screen();
        assertTrue(found.params().get("statement_text").asBoolean());
        assertEquals(List.of("KUTEB ROTE OF KIGAKUZE ZUVAN HOTOREN RO", "KUTEB ROTE OF KIGAKUZE ZUVAN HOTOREN RO"),
                found.list().column("merchant"));
        assertEquals("Search · August 2024 · Citi Card · matching “kuteb” · statement text", found.subtitle());
    }

    @Test
    void aSortByMerchantSortsByWhatTheColumnShows() {
        Screen byName = f.rpc.transactions(CARD_IN_AUGUST.with("sort", "merchant"));
        Screen byText = f.rpc.transactions(CARD_IN_AUGUST.with("sort", "merchant", "statement_text", true));
        for (Screen screen : List.of(byName, byText)) {
            List<String> shown = screen.list().column("merchant").stream()
                    .map(s -> s.replaceAll(" [×✎].*$", "").toLowerCase(Locale.ROOT)).toList();
            assertEquals(shown.stream().sorted().toList(), shown);
        }
        assertEquals("15 transactions, by merchant", byName.status());
        assertEquals("15 transactions, by statement text", byText.status());
    }

    /** A column of the list as an order: how its first direction and the other are said. */
    private record Order(String column, String way, String otherWay, String sorted) {
        String status(boolean reversed) {
            String said = reversed ? otherWay : way;
            return "15 transactions, "
                    + (column.equals("date") ? said : "by " + column + (reversed ? ", " + said : ""));
        }

        String hint(boolean reversed) {
            return "Sorts the list by " + column + ", " + (reversed ? otherWay : way) + ".";
        }

        String sorted(boolean reversed) {
            return reversed == sorted.equals("ascending") ? "descending" : "ascending";
        }
    }

    /**
     * Every column carries the call that sorts by it (05 §5.2): its first direction from a list in another
     * order, the other way round from a list in its own, and the first again from there. The one column the
     * list is sorted by says which way its values run, the status says the order in words, and each call says
     * what it would do. The rows and the totals are the same in every order.
     */
    @Test
    void everyColumnSortsTheListFromItsHeaderAndTheOtherWayFromThere() {
        Screen byDate = f.rpc.transactions(CARD_IN_AUGUST);
        Screen byAmount = f.rpc.transactions(CARD_IN_AUGUST.with("sort", "amount"));
        assertEquals(List.of(Map.of("date", "descending"), "15 transactions, newest first"),
                List.of(byDate.list().sorted(), byDate.status()));
        List<Order> orders = List.of(new Order("merchant", "A to Z", "Z to A", "ascending"),
                new Order("amount", "largest charge first", "largest charge last", "ascending"),
                new Order("kind", "spends first", "money in first", "ascending"),
                new Order("category", "A to Z", "Z to A", "ascending"),
                new Order("date", "newest first", "oldest first", "descending"),
                new Order("account", "A to Z", "Z to A", "ascending"),
                new Order("description", "A to Z", "Z to A", "ascending"));
        assertEquals(byDate.list().fields(), orders.stream().map(Order::column).toList());
        for (Order order : orders) {
            String column = order.column();
            Screen other = column.equals("date") ? byAmount : byDate;
            Params sorts = CARD_IN_AUGUST.with("sort", column);
            Shown first = f.rpc.follow(other.list().sort(column));
            Shown second = f.rpc.follow(first.screen().list().sort(column));
            assertEquals(List.of("replace", sorts.toString(), "replace", sorts.with("reversed", true).toString()),
                    List.of(first.nav(), first.screen().params().toString(), second.nav(),
                            second.screen().params().toString()), column);
            assertEquals(List.of(order.hint(false), order.hint(true), order.hint(false)),
                    Stream.of(other, first.screen(), second.screen()).map(s -> s.list().sortHint(column)).toList());
            assertEquals(other.list().sort(column), second.screen().list().sort(column), column);
            for (boolean reversed : List.of(false, true)) {
                Screen sorted = (reversed ? second : first).screen();
                assertEquals(List.of(Map.of(column, order.sorted(reversed)), order.status(reversed),
                        Set.copyOf(byDate.list().ids()), byDate.totals()), List.of(sorted.list().sorted(),
                        sorted.status(), Set.copyOf(sorted.list().ids()), sorted.totals()), column + " " + reversed);
                assertEquals(sorted, f.rpc.again(sorted), column + " " + reversed);
            }
            for (String unsorted : first.screen().list().fields()) {
                assertEquals(unsorted.equals(column), first.screen().list().sort(unsorted).get("params")
                        .has("reversed"), column + " then " + unsorted);
            }
        }
        Screen byText = f.rpc.transactions(CARD_IN_AUGUST.with("sort", "merchant", "reversed", true,
                "statement_text", true));
        assertEquals(List.of("15 transactions, by statement text, Z to A", "Sorts the list by statement text, A to Z."),
                List.of(byText.status(), byText.list().sortHint("merchant")));
        assertEquals(byDate.list().column("date").reversed(), f.rpc.follow(byDate.list().sort("date")).screen()
                .list().column("date"));
    }

    /**
     * The one action that sorts where there is no header to click: its form offers the columns, each with its
     * first direction, and the other way round, and opens as the list is. What it answers takes the list's
     * place and keeps the rest of it.
     */
    @Test
    void theSortFormChoosesAColumnAndWhichWayAndKeepsTheRestOfTheList() {
        Params shown = CARD_IN_AUGUST.with("uncategorized", true, "sort", "amount", "reversed", true,
                "statement_text", true);
        Screen list = f.rpc.transactions(shown);
        assertEquals(List.of("Sort", "o", "screen", "normal"), Stream.of("label", "key", "scope", "role")
                .map(p -> list.action("sort").get(p).stringValue()).toList());
        assertEquals("sort", list.actionIds().getLast());
        assertEquals(List.of(), list.actionIds().stream().filter(id -> id.startsWith("sort_")).toList());

        Form form = f.rpc.follow(list.call("sort")).form();
        assertEquals(List.of("Sort", "Sort", List.of("column", "reversed"), list.list().fields(), list.list().titles()),
                List.of(form.title(), form.submitLabel(), form.fields(), form.options("column"),
                        form.labels("column")));
        assertEquals(List.of("A to Z", "largest charge first", "spends first", "A to Z", "newest first", "A to Z",
                "A to Z"), form.hints("column"));
        assertEquals(Map.of("column", "amount", "reversed", "true"), form.filled());

        Shown sorted = f.rpc.submit(form, "column", "category", "reversed", false);
        assertEquals(List.of("replace", CARD_IN_AUGUST.with("uncategorized", true, "sort", "category",
                "statement_text", true).toString()), List.of(sorted.nav(), sorted.screen().params().toString()));
        assertEquals(shown.with("sort", "kind").toString(),
                f.rpc.submit(form, "column", "kind").screen().params().toString());
        assertEquals(Map.of("column", "date", "reversed", "false"),
                f.rpc.follow(f.rpc.transactions(CARD_IN_AUGUST).call("sort")).form().filled());
    }

    @Test
    void aSearchFindsTheNameShownAndTheSourceTextWhicheverIsShown() {
        String autopay = f.august(13, "AUTOPAY");
        String decided = f.august(6, "GAGEHIMELERU");
        for (Params state : List.of(CARD_IN_AUGUST, CARD_IN_AUGUST.with("statement_text", true))) {
            for (String q : List.of("citi autopay", "auto-pmt", "AUTOPAY 5491")) {
                assertEquals(List.of(autopay), f.rpc.transactions(state.with("q", q)).list().ids(), q + " " + state);
            }
            for (String q : List.of("market", "the weekly")) {
                assertEquals(List.of(decided), f.rpc.transactions(state.with("q", q)).list().ids(), q + " " + state);
            }
            // A category's name finds what is excluded in it as well.
            assertEquals(List.of(f.august(23, "GU UNOLIFIF"), decided),
                    f.rpc.transactions(state.with("q", "groceries")).list().ids(), state.toString());
            assertEquals(List.of(f.august(20, "GAGEHIMELERU"), f.august(13, "GAGEHIMELERU"), decided),
                    f.rpc.transactions(state.with("q", "gagehimeleru agi")).list().ids(), state.toString());
        }
    }

    /** How many transactions and what amount. */
    private record Held(long count, long cents) {}

    /** What the view {@code allocation} holds of a month for the categories {@code kinds} names. */
    private static Held allocated(YearMonth month, String kinds) {
        String in = " AS n FROM allocation a JOIN txn_current t ON t.key = a.txn_key LEFT JOIN category c "
                + "ON c.id = a.category_id WHERE t.date LIKE '" + month + "-%' AND (" + kinds + ")";
        return new Held(f.count("SELECT COUNT(*)" + in), f.count("SELECT COALESCE(SUM(a.amount_cents), 0)" + in));
    }

    /**
     * What the view leaves out of a month, of the transactions {@code which} names by what {@code txn_class}
     * says of them: the money in, and of the card payments the cards' own sides, which is what the cards were
     * paid (03 §5.2).
     */
    private static Held leftOut(YearMonth month, String which) {
        String in = " AS n FROM txn_current t JOIN txn_total tt ON tt.txn_key = t.key JOIN txn_class k "
                + "ON k.txn_key = t.key WHERE t.date LIKE '" + month + "-%' AND " + which + " AND tt.copies > 0";
        return new Held(f.count("SELECT COUNT(*)" + in), f.count("SELECT COALESCE(SUM(tt.total_cents), 0)" + in));
    }

    /**
     * Over all accounts, where no card payment counts. The sums are from the tables: {@code Total} is what the
     * view {@code allocation} holds without a category or in an expense category, and each other row is there
     * when the month has a transaction of it: the row of card payments when a card was paid in the month, not
     * when the month holds only the side that paid.
     */
    @Test
    void theTotalsAddUpToTheRowsAndSetAsideWhatIsNotCounted() {
        Map<List<String>, Integer> months = new LinkedHashMap<>();
        for (YearMonth m = YearMonth.of(2022, 6); !m.isAfter(YearMonth.of(2025, 5)); m = m.plusMonths(1)) {
            Screen screen = f.rpc.transactions(Params.month(m));
            Map<String, Long> totals = screen.totals();
            assertEquals(Searches.inTotals(screen.list().data()),
                    totals.values().stream().mapToLong(Long::longValue).sum(), m.toString());

            Map<String, List<Held>> apart = new LinkedHashMap<>();
            apart.put(PAYMENTS, List.of(leftOut(m, "k.source = 'payment' AND k.paid_account = t.account_id")));
            apart.put(TRANSFERS, List.of(allocated(m, "c.kind = 'transfer'")));
            apart.put(EXCLUDED, List.of(allocated(m, "c.kind = 'excluded'")));
            apart.put(MONEY_IN, List.of(leftOut(m, "k.source = 'money_in'")));
            Map<String, Long> expected = new LinkedHashMap<>();
            expected.put("Total", allocated(m, "c.kind IS NULL OR c.kind = 'expense'").cents());
            apart.forEach((label, held) -> {
                if (held.stream().mapToLong(Held::count).sum() > 0) {
                    expected.put(label, held.stream().mapToLong(Held::cents).sum());
                }
            });
            assertEquals(new ArrayList<>(expected.entrySet()), new ArrayList<>(totals.entrySet()), m.toString());
            months.merge(List.copyOf(totals.keySet()), 1, Integer::sum);
        }
        // Every row is there in some month and absent in another.
        assertEquals(Map.of(List.of("Total"), 3, List.of("Total", PAYMENTS), 22,
                List.of("Total", TRANSFERS), 3, List.of("Total", PAYMENTS, TRANSFERS), 5,
                List.of("Total", TRANSFERS, MONEY_IN), 2,
                List.of("Total", PAYMENTS, TRANSFERS, EXCLUDED, MONEY_IN), 1), months);
    }

    @Test
    void aListWithNothingSetAsideHasOneTotalAndSoHasOneNarrowedToACategory() {
        Screen newest = f.rpc.transactions(Params.of());
        assertEquals("2025-05", newest.month());
        assertEquals(List.of("Total"), List.copyOf(newest.totals().keySet()));
        assertEquals(List.of("Uncategorized", "Uncategorized", "Uncategorized"), newest.list().column("category"));

        Screen august = f.rpc.transactions(CARD_IN_AUGUST);
        assertEquals(Map.of("Total", -162731L, PAYMENTS, 32845L, EXCLUDED, 38642L), august.totals());
        assertEquals(List.of("Total", PAYMENTS, EXCLUDED), List.copyOf(august.totals().keySet()));

        // What is excluded in the category is listed in it and is in the other total.
        Screen groceries = f.rpc.transactions(CARD_IN_AUGUST.with("category", f.category("Groceries")));
        assertEquals(List.of("Groceries", "Groceries"), groceries.list().column("category"));
        assertEquals(List.of("Excluded: Reimbursed", "Spend"), groceries.list().column("kind"));
        assertEquals(Map.of("Total", -4918L, EXCLUDED, -9943L), groceries.totals());
        assertEquals("August 2024 · Citi Card · Groceries", groceries.subtitle());

        // A reason's list holds what it excludes, each under the category it has, and its total is nothing.
        Map<String, String> categories = Map.of("Reimbursed", "Groceries", "Points", "Uncategorized");
        for (String reason : List.of("Reimbursed", "Points")) {
            Screen one = f.rpc.transactions(CARD_IN_AUGUST.with("category", f.category(reason)));
            assertEquals(List.of(categories.get(reason)), one.list().column("category"), reason);
            assertEquals(List.of("Excluded: " + reason), one.list().column("kind"), reason);
            assertEquals(Map.of("Total", 0L, EXCLUDED, one.list().data().getFirst().cents("amount")), one.totals());
            assertEquals("August 2024 · Citi Card · " + reason, one.subtitle());
        }
        // What is excluded and has no category is listed with the uncategorized: the points redeemed.
        Screen none = f.rpc.transactions(CARD_IN_AUGUST.with("uncategorized", true));
        assertEquals(List.of("Total", EXCLUDED), List.copyOf(none.totals().keySet()));
        assertEquals(48585L, none.totals().get(EXCLUDED));
        assertEquals(11, none.list().ids().size());
        assertEquals("August 2024 · Citi Card · Uncategorized", none.subtitle());

        Screen payments = f.rpc.transactions(CARD_IN_AUGUST.with("payments", true));
        assertEquals(Map.of("Total", 32845L), payments.totals());
        assertEquals(List.of(f.august(13, "AUTOPAY")), payments.list().ids());
        assertEquals("August 2024 · Citi Card · Card payments", payments.subtitle());
        assertEquals("Nothing in July 2022 is a card payment.", f.rpc.transactions(
                Params.month("2022-07").with("account", "bofa-checking", "payments", true)).list().node()
                .get("empty_text").stringValue());

        // Money in is on checking alone, and a card holds none.
        Screen moneyIn = f.rpc.transactions(Params.month("2024-08").with("money_in", true));
        assertEquals(Map.of("Total", f.moneyIn(AUGUST)), moneyIn.totals());
        assertEquals(List.of(Set.of("Money in"), Set.of("BofA Checking")),
                List.of(Set.copyOf(moneyIn.list().column("category")), Set.copyOf(moneyIn.list().column("account"))));
        assertEquals("August 2024 · Money in", moneyIn.subtitle());
        assertEquals("Nothing in August 2024 is money in.", f.rpc.transactions(CARD_IN_AUGUST.with("money_in", true))
                .list().node().get("empty_text").stringValue());
    }

    @Test
    void hiddenCopiesAreLeftOutOfTheRowsAndTheTotals() {
        String half = f.august(6, "GAGEHIMELERU");
        String whole = f.august(5, "ROFUDACAF");
        Screen august = f.rpc.transactions(CARD_IN_AUGUST);
        assertEquals("Gagehimeleru Market ×1 of 2 ✎", august.list().row(half).text("merchant"));
        assertEquals(-4918, august.list().row(half).cents("amount"));
        assertEquals("Gagehimeleru Agi Cazokubej Pu ×2",
                august.list().row(f.august(13, "GAGEHIMELERU")).text("merchant"));
        assertNull(august.list().row(whole));
        assertEquals("15 transactions, newest first", august.status());

        Screen withHidden = f.rpc.transactions(CARD_IN_AUGUST.with("hidden", true));
        Line hidden = withHidden.list().row(whole);
        assertEquals("Rofudacaf #8673 Educecizeh Ro ×0 of 1", hidden.text("merchant"));
        assertEquals(0, hidden.cents("amount"));
        hidden.cells().values().forEach(c -> assertEquals("muted", c.get("style").stringValue()));
        assertEquals(august.totals(), withHidden.totals());
        assertEquals("16 transactions, newest first", withHidden.status());
        assertEquals("August 2024 · Citi Card · with hidden", withHidden.subtitle());

        Map<String, String> detail = f.rpc.transaction(whole).detail();
        assertEquals("Yes: it is left out of every list and total", detail.get("Hidden"));
        assertEquals("1 of 2 copies: they are left out of every list and total",
                f.rpc.transaction(half).detail().get("Hidden"));
    }

    @Test
    void theFiltersSurviveMonthSortAndSearch() {
        record Filter(String account, String name, Object value, String where, int months) {
            Filter(String name, Object value, String where, int months) {
                this("citi-card", name, value, where, months);
            }
        }
        List<Filter> filters = List.of(
                new Filter("category", f.category("Groceries"), "AND k.category_id = " + id(f, "Groceries")
                        + " AND tt.copies > 0", 3),
                new Filter("uncategorized", true, "AND k.source = 'none' AND tt.copies > 0", 6),
                new Filter("payments", true, "AND k.source = 'payment' AND tt.copies > 0", 6),
                new Filter("bofa-checking", "money_in", true, "AND k.source = 'money_in' AND tt.copies > 0", 12),
                new Filter("hidden", true, "", 6));
        for (Filter filter : filters) {
            String name = filter.name();
            Params narrowed = Params.of("account", filter.account(), name, filter.value());
            Screen screen = f.rpc.transactions(narrowed);
            int months = 0;
            int found = 0;
            while (true) {
                String month = screen.month();
                List<String> ids = screen.list().ids();
                assertEquals(f.count("SELECT COUNT(*) AS n FROM txn_current t JOIN txn_total tt ON tt.txn_key = t.key "
                        + "JOIN txn_class k ON k.txn_key = t.key WHERE t.account_id = '" + filter.account()
                        + "' AND t.date LIKE '" + month + "-%' " + filter.where()), ids.size(), name + " in " + month);
                months++;
                found += ids.size();

                Screen sorted = f.rpc.follow(screen.list().sort("amount")).screen();
                List<Long> amounts = sorted.list().data().stream().map(r -> r.cents("amount")).toList();
                assertEquals(amounts.stream().sorted().toList(), amounts);
                assertEquals(ids.stream().sorted().toList(), sorted.list().ids().stream().sorted().toList());
                Screen searched = f.rpc.transactions(Params.from(sorted.params()).with("q", "a"));
                for (Screen kept : List.of(sorted, searched)) {
                    assertEquals(screen.params().get(name), kept.params().get(name));
                    assertEquals("amount", kept.params().get("sort").stringValue());
                    assertEquals(filter.account(), kept.params().get("account").stringValue());
                }
                assertTrue(sorted.list().ids().containsAll(searched.list().ids()));
                assertEquals("a", searched.params().get("q").stringValue());
                String category = switch (name) {
                    case "category" -> "Groceries";
                    case "uncategorized" -> "Uncategorized";
                    case "payments" -> "Card payment";
                    case "money_in" -> "Money in";
                    default -> null;
                };
                if (category != null) {
                    screen.list().column("category").forEach(c -> assertEquals(category, c));
                }

                JsonNode previous = searched.action("previous");
                if (previous == null) {
                    break;
                }
                Screen before = f.rpc.follow(previous.get("call")).screen();
                assertEquals(searched.params().get(name), before.params().get(name));
                assertEquals("a", before.params().get("q").stringValue());
                screen = f.rpc.transactions(narrowed.with(Params.month(before.month())));
            }
            // A list narrowed to a category starts at the newest month that holds any of it.
            assertEquals(filter.months(), months, name);
            assertTrue(found > 0, name);
        }
    }

    @Test
    void theSearchFormCarriesWhatNarrowsTheListAndItsSubmitSetsIt() {
        Screen screen = f.rpc.transactions(CARD_IN_AUGUST.with("category", f.category("Groceries"), "hidden", true,
                "q", "market", "sort", "amount"));
        Form form = f.rpc.follow(screen.call("search")).form();
        assertEquals(List.of("q", "account", "category", "kind", "amount_from", "amount_to", "from", "to",
                "all_dates", "hidden"), form.fields());
        assertEquals(Map.of("q", "market", "account", "citi-card", "category", id(f, "Groceries"), "kind", "",
                "amount_from", "", "amount_to", "", "from", "2024-08-01", "to", "2024-08-31", "all_dates", "false",
                "hidden", "true"), form.filled());
        assertEquals(Stream.concat(Stream.of("", "uncategorized", "payments", "money_in"),
                        f.categories.choices().stream().map(c -> Long.toString(c.id()))).toList(),
                form.options("category"));
        assertEquals(List.of("Any", "Uncategorized", "Card payments", "Money in"), Stream.of(0, 1, 2, 3)
                .map(i -> form.field("category").get("options").get(i).get("label").stringValue()).toList());

        Shown none = f.rpc.submit(form, "q", "", "account", "", "category", "uncategorized");
        assertEquals("replace", none.nav());
        Params august = Params.month(ScreensFixture.MONTH);
        assertEquals(august.with("uncategorized", true, "hidden", true, "search", true, "sort", "amount").toString(),
                none.screen().params().toString());
        Screen paid = f.rpc.submit(form, "q", "", "account", "bofa-checking", "category", "payments", "hidden", false)
                .screen();
        assertEquals(august.with("account", "bofa-checking", "payments", true, "search", true, "sort", "amount")
                .toString(), paid.params().toString());
        assertEquals("payments", f.rpc.follow(paid.call("search")).form().value("category").stringValue());
        Screen in = f.rpc.submit(form, "q", "", "account", "", "category", "money_in", "hidden", false).screen();
        assertEquals(august.with("money_in", true, "search", true, "sort", "amount").toString(),
                in.params().toString());
        assertEquals("money_in", f.rpc.follow(in.call("search")).form().value("category").stringValue());
        Screen one = f.rpc.submit(form, "q", "kuteb", "category", id(f, "Housing"), "hidden", false).screen();
        assertEquals(august.with("account", "citi-card", "category", f.category("Housing"), "q", "kuteb",
                "search", true, "sort", "amount").toString(), one.params().toString());
        assertEquals(List.of(f.august(14, "KUTEB")), one.list().ids());
    }

    @Test
    void theSearchFormOffersAnArchivedCategoryOnlyWhileTheListIsNarrowedToIt() {
        try (ScreensFixture e = ScreensFixture.samples(tmp)) {
            String housing = id(e, "Housing");
            Params narrowed = CARD_IN_AUGUST.with("category", e.category("Housing"));
            e.categories.setArchived(e.category("Housing"), true);
            assertFalse(e.rpc.ask("txn.search.form", Params.of("screen", CARD_IN_AUGUST)).form().options("category")
                    .contains(housing));
            assertTrue(e.rpc.ask("txn.search.form", Params.of("screen", narrowed)).form().options("category")
                    .contains(housing));
            assertEquals(List.of(e.august(14, "KUTEB")), e.rpc.transactions(narrowed).list().ids());
        }
    }

    @Test
    void homeCountsTheUncategorizedAndOpensThoseOfTheNewestMonth() {
        Screen home = f.rpc.ask("ui.home").screen();
        Shown opened = f.rpc.follow(home.call("uncategorized"));
        assertEquals("push", opened.nav());
        assertEquals(Params.month("2025-05").with("uncategorized", true, "sort", "date").toString(),
                opened.screen().params().toString());
        assertEquals(List.of("Uncategorized", "Uncategorized", "Uncategorized"),
                opened.screen().list().column("category"));

        try (ScreensFixture e = ScreensFixture.empty(tmp)) {
            assertEquals("\"0\"",
                    e.rpc.ask("ui.home").screen().stats().get("Uncategorized").get("value").toString());
        }
    }

    @Test
    void theCategoryFormPutsTheLikeliestFirst() {
        // A category of kind excluded is a reason: the form to exclude offers it, and this one does not.
        List<Category> offered = f.categories.choices().stream()
                .filter(c -> c.kind() != CategoryKind.EXCLUDED).toList();
        List<String> inOrder = offered.stream().map(c -> Long.toString(c.id())).toList();
        assertTrue(inOrder.size() < f.categories.choices().size());
        Map<String, String> groups = new LinkedHashMap<>();
        offered.forEach(c -> groups.put(Long.toString(c.id()), c.group()));

        // Nothing points anywhere: category order, and the field starts on leaving it to the rules.
        Form plain = f.rpc.ask("txn.categorize.form", ref(f.august(5, "ZEBUMUS"))).form();
        assertEquals(Stream.concat(inOrder.stream(), Stream.of("")).toList(), plain.options("category"));
        assertEquals("", plain.value("category").stringValue());
        for (JsonNode option : plain.field("category").get("options")) {
            String value = option.get("value").stringValue();
            assertEquals(value.isEmpty() ? "no rule gives it a category" : groups.get(value),
                    option.get("hint").stringValue());
        }
        assertEquals("No decision (leave it to the rules)",
                plain.field("category").get("options").get(inOrder.size()).get("label").stringValue());

        // The same merchant's other charge is Housing by decision.
        Form history = f.rpc.ask("txn.categorize.form", ref(f.august(28, "KUTEB"))).form();
        String housing = id(f, "Housing");
        assertEquals(Stream.concat(Stream.concat(Stream.of(housing), inOrder.stream().filter(v -> !v.equals(housing))),
                Stream.of("")).toList(), history.options("category"));
        assertEquals(housing, history.value("category").stringValue());

        try (ScreensFixture e = ScreensFixture.samples(tmp)) {
            String dining = id(e, "Dining Out");
            String shopping = id(e, "Shopping");
            String groceries = id(e, "Groceries");
            for (String key : List.of(e.text("SELECT key AS v FROM txn_current WHERE date = '2024-06-11' AND "
                    + "description LIKE 'GAGEHIMELERU%'"), e.text("SELECT key AS v FROM txn_current WHERE date = "
                    + "'2024-06-18' AND description LIKE 'GAGEHIMELERU%'"))) {
                e.decisions.setCategory(key, e.category("Dining Out"));
            }
            e.decisions.setCategory(e.text("SELECT key AS v FROM txn_current WHERE date = '2024-07-16' AND "
                    + "description LIKE 'GAGEHIMELERU%'"), e.category("Shopping"));
            List<String> rest = inOrder.stream()
                    .filter(v -> !List.of(dining, shopping, groceries).contains(v)).toList();

            // Dining Out twice, then Groceries (the fixture's) and Shopping once each, the lower id first.
            Form undecided = e.rpc.ask("txn.categorize.form", ref(e.august(13, "GAGEHIMELERU"))).form();
            assertEquals(Stream.of(Stream.of(dining, groceries, shopping), rest.stream(), Stream.of(""))
                    .flatMap(s -> s).toList(), undecided.options("category"));
            assertEquals(dining, undecided.value("category").stringValue());

            // Its own category comes before the history.
            Form decided = e.rpc.ask("txn.categorize.form", ref(e.august(6, "GAGEHIMELERU"))).form();
            assertEquals(Stream.of(Stream.of(groceries, dining, shopping), rest.stream(), Stream.of(""))
                    .flatMap(s -> s).toList(), decided.options("category"));
            assertEquals(groceries, decided.value("category").stringValue());
        }
    }

    @Test
    void categorizingChangesTheScreensAndClearingHandsItBackToTheRules() {
        try (ScreensFixture e = ScreensFixture.samples(tmp)) {
            String points = e.august(24, "Thankyou");
            long logged = e.count(DECISIONS);
            Map<String, Long> before = e.rpc.transactions(CARD_IN_AUGUST).totals();
            String byRule = "Uncategorized, excluded as Points (Rule 1 “Points redeemed”)";
            Form form = e.rpc.ask("txn.categorize.form", ref(points)).form();
            assertEquals("", form.value("category").stringValue());
            assertEquals(form, e.rpc.follow(form.submit()).form());
            assertEquals("Choose a category.",
                    e.rpc.submit(form.submit(), Params.of()).form().errors().get("category"));
            assertEquals(logged, e.count(DECISIONS));

            assertEquals("Categorized as Groceries.",
                    e.rpc.submit(form.submit(), Params.of("category", id(e, "Groceries"))).said());
            assertEquals(logged + 1, e.count(DECISIONS));
            Screen list = e.rpc.transactions(CARD_IN_AUGUST);
            assertEquals("Groceries", list.list().row(points).text("category"));
            assertEquals(Map.of("Total", before.get("Total") + 48585, PAYMENTS, before.get(PAYMENTS),
                    EXCLUDED, before.get(EXCLUDED) - 48585), list.totals());
            Screen screen = e.rpc.transaction(points);
            Map<String, String> detail = screen.detail();
            assertEquals(List.of("Groceries", "Your decision", byRule),
                    List.of(detail.get("Category"), detail.get("Decided by"), detail.get("The rules say")));
            assertNull(detail.get("Excluded"));
            assertEquals(List.of("Category: Groceries"), decisions(screen));

            Form again = e.rpc.ask("txn.categorize.form", ref(points)).form();
            assertEquals(id(e, "Groceries"), again.value("category").stringValue());
            assertEquals("the rules say " + byRule, again.field("category").get("options")
                    .get(again.options("category").size() - 1).get("hint").stringValue());
            assertEquals("Left to the rules: uncategorized, excluded as Points.",
                    e.rpc.submit(again.submit(), Params.of("category", "")).said());
            assertEquals(logged + 2, e.count(DECISIONS));
            assertEquals(before, e.rpc.transactions(CARD_IN_AUGUST).totals());
            Screen handedBack = e.rpc.transaction(points);
            assertEquals("Rule 1 “Points redeemed”", handedBack.detail().get("Excluded by"));
            assertEquals("Nothing: no rule gives it a category", handedBack.detail().get("Decided by"));
            assertNull(handedBack.detail().get("The rules say"));
            assertEquals(List.of("Category: Groceries", "Category left to the rules"), decisions(handedBack));

            String plain = e.august(5, "ZEBUMUS");
            assertEquals("Left to the rules: uncategorized.",
                    e.rpc.ask("txn.categorize", ref(plain).with("values", Params.of("category", ""))).said());
            assertEquals(logged + 2, e.count(DECISIONS));
            assertEquals("Nothing: no rule gives it a category", e.rpc.transaction(plain).detail().get("Decided by"));
        }
    }

    @Test
    void excludingAsksForTheReasonAndIncludingAgainHandsItBack() {
        try (ScreensFixture e = ScreensFixture.samples(tmp)) {
            String plain = e.august(5, "ZEBUMUS");
            long logged = e.count(DECISIONS);
            Map<String, Long> before = e.rpc.transactions(CARD_IN_AUGUST).totals();
            Form form = e.rpc.ask("txn.exclude.form", ref(plain)).form();
            assertEquals(List.of(id(e, "Reimbursed"), id(e, "Points")), form.options("reason"));
            assertTrue(form.field("reason").get("required").asBoolean());
            assertEquals(form, e.rpc.follow(form.submit()).form());

            for (Params none : List.of(Params.of("reason", "", "note", "Riley owes me"),
                    Params.of("reason", null, "note", "Riley owes me"), Params.of("note", "Riley owes me"))) {
                Shown refused = e.rpc.submit(form.submit(), none);
                assertEquals("none", refused.nav());
                assertEquals("Choose a reason.", refused.form().errors().get("reason"));
                assertEquals("Riley owes me", refused.form().value("note").stringValue());
            }
            assertEquals("Choose one of the reasons listed.",
                    e.rpc.submit(form.submit(), Params.of("reason", id(e, "Groceries"))).form().errors().get("reason"));
            assertEquals(logged, e.count(DECISIONS));

            assertEquals("Excluded: Reimbursed.", e.rpc.submit(form.submit(),
                    Params.of("reason", id(e, "Reimbursed"), "note", "Riley owes me")).said());
            // The reason and the note are one decision: one version under one log row that names both fields.
            assertEquals(logged + 1, e.count(DECISIONS));
            assertEquals(1, e.count("SELECT COUNT(*) AS n FROM txn_override WHERE txn_key = '" + plain + "'"));
            assertEquals("{\"txn_key\":\"" + plain + "\",\"fields\":[\"excluded\",\"note\"]}",
                    e.text("SELECT detail_json AS v FROM change_log ORDER BY id DESC LIMIT 1"));
            Screen list = e.rpc.transactions(CARD_IN_AUGUST);
            assertEquals("Zebumus*Sohafotep Oko Ujoc Zuhi Mu ✎", list.list().row(plain).text("merchant"));
            Line excluded = list.list().row(plain);
            assertEquals(List.of("Uncategorized", "Excluded: Reimbursed"),
                    List.of(excluded.text("category"), excluded.text("kind")));
            assertEquals(List.of("struck"), list.list().fields().stream().map(excluded::style).distinct().toList(),
                    "every cell of the row is struck through");
            assertEquals(Map.of("Total", before.get("Total") + 8205, PAYMENTS, before.get(PAYMENTS),
                    EXCLUDED, before.get(EXCLUDED) - 8205), list.totals());
            Screen screen = e.rpc.transaction(plain);
            Map<String, String> detail = screen.detail();
            assertEquals("Yes: left out of spending and budgets. Reason: Reimbursed", detail.get("Excluded"));
            assertEquals(List.of("Uncategorized", "Your decision", "Nothing: no rule gives it a category",
                    "Riley owes me"), List.of(detail.get("Category"), detail.get("Excluded by"),
                    detail.get("Decided by"), detail.get("Note")));
            assertEquals(List.of("Excluded: Reimbursed; Note: Riley owes me"), decisions(screen));
            assertFalse(screen.actionIds().contains("exclude"));

            // The key that excluded now offers to undo it, from the screen and from the list.
            JsonNode include = screen.action("include");
            assertEquals("Include again", include.get("label").stringValue());
            Form confirm = e.rpc.follow(include.get("call")).form();
            assertEquals(confirm, e.rpc.ask("txn.exclude.form", ref(plain)).form());
            assertEquals(0, confirm.fields().size());
            assertEquals(List.of("Your decision excludes it as Reimbursed.",
                    "Including it again hands it back to the rules, which give it no category."),
                    List.of(confirm.lines().get(1), confirm.lines().get(2)));
            assertEquals("Included again: uncategorized.", e.rpc.submit(confirm.submit(), Params.of()).said());
            assertEquals(logged + 2, e.count(DECISIONS));
            assertEquals(before, e.rpc.transactions(CARD_IN_AUGUST).totals());
            Screen included = e.rpc.transaction(plain);
            assertEquals("Uncategorized", included.detail().get("Category"));
            assertEquals("Riley owes me", included.detail().get("Note"));
            assertNull(included.detail().get("Excluded"));
            assertTrue(included.actionIds().contains("exclude"));
            assertEquals(List.of("Excluded: Reimbursed; Note: Riley owes me", "Included again"),
                    decisions(included));

            JsonNode stale = e.rpc.response(confirm.submit(), Params.of("values", Params.of()));
            assertEquals(-32000, stale.get("error").get("code").asInt());
            assertEquals("This transaction is not excluded, so there is nothing to undo.",
                    stale.get("error").get("message").stringValue());
            assertEquals(logged + 2, e.count(DECISIONS));
        }
    }

    @Test
    void aDecisionWithACategoryAndAReasonShowsBoth() {
        Screen screen = f.rpc.transaction(f.august(23, "GU UNOLIFIF"));
        Map<String, String> detail = screen.detail();
        assertEquals(List.of("Excluded: Reimbursed", "Groceries",
                "Yes: left out of spending and budgets. Reason: Reimbursed", "Your decision", "Your decision",
                "Uncategorized"), List.of(detail.get("Kind"), detail.get("Category"), detail.get("Excluded"),
                detail.get("Excluded by"), detail.get("Decided by"), detail.get("The rules say")));
        assertEquals(List.of("Category: Groceries; Excluded: Reimbursed; Note: Dana paid half back"),
                decisions(screen));
        assertEquals("Include again", screen.action("include").get("label").stringValue());
    }

    /** What a list counts and what is excluded in it. */
    private static List<Long> sums(Screen list) {
        return List.of(list.totals().getOrDefault("Total", 0L), list.totals().getOrDefault(EXCLUDED, 0L));
    }

    @Test
    void anExcludedTransactionKeepsItsCategoryAndItsRowAndIncludingAgainLeavesEverythingAsItWas() {
        try (ScreensFixture e = ScreensFixture.samples(tmp)) {
            long groceries = e.category("Groceries");
            Params reason = Params.of("reason", id(e, "Reimbursed"), "note", "");
            // Groceries by hand on the card, and by a rule.
            String byHand = e.august(6, "GAGEHIMELERU");
            String byRule = e.text("SELECT t.key AS v FROM txn_current t JOIN txn_class k ON k.txn_key = t.key "
                    + "WHERE k.source = 'rule' AND k.category_id = " + groceries + " ORDER BY t.date DESC, t.key "
                    + "LIMIT 1");
            for (String key : List.of(byHand, byRule)) {
                String month = e.text("SELECT substr(date, 1, 7) AS v FROM txn_current WHERE key = '" + key + "'");
                Params inCategory = Params.month(month).with("category", groceries);
                Screen before = e.rpc.transactions(inCategory);
                long amount = before.list().row(key).cents("amount");
                long spending = e.rpc.ask("screen.budget", Params.of("month", month)).screen().spending();
                Map<String, String> was = e.rpc.transaction(key).detail();

                assertEquals("Excluded: Reimbursed.",
                        e.rpc.ask("txn.exclude", ref(key).with("values", reason)).said());
                Screen after = e.rpc.transactions(inCategory);
                assertEquals(before.list().ids(), after.list().ids(), "the row stays where it was");
                Line row = after.list().row(key);
                assertEquals(List.of("struck"), after.list().fields().stream().map(row::style).distinct().toList());
                assertEquals(List.of("Groceries", "Excluded: Reimbursed", amount),
                        List.of(row.text("category"), row.text("kind"), row.cents("amount")));
                assertEquals(List.of(sums(before).get(0) - amount, sums(before).get(1) + amount), sums(after),
                        "the total drops by it");
                assertEquals(spending + amount,
                        e.rpc.ask("screen.budget", Params.of("month", month)).screen().spending());
                Map<String, String> detail = e.rpc.transaction(key).detail();
                assertEquals(List.of("Groceries", "Yes: left out of spending and budgets. Reason: Reimbursed",
                        "Your decision", was.get("Decided by")), List.of(detail.get("Category"),
                        detail.get("Excluded"), detail.get("Excluded by"), detail.get("Decided by")));

                assertEquals("Included again: Groceries.",
                        e.rpc.ask("txn.exclude", ref(key).with("include", true, "values", Params.of())).said());
                assertEquals(before, e.rpc.transactions(inCategory));
                assertEquals(was, e.rpc.transaction(key).detail());
            }

            // Categorize changes the category of an excluded transaction and leaves it excluded.
            e.rpc.ask("txn.exclude", ref(byHand).with("values", reason));
            assertEquals("Categorized as Travel.", e.rpc.ask("txn.categorize",
                    ref(byHand).with("values", Params.of("category", id(e, "Travel")))).said());
            Map<String, String> moved = e.rpc.transaction(byHand).detail();
            assertEquals(
                    List.of("Travel", "Yes: left out of spending and budgets. Reason: Reimbursed", "Your decision"),
                    List.of(moved.get("Category"), moved.get("Excluded"), moved.get("Excluded by")));
            assertFalse(e.rpc.transactions(CARD_IN_AUGUST.with("category", groceries)).list().ids().contains(byHand));
            Screen travel = e.rpc.transactions(CARD_IN_AUGUST.with("category", e.category("Travel")));
            assertEquals(List.of(byHand), travel.list().ids());
            assertEquals(Map.of("Total", 0L, EXCLUDED, travel.list().row(byHand).cents("amount")), travel.totals());

            // And so does handing the category back to the rules, which have none for it.
            assertEquals("Left to the rules: uncategorized, excluded as Reimbursed.", e.rpc.ask("txn.categorize",
                    ref(byHand).with("values", Params.of("category", ""))).said());
            assertEquals("Excluded: Reimbursed", e.rpc.transactions(CARD_IN_AUGUST.with("uncategorized", true))
                    .list().row(byHand).text("kind"));
        }
    }

    @Test
    void aTransactionThatARuleExcludesIsOfferedTheCategoryFormInstead() {
        try (ScreensFixture e = ScreensFixture.samples(tmp)) {
            String points = e.august(24, "Thankyou");
            Screen screen = e.rpc.transaction(points);
            assertEquals(List.of("Uncategorized", "Yes: left out of spending and budgets. Reason: Points",
                    "Rule 1 “Points redeemed”"), List.of(screen.detail().get("Category"),
                    screen.detail().get("Excluded"), screen.detail().get("Excluded by")));
            Form form = e.rpc.ask("txn.exclude.form", ref(points)).form();
            assertEquals(form, e.rpc.follow(screen.call("include")).form());
            assertEquals(form, e.rpc.submit(screen.call("include"), Params.of()).form());
            assertEquals("txn.categorize", form.submit().get("method").stringValue());
            assertEquals(List.of("Rule 1 “Points redeemed” excludes this transaction as Points.",
                    "To count it, choose its category here: your decision wins over the rule."),
                    List.of(form.lines().get(1), form.lines().get(2)));
            assertEquals("", form.value("category").stringValue());

            assertEquals("Categorized as Miscellaneous.",
                    e.rpc.submit(form.submit(), Params.of("category", id(e, "Miscellaneous"))).said());
            Screen counted = e.rpc.transaction(points);
            assertEquals(List.of("Miscellaneous", "Your decision",
                    "Uncategorized, excluded as Points (Rule 1 “Points redeemed”)"),
                    List.of(counted.detail().get("Category"), counted.detail().get("Decided by"),
                            counted.detail().get("The rules say")));
            assertNull(counted.detail().get("Excluded"));
            assertEquals("Left to the rules: uncategorized, excluded as Points.",
                    e.rpc.ask("txn.categorize", ref(points).with("values", Params.of("category", ""))).said());

            // A reason given by hand over the rule's is a decision like any other.
            assertEquals("Excluded: Reimbursed.", e.rpc.ask("txn.exclude", ref(points).with("values",
                    Params.of("reason", id(e, "Reimbursed"), "note", " "))).said());
            assertEquals(List.of("Category: Miscellaneous", "Category left to the rules",
                    "Excluded: Reimbursed"), decisions(e.rpc.transaction(points)));
            assertEquals("Your exclusion is cleared, and a rule still excludes it as Points.",
                    e.rpc.ask("txn.exclude", ref(points).with("include", true, "values", Params.of())).said());
        }
    }

    /** 03 §5.5: a refund needs no excluding. Without the fixture's rule the points redeemed are one. */
    @Test
    void aCardCreditThatNoRuleNamesIsARefundAndTheMonthSpendsLessByIt() {
        try (ScreensFixture e = ScreensFixture.samples(tmp)) {
            String points = e.august(24, "Thankyou");
            Params august = Params.of("month", ScreensFixture.MONTH);
            Map<String, Long> before = e.rpc.transactions(CARD_IN_AUGUST).totals();
            long spent = e.rpc.ask("screen.budget", august).screen().spending();
            assertEquals("Excluded: Points", e.rpc.transactions(CARD_IN_AUGUST).list().row(points).text("kind"));

            e.rules.delete(e.rules.all().getFirst().id());

            Screen list = e.rpc.transactions(CARD_IN_AUGUST);
            Line credit = list.list().row(points);
            assertEquals(List.of(48585L, "Refund", "good", "good", "Uncategorized"), List.of(credit.cents("amount"),
                    credit.text("kind"), credit.style("kind"), credit.style("amount"), credit.text("category")));
            assertEquals(Map.of("Total", before.get("Total") + 48585, PAYMENTS, before.get(PAYMENTS),
                    EXCLUDED, before.get(EXCLUDED) - 48585), list.totals());
            assertEquals(spent - 48585, e.rpc.ask("screen.budget", august).screen().spending());
        }
    }

    @Test
    void withoutAnExcludedCategoryTheFormSaysToAddOne() {
        try (ScreensFixture e = ScreensFixture.samples(tmp)) {
            e.categories.setArchived(e.category("Reimbursed"), true);
            e.categories.setArchived(e.category("Points"), true);
            String plain = e.august(5, "ZEBUMUS");
            long logged = e.count(DECISIONS);
            Form form = e.rpc.ask("txn.exclude.form", ref(plain)).form();
            assertEquals(List.of(), form.options("reason"));
            assertEquals("{\"text\":\"There is no excluded category to give as the reason. Add one on the categories "
                    + "screen, of kind excluded, then exclude this transaction.\",\"style\":\"warn\"}",
                    form.node().get("text").get(1).toString());
            for (Params values : List.of(Params.of("reason", null, "note", ""),
                    Params.of("reason", id(e, "Reimbursed"), "note", ""))) {
                Shown refused = e.rpc.submit(form.submit(), values);
                assertEquals("none", refused.nav());
                assertNotEquals(null, refused.form().field("reason").get("error"));
            }
            assertEquals(logged, e.count(DECISIONS));
            // What was excluded before stays so, and can still be included again.
            String reimbursed = e.august(23, "GU UNOLIFIF");
            assertEquals("Yes: left out of spending and budgets. Reason: Reimbursed",
                    e.rpc.transaction(reimbursed).detail().get("Excluded"));
            assertEquals("Include again?", e.rpc.ask("txn.exclude.form", ref(reimbursed)).form().title());
        }
    }

    @Test
    void renamingShowsTheNameEverywhereAndABlankNameClearsIt() {
        try (ScreensFixture e = ScreensFixture.samples(tmp)) {
            String plain = e.august(5, "ZEBUMUS");
            String shown = "Zebumus*Sohafotep Oko Ujoc Zuhi Mu";
            long logged = e.count(DECISIONS);
            Form form = e.rpc.ask("txn.merchant.form", ref(plain)).form();
            assertEquals(shown, form.value("merchant").stringValue());
            assertEquals(form, e.rpc.follow(form.submit()).form());
            for (String same : List.of(shown, " " + shown + " ", "")) {
                assertEquals("Nothing changed.", e.rpc.submit(form.submit(), Params.of("merchant", same)).said());
            }
            assertEquals(logged, e.count(DECISIONS));

            assertEquals("Renamed to Zebumus Deli.",
                    e.rpc.submit(form.submit(), Params.of("merchant", " Zebumus Deli ")).said());
            assertEquals(logged + 1, e.count(DECISIONS));
            assertEquals("Zebumus Deli", e.rpc.transactions(CARD_IN_AUGUST).list().row(plain).text("merchant"));
            assertEquals("ZEBUMUS*SOHAFOTEP OKO UJOC ZUHI MU",
                    e.rpc.transactions(CARD_IN_AUGUST.with("statement_text", true)).list().row(plain)
                            .text("merchant"));
            Screen screen = e.rpc.transaction(plain);
            assertEquals("Zebumus Deli", screen.title());
            assertEquals(List.of("Zebumus Deli", "Your name for it", "ZEBUMUS*SOHAFOTEP OKO UJOC ZUHI MU"),
                    List.of(screen.detail().get("Merchant"), screen.detail().get("Name from"),
                            screen.detail().get("Statement text")));
            assertEquals(List.of("Merchant: Zebumus Deli"), decisions(screen));
            assertEquals("Zebumus Deli",
                    e.rpc.ask("txn.merchant.form", ref(plain)).form().value("merchant").stringValue());
            assertEquals("Nothing changed.",
                    e.rpc.submit(form.submit(), Params.of("merchant", "Zebumus Deli")).said());

            assertEquals("Your name is cleared: now " + shown + ".",
                    e.rpc.submit(form.submit(), Params.of("merchant", " ")).said());
            assertEquals(logged + 2, e.count(DECISIONS));
            Screen cleared = e.rpc.transaction(plain);
            assertEquals(List.of(shown, "The statement text, cleaned up"),
                    List.of(cleared.title(), cleared.detail().get("Name from")));
            assertEquals(List.of("Merchant: Zebumus Deli", "Merchant name cleared"), decisions(cleared));

            // A name a rule gives is said to be the rule's, and clearing a name of one's own goes back to it.
            String autopay = e.august(13, "AUTOPAY");
            assertEquals("Rule 8", e.rpc.transaction(autopay).detail().get("Name from"));
            assertEquals("Renamed to Card bill.", e.rpc.ask("txn.merchant",
                    ref(autopay).with("values", Params.of("merchant", "Card bill"))).said());
            assertEquals("Your name is cleared: now Citi autopay.", e.rpc.ask("txn.merchant",
                    ref(autopay).with("values", Params.of("merchant", ""))).said());
        }
    }

    @Test
    void aNoteShowsAsAMarkOnTheListAndInFullOnTheScreen() {
        try (ScreensFixture e = ScreensFixture.samples(tmp)) {
            String plain = e.august(5, "ZEBUMUS");
            long logged = e.count(DECISIONS);
            Form form = e.rpc.ask("txn.note.form", ref(plain)).form();
            assertEquals("", form.value("note").stringValue());
            assertEquals(form, e.rpc.follow(form.submit()).form());
            assertEquals("Nothing changed.", e.rpc.submit(form.submit(), Params.of("note", " ")).said());
            assertEquals(logged, e.count(DECISIONS));

            assertEquals("Note saved.", e.rpc.submit(form.submit(), Params.of("note", "Lunch with Riley")).said());
            assertEquals("Zebumus*Sohafotep Oko Ujoc Zuhi Mu ✎",
                    e.rpc.transactions(CARD_IN_AUGUST).list().row(plain).text("merchant"));
            assertEquals(List.of(plain), e.rpc.transactions(CARD_IN_AUGUST.with("q", "riley")).list().ids());
            Screen screen = e.rpc.transaction(plain);
            assertEquals("Lunch with Riley", screen.detail().get("Note"));
            assertEquals(List.of("Note: Lunch with Riley"), decisions(screen));
            assertEquals("Lunch with Riley",
                    e.rpc.ask("txn.note.form", ref(plain)).form().value("note").stringValue());

            assertEquals("Note cleared.", e.rpc.submit(form.submit(), Params.of("note", "")).said());
            assertEquals(logged + 2, e.count(DECISIONS));
            assertEquals("Zebumus*Sohafotep Oko Ujoc Zuhi Mu",
                    e.rpc.transactions(CARD_IN_AUGUST).list().row(plain).text("merchant"));
            assertNull(e.rpc.transaction(plain).detail().get("Note"));
            assertEquals(List.of("Note: Lunch with Riley", "Note cleared"), decisions(e.rpc.transaction(plain)));
        }
    }

    @Test
    void hidingCopiesTakesThemOutOfTheListTheTotalsAndTheHomeCounts() {
        try (ScreensFixture e = ScreensFixture.samples(tmp)) {
            String twice = e.august(13, "GAGEHIMELERU");
            long logged = e.count(DECISIONS);
            Screen start = e.rpc.transactions(CARD_IN_AUGUST);
            long total = start.totals().get("Total");
            long counted = counted(e.rpc);
            Form form = e.rpc.ask("txn.hide.form", ref(twice)).form();
            assertEquals("Hide copies", form.title());
            assertEquals(List.of("0", "1", "2"), form.options("hidden"));
            assertEquals("0", form.value("hidden").stringValue());
            assertEquals("Hidden copies leave every list and total. Nothing is deleted: they can be shown again "
                    + "here.", form.lines().get(1));
            assertEquals(form, e.rpc.follow(form.submit()).form());
            assertEquals("Nothing changed.", e.rpc.submit(form.submit(), Params.of("hidden", "0")).said());
            assertEquals(logged, e.count(DECISIONS));

            assertEquals("1 of 2 copies hidden.", e.rpc.submit(form.submit(), Params.of("hidden", "1")).said());
            Screen half = e.rpc.transactions(CARD_IN_AUGUST);
            assertEquals("Gagehimeleru Agi Cazokubej Pu ×1 of 2", half.list().row(twice).text("merchant"));
            assertEquals(-4918, half.list().row(twice).cents("amount"));
            assertEquals(total + 4918, half.totals().get("Total"));
            assertEquals("1", e.rpc.ask("txn.hide.form", ref(twice)).form().value("hidden").stringValue());

            assertEquals("All 2 copies hidden.", e.rpc.submit(form.submit(), Params.of("hidden", "2")).said());
            Screen gone = e.rpc.transactions(CARD_IN_AUGUST);
            assertNull(gone.list().row(twice));
            assertEquals(total + 9836, gone.totals().get("Total"));
            assertEquals("14 transactions, newest first", gone.status());
            assertEquals("Gagehimeleru Agi Cazokubej Pu ×0 of 2",
                    e.rpc.transactions(CARD_IN_AUGUST.with("hidden", true)).list().row(twice).text("merchant"));
            assertEquals(counted - 1, counted(e.rpc));
            Screen screen = e.rpc.transaction(twice);
            assertEquals("All 2 copies: they are left out of every list and total", screen.detail().get("Hidden"));
            assertEquals("Aug 13, 2024 · Citi Card · $0.00", screen.subtitle());
            assertEquals(List.of("Hidden: 1 copy", "Hidden: 2 copies"), decisions(screen));

            assertEquals("Nothing is hidden.", e.rpc.submit(form.submit(), Params.of("hidden", "0")).said());
            assertEquals(logged + 3, e.count(DECISIONS));
            assertEquals(start, e.rpc.transactions(CARD_IN_AUGUST));

            // One copy: show it or hide it.
            String plain = e.august(5, "ZEBUMUS");
            Form single = e.rpc.ask("txn.hide.form", ref(plain)).form();
            assertEquals("Hide transaction", single.title());
            assertEquals("[{\"value\":\"0\",\"label\":\"Show\"},{\"value\":\"1\",\"label\":\"Hide\"}]",
                    single.field("hidden").get("options").toString());
            assertEquals("Hide", e.rpc.transaction(plain).action("hide").get("label").stringValue());
            assertEquals("Hidden.", e.rpc.submit(single.submit(), Params.of("hidden", "1")).said());
            assertEquals("Show again", e.rpc.transaction(plain).action("hide").get("label").stringValue());
            assertEquals("Hide copies", e.rpc.transaction(twice).action("hide").get("label").stringValue());
            assertEquals("Nothing is hidden.", e.rpc.submit(single.submit(), Params.of("hidden", "0")).said());
        }
    }

    @Test
    void aMonthThatIsHiddenWholeIsReachedOnlyWhileHiddenOnesShow() {
        try (ScreensFixture e = ScreensFixture.samples(tmp)) {
            Params card = Params.of("account", ScreensFixture.CARD);
            Screen newest = e.rpc.transactions(card);
            assertEquals("2024-11", newest.month());
            assertNull(newest.action("next"));
            newest.list().ids().forEach(key -> e.decisions.setHiddenCount(key, (int) e.count(
                    "SELECT count AS n FROM txn_current WHERE key = '" + key + "'")));

            Screen shown = e.rpc.transactions(card);
            assertEquals("2024-10", shown.month());
            assertNull(shown.action("next"));
            Screen withHidden = e.rpc.transactions(card.with("hidden", true));
            assertEquals("2024-11", withHidden.month());
            assertEquals(newest.list().ids(), withHidden.list().ids());
            withHidden.totals().values().forEach(total -> assertEquals(0L, total));
            Screen october = e.rpc.follow(withHidden.call("previous")).screen();
            assertEquals("2024-11",
                    e.rpc.follow(october.call("next")).screen().month());
        }
    }

    @Test
    void aPendingOrRemovedTransactionOffersNoDecisionAndRefusesEveryOne() {
        List<String> methods = List.of("txn.categorize", "txn.exclude", "txn.merchant", "txn.note", "txn.hide");
        List<Params> values = List.of(Params.of("category", "4"), Params.of("reason", "23"),
                Params.of("merchant", "Tea House"), Params.of("note", "a note"), Params.of("hidden", "1"));
        try (ScreensFixture small = ScreensFixture.small(tmp)) {
            String pending = ScreenCases.smallKey(small, "pending");
            String why = "This transaction has not posted yet. A pending transaction is replaced by a new one when "
                    + "it posts, so it cannot keep a decision.";
            for (int i = 0; i < methods.size(); i++) {
                String method = methods.get(i);
                for (Sent call : List.of(new Sent(method + ".form", ref(pending)), new Sent(method, ref(pending)),
                        new Sent(method, ref(pending).with("values", values.get(i))),
                        new Sent(method, ref(pending).with("include", true, "values", Params.of())))) {
                    JsonNode error = small.rpc.error(call.method(), call.params());
                    assertEquals(-32000, error.get("code").asInt(), call.toString());
                    assertEquals(why, error.get("message").stringValue(), call.toString());
                }
            }
            assertEquals(0, small.count("SELECT COUNT(*) AS n FROM txn_override"));
            Screen screen = small.rpc.transaction(pending);
            assertEquals(List.of("open", "what_if"), screen.actionIds(), "a what-if mark is no decision");
            assertEquals("This transaction has not posted yet, so it takes no decisions: a new one replaces it when "
                    + "it posts.", screen.texts().getFirst());
            assertEquals(List.of("open", "categorize", "exclude", "merchant", "note", "hide", "spread", "what_if",
                    "rule"),
                    small.rpc.transaction(ScreenCases.smallKey(small, "posted")).actionIds());
        }
        String removed = ScreenCases.removedKey(f);
        for (int i = 0; i < methods.size(); i++) {
            for (Params sent : List.of(ref(removed), ref(removed).with("values", values.get(i)))) {
                JsonNode error = f.rpc.error(methods.get(i), sent);
                assertEquals(-32000, error.get("code").asInt(), methods.get(i));
                assertEquals("This transaction is not in the ledger.", error.get("message").stringValue());
            }
        }
        Screen screen = f.rpc.transaction(removed);
        assertEquals(List.of("open"), screen.actionIds());
        assertEquals(2, screen.blocks("text").getFirst().get("lines").size());
    }

    @Test
    void everyRefusalIsADomainErrorOrInvalidParamsNeverAnInternalError() {
        Params plain = ref(f.august(5, "ZEBUMUS"));
        Params twice = ref(f.august(13, "GAGEHIMELERU"));
        long logged = f.count(DECISIONS);
        Map<Sent, Integer> calls = new LinkedHashMap<>();
        calls.put(new Sent("txn.categorize", plain.with("values", Params.of("category", "99"))), -32000);
        calls.put(new Sent("txn.categorize", plain.with("values", Params.of("category", "Groceries"))), -32602);
        calls.put(new Sent("txn.categorize", Params.of("values", Params.of("category", "4"))), -32602);
        calls.put(new Sent("txn.categorize.form", Params.of("ref", Params.of())), -32602);
        calls.put(new Sent("txn.categorize.form", ref("tnosuchkey")), -32000);
        calls.put(new Sent("txn.exclude", plain.with("include", true)), -32000);
        calls.put(new Sent("txn.exclude", plain.with("include", true, "values", Params.of())), -32000);
        calls.put(new Sent("txn.exclude", plain.with("include", "yes")), -32602);
        calls.put(new Sent("txn.exclude", ref("tnosuchkey").with("values", Params.of("reason", "23"))), -32000);
        calls.put(new Sent("txn.merchant", Params.of("values", Params.of("merchant", "x"))), -32602);
        calls.put(new Sent("txn.note", plain.with("values", Params.of("note", List.of("a note")))), -32602);
        calls.put(new Sent("txn.hide", plain.with("values", Params.of("hidden", "2"))), -32000);
        calls.put(new Sent("txn.hide", plain.with("values", Params.of("hidden", "-1"))), -32000);
        calls.put(new Sent("txn.hide", twice.with("values", Params.of("hidden", "3"))), -32000);
        calls.put(new Sent("txn.hide", twice.with("values", Params.of("hidden", "both"))), -32602);
        calls.put(new Sent("txn.hide", twice.with("values", Params.of("hidden", "1.5"))), -32602);
        calls.put(new Sent("screen.transactions", Params.of("category", 99)), -32000);
        calls.put(new Sent("screen.transactions", Params.of("category", "4")), -32602);
        calls.put(new Sent("screen.transactions", Params.of("category", 4, "uncategorized", true)), -32602);
        calls.put(new Sent("screen.transactions", Params.of("category", 4, "money_in", true)), -32602);
        calls.put(new Sent("screen.transactions", Params.of("payments", true, "money_in", true)), -32602);
        calls.put(new Sent("screen.transactions", Params.of("money_in", true,
                "ref", Params.month("2024-08").with("uncategorized", true))), -32602);
        calls.put(new Sent("screen.transactions", Params.of("money_in", "yes")), -32602);
        calls.put(new Sent("screen.transactions", Params.of("hidden", "yes")), -32602);
        calls.put(new Sent("screen.transactions", Params.of("sort", "payee")), -32602);
        calls.put(new Sent("screen.transactions", Params.of("sort", "amount", "reversed", "yes")), -32602);
        calls.put(new Sent("txn.sort.form", CARD_IN_AUGUST), -32602);
        calls.put(new Sent("txn.sort.form", Params.of("screen", CARD_IN_AUGUST.with("sort", "payee"))), -32602);
        calls.put(new Sent("txn.sort.form", Params.of("screen", CARD_IN_AUGUST,
                "values", Params.of("column", "payee"))), -32602);
        calls.put(new Sent("txn.sort.form", Params.of("screen", CARD_IN_AUGUST,
                "values", Params.of("reversed", true))), -32602);
        calls.put(new Sent("screen.transactions", Params.of("kind", "spend")), -32602);
        calls.put(new Sent("screen.transactions", Params.of("amount_to", 500)), -32602);
        calls.put(new Sent("screen.transactions", Params.of("search", true, "kind", "spending")), -32602);
        calls.put(new Sent("screen.transactions", Params.of("search", true, "amount_from", -1)), -32602);
        calls.put(new Sent("screen.transactions", Params.of("search", true, "amount_from", "5.00")), -32602);
        Params searched = Params.of("screen", CARD_IN_AUGUST);
        Params typed = Params.from(f.rpc.ask("txn.search.form", searched).form().values());
        calls.put(new Sent("txn.search.form", CARD_IN_AUGUST), -32602);
        calls.put(new Sent("txn.search.form", Params.of("screen", Params.of("category", 99))), -32000);
        calls.put(new Sent("txn.search.form", searched.with("values", typed.with("category", "Groceries"))), -32602);
        calls.put(new Sent("txn.search.form", searched.with("values", typed.with("category", "99"))), -32000);
        calls.put(new Sent("txn.search.form", searched.with("values", typed.with("account", "no-bank"))), -32000);
        calls.put(new Sent("txn.search.form", searched.with("values", typed.with("kind", "spending"))), -32602);
        calls.forEach((call, code) -> {
            JsonNode response = f.rpc.response(call.method(), call.params());
            assertEquals(code, response.path("error").path("code").asInt(0), call + " " + response);
        });
        assertEquals("This transaction has one copy: hide 0 or 1.",
                f.rpc.error("txn.hide", plain.with("values", Params.of("hidden", "2"))).get("message").stringValue());
        assertEquals(logged, f.count(DECISIONS));

        try (ScreensFixture small = ScreensFixture.small(tmp)) {
            Category archived = small.categories.all().stream().filter(c -> c.name().equals("Reimbursed")).findFirst()
                    .orElseThrow();
            JsonNode error = small.rpc.error("txn.categorize", ref(ScreenCases.smallKey(small, "posted"))
                    .with("values", Params.of("category", Long.toString(archived.id()))));
            assertEquals(-32000, error.get("code").asInt());
            assertEquals("The category “Reimbursed” is archived. Bring it back to use it.",
                    error.get("message").stringValue());
        }
    }
}
