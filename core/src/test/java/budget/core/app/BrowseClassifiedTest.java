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

package budget.core.app;

import static budget.core.app.Pipeline.CITI;
import static budget.core.app.Pipeline.description;
import static budget.core.app.Pipeline.rule;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import budget.core.app.BrowseService.ByRules;
import budget.core.app.BrowseService.CategoryChoices;
import budget.core.app.BrowseService.Decided;
import budget.core.app.BrowseService.Sort;
import budget.core.app.BrowseService.Txn;
import budget.core.app.BrowseService.TxnHistory;
import budget.core.app.BrowseService.TxnQuery;
import budget.core.app.Pipeline.AfterA;
import budget.core.budget.Period;
import budget.core.classify.Category;
import budget.core.classify.CategoryKind;
import budget.core.classify.Classification;
import budget.core.classify.Classification.Source;
import budget.core.classify.NoCategory;
import budget.core.classify.Rule;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The read side over the ledger of 02 §9, all invented. */
class BrowseClassifiedTest {
    private static final Period MARCH = Period.of(YearMonth.of(2024, 3));

    @TempDir
    Path home;

    Pipeline p;
    long dining;

    @BeforeEach
    void open() {
        AfterA ledger = Pipeline.afterA(home);
        p = ledger.p();
        dining = ledger.dining();
        p.rules.add(rule(dining, "Zebra Café", description("cafe")));
    }

    @AfterEach
    void close() {
        p.close();
    }

    private List<Txn> march(String q, Sort sort) {
        return p.browse.transactions(Narrowed.in(MARCH).q(q).query().withSort(sort));
    }

    private List<String> descriptions(TxnQuery query) {
        return p.browse.transactions(query).stream().map(Txn::description).toList();
    }

    @Test
    void aTransactionCarriesItsCategoryAndItsMerchantAsShown() {
        Txn cafe = march(null, Sort.DATE).getLast();
        assertEquals("CAFE", cafe.description());
        assertEquals("CAFE", cafe.merchantHint());
        assertEquals("Zebra Café", cafe.merchant());
        assertEquals(new Classification(dining, "Zebra Café", Source.RULE, 1L), cafe.classification());
        assertEquals(p.categories.required(dining), cafe.category());

        Txn grocer = march(null, Sort.DATE).getFirst();
        assertEquals("Grocer", grocer.merchant());
        assertEquals(new Classification(null, "Grocer", Source.NONE, null), grocer.classification());
        assertNull(grocer.category());

        p.decisions.setCategory(grocer.key(), p.category("Groceries"));
        p.categories.setArchived(p.category("Groceries"), true);
        Txn decided = p.browse.transaction(grocer.key()).orElseThrow().txn();
        assertEquals(Source.MANUAL, decided.classification().source());
        assertEquals("Groceries", decided.category().name());
    }

    @Test
    void sortingAndSearchingUseTheMerchantAsShown() {
        assertEquals(List.of("Books", "Grocer", "Zebra Café"),
                march(null, Sort.MERCHANT).stream().map(Txn::merchant).toList());
        assertEquals(List.of("CAFE"), march("zebra", Sort.DATE).stream().map(Txn::description).toList());
        assertEquals(List.of("CAFE"), march("cafe", Sort.DATE).stream().map(Txn::description).toList());
    }

    @Test
    void searchingAlsoMatchesTheCategoryNameAndTheNote() {
        p.decisions.setNote(p.key(CITI, "BOOKS"), "For Riley's birthday");
        assertEquals(List.of("CAFE"), march("dining", Sort.DATE).stream().map(Txn::description).toList());
        assertEquals(List.of("BOOKS"), march("BIRTHDAY", Sort.DATE).stream().map(Txn::description).toList());
        assertEquals("For Riley's birthday", march("books", Sort.DATE).getFirst().note());
        assertEquals(List.of(), march("uncategorized", Sort.DATE));
    }

    @Test
    void aSortByMerchantFollowsTheTextThatIsShown() {
        p.decisions.setMerchant(p.key(CITI, "BOOKS"), "Zzz Books");
        TxnQuery names = TxnQuery.of(MARCH).withSort(Sort.MERCHANT);
        assertEquals(List.of("GROCER", "CAFE", "BOOKS"), descriptions(names));
        assertEquals(List.of("BOOKS", "CAFE", "GROCER"), descriptions(names.withStatementText(true)));
        assertEquals(List.of("BOOKS", "CAFE", "GROCER"), p.browse.transactions(names.withStatementText(true)).stream()
                .map(Txn::statementText).toList());
    }

    /** Lower case as Java has it, which knows the letters that SQLite's own does not. */
    @Test
    void searchingAndSortingIgnoreCaseBeyondAscii() {
        p.decisions.setMerchant(p.key(CITI, "GROCER"), "Étal du Marché");
        p.decisions.setMerchant(p.key(CITI, "BOOKS"), "épicerie");
        assertEquals(List.of("GROCER"), march("éTAL", Sort.DATE).stream().map(Txn::description).toList());
        assertEquals(List.of("BOOKS"), march("ÉPICERIE", Sort.DATE).stream().map(Txn::description).toList());
        assertEquals(List.of("Zebra Café", "épicerie", "Étal du Marché"),
                march(null, Sort.MERCHANT).stream().map(Txn::merchant).toList());
    }

    /**
     * Four transactions that tie in every sort but those by date and by description, two of them on one day.
     * Each sort, either way round, then goes on newest first, and on one day by the place the ledger gives
     * the two, so a page is the same rows however the list is cut. The date the other way round is the list
     * turned over.
     */
    @Test
    void aSortThatTiesGoesOnNewestFirstSoThatPagesNeverOverlap() {
        Period april = MARCH.plus(1);
        p.upload("2024-04-25T20:00:00Z", Pipeline.citi("Cleared,04/20/2024,PEN,52.10,",
                "Cleared,04/16/2024,TEA,52.10,", "Cleared,04/16/2024,MUG,52.10,", "Cleared,04/12/2024,INK,52.10,"),
                "c.csv");
        List<String> newestFirst = List.of("PEN", "TEA", "MUG", "INK");
        newestFirst.forEach(d -> p.decisions.setMerchant(p.key(CITI, d), "Same"));
        List<String> aToZ = newestFirst.stream().sorted().toList();
        for (Sort sort : Sort.values()) {
            for (boolean reversed : List.of(false, true)) {
                TxnQuery query = TxnQuery.of(april).withSort(sort, reversed);
                String what = sort + (reversed ? " reversed" : "");
                List<String> inOrder = sort == Sort.DESCRIPTION ? aToZ : newestFirst;
                assertEquals(reversed && (sort == Sort.DESCRIPTION || sort == Sort.DATE) ? inOrder.reversed()
                        : inOrder, descriptions(query), what);
                for (int size = 1; size <= 4; size++) {
                    List<Txn> paged = new ArrayList<>();
                    for (int after = 0; after < 4; after += size) {
                        BrowseService.TxnPage page = p.browse.transactions(query, new Page(after, size));
                        assertEquals(new BrowseService.TxnTotals(4, -20840, Map.of(), 0,
                                new BrowseService.Marked(0, 0)), page.totals());
                        paged.addAll(page.rows());
                    }
                    assertEquals(p.browse.transactions(query), paged, what + " by " + size);
                }
            }
        }
    }

    @Test
    void hiddenCopiesLeaveTheCountAndTheTotalAndAWhollyHiddenOneLeavesTheList() {
        String cafe = p.key(CITI, "CAFE");
        Txn whole = march("cafe", Sort.DATE).getFirst();
        assertEquals(List.of(2, 2, 0, -2850L),
                List.of(whole.count(), whole.copies(), whole.hidden(), whole.totalCents()));

        p.decisions.setHiddenCount(cafe, 1);
        Txn half = march("cafe", Sort.DATE).getFirst();
        assertEquals(List.of(2, 1, 1, -1425L), List.of(half.count(), half.copies(), half.hidden(), half.totalCents()));
        assertEquals(3, p.browse.overview().transactions());

        p.decisions.setHiddenCount(cafe, 2);
        assertEquals(List.of("GROCER", "BOOKS"), descriptions(TxnQuery.of(MARCH)));
        TxnQuery withHidden = Narrowed.in(MARCH).withHidden().query();
        assertEquals(List.of("GROCER", "BOOKS", "CAFE"), descriptions(withHidden));
        Txn gone = p.browse.transactions(withHidden).getLast();
        assertEquals(List.of(2, 0, 2, 0L), List.of(gone.count(), gone.copies(), gone.hidden(), gone.totalCents()));
        assertEquals(2, p.browse.overview().transactions());
        assertEquals(2, p.browse.overview().accounts().getFirst().transactions());
        assertEquals(0, p.browse.transaction(cafe).orElseThrow().txn().copies());
    }

    @Test
    void theDatesToShowLeaveOutAMonthThatIsHiddenWholeUnlessHiddenOnesShow() {
        p.upload("2024-04-10T20:00:00Z", Pipeline.citi("Cleared,04/05/2024,TEA,4.00,"), "c.csv");
        assertEquals(LocalDate.of(2024, 4, 5), p.browse.range(null, false).orElseThrow().last());
        p.decisions.setHiddenCount(p.key(CITI, "TEA"), 1);
        assertEquals(LocalDate.of(2024, 3, 16), p.browse.range(CITI, false).orElseThrow().last());
        assertEquals(LocalDate.of(2024, 4, 5), p.browse.range(CITI, true).orElseThrow().last());
    }

    @Test
    void aCategoryOrItsAbsenceNarrowsTheList() {
        assertEquals(List.of("CAFE"), descriptions(Narrowed.in(MARCH).category(dining).query()));
        assertEquals(List.of("GROCER", "BOOKS"),
                descriptions(Narrowed.in(MARCH).noCategory(NoCategory.UNCATEGORIZED).query()));
        assertEquals(List.of("BOOKS"), descriptions(Narrowed.in(MARCH).account(CITI)
                .noCategory(NoCategory.UNCATEGORIZED).q("book").query().withSort(Sort.AMOUNT)));
        assertEquals(List.of(), descriptions(Narrowed.in(MARCH).category(p.category("Travel")).query()));
        assertEquals(2, p.browse.overview().uncategorized());
        p.decisions.setHiddenCount(p.key(CITI, "BOOKS"), 1);
        assertEquals(1, p.browse.overview().uncategorized());
        assertThrows(IllegalArgumentException.class,
                () -> Narrowed.in(MARCH).category(dining).noCategory(NoCategory.UNCATEGORIZED));
    }

    @Test
    void aTransactionSaysWhatTheRulesAloneGiveAndEveryDecisionMadeOnIt() {
        String cafe = p.key(CITI, "CAFE");
        TxnHistory byRule = p.browse.transaction(cafe).orElseThrow();
        Rule rule = p.rules.all().getFirst();
        assertEquals(new ByRules(rule, p.categories.required(dining), null, null, rule, null, false),
                byRule.rules());
        assertEquals(List.of(), byRule.decisions());
        assertNull(byRule.decision());

        long groceries = p.category("Groceries");
        p.clock.set(Instant.parse("2024-03-20T09:00:00Z"));
        p.decisions.setCategory(cafe, groceries);
        p.clock.set(Instant.parse("2024-03-21T09:00:00Z"));
        p.decisions.setNote(cafe, "with Riley");
        p.rules.add(rule(null, "Corner Café", description("cafe")));
        TxnHistory decided = p.browse.transaction(cafe).orElseThrow();
        assertEquals(Source.MANUAL, decided.txn().classification().source());
        assertEquals("with Riley", decided.txn().note());
        assertEquals(new ByRules(p.rules.all().getLast(), p.categories.required(dining), null, null,
                p.rules.all().getFirst(), null, false), decided.rules());
        Category chosen = p.categories.required(groceries);
        assertEquals(List.of(
                new Decided(Instant.parse("2024-03-20T09:00:00Z"), chosen, null, null, null, 0, null),
                new Decided(Instant.parse("2024-03-21T09:00:00Z"), chosen, null, null, "with Riley", 0, null)),
                decided.decisions());
        assertEquals(decided.decisions().getLast(), decided.decision());

        assertEquals(ByRules.NONE, p.browse.transaction(p.key(CITI, "GROCER")).orElseThrow().rules());
    }

    @Test
    void theCategoryFormOffersTheCurrentCategoryThenTheMerchantsHistoryThenTheRest() {
        p.upload("2024-04-10T20:00:00Z", Pipeline.citi("Cleared,04/08/2024,GROCER,9.00,",
                "Cleared,04/07/2024,GROCER,8.00,", "Cleared,04/06/2024,GROCER,7.00,",
                "Cleared,04/05/2024,GROCER,6.00,"), "c.csv");
        List<Txn> april = p.browse.transactions(TxnQuery.of(Period.of(YearMonth.of(2024, 4))));
        long groceries = p.category("Groceries");
        long homeCare = p.category("Home Care");
        long travel = p.category("Travel");
        p.decisions.setCategory(april.get(1).key(), homeCare);
        p.decisions.setCategory(april.get(2).key(), groceries);
        p.decisions.setCategory(april.get(3).key(), groceries);
        // A category of kind excluded is a reason, which the form to exclude offers and this one does not.
        List<Long> inOrder = p.categories.choices().stream().filter(c -> c.kind() != CategoryKind.EXCLUDED)
                .map(Category::id).toList();

        CategoryChoices fresh = p.browse.categoryChoices(p.browse.transaction(april.get(0).key()).orElseThrow().txn());
        assertEquals(2, fresh.likely());
        assertEquals(Stream.concat(Stream.of(groceries, homeCare),
                        inOrder.stream().filter(id -> id != groceries && id != homeCare)).toList(),
                fresh.categories().stream().map(Category::id).toList());

        p.decisions.setCategory(april.get(0).key(), travel);
        CategoryChoices current = p.browse.categoryChoices(
                p.browse.transaction(april.get(0).key()).orElseThrow().txn());
        assertEquals(List.of(travel, groceries, homeCare),
                current.categories().stream().limit(current.likely()).map(Category::id).toList());

        p.categories.setArchived(groceries, true);
        CategoryChoices archived = p.browse.categoryChoices(
                p.browse.transaction(april.get(0).key()).orElseThrow().txn());
        assertEquals(List.of(travel, homeCare),
                archived.categories().stream().limit(archived.likely()).map(Category::id).toList());
        assertFalse(archived.categories().stream().anyMatch(c -> c.id() == groceries));

        CategoryChoices none = p.browse.categoryChoices(p.browse.transaction(p.key(CITI, "BOOKS")).orElseThrow().txn());
        assertEquals(0, none.likely());
        assertEquals(inOrder.stream().filter(id -> id != groceries).toList(),
                none.categories().stream().map(Category::id).toList());
    }

    @Test
    void aRemovedTransactionShowsItsNormalisedMerchantAndNoCategory() {
        String books = p.key(CITI, "BOOKS");
        p.decisions.setCategory(books, dining);
        p.upload(Pipeline.B_AT, Pipeline.B, "b.csv");
        TxnHistory removed = p.browse.transaction(books).orElseThrow();
        assertFalse(removed.current());
        assertEquals(new Classification(null, "Books", Source.NONE, null), removed.txn().classification());
        assertNull(removed.txn().category());
        assertEquals(ByRules.NONE, removed.rules());
        assertEquals(List.of(dining), removed.decisions().stream().map(d -> d.category().id()).toList());
    }
}
