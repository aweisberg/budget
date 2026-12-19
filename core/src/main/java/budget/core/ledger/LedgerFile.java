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

package budget.core.ledger;

import budget.core.ingest.Observation;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** One accepted file as the reconciler sees it. {@code observations} are in chronological order. */
public record LedgerFile(String ref, String sha256, Instant receivedAt, List<Observation> observations) {
    public LedgerFile {
        Objects.requireNonNull(ref, "ref");
        Objects.requireNonNull(sha256, "sha256");
        Objects.requireNonNull(receivedAt, "receivedAt");
        observations = List.copyOf(observations);
    }
}
