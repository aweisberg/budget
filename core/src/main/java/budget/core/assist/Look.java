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

package budget.core.assist;

import budget.core.classify.Mask;

/**
 * What an answer asks to see before it decides (03 §7.1): the transactions of the last {@code months} months
 * whose description or merchant text holds {@code text}. It is as the answer said it; {@code months} is null
 * where that was no whole number.
 */
public record Look(String text, Integer months) {
    /** As many looks as one answer may ask for; of more, the first are made. */
    public static final int MOST = 5;
    /** As many times as one job is asked again because its answer looks. */
    public static final int ROUNDS = 3;
    /** As many transactions as one look shows, the newest. */
    public static final int SHOWN = 50;
    public static final int MOST_MONTHS = 120;

    /** Why the look cannot be made, null when it can. */
    public String trouble() {
        if (text.isBlank()) {
            return "There is no text to look for.";
        }
        if (Mask.holdsMark(text)) {
            return "A text with " + Mask.DIGITS + " finds nothing: it stands for digits you cannot see, and the "
                    + "real text has something else there.";
        }
        if (months == null || months < 1 || months > MOST_MONTHS) {
            return "months is from 1 to " + MOST_MONTHS + ".";
        }
        return null;
    }
}
