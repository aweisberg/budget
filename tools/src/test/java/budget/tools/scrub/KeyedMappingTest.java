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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.junit.jupiter.api.Test;

class KeyedMappingTest {
    private static final InputRuns NONE = new InputRuns(Set.of(), Set.of());

    private static KeyedMapping mapping(InputRuns avoid, Set<String> reserved) {
        return new KeyedMapping(Fixtures.key(), avoid, reserved);
    }

    @Test
    void wordsKeepLengthAndCapitalisationAndAreAscii() {
        KeyedMapping m = mapping(NONE, Set.of());
        for (String run : List.of("Brindlewood", "KESTRELPRINTS", "billpay", "McQuill", "Ångström", "T")) {
            String w = m.letters(run);
            assertEquals(run.codePointCount(0, run.length()), w.length(), run);
            assertTrue(w.chars().allMatch(c -> c < 128 && Character.isLetter(c)), w);
            int[] cps = run.codePoints().toArray();
            for (int i = 0; i < cps.length; i++) {
                assertEquals(Character.isUpperCase(cps[i]), Character.isUpperCase(w.charAt(i)), run);
            }
            assertEquals(w, m.letters(run));
        }
    }

    @Test
    void oneWordWhateverTheCase() {
        KeyedMapping m = mapping(NONE, Set.of());
        String lower = m.letters("willow");
        assertEquals(lower.toUpperCase(Locale.ROOT), m.letters("WILLOW"));
        assertEquals(Character.toUpperCase(lower.charAt(0)) + lower.substring(1), m.letters("Willow"));
        assertEquals(lower.substring(0, 2) + lower.substring(2, 3).toUpperCase(Locale.ROOT) + lower.substring(3),
                m.letters("wiLlow"));
        assertEquals(lower, mapping(NONE, Set.of()).letters("wILLOW").toLowerCase(Locale.ROOT));
    }

    @Test
    void caseVariantsAreRegeneratedTogether() {
        String first = mapping(NONE, Set.of()).word("willow", 0);
        KeyedMapping blocked = mapping(new InputRuns(Set.of(first), Set.of()), Set.of());
        String w = blocked.letters("WILLOW");
        assertEquals(blocked.word("WILLOW", 1), w);
        assertEquals(w.toLowerCase(Locale.ROOT), blocked.letters("willow"));
    }

    @Test
    void digitsAndAmountsKeepLength() {
        KeyedMapping m = mapping(NONE, Set.of());
        for (String run : List.of("0", "07", "2207", "993104558821904")) {
            String d = m.digits(run);
            assertEquals(run.length(), d.length());
            assertTrue(d.chars().allMatch(c -> c >= '0' && c <= '9'));
        }
        for (long cents : new long[] {1, 9, 62, 1875, 61209, 100000, 123456789012L}) {
            long v = m.amount(cents);
            assertEquals(Long.toString(cents).length(), Long.toString(v).length());
            assertEquals(v, m.amount(cents));
        }
        assertThrows(IllegalArgumentException.class, () -> m.amount(0));
    }

    @Test
    void amountsAreOneToOne() {
        KeyedMapping m = mapping(NONE, Set.of());
        Set<Long> seen = new java.util.HashSet<>();
        for (long cents = 1; cents <= 9; cents++) {
            assertTrue(seen.add(m.amount(cents)));
        }
    }

    @Test
    void weeksFromTheKey() {
        int w = mapping(NONE, Set.of()).shiftWeeks();
        assertTrue(w >= 1 && w <= KeyedMapping.MAX_WEEKS);
        assertEquals(w, mapping(NONE, Set.of()).shiftWeeks());
    }

    @Test
    void shortKeyRefused() {
        assertThrows(IllegalArgumentException.class, () -> new KeyedMapping(new byte[16], NONE, Set.of()));
    }

    @Test
    void wordCollidingWithAnInputRunIsRegenerated() {
        String first = mapping(NONE, Set.of()).word("Brindlewood", 0);
        KeyedMapping blocked = mapping(new InputRuns(Set.of(first.toLowerCase(Locale.ROOT)), Set.of()), Set.of());
        String w = blocked.letters("Brindlewood");
        assertNotEquals(first, w);
        assertEquals(blocked.word("Brindlewood", 1), w);
    }

    @Test
    void shortWordsAreNotCheckedAgainstInputRuns() {
        String first = mapping(NONE, Set.of()).word("Deo", 0);
        KeyedMapping m = mapping(new InputRuns(Set.of(first.toLowerCase(Locale.ROOT)), Set.of()), Set.of());
        assertEquals(first, m.letters("Deo"));
    }

    @Test
    void wordEqualToAReservedWordIsRegenerated() {
        String first = mapping(NONE, Set.of()).word("Al", 0);
        KeyedMapping m = mapping(NONE, Set.of(first.toLowerCase(Locale.ROOT)));
        assertEquals(m.word("Al", 1), m.letters("Al"));
    }

    @Test
    void digitsCollidingWithAnInputRunAreRegenerated() {
        String first = mapping(NONE, Set.of()).digitString("880213", 0);
        KeyedMapping blocked = mapping(new InputRuns(Set.of(), Set.of(first)), Set.of());
        assertEquals(blocked.digitString("880213", 1), blocked.digits("880213"));
        assertNotEquals(first, blocked.digits("880213"));
    }

    @Test
    void amountCollidingWithAnInputRunIsRegenerated() {
        long cents = 1234567;
        long first = mapping(NONE, Set.of()).amountCandidate(cents, 0);
        KeyedMapping blocked = mapping(new InputRuns(Set.of(), Set.of(Long.toString(first / 100))), Set.of());
        assertEquals(blocked.amountCandidate(cents, 1), blocked.amount(cents));
    }

    @Test
    void collisionInAWholeRunIsRegenerated() {
        Scrubber scrubber = Fixtures.scrubber();
        String first = mapping(NONE, Set.of()).word("Thistledown", 0);
        String citi = Fixtures.CITI + "Cleared,04/02/2026,\"" + first + " KIOSK VT\",4.10,\n";
        List<ExportFile> out = scrubber.scrub(List.of(Fixtures.file("citi.csv", citi)), Fixtures.key());
        List<String> runs = Fixtures.letterRuns(out.get(0));
        assertFalse(runs.contains(first.toLowerCase(Locale.ROOT)));
        String mapped = Fixtures.cell(Fixtures.records(out.get(0)), 3, 2).split(" ")[0];
        assertEquals(mapping(NONE, Set.of()).word("Thistledown", 1), mapped);
    }
}
