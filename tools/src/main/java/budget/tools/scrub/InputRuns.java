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

import budget.core.csv.CsvField;
import budget.core.csv.CsvRecord;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Every letter run of at least {@link #MIN_LETTERS} (lower-cased) and every digit run of at least
 * {@link #MIN_DIGITS} in the whole input of a run: what generated values must avoid and what the
 * leak check looks for.
 */
record InputRuns(Set<String> letters, Set<String> digits) {
    static final int MIN_LETTERS = 4;
    static final int MIN_DIGITS = 5;

    InputRuns {
        letters = Set.copyOf(letters);
        digits = Set.copyOf(digits);
    }

    static InputRuns collect(List<Parsed> files) {
        Set<String> letters = new HashSet<>();
        Set<String> digits = new HashSet<>();
        for (Parsed p : files) {
            for (CsvRecord r : p.records()) {
                for (CsvField f : r.fields()) {
                    for (Runs.Run run : Runs.split(f.value())) {
                        if (run.kind() == Runs.Kind.LETTERS && run.length() >= MIN_LETTERS) {
                            letters.add(run.text().toLowerCase(Locale.ROOT));
                        } else if (run.kind() == Runs.Kind.DIGITS && run.length() >= MIN_DIGITS) {
                            digits.add(run.text());
                        }
                    }
                }
            }
        }
        return new InputRuns(letters, digits);
    }
}
