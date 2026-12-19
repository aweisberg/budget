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

package budget.core.ledger;

import static budget.core.ledger.TestFiles.file;
import static budget.core.ledger.TestFiles.pending;
import static budget.core.ledger.TestFiles.posted;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.ingest.Observation;
import budget.core.ingest.ParsedFile;
import budget.core.ingest.Status;
import budget.core.ingest.formats.citi.CitiCardCsv;
import budget.core.model.Money;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ReconcilerTest {
    private final Reconciler reconciler = new Reconciler();

    private List<LedgerTxn> reconcile(LedgerFile... files) {
        return reconciler.reconcile("acct", List.of(files));
    }

    /** One line per transaction: seq, date, description, amount, count, newest file. */
    private static List<String> table(List<LedgerTxn> ledger) {
        return ledger.stream().map(t -> t.seq() + " " + t.date() + " " + t.description() + " "
                + Money.toDecimal(t.amountCents()) + " x" + t.count() + " "
                + t.newestFileRef() + (t.status() == Status.PENDING ? " pending" : "")).toList();
    }

    private static LedgerFile citi(String ref, String received, String csv) {
        byte[] bytes = ("Status,Date,Description,Debit,Credit\n" + csv).getBytes(StandardCharsets.UTF_8);
        ParsedFile parsed = new CitiCardCsv().parse(bytes);
        assertTrue(parsed.checks().stream().allMatch(c -> c.passed()));
        return new LedgerFile(ref, "sha-" + ref, Instant.parse(received), parsed.observations());
    }

    /** 02 §9. */
    @Test
    void workedExample() {
        LedgerFile a = citi("A", "2026-03-16T18:00:00Z", """
                Cleared,03/16/2026,"GROCER",52.10,
                Cleared,03/12/2026,"BOOKS",30.00,
                Cleared,03/09/2026,"CAFE",14.25,
                Cleared,03/09/2026,"CAFE",14.25,
                """);
        LedgerFile b = citi("B", "2026-04-02T18:00:00Z", """
                Cleared,03/28/2026,"FUEL",41.00,
                Cleared,03/16/2026,"GROCER",52.10,
                Cleared,03/16/2026,"GROCER",52.10,
                Cleared,03/12/2026,"BOOKSHOP",30.00,
                Cleared,03/09/2026,"CAFE",14.25,
                Cleared,03/09/2026,"CAFE",14.25,
                """);
        List<LedgerTxn> before = reconcile(a);
        assertEquals(List.of(
                "1 2026-03-09 CAFE -14.25 x2 A",
                "2 2026-03-12 BOOKS -30.00 x1 A",
                "3 2026-03-16 GROCER -52.10 x1 A"), table(before));
        List<LedgerTxn> after = reconcile(a, b);
        assertEquals(List.of(
                "1 2026-03-09 CAFE -14.25 x2 B",
                "2 2026-03-12 BOOKSHOP -30.00 x1 B",
                "3 2026-03-16 GROCER -52.10 x2 B",
                "4 2026-03-28 FUEL -41.00 x1 B"), table(after));
        assertEquals(List.of(new Source("A", 5), new Source("A", 4), new Source("B", 7), new Source("B", 6)),
                after.getFirst().sources());
        assertEquals(after, reconcile(b, a));
        assertEquals(before, reconcile(a));

        LedgerDiff diff = LedgerDiff.diff(before, after);
        assertEquals(List.of("BOOKS"), diff.remove().stream().map(LedgerTxn::description).toList());
        assertEquals(List.of("BOOKSHOP", "FUEL"), diff.add().stream().map(LedgerTxn::description).toList());
        // CAFE's newest file is now B, but the newest file is not compared.
        assertEquals(List.of("GROCER"), diff.change().stream().map(LedgerTxn::description).toList());
    }

    /** A covers days 1 to 16 and is received first, B covers days 1 to 31 and is received second. */
    private static final Observation[] A_ROWS = {posted(1, "RENT", -900), posted(3, "CAFE", -4), posted(3, "CAFE", -4),
        posted(5, "BOOKS", -30), posted(8, "TRAIN", -6), posted(10, "FUEL", -41), posted(14, "LUNCH", -12),
        posted(14, "SNACK", -3), pending(15, "HOTEL", -80), posted(16, "GROCER", -52)};
    /** A's posted rows, a refund dated day 12 that appeared only after A was downloaded, and later days. */
    private static final Observation[] B_ROWS = {posted(1, "RENT", -900), posted(3, "CAFE", -4), posted(3, "CAFE", -4),
        posted(5, "BOOKS", -30), posted(8, "TRAIN", -6), posted(10, "FUEL", -41), posted(12, "REFUND", 20),
        posted(14, "LUNCH", -12), posted(14, "SNACK", -3), posted(16, "GROCER", -52), posted(16, "HOTEL", -80),
        posted(20, "PHARMACY", -9), pending(30, "TAXI", -15), posted(31, "CINEMA", -11), pending(31, "PARKING", -2)};

    @Test
    void freshDownloadOfAnOlderPeriodDecidesTheDaysItCovers() {
        LedgerFile a = file("A", 17, A_ROWS);
        LedgerFile b = file("B", 32, B_ROWS);
        // Covers days 4 to 13: BOOKS is now BOOKSHOP and FUEL is missing. Days 3 and 14 are partial.
        LedgerFile c = file("C", 40, posted(3, "CAFE", -4), posted(5, "BOOKSHOP", -30), posted(8, "TRAIN", -6),
                posted(12, "REFUND", 20), posted(14, "LUNCH", -12));
        assertEquals(List.of(
                "1 2026-03-01 RENT -9.00 x1 B",
                "2 2026-03-03 CAFE -0.04 x2 B",
                "3 2026-03-05 BOOKS -0.30 x1 B",
                "4 2026-03-08 TRAIN -0.06 x1 B",
                "5 2026-03-10 FUEL -0.41 x1 B",
                "6 2026-03-12 REFUND 0.20 x1 B",
                "7 2026-03-14 LUNCH -0.12 x1 B",
                "8 2026-03-14 SNACK -0.03 x1 B",
                "9 2026-03-16 GROCER -0.52 x1 B",
                "10 2026-03-16 HOTEL -0.80 x1 B",
                "11 2026-03-20 PHARMACY -0.09 x1 B",
                "12 2026-03-30 TAXI -0.15 x1 B pending",
                "13 2026-03-31 CINEMA -0.11 x1 B",
                "14 2026-03-31 PARKING -0.02 x1 B pending"), table(reconcile(a, b)));
        assertEquals(List.of(
                "1 2026-03-01 RENT -9.00 x1 B",
                "2 2026-03-03 CAFE -0.04 x2 C",
                "3 2026-03-05 BOOKSHOP -0.30 x1 C",
                "4 2026-03-08 TRAIN -0.06 x1 C",
                "5 2026-03-12 REFUND 0.20 x1 C",
                "6 2026-03-14 SNACK -0.03 x1 B",
                "7 2026-03-14 LUNCH -0.12 x1 C",
                "8 2026-03-16 GROCER -0.52 x1 B",
                "9 2026-03-16 HOTEL -0.80 x1 B",
                "10 2026-03-20 PHARMACY -0.09 x1 B",
                "11 2026-03-30 TAXI -0.15 x1 B pending",
                "12 2026-03-31 CINEMA -0.11 x1 B",
                "13 2026-03-31 PARKING -0.02 x1 B pending"), table(reconcile(a, b, c)));
    }

    /**
     * The known cost of newest-wins: A, downloaded first, imported after B, decides the days it covers (2 to 15).
     * The refund that appeared after A was downloaded is lost, and the hotel is counted pending and posted.
     * This is why downloads should be imported in the order they were made.
     */
    @Test
    void oldDownloadImportedLateDecidesTheDaysItCovers() {
        LedgerFile b = file("B", 17, B_ROWS);
        LedgerFile a = file("A", 32, A_ROWS);
        assertEquals(List.of(
                "1 2026-03-01 RENT -9.00 x1 A",
                "2 2026-03-03 CAFE -0.04 x2 A",
                "3 2026-03-05 BOOKS -0.30 x1 A",
                "4 2026-03-08 TRAIN -0.06 x1 A",
                "5 2026-03-10 FUEL -0.41 x1 A",
                "6 2026-03-14 LUNCH -0.12 x1 A",
                "7 2026-03-14 SNACK -0.03 x1 A",
                "8 2026-03-15 HOTEL -0.80 x1 A pending",
                "9 2026-03-16 HOTEL -0.80 x1 B",
                "10 2026-03-16 GROCER -0.52 x1 A",
                "11 2026-03-20 PHARMACY -0.09 x1 B",
                "12 2026-03-30 TAXI -0.15 x1 B pending",
                "13 2026-03-31 CINEMA -0.11 x1 B",
                "14 2026-03-31 PARKING -0.02 x1 B pending"), table(reconcile(a, b)));
    }

    @Test
    void theFirstAndLastDayOfTheNewestFileAreNotCovered() {
        LedgerFile older = file("old", 11, posted(1, "A", -1), posted(5, "X", -9), posted(7, "M", -2),
                posted(10, "B", -1), posted(12, "Y", -1));
        LedgerFile newer = file("new", 13, posted(5, "Z", -1), posted(10, "W", -1));
        assertEquals(List.of(
                "1 2026-03-01 A -0.01 x1 old",
                "2 2026-03-05 X -0.09 x1 old",
                "3 2026-03-05 Z -0.01 x1 new",
                "4 2026-03-10 B -0.01 x1 old",
                "5 2026-03-10 W -0.01 x1 new",
                "6 2026-03-12 Y -0.01 x1 old"), table(reconcile(older, newer)));
    }

    @Test
    void aFileRankedAboveTheCoveringFileThatListsMoreCopiesRaisesTheCount() {
        // "mid" covers day 5 with one copy; "top" starts on day 5, so does not cover it, and lists two.
        LedgerFile low = file("low", 11, posted(1, "A", -1), posted(5, "X", -9), posted(10, "B", -1));
        LedgerFile mid = file("mid", 12, posted(1, "A", -1), posted(5, "X", -9), posted(11, "B", -1));
        LedgerFile top = file("top", 14, posted(5, "X", -9), posted(5, "X", -9), posted(14, "B", -1));
        assertEquals("2 2026-03-05 X -0.09 x1 mid", table(reconcile(low, mid)).get(1));
        assertEquals("2 2026-03-05 X -0.09 x2 top", table(reconcile(low, mid, top)).get(1));
    }

    @Test
    void aNewerCoveringFileLowersTheCount() {
        LedgerFile older = file("old", 11, posted(1, "A", -1), posted(5, "X", -9), posted(5, "X", -9),
                posted(5, "X", -9), posted(10, "B", -1));
        LedgerFile newer = file("new", 13, posted(1, "A", -1), posted(5, "X", -9), posted(12, "B", -1));
        assertEquals("2 2026-03-05 X -0.09 x3 old", table(reconcile(older)).get(1));
        List<LedgerTxn> ledger = reconcile(older, newer);
        assertEquals("2 2026-03-05 X -0.09 x1 new", table(ledger).get(1));
        assertEquals(List.of(new Source("old", 3), new Source("old", 4), new Source("old", 5), new Source("new", 3)),
                ledger.get(1).sources());
    }

    @Test
    void aNewerFileThatReachesThePendingDayEndsIt() {
        LedgerFile older = file("old", 10, posted(1, "A", -1), pending(10, "P", -5), pending(10, "Q", -7));
        LedgerFile stillListed = file("new", 12, posted(1, "A", -1), pending(10, "P", -5), pending(12, "R", -3),
                pending(12, "R", -3));
        LedgerFile posts = file("new", 12, posted(1, "A", -1), posted(11, "P", -5));
        assertEquals(List.of("1 2026-03-01 A -0.01 x1 new", "2 2026-03-10 P -0.05 x1 new pending",
                "3 2026-03-12 R -0.03 x2 new pending"), table(reconcile(older, stillListed)));
        assertEquals(List.of(new Source("new", 3)), reconcile(older, stillListed).get(1).sources());
        assertEquals(List.of("1 2026-03-01 A -0.01 x1 new", "2 2026-03-11 P -0.05 x1 new"),
                table(reconcile(older, posts)));
    }

    @Test
    void aNewerFileThatStopsBeforeThePendingDayLeavesIt() {
        LedgerFile older = file("old", 10, posted(1, "A", -1), pending(10, "P", -5));
        LedgerFile stopsBefore = file("new", 12, posted(1, "A", -1), posted(8, "Q", -5), pending(9, "R", -1));
        LedgerFile empty = file("empty", 14);
        List<LedgerTxn> ledger = reconcile(older, stopsBefore, empty);
        assertEquals(List.of("1 2026-03-01 A -0.01 x1 new", "2 2026-03-08 Q -0.05 x1 new",
                "3 2026-03-09 R -0.01 x1 new pending", "4 2026-03-10 P -0.05 x1 old pending"), table(ledger));
        assertEquals(List.of(new Source("old", 3)), ledger.get(3).sources());
    }

    @Test
    void pendingAndPostedWithTheSameIdentityTextHaveDifferentKeys() {
        Observation p = pending(3, "P", -5);
        Observation q = posted(3, "P", -5);
        assertEquals(p.identity(), q.identity());
        List<LedgerTxn> ledger = reconcile(file("f", 4, q, p));
        assertEquals(2, ledger.size());
        assertNotEquals(ledger.get(0).key(), ledger.get(1).key());
    }

    @Test
    void copiesKeepOnlyTheAttributesTheyAgreeOnAndTheNewestFileWins() {
        Map<String, String> one = Map.of("balance_after", "100", "time", "9:00 AM", "type", "Purchase");
        Map<String, String> two = Map.of("balance_after", "90", "time", "9:01 AM", "type", "Purchase");
        LedgerFile older = file("old", 10, posted(3, "X", -10, Map.of("type", "Old", "extra", "1")));
        LedgerFile newer = file("new", 12, posted(3, "X", -10, one), posted(3, "X", -10, two));
        assertEquals(Map.of("type", "Purchase"), reconcile(older, newer).getFirst().attrs());
        assertEquals(Map.of("type", "Old", "extra", "1"), reconcile(older).getFirst().attrs());
        LedgerFile agreeing = file("new", 12, posted(3, "X", -10, one), posted(3, "X", -10, one));
        assertEquals(one, reconcile(older, agreeing).getFirst().attrs());
    }

    @Test
    void fileRankIsReceivedThenHashAndTheDatesInsideDoNotCount() {
        LedgerFile dated = file("dated", 10, posted(1, "A", -1), posted(5, "X", -1), pending(9, "P", -1));
        LedgerFile laterButOlderData = file("late", 20, posted(1, "A", -1), posted(8, "B", -1));
        LedgerFile empty = file("empty", 30);
        List<LedgerTxn> ledger = reconcile(empty, laterButOlderData, dated);
        assertEquals(List.of("1 2026-03-01 A -0.01 x1 late", "2 2026-03-08 B -0.01 x1 late",
                "3 2026-03-09 P -0.01 x1 dated pending"), table(ledger));

        LedgerFile x = file("x", 10, posted(1, "A", -1));
        LedgerFile y = new LedgerFile("y", "sha-0", x.receivedAt(), x.observations());
        assertEquals("x", reconcile(y, x).getFirst().newestFileRef());
        assertEquals(List.of(), reconcile(empty));
    }

    @Test
    void twoFilesWithOneHashAreRefused() {
        LedgerFile a = file("a", 10, posted(1, "A", -1));
        LedgerFile b = new LedgerFile("b", a.sha256(), a.receivedAt(), List.of());
        assertThrows(IllegalArgumentException.class, () -> reconcile(a, b));
    }
}
