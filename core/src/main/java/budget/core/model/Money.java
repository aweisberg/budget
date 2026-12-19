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

package budget.core.model;

/** Static functions over money as {@code long} cents. */
public final class Money {
    private Money() {}

    /**
     * Parses {@code -?D.DD} where the integer part is plain digits or {@code ,}-grouped thousands.
     * Messages describe the shape problem and never echo the input.
     */
    public static long parseCents(String text) {
        if (text == null) {
            throw new IllegalArgumentException("amount is null");
        }
        int n = text.length();
        int start = !text.isEmpty() && text.charAt(0) == '-' ? 1 : 0;
        boolean negative = start == 1;
        if (n - start < 4) {
            throw new IllegalArgumentException("amount too short: need digits, '.', two decimals");
        }
        int dot = n - 3;
        if (text.charAt(dot) != '.' || !isDigit(text.charAt(n - 2)) || !isDigit(text.charAt(n - 1))) {
            throw new IllegalArgumentException("amount must end in '.' and exactly two decimal digits");
        }
        checkIntegerPart(text, start, dot);

        // Accumulate as a negative number so Long.MIN_VALUE fits.
        long acc = 0;
        try {
            for (int i = start; i < n; i++) {
                char c = text.charAt(i);
                if (isDigit(c)) {
                    acc = Math.subtractExact(Math.multiplyExact(acc, 10), c - '0');
                }
            }
            return negative ? acc : Math.negateExact(acc);
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("amount does not fit in a long of cents");
        }
    }

    private static void checkIntegerPart(String text, int from, int to) {
        boolean grouped = false;
        int len = 0;
        for (int i = from; i < to; i++) {
            char c = text.charAt(i);
            if (c == ',') {
                if (grouped ? len != 3 : len < 1 || len > 3) {
                    throw badGroups();
                }
                grouped = true;
                len = 0;
            } else if (isDigit(c)) {
                len++;
            } else {
                throw new IllegalArgumentException("amount integer part has a character other than a digit or ','");
            }
        }
        if (len == 0 && !grouped) {
            throw new IllegalArgumentException("amount has no integer digits");
        }
        if (grouped && len != 3) {
            throw badGroups();
        }
    }

    private static IllegalArgumentException badGroups() {
        return new IllegalArgumentException(
                "amount thousands groups malformed: first group 1-3 digits, later groups exactly 3");
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    /** An amount as a person types it: {@link #parseCents} of it, with {@code .00} when it has no decimals. */
    public static long parseTyped(String text) {
        return parseCents(text.contains(".") ? text : text + ".00");
    }

    /** An amount as the screens write one: {@code -$1,156.17}. */
    public static String shown(long cents) {
        return (cents < 0 ? "-" : "") + shownUnsigned(cents);
    }

    /** The same without its sign: {@code $1,156.17}. */
    public static String shownUnsigned(long cents) {
        int frac = (int) Math.abs(cents % 100);
        return "$" + grouped(Long.toString(Math.abs(cents / 100))) + "." + (frac < 10 ? "0" : "") + frac;
    }

    /** Digits in groups of three: {@code 1,234,567}. */
    public static String grouped(String digits) {
        StringBuilder sb = new StringBuilder(digits.length() + digits.length() / 3);
        for (int i = 0; i < digits.length(); i++) {
            if (i > 0 && (digits.length() - i) % 3 == 0) {
                sb.append(',');
            }
            sb.append(digits.charAt(i));
        }
        return sb.toString();
    }

    /** Plain decimal with two places and no separators, e.g. {@code -1156.17}. */
    public static String toDecimal(long cents) {
        long whole = Math.abs(cents / 100);
        int frac = (int) Math.abs(cents % 100);
        StringBuilder sb = new StringBuilder(24);
        if (cents < 0) {
            sb.append('-');
        }
        sb.append(whole).append('.');
        if (frac < 10) {
            sb.append('0');
        }
        return sb.append(frac).toString();
    }
}
