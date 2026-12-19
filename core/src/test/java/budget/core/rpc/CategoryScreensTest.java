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

import static budget.core.rpc.ScreenCases.category;
import static budget.core.rpc.ScreenCases.categoryValues;
import static budget.core.rpc.ScreenCases.ref;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.budget.Period;
import budget.core.classify.Category;
import budget.core.classify.CategoryKind;
import budget.core.rpc.Shown.Form;
import budget.core.rpc.Shown.Line;
import budget.core.rpc.Shown.Screen;
import java.nio.file.Path;
import java.time.YearMonth;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;

/**
 * The categories screen and form, through the dispatcher. Tests that only read share one copy of the golden
 * fixture; each test that changes a category works on a copy of its own.
 */
class CategoryScreensTest {
    private static final String LOGGED = "SELECT COUNT(*) AS n FROM change_log WHERE kind = 'category'";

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

    private static Screen screen(ScreensFixture fixture) {
        return fixture.rpc.ask("screen.categories").screen();
    }

    /** The rows as text, a group's heading as {@code [Group]}, a category as its cells joined. */
    private static List<String> shown(Screen screen) {
        return screen.list().lines().stream().map(row -> {
            List<String> cells = row.texts().stream().filter(t -> !t.isEmpty()).toList();
            return row.kind().equals("group") ? "[" + cells.getFirst() + "]" : String.join(" | ", cells);
        }).toList();
    }

    private static List<String> categoryChoices(ScreensFixture fixture, String method, Params params) {
        return fixture.rpc.ask(method, params).form().options("category");
    }

    @Test
    void categoriesAreListedUnderTheirGroupsWithArchivedOnesLast() {
        Screen screen = screen(f);
        assertEquals("23 categories, 1 archived", screen.status());
        List<String> shown = shown(screen);
        assertEquals(List.of("[Excluded]", "Reimbursed | 1 | Excluded", "Points | 1 | Excluded", "[Lifestyle]",
                "Dining Out | 111 | Expense", "Entertainment | 0 | Expense", "Travel | 0 | Expense"),
                shown.subList(0, 7));
        int living = shown.indexOf("[Living]");
        assertEquals(List.of("Miscellaneous | 0 | Expense", "Film Club | 0 | Expense | Archived", "[Living]"),
                shown.subList(living - 2, living + 1));
        Line archived = screen.list().row(f.category("Film Club"));
        for (JsonNode cell : archived.cells().values()) {
            assertEquals("muted", cell.get("style").stringValue());
        }
        // A kind that does not count is muted; one that does is not.
        assertEquals("muted",
                screen.list().row(f.category("Account Transfers")).cell("kind").get("style").stringValue());
        assertFalse(screen.list().row(f.category("Groceries")).cell("kind").has("style"));
        assertEquals(List.of("enter", "+", "e", "o"), screen.keys());
        Screen home = f.rpc.ask("ui.home").screen();
        assertEquals("screen.categories", home.call("categories").get("method").stringValue());
        assertEquals("screen.rules", home.call("rules").get("method").stringValue());
    }

    @Test
    void aCountIsWhatTheTransactionsListHoldsForTheCategory() {
        Screen screen = screen(f);
        Period range = f.browse.range(null, false).orElseThrow();
        long counted = 0;
        for (Category c : f.categories.all()) {
            long listed = 0;
            YearMonth newest = null;
            for (YearMonth m = YearMonth.from(range.first()); !m.isAfter(YearMonth.from(range.last()));
                    m = m.plusMonths(1)) {
                int held = f.rpc.ask("screen.transactions", Params.month(m).with("category", c.id()))
                        .screen().list().data().size();
                listed += held;
                newest = held > 0 ? m : newest;
            }
            Line row = screen.list().row(c.id());
            assertEquals(listed, row.number("transactions"), c.name());
            counted += listed;

            // Opening the row lists the category's transactions, starting at the newest month that holds any.
            Shown opened = f.rpc.follow(screen.call("open"), row.ref());
            assertEquals("push", opened.nav());
            JsonNode params = opened.screen().params();
            assertEquals(c.id(), params.get("category").asLong());
            assertNull(params.get("ref"));
            assertEquals((newest == null ? YearMonth.from(range.last()) : newest).toString(),
                    opened.screen().month(), c.name());
            assertEquals(newest != null, !opened.screen().list().data().isEmpty(), c.name());
        }
        // The rest are uncategorised, card payments or money in, which no category holds. An excluded
        // transaction is held by its reason, and one that has a category by that as well.
        String apart = "SELECT COUNT(*) AS n FROM txn_class k JOIN txn_total tt ON tt.txn_key = k.txn_key "
                + "WHERE tt.copies > 0 AND ";
        long payments = f.count(apart + "k.source = 'payment'");
        long moneyIn = f.count(apart + "k.source = 'money_in'");
        long twice = f.count(apart + "k.category_id IS NOT NULL AND k.excluded_id IS NOT NULL");
        assertTrue(payments > 0 && moneyIn > 0 && twice > 0);
        assertEquals(f.browse.overview().transactions() - f.browse.overview().uncategorized() - payments - moneyIn
                + twice, counted);
    }

    @Test
    void aCategoryIsAddedRenamedMovedAndGivenAnotherKind() {
        try (ScreensFixture e = ScreensFixture.samples(tmp)) {
            long logged = e.count(LOGGED);
            Form blank = e.rpc.ask("category.form").form();
            assertEquals(List.of("New category", "Save", "category.save"), List.of(blank.title(),
                    blank.submitLabel(), blank.submit().get("method").stringValue()));
            assertEquals(Map.of("name", "", "group", "", "kind", "expense", "sort_order", ""), blank.filled());
            assertEquals(List.of("Expense: money spent. It counts as spending and against budgets.",
                    "Transfer: money moving between your own accounts, such as a card payment. Not counted.",
                    "Excluded: a reason for leaving a transaction out, such as Reimbursed. Not counted."),
                    blank.lines().subList(0, 3));
            assertFalse(blank.lines().stream().anyMatch(l -> l.startsWith("Changing the kind")));
            assertEquals(blank, e.rpc.ask("category.save").form());

            // Without an order it comes last in its group, which is the one of that name whatever the case typed.
            assertEquals("Added Pets.",
                    e.rpc.ask("category.save", categoryValues(" Pets ", "living", "expense", "")).said());
            long pets = e.category("Pets");
            List<String> shown = shown(screen(e));
            assertEquals(List.of("Taxes | 0 | Expense", "Pets | 0 | Expense", "[Transfers]"),
                    shown.subList(shown.indexOf("[Living]") + 11, shown.indexOf("[Living]") + 14));
            assertEquals(11, e.categories.required(pets).sortOrder());
            assertEquals(logged + 1, e.count(LOGGED));

            Form edit = e.rpc.ask("category.form", category(pets)).form();
            assertEquals("Edit category", edit.title());
            assertEquals(Map.of("name", "Pets", "group", "Living", "kind", "expense", "sort_order", "11"),
                    edit.filled());
            assertEquals("Changing the kind changes what counts as spending, for every transaction in the category.",
                    edit.lines().get(3));
            assertEquals(pets, edit.submit().get("params").get("ref").get("category").asLong());
            Params renamed = category(pets).with(categoryValues("Pets and Vet", "Family", "expense", "0"));
            assertEquals("Saved Pets and Vet.", e.rpc.ask("category.save", renamed).said());
            shown = shown(screen(e));
            assertEquals(List.of("[Family]", "Pets and Vet | 0 | Expense", "[Lifestyle]"),
                    shown.subList(shown.indexOf("[Family]"), shown.indexOf("[Family]") + 3));
            assertEquals("Nothing changed.", e.rpc.ask("category.save", renamed).said());
            assertEquals(logged + 2, e.count(LOGGED));

            // A kind that stops or starts counting says so, and the month's total follows.
            Params groceries = category(e.category("Groceries"));
            String total = total(e);
            assertEquals("Saved Groceries. Its amounts no longer count as spending.", e.rpc.ask(
                    "category.save", groceries.with(categoryValues("Groceries", "Living", "transfer", "4"))).said());
            assertEquals(CategoryKind.TRANSFER, e.categories.required(e.category("Groceries")).kind());
            assertFalse(total.equals(total(e)));
            assertEquals("Saved Groceries. Its amounts now count as spending.", e.rpc.ask("category.save",
                    groceries.with(categoryValues("Groceries", "Living", "expense", "4"))).said());
            assertEquals(total, total(e));
            assertEquals(logged + 4, e.count(LOGGED));
        }
    }

    /** The total of the Citi card's August 2024. */
    private static String total(ScreensFixture fixture) {
        return fixture.rpc.ask("screen.transactions",
                Params.month(ScreensFixture.MONTH).with("account", ScreensFixture.CARD)).screen().list().totals()
                .getFirst().text("amount");
    }

    @Test
    void anArchivedCategoryLeavesTheChoiceListsAndStaysOnItsTransactions() {
        try (ScreensFixture e = ScreensFixture.samples(tmp)) {
            long groceries = e.category("Groceries");
            String id = Long.toString(groceries);
            String decided = e.august(6, "GAGEHIMELERU");
            Params other = ref(e.august(5, "ZEBUMUS"));
            long logged = e.count(LOGGED);
            Screen screen = screen(e);
            assertTrue(categoryChoices(e, "txn.categorize.form", other).contains(id));

            JsonNode row = screen.list().row(groceries).ref();
            assertEquals("Archived Groceries. It leaves the choice lists and stays on its 88 transactions.",
                    e.rpc.follow(screen.call("archive"), row).said());
            assertEquals(logged + 1, e.count(LOGGED));
            screen = screen(e);
            assertEquals("23 categories, 2 archived", screen.status());
            int transfers = shown(screen).indexOf("[Transfers]");
            assertEquals(List.of("Taxes | 0 | Expense", "Groceries | 88 | Expense | Archived", "[Transfers]"),
                    shown(screen).subList(transfers - 2, transfers + 1));
            assertFalse(categoryChoices(e, "txn.categorize.form", other).contains(id));
            assertFalse(categoryChoices(e, "rule.form", Params.of()).contains(id));
            assertFalse(categoryChoices(e, "txn.search.form", Params.of("screen", Params.of())).contains(id));
            assertEquals("Groceries", e.browse.transaction(decided).orElseThrow().txn().category().name());
            // The transaction keeps it, and can still be listed by it.
            List<Line> held = e.rpc.ask("screen.transactions",
                    Params.month(ScreensFixture.MONTH).with("category", groceries)).screen().list().data();
            assertTrue(held.stream().anyMatch(r -> r.id().equals(decided)));
            assertEquals("Groceries", held.getFirst().text("category"));

            assertEquals("Brought back Groceries.", e.rpc.follow(screen.call("archive"), row).said());
            assertTrue(categoryChoices(e, "txn.categorize.form", other).contains(id));
            assertEquals("23 categories, 1 archived", screen(e).status());
            assertEquals(logged + 2, e.count(LOGGED));

            // One that holds nothing says only that it leaves the lists.
            assertEquals("Archived Travel. It leaves the choice lists.",
                    e.rpc.ask("category.archive", category(e.category("Travel"))).said());
        }
    }

    @Test
    void aNameThatIsBlankOrTakenIsAnErrorOnTheNameAndWritesNothing() {
        long logged = f.count(LOGGED);
        Params groceries = category(f.category("Groceries"));
        Map<Params, Map<String, String>> refused = new LinkedHashMap<>();
        refused.put(categoryValues("  ", "Living", "expense", ""), Map.of("name", "A category needs a name."));
        refused.put(categoryValues("dining out", "Lifestyle", "expense", ""),
                Map.of("name", "There is already a category named “Dining Out”."));
        refused.put(categoryValues("film club", "Lifestyle", "expense", ""), Map.of("name",
                "There is already a category named “Film Club”, archived. Bring it back, or choose another name."));
        refused.put(groceries.with(categoryValues("Dining Out", "Living", "expense", "0")),
                Map.of("name", "There is already a category named “Dining Out”."));
        refused.put(groceries.with(categoryValues("Groceries", "Living", "saving", "first")), Map.of("kind",
                "Choose one of the three kinds.", "sort_order",
                "Type a whole number, or leave it blank to put the category last in its group."));
        refused.forEach((params, errors) -> {
            Form form = f.rpc.ask("category.save", params).form();
            assertEquals(errors, form.errors(), params.toString());
            JsonNode typed = params.node().get("values");
            form.filled().forEach((name, value) ->
                    assertEquals(typed.get(name).stringValue().strip(), value, params.toString()));
            assertEquals(params.node().has("ref"), form.submit().get("params").has("ref"));
        });
        // Its own name in another case is a rename, not a clash.
        assertTrue(f.rpc.ask("category.save", groceries.with(categoryValues("GROCERIES", "Living", "saving", "0")))
                .form().errors().keySet().equals(java.util.Set.of("kind")));
        assertEquals(logged, f.count(LOGGED));
        for (String method : List.of("category.form", "category.save", "category.archive")) {
            JsonNode error = f.rpc.error(method, category(99));
            assertEquals(-32000, error.get("code").asInt(), method);
            assertEquals("There is no category 99.", error.get("message").stringValue(), method);
        }
    }
}
