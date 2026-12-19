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

import java.util.Objects;

/**
 * A {@code txn_override} row without its id, as the table holds it. {@code excludedId} is the reason the
 * decision excludes the transaction for. A version may also give a reason as its category:
 * {@link budget.core.classify.Reasons#read} reads either. {@code spreadMonths} is over how many
 * months the transaction counts (03 §3), null when it is not spread.
 */
public record OverrideVersion(
        String txnKey,
        long changeId,
        Long prevId,
        Long categoryId,
        Long excludedId,
        String merchant,
        String note,
        int hiddenCount,
        Integer spreadMonths) {
    public OverrideVersion {
        Objects.requireNonNull(txnKey, "txnKey");
    }
}
