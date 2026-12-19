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

import java.util.List;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns a source's merchant text into a name for display (03 §2.2). Display only: rules never see its output, so
 * it can change without changing a category.
 *
 * <p>One pass applies the steps in this order:
 * <ol>
 *   <li>collapse runs of white space and trim;</li>
 *   <li>Bank of America ACH text: keep the part before {@code " DES:"};</li>
 *   <li>drop the Citi suffix {@code " null XXXXXXXXXXXX1234"};</li>
 *   <li>drop one leading tag of a payment processor, ignoring case: a name of {@link #PROCESSORS} and the
 *   {@code *} after it, with or without spaces round the star, or {@code SP} as a word of its own. Another
 *   name before a star is the merchant itself and stays;</li>
 *   <li>drop a trailing two-letter state: capitals, and one of the fifty states or DC;</li>
 *   <li>drop a trailing phone number: ten digits, alone or as 3-3-4 or 3-7, with or without a leading 1;</li>
 *   <li>drop a trailing store number, {@code #1234};</li>
 *   <li>turn text without a lower-case letter into Title Case, but for its acronyms: a word that has no
 *   vowel in it ({@code TKX}; {@code Y} counts as a vowel, so that {@code LYFT} is a name) and a word of
 *   {@link #ACRONYMS} keep their capitals.</li>
 * </ol>
 * State comes before phone and store number because that is the order they are stacked at the end of a
 * statement line. Passes repeat until one changes nothing, which is what makes normalising twice the same as
 * once. A step that would leave nothing is skipped, so text that is not blank never becomes empty, and no step
 * adds a character. Blank text is returned as it is. A clean mixed-case name, such as Robinhood's merchant,
 * meets none of the steps and passes through.
 */
public final class MerchantNormalizer {
    private static final Pattern SPACES = Pattern.compile("\\s+");
    private static final String ACH_DETAIL = " DES:";
    private static final Pattern CITI_SUFFIX = Pattern.compile(" null X{12}\\d{4}$");
    /** What a payment processor writes before a {@code *} and the merchant it took the payment for. */
    static final List<String> PROCESSORS = List.of(
            "SQ", "TST", "PY", "SP", "IN", "FH", "SPO", "TMS", "GDP", "CTLP", "PPY", "DNH", "WL", "SC");
    private static final Pattern PROCESSOR_TAG = Pattern.compile(
            "^(?:(?:" + String.join("|", PROCESSORS) + ") ?\\* ?|SP )", Pattern.CASE_INSENSITIVE);
    private static final Pattern STATE = Pattern.compile(" ([A-Z]{2})$");
    private static final Set<String> STATES = Set.of(
            "AL", "AK", "AZ", "AR", "CA", "CO", "CT", "DE", "DC", "FL", "GA", "HI", "ID", "IL", "IN", "IA", "KS",
            "KY", "LA", "ME", "MD", "MA", "MI", "MN", "MS", "MO", "MT", "NE", "NV", "NH", "NJ", "NM", "NY", "NC",
            "ND", "OH", "OK", "OR", "PA", "RI", "SC", "SD", "TN", "TX", "UT", "VT", "VA", "WA", "WV", "WI", "WY");
    private static final Pattern PHONE = Pattern.compile(" (?:1-?)?\\d{3}-?\\d{3}-?\\d{4}$");
    private static final Pattern STORE_NUMBER = Pattern.compile(" ?#\\d+$");
    /** The acronyms that have a vowel in them; one without needs no place here. */
    static final Set<String> ACRONYMS = Set.of("USA", "ATM", "IRS", "UPS", "AAA");
    private static final String VOWELS = "AEIOUY";

    private static final List<UnaryOperator<String>> STEPS = List.of(
            MerchantNormalizer::collapseSpaces,
            MerchantNormalizer::beforeAchDetail,
            s -> CITI_SUFFIX.matcher(s).replaceFirst(""),
            s -> PROCESSOR_TAG.matcher(s).replaceFirst(""),
            MerchantNormalizer::dropState,
            s -> PHONE.matcher(s).replaceFirst(""),
            s -> STORE_NUMBER.matcher(s).replaceFirst(""),
            MerchantNormalizer::titleCaseIfAllCaps);

    public String normalize(String text) {
        if (text.isBlank()) {
            return text;
        }
        String current = text;
        while (true) {
            String next = pass(current);
            if (next.equals(current)) {
                return current;
            }
            current = next;
        }
    }

    private static String pass(String text) {
        String s = text;
        for (UnaryOperator<String> step : STEPS) {
            String after = step.apply(s).strip();
            if (!after.isEmpty()) {
                s = after;
            }
        }
        return s;
    }

    private static String collapseSpaces(String s) {
        return SPACES.matcher(s).replaceAll(" ");
    }

    private static String beforeAchDetail(String s) {
        int at = s.indexOf(ACH_DETAIL);
        return at < 0 ? s : s.substring(0, at);
    }

    private static String dropState(String s) {
        Matcher m = STATE.matcher(s);
        return m.find() && STATES.contains(m.group(1)) ? s.substring(0, m.start()) : s;
    }

    private static String titleCaseIfAllCaps(String s) {
        if (s.codePoints().anyMatch(Character::isLowerCase) || s.codePoints().noneMatch(Character::isUpperCase)) {
            return s;
        }
        StringBuilder out = new StringBuilder(s.length());
        boolean inWord = false;
        for (int i = 0; i < s.length(); ) {
            int c = s.codePointAt(i);
            if (!inWord && Character.isLetter(c)) {
                int end = i;
                while (end < s.length() && Character.isLetter(s.codePointAt(end))) {
                    end += Character.charCount(s.codePointAt(end));
                }
                String word = s.substring(i, end);
                if (ACRONYMS.contains(word) || word.chars().noneMatch(letter -> VOWELS.indexOf(letter) >= 0)) {
                    out.append(word);
                    i = end;
                    inWord = true;
                    continue;
                }
            }
            i += Character.charCount(c);
            if (Character.isLetter(c)) {
                out.appendCodePoint(inWord ? Character.toLowerCase(c) : c);
                inWord = true;
            } else {
                out.appendCodePoint(c);
                inWord = Character.isDigit(c) || (inWord && (c == '\'' || c == '’' || c == '.'));
            }
        }
        return out.toString();
    }
}
