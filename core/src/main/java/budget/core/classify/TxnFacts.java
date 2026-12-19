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

package budget.core.classify;

import java.util.Objects;

/**
 * What classifying reads of a transaction. A rule tests the three texts (03 §2.1), which are the source's as
 * the file gave them, never the normaliser's output. {@code amountCents}, the signed amount of one copy, says
 * whether a transaction no rule decides is money in.
 */
public record TxnFacts(String description, String merchantHint, String accountId, long amountCents) {
    public TxnFacts {
        Objects.requireNonNull(description, "description");
        Objects.requireNonNull(merchantHint, "merchantHint");
        Objects.requireNonNull(accountId, "accountId");
    }
}
