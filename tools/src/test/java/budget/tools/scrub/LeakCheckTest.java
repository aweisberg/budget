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

package budget.tools.scrub;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Recomputed cells are exempt from the self check; every other cell is checked as before. */
class LeakCheckTest {
    /** {@code 19380} is a five-digit run of the Apple fixture (a postal code). */
    private static final String INPUT_RUN = "19380";

    private final InputRuns runs = InputRuns.collect(Fixtures.all().stream().map(Parser::parse).toList());

    private static final String HEADER = "Date,Time,Cardholder,Amount,Points,Balance,Status,Type,Merchant,Description";

    private static ExportFile robinhood(String amount, String points, String balance, String description) {
        return Fixtures.file("out.csv", HEADER + "\n"
                + "2025-11-02,\"3:10 PM\",\"Tavo Rilen\"," + amount + "," + points + "," + balance
                + ",Posted,Purchase,Kolup,\"" + description + "\"\n");
    }

    private void check(ExportFile out) {
        LeakCheck.check(List.of(out), runs, AllowList.standard());
    }

    @Test
    void theRunIsInTheInput() {
        assertTrue(runs.digits().contains(INPUT_RUN));
    }

    @Test
    void aBalanceOrPointsEqualToAnInputNumberPasses() {
        assertDoesNotThrow(() -> check(robinhood("12.00", INPUT_RUN, INPUT_RUN + ".00", "KOLUP MARVE")));
    }

    @Test
    void theSameNumberInAnAmountCellStops() {
        ScrubException e = assertThrows(ScrubException.class,
                () -> check(robinhood(INPUT_RUN + ".00", "36", "40.00", "KOLUP MARVE")));
        assertEquals("Amount", e.column());
        assertEquals(2, e.lineNo());
        assertTrue(e.getMessage().contains("self check"));
        assertTrue(e.selfCheck());
        assertFalse(e.getMessage().contains(INPUT_RUN));
    }

    @Test
    void theSameNumberInATextCellStops() {
        ScrubException e = assertThrows(ScrubException.class,
                () -> check(robinhood("12.00", "36", "40.00", "KOLUP " + INPUT_RUN)));
        assertEquals("Description", e.column());
    }

    @Test
    void anInputWordInATextCellStillStops() {
        ScrubException e = assertThrows(ScrubException.class,
                () -> check(robinhood("12.00", "36", "40.00", "KOLUP HERONSGATE")));
        assertEquals("Description", e.column());
    }

    @Test
    void recomputedCellsAreTheDerivedColumnsAndTheBofaSummaryAmounts() {
        for (int i = 1; i <= 4; i++) {
            assertTrue(LeakCheck.recomputed(Layout.BOFA, i, 2));
            assertFalse(LeakCheck.recomputed(Layout.BOFA, i, 0));
        }
        assertFalse(LeakCheck.recomputed(Layout.BOFA, 0, 2));
        assertFalse(LeakCheck.recomputed(Layout.BOFA, Parsed.BOFA_HEADER, 3));
        assertTrue(LeakCheck.recomputed(Layout.BOFA, Parsed.BOFA_META, 3));
        assertTrue(LeakCheck.recomputed(Layout.BOFA, Parsed.BOFA_META + 1, 3));
        assertFalse(LeakCheck.recomputed(Layout.BOFA, Parsed.BOFA_META + 1, 2));
        assertFalse(LeakCheck.recomputed(Layout.ROBINHOOD, 0, 5));
        assertTrue(LeakCheck.recomputed(Layout.ROBINHOOD, 1, 4));
        assertTrue(LeakCheck.recomputed(Layout.ROBINHOOD, 1, 5));
        assertFalse(LeakCheck.recomputed(Layout.ROBINHOOD, 1, 3));
        for (int f = 0; f < Layout.CITI.columns().size(); f++) {
            assertFalse(LeakCheck.recomputed(Layout.CITI, 1, f));
        }
    }

    @Test
    void anOutputNoLayoutClaimsIsCheckedInFull() {
        ExportFile odd = Fixtures.file("odd.csv", "A,B\n1," + INPUT_RUN + "\n");
        ScrubException e = assertThrows(ScrubException.class, () -> check(odd));
        assertEquals(2, e.lineNo());
    }
}
