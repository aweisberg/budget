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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class SnapshotNameTest {
    private static final LocalDateTime MINUTE = LocalDateTime.of(2026, 12, 8, 3, 0);

    @Test
    void theNameCarriesTheMinuteTheReasonAndASequenceFromTheSecondOn() {
        assertEquals("budget-20261208-0300-nightly.sqlite3",
                new SnapshotName(MINUTE, 1, SnapshotReason.NIGHTLY).fileName());
        assertEquals("budget-20261208-0300-manual-2.sqlite3",
                new SnapshotName(MINUTE, 2, SnapshotReason.MANUAL).fileName());
        assertEquals("budget-20270101-2359-migration-12.sqlite3",
                new SnapshotName(LocalDateTime.of(2027, 1, 1, 23, 59), 12, SnapshotReason.MIGRATION).fileName());
    }

    @Test
    void everyNameWrittenIsReadBack() {
        for (SnapshotReason reason : SnapshotReason.values()) {
            for (int sequence : List.of(1, 2, 10, 345)) {
                SnapshotName name = new SnapshotName(MINUTE, sequence, reason);
                assertEquals(Optional.of(name), SnapshotName.parse(name.fileName()));
            }
        }
    }

    @Test
    void anyOtherSpellingIsNotASnapshot() {
        for (String other : List.of(
                "budget.sqlite3", "budget-20261208-0300.sqlite3", "budget-20261208-0300-nightly.sqlite3.part",
                ".budget-20261208-0300-nightly.sqlite3", "budget-20261208-0300-nightly.sqlite3-journal",
                "budget-20261208-0300-nightly.yaml", "budget-20261208-0300-nightly", "copy of budget-20261208-0300-nightly.sqlite3",
                "budget-20261208-0300-nightly copy.sqlite3", "Budget-20261208-0300-nightly.sqlite3",
                "budget-20261208-0300-NIGHTLY.sqlite3", "budget-20261208-0300-weekly.sqlite3",
                "budget-20261208-0300-nightly-1.sqlite3", "budget-20261208-0300-nightly-0.sqlite3",
                "budget-20261208-0300-nightly-02.sqlite3", "budget-20261208-0300-nightly-.sqlite3",
                "budget-20261208-0300-nightly-99999999999.sqlite3", "budget-20261308-0300-nightly.sqlite3",
                "budget-20260230-0300-nightly.sqlite3", "budget-20261208-2400-nightly.sqlite3",
                "budget-20261208-0360-nightly.sqlite3", "budget-2026128-0300-nightly.sqlite3",
                "budget-20261208-030000-nightly.sqlite3", "budget-20261208-0300--2.sqlite3", "")) {
            assertEquals(Optional.empty(), SnapshotName.parse(other), other);
        }
    }

    @Test
    void namesOrderByMinuteThenBySequenceWhateverTheReason() {
        SnapshotName first = new SnapshotName(MINUTE, 1, SnapshotReason.NIGHTLY);
        SnapshotName second = new SnapshotName(MINUTE, 2, SnapshotReason.MANUAL);
        SnapshotName third = new SnapshotName(MINUTE, 10, SnapshotReason.MIGRATION);
        SnapshotName later = new SnapshotName(MINUTE.plusMinutes(1), 1, SnapshotReason.MANUAL);
        SnapshotName earlier = new SnapshotName(MINUTE.minusYears(1).plusMonths(11), 7, SnapshotReason.NIGHTLY);
        assertEquals(List.of(earlier, first, second, third, later),
                Stream.of(later, third, first, earlier, second).sorted().toList());
        assertTrue(first.compareTo(second) < 0 && second.compareTo(first) > 0 && first.compareTo(first) == 0);
    }

    @Test
    void aNameIsOfAWholeMinuteAndAPositiveSequence() {
        assertThrows(IllegalArgumentException.class,
                () -> new SnapshotName(MINUTE.plusSeconds(1), 1, SnapshotReason.NIGHTLY));
        assertThrows(IllegalArgumentException.class,
                () -> new SnapshotName(MINUTE.plusNanos(1), 1, SnapshotReason.NIGHTLY));
        assertThrows(IllegalArgumentException.class, () -> new SnapshotName(MINUTE, 0, SnapshotReason.NIGHTLY));
        assertThrows(IllegalArgumentException.class,
                () -> new SnapshotName(MINUTE.withYear(999), 1, SnapshotReason.NIGHTLY));
    }
}
