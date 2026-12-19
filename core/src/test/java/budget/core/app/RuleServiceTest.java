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
import static budget.core.app.Pipeline.anything;
import static budget.core.app.Pipeline.description;
import static budget.core.app.Pipeline.rule;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import budget.core.app.BrowseService.RuleStanding;
import budget.core.app.BrowseService.RuleUse;
import budget.core.app.BrowseService.RuleUses;
import budget.core.app.Pipeline.AfterA;
import budget.core.app.RuleService.Effect;
import budget.core.app.RuleService.Outcome;
import budget.core.app.RuleService.Place;
import budget.core.app.RuleService.Preview;
import budget.core.app.RuleService.Starting;
import budget.core.classify.Classification;
import budget.core.classify.Condition;
import budget.core.classify.Condition.TextMatch;
import budget.core.classify.Condition.TextOp;
import budget.core.classify.Field;
import budget.core.classify.InvalidRule;
import budget.core.classify.Rule;
import budget.core.classify.RuleSpec;
import budget.core.ingest.formats.FormatFixtures;
import budget.core.ingest.formats.apple.AppleCardCsv;
import budget.core.ingest.formats.citi.CitiCardCsv;
import budget.core.model.DomainException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * What a rule edit changes and what one that is not made yet would change, on the ledger of 02 §9, all
 * invented: GROCER, BOOKS and CAFE, which is charged twice.
 */
class RuleServiceTest {
    @TempDir
    Path home;

    Pipeline p;
    long groceries;
    long dining;
    long shopping;
    String cafe;
    String books;
    String grocer;

    @BeforeEach
    void open() {
        AfterA ledger = Pipeline.afterA(home);
        p = ledger.p();
        p.accounts(CITI + ":" + CitiCardCsv.ID, "apple:" + AppleCardCsv.ID);
        groceries = ledger.groceries();
        dining = ledger.dining();
        shopping = ledger.shopping();
        cafe = ledger.cafe();
        books = ledger.books();
        grocer = ledger.grocer();
    }

    @AfterEach
    void close() {
        p.close();
    }

    private static RuleSpec everything(Long categoryId, String merchantName) {
        return rule(categoryId, merchantName, anything());
    }

    /** The preview's counts in the order of the record, without the rule and the sample. */
    private static List<Integer> counts(Preview v) {
        return List.of(v.matched(), v.categoryChanges(), v.merchantChanges(), v.keptByDecision(), v.keptByRule(),
                v.changed(), v.others());
    }

    private List<RuleUse> uses(long rule) {
        return p.browse.ruleUses(rule, Page.WHOLE).rows();
    }

    @Test
    void aNewRuleIsTriedAtPositionOneWithoutWritingAndSavingChangesWhatThePreviewSaid() {
        p.rules.add(everything(shopping, null));
        Map<String, List<String>> rows = p.everyRow();
        Map<String, Classification> stored = p.classes();

        RuleSpec spec = rule(dining, "Corner Café", description("cafe"));
        Preview v = p.rules.preview(null, spec, Page.WHOLE);
        assertEquals(List.of(1, 1, 1, 0, 0, 1, 0), counts(v));
        assertEquals(List.of(1, true, spec), List.of(v.rule().position(), v.rule().enabled(), v.rule().spec()));
        assertEquals(List.of(new Effect(cafe, LocalDate.of(2024, 3, 9), -1425, "CAFE", shopping, dining,
                "Cafe", "Corner Café", null, false, false)), v.listed());
        assertEquals(rows, p.everyRow());
        assertEquals(stored, p.classes());

        Outcome saved = p.rules.add(spec);
        assertEquals(List.of(1, 1), List.of(saved.rule().position(), saved.changed()));
        assertEquals("Dining Out | Corner Café | rule | 2", p.classified(CITI).get("CAFE"));
        // Tried again, the saved rule's twin matches the same transaction and has nothing left to change.
        assertEquals(List.of(1, 0, 0, 0, 0, 0, 0), counts(p.rules.preview(null, spec, Page.WHOLE)));
    }

    @Test
    void aNewRulePutLastOrBeforeARuleIsTriedAndSavedThere() {
        long broad = p.rules.add(everything(shopping, null)).rule().id();
        long named = p.rules.add(rule(null, "Cafe Bar", description("cafe"))).rule().id();
        RuleSpec spec = rule(dining, "Corner Café", description("cafe"));

        // Last, the broad rule keeps the category and the naming rule the name: nothing changes.
        Preview last = p.rules.preview(null, spec, Place.LAST, Page.WHOLE);
        assertEquals(List.of(3, 1, 0, 0, 0, 1, 0, 0),
                List.of(last.rule().position(), last.matched(), last.categoryChanges(), last.merchantChanges(),
                        last.keptByDecision(), last.keptByRule(), last.changed(), last.others()));
        // Before the broad rule it gives the category, and the name is still the first rule's.
        Preview before = p.rules.preview(null, spec, new Place.Before(broad), Page.WHOLE);
        assertEquals(List.of(2, 1, 1, 0, 0, 1, 1, 0),
                List.of(before.rule().position(), before.matched(), before.categoryChanges(),
                        before.merchantChanges(), before.keptByDecision(), before.keptByRule(), before.changed(),
                        before.others()));

        Outcome saved = p.rules.add(spec, new Place.Before(broad));
        assertEquals(List.of(2, 1), List.of(saved.rule().position(), saved.changed()));
        assertEquals("Dining Out | Cafe Bar | rule | " + saved.rule().id(), p.classified(CITI).get("CAFE"));
        assertEquals(List.of(named, saved.rule().id(), broad), p.rules.all().stream().map(Rule::id).toList());
        assertEquals(4, p.rules.add(spec, Place.LAST).rule().position());
        assertEquals(5, p.rules.add(spec, new Place.Before(999)).rule().position(), "a rule that is gone: last");
    }

    @Test
    void aRuleThatMatchesNothingAndOneThatChangesNothingCanBeTried() {
        assertEquals(List.of(0, 0, 0, 0, 0, 0, 0),
                counts(p.rules.preview(null, rule(dining, null, description("no such shop")), Page.WHOLE)));
        Preview same = p.rules.preview(null, rule(null, "Cafe", description("cafe")), Page.WHOLE);
        assertEquals(List.of(1, 0, 0, 0, 0, 0, 0), counts(same));
        assertFalse(same.listed().getFirst().changesCategory() || same.listed().getFirst().changesMerchant());
        assertEquals(0, p.rules.add(rule(null, "Cafe", description("cafe"))).changed());
    }

    @Test
    void aDecisionOrARuleTestedBeforeKeepsAMatchFromChanging() {
        long broad = p.rules.add(everything(shopping, null)).rule().id();
        p.rules.add(rule(dining, null, description("book")));
        p.decisions.setCategory(cafe, groceries);

        // Edited at position 2: CAFE keeps the decision's category, BOOKS the first rule's; all three are named.
        Preview v = p.rules.preview(broad, everything(groceries, "Shop"), Page.WHOLE);
        assertEquals(List.of(3, 1, 3, 1, 1, 3, 0), counts(v));
        assertEquals(2, v.rule().position());
        assertEquals(List.of(grocer, books, cafe), v.listed().stream().map(Effect::txnKey).toList());
        assertEquals(List.of(new Effect(grocer, LocalDate.of(2024, 3, 16), -5210, "GROCER", shopping, groceries,
                "Grocer", "Shop", null, false, false),
                new Effect(books, LocalDate.of(2024, 3, 12), -3000, "BOOKS", dining, dining, "Books", "Shop", null,
                        false, false)),
                v.listed().subList(0, 2));
        Preview second = p.rules.preview(broad, everything(groceries, "Shop"), new Page(1, 1));
        assertEquals(List.of(books), second.listed().stream().map(Effect::txnKey).toList());
        assertEquals(counts(v), counts(second));

        Outcome saved = p.rules.update(broad, everything(groceries, "Shop"));
        assertEquals(List.of(2, 3), List.of(saved.rule().position(), saved.changed()));
        assertEquals(Map.of("GROCER", "Groceries | Shop | rule | 1", "BOOKS", "Dining Out | Shop | rule | 2",
                "CAFE", "Groceries | Shop | manual | 1"), p.classified(CITI));

        // A name given by hand keeps the name too.
        p.decisions.setMerchant(grocer, "The Grocer");
        assertEquals(List.of(3, 1, 2, 2, 1, 3, 0),
                counts(p.rules.preview(broad, everything(shopping, "Store"), Page.WHOLE)));
    }

    @Test
    void anEditCanLetGoOfTransactionsTheRuleDecidesNow() {
        long broad = p.rules.add(everything(shopping, "Shop")).rule().id();
        Preview v = p.rules.preview(broad, rule(shopping, "Shop", description("cafe")), Page.WHOLE);
        assertEquals(List.of(1, 0, 0, 0, 0, 2, 2), counts(v));
        assertEquals(List.of(cafe), v.listed().stream().map(Effect::txnKey).toList());
        assertEquals(2, p.rules.update(broad, rule(shopping, "Shop", description("cafe"))).changed());
        assertEquals(0, p.rules.update(broad, rule(shopping, "Shop", description("cafe"))).changed());
    }

    @Test
    void movesTogglesAndDeletesSayHowManyTransactionsChanged() {
        long broad = p.rules.add(everything(shopping, null)).rule().id();
        long narrow = p.rules.add(rule(dining, null, description("cafe"))).rule().id();
        Outcome moved = p.rules.move(narrow, 2);
        assertEquals(List.of(2, 1), List.of(moved.rule().position(), moved.changed()));
        assertEquals(0, p.rules.move(narrow, 2).changed());
        assertEquals(1, p.rules.move(narrow, 1).changed());
        Outcome off = p.rules.setEnabled(broad, false);
        assertEquals(List.of(false, 2), List.of(off.rule().enabled(), off.changed()));
        assertEquals(0, p.rules.setEnabled(broad, false).changed());

        // A rule that is switched off is tried as it is: it matches and changes nothing.
        Preview v = p.rules.preview(broad, everything(groceries, null), Page.WHOLE);
        assertEquals(List.of(3, 0, 0, 0, 0, 0, 0), counts(v));
        assertFalse(v.rule().enabled());

        Outcome gone = p.rules.delete(narrow);
        assertEquals(List.of(narrow, 1), List.of(gone.rule().id(), gone.changed()));
        assertEquals(List.of(broad), p.rules.all().stream().map(r -> r.id()).toList());
    }

    @Test
    void aTransactionHiddenWholeIsNotCounted() {
        p.decisions.setHiddenCount(books, 1);
        assertEquals(List.of(2, 2, 0, 0, 0, 2, 0),
                counts(p.rules.preview(null, everything(shopping, null), Page.WHOLE)));
        long broad = p.rules.add(everything(shopping, null)).rule().id();
        assertEquals("Shopping | Books | rule | 1", p.classified(CITI).get("BOOKS"));
        assertEquals(Map.of(broad, new RuleStanding(2, 0)), p.browse.ruleStanding());
        assertEquals(List.of(grocer, cafe), uses(broad).stream().map(u -> u.txn().key()).toList());
        assertEquals(Map.of(shopping, 2), p.browse.categoryCounts());
    }

    @Test
    void aRuleActsWhereItIsTheFirstToSetTheFieldAndNoDecisionDoes() {
        long broad = p.rules.add(everything(shopping, "Shop")).rule().id();
        long naming = p.rules.add(rule(null, "Corner Café", description("cafe"))).rule().id();
        long off = p.rules.add(rule(dining, null, description("book"))).rule().id();
        p.rules.setEnabled(off, false);
        p.decisions.setCategory(grocer, groceries);
        p.decisions.setMerchant(books, "Books & Co");

        assertEquals(Map.of(broad, new RuleStanding(2, 1), naming, new RuleStanding(0, 1)), p.browse.ruleStanding());
        List<RuleUse> uses = uses(broad);
        assertEquals(List.of(grocer + " false true", books + " true false", cafe + " true false"),
                uses.stream().map(u -> u.txn().key() + " " + u.category() + " " + u.merchant()).toList());
        assertEquals(List.of("Shop", "Books & Co", "Corner Café"), uses.stream().map(u -> u.txn().merchant()).toList());
        assertEquals(List.of(cafe), uses(naming).stream().map(u -> u.txn().key()).toList());
        assertEquals(List.of(), uses(off));
        // A page of them, with the counts of all three.
        assertEquals(new RuleUses(uses.subList(1, 3), 3, 2, 1), p.browse.ruleUses(broad, new Page(1, 2)));
        assertEquals(new RuleUses(List.of(), 3, 2, 1), p.browse.ruleUses(broad, new Page(3, 2)));
        assertEquals(Map.of(shopping, 2, groceries, 1), p.browse.categoryCounts());
        assertEquals(Optional.of(LocalDate.of(2024, 3, 12)), p.browse.newestIn(shopping, null, false));
        assertEquals(Optional.of(LocalDate.of(2024, 3, 16)), p.browse.newestIn(groceries, CITI, false));
        assertEquals(Optional.empty(), p.browse.newestIn(dining, null, true));
        assertEquals(Optional.empty(), p.browse.newestIn(shopping, "apple", false));
    }

    @Test
    void whatAnEditWouldRefuseThePreviewRefuses() {
        long kept = p.rules.add(rule(dining, null, description("cafe"))).rule().id();
        p.categories.setArchived(dining, true);
        Map<String, List<String>> rows = p.everyRow();
        assertEquals("The category “Dining Out” is archived. Bring it back to use it in a rule.",
                assertThrows(InvalidRule.class,
                        () -> p.rules.preview(null, rule(dining, null, description("book")), Page.WHOLE))
                        .getMessage());
        assertEquals("There is no category 999.", assertThrows(InvalidRule.class,
                () -> p.rules.preview(kept, rule(999L, null, description("cafe")), Page.WHOLE)).getMessage());
        assertEquals("There is no rule 99.", assertThrows(DomainException.class,
                () -> p.rules.preview(99L, rule(shopping, null, description("cafe")), Page.WHOLE)).getMessage());
        // The rule that already has the archived category may keep it.
        assertEquals(List.of(1, 0, 1, 0, 0, 1, 0),
                counts(p.rules.preview(kept, rule(dining, "Corner Café", description("cafe")), Page.WHOLE)));
        assertEquals(rows, p.everyRow());
    }

    @Test
    void aRuleFromATransactionStartsFromItsKeyInTheDescriptionWhateverItsAccountAndFromItsName() {
        p.upload("2026-04-01T20:00:00Z", FormatFixtures.bytes(AppleCardCsv.ID, "good"), "apple.csv");
        p.upload("2026-04-02T20:00:00Z", Pipeline.citi(
                "Cleared,03/20/2026,SQ *WILLOW KETTLE #3318 8005550142 OH null XXXXXXXXXXXX4417,6.50,"), "c.csv");
        String parking = p.key("apple", "LANTERN PARKING 12 ELM ST BRAMBLETON 43001 OH USA");
        assertEquals(new Starting(List.of(new TextMatch(Field.DESCRIPTION, TextOp.CONTAINS, "lantern")),
                Optional.of("Lantern"), Optional.empty()), p.rules.starting(parking));
        String kettle = p.current(CITI).stream().map(s -> s.value())
                .filter(v -> v.description().contains("WILLOW")).findFirst().orElseThrow().key();
        List<Condition> byKey = List.of(new TextMatch(Field.DESCRIPTION, TextOp.CONTAINS, "willow"));
        assertEquals(new Starting(byKey, Optional.of("Willow"), Optional.empty()), p.rules.starting(kettle));
        assertEquals(new Starting(List.of(new TextMatch(Field.DESCRIPTION, TextOp.CONTAINS, "cafe")),
                Optional.of("Cafe"), Optional.empty()), p.rules.starting(cafe));
        assertEquals(Starting.NONE, p.rules.starting(Pipeline.NO_SUCH_KEY));

        // A name a rule gives is the one to start from, and one given by hand before it.
        p.rules.add(rule(null, "The Kettle", description("willow")));
        assertEquals(new Starting(byKey, Optional.of("The Kettle"), Optional.empty()), p.rules.starting(kettle));
        p.decisions.setMerchant(kettle, "Kettle on Elm");
        assertEquals(new Starting(byKey, Optional.of("Kettle on Elm"), Optional.empty()), p.rules.starting(kettle));
        p.decisions.setMerchant(parking, "Elm Street Parking");
        assertEquals(Optional.of("Elm Street Parking"), p.rules.starting(parking).merchantName());
    }

    @Test
    void aRewriteAddsItsRulesWhereItSaysAndRemovesTheOthersInOneGoOrNotAtAll() {
        p.rules.add(rule(shopping, null, anything()));
        long narrow = p.rules.add(rule(dining, "Cafe", description("CAFE"))).rule().id();
        List<Rule> saved = p.rules.all();
        RuleRewrite rewrite = new RuleRewrite(List.of(
                new RuleRewrite.Add(narrow, rule(dining, "Cafe", description("CAF"))),
                new RuleRewrite.Add(null, rule(groceries, null, description("GROCER")))), Set.of(narrow));

        RuleService.Rewritten done = p.rules.rewrite(rewrite);

        List<Rule> now = p.rules.all();
        assertEquals(rewrite.over(saved).stream().map(slot -> switch (slot) {
            case RuleRewrite.Slot.Kept kept -> kept.rule().spec();
            case RuleRewrite.Slot.Added added -> added.spec();
        }).toList(), now.stream().map(Rule::spec).toList(), "as the rewrite says the rules would be");
        assertEquals(new RuleService.Rewritten(List.of(now.get(0), now.get(2)), 1, 0), done,
                "the wider rule decides what the narrow one did, and the broad one still comes before the last");

        assertThrows(DomainException.class, () -> p.rules.rewrite(new RuleRewrite(
                List.of(new RuleRewrite.Add(null, rule(null, "Books", description("BOOKS")))), Set.of(narrow))));
        assertEquals(now, p.rules.all(), "a rule to remove that is not there: nothing is written");
        assertEquals(1, p.rules.rewrite(new RuleRewrite(List.of(), Set.of(now.get(0).id()))).changed());
    }
}
