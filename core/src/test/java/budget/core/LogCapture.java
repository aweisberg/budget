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

package budget.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

/** What the loggers of some classes write while it is open: each line as its message, in order, and what was thrown. */
public final class LogCapture extends Handler implements AutoCloseable {
    private final List<Logger> loggers;
    private final List<LogRecord> records = new ArrayList<>();

    private LogCapture(List<Logger> loggers) {
        this.loggers = loggers;
        loggers.forEach(logger -> logger.addHandler(this));
    }

    /** Of the loggers named for {@code classes}, as the core's classes name theirs. */
    public static LogCapture of(Class<?>... classes) {
        return new LogCapture(List.of(classes).stream().map(c -> Logger.getLogger(c.getName())).toList());
    }

    public List<String> lines() {
        return lines(r -> true);
    }

    /** The lines logged as warnings. */
    public List<String> warnings() {
        return lines(r -> r.getLevel() == Level.WARNING);
    }

    /** The lines that are not warnings: what is logged when nothing is wrong. */
    public List<String> routine() {
        return lines(r -> r.getLevel() != Level.WARNING);
    }

    /** The throwables the lines were logged with, in order: a failure is logged as what was thrown (06 §5). */
    public synchronized List<Throwable> thrown() {
        return records.stream().map(LogRecord::getThrown).filter(Objects::nonNull).toList();
    }

    private synchronized List<String> lines(Predicate<LogRecord> which) {
        return records.stream().filter(which).map(r -> new SimpleFormatter().formatMessage(r)).toList();
    }

    @Override
    public synchronized void publish(LogRecord record) {
        records.add(record);
    }

    @Override
    public void flush() {}

    @Override
    public void close() {
        loggers.forEach(logger -> logger.removeHandler(this));
    }
}
