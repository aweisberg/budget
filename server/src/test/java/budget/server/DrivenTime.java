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

package budget.server;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;

/**
 * A clock that only the waiting of the thread under test moves: each pause advances it by the time asked
 * for, at once, up to a limit; there the thread is held until the test raises the limit. Nothing sleeps.
 */
final class DrivenTime extends Clock implements BackupScheduler.Pause {
    private static final long TEST_TIMEOUT_MILLIS = 20_000;

    private final ZoneId zone;
    private Instant now;
    private Instant limit;
    private boolean held;

    DrivenTime(Instant start, ZoneId zone) {
        this.zone = zone;
        this.now = start;
        this.limit = start;
    }

    @Override
    public synchronized void sleep(Duration time) throws InterruptedException {
        Instant wake = now.plus(time);
        while (wake.isAfter(limit)) {
            now = limit;
            held = true;
            notifyAll();
            wait();
        }
        if (wake.isAfter(now)) {
            now = wake;
        }
    }

    /** Lets time run to {@code until} without waiting for the thread to get there. */
    synchronized void release(Instant until) {
        if (until.isBefore(limit)) {
            throw new IllegalArgumentException("time does not run backwards");
        }
        limit = until;
        held = false;
        notifyAll();
    }

    /** The clock reads {@code later} from now on, as after the machine slept: no waiting led there. */
    synchronized void jumpTo(Instant later) {
        release(later);
        now = later;
    }

    /** Lets time run to {@code until} and returns when the thread is waiting there for more. */
    synchronized void runTo(Instant until) throws InterruptedException {
        release(until);
        long giveUp = System.nanoTime() + TEST_TIMEOUT_MILLIS * 1_000_000;
        while (!held) {
            long left = (giveUp - System.nanoTime()) / 1_000_000;
            if (left <= 0) {
                throw new IllegalStateException("the thread did not come to wait at " + until);
            }
            wait(left);
        }
    }

    void run(Duration time) throws InterruptedException {
        runTo(limit().plus(time));
    }

    private synchronized Instant limit() {
        return limit;
    }

    @Override
    public synchronized Instant instant() {
        return now;
    }

    @Override
    public ZoneId getZone() {
        return zone;
    }

    @Override
    public Clock withZone(ZoneId other) {
        throw new UnsupportedOperationException();
    }
}
