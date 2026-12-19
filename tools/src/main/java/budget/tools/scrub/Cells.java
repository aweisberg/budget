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

import budget.core.model.Money;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.regex.Pattern;

/**
 * Cell parsing that accepts only text it can write back identically. Every failure is an
 * {@link IllegalArgumentException} with a fixed message.
 */
final class Cells {
    private static final Pattern TIME = Pattern.compile("(1[0-2]|[1-9]):[0-5][0-9] [AP]M");
    private static final Pattern INTEGER = Pattern.compile("-?[0-9]{1,18}");

    private Cells() {}

    static long money(String text, boolean grouped) {
        long cents;
        try {
            cents = Money.parseCents(text);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("not an amount");
        }
        if (!formatMoney(cents, grouped).equals(text)) {
            throw new IllegalArgumentException("amount not in the format's number style");
        }
        return cents;
    }

    static String formatMoney(long cents, boolean grouped) {
        String plain = Money.toDecimal(cents);
        if (!grouped) {
            return plain;
        }
        int start = plain.startsWith("-") ? 1 : 0;
        int dot = plain.indexOf('.');
        StringBuilder sb = new StringBuilder(plain.substring(0, start));
        for (int i = start; i < dot; i++) {
            if (i > start && (dot - i) % 3 == 0) {
                sb.append(',');
            }
            sb.append(plain.charAt(i));
        }
        return sb.append(plain, dot, plain.length()).toString();
    }

    static long points(String text) {
        if (!INTEGER.matcher(text).matches()) {
            throw new IllegalArgumentException("not an integer");
        }
        long v = Long.parseLong(text);
        if (!Long.toString(v).equals(text)) {
            throw new IllegalArgumentException("integer not in plain form");
        }
        return v;
    }

    static LocalDate date(String text, Role.Date role) {
        DateTimeFormatter f = role.formatter();
        LocalDate d;
        try {
            d = LocalDate.parse(text, f);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("not a date in the format's pattern");
        }
        if (!f.format(d).equals(text)) {
            throw new IllegalArgumentException("date not in the format's pattern");
        }
        return d;
    }

    static String shiftDate(String text, Role.Date role, int weeks) {
        return role.formatter().format(date(text, role).minusWeeks(weeks));
    }

    static boolean isTime(String text) {
        return TIME.matcher(text).matches();
    }
}
