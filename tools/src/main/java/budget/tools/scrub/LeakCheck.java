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

import budget.core.csv.CsvReader;
import budget.core.csv.CsvRecord;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * After writing: no input letter run of {@value InputRuns#MIN_LETTERS} or more (ignoring case) and
 * no input digit run of {@value InputRuns#MIN_DIGITS} or more appears as a run in the output, unless
 * the letter run is allow-listed or one of the layout's own words. Recomputed cells (derived columns
 * and the BofA summary amounts) are not checked: they are sums and ratios of the new amounts, so a
 * match there is chance.
 */
final class LeakCheck {
    private static final int BOFA_SUMMARY_AMOUNT = 2;

    private LeakCheck() {}

    /** Each output's layout is read from its own first line; an output no layout claims is checked in full. */
    static void check(List<ExportFile> outputs, InputRuns runs, AllowList allow) {
        for (ExportFile out : outputs) {
            List<CsvRecord> recs = CsvReader.read(out.bytes()).records();
            Layout layout = Parser.detect(recs);
            Set<String> own = layout == null ? Set.of() : layout.structuralWords();
            for (int i = 0; i < recs.size(); i++) {
                CsvRecord r = recs.get(i);
                for (int f = 0; f < r.fields().size(); f++) {
                    if (layout != null && recomputed(layout, i, f)) {
                        continue;
                    }
                    String problem = problem(r.fields().get(f).value(), runs, allow, own);
                    if (problem != null) {
                        String column = layout == null ? null : Parsed.column(layout, i, f);
                        throw ScrubException.selfCheck(out.name(), r.lineNo(), column, problem);
                    }
                }
            }
        }
    }

    static boolean recomputed(Layout layout, int index, int field) {
        if (layout.format() == Layout.Format.BOFA && index < Parsed.BOFA_HEADER) {
            return index >= 1 && index <= 4 && field == BOFA_SUMMARY_AMOUNT;
        }
        int firstRecordWithBalances = layout.format() == Layout.Format.BOFA ? Parsed.BOFA_META : 1;
        if (index < firstRecordWithBalances) {
            return false;
        }
        return field < layout.columns().size() && layout.columns().get(field).role() instanceof Role.Derived;
    }

    private static String problem(String value, InputRuns runs, AllowList allow, Set<String> own) {
        for (Runs.Run run : Runs.split(value)) {
            String text = run.text();
            if (run.kind() == Runs.Kind.LETTERS && run.length() >= InputRuns.MIN_LETTERS) {
                String lower = text.toLowerCase(Locale.ROOT);
                if (runs.letters().contains(lower) && !allow.containsIgnoringCase(text) && !own.contains(lower)) {
                    return "a letter run of the input appears in the output";
                }
            } else if (run.kind() == Runs.Kind.DIGITS && run.length() >= InputRuns.MIN_DIGITS
                    && runs.digits().contains(text)) {
                return "a digit run of the input appears in the output";
            }
        }
        return null;
    }
}
