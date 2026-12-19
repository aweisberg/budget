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

package budget.core.store;

import static org.junit.jupiter.api.Assertions.assertEquals;

import budget.core.budget.CategoryTotals;
import budget.core.budget.MonthRange;
import budget.core.budget.MonthlyTotals;
import budget.core.budget.MonthlyTotals.Entry;
import budget.core.budget.Period;
import budget.core.classify.Classification;
import budget.core.classify.Classification.Source;
import budget.core.classify.NoCategory;
import budget.core.ingest.Status;
import budget.core.model.ChangeKind;
import budget.core.model.TxnOp;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TimeZone;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Invented transactions written straight into the log, summed by month through the view {@code allocation}. */
class AllocationsTest extends WithStore {
    private static final long GROCERIES = 1;
    private static final long DINING = 2;
    private static final YearMonth JAN = YearMonth.of(2026, 1);
    private static final YearMonth FEB = YearMonth.of(2026, 2);
    private static final YearMonth MAR = YearMonth.of(2026, 3);
    private static final MonthRange ALL = new MonthRange(YearMonth.of(2000, 1), YearMonth.of(2099, 12));

    long change;

    @BeforeEach
    void anAccountAChangeAndTwoCategories() {
        s.account("chk");
        change = s.change(ChangeKind.IMPORT);
        s.write(sql -> sql.update("INSERT INTO category (id, name, kind) VALUES (1, 'Groceries', 'expense'), "
                + "(2, 'Dining Out', 'expense')"));
    }

    private void txn(String key, String date, long cents, int count, Status status, Long category) {
        s.write(sql -> {
            s.txns.append(sql, new TxnVersion(key, change, TxnOp.ADD, null, "chk", status, LocalDate.parse(date),
                    cents, count, "Corner Shop", "CORNER SHOP", "{}"));
            s.classes.put(sql, key, new Classification(category, "Corner Shop",
                    category == null ? Source.NONE : Source.RULE, null));
            return null;
        });
    }

    private void posted(String key, String date, long cents, Long category) {
        txn(key, date, cents, 1, Status.POSTED, category);
    }

    private void hide(String key, int hidden) {
        decide(key, hidden, null);
    }

    /** A decision that hides so many copies and spreads over so many months, null for not at all. */
    private void decide(String key, int hidden, Integer months) {
        s.write(sql -> {
            Long prev = s.overrides.current(sql, key).map(Stored::id).orElse(null);
            return s.overrides.append(sql, new OverrideVersion(key,
                    s.changes.append(sql, ChangeKind.DECISION, null, "{}"), prev, null, null, null, null, hidden,
                    months));
        });
    }

    /** A row of the view: the part it is of how many, the date it counts on and its cents. */
    private record Part(int part, int parts, LocalDate date, long cents) {}

    private List<Part> parts(String key) {
        return s.read(sql -> sql.query("SELECT part, parts, date, amount_cents FROM allocation WHERE txn_key = ? "
                + "ORDER BY part", r -> new Part(r.integer("part"), r.integer("parts"), r.dateOrNull("date"),
                        r.lng("amount_cents")), key));
    }

    /**
     * The sums by month, after checking that the sums between two dates (03 §4.3) are the same view: over
     * the whole range, and over the dates of each month that has an entry.
     */
    private List<Entry> monthly(MonthRange range) {
        MonthlyTotals totals = s.read(sql -> s.allocations.monthly(sql, range));
        assertEquals(totals.over(range), between(Period.of(range)));
        totals.entries().stream().map(Entry::month).distinct()
                .forEach(m -> assertEquals(totals.over(MonthRange.of(m)), between(Period.of(m)), m.toString()));
        return totals.entries();
    }

    private CategoryTotals between(Period period) {
        return s.read(sql -> s.allocations.between(sql, period));
    }

    private CategoryTotals between(String first, String last) {
        return between(new Period(LocalDate.parse(first), LocalDate.parse(last)));
    }

    private static CategoryTotals totals(Object... idsAndCents) {
        Map<Long, Long> sums = new HashMap<>();
        for (int i = 0; i < idsAndCents.length; i += 2) {
            sums.put((Long) idsAndCents[i], ((Number) idsAndCents[i + 1]).longValue());
        }
        return new CategoryTotals(sums);
    }

    @Test
    void betweenTwoDatesIsWhatIsDatedOnThemAndBetweenThemByCategory() {
        posted("tA", "2026-01-05", -1200, GROCERIES);
        posted("tB", "2026-01-20", -800, GROCERIES);
        posted("tC", "2026-01-20", -1500, DINING);
        posted("tD", "2026-01-21", -300, null);
        posted("tE", "2026-02-01", 800, GROCERIES);
        txn("tF", "2026-02-01", -250, 2, Status.PENDING, DINING);

        assertEquals(totals(GROCERIES, -2000, DINING, -1500), between("2026-01-05", "2026-01-20"));
        assertEquals(totals(), between("2026-01-06", "2026-01-19"));
        assertEquals(totals(GROCERIES, -800, DINING, -1500), between("2026-01-20", "2026-01-20"));
        assertEquals(totals(null, -300, GROCERIES, 800, DINING, -500), between("2026-01-21", "2026-02-01"));
        // What cancels is there, at nothing: the category has transactions in the range.
        CategoryTotals cancelled = between("2026-01-20", "2026-02-01");
        assertEquals(totals(null, -300, GROCERIES, 0, DINING, -2000), cancelled);
        assertEquals(List.of(true, 0L, false, 0L), List.of(cancelled.any(GROCERIES), cancelled.cents(GROCERIES),
                between("2026-01-06", "2026-01-19").any(GROCERIES), between("2026-01-06", "2026-01-19").cents(null)));

        // A range's total is the sum of its days' totals.
        Period range = new Period(LocalDate.parse("2026-01-01"), LocalDate.parse("2026-02-03"));
        Map<Long, Long> ofDays = new HashMap<>();
        for (LocalDate day = range.first(); !day.isAfter(range.last()); day = day.plusDays(1)) {
            between(new Period(day, day)).byCategory().forEach((id, cents) -> ofDays.merge(id, cents, Long::sum));
        }
        assertEquals(new CategoryTotals(ofDays), between(range));
        // And each month's dates give the month, which the sums by month check.
        assertEquals(5, monthly(ALL).size());
    }

    @Test
    void sumsPerCategoryAndMonthWithUncategorisedAsItsOwnLine() {
        posted("tA", "2026-01-05", -1200, GROCERIES);
        posted("tB", "2026-01-20", -800, GROCERIES);
        posted("tC", "2026-01-20", -1500, DINING);
        posted("tD", "2026-01-21", -300, null);
        posted("tE", "2026-01-22", 450, null);
        posted("tF", "2026-03-02", -700, GROCERIES);

        assertEquals(List.of(new Entry(null, JAN, 150), new Entry(GROCERIES, JAN, -2000),
                new Entry(DINING, JAN, -1500), new Entry(GROCERIES, MAR, -700)), monthly(ALL));
        assertEquals(List.of(new Entry(GROCERIES, MAR, -700)), monthly(new MonthRange(FEB, MAR)));
        assertEquals(List.of(), monthly(MonthRange.of(FEB)));

        MonthlyTotals totals = s.read(sql -> s.allocations.monthly(sql, ALL));
        assertEquals(-2000, totals.cents(GROCERIES, JAN));
        assertEquals(0, totals.cents(GROCERIES, FEB));
        assertEquals(totals(null, 150, GROCERIES, -2700, DINING, -1500), totals.over(ALL));
        assertEquals(totals(GROCERIES, -700), totals.over(new MonthRange(FEB, MAR)));
        assertEquals(150, totals.cents(null, JAN));
        assertEquals(Map.of(JAN, 2000L, MAR, 700L), totals.spent(GROCERIES));
        assertEquals(totals(), totals.over(MonthRange.of(FEB)));
    }

    @Test
    void aMonthIsTheCalendarMonthOfTheDateWhateverTheTimeZoneAndLocale() {
        posted("tA", "2026-01-31", -100, GROCERIES);
        posted("tB", "2026-02-01", -200, GROCERIES);
        posted("tC", "2026-02-28", -400, GROCERIES);
        posted("tD", "2026-03-01", -800, GROCERIES);
        posted("tE", "2025-12-31", -1600, GROCERIES);
        List<Entry> expected = List.of(new Entry(GROCERIES, YearMonth.of(2025, 12), -1600),
                new Entry(GROCERIES, JAN, -100), new Entry(GROCERIES, FEB, -600), new Entry(GROCERIES, MAR, -800));

        TimeZone zoneBefore = TimeZone.getDefault();
        Locale localeBefore = Locale.getDefault();
        try {
            for (String[] place : new String[][] {{"Pacific/Kiritimati", "th-TH-u-ca-buddhist"},
                    {"Pacific/Pago_Pago", "ar-SA-u-nu-arab"}, {"UTC", "tr-TR"}}) {
                TimeZone.setDefault(TimeZone.getTimeZone(place[0]));
                Locale.setDefault(Locale.forLanguageTag(place[1]));
                assertEquals(expected, monthly(ALL), place[0]);
                assertEquals(List.of(new Entry(GROCERIES, FEB, -600)), monthly(MonthRange.of(FEB)), place[0]);
                assertEquals(Optional.of(new MonthRange(YearMonth.of(2025, 12), MAR)), s.read(s.allocations::span));
            }
        } finally {
            TimeZone.setDefault(zoneBefore);
            Locale.setDefault(localeBefore);
        }
    }

    /** The two places the store says what a card payment is not (03 §5.1): the view, and the lists' filter. */
    @Test
    void aCardPaymentIsInNoMonthAndIsNotUncategorised() {
        posted("tA", "2026-01-05", -1200, GROCERIES);
        posted("tB", "2026-01-06", -300, null);
        posted("tC", "2026-01-07", 50000, null);
        assertEquals(List.of(new Entry(null, JAN, 49700), new Entry(GROCERIES, JAN, -1200)), monthly(ALL));

        s.write(sql -> {
            s.classes.put(sql, "tC", new Classification(null, null, "Autopay", Source.PAYMENT, null, "chk"));
            return null;
        });
        assertEquals(List.of(new Entry(null, JAN, -300), new Entry(GROCERIES, JAN, -1200)), monthly(ALL));
        assertEquals(Optional.of(MonthRange.of(JAN)), s.read(s.allocations::span));
        assertEquals(List.of(new Txns.Summary("chk", 3, 1, LocalDate.parse("2026-01-05"),
                LocalDate.parse("2026-01-07"))), s.read(sql -> s.txns.summary(sql, false)));
        s.write(sql -> {
            s.classes.put(sql, "tA", new Classification(null, "Corner Shop", Source.MONEY_IN, null));
            return null;
        });
        assertEquals(List.of(List.of("tB"), List.of("tC"), List.of("tA")), Stream.of(NoCategory.values())
                .map(why -> new Txns.Filter(null, null, null, null, why, false))
                .map(filter -> s.read(sql -> s.txns.shown(sql, filter)).stream().map(x -> x.txn().key()).toList())
                .toList());
        assertEquals(List.of("tB"), s.read(sql -> s.txns.shown(sql, Txns.Filter.uncategorized(null))).stream()
                .map(x -> x.txn().key()).toList());
    }

    /** 03 §2.3: an excluded transaction is counted under its reason, whatever its category. */
    @Test
    void anExcludedTransactionIsUnderItsReasonAndInNoCategory() {
        long reimbursed = 9;
        s.write(sql -> sql.update("INSERT INTO category (id, name, kind) VALUES (9, 'Reimbursed', 'excluded')"));
        posted("tA", "2026-01-05", -1200, GROCERIES);
        posted("tB", "2026-01-06", -300, null);
        posted("tC", "2026-01-07", -700, GROCERIES);
        s.write(sql -> {
            s.classes.put(sql, "tA", new Classification(GROCERIES, reimbursed, "Corner Shop", Source.RULE, null, null));
            s.classes.put(sql, "tB", new Classification(null, reimbursed, "Corner Shop", Source.NONE, null, null));
            return null;
        });
        assertEquals(List.of(new Entry(GROCERIES, JAN, -700), new Entry(reimbursed, JAN, -1500)), monthly(ALL));
    }

    @Test
    void pendingCountsACountContributesItsTotalAndHiddenCopiesDoNot() {
        txn("tA", "2026-01-05", -500, 1, Status.PENDING, GROCERIES);
        txn("tB", "2026-01-06", -1425, 3, Status.POSTED, DINING);
        assertEquals(List.of(new Entry(GROCERIES, JAN, -500), new Entry(DINING, JAN, -4275)), monthly(ALL));

        hide("tB", 1);
        assertEquals(List.of(new Entry(GROCERIES, JAN, -500), new Entry(DINING, JAN, -2850)), monthly(ALL));

        hide("tB", 3);
        assertEquals(List.of(new Entry(GROCERIES, JAN, -500)), monthly(ALL));
    }

    @Test
    void aRemovedTransactionIsOutAndTheSpanIsTheFirstAndLastMonthWithATransactionShowing() {
        assertEquals(Optional.empty(), s.read(s.allocations::span));
        posted("tA", "2026-01-31", -100, GROCERIES);
        assertEquals(Optional.of(MonthRange.of(JAN)), s.read(s.allocations::span));
        posted("tB", "2025-11-02", -200, null);
        posted("tC", "2026-03-09", -400, GROCERIES);
        assertEquals(Optional.of(new MonthRange(YearMonth.of(2025, 11), MAR)), s.read(s.allocations::span));

        hide("tB", 1);
        assertEquals(Optional.of(new MonthRange(JAN, MAR)), s.read(s.allocations::span));
        long id = s.read(sql -> s.txns.currentByKey(sql, "tC")).orElseThrow().id();
        s.write(sql -> s.txns.append(sql, new TxnVersion("tC", change, TxnOp.REMOVE, id, "chk", Status.POSTED,
                LocalDate.parse("2026-03-09"), -400, 1, "Corner Shop", "CORNER SHOP", "{}")));
        assertEquals(Optional.of(MonthRange.of(JAN)), s.read(s.allocations::span));
        assertEquals(List.of(new Entry(GROCERIES, JAN, -100)), monthly(ALL));
    }

    /** 03 §3: the parts are equal to the cent, the last takes what is left, and they add up to the total. */
    @Test
    void thePartsOfASpreadTransactionAddUpToItsTotalWhateverTheCentsAndTheMonths() {
        LocalDate bought = LocalDate.parse("2026-01-31");
        long[] amounts = {-240000, -100000, -100001, -99999, -119, -1, 5000};
        for (int i = 0; i < amounts.length; i++) {
            String key = "t" + i;
            // The last one has three copies, of which one is hidden: its total is two of them.
            int copies = i == amounts.length - 1 ? 2 : 1;
            txn(key, bought.toString(), amounts[i], copies == 2 ? 3 : 1, Status.POSTED, GROCERIES);
            long total = amounts[i] * copies;
            assertEquals(List.of(new Part(0, 1, bought, amounts[i] * (copies == 2 ? 3 : 1))), parts(key));
            for (int months : new int[] {2, 3, 7, 12, 36, 120}) {
                decide(key, copies == 2 ? 1 : 0, months);
                List<Part> parts = parts(key);
                String what = total + " over " + months;
                assertEquals(IntStream.range(0, months).mapToObj(k -> new Part(k, months, bought.plusMonths(k),
                        k < months - 1 ? total / months : total - (total / months) * (months - 1))).toList(),
                        parts, what);
                assertEquals(total, parts.stream().mapToLong(Part::cents).sum(), what);
                assertEquals(List.of(), parts.stream().filter(p -> Long.signum(p.cents()) == -Long.signum(total)
                        || Math.abs(p.cents()) > Math.abs(parts.getLast().cents())).toList(),
                        "parts of the other sign, or larger than the last, of " + what);
            }
            decide(key, 0, null);
            assertEquals(List.of(new Part(0, 1, bought, amounts[i] * (copies == 2 ? 3 : 1))), parts(key));
        }
        assertEquals(List.of("-100000 x12 -8333 -8337", "-240000 x12 -20000 -20000", "10000 x7 1428 1432"),
                Stream.of("t1 12", "t0 12", "t6 7").map(spec -> {
                    String[] keyAndMonths = spec.split(" ");
                    decide(keyAndMonths[0], keyAndMonths[0].equals("t6") ? 1 : 0, Integer.valueOf(keyAndMonths[1]));
                    List<Part> parts = parts(keyAndMonths[0]);
                    return parts.stream().mapToLong(Part::cents).sum() + " x" + parts.size() + " "
                            + parts.getFirst().cents() + " " + parts.getLast().cents();
                }).toList());
    }

    @Test
    void aPartIsOnThePurchasesDayOfTheMonthOrOnTheLastDayOfAMonthThatHasNoSuchDay() {
        posted("tA", "2026-01-31", -1400, GROCERIES);
        decide("tA", 0, 14);
        assertEquals(Stream.of("2026-01-31", "2026-02-28", "2026-03-31", "2026-04-30", "2026-05-31", "2026-06-30",
                "2026-07-31", "2026-08-31", "2026-09-30", "2026-10-31", "2026-11-30", "2026-12-31", "2027-01-31",
                "2027-02-28").map(LocalDate::parse).toList(), parts("tA").stream().map(Part::date).toList());
        posted("tB", "2027-12-30", -300, GROCERIES);
        decide("tB", 0, 4);
        assertEquals(Stream.of("2027-12-30", "2028-01-30", "2028-02-29", "2028-03-30").map(LocalDate::parse).toList(),
                parts("tB").stream().map(Part::date).toList());
        posted("tC", "2026-03-01", -300, GROCERIES);
        decide("tC", 0, 3);
        assertEquals(Stream.of("2026-03-01", "2026-04-01", "2026-05-01").map(LocalDate::parse).toList(),
                parts("tC").stream().map(Part::date).toList());
    }

    /** Every sum reads the view, so a part counts in the month it is dated in and nothing else of the purchase. */
    @Test
    void aSpreadTransactionCountsAPartInEachOfItsMonthsAndBetweenTwoDatesThePartsDatedThere() {
        posted("tA", "2026-01-20", -1000, GROCERIES);
        posted("tB", "2026-02-10", -500, GROCERIES);
        posted("tC", "2026-01-25", -90, null);
        decide("tA", 0, 3);
        assertEquals(List.of(new Entry(null, JAN, -90), new Entry(GROCERIES, JAN, -333),
                new Entry(GROCERIES, FEB, -833), new Entry(GROCERIES, MAR, -334)), monthly(ALL));
        assertEquals(totals(null, -90, GROCERIES, -333), between("2026-01-20", "2026-02-09"));
        assertEquals(totals(GROCERIES, -833), between("2026-02-10", "2026-02-20"));
        assertEquals(totals(GROCERIES, -334), between("2026-02-21", "2026-03-20"));
        assertEquals(totals(), between("2026-03-21", "2026-12-31"));
        // How far the ledger reaches is by the transactions' own dates.
        assertEquals(Optional.of(new MonthRange(JAN, FEB)), s.read(s.allocations::span));

        decide("tC", 0, 2);
        assertEquals(List.of(new Entry(null, JAN, -45), new Entry(GROCERIES, JAN, -333), new Entry(null, FEB, -45),
                new Entry(GROCERIES, FEB, -833), new Entry(GROCERIES, MAR, -334)), monthly(ALL));
        // Hidden whole, it has no part; a card payment has none either.
        decide("tC", 1, 2);
        s.write(sql -> {
            s.classes.put(sql, "tA", new Classification(null, null, "Autopay", Source.PAYMENT, null, "chk"));
            return null;
        });
        assertEquals(List.of(new Entry(GROCERIES, FEB, -500)), monthly(ALL));
    }
}
