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

import static budget.core.rpc.Searches.found;
import static budget.core.rpc.Searches.ids;
import static budget.core.rpc.Searches.says;
import static budget.core.rpc.Searches.sum;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.budget.Period;
import budget.core.classify.Category;
import budget.core.classify.CategoryKind;
import budget.core.classify.Kind;
import budget.core.model.Money;
import budget.core.rpc.Shown.Form;
import budget.core.rpc.Shown.Line;
import budget.core.rpc.Shown.Screen;
import budget.core.view.Formatters;
import budget.core.view.forms.RangeForm;
import budget.core.view.forms.TxnSearchForm;
import java.nio.file.Path;
import java.time.YearMonth;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The search of the transactions (07 §3, WP-37), through the dispatcher, over the samples home: what each
 * field of the form finds, told from the rows of the list of everything, and that what is found is a list as
 * any other. No test here writes.
 */
class SearchScreensTest {
    private static final Params AUGUST = Params.month(ScreensFixture.MONTH);
    private static final String CARD_NAME = "Citi Card";

    @TempDir
    static Path home;
    static ScreensFixture f;
    /** Every transaction that shows, over all accounts and all dates, and its rows. */
    static Screen all;
    static List<Line> rows;
    /** An amount without its sign that half the rows are below, and one that a quarter are above. */
    static long least;
    static long most;

    @BeforeAll
    static void build() {
        f = ScreensFixture.samples(home);
        all = Searches.everything(f.rpc);
        rows = all.list().data();
        List<Long> sizes = rows.stream().map(SearchScreensTest::size).sorted().toList();
        least = sizes.get(sizes.size() / 2);
        most = sizes.get(sizes.size() * 3 / 4);
    }

    @AfterAll
    static void close() {
        f.close();
    }

    /** The list of transactions that {@code params} name, read to its last page. */
    private static Screen inFull(Params params) {
        return f.rpc.whole(f.rpc.transactions(params)).screen();
    }

    private static long size(Line row) {
        return Math.abs(row.cents("amount"));
    }

    private static Predicate<Line> in(String field, String text) {
        return row -> row.text(field).equals(text);
    }

    /**
     * The keys of the transactions that show and hold the text, ignoring case, in the name shown, the bank's
     * merchant text, the description, the category's name or the note: read from the tables, which a row of
     * the list does not show all of.
     */
    private static Set<String> holding(String text) {
        String like = " LIKE '%" + text.toLowerCase(Locale.ROOT) + "%'";
        return Set.of(f.text("SELECT group_concat(t.key) AS v FROM txn_current t "
                + "JOIN txn_total tt ON tt.txn_key = t.key AND tt.copies > 0 "
                + "LEFT JOIN txn_class k ON k.txn_key = t.key LEFT JOIN category g ON g.id = k.category_id "
                + "LEFT JOIN txn_override_current o ON o.txn_key = t.key WHERE lower(k.merchant)" + like
                + " OR lower(t.merchant_hint)" + like + " OR lower(t.description)" + like + " OR lower(g.name)" + like
                + " OR lower(o.note)" + like).split(","));
    }

    @Test
    void aKindFindsTheRowsThatSayItAndAnExcludedOneIsInNoTotal() {
        Searches.eachKindFindsTheRowsThatSayIt(f.rpc, all);
        for (Kind kind : Kind.values()) {
            assertTrue(rows.stream().anyMatch(r -> says(r, kind)), () -> "the samples have no " + kind);
        }
        Screen excluded = found(f.rpc, all, "kind", "excluded");
        assertEquals(Map.of("Total", 0L, "Excluded (not counted)", sum(rows, r -> says(r, Kind.EXCLUDED))),
                excluded.totals());
        assertEquals(Set.of("struck"),
                Set.copyOf(excluded.list().data().stream().map(r -> r.style("amount")).toList()));
    }

    @Test
    void anAmountIsFoundWithoutItsSignFromOneToAnotherEitherOrBoth() {
        record Bounds(String from, String to, long least, long most, String said) {}
        long whole = most / 100 * 100;
        for (Bounds b : List.of(
                new Bounds(Money.toDecimal(least), "", least, Long.MAX_VALUE, Formatters.money(least) + " or more"),
                new Bounds("", Money.toDecimal(most), 0, most, "up to " + Formatters.money(most)),
                new Bounds(Money.toDecimal(least), Money.toDecimal(most), least, most,
                        Formatters.money(least) + " to " + Formatters.money(most)),
                new Bounds(Money.toDecimal(least), Money.toDecimal(least), least, least, Formatters.money(least)),
                new Bounds("", Long.toString(whole / 100), 0, whole, "up to " + Formatters.money(whole)))) {
            Screen of = found(f.rpc, all, "amount_from", b.from(), "amount_to", b.to());
            List<Line> between = rows.stream().filter(r -> size(r) >= b.least() && size(r) <= b.most()).toList();
            assertEquals(between.stream().map(Line::id).toList(), of.list().ids(), b.said());
            assertEquals(
                    List.of(between.size(), Searches.totals(between), "Search · " + all.subtitle() + " · " + b.said()),
                    List.of(of.counted(), of.totals(), of.subtitle()));
            // Money that came in and money that went out, but for the one amount.
            assertEquals(b.least() < b.most(), between.stream().map(r -> Long.signum(r.cents("amount"))).toList()
                    .containsAll(Set.of(-1, 1)), b.said());
            assertNotEquals(rows.size(), between.size(), b.said());
        }
    }

    @Test
    void anAccountAndACategoryNarrowAsTheListsOwnParamsDoAndAReasonOrATransferCanBeChosen() {
        Form form = f.rpc.follow(all.call("search")).form();
        form.field("account").get("options").forEach(option -> {
            String id = option.get("value").stringValue();
            if (!id.isEmpty()) {
                Screen of = found(f.rpc, all, "account", id);
                assertEquals(ids(rows, in("account", option.get("label").stringValue())), of.list().ids(), id);
                assertEquals(inFull(Params.of(all.period()).with("account", id)).list().ids(), of.list().ids());
            }
        });
        for (CategoryKind kind : CategoryKind.values()) {
            Category chosen = f.categories.all().stream().filter(c -> c.kind() == kind && !c.archived()
                    && rows.stream().anyMatch(in("category", c.name()).or(in("kind", "Excluded: " + c.name()))))
                    .findFirst().orElseThrow(() -> new AssertionError("no rows in a category of kind " + kind));
            assertTrue(form.options("category").contains(Long.toString(chosen.id())), chosen.name());
            Screen of = found(f.rpc, all, "category", Long.toString(chosen.id()));
            // In the category, the excluded among them, and for a reason those excluded for it.
            List<Line> held = rows.stream()
                    .filter(in("category", chosen.name()).or(in("kind", "Excluded: " + chosen.name()))).toList();
            assertEquals(held.stream().map(Line::id).toList(), of.list().ids(), chosen.name());
            long excluded = sum(held, r -> says(r, Kind.EXCLUDED));
            assertEquals(sum(held, r -> !says(r, Kind.EXCLUDED)), of.totals().get("Total"), chosen.name());
            assertEquals(held.stream().anyMatch(r -> says(r, Kind.EXCLUDED)) ? excluded : null,
                    of.totals().get("Excluded (not counted)"), chosen.name());
            assertEquals("Search · " + all.subtitle() + " · " + chosen.name(), of.subtitle());
        }
    }

    @Test
    void theTextIsSoughtInTheNameTheBanksTextTheDescriptionTheCategoryAndTheNote() {
        // A note, a name given by hand, a word of a category's name, and letters of the banks' own text.
        for (String text : List.of("weekly shop", "Zodute Books", "grocer", "KUTEB", "a")) {
            Screen of = found(f.rpc, all, "q", "  " + text + " ");
            Set<String> holding = holding(text);
            assertEquals(ids(rows, r -> holding.contains(r.id())), of.list().ids(), text);
            assertEquals("Search · " + all.subtitle() + " · matching “" + text + "”", of.subtitle());
        }
        assertEquals(List.of(f.august(6, "GAGEHIMELERU")), found(f.rpc, all, "q", "WEEKLY SHOP").list().ids());
        Screen none = found(f.rpc, all, "q", "no such shop");
        assertEquals(List.of(List.of(), Map.of(), "Nothing in " + all.subtitle() + " matches “no such shop”."),
                List.of(none.list().ids(), none.totals(), none.list().node().get("empty_text").stringValue()));
    }

    @Test
    void fieldsTogetherFindWhatEveryOneOfThemLetsThroughBetweenTheDatesTyped() {
        Period quarter = new Period(YearMonth.parse("2024-07").atDay(1), YearMonth.parse("2024-09").atEndOfMonth());
        List<Line> ofQuarter = inFull(Params.of(quarter)).list().data();
        Set<String> holding = holding("a");
        Screen of = found(f.rpc, all, "q", "a", "account", ScreensFixture.CARD, "kind", "spend",
                "amount_from", Money.toDecimal(least), "from", quarter.first().toString(),
                "to", quarter.last().toString());
        List<Line> passing = ofQuarter.stream().filter(in("account", CARD_NAME).and(r -> says(r, Kind.SPEND))
                .and(r -> size(r) >= least).and(r -> holding.contains(r.id()))).toList();
        assertEquals(passing.stream().map(Line::id).toList(), of.list().ids());
        assertTrue(passing.size() > 1 && passing.size() < ofQuarter.size() / 4, () -> passing.size() + " found");
        assertEquals(List.of(quarter, Map.of("Total", sum(passing, r -> true)), "Search · "
                        + Formatters.period(quarter) + " · " + CARD_NAME + " · Spend · " + Formatters.money(least)
                        + " or more · matching “a”"),
                List.of(of.period(), of.totals(), of.subtitle()));
        assertEquals(Params.of(quarter).with("account", ScreensFixture.CARD, "q", "a", "search", true,
                "kind", "spend", "amount_from", least, "sort", "date").toString(), of.params().toString());

        Screen nothing = found(f.rpc, of, "kind", "money_in");
        assertEquals(List.of(List.of(), "Nothing in " + Formatters.period(quarter) + " matches “a”."),
                List.of(nothing.list().ids(), nothing.list().node().get("empty_text").stringValue()));
        assertEquals("Nothing in " + Formatters.period(quarter) + " is what the search asks for.",
                found(f.rpc, nothing, "q", "").list().node().get("empty_text").stringValue());
    }

    @Test
    void allDatesIsFromTheFirstTransactionToTheLastWhateverTheTwoDatesSay() {
        Screen august = inFull(AUGUST);
        Form opened = f.rpc.follow(august.call("search")).form();
        assertEquals(List.of("2024-08-01", "2024-08-31", "false"),
                List.of("from", "to", "all_dates").stream().map(opened.filled()::get).toList());
        Screen refunds = found(f.rpc, august, "kind", "refund", "all_dates", true, "from", "never", "to", "");
        assertEquals(List.of(all.period(), ids(rows, r -> says(r, Kind.REFUND))),
                List.of(refunds.period(), refunds.list().ids()));
        // Of an account, from its own first transaction to its own last.
        Screen card = found(f.rpc, august, "account", ScreensFixture.CARD, "kind", "refund", "all_dates", true);
        assertEquals(List.of(f.browse.range(ScreensFixture.CARD, false).orElseThrow(),
                        ids(rows, in("account", CARD_NAME).and(r -> says(r, Kind.REFUND)))),
                List.of(card.period(), card.list().ids()));
        assertNotEquals(all.period(), card.period());
        // The form of what was found opens on the dates it found between, and not on all dates again.
        assertEquals(List.of(all.period().first().toString(), all.period().last().toString(), "false"),
                List.of("from", "to", "all_dates").stream()
                        .map(f.rpc.follow(refunds.call("search")).form().filled()::get).toList());
    }

    @Test
    void aSearchSurvivesAReloadASortAPageAndAMoveToAnotherPeriod() {
        Predicate<Line> sought = in("account", CARD_NAME).and(r -> says(r, Kind.SPEND)).and(r -> size(r) >= least);
        Params fields = Params.of("account", ScreensFixture.CARD, "search", true, "kind", "spend",
                "amount_from", least);
        Screen of = found(f.rpc, inFull(AUGUST), "account", ScreensFixture.CARD, "kind", "spend",
                "amount_from", Money.toDecimal(least));
        assertEquals(AUGUST.with(fields).with("sort", "date").toString(), of.params().toString());
        assertEquals(List.of("open", "range", "previous", "next", "search", "clear_search"),
                of.actionIds().subList(0, 6));
        assertEquals(of, inFull(Params.from(of.params())));

        Shown sorted = f.rpc.follow(of.list().sort("amount"));
        assertEquals(List.of("replace", AUGUST.with(fields).with("sort", "amount").toString()),
                List.of(sorted.nav(), sorted.screen().params().toString()));
        List<Long> amounts = sorted.screen().list().data().stream().map(r -> r.cents("amount")).toList();
        assertEquals(List.of(amounts.stream().sorted().toList(), Set.copyOf(of.list().ids()), of.totals()),
                List.of(amounts, Set.copyOf(sorted.screen().list().ids()), sorted.screen().totals()));

        Rpc paged = Rpc.of(f.paged(2));
        Screen first = paged.ask("screen.transactions", Params.from(of.params())).screen();
        assertEquals(List.of(of.list().ids().subList(0, 2), of.totals(), of.status()),
                List.of(first.list().ids(), first.totals(), first.status()));
        assertEquals(Params.from(of.params()).with("after", 2).toString(), first.more().get("params").toString());
        assertEquals(of.list().ids(), paged.whole(first).screen().list().ids());
        assertTrue(of.list().ids().size() > 4, "more than two pages");

        for (Map.Entry<String, String> move : Map.of("previous", "2024-07", "next", "2024-09").entrySet()) {
            Shown moved = f.rpc.follow(of.call(move.getKey()));
            Params month = Params.month(move.getValue());
            assertEquals(List.of("replace", month.with(fields).with("sort", "date").toString()),
                    List.of(moved.nav(), moved.screen().params().toString()));
            assertEquals(ids(inFull(month).list().data(), sought), moved.screen().list().ids(), move.getKey());
            assertTrue(moved.screen().subtitle().startsWith("Search · "), moved.screen().subtitle());
        }
        Screen chosen = f.rpc.submit(f.rpc.follow(of.call("range")).form(), "range", RangeForm.CUSTOM,
                "from", "2024-10-01", "to", "2024-10-31").screen();
        assertEquals(Params.month("2024-10").with(fields).with("sort", "date").toString(), chosen.params().toString());
    }

    @Test
    void clearingShowsThePeriodWholeInTheSameOrderAndAFormThatNarrowsByNothingIsNoSearch() {
        Screen plain = inFull(AUGUST.with("sort", "amount", "statement_text", true));
        assertEquals(List.of("search", "categorize"), plain.actionIds().subList(4, 6));
        assertEquals(List.of("/ Search", "C Clear search"), List.of("search", "clear_search").stream().map(id -> {
            Screen of = found(f.rpc, plain, "kind", "spend");
            return of.action(id).get("key").stringValue() + " " + of.label(id);
        }).toList());
        Shown cleared = f.rpc.follow(
                found(f.rpc, plain, "q", "a", "kind", "spend", "hidden", true).call("clear_search"));
        assertEquals(List.of("replace", plain), List.of(cleared.nav(), f.rpc.whole(cleared.screen()).screen()));
        assertNull(plain.action("clear_search"));

        // Nothing but dates is the list of those dates, as a month is opened from anywhere.
        Shown july = f.rpc.search(plain, "from", "2024-07-01", "to", "2024-07-31");
        assertEquals(List.of("replace", Params.month("2024-07").with("sort", "amount", "statement_text", true)
                .toString(), "July 2024 · statement text"),
                List.of(july.nav(), july.screen().params().toString(), july.screen().subtitle()));
        // Hidden ones alone make a search: it is something the form asks for.
        assertEquals("Search · August 2024 · with hidden · statement text",
                f.rpc.search(plain, "hidden", true).screen().subtitle());
    }

    @Test
    void whatCannotBeReadIsSaidBesideItsFieldAndTheFormKeepsWhatWasTyped() {
        Form form = f.rpc.follow(inFull(AUGUST).call("search")).form();
        assertEquals(List.of("Search transactions", "Search", Map.of()),
                List.of(form.title(), form.submitLabel(), form.errors()));
        record Wrong(Map<String, String> errors, Object... typed) {}
        for (Wrong wrong : List.of(
                new Wrong(Map.of("amount_from", TxnSearchForm.BAD_AMOUNT), "amount_from", "-5"),
                new Wrong(Map.of("amount_from", TxnSearchForm.BAD_AMOUNT, "amount_to", TxnSearchForm.BAD_AMOUNT),
                        "amount_from", "five", "amount_to", "1.5"),
                new Wrong(Map.of("amount_to", TxnSearchForm.WRONG_WAY), "amount_from", "20", "amount_to", "19.99"),
                new Wrong(Map.of("from", RangeForm.BAD_DATE, "to", RangeForm.BAD_DATE), "from", "August", "to", ""),
                new Wrong(Map.of("to", RangeForm.WRONG_WAY), "from", "2024-08-02", "to", "2024-08-01"),
                new Wrong(Map.of("amount_to", TxnSearchForm.BAD_AMOUNT, "from", RangeForm.BAD_DATE),
                        "q", "kept", "kind", "refund", "amount_to", "$5", "from", "2024-02-30", "hidden", true))) {
            Shown again = f.rpc.submit(form, wrong.typed());
            assertEquals(List.of("none", wrong.errors()), List.of(again.nav(), again.form().errors()));
            assertEquals(Params.from(form.values()).with(wrong.typed()).toString(), again.form().values().toString());
            assertEquals(form.submit(), again.form().submit());
        }
    }

    @Test
    void theDashboardOpensTheFormOverAllAccountsOnItsPeriodAndWhatIsFoundGoesOnTop() {
        Screen dashboard = f.rpc.ask("ui.home", AUGUST).screen();
        assertEquals(List.of("range", "previous", "next", "spending", "uncategorized", "search"),
                dashboard.actionIds().subList(3, 9));
        assertEquals("/ Search", dashboard.action("search").get("key").stringValue() + " " + dashboard.label("search"));
        Form form = f.rpc.follow(dashboard.call("search")).form();
        assertEquals(Map.of("q", "", "account", "", "category", "", "kind", "", "amount_from", "", "amount_to", "",
                "from", "2024-08-01", "to", "2024-08-31", "all_dates", "false", "hidden", "false"), form.filled());
        Shown refunds = f.rpc.submit(form, "kind", "refund");
        assertEquals(List.of("push", AUGUST.with("search", true, "kind", "refund", "sort", "date").toString(),
                        ids(inFull(AUGUST).list().data(), r -> says(r, Kind.REFUND))),
                List.of(refunds.nav(), refunds.screen().params().toString(), refunds.screen().list().ids()));
        assertEquals("replace", f.rpc.search(refunds.screen(), "kind", "spend").nav());
    }
}
