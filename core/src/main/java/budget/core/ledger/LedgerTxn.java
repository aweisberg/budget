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

import budget.core.ingest.Status;
import budget.core.model.TxnKey;
import java.time.LocalDate;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** One transaction of an account's ledger (02 §3, §4). Its total is {@code amountCents × count}. */
public record LedgerTxn(
        TxnKey key,
        String accountId,
        Status status,
        LocalDate date,
        long amountCents,
        int count,
        String description,
        String merchantHint,
        Map<String, String> attrs,
        String newestFileRef,
        int seq,
        List<Source> sources) {
    public LedgerTxn {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(date, "date");
        Objects.requireNonNull(description, "description");
        Objects.requireNonNull(merchantHint, "merchantHint");
        Objects.requireNonNull(newestFileRef, "newestFileRef");
        attrs = Collections.unmodifiableMap(new LinkedHashMap<>(attrs));
        sources = List.copyOf(sources);
        if (count < 1) {
            throw new IllegalArgumentException("count must be positive");
        }
    }

    /** The same transaction with other sources: what {@link LedgerDiff} compares. */
    public LedgerTxn withSources(List<Source> other) {
        return new LedgerTxn(key, accountId, status, date, amountCents, count, description, merchantHint, attrs,
                newestFileRef, seq, other);
    }
}
