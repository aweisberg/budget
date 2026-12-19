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
import static budget.core.rpc.ScreenCases.file;
import static budget.core.rpc.ScreenCases.rule;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.app.BrowseService.Txn;
import budget.core.app.BrowseService.TxnQuery;
import budget.core.app.Page;
import budget.core.budget.Period;
import budget.core.classify.Kind;
import budget.core.classify.Rule;
import budget.core.rpc.Shown.Line;
import budget.core.rpc.Shown.ListView;
import budget.core.rpc.Shown.Screen;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The lists that are sent a page at a time (05 §12), on the samples, which no test here changes: each is
 * read a few rows at a time and compared with the same list read in one.
 */
class PagingTest {
    private static final YearMonth AUGUST = YearMonth.parse(ScreensFixture.MONTH);
    private static final Params IN_AUGUST = Params.month(ScreensFixture.MONTH);
    private static final List<Params> SORTS = List.of(Params.of("sort", "date"), Params.of("sort", "amount"),
            Params.of("sort", "merchant"), Params.of("sort", "merchant", "statement_text", true));

    /**
     * An order of the transactions list in its first direction: the params that ask for it, and what it puts
     * in order, said over again from what a row shows, null for the date.
     */
    private record Order(Params params, Comparator<Txn> by) {
        static Order of(String column, Comparator<Txn> by) {
            return new Order(Params.of("sort", column), by);
        }

        static Order ofText(Params params, Function<Txn, String> text) {
            return new Order(params, Comparator.comparing(t -> text.apply(t).toLowerCase(Locale.ROOT)));
        }

        Params params(boolean reversed) {
            return reversed ? params.with("reversed", true) : params;
        }

        /**
         * The rows of a list that is newest first as this order has them: what is equal in the column stays
         * as it was, and the date the other way round is the list turned over.
         */
        List<String> keys(List<Txn> newestFirst, boolean reversed) {
            List<Txn> inOrder = new ArrayList<>(newestFirst);
            if (by != null) {
                inOrder.sort(reversed ? by.reversed() : by);
            }
            return (by == null && reversed ? inOrder.reversed() : inOrder).stream().map(Txn::key).toList();
        }
    }

    /** Where a row stands by its category: the named first, then what has none as its cell says why. */
    private static int noCategory(Txn t) {
        return t.category() != null ? 0 : t.paying() != null ? 2 : t.classification().moneyIn() ? 3 : 1;
    }

    private static final List<Order> ORDERS = List.of(
            Order.ofText(Params.of("sort", "merchant"), Txn::merchant),
            Order.ofText(Params.of("sort", "merchant", "statement_text", true), Txn::statementText),
            Order.of("amount", Comparator.comparingLong(Txn::cents)),
            Order.of("kind", Comparator.comparing(Txn::kind)),
            Order.of("category", Comparator.comparingInt(PagingTest::noCategory)
                    .thenComparing(t -> t.category() == null ? "" : t.category().name().toLowerCase(Locale.ROOT))),
            Order.of("date", null),
            Order.ofText(Params.of("sort", "account"), Txn::accountName),
            Order.ofText(Params.of("sort", "description"), Txn::description));

    @TempDir
    static Path home;
    @TempDir
    static Path spreadHome;
    static ScreensFixture f;
    /** The samples with purchases spread over months, whose lists are of transactions and of parts. */
    static ScreensFixture spread;
    /** A client that is sent every list in one page. */
    static Rpc inOne;

    @BeforeAll
    static void build() {
        f = ScreensFixture.samples(home);
        spread = ScreensFixture.spread(spreadHome);
        inOne = Rpc.of(f.paged(Integer.MAX_VALUE));
    }

    @AfterAll
    static void close() {
        f.close();
        spread.close();
    }

    /**
     * A screen of {@code of} read {@code size} rows at a time to the end is the screen read in one: every row
     * in its place, the totals, the status and all else. Its list with {@code field} is the one that pages, in
     * full pages, and holds no row twice. Answers that list.
     */
    private static ListView pagesMakeTheList(ScreensFixture of, int size, String method, Params params,
            String field) {
        String what = method + " " + params + " by " + size;
        Screen whole = Rpc.of(of.paged(Integer.MAX_VALUE)).ask(method, params).screen();
        Rpc rpc = Rpc.of(of.paged(size));
        Screen first = rpc.ask(method, params).screen();
        ListView list = whole.listWith(field);
        int rows = list.data().size();

        assertEquals(Math.min(rows, size), first.listWith(field).data().size(), what);
        assertEquals(list.totals(), first.listWith(field).totals(), what);
        assertEquals(whole.status(), first.status(), what);
        Rpc.Whole paged = rpc.whole(first);
        assertEquals(whole, paged.screen(), what);
        assertEquals(Math.max(0, (rows - 1) / size), paged.calls(), what);
        assertEquals(rows, new HashSet<>(list.ids()).size(), what);
        return list;
    }

    @Test
    void theTransactionsOfEveryMonthInEverySortAreTheSameAPageAtATime() {
        YearMonth last = YearMonth.from(f.browse.range(null, true).orElseThrow().last());
        int months = 0;
        int most = 0;
        for (YearMonth m = YearMonth.from(f.browse.range(null, true).orElseThrow().first()); !m.isAfter(last);
                m = m.plusMonths(1)) {
            for (Params sort : SORTS) {
                ListView list = pagesMakeTheList(f, 10, "screen.transactions", sort.with(Params.month(m)),
                        "merchant");
                assertEquals(Searches.inTotals(list.data()),
                        list.totals().stream().mapToLong(l -> l.cents("amount")).sum(), m + " " + sort);
                most = Math.max(most, list.data().size());
            }
            months++;
        }
        assertTrue(months > 12 && most > 3 * 10, months + " months, the longest of " + most);
    }

    /**
     * Every column both ways over a month longer than three pages. The rows are those of the list newest
     * first, put in the column's order by a sort that keeps equal rows as they were. The month holds
     * categories and each reason to have none, and every kind but one.
     */
    @Test
    void everyColumnPutsTheListInItsOrderBothWaysAndEqualRowsStayNewestFirst() {
        List<Txn> newestFirst = f.browse.transactions(TxnQuery.of(Period.of(AUGUST)));
        assertEquals(Set.of(0, 1, 2, 3), newestFirst.stream().map(PagingTest::noCategory).collect(Collectors.toSet()));
        assertTrue(newestFirst.stream().map(Txn::kind).distinct().count() >= Kind.values().length - 1);
        assertTrue(newestFirst.size() > 3 * 10, newestFirst.size() + " rows");
        for (Order order : ORDERS) {
            for (boolean reversed : List.of(false, true)) {
                Params params = order.params(reversed).with(IN_AUGUST);
                assertEquals(order.keys(newestFirst, reversed),
                        pagesMakeTheList(f, 10, "screen.transactions", params, "merchant").ids(), params.toString());
            }
            assertNotEquals(order.keys(newestFirst, false), order.keys(newestFirst, true), order.params().toString());
        }
    }

    @Test
    void aNarrowedListIsTheSameAPageAtATime() {
        long busiest = f.browse.transactions(TxnQuery.of(Period.of(AUGUST))).stream().filter(t -> t.category() != null)
                .collect(Collectors.groupingBy(t -> t.category().id(), Collectors.counting())).entrySet().stream()
                .max(Map.Entry.comparingByValue()).orElseThrow().getKey();
        for (Params narrowed : List.of(IN_AUGUST.with("account", ScreensFixture.CARD), IN_AUGUST.with("q", "E"),
                IN_AUGUST.with("uncategorized", true), IN_AUGUST.with("payments", true),
                IN_AUGUST.with("hidden", true), IN_AUGUST.with("category", busiest),
                IN_AUGUST.with("account", "bofa-checking", "q", "des:"))) {
            for (Params sort : SORTS) {
                ListView list = pagesMakeTheList(f, 2, "screen.transactions", sort.with(narrowed), "merchant");
                assertTrue(list.data().size() > 2, narrowed + " holds " + list.data().size());
            }
        }
    }

    /**
     * Where purchases are spread a list is read from two halves, the transactions that are whole and the
     * parts (03 §3), put in order together. Five months with parts among the transactions of two of them and
     * alone in three, in every sort; and a period typed by hand that begins after one part of a purchase and
     * ends before its next, which holds the parts of the other two that are dated in it and nothing of that one.
     */
    @Test
    void aListWithPartsIsTheSameAPageAtATimeInEverySortAndAPeriodCutsBetweenParts() {
        String overTwoYears = spread.dated("2025-04-28", -556623);
        String overAYear = spread.august(14, "KUTEB");
        String overThreeMonths = spread.dated("2025-05-06", -447575);
        Params fiveMonths = Params.of(new Period(LocalDate.parse("2025-04-01"), LocalDate.parse("2025-08-31")));
        for (Params sort : ORDERS.stream().flatMap(o -> Stream.of(o.params(false), o.params(true))).toList()) {
            List<String> ids = pagesMakeTheList(spread, 3, "screen.transactions", sort.with(fiveMonths),
                    "merchant").ids();
            assertEquals(Set.of(overTwoYears + "#1", overTwoYears + "#2", overTwoYears + "#3", overTwoYears + "#4",
                    overTwoYears + "#5", overAYear + "#9", overAYear + "#10", overAYear + "#11", overAYear + "#12",
                    overThreeMonths + "#1", overThreeMonths + "#2", overThreeMonths + "#3"),
                    ids.stream().filter(id -> id.contains("#")).collect(Collectors.toSet()), sort.toString());
            assertTrue(ids.size() > 5 * 3 && !ids.contains(overTwoYears) && !ids.contains(overThreeMonths),
                    sort + " holds " + ids.size());
        }

        Params between = Params.of(new Period(LocalDate.parse("2025-05-07"), LocalDate.parse("2025-06-05")));
        List<String> ids = pagesMakeTheList(spread, 2, "screen.transactions", between, "merchant").ids();
        assertEquals(List.of(overTwoYears + "#2", overAYear + "#10"),
                ids.stream().filter(id -> id.contains("#")).toList());
        assertTrue(ids.size() > 2 && ids.stream().noneMatch(id -> id.startsWith(overThreeMonths)),
                "holds " + ids.size());
    }

    /** A year is some pages long as a client is sent it (03 §4.1), and holds its months' rows, the newest first. */
    @Test
    void aYearIsTheSameAPageAtATimeAndItsRowsAreThoseOfItsMonths() {
        ListView year = pagesMakeTheList(f, 50, "screen.transactions", Params.year(2024), "merchant");
        List<String> ofMonths = new ArrayList<>();
        for (int month = 12; month >= 1; month--) {
            ofMonths.addAll(inOne.ask("screen.transactions", Params.month(YearMonth.of(2024, month)))
                    .screen().list().ids());
        }
        assertEquals(ofMonths, year.ids());
        assertTrue(year.ids().size() > 4 * 50, year.ids().size() + " rows");
    }

    /**
     * Three rows are sent of a month that holds more of every kind. The sums are the test's own, over the
     * list the service gives, and none of them is the sum of the three rows.
     */
    @Test
    void theTotalsOfAFirstPageAreOverEverythingTheListHoldsAndItsMoreSaysWhereToGoOn() {
        int size = 3;
        List<Txn> found = f.browse.transactions(TxnQuery.of(Period.of(AUGUST)));
        Map<String, Long> sums = new LinkedHashMap<>();
        Map<String, Long> sent = new LinkedHashMap<>();
        long paid = 0;
        for (int i = 0; i < found.size(); i++) {
            Txn t = found.get(i);
            if (t.paying() != null && !t.paying().cardSide()) {
                paid += t.totalCents();
                continue;
            }
            String row = switch (t.kind()) {
                case SPEND, REFUND -> "Total";
                case CARD_PAYMENT -> "Card payments (not counted)";
                case TRANSFER -> "Transfers (not counted)";
                case EXCLUDED -> "Excluded (not counted)";
                case MONEY_IN -> "Money in (not counted)";
            };
            sums.merge(row, t.totalCents(), Long::sum);
            sent.merge(row, i < size ? t.totalCents() : 0, Long::sum);
        }
        assertEquals(Set.of("Total", "Card payments (not counted)", "Transfers (not counted)",
                "Excluded (not counted)", "Money in (not counted)"), sums.keySet());
        assertEquals(List.of(37935L, -37935L), List.of(sums.get("Card payments (not counted)"), paid),
                "both sides of each of August's payments are found, and the row is the cards' sides");
        for (String row : List.of("Total", "Excluded (not counted)", "Money in (not counted)")) {
            assertNotEquals(sums.get(row), sent.get(row), row + " lies wholly in the rows sent");
        }

        Rpc rpc = Rpc.of(f.paged(size));
        Screen first = rpc.ask("screen.transactions", IN_AUGUST).screen();

        assertEquals(found.subList(0, size).stream().map(Txn::key).toList(), first.list().ids());
        assertEquals(sums, first.totals());
        assertEquals(List.of("list"), first.types());
        assertEquals(found.size() + " transactions, newest first", first.status());
        assertEquals(Params.of("method", "screen.transactions.more",
                "params", IN_AUGUST.with("sort", "date", "after", size)).node(),
                first.list().more());

        Shown.Rows second = rpc.follow(first.list().more()).rows();
        assertEquals(found.subList(size, 2 * size).stream().map(Txn::key).toList(),
                second.rows().stream().map(r -> r.get("id").stringValue()).toList());
        assertEquals(2 * size, second.more().get("params").get("after").asInt());
        assertEquals(found.stream().map(Txn::key).toList(), rpc.whole(first).screen().list().ids());
    }

    @Test
    void theTransactionsOfEveryRuleAreTheSameAPageAtATime() {
        int most = 0;
        for (Rule r : f.rules.all()) {
            ListView list = pagesMakeTheList(f, 25, "screen.rule", rule(r.id()), "gives");
            most = Math.max(most, list.data().size());
        }
        assertTrue(most > 3 * 25, "the longest holds " + most);
    }

    @Test
    void thePreviewOfARuleListsEveryMatchAPageAtATime() {
        Params broad = rule(ScreenCases.ruleId(f, "Too broad")).with(draft(ScreenCases.NARROWER,
                Long.toString(f.category("Housing")), "", "Too broad"));
        assertEquals(77, pagesMakeTheList(f, 20, "rule.preview", broad, "statement").data().size());
        Params made = draft(List.of("merchant", "contains", "ukejo"), Long.toString(f.category("Dining Out")),
                "Ukejo", "");
        assertEquals(136, pagesMakeTheList(f, 50, "rule.preview", made, "statement").data().size());
    }

    /** The samples' own configuration with every rule taken out: what the rules give is what changes. */
    private static Params withoutRules() {
        String text = f.export.export();
        int from = text.indexOf("\nrules:\n");
        int to = text.indexOf("\nplan:\n");
        assertTrue(from > 0 && to > from, "the export has its rules before its plan");
        return file("budget-config-no-rules.yaml", text.substring(0, from) + "\nrules: []" + text.substring(to));
    }

    @Test
    void theTransactionsAFileChangesAreTheSameAPageAtATime() {
        ListView list = pagesMakeTheList(f, 60, "config.apply", withoutRules(), "statement");
        assertTrue(list.data().size() > 3 * 60, "the file changes " + list.data().size());
    }

    /** The first {@code more} call of each list that pages, three rows to a page. */
    private static Map<String, JsonNode> moreCalls(Rpc rpc) {
        Map<String, JsonNode> calls = new LinkedHashMap<>();
        Map.of("screen.transactions", IN_AUGUST, "screen.rule", rule(f.rules.all().get(f.rules.all().size() - 2).id()),
                "rule.preview",
                draft(List.of("description", "regex", "."), Long.toString(f.category("Housing")), "", ""),
                "config.apply", withoutRules()).forEach(
                        (method, params) -> calls.put(method, rpc.ask(method, params).screen().more()));
        return calls;
    }

    @Test
    void aMoreCallThatWasChangedIsRefusedAsInvalidParams() {
        Rpc rpc = Rpc.of(f.paged(3));
        moreCalls(rpc).forEach((method, more) -> {
            assertEquals(method + ".more", more.get("method").stringValue());
            assertEquals(3, more.get("params").get("after").asInt(), method);
            for (Object after : new Object[] {0, 4, -3, "3", 1.5, null, List.of(3)}) {
                JsonNode error = rpc.response(more, Params.of("after", after)).get("error");
                assertEquals(-32602, error == null ? 0 : error.get("code").asInt(), method + " after " + after);
            }
            ObjectNode without = (ObjectNode) more.deepCopy();
            ((ObjectNode) without.get("params")).remove("after");
            assertEquals("Invalid params: after",
                    rpc.response(without, Params.of()).get("error").get("message").stringValue(), method);
        });

        JsonNode list = moreCalls(rpc).get("screen.transactions");
        for (String own : List.of("from", "to", "sort")) {
            ObjectNode without = (ObjectNode) list.deepCopy();
            ((ObjectNode) without.get("params")).remove(own);
            assertEquals(-32602, rpc.response(without, Params.of()).get("error").get("code").asInt(), own);
        }
        JsonNode preview = moreCalls(rpc).get("rule.preview");
        for (Params changed : List.of(Params.of("values", Params.of("category", "")), Params.of("values", null),
                Params.of("ref", Params.of("rule", 1, "txn", "k")))) {
            assertEquals(-32602, rpc.response(preview, changed).get("error").get("code").asInt(), changed.toString());
        }
    }

    /** A page is of the data as it is at the call: past the end there are no rows and nothing to call. */
    @Test
    void aMoreCallPastTheEndOfItsListAnswersNoRows() {
        Rpc rpc = Rpc.of(f.paged(3));
        moreCalls(rpc).forEach((method, more) -> {
            Shown.Rows past = rpc.follow(Params.from(more).with("params",
                    Params.from(more.get("params")).with("after", 3_000_000)).node()).rows();
            assertEquals(List.of(), past.rows(), method);
            assertNull(past.more(), method);
        });
    }

    /** The core's own page, in one place: the samples' longest lists are sent 200 rows at a time. */
    @Test
    void aPageIsTwoHundredRows() {
        assertEquals(200, Page.SIZE);
        Screen plan = f.rpc.ask("config.apply", withoutRules()).screen();
        assertEquals(200, plan.listWith("statement").data().size());
        assertEquals(200, plan.listWith("statement").more().get("params").get("after").asInt());
        Line last = f.rpc.whole(plan).screen().listWith("statement").data().getLast();
        assertEquals(inOne.ask("config.apply", withoutRules()).screen().listWith("statement").data().getLast(), last);
    }
}
