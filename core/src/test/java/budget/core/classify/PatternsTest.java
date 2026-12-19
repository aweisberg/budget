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

import static org.junit.jupiter.api.Assertions.assertEquals;

import budget.core.classify.Patterns.Member;
import budget.core.classify.Patterns.Pattern;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Every example is invented. */
class PatternsTest {
    private static final MerchantNormalizer NORMALIZER = new MerchantNormalizer();

    /** A member of the given key, ISO date and cents, one copy unless the key ends in {@code x2}. */
    static Member member(String key, String date, long cents, String description, String accountId) {
        return new Member(key, LocalDate.parse(date), key.endsWith("x2") ? 2 : 1, cents, accountId, description);
    }

    static Member member(String key, String date, long cents, String description) {
        return member(key, date, cents, description, "checking");
    }

    static List<Pattern> patterns(Member... members) {
        return Patterns.of(List.of(members), NORMALIZER);
    }

    private static List<String> keys(Pattern p) {
        return p.members().stream().map(Member::key).toList();
    }

    @Test
    void transactionsWithTheSameKeyAreOnePatternWhateverTheirAccountAndTheOneThatSpentMostIsFirst() {
        List<Pattern> patterns = patterns(
                member("c", "2026-03-13", -1_100, "SQ *WILLOW KETTLE 0042 LARKSPUR OH", "card"),
                member("a", "2026-01-15", -1_250, "WILLOW KETTLE 0042 LARKSPUR OH", "card"),
                member("e", "2026-03-20", -90_000, "HARBOR PROPERTY DES:RENT ID:99812 INDN:Dana Example"),
                member("b", "2026-01-15", -700, "Mossy Oak Bakery #3318"),
                member("dx2", "2026-02-13", -900, "Willow Kettle #3318 LARKSPUR OH", "checking"),
                member("f", "2026-04-02", 400, "WILLOW KETTLE REFUND", "second card"));

        assertEquals(List.of(List.of("e"), List.of("a", "dx2", "c", "f"), List.of("b")),
                patterns.stream().map(PatternsTest::keys).toList());
        Pattern kettle = patterns.get(1);
        assertEquals(Optional.of(new MerchantKey("willow", "Willow")), kettle.key(), "named as its earliest member");
        assertEquals("willow", kettle.text());
        assertEquals(List.of(4, -1_250 - 2 * 900 - 1_100 + 400L), List.of(kettle.count(), kettle.totalCents()));
        assertEquals(List.of(LocalDate.parse("2026-01-15"), LocalDate.parse("2026-04-02")),
                List.of(kettle.first(), kettle.last()));
        assertEquals(List.of("card", "checking", "second card"), kettle.accountIds());
    }

    @Test
    void aRuleThatAlsoCatchesTransactionsOfOtherPatternsIsCountedWithHowManyItCatches() {
        List<Pattern> patterns = patterns(
                member("a", "2026-01-15", -100, "WILLOW KETTLE 12"),
                member("b", "2026-01-16", -100, "Willow Kettle 14"),
                member("c", "2026-01-17", -100, "MOSSY OAK AT WILLOW CREEK"),
                member("d", "2026-01-18", -100, "FERNWAY BOOKS, BY MOSSY AND WILLOW"),
                member("e", "2026-01-19", -100, "OH"));
        assertEquals(List.of("willow", "fernway", "mossy", "oh"), patterns.stream().map(Pattern::text).toList());
        // willow catches the two others that name it, mossy one, and oh nothing: no description has it apart.
        assertEquals(new Patterns.Wider(2, 3), Patterns.wider(patterns));
        assertEquals(new Patterns.Wider(0, 0), Patterns.wider(patterns.subList(0, 1)));
    }

    @Test
    void patternsOfTheSameTotalAreInTheOrderOfTheirKeys() {
        assertEquals(List.of("fernway", "mossy", "willow"), patterns(
                member("a", "2026-01-15", -100, "willow kettle 12"),
                member("b", "2026-01-15", -100, "MOSSY OAK 12"),
                member("c", "2026-01-15", -100, "Fernway 12")).stream().map(Pattern::text).toList());
    }

    @Test
    void transactionsWithNoTextAreAPatternWithoutAKeyAndNoTransactionsGiveNoPattern() {
        List<Pattern> patterns = patterns(member("a", "2026-01-15", -100, " "), member("b", "2026-01-16", -100, ""));
        assertEquals(List.of(List.of("a", "b")), patterns.stream().map(PatternsTest::keys).toList());
        assertEquals(Optional.empty(), patterns.getFirst().key());
        assertEquals("", patterns.getFirst().text());
        assertEquals(List.of(), patterns());
    }
}
