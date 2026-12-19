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

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

/** Every log line written while it is open, as {@code <message>}, with the exception's text if there is one. */
final class LogCapture extends Handler implements AutoCloseable {
    private final List<String> lines = new ArrayList<>();

    LogCapture() {
        Logger.getLogger("").addHandler(this);
    }

    synchronized List<String> lines() {
        return List.copyOf(lines);
    }

    /** The lines that contain {@code text}. */
    List<String> lines(String text) {
        return lines().stream().filter(l -> l.contains(text)).toList();
    }

    /**
     * The lines that contain {@code text}, once there are {@code count} of them or five seconds have passed: a
     * request's line is written after its answer was sent, so the client may be ahead of it.
     */
    List<String> awaited(String text, int count) {
        long giveUp = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (lines(text).size() < count && System.nanoTime() < giveUp) {
            Thread.onSpinWait();
        }
        return lines(text);
    }

    @Override
    public synchronized void publish(LogRecord r) {
        lines.add(new SimpleFormatter().formatMessage(r) + (r.getThrown() == null ? "" : " " + r.getThrown()));
    }

    @Override
    public void flush() {}

    @Override
    public void close() {
        Logger.getLogger("").removeHandler(this);
    }
}
