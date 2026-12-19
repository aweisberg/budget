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

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Replacements drawn from HMAC-SHA256 over the token under a caller's key. A candidate that equals
 * an input run long enough to be leak-checked, or a reserved word, is drawn again with the next
 * counter. Amounts are also kept one-to-one.
 */
public final class KeyedMapping implements Mapping {
    static final int MIN_KEY_BYTES = 32;
    static final int MAX_ATTEMPTS = 100_000;
    static final int MAX_WEEKS = 104;
    private static final int MAX_AMOUNT_DIGITS = 18;
    private static final String CONSONANTS = "bcdfghjklmnprstvz";
    private static final String VOWELS = "aeiou";

    private final Mac mac;
    private final InputRuns avoid;
    private final Set<String> reserved;
    private final int weeks;
    private final Map<String, String> letterMap = new HashMap<>();
    private final Map<String, String> digitMap = new HashMap<>();
    private final Map<Long, Long> amountMap = new HashMap<>();
    private final Set<Long> amountsUsed = new HashSet<>();

    /**
     * @param avoid input runs no generated value may equal
     * @param reserved lower-cased words no generated word may equal (allow-list and layout words)
     */
    KeyedMapping(byte[] key, InputRuns avoid, Set<String> reserved) {
        if (key.length < MIN_KEY_BYTES) {
            throw new IllegalArgumentException("key must be at least " + MIN_KEY_BYTES + " bytes");
        }
        try {
            mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 unavailable", e);
        }
        this.avoid = avoid;
        this.reserved = Set.copyOf(reserved);
        this.weeks = 1 + new Draw("weeks", "", 0).nextInt(MAX_WEEKS);
    }

    @Override
    public int shiftWeeks() {
        return weeks;
    }

    /** One invented word per word ignoring case: drawn from the lower-cased run, then given the run's capitals. */
    @Override
    public String letters(String run) {
        int length = run.codePointCount(0, run.length());
        String key = run.toLowerCase(Locale.ROOT) + '\0' + length;
        String base = letterMap.get(key);
        if (base == null) {
            base = baseWord(run, length);
            letterMap.put(key, base);
        }
        return capitalise(base, run);
    }

    private String baseWord(String run, int length) {
        boolean checked = length >= InputRuns.MIN_LETTERS;
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            String w = lowerWord(run, attempt);
            if (!reserved.contains(w) && !(checked && avoid.letters().contains(w))) {
                return w;
            }
        }
        throw exhausted();
    }

    @Override
    public String digits(String run) {
        String hit = digitMap.get(run);
        if (hit != null) {
            return hit;
        }
        boolean checked = run.codePointCount(0, run.length()) >= InputRuns.MIN_DIGITS;
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            String d = digitString(run, attempt);
            if (!(checked && avoid.digits().contains(d))) {
                digitMap.put(run, d);
                return d;
            }
        }
        throw exhausted();
    }

    @Override
    public long amount(long cents) {
        if (cents <= 0) {
            throw new IllegalArgumentException("amount to map must be positive");
        }
        Long hit = amountMap.get(cents);
        if (hit != null) {
            return hit;
        }
        if (Long.toString(cents).length() > MAX_AMOUNT_DIGITS) {
            throw new ScrubException(null, 0, null, "amount has more than " + MAX_AMOUNT_DIGITS + " digits");
        }
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            long v = amountCandidate(cents, attempt);
            String whole = Long.toString(v / 100);
            if (!amountsUsed.contains(v)
                    && !(whole.length() >= InputRuns.MIN_DIGITS && avoid.digits().contains(whole))) {
                amountMap.put(cents, v);
                amountsUsed.add(v);
                return v;
            }
        }
        throw exhausted();
    }

    /** A pronounceable ASCII word with the run's length and capitalisation pattern. */
    String word(String run, int attempt) {
        return capitalise(lowerWord(run, attempt), run);
    }

    /** Lower-case, one letter per code point of {@code run}, drawn from the lower-cased run. */
    private String lowerWord(String run, int attempt) {
        Draw draw = new Draw("letters", run.toLowerCase(Locale.ROOT), attempt);
        boolean vowel = draw.nextInt(2) == 0;
        StringBuilder sb = new StringBuilder();
        for (int i = run.codePointCount(0, run.length()); i > 0; i--) {
            String pool = vowel ? VOWELS : CONSONANTS;
            sb.append(pool.charAt(draw.nextInt(pool.length())));
            vowel = !vowel;
        }
        return sb.toString();
    }

    private static String capitalise(String lower, String run) {
        StringBuilder sb = new StringBuilder(lower.length());
        int[] cps = run.codePoints().toArray();
        for (int i = 0; i < cps.length; i++) {
            char c = lower.charAt(i);
            sb.append(Character.isUpperCase(cps[i]) || Character.isTitleCase(cps[i]) ? Character.toUpperCase(c) : c);
        }
        return sb.toString();
    }

    String digitString(String run, int attempt) {
        Draw draw = new Draw("digits", run, attempt);
        StringBuilder sb = new StringBuilder();
        for (int i = run.codePointCount(0, run.length()); i > 0; i--) {
            sb.append((char) ('0' + draw.nextInt(10)));
        }
        return sb.toString();
    }

    long amountCandidate(long cents, int attempt) {
        int digits = Long.toString(cents).length();
        long low = pow10(digits - 1);
        return low + new Draw("amount", Long.toString(cents), attempt).nextLong(pow10(digits) - low);
    }

    private static long pow10(int n) {
        long v = 1;
        for (int i = 0; i < n; i++) {
            v *= 10;
        }
        return v;
    }

    private static ScrubException exhausted() {
        return new ScrubException(null, 0, null, "no replacement found after " + MAX_ATTEMPTS + " attempts");
    }

    /** A stream of pseudo-random values: HMAC blocks over label, token, attempt and block number. */
    private final class Draw {
        private final byte[] prefix;
        private int block;
        private ByteBuffer buf = ByteBuffer.allocate(0);

        Draw(String label, String token, int attempt) {
            prefix = (label + '\0' + token + '\0' + attempt + '\0').getBytes(StandardCharsets.UTF_8);
        }

        private void need(int bytes) {
            if (buf.remaining() < bytes) {
                mac.update(prefix);
                mac.update(ByteBuffer.allocate(Integer.BYTES).putInt(block++).array());
                buf = ByteBuffer.wrap(mac.doFinal());
            }
        }

        int nextInt(int bound) {
            need(Integer.BYTES);
            return Math.floorMod(buf.getInt(), bound);
        }

        long nextLong(long bound) {
            need(Long.BYTES);
            return Long.remainderUnsigned(buf.getLong(), bound);
        }
    }
}
