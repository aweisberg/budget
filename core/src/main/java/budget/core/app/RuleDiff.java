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

import budget.core.classify.Rule;
import budget.core.classify.RuleSpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.BiPredicate;

/**
 * Pairs the saved rules with the list of rules that is to replace them, so that as little as possible changes.
 * A saved rule and a new one are the same rule when they are the same in everything, and failing that when
 * they have the same conditions. Of those, the most that can stay where they are relative to each other do,
 * and the others move. What is left over between two rules that stay is paired in order, as a saved rule whose
 * conditions change; the rest is added or removed.
 */
final class RuleDiff {
    private RuleDiff() {}

    /** A rule of the new list: what it says and whether it is enabled. */
    record Want(RuleSpec spec, boolean enabled) {}

    /**
     * What becomes of a rule of the new list: {@code KEEP} a saved rule as it is, {@code MOVE} one that only
     * changes place, {@code ALTER} one that changes what it says and perhaps its place, {@code ADD} a new one.
     */
    enum Kind { KEEP, MOVE, ALTER, ADD }

    /** The saved rule that becomes the new one, null for {@link Kind#ADD}. */
    record Place(Rule rule, Kind kind) {}

    /** A place for each rule of the new list, in its order, and the saved rules that have none. */
    record Result(List<Place> places, List<Rule> removed) {}

    static Result of(List<Rule> have, List<Want> want) {
        int[] saved = new int[want.size()];
        boolean[] taken = new boolean[have.size()];
        Arrays.fill(saved, -1);
        pair(have, want, saved, taken, (r, w) -> r.spec().equals(w.spec()) && r.enabled() == w.enabled());
        boolean[] same = new boolean[want.size()];
        for (int j = 0; j < want.size(); j++) {
            same[j] = saved[j] >= 0;
        }
        pair(have, want, saved, taken, (r, w) -> r.spec().conditions().equals(w.spec().conditions()));
        boolean[] stays = staying(saved);
        Place[] places = new Place[want.size()];
        int fromHave = 0;
        int fromWant = 0;
        for (int j = 0; j <= want.size(); j++) {
            if (j < want.size() && !stays[j]) {
                continue;
            }
            // From the rule that stayed before to this one, or to the end: pair the leftovers in order.
            int toHave = j < want.size() ? saved[j] : have.size();
            int i = fromHave;
            for (int w = fromWant; w < j; w++) {
                if (saved[w] >= 0) {
                    places[w] = new Place(have.get(saved[w]), same[w] ? Kind.MOVE : Kind.ALTER);
                    continue;
                }
                while (i < toHave && taken[i]) {
                    i++;
                }
                if (i < toHave) {
                    taken[i] = true;
                    places[w] = new Place(have.get(i), Kind.ALTER);
                } else {
                    places[w] = new Place(null, Kind.ADD);
                }
            }
            if (j < want.size()) {
                places[j] = new Place(have.get(saved[j]), same[j] ? Kind.KEEP : Kind.ALTER);
            }
            fromHave = toHave + 1;
            fromWant = j + 1;
        }
        List<Rule> removed = new ArrayList<>();
        for (int i = 0; i < have.size(); i++) {
            if (!taken[i]) {
                removed.add(have.get(i));
            }
        }
        return new Result(List.of(places), removed);
    }

    /** Gives each new rule that has no saved one yet the first saved rule not yet taken that is alike. */
    private static void pair(List<Rule> have, List<Want> want, int[] saved, boolean[] taken,
            BiPredicate<Rule, Want> alike) {
        for (int j = 0; j < want.size(); j++) {
            for (int i = 0; i < have.size() && saved[j] < 0; i++) {
                if (!taken[i] && alike.test(have.get(i), want.get(j))) {
                    saved[j] = i;
                    taken[i] = true;
                }
            }
        }
    }

    /**
     * Which of the paired rules stay: a longest run of them whose saved places rise with their new ones.
     * {@code saved[j]} is the saved place of new rule j, or -1.
     */
    private static boolean[] staying(int[] saved) {
        int[] length = new int[saved.length];
        int[] before = new int[saved.length];
        int last = -1;
        for (int j = 0; j < saved.length; j++) {
            if (saved[j] < 0) {
                continue;
            }
            length[j] = 1;
            before[j] = -1;
            for (int k = 0; k < j; k++) {
                if (saved[k] >= 0 && saved[k] < saved[j] && length[k] + 1 > length[j]) {
                    length[j] = length[k] + 1;
                    before[j] = k;
                }
            }
            if (last < 0 || length[j] > length[last]) {
                last = j;
            }
        }
        boolean[] stays = new boolean[saved.length];
        for (int j = last; j >= 0; j = before[j]) {
            stays[j] = true;
        }
        return stays;
    }
}
