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

/**
 * One change that may come to several rows of a settings table, such as a budget for a range of months
 * (03 §4.2): the first edit appended is the change, logged as it would be by itself, and every edit after it
 * is a part of that row (04 §3, {@link ChangeLog#under}). A change of one edit is that one row and nothing
 * more. Made for one change and dropped.
 */
final class OneChange {
    private ChangeLog log;
    private boolean begun;

    OneChange(ChangeLog log) {
        this.log = log;
    }

    void append(Sql sql, ChangeDetail detail) {
        long id = log.append(sql, detail);
        if (!begun) {
            begun = true;
            log = log.partsOf(id);
        }
    }
}
