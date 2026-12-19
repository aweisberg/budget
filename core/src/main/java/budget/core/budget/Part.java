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

package budget.core.budget;

import java.time.LocalDate;
import java.time.YearMonth;

/**
 * A part of a transaction that is spread over months (03 §3), as the view {@code allocation} has it:
 * {@code part} of {@code parts}, counted from 0, the date it counts on and what it comes to in signed cents.
 */
public record Part(int part, int parts, LocalDate date, long cents) {
    public YearMonth month() {
        return YearMonth.from(date);
    }
}
