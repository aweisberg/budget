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

import budget.core.model.ChangeKind;
import java.time.Instant;

/** A {@code change_log} row. {@code detailJson} is stored and returned as text. */
public record ChangeEntry(long id, Instant at, ChangeKind kind, Long fileId, String detailJson) {
    /** The name under which the detail of a part has the id of the change it is a part of. */
    static final String PARENT = "parent";

    /** What the row says, as its kind holds it. */
    public ChangeDetail detail() {
        return ChangeDetail.read(kind, detailJson);
    }

    /** {@link #detail()} of a row known to be of the kind that holds a {@code type}. */
    public <D extends ChangeDetail> D detail(Class<D> type) {
        return type.cast(detail());
    }

    /** The change this row is a part of, or -1 when it is a change by itself. */
    public long parent() {
        return Json.tree(detailJson).path(PARENT).asLong(-1);
    }
}
