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

import budget.core.ingest.RecordKind;
import budget.core.ingest.Status;
import java.time.LocalDate;
import java.util.Objects;

/** A {@code raw_record} row without its ids. The observation columns are null unless {@code kind} is TXN. */
public record RawRow(
        int lineNo,
        RecordKind kind,
        String fieldsJson,
        Integer chronoIndex,
        Status status,
        LocalDate date,
        Long amountCents,
        String description,
        String merchantHint,
        String identity,
        String attrsJson) {
    public RawRow {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(fieldsJson, "fieldsJson");
    }
}
