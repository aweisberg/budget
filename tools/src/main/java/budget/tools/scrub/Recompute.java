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

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.function.LongUnaryOperator;

/**
 * Fills the derived cells (balances, BofA summary totals, Robinhood points) of the kept rows from
 * the original values and an amount mapping. With the identity mapping and every row kept it must
 * give back the input.
 */
final class Recompute {
    private Recompute() {}

    /**
     * @param kept record indices of the data rows to fill, in file order
     * @param out cell values by record index and field; derived cells of kept rows are overwritten
     */
    static void apply(Parsed p, List<Integer> kept, LongUnaryOperator amounts, String[][] out) {
        switch (p.layout().format()) {
            case BOFA -> bofa(p, kept, amounts, out);
            case ROBINHOOD -> robinhood(p, kept, amounts, out);
            case CITI, APPLE -> {}
        }
    }

    private static String orig(Parsed p, int i, int c) {
        return p.records().get(i).fields().get(c).value();
    }

    private static long money(Parsed p, int i, int c) {
        return Cells.money(orig(p, i, c), p.layout().groupedNumbers());
    }

    private static String format(Parsed p, long cents) {
        return Cells.formatMoney(cents, p.layout().groupedNumbers());
    }

    /** The two totals of a BofA summary: what came in and what went out over some rows. */
    record Totals(long credits, long debits) {
        static Totals of(Parsed p, long[] amounts) {
            long credits = 0;
            long debits = 0;
            try {
                for (long a : amounts) {
                    if (a > 0) {
                        credits = Math.addExact(credits, a);
                    } else {
                        debits = Math.addExact(debits, a);
                    }
                }
            } catch (ArithmeticException e) {
                throw overflow(p);
            }
            return new Totals(credits, debits);
        }
    }

    private static ScrubException overflow(Parsed p) {
        return new ScrubException(p.name(), 0, null, "balances overflow");
    }

    private static void bofa(Parsed p, List<Integer> kept, LongUnaryOperator amounts, String[][] out) {
        int amt = p.layout().index("Amount");
        int bal = p.layout().index("Running Bal.");
        int summary = 2;
        long begin = amounts.applyAsLong(money(p, 1, summary));
        long[] mapped = kept.stream().mapToLong(i -> amounts.applyAsLong(money(p, i, amt))).toArray();
        Totals totals = Totals.of(p, mapped);
        long balance = begin;
        try {
            for (int k = 0; k < mapped.length; k++) {
                balance = Math.addExact(balance, mapped[k]);
                out[kept.get(k)][bal] = format(p, balance);
            }
        } catch (ArithmeticException e) {
            throw overflow(p);
        }
        out[1][summary] = format(p, begin);
        out[2][summary] = format(p, totals.credits());
        out[3][summary] = format(p, totals.debits());
        out[4][summary] = format(p, balance);
        out[Parsed.BOFA_META][bal] = format(p, begin);
    }

    private static void robinhood(Parsed p, List<Integer> kept, LongUnaryOperator amounts, String[][] out) {
        int amt = p.layout().index("Amount");
        int pts = p.layout().index("Points");
        int bal = p.layout().index("Balance");
        int status = p.layout().index("Status");
        List<Integer> posted = new ArrayList<>();
        for (int i : kept) {
            String points = orig(p, i, pts);
            if (!points.isEmpty()) {
                out[i][pts] = Long.toString(scale(p, i, pts, Cells.points(points), money(p, i, amt), amounts));
            }
            if (orig(p, i, status).equals("Posted")) {
                posted.add(0, i);
            }
        }
        if (posted.isEmpty()) {
            return;
        }
        try {
            int oldest = posted.get(0);
            long balance = amounts.applyAsLong(Math.subtractExact(money(p, oldest, bal), money(p, oldest, amt)));
            for (int i : posted) {
                balance = Math.addExact(balance, amounts.applyAsLong(money(p, i, amt)));
                out[i][bal] = format(p, balance);
            }
        } catch (ArithmeticException e) {
            throw overflow(p);
        }
    }

    /** Points times new amount over old amount, rounded half away from zero. */
    private static long scale(Parsed p, int i, int c, long points, long oldAmount, LongUnaryOperator amounts) {
        if (points == 0) {
            return 0;
        }
        if (oldAmount == 0) {
            throw p.stop(i, c, "points on a zero amount cannot be scaled");
        }
        long newAmount = amounts.applyAsLong(oldAmount);
        return BigDecimal.valueOf(points)
                .multiply(BigDecimal.valueOf(newAmount))
                .divide(BigDecimal.valueOf(oldAmount), 0, RoundingMode.HALF_UP)
                .longValueExact();
    }
}
