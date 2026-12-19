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

import budget.core.app.BackupFailed;
import budget.core.app.BackupService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;

/**
 * Runs the nightly backup (09 §6) on a thread of its own: at {@code backup.hour} local time every day, and a
 * minute after start when a night was missed, so a Mac that was off at the hour still gets its backup. A run
 * takes a snapshot only if the database has changed since the newest one.
 *
 * <p>The thread never waits longer than a minute before it reads the clock again, so a clock that jumped (the
 * machine slept, the zone changed) is noticed, and a night that was slept through is made up on waking.
 */
final class BackupScheduler {
    /** How the thread waits. Tests drive this instead of sleeping. */
    @FunctionalInterface
    interface Pause {
        void sleep(Duration time) throws InterruptedException;
    }

    static final Duration CATCH_UP_DELAY = Duration.ofMinutes(1);
    static final Duration LONGEST_WAIT = Duration.ofMinutes(1);

    private static final System.Logger LOG = System.getLogger(BackupScheduler.class.getName());

    private final BackupService backups;
    private final int hour;
    private final Clock clock;
    private final Pause pause;
    private final Thread thread = Thread.ofPlatform().daemon().name("budget-backup").unstarted(this::run);
    private final Object state = new Object();
    private boolean stopping;
    private boolean working;

    BackupScheduler(BackupService backups, int hour, Clock clock, Pause pause) {
        this.backups = backups;
        this.hour = hour;
        this.clock = clock;
        this.pause = pause;
    }

    void start() {
        thread.start();
    }

    /**
     * Asks the thread to end, without waiting for it. A wait ends at once; a snapshot that is being taken is
     * not interrupted: it finishes, and the thread ends after it.
     */
    void stop() {
        synchronized (state) {
            stopping = true;
            if (!working) {
                thread.interrupt();
            }
        }
    }

    /** Waits up to {@code grace} for the thread to end; true when it has. */
    boolean awaitEnd(Duration grace) {
        try {
            return thread.join(grace);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return !thread.isAlive();
        }
    }

    private void run() {
        Instant next = first();
        while (waitUntil(next) && begin()) {
            try {
                backups.nightly();
            } catch (BackupFailed e) {
                // The service has logged why. The next night is tried all the same.
            } catch (RuntimeException e) {
                LOG.log(System.Logger.Level.WARNING, "the nightly backup failed", e);
            } finally {
                end();
            }
            next = nextHour(clock.instant());
        }
    }

    /** The hour, or a minute from now if a night was missed and that comes first. */
    private Instant first() {
        Instant now = clock.instant();
        Instant atHour = nextHour(now);
        Instant soon = now.plus(CATCH_UP_DELAY);
        return soon.isBefore(atHour) && missedANight(now) ? soon : atHour;
    }

    /**
     * True when the oldest change that no snapshot holds was made before the clock last read the hour: that
     * hour should have saved it, and passed without the core running, or its run failed. Changes made since
     * then do not pay the night off. When every unsaved change was made since the hour they wait for the next.
     */
    private boolean missedANight(Instant now) {
        try {
            Instant lastHour = lastHour(now);
            return backups.unsavedSince().filter(changed -> changed.isBefore(lastHour)).isPresent();
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "cannot tell whether a night was missed", e);
            return false;
        }
    }

    /** The first time after {@code now} that the local clock reads the hour. */
    private Instant nextHour(Instant now) {
        LocalDate day = now.atZone(clock.getZone()).toLocalDate();
        while (!atHour(day).isAfter(now)) {
            day = day.plusDays(1);
        }
        return atHour(day);
    }

    /** The last time, {@code now} or before it, that the local clock read the hour. */
    private Instant lastHour(Instant now) {
        LocalDate day = now.atZone(clock.getZone()).toLocalDate();
        while (atHour(day).isAfter(now)) {
            day = day.minusDays(1);
        }
        return atHour(day);
    }

    private Instant atHour(LocalDate day) {
        return day.atTime(hour, 0).atZone(clock.getZone()).toInstant();
    }

    /** False when the thread is to end instead. */
    private boolean waitUntil(Instant when) {
        try {
            while (!stopping()) {
                Duration left = Duration.between(clock.instant(), when);
                if (!left.isPositive()) {
                    return true;
                }
                pause.sleep(left.compareTo(LONGEST_WAIT) < 0 ? left : LONGEST_WAIT);
            }
            return false;
        } catch (InterruptedException e) {
            return false;
        }
    }

    private boolean stopping() {
        synchronized (state) {
            return stopping;
        }
    }

    private boolean begin() {
        synchronized (state) {
            working = !stopping;
            return working;
        }
    }

    private void end() {
        synchronized (state) {
            working = false;
        }
    }
}
