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

import budget.core.ingest.Identity;
import budget.core.ingest.Observation;
import budget.core.ingest.Status;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Builds invented ledger files for tests. Identity is {@code v1, date, description, amount}. */
final class TestFiles {
    static final LocalDate MARCH = LocalDate.of(2026, 3, 1);

    private TestFiles() {}

    static Observation posted(int day, String text, long cents, Map<String, String> attrs) {
        return obs(Status.POSTED, MARCH.plusDays(day - 1), text, cents, attrs);
    }

    static Observation posted(int day, String text, long cents) {
        return posted(day, text, cents, Map.of());
    }

    static Observation pending(int day, String text, long cents) {
        return obs(Status.PENDING, MARCH.plusDays(day - 1), text, cents, Map.of());
    }

    static Observation obs(Status status, LocalDate date, String text, long cents, Map<String, String> attrs) {
        return new Observation(0, status, date, cents, text, text, Identity.v1(date, text, cents), attrs);
    }

    /** A file received on the given March day; line numbers are assigned in order from 2. */
    static LedgerFile file(String ref, int receivedDay, Observation... observations) {
        List<Observation> numbered = new ArrayList<>();
        for (Observation o : observations) {
            numbered.add(new Observation(numbered.size() + 2, o.status(), o.date(), o.amountCents(), o.description(),
                    o.merchantHint(), o.identity(), o.attrs()));
        }
        Instant received = Instant.parse("2026-03-01T12:00:00Z").plusSeconds(86_400L * (receivedDay - 1));
        return new LedgerFile(ref, "sha-" + ref, received, numbered);
    }
}
