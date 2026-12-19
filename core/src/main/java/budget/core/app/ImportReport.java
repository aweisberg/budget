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

import budget.core.ingest.Check;
import budget.core.store.Channel;
import budget.core.store.Json;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * What one import did (02 §7). Stored as {@code report_json} on the state row it settled. Sections that do
 * not apply to the outcome are null: no format for {@code unrecognized}, no ledger unless {@code accepted}.
 * Holds no row text other than check messages.
 */
public record ImportReport(
        FileInfo file,
        Outcome outcome,
        FormatInfo format,
        AccountInfo account,
        Dates dates,
        Rows rows,
        Ledger ledger,
        List<Check> checks) {

    public enum Outcome {
        ACCEPTED,
        DUPLICATE,
        FAILED,
        UNRECOGNIZED,
        NEEDS_ACCOUNT
    }

    /** {@code sha256} is the first 16 hex characters. */
    public record FileInfo(long id, String originalName, long sizeBytes, String sha256, Instant receivedAt,
            Channel channel) {}

    public record FormatInfo(String id, int parserVersion) {}

    public record AccountInfo(String id, String name) {}

    /** First and last date of any observation in the file. */
    public record Dates(LocalDate first, LocalDate last) {}

    /** {@code total} counts transaction and void rows; summary lines are not rows. */
    public record Rows(int total, int posted, int pending, int voided) {}

    /** Counted in copies: a row that raises a count from 2 to 3 is one charge added. */
    public record Ledger(int chargesAdded, int chargesKnown, int pendingReplaced, int chargesSuperseded) {}

    public ImportReport {
        Objects.requireNonNull(file, "file");
        Objects.requireNonNull(outcome, "outcome");
        checks = checks.stream().sorted(Comparator.comparing(Check::passed)).toList();
    }

    /** The same report as returned for a second offer of the same bytes. */
    public ImportReport asDuplicate() {
        return new ImportReport(file, Outcome.DUPLICATE, format, account, dates, rows, ledger, checks);
    }

    public String toJson() {
        return Json.write(this);
    }

    public static ImportReport fromJson(String json) {
        return Json.read(json, ImportReport.class);
    }
}
