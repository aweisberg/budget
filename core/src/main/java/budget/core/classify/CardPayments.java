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

import budget.core.ingest.Status;
import budget.core.model.AccountType;
import java.time.LocalDate;
import java.time.Period;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Card payments (03 §5.1): which of the current transactions are a side of one, and the card each pays.
 *
 * <p>The card side is what its format calls a payment. Its bank side is found by pairing: a transaction of the
 * opposite amount on another account that is no credit card, dated no more than {@link #WINDOW} before or
 * after it. Of all such pairs of a card side and a candidate the one fewest days apart is taken first; ties
 * by the card side's date, then its key, then the candidate's date, then its key. A pair is taken while both
 * sides have a copy left, so a transaction with n copies that count takes, or is taken by, up to n. A pending
 * transaction, and one decided by hand, is neither side.
 *
 * <p>A card side stays a payment when nothing pairs with it. A candidate is a payment once any of its copies
 * is taken, and pays the card that took it first.
 */
public final class CardPayments {
    /** The most between the two sides of a payment: three calendar months, counted from the card side. */
    public static final Period WINDOW = Period.ofMonths(3);

    private CardPayments() {}

    /**
     * A current transaction as pairing sees it. {@code copies} of its count are not hidden; {@code byFormat}
     * says its format calls it the card side of a payment; {@code decided} that a manual decision gives it a
     * category or a reason for exclusion ({@link Manual#decides}).
     */
    public record Txn(String key, String accountId, AccountType accountType, Status status, LocalDate date,
            long amountCents, int copies, boolean byFormat, boolean decided) {
        /** The same transaction with no manual decision on its category. */
        public Txn undecided() {
            return new Txn(key, accountId, accountType, status, date, amountCents, copies, byFormat, false);
        }
    }

    /**
     * One side of a payment: the card it pays, and the keys of the transactions that are its other side, in the
     * order they were paired; none for a card side that found no bank side. The card side is the one on the
     * account that is paid.
     */
    public record Payment(String paidAccount, List<String> others) {
        public Payment {
            others = List.copyOf(others);
        }
    }

    /** The payments among {@code txns}, by transaction key. */
    public static Map<String, Payment> among(Collection<Txn> txns) {
        return among(txns, WINDOW);
    }

    /** The payments among {@code txns} were the two sides at most {@code window} apart: for a diagnostic. */
    public static Map<String, Payment> among(Collection<Txn> txns, Period window) {
        List<Txn> eligible = txns.stream().filter(t -> t.status() == Status.POSTED && !t.decided()).toList();
        Map<Long, List<Txn>> candidates = new HashMap<>();
        Map<String, Integer> left = new HashMap<>();
        for (Txn t : eligible) {
            boolean candidate = !t.byFormat() && t.accountType() != AccountType.CREDIT_CARD && t.copies() > 0;
            if (candidate) {
                candidates.computeIfAbsent(t.amountCents(), cents -> new ArrayList<>()).add(t);
            }
            if (candidate || t.byFormat()) {
                left.put(t.key(), t.copies());
            }
        }
        Map<String, Set<String>> others = new HashMap<>();
        Map<String, String> paid = new HashMap<>();
        List<Pair> pairs = new ArrayList<>();
        for (Txn card : eligible) {
            if (!card.byFormat()) {
                continue;
            }
            paid.put(card.key(), card.accountId());
            others.put(card.key(), new LinkedHashSet<>());
            LocalDate first = card.date().minus(window);
            LocalDate last = card.date().plus(window);
            for (Txn bank : candidates.getOrDefault(-card.amountCents(), List.of())) {
                if (!bank.accountId().equals(card.accountId()) && !bank.date().isBefore(first)
                        && !bank.date().isAfter(last)) {
                    pairs.add(new Pair(card, bank, Math.abs(ChronoUnit.DAYS.between(card.date(), bank.date()))));
                }
            }
        }
        pairs.sort(Pair.CLOSEST_FIRST);
        for (Pair pair : pairs) {
            Txn card = pair.card();
            Txn bank = pair.bank();
            int taken = Math.min(left.get(card.key()), left.get(bank.key()));
            if (taken > 0) {
                left.merge(card.key(), -taken, Integer::sum);
                left.merge(bank.key(), -taken, Integer::sum);
                others.get(card.key()).add(bank.key());
                paid.putIfAbsent(bank.key(), card.accountId());
                others.computeIfAbsent(bank.key(), key -> new LinkedHashSet<>()).add(card.key());
            }
        }
        Map<String, Payment> out = new HashMap<>();
        for (Txn t : eligible) {
            if (paid.containsKey(t.key())) {
                out.put(t.key(), new Payment(paid.get(t.key()), List.copyOf(others.get(t.key()))));
            }
        }
        return out;
    }

    /** A card side and a candidate for its bank side inside the window, {@code days} apart. */
    private record Pair(Txn card, Txn bank, long days) {
        static final Comparator<Pair> CLOSEST_FIRST = Comparator.comparingLong(Pair::days)
                .thenComparing(p -> p.card().date()).thenComparing(p -> p.card().key())
                .thenComparing(p -> p.bank().date()).thenComparing(p -> p.bank().key());
    }
}
