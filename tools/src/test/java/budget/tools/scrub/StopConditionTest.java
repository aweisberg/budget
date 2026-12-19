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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Every stop names file, line and column, and never cell text, tokens or amounts. */
class StopConditionTest {
    private final Scrubber scrubber = Fixtures.scrubber();

    private ScrubException stops(String name, String text) {
        List<ExportFile> files = List.of(Fixtures.file(name, text));
        ScrubException keyed = assertThrows(ScrubException.class, () -> scrubber.scrub(files, Fixtures.key()));
        ScrubException identity = assertThrows(ScrubException.class, () -> scrubber.identity(files));
        assertEquals(keyed.getMessage(), identity.getMessage());
        assertTrue(keyed.getMessage().startsWith(name), keyed.getMessage());
        assertFalse(keyed.selfCheck());
        return keyed;
    }

    /**
     * No invented name and none of {@code forbidden} appears in the message, and its only numbers
     * are the line number and {@code counts}.
     */
    private static void assertClean(ScrubException e, Set<String> counts, String... forbidden) {
        String msg = e.getMessage();
        String lower = msg.toLowerCase(Locale.ROOT);
        for (String n : Fixtures.NAMES) {
            assertFalse(lower.contains(n.toLowerCase(Locale.ROOT)), msg);
        }
        for (String f : forbidden) {
            assertFalse(msg.contains(f), msg);
        }
        for (Runs.Run run : Runs.split(msg)) {
            if (run.kind() == Runs.Kind.DIGITS) {
                assertTrue(run.text().equals(Integer.toString(e.lineNo())) || counts.contains(run.text()), msg);
            }
        }
    }

    private static void assertClean(ScrubException e, String... forbidden) {
        assertClean(e, Set.of(), forbidden);
    }

    @Test
    void unknownHeader() {
        ScrubException e = stops("mystery.csv", "Posted Date,Payee,Amount\n04/01/2026,Zorvex Mart,12.00\n");
        assertEquals(1, e.lineNo());
        assertTrue(e.getMessage().contains("no layout claims the file"));
        assertClean(e, "Zorvex", "Payee", "12.00");
    }

    @Test
    void emptyFile() {
        assertTrue(stops("empty.csv", "").getMessage().contains("no layout"));
    }

    @Test
    void wrongFieldCount() {
        String text = Fixtures.CITI.replace("18.75,\n", "18.75,,\n");
        ScrubException e = stops("citi.csv", text);
        assertEquals(4, e.lineNo());
        assertTrue(e.getMessage().contains("expected 5 fields, found 6"), e.getMessage());
        assertClean(e, Set.of("5", "6"), "18.75");
    }

    @Test
    void unknownEnumValue() {
        String text = Fixtures.CITI.replace("Cleared,04/25/2026", "Frozen,04/25/2026");
        ScrubException e = stops("citi.csv", text);
        assertEquals(4, e.lineNo());
        assertEquals("Status", e.column());
        assertClean(e, "Frozen");
    }

    @Test
    void unknownRobinhoodType() {
        String text = Fixtures.ROBINHOOD.replace("Posted,Refund,", "Posted,Chargeback,");
        ScrubException e = stops("robinhood.csv", text);
        assertEquals(4, e.lineNo());
        assertEquals("Type", e.column());
        assertClean(e, "Chargeback");
    }

    @Test
    void timeOfAnotherShape() {
        String text = Fixtures.ROBINHOOD.replace("\"9:15 AM\"", "\"09:15\"");
        ScrubException e = stops("robinhood.csv", text);
        assertEquals(2, e.lineNo());
        assertEquals("Time", e.column());
        assertClean(e, "09:15");
    }

    @Test
    void amountNotInTheFormatsStyle() {
        String text = Fixtures.BOFA.replace("\"-650.00\"", "\"-650.0\"");
        ScrubException e = stops("bofa.csv", text);
        assertEquals(10, e.lineNo());
        assertEquals("Amount", e.column());
        assertClean(e, "650");
    }

    @Test
    void brokenBofaBalanceChain() {
        String text = Fixtures.BOFA.replace("\"750.40\"", "\"750.41\"");
        ScrubException e = stops("bofa.csv", text);
        assertEquals(10, e.lineNo());
        assertEquals("Running Bal.", e.column());
        assertTrue(e.getMessage().contains("balances or totals do not hold"));
        assertClean(e, "750");
    }

    @Test
    void brokenBofaSummary() {
        String text = Fixtures.BOFA.replace("Total credits,,\"2,750.00\"", "Total credits,,\"2,750.01\"");
        ScrubException e = stops("bofa.csv", text);
        assertEquals(3, e.lineNo());
        assertEquals("Summary Amt.", e.column());
        assertClean(e, "2,750");
    }

    @Test
    void bofaPreambleTextOfAnotherShape() {
        String text = Fixtures.BOFA.replace("Total debits,,", "Total withdrawals,,");
        ScrubException e = stops("bofa.csv", text);
        assertEquals(4, e.lineNo());
        assertClean(e, "withdrawals");
    }

    @Test
    void brokenRobinhoodBalanceChain() {
        String text = Fixtures.ROBINHOOD.replace("849.65,Posted", "849.66,Posted");
        ScrubException e = stops("robinhood.csv", text);
        assertEquals(6, e.lineNo());
        assertEquals("Balance", e.column());
        assertClean(e, "849");
    }

    @Test
    void robinhoodPendingRowWithABalance() {
        String text = Fixtures.ROBINHOOD.replace("7.80,23,,Pending", "7.80,23,5.00,Pending");
        ScrubException e = stops("robinhood.csv", text);
        assertEquals(2, e.lineNo());
        assertEquals("Balance", e.column());
    }

    @Test
    void pointsOnAZeroAmount() {
        String text = Fixtures.ROBINHOOD.replace("310.00,0,,Declined", "0.00,4,,Declined");
        ScrubException e = stops("robinhood.csv", text);
        assertEquals(5, e.lineNo());
        assertEquals("Points", e.column());
        assertTrue(e.getMessage().contains("points on a zero amount"), e.getMessage());
        assertClean(e);
    }

    @Test
    void zeroPointsOnAZeroAmountPass() {
        String text = Fixtures.ROBINHOOD.replace("310.00,0,,Declined", "0.00,0,,Declined");
        List<ExportFile> files = List.of(Fixtures.file("robinhood.csv", text));
        assertEquals(text, Fixtures.text(scrubber.identity(files).get(0)));
        scrubber.scrub(files, Fixtures.key());
    }

    @Test
    void malformedCsv() {
        ScrubException e = stops("citi.csv", Fixtures.CITI.replace("\"MARIGOLD GROCERS ASHBOURNE VT\",23.10,\n"
                + "Cleared", "\"MARIGOLD GROCERS ASHBOURNE VT\"x,23.10,\nCleared"));
        assertEquals(2, e.lineNo());
        assertClean(e);
    }

    @Test
    void plantedLeakIsCaughtBySelfCheck() {
        List<ExportFile> files = Fixtures.all();
        ScrubException e = assertThrows(ScrubException.class, () -> scrubber.run(files,
                runs -> leaky(new KeyedMapping(Fixtures.key(), runs, Set.of()), "Thistledown")));
        assertEquals("citi.csv", e.file());
        assertEquals(4, e.lineNo());
        assertEquals("Description", e.column());
        assertTrue(e.getMessage().contains("self check"));
        assertTrue(e.selfCheck());
        assertClean(e);
    }

    @Test
    void plantedDigitLeakIsCaughtBySelfCheck() {
        List<ExportFile> files = Fixtures.all();
        ScrubException e = assertThrows(ScrubException.class, () -> scrubber.run(files,
                runs -> leaky(new KeyedMapping(Fixtures.key(), runs, Set.of()), "8885550199")));
        assertEquals("citi.csv", e.file());
        assertEquals(6, e.lineNo());
        assertClean(e, "8885550199");
    }

    /** Lets one token through unchanged, as a buggy mapping would. */
    private static Mapping leaky(Mapping inner, String token) {
        return new Fixtures.Wrapped(inner) {
            @Override
            public String letters(String run) {
                return run.equals(token) ? run : super.letters(run);
            }

            @Override
            public String digits(String run) {
                return run.equals(token) ? run : super.digits(run);
            }
        };
    }
}
