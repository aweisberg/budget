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

package budget.core.app;

import static org.junit.jupiter.api.Assertions.assertEquals;

import budget.core.app.RuleService.Found;
import budget.core.classify.Patterns;
import budget.core.classify.Patterns.Member;
import budget.core.store.Txns;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The patterns of the committed samples (03 §7). Messages carry counts only, never rows. */
class SamplesPatternsTest {
    @TempDir
    static Path home;
    static Pipeline p;
    static List<Found> patterns;

    @BeforeAll
    static void open() {
        p = SamplesHome.imported(home);
        patterns = p.rules.patterns();
    }

    @AfterAll
    static void close() {
        p.close();
    }

    private static Set<String> keys(List<Member> members) {
        return new HashSet<>(members.stream().map(Member::key).toList());
    }

    @Test
    void everyUncategorisedTransactionOfEveryAccountIsInExactlyOnePatternAndTheOneThatSpentMostIsFirst() {
        List<Member> inPatterns = patterns.stream().flatMap(f -> f.pattern().members().stream()).toList();
        assertEquals(inPatterns.size(), keys(inPatterns).size(), "one of them twice");
        assertEquals(new HashSet<>(p.db.read(sql -> p.txns.shown(sql, Txns.Filter.uncategorized(null))).stream()
                .map(s -> s.txn().key()).toList()), keys(inPatterns));
        List<Long> totals = patterns.stream().map(f -> f.pattern().totalCents()).toList();
        assertEquals(totals.stream().sorted().toList(), totals);
        assertEquals(List.of(), patterns.stream().filter(f -> f.accounts().isEmpty()).toList());
    }

    /**
     * The rule suggested for a pattern catches every transaction of the pattern. It catches those of other
     * patterns too where their description has its key further on; those are counted here, not hidden: the
     * preview of the rule shows them before it is saved.
     */
    @Test
    void theRuleSuggestedForAPatternCatchesItsTransactionsAndSometimesThoseOfOtherPatterns() {
        for (Found f : patterns) {
            String key = f.pattern().text();
            assertEquals(List.of(), f.pattern().members().stream()
                    .filter(m -> !m.description().toLowerCase(Locale.ROOT).contains(key)).map(Member::key).toList(),
                    "a rule misses its own");
        }
        Patterns.Wider wider = Patterns.wider(patterns.stream().map(Found::pattern).toList());
        assertEquals("2718 transactions, 627 patterns, 368 of one, 103 of more than one account, "
                + "0 with a suggested category, 84 wider by 1879",
                patterns.stream().mapToInt(f -> f.pattern().count()).sum() + " transactions, " + patterns.size()
                        + " patterns, " + patterns.stream().filter(f -> f.pattern().count() == 1).count() + " of one, "
                        + patterns.stream().filter(f -> f.accounts().size() > 1).count() + " of more than one account, "
                        + patterns.stream().filter(f -> f.suggested() != null).count()
                        + " with a suggested category, " + wider.keys() + " wider by " + wider.transactions());
    }
}
