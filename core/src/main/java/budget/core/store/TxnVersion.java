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

package budget.core.store;

import budget.core.ingest.Status;
import budget.core.model.TxnOp;
import java.time.LocalDate;
import java.util.Map;
import java.util.Objects;

/** A {@code txn} row without its id: one version of one transaction (02 §4.1). */
public record TxnVersion(
        String key,
        long changeId,
        TxnOp op,
        Long prevId,
        String accountId,
        Status status,
        LocalDate date,
        long amountCents,
        int count,
        String description,
        String merchantHint,
        String attrsJson) {
    public TxnVersion {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(op, "op");
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(date, "date");
        Objects.requireNonNull(description, "description");
        Objects.requireNonNull(merchantHint, "merchantHint");
        Objects.requireNonNull(attrsJson, "attrsJson");
    }

    /** What the source says of the transaction besides its columns, by name, in the source's order. */
    public Map<String, String> attrs() {
        return Json.texts(attrsJson);
    }
}
