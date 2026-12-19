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

import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The file name of a snapshot in {@code backups/}: {@code budget-<yyyymmdd-hhmm>-<reason>.sqlite3}, the minute
 * being local time. A later snapshot of the same minute, whatever its reason, ends {@code -<reason>-<n>.sqlite3}
 * with n from 2. A name that is not spelled exactly as {@link #fileName} writes it is not a snapshot's.
 */
public record SnapshotName(LocalDateTime minute, int sequence, SnapshotReason reason)
        implements Comparable<SnapshotName> {
    private static final DateTimeFormatter MINUTE =
            DateTimeFormatter.ofPattern("uuuuMMdd-HHmm").withResolverStyle(ResolverStyle.STRICT);
    private static final Pattern NAME = Pattern.compile("budget-(\\d{8}-\\d{4})-([a-z]+)(?:-(\\d{1,9}))?\\.sqlite3");
    private static final Comparator<SnapshotName> OLDEST_FIRST =
            Comparator.comparing(SnapshotName::minute).thenComparingInt(SnapshotName::sequence)
                    .thenComparing(SnapshotName::reason);

    public SnapshotName {
        if (!minute.equals(minute.truncatedTo(ChronoUnit.MINUTES)) || minute.getYear() < 1000
                || minute.getYear() > 9999) {
            throw new IllegalArgumentException("not a minute of a four-digit year: " + minute);
        }
        if (sequence < 1) {
            throw new IllegalArgumentException("sequence " + sequence);
        }
    }

    public String fileName() {
        return "budget-" + MINUTE.format(minute) + "-" + reason.text() + (sequence == 1 ? "" : "-" + sequence)
                + ".sqlite3";
    }

    public static Optional<SnapshotName> parse(String fileName) {
        Matcher m = NAME.matcher(fileName);
        if (!m.matches()) {
            return Optional.empty();
        }
        Optional<SnapshotReason> reason =
                Arrays.stream(SnapshotReason.values()).filter(r -> r.text().equals(m.group(2))).findFirst();
        if (reason.isEmpty()) {
            return Optional.empty();
        }
        try {
            SnapshotName name = new SnapshotName(LocalDateTime.parse(m.group(1), MINUTE),
                    m.group(3) == null ? 1 : Integer.parseInt(m.group(3)), reason.get());
            return name.fileName().equals(fileName) ? Optional.of(name) : Optional.empty();
        } catch (DateTimeException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /** Oldest first: by minute, then by the order taken within it. */
    @Override
    public int compareTo(SnapshotName other) {
        return OLDEST_FIRST.compare(this, other);
    }
}
