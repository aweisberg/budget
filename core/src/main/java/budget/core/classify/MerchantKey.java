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

import budget.core.classify.Condition.TextMatch;
import budget.core.classify.Condition.TextOp;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * What a transaction is told apart by when a rule is suggested for it (03 §7), on the patterns screen and in
 * the rule form alike. The one suggestion is {@code description contains <key>}, in any account, naming the
 * merchant {@code name}.
 *
 * <p>{@code name} is the first words of the description as the normaliser cleans it, so without a payment
 * processor's tag: as many as it takes to hold four letters, since a shorter text is part of too many other
 * descriptions. Digits and punctuation are no letters. A {@code *} ends the name as a space does, once there
 * are four letters before it: {@code LARKWAY*RIDE} is {@code Larkway}, {@code ZO *PEBBLEWORK VEND} is
 * {@code Zo *Pebblework}. The name neither begins nor ends with punctuation, and a text with fewer than four
 * letters is its own name.
 *
 * <p>{@code key} is those words as the description itself has them, in lower case: a rule compares the
 * description as the file gave it, where there may be more than one space between two words, so the key of
 * {@code THE  QUILLFEATHER INN} has both. The suggestion therefore always matches the transaction it was made
 * from.
 */
public record MerchantKey(String key, String name) {
    private static final int LETTERS = 4;
    private static final Pattern EDGE_PUNCTUATION = Pattern.compile("^[^\\p{L}\\p{N}]+|[^\\p{L}\\p{N}]+$");

    /** None for a description without text. */
    public static Optional<MerchantKey> of(String description, MerchantNormalizer normalizer) {
        List<String> words = List.of(trimmed(start(normalizer.normalize(description).strip())).split(" "));
        String given = description.toLowerCase(Locale.ROOT);
        // Every word is in the description, since the normaliser only takes text away: fewer words are a
        // key only where lower case is not the same in both.
        for (int n = words.size(); n > 0 && !words.getFirst().isEmpty(); n--) {
            String name = trimmed(String.join(" ", words.subList(0, n)));
            Matcher there = Pattern.compile(List.of(name.toLowerCase(Locale.ROOT).split(" ")).stream()
                    .map(Pattern::quote).collect(Collectors.joining("\\s+"))).matcher(given);
            if (there.find()) {
                return Optional.of(new MerchantKey(there.group(), name));
            }
        }
        return Optional.empty();
    }

    /** The text up to the first space or star that has four letters before it; all of it without one. */
    private static String start(String cleaned) {
        int letters = 0;
        for (int i = 0; i < cleaned.length(); ) {
            int c = cleaned.codePointAt(i);
            if (letters >= LETTERS && (c == ' ' || c == '*')) {
                return cleaned.substring(0, i);
            }
            letters += Character.isLetter(c) ? 1 : 0;
            i += Character.charCount(c);
        }
        return cleaned;
    }

    /** Without the punctuation it begins and ends with, unless it is nothing else. */
    private static String trimmed(String words) {
        String trimmed = EDGE_PUNCTUATION.matcher(words).replaceAll("");
        return trimmed.isEmpty() ? words : trimmed;
    }

    /** The condition of the suggested rule. */
    public Condition condition() {
        return new TextMatch(Field.DESCRIPTION, TextOp.CONTAINS, key);
    }
}
