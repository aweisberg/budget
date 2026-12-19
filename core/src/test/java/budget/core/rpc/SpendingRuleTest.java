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

package budget.core.rpc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.rpc.Shown.Line;
import budget.core.rpc.Shown.Screen;
import java.nio.file.Path;
import java.time.YearMonth;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * What counts (03 §5.5), from first principles: over the committed samples with no rule, decision or budget,
 * spending is added up here from the current transactions in the design's own words, and every screen that
 * shows it must show that number. Nothing of the sum goes through the code under test but which rows are
 * card payments and which card each pays, read from {@code txn_class}.
 */
class SpendingRuleTest {
    /** A current transaction as the tables have it; {@code pays} is the card a payment pays, null otherwise. */
    private record Row(String account, boolean card, YearMonth month, long cents, String pays) {}

    @TempDir
    static Path home;
    static ScreensFixture f;
    static List<Row> rows;
    static Set<String> accounts;
    static Set<YearMonth> months;

    @BeforeAll
    static void build() {
        f = ScreensFixture.unruled(home);
        rows = f.db.read(sql -> sql.query("SELECT t.account_id, a.type, substr(t.date, 1, 7) AS month, "
                + "t.amount_cents * t.count AS cents, k.paid_account FROM txn_current t "
                + "JOIN account a ON a.id = t.account_id JOIN txn_class k ON k.txn_key = t.key",
                r -> new Row(r.str("account_id"), r.str("type").equals("credit_card"),
                        YearMonth.parse(r.str("month")), r.lng("cents"), r.str("paid_account"))));
        accounts = rows.stream().map(Row::account).collect(Collectors.toCollection(TreeSet::new));
        months = rows.stream().map(Row::month).collect(Collectors.toCollection(TreeSet::new));
    }

    @AfterAll
    static void close() {
        f.close();
    }

    /**
     * The rule: a card's rows that are no payment count, the purchases and the credits alike; another
     * account's debits count unless they pay a card in the view; nothing else counts.
     */
    private static boolean counts(Row r, Set<String> view) {
        if (r.card()) {
            return r.pays() == null;
        }
        return r.cents() < 0 && (r.pays() == null || !view.contains(r.pays()));
    }

    /** What the accounts of the view spent in the month: the spends less the refunds. */
    private static long spending(YearMonth month, Set<String> view) {
        return -rows.stream().filter(r -> r.month().equals(month) && view.contains(r.account()))
                .filter(r -> counts(r, view)).mapToLong(Row::cents).sum();
    }

    /** The row {@code Total} of the month's list of transactions, of one account or of all. */
    private static long total(YearMonth month, String account) {
        Params params = Params.month(month);
        Screen list = f.rpc.ask("screen.transactions", account == null ? params : params.with("account", account))
                .screen();
        return list.totals().getOrDefault("Total", 0L);
    }

    private static long count(Predicate<Row> held) {
        return rows.stream().filter(held).count();
    }

    @Test
    void theSamplesHoldEveryCaseOfTheRule() {
        assertEquals(List.of(4, 36), List.of(accounts.size(), months.size()));
        assertEquals(1, accounts.stream().filter(a -> count(r -> r.account().equals(a) && !r.card()) > 0).count(),
                "one account is no card");
        assertTrue(count(r -> r.card() && r.pays() == null && r.cents() < 0) > 0, "purchases");
        assertTrue(count(r -> r.card() && r.pays() == null && r.cents() > 0) > 0, "credits on a card");
        assertTrue(count(r -> r.card() && r.pays() != null) > 0, "the card side of payments");
        assertTrue(count(r -> !r.card() && r.pays() != null && r.cents() < 0) > 0, "the side that paid");
        assertTrue(count(r -> !r.card() && r.pays() == null && r.cents() < 0) > 0, "what checking paid directly");
        assertTrue(count(r -> !r.card() && r.pays() == null && r.cents() > 0) > 0, "money that came in");
        assertEquals(0, count(r -> !r.card() && r.pays() != null && r.cents() > 0),
                "no payment came back to checking, which the rule's words do not speak of");
    }

    @Test
    void theTotalOfEveryMonthsListIsTheSpendsLessTheRefundsOverAllAccountsAndForEachAccountAlone() {
        long spent = 0;
        for (YearMonth m : months) {
            assertEquals(-spending(m, accounts), total(m, null), m.toString());
            for (String account : accounts) {
                assertEquals(-spending(m, Set.of(account)), total(m, account), account + " in " + m);
            }
            spent += spending(m, accounts);
        }
        assertTrue(spent > 0);
    }

    @Test
    void overAllAccountsItIsTheBudgetScreensSpendingAndTheReportsColumn() {
        YearMonth last = months.stream().reduce((a, b) -> b).orElseThrow();
        Line reported = f.rpc.ask("screen.spending", Params.of("month", last.toString(), "months", months.size()))
                .screen().list().totals().getFirst();
        assertEquals("Total", reported.text("category"));
        for (YearMonth m : months) {
            long spent = spending(m, accounts);
            Screen budget = f.rpc.ask("screen.budget", Params.of("month", m.toString())).screen();
            assertEquals(spent, budget.spending(), m.toString());
            assertEquals(spent, budget.stat("Uncategorized"), "nothing has a category: " + m);
            assertEquals(spent, reported.cents("m" + m), m.toString());
        }
        assertEquals(months.stream().mapToLong(m -> spending(m, accounts)).sum(), reported.cents("total"));
    }
}
