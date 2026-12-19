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
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import budget.core.app.DecisionService.Decision;
import budget.core.app.DecisionService.Setting;
import budget.core.app.DecisionService.Version;
import budget.core.app.Pipeline.AfterA;
import budget.core.classify.CategoryKind;
import budget.core.classify.CategorySpec;
import budget.core.model.ChangeKind;
import budget.core.model.DomainException;
import budget.core.store.ChangeEntry;
import budget.core.store.OverrideVersion;
import budget.core.store.Stored;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Manual decisions on the ledger of 02 §9, all invented: CAFE is charged twice. */
class DecisionServiceTest {
    private static final Instant T1 = Instant.parse("2024-03-20T09:00:00Z");
    private static final Instant T2 = Instant.parse("2024-03-21T09:00:00Z");
    private static final Instant T3 = Instant.parse("2024-03-22T09:00:00Z");
    private static final Instant T4 = Instant.parse("2024-03-23T09:00:00Z");

    @TempDir
    Path home;

    Pipeline p;
    String cafe;
    long groceries;
    long dining;

    @BeforeEach
    void open() {
        AfterA ledger = Pipeline.afterA(home);
        p = ledger.p();
        groceries = ledger.groceries();
        dining = ledger.dining();
        cafe = ledger.cafe();
    }

    @AfterEach
    void close() {
        p.close();
    }

    private String refusal(Runnable r) {
        return assertThrows(DomainException.class, r::run).getMessage();
    }

    @Test
    void eachEditIsAVersionThatCarriesTheOtherFieldsForward() {
        assertEquals(Decision.NONE, p.decisions.current(cafe));
        p.clock.set(T1);
        assertEquals(new Decision(dining, null, null, null, 0, null), p.decisions.setCategory(cafe, dining));
        p.clock.set(T2);
        assertEquals(new Decision(dining, null, null, "with Riley", 0, null),
                p.decisions.setNote(cafe, "  with Riley "));
        p.clock.set(T3);
        assertEquals(new Decision(dining, null, "Corner Café", "with Riley", 0, null),
                p.decisions.setMerchant(cafe, "Corner Café"));
        p.clock.set(T4);
        assertEquals(new Decision(dining, null, "Corner Café", "with Riley", 1, null),
                p.decisions.setHiddenCount(cafe, 1));
        assertEquals(new Decision(dining, null, "Corner Café", "with Riley", 1, null), p.decisions.current(cafe));

        assertEquals(List.of(
                new Version(T1, new Decision(dining, null, null, null, 0, null)),
                new Version(T2, new Decision(dining, null, null, "with Riley", 0, null)),
                new Version(T3, new Decision(dining, null, "Corner Café", "with Riley", 0, null)),
                new Version(T4, new Decision(dining, null, "Corner Café", "with Riley", 1, null))),
                p.decisions.history(cafe));
        assertEquals("Dining Out | Corner Café | manual | -", p.classified(CITI).get("CAFE"));
    }

    @Test
    void clearingIsAVersionTooAndHandsTheFieldBack() {
        p.decisions.setCategory(cafe, dining);
        p.decisions.setNote(cafe, "with Riley");
        p.decisions.setMerchant(cafe, "Corner Café");
        p.decisions.setHiddenCount(cafe, 2);

        assertEquals(new Decision(null, null, "Corner Café", "with Riley", 2, null),
                p.decisions.setCategory(cafe, null));
        assertEquals(new Decision(null, null, "Corner Café", null, 2, null), p.decisions.setNote(cafe, " "));
        assertEquals(new Decision(null, null, null, null, 2, null), p.decisions.setMerchant(cafe, null));
        assertEquals(Decision.NONE, p.decisions.setHiddenCount(cafe, 0));
        assertEquals(Decision.NONE, p.decisions.current(cafe));
        assertEquals(8, p.decisions.history(cafe).size());
        assertEquals("none | Cafe | none | -", p.classified(CITI).get("CAFE"));
    }

    @Test
    void eachEditIsOneDecisionChangeNamingTheTransactionAndTheField() {
        long before = p.count("change_log");
        p.decisions.setCategory(cafe, dining);
        p.decisions.setNote(cafe, "with Riley");
        p.decisions.setMerchant(cafe, "Corner Café");
        p.decisions.setHiddenCount(cafe, 1);
        List<ChangeEntry> log = p.db.read(p.changes::all).stream().skip(before).toList();
        assertEquals(List.of(ChangeKind.DECISION, ChangeKind.DECISION, ChangeKind.DECISION, ChangeKind.DECISION),
                log.stream().map(ChangeEntry::kind).toList());
        assertEquals(List.of("category", "note", "merchant", "hidden_count").stream()
                        .map(f -> "{\"txn_key\":\"" + cafe + "\",\"field\":\"" + f + "\"}").toList(),
                log.stream().map(ChangeEntry::detailJson).toList());

        List<Stored<OverrideVersion>> versions = p.db.read(sql -> p.stores.overrides().history(sql, cafe));
        assertEquals(log.stream().map(ChangeEntry::id).toList(),
                versions.stream().map(v -> v.value().changeId()).toList());
        assertEquals(List.of(versions.get(0).id(), versions.get(1).id(), versions.get(2).id()),
                versions.stream().skip(1).map(v -> v.value().prevId()).toList());
        assertNull(versions.getFirst().value().prevId());
    }

    @Test
    void severalFieldsSetAtOnceAreOneVersionUnderOneChangeThatNamesThem() {
        long before = p.count("change_log");
        p.clock.set(T1);
        assertEquals(new Decision(dining, null, null, "with Riley", 0, null), p.decisions.set(cafe,
                List.of(new Setting.Category(dining), new Setting.Note(" with Riley "))));
        assertEquals(List.of(new Version(T1, new Decision(dining, null, null, "with Riley", 0, null))),
                p.decisions.history(cafe));
        assertEquals(before + 1, p.count("change_log"));
        assertEquals("Dining Out | Cafe | manual | -", p.classified(CITI).get("CAFE"));

        // Only the fields that change are named; one field reads as a single edit does.
        p.decisions.set(cafe, List.of(new Setting.Category(dining), new Setting.Note("with Riley"),
                new Setting.Merchant("Corner Café"), new Setting.HiddenCount(1)));
        p.decisions.set(cafe, List.of(new Setting.Category(groceries), new Setting.Note("with Riley")));
        p.decisions.set(cafe, List.of(new Setting.Category(groceries), new Setting.Note("with Riley")));
        assertEquals(List.of("{\"txn_key\":\"" + cafe + "\",\"fields\":[\"category\",\"note\"]}",
                        "{\"txn_key\":\"" + cafe + "\",\"fields\":[\"merchant\",\"hidden_count\"]}",
                        "{\"txn_key\":\"" + cafe + "\",\"field\":\"category\"}"),
                p.db.read(p.changes::all).stream().skip(before).map(ChangeEntry::detailJson).toList());
        assertEquals(3, p.count("txn_override"));
        assertEquals(new Decision(groceries, null, "Corner Café", "with Riley", 1, null), p.decisions.current(cafe));
    }

    /** A second reason beside the default one. */
    private long points() {
        return p.categories.add(new CategorySpec("Points", "Excluded", CategoryKind.EXCLUDED, 1)).id();
    }

    private List<String> logged(long after) {
        return p.db.read(p.changes::all).stream().skip(after)
                .map(e -> e.detailJson().replace("{\"txn_key\":\"" + cafe + "\",", "{")).toList();
    }

    @Test
    void anExclusionIsBesideTheCategoryAndIncludingAgainLeavesTheCategoryAsItWas() {
        long reimbursed = p.category("Reimbursed");
        long points = points();
        long before = p.count("change_log");
        assertEquals(new Decision(null, reimbursed, null, null, 0, null), p.decisions.setExcluded(cafe, reimbursed));
        assertEquals("none | Cafe | none | - | excluded as Reimbursed", p.classified(CITI).get("CAFE"));
        assertEquals(new Decision(dining, reimbursed, null, null, 0, null), p.decisions.setCategory(cafe, dining));
        assertEquals("Dining Out | Cafe | manual | - | excluded as Reimbursed", p.classified(CITI).get("CAFE"));
        assertEquals(new Decision(dining, null, null, null, 0, null), p.decisions.setExcluded(cafe, null));
        assertEquals("Dining Out | Cafe | manual | -", p.classified(CITI).get("CAFE"));

        // A category of kind excluded is a reason wherever it is given: as the category it sets the reason.
        assertEquals(new Decision(dining, points, null, null, 0, null), p.decisions.setCategory(cafe, points));
        assertEquals(new Decision(null, points, null, null, 0, null), p.decisions.setCategory(cafe, null));
        assertEquals("none | Cafe | none | - | excluded as Points", p.classified(CITI).get("CAFE"));
        assertEquals(new Decision(groceries, reimbursed, null, "paid back", 0, null), p.decisions.set(cafe, List.of(
                new Setting.Excluded(reimbursed), new Setting.Note("paid back"), new Setting.Category(groceries))));
        p.decisions.setExcluded(cafe, reimbursed);
        assertEquals(List.of("{\"field\":\"excluded\"}", "{\"field\":\"category\"}", "{\"field\":\"excluded\"}",
                "{\"field\":\"excluded\"}", "{\"field\":\"category\"}",
                "{\"fields\":[\"category\",\"excluded\",\"note\"]}"), logged(before));
        assertEquals(List.of("- " + reimbursed, dining + " " + reimbursed, dining + " -", dining + " " + points,
                "- " + points, groceries + " " + reimbursed),
                p.db.read(sql -> p.stores.overrides().history(sql, cafe)).stream().map(Stored::value)
                        .map(o -> (o.categoryId() == null ? "-" : o.categoryId()) + " "
                                + (o.excludedId() == null ? "-" : o.excludedId())).toList(),
                "each field in its own column");
    }

    @Test
    void aReasonIsACategoryOfKindExcludedThatIsThereAndNotArchived() {
        long points = points();
        assertEquals("The category “Groceries” is not of kind excluded, so it is no reason to exclude a transaction.",
                refusal(() -> p.decisions.setExcluded(cafe, groceries)));
        assertEquals("There is no category 999.", refusal(() -> p.decisions.setExcluded(cafe, 999L)));
        p.categories.setArchived(points, true);
        assertEquals("The category “Points” is archived. Bring it back to use it.",
                refusal(() -> p.decisions.setExcluded(cafe, points)));
        assertEquals("The category “Points” is archived. Bring it back to use it.",
                refusal(() -> p.decisions.setCategory(cafe, points)));
        assertEquals(0, p.count("txn_override"));
        p.categories.setArchived(points, false);
        p.decisions.setExcluded(cafe, points);
        p.categories.setArchived(points, true);
        assertEquals(new Decision(null, points, null, "kept", 0, null), p.decisions.setNote(cafe, "kept"),
                "one it has already stays");
    }

    /** No stored version is rewritten: one that gives a reason as its category is read as giving the reason. */
    @Test
    void aVersionWhoseCategoryIsAReasonIsReadAsThatReasonWithNoCategoryOfItsOwn() {
        long reimbursed = p.category("Reimbursed");
        p.rules.add(Pipeline.rule(dining, null, Pipeline.description("cafe")));
        p.decisions.setNote(cafe, "paid back");
        p.clock.set(T2);
        p.reasonAsCategory(cafe, reimbursed);
        Decision read = new Decision(null, reimbursed, null, "paid back", 0, null);
        assertEquals(read, p.decisions.current(cafe));
        assertEquals(read, p.decisions.history(cafe).getLast().decision());
        assertEquals("Dining Out | Cafe | rule | 1 | excluded as Reimbursed", p.classified(CITI).get("CAFE"),
                "its category is the rule's");
        long before = p.count("change_log");
        assertEquals(read, p.decisions.setExcluded(cafe, reimbursed), "nothing to change");
        assertEquals(before, p.count("change_log"));

        // The next edit writes the reason where it belongs, and the version before stays as it was.
        assertEquals(new Decision(groceries, reimbursed, null, "paid back", 0, null),
                p.decisions.setCategory(cafe, groceries));
        assertEquals(List.of("{\"field\":\"category\"}"), logged(before));
        List<OverrideVersion> versions = p.db.read(sql -> p.stores.overrides().history(sql, cafe)).stream()
                .map(Stored::value).toList();
        assertEquals(List.of(reimbursed, groceries),
                versions.stream().skip(1).map(OverrideVersion::categoryId).toList());
        assertNull(versions.get(1).excludedId());
        assertEquals(reimbursed, versions.get(2).excludedId());
        assertEquals(new Decision(groceries, null, null, "paid back", 0, null), p.decisions.setExcluded(cafe, null));
        assertEquals("Groceries | Cafe | manual | 1", p.classified(CITI).get("CAFE"));
    }

    @Test
    void aRefusalOfAnyFieldSetAtOnceChangesNothing() {
        p.decisions.setNote(cafe, "before");
        long logged = p.count("change_log");
        p.categories.setArchived(groceries, true);
        long settled = p.count("change_log");
        assertEquals("The category “Groceries” is archived. Bring it back to use it.", refusal(() -> p.decisions.set(
                cafe, List.of(new Setting.Note("after"), new Setting.Category(groceries)))));
        assertEquals("This transaction has 2 copies: hide from 0 to 2.", refusal(() -> p.decisions.set(cafe,
                List.of(new Setting.Category(dining), new Setting.Note("after"), new Setting.HiddenCount(3)))));
        assertEquals("There is no category 999.", refusal(() -> p.decisions.set(cafe,
                List.of(new Setting.Category(999L), new Setting.Note("after")))));
        assertEquals(settled, p.count("change_log"));
        assertEquals(logged + 1, settled);
        assertEquals(1, p.count("txn_override"));
        assertEquals(new Decision(null, null, null, "before", 0, null), p.decisions.current(cafe));
        assertEquals("none | Cafe | none | -", p.classified(CITI).get("CAFE"));
    }

    @Test
    void anEditThatChangesNothingWritesNothing() {
        long before = p.count("change_log");
        p.decisions.setCategory(cafe, null);
        p.decisions.setNote(cafe, "");
        p.decisions.setMerchant(cafe, " ");
        p.decisions.setHiddenCount(cafe, 0);
        assertEquals(before, p.count("change_log"));
        assertEquals(0, p.count("txn_override"));

        p.decisions.setCategory(cafe, dining);
        p.decisions.setCategory(cafe, dining);
        p.decisions.setNote(cafe, null);
        p.categories.setArchived(dining, true);
        long settled = p.count("change_log");
        assertEquals(new Decision(dining, null, null, null, 0, null), p.decisions.setCategory(cafe, dining));
        assertEquals(settled, p.count("change_log"));
        assertEquals(1, p.count("txn_override"));
    }

    @Test
    void aCategoryThatDoesNotExistOrIsArchivedIsRefused() {
        assertEquals("There is no category 999.", refusal(() -> p.decisions.setCategory(cafe, 999L)));
        p.categories.setArchived(groceries, true);
        assertEquals("The category “Groceries” is archived. Bring it back to use it.",
                refusal(() -> p.decisions.setCategory(cafe, groceries)));
        assertEquals(0, p.count("txn_override"));
        p.categories.setArchived(groceries, false);
        assertEquals(groceries, p.decisions.setCategory(cafe, groceries).categoryId());
    }

    @Test
    void hiddenCopiesAreFromNoneToAllOfThem() {
        assertEquals("This transaction has 2 copies: hide from 0 to 2.",
                refusal(() -> p.decisions.setHiddenCount(cafe, 3)));
        assertEquals("This transaction has 2 copies: hide from 0 to 2.",
                refusal(() -> p.decisions.setHiddenCount(cafe, -1)));
        assertEquals("This transaction has one copy: hide 0 or 1.",
                refusal(() -> p.decisions.setHiddenCount(p.key(CITI, "BOOKS"), 2)));
        assertEquals(0, p.count("txn_override"));
        assertEquals(2, p.decisions.setHiddenCount(cafe, 2).hiddenCount());
        assertEquals(1, p.decisions.setHiddenCount(p.key(CITI, "BOOKS"), 1).hiddenCount());
    }

    @Test
    void aSpreadIsOverTwoToAHundredAndTwentyMonthsStaysThroughOtherEditsAndEndsWithNone() {
        for (Integer refused : List.of(-3, 0, 1, 121)) {
            assertEquals("A purchase is spread over 2 to 120 months.",
                    refusal(() -> p.decisions.setSpread(cafe, refused)));
        }
        assertEquals(0, p.count("txn_override"));
        long before = p.count("change_log");
        assertEquals(new Decision(null, null, null, null, 0, 12), p.decisions.setSpread(cafe, 12));
        assertEquals(new Decision(null, null, null, null, 0, 12), p.decisions.setSpread(cafe, 12));
        assertEquals(new Decision(dining, null, null, "a table", 1, 12), p.decisions.set(cafe,
                List.of(new Setting.Category(dining), new Setting.Note("a table"), new Setting.HiddenCount(1))));
        assertEquals(new Decision(dining, null, null, "a table", 1, 2), p.decisions.set(cafe,
                List.of(new Setting.Spread(2), new Setting.Note("a table"))));
        assertEquals(new Decision(dining, null, null, "a table", 1, 120), p.decisions.setSpread(cafe, 120));
        assertEquals(new Decision(dining, null, null, "a table", 1, null), p.decisions.setSpread(cafe, null));
        assertEquals(Stream.of("\"field\":\"spread_months\"", "\"fields\":[\"category\",\"note\",\"hidden_count\"]",
                        "\"field\":\"spread_months\"", "\"field\":\"spread_months\"", "\"field\":\"spread_months\"")
                        .map(named -> "{\"txn_key\":\"" + cafe + "\"," + named + "}").toList(),
                p.db.read(p.changes::all).stream().skip(before).map(ChangeEntry::detailJson).toList());
        assertEquals(Arrays.asList(12, 12, 2, 120, null), p.db.read(sql -> p.stores.overrides().history(sql, cafe))
                .stream().map(v -> v.value().spreadMonths()).toList());
    }

    @Test
    void aPendingTransactionTakesNoDecision() {
        p.upload("2024-04-10T20:00:00Z", citi("Pending,04/08/2024,TEA,5.00,", "Cleared,04/05/2024,CAFE,4.00,"),
                "c.csv");
        String tea = p.key(CITI, "TEA");
        String message = "This transaction has not posted yet. A pending transaction is replaced by a new one when "
                + "it posts, so it cannot keep a decision.";
        assertEquals(message, refusal(() -> p.decisions.setCategory(tea, dining)));
        assertEquals(message, refusal(() -> p.decisions.setCategory(tea, null)));
        assertEquals(message, refusal(() -> p.decisions.setNote(tea, "a note")));
        assertEquals(message, refusal(() -> p.decisions.setMerchant(tea, "Tea House")));
        assertEquals(message, refusal(() -> p.decisions.setHiddenCount(tea, 1)));
        assertEquals(message, refusal(() -> p.decisions.setSpread(tea, 3)));
        assertEquals(message, refusal(() -> p.decisions.requireDecidable(tea)));
        p.decisions.requireDecidable(cafe);
        assertEquals(0, p.count("txn_override"));
    }

    @Test
    void aTransactionThatIsNotInTheLedgerTakesNoDecisionAndKeepsTheOnesItHad() {
        assertEquals("This transaction is not in the ledger.",
                refusal(() -> p.decisions.setNote(Pipeline.NO_SUCH_KEY, "a note")));
        assertEquals("This transaction is not in the ledger.", refusal(() -> p.decisions.setNote("nonsense", "x")));
        assertEquals("This transaction is not in the ledger.", refusal(() -> p.decisions.requireDecidable("nonsense")));

        String books = p.key(CITI, "BOOKS");
        p.decisions.setCategory(books, dining);
        p.upload(Pipeline.B_AT, Pipeline.B, "b.csv");
        assertEquals("This transaction is not in the ledger.", refusal(() -> p.decisions.setNote(books, "gone")));
        assertEquals("This transaction is not in the ledger.", refusal(() -> p.decisions.requireDecidable(books)));
        assertEquals(new Decision(dining, null, null, null, 0, null), p.decisions.current(books));

        p.ingest.withdraw(2);
        assertEquals("Dining Out | Books | manual | -", p.classified(CITI).get("BOOKS"));
    }
}
