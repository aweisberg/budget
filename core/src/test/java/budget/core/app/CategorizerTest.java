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
import static budget.core.app.Pipeline.citi;
import static budget.core.app.Pipeline.anything;
import static budget.core.app.Pipeline.description;
import static budget.core.app.Pipeline.rule;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.app.Categorizer.Recompute;
import budget.core.app.Pipeline.AfterA;
import budget.core.classify.CategoryKind;
import budget.core.classify.CategorySpec;
import budget.core.classify.Classification;
import budget.core.classify.InvalidRule;
import budget.core.classify.Rule;
import budget.core.model.ChangeKind;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Rules, manual decisions and imports against the ledger of 02 §9, all invented. */
class CategorizerTest {

    @TempDir
    Path home;

    Pipeline p;
    long groceries;
    long dining;
    long shopping;

    @BeforeEach
    void open() {
        AfterA ledger = Pipeline.afterA(home);
        p = ledger.p();
        groceries = ledger.groceries();
        dining = ledger.dining();
        shopping = ledger.shopping();
    }

    @AfterEach
    void close() {
        p.close();
    }

    private void assertOneRowPerCurrentTransaction() {
        Set<String> current = p.current(CITI).stream().map(s -> s.value().key()).collect(Collectors.toSet());
        assertEquals(current, p.classes().keySet());
    }

    @Test
    void withoutRulesEveryTransactionHasARowWithNoCategory() {
        assertEquals(Map.of("CAFE", "none | Cafe | none | -", "BOOKS", "none | Books | none | -",
                "GROCER", "none | Grocer | none | -"), p.classified(CITI));
    }

    @Test
    void theFirstMatchingRuleWinsAndANewRuleLandsFirst() {
        long broad = p.rules.add(rule(shopping, null, anything())).rule().id();
        assertEquals(Map.of("CAFE", "Shopping | Cafe | rule | 1", "BOOKS", "Shopping | Books | rule | 1",
                "GROCER", "Shopping | Grocer | rule | 1"), p.classified(CITI));

        long narrow = p.rules.add(rule(dining, "Corner Café", description("cafe"))).rule().id();
        assertEquals(List.of(narrow, broad), p.rules.all().stream().map(r -> r.id()).toList());
        assertEquals(Map.of("CAFE", "Dining Out | Corner Café | rule | 2", "BOOKS", "Shopping | Books | rule | 1",
                "GROCER", "Shopping | Grocer | rule | 1"), p.classified(CITI));
    }

    @Test
    void movingARuleChangesTheResult() {
        long broad = p.rules.add(rule(shopping, null, anything())).rule().id();
        p.rules.add(rule(dining, null, description("cafe")));
        assertEquals("Dining Out | Cafe | rule | 2", p.classified(CITI).get("CAFE"));
        p.rules.move(broad, 1);
        assertEquals("Shopping | Cafe | rule | 1", p.classified(CITI).get("CAFE"));
        p.rules.move(broad, 2);
        assertEquals("Dining Out | Cafe | rule | 2", p.classified(CITI).get("CAFE"));
    }

    @Test
    void aDisabledRuleIsSkippedAndADeletedOneIsGone() {
        long broad = p.rules.add(rule(shopping, null, anything())).rule().id();
        long narrow = p.rules.add(rule(dining, null, description("cafe"))).rule().id();
        p.rules.setEnabled(narrow, false);
        assertEquals("Shopping | Cafe | rule | 1", p.classified(CITI).get("CAFE"));
        p.rules.setEnabled(narrow, true);
        assertEquals("Dining Out | Cafe | rule | 2", p.classified(CITI).get("CAFE"));
        p.rules.delete(narrow);
        assertEquals("Shopping | Cafe | rule | 1", p.classified(CITI).get("CAFE"));
        p.rules.delete(broad);
        assertEquals("none | Cafe | none | -", p.classified(CITI).get("CAFE"));
    }

    @Test
    void editingARuleReclassifies() {
        long id = p.rules.add(rule(dining, null, description("cafe"))).rule().id();
        p.rules.update(id, rule(groceries, "The Grocer", description("grocer")));
        assertEquals(Map.of("CAFE", "none | Cafe | none | -", "BOOKS", "none | Books | none | -",
                "GROCER", "Groceries | The Grocer | rule | 1"), p.classified(CITI));
    }

    @Test
    void manualBeatsRuleBeatsNoneForCategoryAndMerchantSeparately() {
        String cafe = p.key(CITI, "CAFE");
        p.rules.add(rule(dining, "Corner Café", description("cafe")));
        assertEquals("Dining Out | Corner Café | rule | 1", p.classified(CITI).get("CAFE"));

        p.decisions.setCategory(cafe, groceries);
        assertEquals("Groceries | Corner Café | manual | 1", p.classified(CITI).get("CAFE"));
        p.decisions.setMerchant(cafe, "My Café");
        assertEquals("Groceries | My Café | manual | 1", p.classified(CITI).get("CAFE"));
        p.decisions.setCategory(cafe, null);
        assertEquals("Dining Out | My Café | rule | 1", p.classified(CITI).get("CAFE"));
        p.decisions.setMerchant(cafe, null);
        assertEquals("Dining Out | Corner Café | rule | 1", p.classified(CITI).get("CAFE"));

        String books = p.key(CITI, "BOOKS");
        p.decisions.setCategory(books, shopping);
        assertEquals("Shopping | Books | manual | -", p.classified(CITI).get("BOOKS"));
        p.decisions.setMerchant(books, "Bookshop");
        p.decisions.setCategory(books, null);
        assertEquals("none | Bookshop | none | -", p.classified(CITI).get("BOOKS"));
    }

    @Test
    void aMerchantOnlyRuleNamesTheMerchantAndLeavesTheCategoryToOthers() {
        long naming = p.rules.add(rule(null, "Corner Café", description("cafe"))).rule().id();
        assertEquals("none | Corner Café | none | 1", p.classified(CITI).get("CAFE"));
        p.decisions.setCategory(p.key(CITI, "CAFE"), groceries);
        assertEquals("Groceries | Corner Café | manual | 1", p.classified(CITI).get("CAFE"));
        p.decisions.setCategory(p.key(CITI, "CAFE"), null);

        long category = p.rules.add(rule(dining, null, anything())).rule().id();
        assertEquals("Dining Out | Corner Café | rule | 2", p.classified(CITI).get("CAFE"));
        assertEquals("Dining Out | Books | rule | 2", p.classified(CITI).get("BOOKS"));
        p.rules.move(naming, 1);
        assertEquals("Dining Out | Corner Café | rule | 2", p.classified(CITI).get("CAFE"));

        p.rules.setEnabled(category, false);
        assertEquals("none | Corner Café | none | 1", p.classified(CITI).get("CAFE"));
        p.rules.setEnabled(category, true);
        p.rules.setEnabled(naming, false);
        assertEquals("Dining Out | Cafe | rule | 2", p.classified(CITI).get("CAFE"));
    }

    @Test
    void aCategoryOnlyRuleLeavesTheMerchantToALaterRule() {
        p.rules.add(rule(shopping, "Corner Café", description("cafe")));
        p.rules.add(rule(dining, null, description("cafe")));
        assertEquals("Dining Out | Corner Café | rule | 2", p.classified(CITI).get("CAFE"));
        p.rules.move(2, 2);
        assertEquals("Shopping | Corner Café | rule | 1", p.classified(CITI).get("CAFE"));
    }

    @Test
    void aDecisionWithOnlyANoteOrHiddenCopiesDoesNotBlockTheRule() {
        String cafe = p.key(CITI, "CAFE");
        p.decisions.setNote(cafe, "with Riley");
        p.decisions.setHiddenCount(cafe, 1);
        p.rules.add(rule(dining, "Corner Café", description("cafe")));
        assertEquals("Dining Out | Corner Café | rule | 1", p.classified(CITI).get("CAFE"));
    }

    @Test
    void anArchivedCategoryStaysWhereverItIsUsed() {
        long rule = p.rules.add(rule(dining, null, description("cafe"))).rule().id();
        p.decisions.setCategory(p.key(CITI, "BOOKS"), dining);
        p.categories.setArchived(dining, true);
        assertEquals("Dining Out | Cafe | rule | 1", p.classified(CITI).get("CAFE"));
        assertEquals("Dining Out | Books | manual | -", p.classified(CITI).get("BOOKS"));
        assertEquals(p.categories.all().size() - 1, p.categories.choices().size());
        assertTrue(p.categories.choices().stream().noneMatch(c -> c.id() == dining));

        p.upload(Pipeline.B_AT, Pipeline.B, "b.csv");
        assertEquals("Dining Out | Cafe | rule | 1", p.classified(CITI).get("CAFE"));

        p.rules.update(rule, rule(dining, "Corner Café", description("cafe")));
        assertEquals("Dining Out | Corner Café | rule | 1", p.classified(CITI).get("CAFE"));
        assertEquals("The category “Dining Out” is archived. Bring it back to use it in a rule.",
                assertThrows(InvalidRule.class, () -> p.rules.add(rule(dining, null, description("fuel"))))
                        .getMessage());
        long second = p.rules.add(rule(groceries, null, description("grocer"))).rule().id();
        assertThrows(InvalidRule.class, () -> p.rules.update(second, rule(dining, null, description("grocer"))));
        assertEquals("There is no category 999.",
                assertThrows(InvalidRule.class, () -> p.rules.add(rule(999L, null, description("fuel"))))
                        .getMessage());
        assertEquals(2, p.rules.all().size());
    }

    @Test
    void renamingACategoryChangesNoRow() {
        p.rules.add(rule(dining, null, description("cafe")));
        Map<String, Classification> before = p.classes();
        p.categories.update(dining, new CategorySpec("Eating Out", "Food", CategoryKind.EXPENSE, 1));
        assertEquals(before, p.classes());
        assertEquals("Eating Out | Cafe | rule | 1", p.classified(CITI).get("CAFE"));
    }

    @Test
    void anImportClassifiesWhatItAddsAndForgetsWhatItRemoves() {
        p.rules.add(rule(dining, null, description("cafe")));
        p.rules.add(rule(shopping, null, description("book")));
        String books = p.key(CITI, "BOOKS");
        p.upload(Pipeline.B_AT, Pipeline.B, "b.csv");
        assertEquals(Map.of("CAFE", "Dining Out | Cafe | rule | 1", "BOOKSHOP", "Shopping | Bookshop | rule | 2",
                "GROCER", "none | Grocer | none | -", "FUEL", "none | Fuel | none | -"), p.classified(CITI));
        assertFalse(p.classes().containsKey(books));
        assertOneRowPerCurrentTransaction();

        p.ingest.withdraw(2);
        assertEquals(Map.of("CAFE", "Dining Out | Cafe | rule | 1", "BOOKS", "Shopping | Books | rule | 2",
                "GROCER", "none | Grocer | none | -"), p.classified(CITI));
        assertOneRowPerCurrentTransaction();
    }

    @Test
    void aPendingTransactionIsClassifiedByRulesAndLosesItsRowWhenItPosts() {
        p.rules.add(rule(dining, null, description("tea")));
        p.upload("2024-04-10T20:00:00Z", citi("Pending,04/08/2024,TEA,5.00,", "Cleared,04/05/2024,CAFE,4.00,"),
                "c.csv");
        String pending = p.key(CITI, "TEA");
        assertEquals("Dining Out | Tea | rule | 1", p.classified(CITI).get("TEA"));

        p.upload("2024-04-16T20:00:00Z", citi("Cleared,04/08/2024,TEA,5.00,", "Cleared,04/05/2024,CAFE,4.00,"),
                "d.csv");
        assertNotEquals(pending, p.key(CITI, "TEA"));
        assertFalse(p.classes().containsKey(pending));
        assertEquals("Dining Out | Tea | rule | 1", p.classified(CITI).get("TEA"));
        assertOneRowPerCurrentTransaction();
    }

    @Test
    void theCacheIsRebuiltFromNothingAndARecomputeOfARightCacheWritesNothing() {
        p.rules.add(rule(dining, "Corner Café", description("cafe")));
        p.decisions.setCategory(p.key(CITI, "BOOKS"), shopping);
        Map<String, Classification> before = p.classes();
        assertEquals(3, before.size());

        assertEquals(new Recompute(0, 0), p.db.write(p.categorizer::recomputeAll));
        p.db.write(sql -> sql.update("DELETE FROM txn_class"));
        assertEquals(new Recompute(3, 0), p.db.write(p.categorizer::recomputeAll));
        assertEquals(before, p.classes());

        p.db.write(sql -> sql.update("UPDATE txn_class SET merchant = 'stale', source = 'none', category_id = NULL"));
        assertEquals(new Recompute(3, 0), p.db.write(p.categorizer::recomputeAll));
        assertEquals(before, p.classes());
    }

    @Test
    void aRuleThatIsNotSavedCanBeTriedWithoutWritingAnything() {
        p.rules.add(rule(shopping, null, anything()));
        Map<String, Classification> stored = p.classes();
        Rule draft = new Rule(0, 1, true, rule(dining, "Corner Café", description("cafe")), p.changes.now());
        List<Rule> tried = new ArrayList<>(List.of(draft));
        tried.addAll(p.rules.all());
        Map<String, Classification> would = p.db.read(sql -> p.categorizer.classifyAll(sql, tried));

        assertEquals(stored, p.classes());
        assertEquals(stored, p.db.read(sql -> p.categorizer.classifyAll(sql, p.rules.all())));
        String cafe = p.key(CITI, "CAFE");
        assertEquals(new Classification(dining, "Corner Café", Classification.Source.RULE, 0L), would.get(cafe));
        assertEquals(Set.of(cafe), would.keySet().stream().filter(k -> !would.get(k).equals(stored.get(k)))
                .collect(Collectors.toSet()));
    }

    @Test
    void aRowForAKeyThatIsNotCurrentIsRemoved() {
        String stray = Pipeline.NO_SUCH_KEY;
        p.db.write(sql -> sql.update(
                "INSERT INTO txn_class (txn_key, merchant, source) VALUES (?, 'Stray', 'none')", stray));
        assertEquals(new Recompute(0, 1), p.db.write(p.categorizer::recomputeAll));
        assertOneRowPerCurrentTransaction();
    }

    @Test
    void classificationIsNotLoggedAndSettingsChangesAre() {
        long before = p.count("change_log");
        long rule = p.rules.add(rule(dining, null, description("cafe"))).rule().id();
        p.rules.update(rule, rule(dining, null, description("cafe")));
        p.rules.setEnabled(rule, true);
        p.rules.move(rule, 1);
        p.categories.setArchived(dining, false);
        p.db.write(p.categorizer::recomputeAll);
        assertEquals(before + 1, p.count("change_log"));
        assertEquals(ChangeKind.RULE, p.db.read(p.changes::all).getLast().kind());

        p.categories.add(new CategorySpec("Pets", "Home", CategoryKind.EXPENSE, 9));
        p.rules.setEnabled(rule, false);
        p.rules.delete(rule);
        assertEquals(List.of(ChangeKind.RULE, ChangeKind.CATEGORY, ChangeKind.RULE, ChangeKind.RULE),
                p.db.read(p.changes::all).stream().skip(before).map(e -> e.kind()).toList());
    }
}
