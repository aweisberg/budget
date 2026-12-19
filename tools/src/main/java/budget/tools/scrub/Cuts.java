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

import java.time.LocalDate;
import java.util.List;

/**
 * Where one file's rows split into an early and a late cut that overlap, as two exports
 * taken at different times would. Positions count rows in chronological order: the early cut is
 * {@code [0, earlyEnd)}, the late cut {@code [lateStart, n)}.
 */
final class Cuts {
    private Cuts() {}

    record Cut(int lateStart, int earlyEnd) {}

    /**
     * True at position {@code k} (0 &lt; k &lt; n) when every row before it has an earlier date than every
     * row from it on: the boundary falls neither inside a day nor inside an identical-row group.
     */
    static boolean[] clean(List<LocalDate> dates) {
        int n = dates.size();
        boolean[] clean = new boolean[n + 1];
        LocalDate[] suffixMin = new LocalDate[n + 1];
        for (int k = n - 1; k >= 0; k--) {
            LocalDate d = dates.get(k);
            suffixMin[k] = suffixMin[k + 1] == null || d.isBefore(suffixMin[k + 1]) ? d : suffixMin[k + 1];
        }
        LocalDate prefixMax = null;
        for (int k = 1; k < n; k++) {
            LocalDate d = dates.get(k - 1);
            prefixMax = prefixMax == null || d.isAfter(prefixMax) ? d : prefixMax;
            clean[k] = prefixMax.isBefore(suffixMin[k]);
        }
        return clean;
    }

    /**
     * The late cut starts at the clean boundary nearest one third of the rows, the early cut ends at
     * the one nearest two thirds.
     *
     * @param dates the first date column of the file's rows, in chronological order; none null
     * @throws IllegalArgumentException when no two clean boundaries give two overlapping cuts
     */
    static Cut place(List<LocalDate> dates) {
        int n = dates.size();
        boolean[] clean = clean(dates);
        int lateStart = nearest(clean, Math.round(n / 3f), false);
        int earlyEnd = nearest(clean, Math.round(2 * n / 3f), true);
        if (lateStart < 0 || earlyEnd < 0 || lateStart >= earlyEnd) {
            throw new IllegalArgumentException("no clean boundaries give two overlapping cuts");
        }
        return new Cut(lateStart, earlyEnd);
    }

    /** The clean position nearest {@code target}; on a tie the later one if {@code later}; -1 if none. */
    private static int nearest(boolean[] clean, int target, boolean later) {
        int best = -1;
        for (int k = 0; k < clean.length; k++) {
            if (!clean[k]) {
                continue;
            }
            int dk = Math.abs(k - target);
            int db = best < 0 ? Integer.MAX_VALUE : Math.abs(best - target);
            if (dk < db || (dk == db && later)) {
                best = k;
            }
        }
        return best;
    }
}
