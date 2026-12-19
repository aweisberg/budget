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

import budget.core.classify.CardPayments.Payment;
import budget.core.classify.CardPayments.Txn;
import budget.core.ingest.Status;
import budget.core.model.AccountType;
import java.time.LocalDate;
import java.time.Period;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Pairing as 03 §5.1 specifies it. A date given as a day is of March 2026; one given as text is an ISO date.
 * A payment of 500.00 is {@code PAID}.
 */
class CardPaymentsTest {
    private static final long PAID = 50000;

    /** A posted payment on the card {@code account}, as its format calls it. */
    private static Txn card(String key, String account, LocalDate date, long cents) {
        return new Txn(key, account, AccountType.CREDIT_CARD, Status.POSTED, date, cents, 1, true, false);
    }

    private static Txn card(String key, String account, int day, long cents) {
        return card(key, account, march(day), cents);
    }

    /** A posted payment of {@code PAID} on the Citi card. */
    private static Txn card(String key, String date) {
        return card(key, "citi", LocalDate.parse(date), PAID);
    }

    /** A posted transaction of the checking account. */
    private static Txn bank(String key, LocalDate date, long cents) {
        return new Txn(key, "checking", AccountType.CHECKING, Status.POSTED, date, cents, 1, false, false);
    }

    private static Txn bank(String key, int day, long cents) {
        return bank(key, march(day), cents);
    }

    /** A posted debit of {@code PAID} on the checking account. */
    private static Txn bank(String key, String date) {
        return bank(key, LocalDate.parse(date), -PAID);
    }

    private static Txn copies(Txn t, int copies) {
        return new Txn(t.key(), t.accountId(), t.accountType(), t.status(), t.date(), t.amountCents(), copies,
                t.byFormat(), t.decided());
    }

    private static Txn pending(Txn t) {
        return new Txn(t.key(), t.accountId(), t.accountType(), Status.PENDING, t.date(), t.amountCents(),
                t.copies(), t.byFormat(), t.decided());
    }

    private static Txn decided(Txn t) {
        return new Txn(t.key(), t.accountId(), t.accountType(), t.status(), t.date(), t.amountCents(), t.copies(),
                t.byFormat(), true);
    }

    private static LocalDate march(int day) {
        return LocalDate.of(2026, 3, day);
    }

    /** A side of a payment of the card {@code card}, with the keys of its other side. */
    private static Payment pays(String card, String... others) {
        return new Payment(card, List.of(others));
    }

    private static Map<String, Payment> among(Txn... txns) {
        return CardPayments.among(List.of(txns));
    }

    @Test
    void aCardSideTakesTheBankTransactionOfTheOppositeAmount() {
        assertEquals(Map.of("c", pays("citi", "b"), "b", pays("citi", "c")),
                among(card("c", "citi", 10, PAID), bank("b", 12, -PAID), bank("same-sign", 10, PAID),
                        bank("other-amount", 10, -PAID - 1)));
    }

    @Test
    void aCardSideWithNoBankSideIsStillAPaymentAndABankDebitWithNoCardSideIsNot() {
        assertEquals(Map.of("c", pays("citi")), among(card("c", "citi", 10, PAID), bank("b", 10, -700)));
    }

    /** The keys of the bank sides the card side {@code c} takes among the debits of {@code PAID} on those dates. */
    private static List<String> taken(String cardDate, String... bankDates) {
        List<Txn> txns = new ArrayList<>(List.of(card("c", cardDate)));
        Stream.of(bankDates).forEach(date -> txns.add(bank(date, date)));
        return CardPayments.among(txns).get("c").others();
    }

    @Test
    void theTwoSidesAreAtMostThreeCalendarMonthsApartEitherWay() {
        assertEquals(Period.ofMonths(3), CardPayments.WINDOW);
        // To the day, and not a day more.
        assertEquals(List.of("2025-12-10"), taken("2026-03-10", "2025-12-09", "2025-12-10"));
        assertEquals(List.of("2026-06-10"), taken("2026-03-10", "2026-06-10", "2026-06-11"));
        // Months are the calendar's: three before the end of May, and three after the end of November, are
        // the end of February, which in 2028 has a day more.
        assertEquals(List.of("2026-02-28"), taken("2026-05-31", "2026-02-27", "2026-02-28"));
        assertEquals(List.of("2026-02-28"), taken("2025-11-30", "2026-02-28", "2026-03-01"));
        assertEquals(List.of("2028-02-29"), taken("2027-11-30", "2028-02-29", "2028-03-01"));
        // The months are counted from the card side: three after 28 February is 28 May, so its debit of
        // 29 May is too late, though three months before 29 May is 28 February.
        assertEquals(List.of("2026-05-28"), taken("2026-02-28", "2026-05-28", "2026-05-29"));
    }

    @Test
    void aLatePaymentPairsAndTheWindowIsAParameter() {
        List<Txn> late = List.of(card("c", "2026-03-10"), bank("b", "2026-04-19"));
        assertEquals(Map.of("c", pays("citi", "b"), "b", pays("citi", "c")), CardPayments.among(late));
        assertEquals(Map.of("c", pays("citi")), CardPayments.among(late, Period.ofDays(39)));
        assertEquals(Map.of("c", pays("citi", "b"), "b", pays("citi", "c")),
                CardPayments.among(late, Period.ofDays(40)));
    }

    @Test
    void equalPaymentsInConsecutiveMonthsEachPairWithTheirOwnBankSide() {
        assertEquals(Map.of(
                "jan", pays("citi", "b-jan"), "b-jan", pays("citi", "jan"),
                "feb", pays("citi", "b-feb"), "b-feb", pays("citi", "feb"),
                "mar", pays("citi", "b-mar"), "b-mar", pays("citi", "mar")),
                among(card("jan", "2026-01-12"), card("feb", "2026-02-12"), card("mar", "2026-03-12"),
                        bank("b-jan", "2026-01-14"), bank("b-feb", "2026-02-13"), bank("b-mar", "2026-03-16")));
    }

    @Test
    void anEarlyCardSideWhoseBankSideIsNotInTheFilesStaysUnpairedAndTakesNobodys() {
        // Checking's file starts in February: January's payment is in the card's file alone.
        assertEquals(Map.of(
                "jan", pays("citi"),
                "feb", pays("citi", "b-feb"), "b-feb", pays("citi", "feb"),
                "mar", pays("citi", "b-mar"), "b-mar", pays("citi", "mar")),
                among(card("jan", "2026-01-12"), card("feb", "2026-02-12"), card("mar", "2026-03-12"),
                        bank("b-feb", "2026-02-13"), bank("b-mar", "2026-03-16")));
        // What is left over inside the window is taken: nothing else speaks for it.
        assertEquals(Map.of("jan", pays("citi", "spare"), "spare", pays("citi", "jan"),
                "feb", pays("citi", "b-feb"), "b-feb", pays("citi", "feb")),
                among(card("jan", "2026-01-12"), card("feb", "2026-02-12"), bank("b-feb", "2026-02-13"),
                        bank("spare", "2026-03-30")));
    }

    @Test
    void aCardSideTakesItsClosestCandidateThenTheEarlierThenTheLowerKey() {
        assertEquals("near", among(card("c", "citi", 10, PAID), bank("far", 7, -PAID), bank("near", 12, -PAID))
                .get("c").others().getFirst());
        assertEquals("earlier", among(card("c", "citi", 10, PAID), bank("a-later", 12, -PAID),
                bank("earlier", 8, -PAID)).get("c").others().getFirst());
        assertEquals("a", among(card("c", "citi", 10, PAID), bank("b", 11, -PAID), bank("a", 11, -PAID))
                .get("c").others().getFirst());
    }

    @Test
    void ofTwoCardSidesTheCloserTakesTheOnlyCandidateThenTheEarlierThenTheLowerKey() {
        // The earlier card side is farther from the only debit and goes without.
        assertEquals(Map.of("c1", pays("citi"), "b", pays("apple", "c2"), "c2", pays("apple", "b")),
                among(card("c2", "apple", 12, PAID), card("c1", "citi", 8, PAID), bank("b", 12, -PAID)));
        // At the same distance, one before the debit and one after it, the earlier card side takes it.
        assertEquals(Map.of("c1", pays("citi", "b"), "b", pays("citi", "c1"), "c2", pays("apple")),
                among(card("c2", "apple", 12, PAID), card("c1", "citi", 8, PAID), bank("b", 10, -PAID)));
        assertEquals(Map.of("c1", pays("citi", "b"), "b", pays("citi", "c1"), "c2", pays("apple")),
                among(card("c2", "apple", 10, PAID), card("c1", "citi", 10, PAID), bank("b", 10, -PAID)));
    }

    @Test
    void twoCardsPaidTheSameAmountInTheSameWeekEachGetTheirOwnDebit() {
        assertEquals(Map.of(
                "citi-paid", pays("citi", "first"), "first", pays("citi", "citi-paid"),
                "apple-paid", pays("apple", "second"), "second", pays("apple", "apple-paid")),
                among(card("citi-paid", "citi", 9, PAID), card("apple-paid", "apple", 11, PAID),
                        bank("first", 10, -PAID), bank("second", 12, -PAID)));
    }

    @Test
    void aTransactionWithSeveralCopiesTakesOrIsTakenThatManyTimes() {
        assertEquals(Map.of("c", pays("citi", "near", "far"), "near", pays("citi", "c"),
                "far", pays("citi", "c")),
                among(copies(card("c", "citi", 10, PAID), 2), bank("far", 13, -PAID), bank("near", 11, -PAID),
                        bank("farthest", 14, -PAID)));
        // The debit that came twice serves two card sides and pays the card that took it first, which is the
        // one of its own day; of the two a day from it the later goes without.
        assertEquals(Map.of("c1", pays("citi", "b"), "c2", pays("apple", "b"), "c3", pays("citi"),
                "b", pays("apple", "c2", "c1")),
                among(card("c1", "citi", 9, PAID), card("c2", "apple", 10, PAID), card("c3", "citi", 11, PAID),
                        copies(bank("b", 10, -PAID), 2)));
        // Two copies on each side are one pair taken twice: nothing is left for the debit of the next day.
        assertEquals(Map.of("c", pays("citi", "b"), "b", pays("citi", "c")),
                among(copies(card("c", "citi", 10, PAID), 2), copies(bank("b", 10, -PAID), 2),
                        bank("next", 11, -PAID)));
        // Three copies take the two of the nearest and then the next.
        assertEquals(Map.of("c", pays("citi", "b", "next"), "b", pays("citi", "c"), "next", pays("citi", "c")),
                among(copies(card("c", "citi", 10, PAID), 3), copies(bank("b", 10, -PAID), 2),
                        bank("next", 11, -PAID)));
    }

    @Test
    void hiddenCopiesTakeNothingAndAreNotTaken() {
        assertEquals(Map.of("c", pays("citi")),
                among(copies(card("c", "citi", 10, PAID), 0), bank("b", 10, -PAID)));
        assertEquals(Map.of("c", pays("citi")),
                among(card("c", "citi", 10, PAID), copies(bank("b", 10, -PAID), 0)));
    }

    @Test
    void aReversedPaymentIsAPaymentAndPairsWithTheMoneyComingBack() {
        assertEquals(Map.of("c", pays("citi", "b"), "b", pays("citi", "c")),
                among(card("c", "citi", 10, -PAID), bank("b", 11, PAID)));
    }

    @Test
    void aTransactionDecidedByHandIsNeitherSide() {
        assertEquals(Map.of(), among(decided(card("c", "citi", 10, PAID)), bank("b", 10, -PAID)));
        assertEquals(Map.of("c", pays("citi", "next"), "next", pays("citi", "c")),
                among(card("c", "citi", 10, PAID), decided(bank("b", 10, -PAID)), bank("next", 13, -PAID)));
    }

    @Test
    void aPendingTransactionIsNeitherSide() {
        assertEquals(Map.of(), among(pending(card("c", "citi", 10, PAID)), bank("b", 10, -PAID)));
        assertEquals(Map.of("c", pays("citi")),
                among(card("c", "citi", 10, PAID), pending(bank("b", 10, -PAID))));
    }

    @Test
    void theBankSideIsOnAnotherAccountThatIsNoCreditCardAndIsNoCardSideItself() {
        Txn onCard = new Txn("b", "apple", AccountType.CREDIT_CARD, Status.POSTED, march(10), -PAID, 1, false,
                false);
        assertEquals(Map.of("c", pays("citi")), among(card("c", "citi", 10, PAID), onCard));
        Txn savings = new Txn("b", "savings", AccountType.SAVINGS, Status.POSTED, march(10), -PAID, 1, false,
                false);
        assertEquals(Map.of("c", pays("citi", "b"), "b", pays("citi", "c")),
                among(card("c", "citi", 10, PAID), savings));
        // A payment and its reversal on one card are two card sides, not each other's bank side.
        assertEquals(Map.of("c", pays("citi"), "back", pays("citi")),
                among(card("c", "citi", 10, PAID), card("back", "citi", 12, -PAID)));
        // Nor is another row of the card's own account, were the card configured as something else.
        Txn sameAccount = new Txn("b", "citi", AccountType.CHECKING, Status.POSTED, march(10), -PAID, 1, false,
                false);
        assertEquals(Map.of("c", pays("citi")), among(card("c", "citi", 10, PAID), sameAccount));
    }
}
