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

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class WhatIfMarksTest {
    private final WhatIfMarks marks = new WhatIfMarks();

    @Test
    void aNewOneHoldsNothingAndAToggleMarksThenUnmarks() {
        assertEquals(List.of(Set.of(), false), List.of(marks.keys(), marks.holds("a")));
        assertEquals(List.of(true, true, Set.of("a")), List.of(marks.toggle("a"), marks.holds("a"), marks.keys()));
        assertEquals(List.of(true, Set.of("a", "b")), List.of(marks.toggle("b"), marks.keys()));
        assertEquals(List.of(false, false, Set.of("b")), List.of(marks.toggle("a"), marks.holds("a"), marks.keys()));
    }

    @Test
    void theKeysAreAsTheyWereWhenAsked() {
        marks.toggle("a");
        Set<String> then = marks.keys();
        marks.toggle("b");
        marks.toggle("a");
        assertEquals(List.of(Set.of("a"), Set.of("b")), List.of(then, marks.keys()));
    }

    @Test
    void clearingTakesTheMarksOfThoseNamedAndSaysHowManyHadOne() {
        List.of("a", "b", "c").forEach(marks::toggle);
        assertEquals(List.of(2, Set.of("b")), List.of(marks.clear(List.of("a", "c", "never marked")), marks.keys()));
        assertEquals(List.of(0, Set.of("b")), List.of(marks.clear(List.of()), marks.keys()));
    }

    /**
     * Eight requests at once toggle one key. Every toggle says whether the key is marked now, so when none is
     * lost those that marked are as many as those that unmarked, or one more when the key ends marked. Two
     * that both mark an unmarked key leave that count two higher for good.
     */
    @Test
    void togglesThatRunAtTheSameTimeAreEachCounted() throws Exception {
        int requests = 8;
        int times = 20_000;
        CountDownLatch start = new CountDownLatch(1);
        AtomicLong markedLessUnmarked = new AtomicLong();
        try (ExecutorService pool = Executors.newFixedThreadPool(requests)) {
            List<Future<?>> running = new ArrayList<>();
            for (int n = 0; n < requests; n++) {
                running.add(pool.submit(() -> {
                    start.await();
                    long sum = 0;
                    for (int i = 0; i < times; i++) {
                        sum += marks.toggle("shared") ? 1 : -1;
                    }
                    markedLessUnmarked.addAndGet(sum);
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> f : running) {
                f.get();
            }
        }
        assertEquals(List.of(0L, Set.of()), List.of(markedLessUnmarked.get(), marks.keys()));
    }
}
