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

package budget.tools.scrub;

import java.util.ArrayList;
import java.util.List;

/** Splits text into maximal runs of Unicode letters, of Unicode digits, and of everything else. */
final class Runs {
    enum Kind { LETTERS, DIGITS, OTHER }

    record Run(Kind kind, String text) {
        int length() {
            return text.codePointCount(0, text.length());
        }
    }

    private Runs() {}

    static List<Run> split(String text) {
        List<Run> runs = new ArrayList<>();
        int i = 0;
        while (i < text.length()) {
            Kind kind = kind(text.codePointAt(i));
            int j = i;
            while (j < text.length() && kind(text.codePointAt(j)) == kind) {
                j += Character.charCount(text.codePointAt(j));
            }
            runs.add(new Run(kind, text.substring(i, j)));
            i = j;
        }
        return runs;
    }

    private static Kind kind(int cp) {
        if (Character.isLetter(cp)) {
            return Kind.LETTERS;
        }
        return Character.isDigit(cp) ? Kind.DIGITS : Kind.OTHER;
    }
}
