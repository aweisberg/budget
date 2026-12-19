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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

class RetentionTest {
    private static final Retention DEFAULT = new Retention(14, 24);

    private static SnapshotName nightly(LocalDate day) {
        return new SnapshotName(day.atTime(3, 0), 1, SnapshotReason.NIGHTLY);
    }

    private static SnapshotName at(String minute, SnapshotReason reason) {
        return new SnapshotName(LocalDateTime.parse(minute), 1, reason);
    }

    private static List<SnapshotName> kept(Retention rule, List<SnapshotName> all) {
        List<SnapshotName> kept = new ArrayList<>(all);
        kept.removeAll(rule.expired(all));
        Collections.sort(kept);
        return kept;
    }

    private static List<SnapshotName> nightlyOnly(Collection<SnapshotName> all) {
        return all.stream().filter(s -> s.reason() == SnapshotReason.NIGHTLY).toList();
    }

    /**
     * A nightly snapshot from the middle of November 2024 to the end of 2026. Fourteen days and twenty-four
     * months are kept; the two oldest months have none left.
     */
    @Test
    void theDefaultOverMoreThanTwoYearsOfNights() {
        List<SnapshotName> all = new ArrayList<>();
        for (LocalDate day = LocalDate.of(2024, 11, 15); !day.isAfter(LocalDate.of(2026, 12, 31)); day = day.plusDays(1)) {
            all.add(nightly(day));
        }
        Collections.shuffle(all, new Random(7));

        List<SnapshotName> expected = new ArrayList<>();
        for (YearMonth month = YearMonth.of(2025, 1); !month.isAfter(YearMonth.of(2026, 11)); month = month.plusMonths(1)) {
            expected.add(nightly(month.atEndOfMonth()));
        }
        for (int day = 18; day <= 31; day++) {
            expected.add(nightly(LocalDate.of(2026, 12, day)));
        }
        assertEquals(expected, kept(DEFAULT, all));
        assertEquals(all.size() - 37, DEFAULT.expired(all).size());
        assertEquals(DEFAULT.expired(all).stream().sorted().toList(), DEFAULT.expired(all));
    }

    /**
     * The same nights with migration and manual snapshots among them: old ones and new ones, on days that have
     * a nightly one (before it, after it, twice in a minute, in the very minute of the nightly) and on days
     * that have none, at the end of a month, and newest of all. Only nightly ones go, and they are exactly
     * those that go when the others are not there: a manual snapshot later in the day does not take the
     * place of that day's nightly one, and a day with only a manual one is not one of the fourteen.
     */
    @Test
    void snapshotsOfOtherReasonsAreNeverDeletedAndDoNotCount() {
        List<SnapshotName> nights = new ArrayList<>();
        for (LocalDate day = LocalDate.of(2024, 11, 15); !day.isAfter(LocalDate.of(2026, 12, 31)); day = day.plusDays(1)) {
            if (!day.equals(LocalDate.of(2026, 12, 22)) && !day.equals(LocalDate.of(2026, 9, 30))) {
                nights.add(nightly(day));
            }
        }
        nights.add(new SnapshotName(LocalDateTime.parse("2026-12-26T03:00"), 3, SnapshotReason.NIGHTLY));
        List<SnapshotName> others = List.of(
                at("2024-11-20T10:00", SnapshotReason.MIGRATION), at("2024-12-31T23:59", SnapshotReason.MANUAL),
                at("2025-06-12T09:00", SnapshotReason.MANUAL), at("2026-06-30T22:00", SnapshotReason.MIGRATION),
                at("2026-09-30T12:00", SnapshotReason.MANUAL), at("2026-12-10T08:00", SnapshotReason.MIGRATION),
                at("2026-12-20T01:10", SnapshotReason.MIGRATION), at("2026-12-22T15:00", SnapshotReason.MANUAL),
                at("2026-12-24T17:45", SnapshotReason.MANUAL),
                new SnapshotName(LocalDateTime.parse("2026-12-24T17:45"), 2, SnapshotReason.MANUAL),
                new SnapshotName(LocalDateTime.parse("2026-12-26T03:00"), 2, SnapshotReason.MIGRATION),
                at("2026-12-31T16:30", SnapshotReason.MIGRATION), at("2027-01-02T11:00", SnapshotReason.MANUAL));
        List<SnapshotName> all = new ArrayList<>(nights);
        all.addAll(others);
        Collections.shuffle(all, new Random(11));

        List<SnapshotName> expired = DEFAULT.expired(all);

        assertEquals(DEFAULT.expired(nights), expired);
        assertEquals(nightlyOnly(expired), expired);
        assertTrue(kept(DEFAULT, all).containsAll(others));

        List<SnapshotName> expected = new ArrayList<>();
        for (YearMonth month = YearMonth.of(2025, 1); !month.isAfter(YearMonth.of(2026, 11)); month = month.plusMonths(1)) {
            expected.add(nightly(month.equals(YearMonth.of(2026, 9)) ? LocalDate.of(2026, 9, 29) : month.atEndOfMonth()));
        }
        for (int day = 17; day <= 31; day++) {
            if (day == 26) {
                expected.add(new SnapshotName(LocalDateTime.parse("2026-12-26T03:00"), 3, SnapshotReason.NIGHTLY));
            } else if (day != 22) {
                expected.add(nightly(LocalDate.of(2026, 12, day)));
            }
        }
        assertEquals(expected, nightlyOnly(kept(DEFAULT, all)));
        assertEquals(37, expected.size());
    }

    @Test
    void theNewestNightlyIsKeptWhenANewerSnapshotOfAnotherReasonExists() {
        SnapshotName night = nightly(LocalDate.of(2026, 12, 7));
        SnapshotName older = nightly(LocalDate.of(2026, 12, 6));
        SnapshotName manual = at("2026-12-08T09:00", SnapshotReason.MANUAL);
        SnapshotName migration = at("2026-12-05T09:00", SnapshotReason.MIGRATION);
        assertEquals(List.of(older), new Retention(0, 0).expired(List.of(older, migration, night, manual)));
        assertEquals(List.of(), new Retention(0, 0).expired(List.of(migration, manual)));
        assertTrue(Retention.manages(night));
        assertFalse(Retention.manages(manual));
        assertFalse(Retention.manages(migration));
    }

    @Test
    void aDayOrMonthWithoutASnapshotDoesNotCount() {
        List<SnapshotName> all = List.of(nightly(LocalDate.of(2026, 3, 1)), nightly(LocalDate.of(2026, 3, 9)),
                nightly(LocalDate.of(2026, 7, 4)), nightly(LocalDate.of(2026, 12, 1)), nightly(LocalDate.of(2026, 12, 20)));
        assertEquals(List.of(nightly(LocalDate.of(2026, 12, 1)), nightly(LocalDate.of(2026, 12, 20))),
                kept(new Retention(2, 0), all));
        assertEquals(List.of(nightly(LocalDate.of(2026, 7, 4)), nightly(LocalDate.of(2026, 12, 20))),
                kept(new Retention(0, 2), all));
        assertEquals(List.of(nightly(LocalDate.of(2026, 3, 9)), nightly(LocalDate.of(2026, 7, 4)),
                nightly(LocalDate.of(2026, 12, 1)), nightly(LocalDate.of(2026, 12, 20))), kept(new Retention(2, 3), all));
    }

    @Test
    void theLastMinuteOfAYearAndTheFirstOfTheNextAreTwoDaysAndTwoMonths() {
        SnapshotName oldYear = at("2026-12-31T23:59", SnapshotReason.NIGHTLY);
        SnapshotName newYear = at("2027-01-01T00:00", SnapshotReason.NIGHTLY);
        SnapshotName earlier = at("2026-12-31T03:00", SnapshotReason.NIGHTLY);
        SnapshotName november = at("2026-11-30T23:59", SnapshotReason.NIGHTLY);
        List<SnapshotName> all = List.of(november, earlier, oldYear, newYear);
        assertEquals(List.of(oldYear, newYear), kept(new Retention(2, 0), all));
        assertEquals(List.of(oldYear, newYear), kept(new Retention(0, 2), all));
        assertEquals(List.of(newYear), kept(new Retention(1, 1), all));
        assertEquals(List.of(november, oldYear, newYear), kept(new Retention(1, 3), all));
        assertEquals(List.of(november, oldYear, newYear), kept(new Retention(3, 0), all));
    }

    @Test
    void aLeapDayIsTheLastOfItsFebruary() {
        List<SnapshotName> all = List.of(nightly(LocalDate.of(2028, 2, 28)), nightly(LocalDate.of(2028, 2, 29)),
                nightly(LocalDate.of(2028, 3, 1)));
        assertEquals(List.of(nightly(LocalDate.of(2028, 2, 29)), nightly(LocalDate.of(2028, 3, 1))),
                kept(new Retention(0, 2), all));
    }

    @Test
    void zeroAndZeroKeepOnlyTheNewest() {
        SnapshotName newest = new SnapshotName(LocalDateTime.parse("2026-12-08T03:00"), 3, SnapshotReason.NIGHTLY);
        List<SnapshotName> all = List.of(nightly(LocalDate.of(2026, 12, 7)), nightly(LocalDate.of(2026, 12, 8)),
                new SnapshotName(LocalDateTime.parse("2026-12-08T03:00"), 2, SnapshotReason.NIGHTLY), newest,
                nightly(LocalDate.of(2025, 1, 1)));
        assertEquals(List.of(newest), kept(new Retention(0, 0), all));
        assertEquals(List.of(), new Retention(0, 0).expired(List.of(newest)));
        assertEquals(List.of(), new Retention(0, 0).expired(List.of()));
        assertEquals(List.of(), DEFAULT.expired(List.of()));
    }

    /**
     * Any mix of names, reasons and limits: only nightly ones go, the same ones as when the others are not
     * there, the newest nightly stays, and a second run finds nothing more.
     */
    @Test
    void whateverTheNamesOnlyNightlyOnesGoTheNewestNightlyIsKeptAndTheRuleIsStable() {
        Random random = new Random(21);
        LocalDateTime start = LocalDateTime.of(2025, 1, 1, 0, 0);
        for (int round = 0; round < 300; round++) {
            Set<SnapshotName> all = new HashSet<>();
            int count = 1 + random.nextInt(60);
            for (int i = 0; i < count; i++) {
                all.add(new SnapshotName(start.plusMinutes(random.nextInt(60 * 24 * 500) / 480 * 480L),
                        1 + random.nextInt(3), SnapshotReason.values()[random.nextInt(SnapshotReason.values().length)]));
            }
            Retention rule = new Retention(random.nextInt(6), random.nextInt(6));
            List<SnapshotName> expired = rule.expired(all);
            List<SnapshotName> kept = kept(rule, List.copyOf(all));
            List<SnapshotName> nightly = nightlyOnly(all);

            assertTrue(nightly.containsAll(expired));
            assertEquals(rule.expired(nightly), expired);
            if (!nightly.isEmpty()) {
                assertFalse(expired.contains(new TreeSet<>(nightly).last()));
            }
            assertTrue(nightlyOnly(kept).size() <= rule.keepDaily() + rule.keepMonthly() + 1, kept::toString);
            assertEquals(List.of(), rule.expired(kept));
        }
    }

    @Test
    void aNegativeLimitIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new Retention(-1, 0));
        assertThrows(IllegalArgumentException.class, () -> new Retention(0, -1));
    }
}
