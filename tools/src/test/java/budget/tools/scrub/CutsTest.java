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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.LocalDate;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class CutsTest {
    private static LocalDate d(int month, int day) {
        return LocalDate.of(2026, month, day);
    }

    private static List<LocalDate> april(int... days) {
        return IntStream.of(days).mapToObj(x -> d(4, x)).toList();
    }

    @Test
    void aCleanBoundaryNeverFallsInsideADay() {
        boolean[] clean = Cuts.clean(april(1, 1, 2, 3, 3, 4));
        assertArrayEquals(new boolean[] {false, false, true, true, false, true, false}, clean);
    }

    @Test
    void rowsOutOfDateOrderLeaveOnlyBoundariesWithEverythingEarlierBefore() {
        assertArrayEquals(new boolean[] {false, true, false, true, false}, Cuts.clean(april(1, 3, 2, 4)));
    }

    @Test
    void theBoundariesAreNearestOneAndTwoThirds() {
        assertEquals(new Cuts.Cut(3, 6), Cuts.place(april(1, 2, 3, 4, 5, 6, 7, 8, 9)));
    }

    @Test
    void theNearestCleanBoundaryIsUsedAndTheOverlapIsKept() {
        // Targets 2 and 3; position 3 falls inside the 3rd, so the early cut ends at 4 (the later of 2 and 4).
        assertEquals(new Cuts.Cut(2, 4), Cuts.place(april(1, 2, 3, 3, 5)));
    }

    @Test
    void rowsBunchedOnFewDatesStillOverlap() {
        // Clean positions are 4, 8 and 9 only; the targets 4 and 7 move to 4 and 8.
        assertEquals(new Cuts.Cut(4, 8), Cuts.place(april(1, 1, 1, 1, 2, 2, 2, 2, 3, 4, 4)));
    }

    @Test
    void oneDayHasNoCleanBoundary() {
        assertThrows(IllegalArgumentException.class, () -> Cuts.place(april(5, 5, 5, 5)));
    }

    @Test
    void twoDaysCannotOverlap() {
        assertThrows(IllegalArgumentException.class, () -> Cuts.place(april(5, 5, 6, 6)));
    }
}
