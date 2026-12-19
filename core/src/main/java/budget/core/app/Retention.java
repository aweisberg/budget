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

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BinaryOperator;
import java.util.function.Function;

/**
 * Which nightly snapshots a nightly run keeps (04 §4): the newest of each of the {@code keepDaily} most recent
 * days that have one, the newest of each of the {@code keepMonthly} most recent months that have one, and
 * always the newest of all. Days and months are those of the names, so local time.
 *
 * <p>Only nightly snapshots are in the rule. One of any other reason was taken just before something that
 * changes a lot, or because the user asked: it is never deleted, and it does not stand for its day or month.
 */
public record Retention(int keepDaily, int keepMonthly) {
    public Retention {
        if (keepDaily < 0 || keepMonthly < 0) {
            throw new IllegalArgumentException("keep " + keepDaily + " daily, " + keepMonthly + " monthly");
        }
    }

    /** True for the snapshots the rule decides about: the nightly ones. */
    public static boolean manages(SnapshotName snapshot) {
        return snapshot.reason() == SnapshotReason.NIGHTLY;
    }

    /** The snapshots to delete, oldest first. */
    public List<SnapshotName> expired(Collection<SnapshotName> snapshots) {
        List<SnapshotName> nightly = snapshots.stream().filter(Retention::manages).distinct().toList();
        Set<SnapshotName> keep = new HashSet<>();
        nightly.stream().max(SnapshotName::compareTo).ifPresent(keep::add);
        keep.addAll(newestOfEach(nightly, s -> s.minute().toLocalDate(), keepDaily));
        keep.addAll(newestOfEach(nightly, s -> YearMonth.from(s.minute()), keepMonthly));
        return nightly.stream().filter(s -> !keep.contains(s)).sorted().toList();
    }

    private static <P extends Comparable<? super P>> Collection<SnapshotName> newestOfEach(
            Collection<SnapshotName> snapshots, Function<SnapshotName, P> period, int periods) {
        NavigableMap<P, SnapshotName> newest = new TreeMap<>();
        for (SnapshotName s : snapshots) {
            newest.merge(period.apply(s), s, BinaryOperator.maxBy(SnapshotName::compareTo));
        }
        return newest.descendingMap().values().stream().limit(periods).toList();
    }
}
