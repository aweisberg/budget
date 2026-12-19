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

package budget.core.ingest;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/** What one format makes of one file (01 §1). A failed {@code ERROR} check leaves no observations. */
public record ParsedFile(
        String formatId,
        int parserVersion,
        List<RawRecord> records,
        List<Observation> observations,
        List<Check> checks,
        Map<String, String> fileFacts) {
    public ParsedFile {
        Objects.requireNonNull(formatId, "formatId");
        records = List.copyOf(records);
        observations = List.copyOf(observations);
        checks = List.copyOf(checks);
        fileFacts = Copies.ordered(fileFacts);
        if (!observations.isEmpty() && checks.stream().anyMatch(c -> !c.passed() && c.severity() == Severity.ERROR)) {
            throw new IllegalArgumentException("a file with a failed ERROR check has no observations");
        }
    }
}
