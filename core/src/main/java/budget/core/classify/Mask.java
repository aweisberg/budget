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

import java.util.regex.Pattern;

/**
 * What a statement text is before it leaves the machine (06 §6): every run of letters and digits that holds a
 * digit is {@code #} (an account, a reference, a transaction id, a phone or store number), and nothing else is
 * changed: names stay. Punctuation and spaces end a run, so {@code A12BC} goes whole and
 * {@code 7-ELEVEN 00123} is {@code #-ELEVEN #}. Masking a masked text changes nothing.
 */
public final class Mask {
    /** What stands for a run that held a digit. */
    public static final String DIGITS = "#";

    private static final Pattern WITH_DIGIT = Pattern.compile("[\\p{L}\\p{N}]*\\p{N}[\\p{L}\\p{N}]*");
    private static final Pattern DIGIT = Pattern.compile("\\p{N}");

    private Mask() {}

    /** The text masked. */
    public static String of(String text) {
        return WITH_DIGIT.matcher(text).replaceAll(DIGITS);
    }

    /** Whether the text holds a digit, which no masked text does. */
    public static boolean holdsDigit(String text) {
        return DIGIT.matcher(text).find();
    }

    /** Whether the text holds the mark, which stands for text that is not there. */
    public static boolean holdsMark(String text) {
        return text.contains(DIGITS);
    }
}
