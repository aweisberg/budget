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

import static budget.core.rpc.ScreenCases.draft;
import static budget.core.rpc.ScreenCases.ref;
import static budget.core.rpc.ScreenCases.ruleId;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.app.BrowseService.Txn;
import budget.core.app.BrowseService.TxnQuery;
import budget.core.budget.Period;
import budget.core.model.AccountConfig;
import budget.core.model.AccountType;
import budget.core.rpc.Shown.Form;
import budget.core.rpc.Shown.Line;
import budget.core.rpc.Shown.Screen;
import budget.core.view.screens.TransactionsScreen;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;

/**
 * Card payments on the screens (03 §5), through the dispatcher, over the golden fixture: checking pays the Citi
 * card and the Apple card where its file reaches, and the Apple card's earlier payments have no other side.
 * Tests that only read share one copy; the one that decides works on its own.
 */
class CardPaymentScreensTest {
    private static final String PAYMENTS = "Card payments (not counted)";
    private static final String TRANSFERS = "Transfers (not counted)";
    private static final String MONEY_IN = "Money in (not counted)";
    private static final String NOT_FOUND = "Not found: no other account shows this amount within three months";
    private static final String CHECKING = "bofa-checking";
    private static final Params AUGUST = Params.month(ScreensFixture.MONTH);
    private static final Params CARD_IN_AUGUST = AUGUST.with("account", ScreensFixture.CARD);
    private static final Params CHECKING_IN_AUGUST = AUGUST.with("account", CHECKING);

    @TempDir
    static Path shared;
    static ScreensFixture f;
    static List<YearMonth> months;

    @TempDir
    Path tmp;

    @BeforeAll
    static void build() {
        f = ScreensFixture.samples(shared);
        Period range = f.browse.range(null, false).orElseThrow();
        months = new ArrayList<>();
        YearMonth last = YearMonth.from(range.last());
        for (YearMonth m = YearMonth.from(range.first()); !m.isAfter(last); m = m.plusMonths(1)) {
            months.add(m);
        }
    }

    @AfterAll
    static void close() {
        f.close();
    }

    /** The month's transactions. */
    private static Params in(YearMonth month) {
        return Params.month(month);
    }

    /** The month, as the budget and the report by month take it. */
    private static Params of(YearMonth month) {
        return Params.of("month", month.toString());
    }

    /** The row {@code Total} of a list; nothing for a list without transactions, which has no total rows. */
    private static long total(Screen screen) {
        return screen.totals().getOrDefault("Total", 0L);
    }

    /** The month's card payments over all accounts, as the service lists them. */
    private static List<Txn> payments(YearMonth month) {
        return f.browse.transactions(TxnQuery.of(Period.of(month))).stream().filter(t -> t.paying() != null).toList();
    }

    private static long sum(List<Txn> txns) {
        return txns.stream().mapToLong(Txn::totalCents).sum();
    }

    /**
     * Over all accounts no payment counts, and the row of payments is what the cards were paid: the cards' own
     * sides, with another side or without. The side that paid is listed as a payment and is in no total.
     */
    @Test
    void overAllAccountsTheTotalIsTheBudgetsSpendingAndTheRowOfPaymentsIsWhatTheCardsWerePaid() {
        int withARow = 0;
        int paying = 0;
        long cardsPaid = 0;
        for (YearMonth m : months) {
            Screen list = f.rpc.transactions(in(m));
            assertEquals(-f.rpc.ask("screen.budget", of(m)).screen().spending(), total(list), m.toString());

            List<Txn> held = payments(m);
            List<Txn> cards = held.stream().filter(t -> t.paying().cardSide()).toList();
            assertEquals(cards.isEmpty() ? null : sum(cards), list.totals().get(PAYMENTS), m.toString());
            assertEquals(List.of(), list.texts(), m.toString());
            withARow += cards.isEmpty() ? 0 : 1;
            paying += held.size() - cards.size();
            cardsPaid += sum(cards);
            for (Txn t : held) {
                Line row = list.list().row(t.key());
                assertEquals(List.of(t.paying().cardSide() ? "Card payment" : "Card payment: " + t.paying().name(),
                        "Card payment", "payment", "payment"), List.of(row.text("category"), row.text("kind"),
                                row.style("kind"), row.style("amount")), m.toString());
            }
        }
        assertEquals(List.of(28, 8), List.of(withARow, paying));
        assertTrue(cardsPaid > 0);
    }

    /**
     * August, in which checking pays the Citi card 328.45 and the Apple card 50.90, in the three views of
     * 03 §5.2 and in each narrowed to the card payments, which has the one total. Over all accounts both
     * sides of each payment are listed, the totals hold the cards' sides, and the narrowed list says so.
     */
    @Test
    void aMonthsPaymentsAreSummedOnceInEveryViewAndTheListOfPaymentsSaysThatItListsBothSides() {
        Params payments = Params.of("payments", true);
        Screen all = f.rpc.transactions(AUGUST);
        Screen narrowed = f.rpc.transactions(AUGUST.with(payments));
        assertEquals(37935, all.totals().get(PAYMENTS));
        assertEquals(List.of(Map.of("Total", 37935L), List.of(TransactionsScreen.BOTH_SIDES),
                "4 transactions, newest first", List.of(32845L, -32845L, -5090L, 5090L)),
                List.of(narrowed.totals(), narrowed.texts(), narrowed.status(), narrowed.list().data().stream()
                        .map(r -> r.cents("amount")).toList()));
        assertEquals(narrowed.list().ids(), all.list().data().stream()
                .filter(r -> r.text("kind").equals("Card payment")).map(Line::id).toList());

        // One card: its payments are apart from its total, and narrowed to them they are the total.
        Screen card = f.rpc.transactions(CARD_IN_AUGUST);
        Screen ofCard = f.rpc.transactions(CARD_IN_AUGUST.with(payments));
        assertEquals(32845, card.totals().get(PAYMENTS));
        assertEquals(List.of(Map.of("Total", 32845L), List.of(), List.of(f.august(13, "AUTOPAY"))),
                List.of(ofCard.totals(), ofCard.texts(), ofCard.list().ids()));

        // Checking only: what it paid the cards is spending, in its total, and no row is apart.
        Screen checking = f.rpc.transactions(CHECKING_IN_AUGUST);
        Screen ofChecking = f.rpc.transactions(CHECKING_IN_AUGUST.with(payments));
        assertNull(checking.totals().get(PAYMENTS));
        assertEquals(List.of(Map.of("Total", -37935L), List.of(), 2),
                List.of(ofChecking.totals(), ofChecking.texts(), ofChecking.list().ids().size()));
        assertTrue(ofChecking.list().ids().contains(f.augustPayment()));
        assertEquals(total(checking), checking.list().data().stream()
                .filter(r -> Set.of("Spend", "Refund", "Card payment").contains(r.text("kind")))
                .mapToLong(r -> r.cents("amount")).sum());
    }

    /**
     * The view rule (03 §5.2). The side of a payment that paid counts in its own account's view and not over
     * all accounts, so the views of the accounts add up to the view of all of them plus those sides. A card's
     * view counts none of its payments. Counted or not, a payment is shown as one.
     */
    @Test
    void theSingleAccountViewsAddUpToAllAccountsPlusWhatWasPaidToTheCards() {
        long paidInAll = 0;
        for (YearMonth m : months) {
            List<Txn> held = payments(m);
            List<Txn> paid = held.stream().filter(t -> !t.paying().cardSide()).toList();
            paidInAll += sum(paid);
            long accounts = 0;
            for (AccountConfig a : ScreensFixture.ACCOUNTS) {
                Screen list = f.rpc.transactions(in(m).with("account", a.id()));
                accounts += total(list);
                List<Txn> own = held.stream().filter(t -> t.accountId().equals(a.id())).toList();
                String where = a.id() + " in " + m;
                if (a.type() == AccountType.CREDIT_CARD) {
                    assertTrue(own.stream().allMatch(t -> t.paying().cardSide()), where);
                    assertEquals(own.isEmpty() ? null : sum(own), list.totals().get(PAYMENTS), where);
                } else {
                    assertEquals(paid, own, where);
                    assertNull(list.totals().get(PAYMENTS), where);
                    for (Txn t : own) {
                        Line row = list.list().row(t.key());
                        assertEquals(List.of("Card payment: " + t.paying().name(), "Card payment", "payment"),
                                List.of(row.text("category"), row.text("kind"), row.style("kind")), where);
                    }
                }
            }
            assertEquals(total(f.rpc.transactions(in(m))) + sum(paid), accounts, m.toString());
        }
        assertTrue(paidInAll < 0);
    }

    @Test
    void aPaymentNamesTheCardItPaysAndOpensItsOtherSide() {
        String received = f.august(13, "AUTOPAY");
        String paid = f.augustPayment();
        Screen card = f.rpc.transaction(received);
        Screen checking = f.rpc.transaction(paid);
        assertEquals(List.of("Card payment", "Citi Card", checking.title() + " · Aug 13, 2024 · BofA Checking",
                "The statement, which calls it a payment"), List.of(card.detail().get("Category"),
                card.detail().get("Pays"), card.detail().get("Other side"), card.detail().get("Decided by")));
        assertEquals(List.of("Card payment: Citi Card", "Citi Card", "Citi autopay · Aug 13, 2024 · Citi Card",
                "The card's statement: this is the other side of a payment it shows"),
                List.of(checking.detail().get("Category"), checking.detail().get("Pays"),
                        checking.detail().get("Other side"), checking.detail().get("Decided by")));
        for (Screen screen : List.of(card, checking)) {
            assertEquals(List.of("Open other side", "P", "screen"), List.of(
                    screen.action("other_side").get("label").stringValue(),
                    screen.action("other_side").get("key").stringValue(),
                    screen.action("other_side").get("scope").stringValue()));
            assertNull(screen.detail().get("The rules say"));
            assertEquals(screen.keys().size(), Set.copyOf(screen.keys()).size());
        }
        Shown opened = f.rpc.follow(card.call("other_side"));
        assertEquals("push", opened.nav());
        assertEquals(checking, opened.screen());
        assertEquals(card, f.rpc.follow(checking.call("other_side")).screen());

        // The Apple card's payment of July 2022 is from before checking's file starts.
        Txn early = payments(YearMonth.parse("2022-07")).getFirst();
        Screen unpaired = f.rpc.transaction(early.key());
        assertEquals(List.of("Card payment", "Apple Card", NOT_FOUND), List.of(unpaired.detail().get("Category"),
                unpaired.detail().get("Pays"), unpaired.detail().get("Other side")));
        assertFalse(unpaired.actionIds().contains("other_side"));
        assertFalse(f.rpc.transaction(f.august(5, "ZEBUMUS")).actionIds().contains("other_side"));
    }

    @Test
    void aDecisionOnEitherSideCountsItAndFreesTheOtherUntilItIsCleared() {
        try (ScreensFixture e = ScreensFixture.samples(tmp)) {
            String received = e.august(13, "AUTOPAY");
            String paid = e.augustPayment();
            String groceries = Long.toString(e.category("Groceries"));
            List<Params> views = List.of(AUGUST, CARD_IN_AUGUST, CHECKING_IN_AUGUST);
            List<Map<String, Long>> before = views.stream().map(v -> e.rpc.transactions(v).totals()).toList();
            Map<String, Long> all = before.get(0);
            Map<String, Long> card = before.get(1);
            Map<String, Long> checking = before.get(2);
            assertEquals(List.of(Set.of("Total", PAYMENTS, TRANSFERS, "Excluded (not counted)", MONEY_IN),
                    Set.of("Total", PAYMENTS, "Excluded (not counted)"), Set.of("Total", TRANSFERS, MONEY_IN)),
                    before.stream().map(Map::keySet).toList());
            assertEquals(List.of(37935L, 32845L), List.of(all.get(PAYMENTS), card.get(PAYMENTS)));

            // The card's side by hand: it is a credit like any other, and checking's side falls to its rule.
            Form form = e.rpc.ask("txn.categorize.form", ref(received)).form();
            assertEquals("", form.value("category").stringValue());
            JsonNode last = form.field("category").get("options").get(form.options("category").size() - 1);
            assertEquals("{\"value\":\"\",\"label\":\"No decision (leave it a card payment)\","
                    + "\"hint\":\"left to itself it is a card payment\"}", last.toString());
            assertEquals("Categorized as Groceries.",
                    e.rpc.submit(form.submit(), Params.of("category", groceries)).said());
            assertEquals(List.of(
                    with(all, "Total", all.get("Total") + 32845, TRANSFERS, all.get(TRANSFERS) - 32845,
                            PAYMENTS, all.get(PAYMENTS) - 32845),
                    with(card, "Total", card.get("Total") + 32845, PAYMENTS, null),
                    with(checking, "Total", checking.get("Total") + 32845, TRANSFERS,
                            checking.get(TRANSFERS) - 32845)),
                    views.stream().map(v -> e.rpc.transactions(v).totals()).toList());
            Screen decided = e.rpc.transaction(received);
            assertEquals(List.of("Groceries", "Your decision", "Card payment"), List.of(
                    decided.detail().get("Category"), decided.detail().get("Decided by"),
                    decided.detail().get("Left to itself")));
            assertNull(decided.detail().get("Pays"));
            assertFalse(decided.actionIds().contains("other_side"));
            Screen freed = e.rpc.transaction(paid);
            assertEquals(List.of("Account Transfers", "Rule 7"),
                    List.of(freed.detail().get("Category"), freed.detail().get("Decided by")));
            assertFalse(freed.actionIds().contains("other_side"));
            assertEquals("Left to itself: a card payment.",
                    e.rpc.ask("txn.categorize", ref(received).with("values", Params.of("category", ""))).said());
            assertEquals(before, views.stream().map(v -> e.rpc.transactions(v).totals()).toList());

            // Checking's side by hand: it counts everywhere, and the card's payment, which has no other side
            // now, is in the row of payments as before.
            Form paying = e.rpc.ask("txn.categorize.form", ref(paid)).form();
            assertEquals("left to itself it is a card payment that pays Citi Card", paying.field("category")
                    .get("options").get(paying.options("category").size() - 1).get("hint").stringValue());
            assertEquals("Categorized as Groceries.",
                    e.rpc.submit(paying.submit(), Params.of("category", groceries)).said());
            assertEquals(List.of(with(all, "Total", all.get("Total") - 32845), card, checking),
                    views.stream().map(v -> e.rpc.transactions(v).totals()).toList());
            assertEquals("Groceries", e.rpc.transactions(CHECKING_IN_AUGUST).list().row(paid).text("category"));
            Screen alone = e.rpc.transaction(received);
            assertEquals(List.of("Card payment", NOT_FOUND),
                    List.of(alone.detail().get("Category"), alone.detail().get("Other side")));
            assertEquals("Card payment: Citi Card", e.rpc.transaction(paid).detail().get("Left to itself"));

            // Excluded by hand it keeps the category it was given, and included again it still has it.
            Params excluded = Params.of("reason", Long.toString(e.category("Reimbursed")), "note", "");
            List<Map<String, Long>> byHand = views.stream().map(v -> e.rpc.transactions(v).totals()).toList();
            assertEquals("Excluded: Reimbursed.", e.rpc.ask("txn.exclude", ref(paid).with("values", excluded)).said());
            Form include = e.rpc.ask("txn.exclude.form", ref(paid)).form();
            assertEquals("Including it again leaves it in Groceries, the category you gave it.",
                    include.lines().get(2));
            assertEquals("Included again: Groceries.", e.rpc.submit(include.submit(), Params.of()).said());
            assertEquals(byHand, views.stream().map(v -> e.rpc.transactions(v).totals()).toList());

            // Excluded with no category of its own it is no payment either, and including it again makes it one.
            e.rpc.ask("txn.categorize", ref(paid).with("values", Params.of("category", "")));
            assertEquals(before, views.stream().map(v -> e.rpc.transactions(v).totals()).toList());
            assertEquals("Excluded: Reimbursed.", e.rpc.ask("txn.exclude", ref(paid).with("values", excluded)).said());
            assertEquals(List.of("Account Transfers", NOT_FOUND),
                    List.of(e.rpc.transaction(paid).detail().get("Category"),
                            e.rpc.transaction(received).detail().get("Other side")));
            include = e.rpc.ask("txn.exclude.form", ref(paid)).form();
            assertEquals("Including it again makes it a card payment again.", include.lines().get(2));
            assertEquals("Included again: a card payment.", e.rpc.submit(include.submit(), Params.of()).said());
            assertEquals(before, views.stream().map(v -> e.rpc.transactions(v).totals()).toList());
            assertEquals(f.rpc.transaction(received).detail(), e.rpc.transaction(received).detail());
        }
    }

    /**
     * Nothing lines a payment up with the end of a month. An invented ledger: the card receives 500.00 on
     * 30 March and checking pays it on 2 April. Each side is in the month of its own date, so over all
     * accounts March's row of payments is what the card was paid, and April, which lists the side that paid,
     * has no such row.
     */
    @Test
    void aPairAcrossAMonthEndPutsEachSideInItsOwnMonth() {
        try (ScreensFixture e = ScreensFixture.empty(tmp)) {
            e.offer("2026-04-10T14:00:00Z", ("""
                    Description,,Summary Amt.
                    Beginning balance as of 03/25/2026,,"5,000.00"
                    Total credits,,"0.00"
                    Total debits,,"-540.00"
                    Ending balance as of 04/10/2026,,"4,460.00"

                    Date,Description,Amount,Running Bal.
                    03/25/2026,Beginning balance as of 03/25/2026,,"5,000.00"
                    03/28/2026,"INVENTED GROCER","-40.00","4,960.00"
                    04/02/2026,"PINEGATE AUTOPAY DES:PAYMENT ID:1 INDN:JORDAN SAMPLE CO ID:2 WEB","-500.00","4,460.00"
                    """).getBytes(StandardCharsets.UTF_8), "checking.csv");
            e.offer("2026-04-11T14:00:00Z", ("""
                    Status,Date,Description,Debit,Credit
                    Cleared,04/03/2026,"INVENTED DINER",21.50,
                    Cleared,03/30/2026,"AUTOPAY 480922317745013RAUTOPAY AUTO-PMT",,-500.00
                    Cleared,03/29/2026,"INVENTED CAFE",4.00,
                    """).getBytes(StandardCharsets.UTF_8), "card.csv", ScreensFixture.CARD);
            String received = e.text("SELECT key AS v FROM txn_current WHERE amount_cents = 50000");
            String paid = e.text("SELECT key AS v FROM txn_current WHERE amount_cents = -50000");
            Params march = Params.month("2026-03");
            Params april = Params.month("2026-04");

            Screen card = e.rpc.transaction(received);
            Screen checking = e.rpc.transaction(paid);
            assertEquals(List.of("Card payment", checking.title() + " · Apr 2, 2026 · BofA Checking"),
                    List.of(card.detail().get("Category"), card.detail().get("Other side")));
            assertEquals(List.of("Card payment: Citi Card", card.title() + " · Mar 30, 2026 · Citi Card"),
                    List.of(checking.detail().get("Category"), checking.detail().get("Other side")));
            assertEquals(checking, e.rpc.follow(card.call("other_side")).screen());
            assertEquals(card, e.rpc.follow(checking.call("other_side")).screen());

            // Over all accounts neither side counts, and the budget's spending holds neither.
            assertEquals(Map.of("Total", -4400L, PAYMENTS, 50000L), e.rpc.transactions(march).totals());
            Screen inApril = e.rpc.transactions(april);
            assertEquals(Map.of("Total", -2150L), inApril.totals());
            assertEquals(List.of("Card payment", -50000L),
                    List.of(inApril.list().row(paid).text("kind"), inApril.list().row(paid).cents("amount")));
            // Narrowed to the payments, March has the card's side and April the side that paid, in no total.
            Screen ofMarch = e.rpc.transactions(march.with("payments", true));
            Screen ofApril = e.rpc.transactions(april.with("payments", true));
            assertEquals(List.of(Map.of("Total", 50000L), List.of(), Map.of("Total", 0L),
                    List.of(TransactionsScreen.BOTH_SIDES)),
                    List.of(ofMarch.totals(), ofMarch.texts(), ofApril.totals(), ofApril.texts()));
            assertEquals(List.of(4400L, 2150L), List.of(
                    e.rpc.ask("screen.budget", Params.of("month", "2026-03")).screen().spending(),
                    e.rpc.ask("screen.budget", Params.of("month", "2026-04")).screen().spending()));

            // Checking's own view counts what it paid, in April; the card's counts what it received in no month.
            assertEquals(List.of(Map.of("Total", -4000L), Map.of("Total", -50000L)),
                    List.of(e.rpc.transactions(march.with("account", CHECKING)).totals(),
                            e.rpc.transactions(april.with("account", CHECKING)).totals()));
            assertEquals(List.of(Map.of("Total", -400L, PAYMENTS, 50000L), Map.of("Total", -2150L)),
                    List.of(e.rpc.transactions(march.with("account", ScreensFixture.CARD)).totals(),
                            e.rpc.transactions(april.with("account", ScreensFixture.CARD)).totals()));
        }
    }

    /** A file that decides checking's side of a payment says so, and applying it changes what it said. */
    @Test
    void aFileThatDecidesAPaymentShowsItAsOneAndThenAsItsCategory() {
        try (ScreensFixture e = ScreensFixture.samples(tmp)) {
            String paid = e.augustPayment();
            String file = e.export.export().replace("decisions:\n",
                    "decisions:\n  - key: \"" + paid + "\"\n    category: \"Groceries\"\n");
            Form form = e.rpc.follow(e.rpc.ask("ui.home").screen().call("apply")).form();
            Screen plan = e.rpc.submit(form.submit(), ScreenCases.file("decided.yaml", file)).screen();
            assertEquals(List.of("Card payment: Citi Card → Groceries"),
                    plan.listWith("statement").column("category"));
            assertEquals(List.of(paid), plan.listWith("statement").ids());

            assertEquals("Applied 1 change; 1 transaction changed. A snapshot was taken first.",
                    e.rpc.follow(plan.call("apply")).said("pop"));
            assertEquals(37935, e.rpc.transactions(AUGUST).totals().get(PAYMENTS));
            assertEquals("Groceries", e.rpc.transaction(paid).detail().get("Category"));
        }
    }

    /** {@code totals} with each label given set to its amount, or taken out for null. */
    private static Map<String, Long> with(Map<String, Long> totals, Object... labelsAndCents) {
        Map<String, Long> out = new LinkedHashMap<>(totals);
        for (int i = 0; i < labelsAndCents.length; i += 2) {
            if (labelsAndCents[i + 1] == null) {
                out.remove((String) labelsAndCents[i]);
            } else {
                out.put((String) labelsAndCents[i], (Long) labelsAndCents[i + 1]);
            }
        }
        return out;
    }

    /**
     * Every screen that counts or lists what has no category, against the unfiltered lists: a payment has no
     * category either, nor has money in that nothing names, and they are in none of them. An excluded
     * transaction without a category is listed with the uncategorized and is in no count and no amount.
     */
    @Test
    void noPaymentAndNoMoneyInIsUncategorizedOnAnyScreen() {
        Set<String> paymentKeys = new HashSet<>();
        long uncategorized = 0;
        long twice = 0;
        long moneyIn = 0;
        for (YearMonth m : months) {
            List<Line> rows = f.rpc.transactions(in(m)).list().data();
            List<Line> listed = rows.stream().filter(r -> r.text("category").equals("Uncategorized")).toList();
            List<Line> without = listed.stream().filter(r -> !r.text("kind").startsWith("Excluded: ")).toList();
            List<String> held = payments(m).stream().map(Txn::key).toList();
            paymentKeys.addAll(held);
            uncategorized += without.size();
            twice += rows.stream().filter(r -> r.text("kind").startsWith("Excluded: ") && !listed.contains(r)).count();
            moneyIn += rows.stream().filter(r -> r.text("category").equals("Money in")).count();
            assertEquals(List.of(), without.stream().filter(r -> !Set.of("Spend", "Refund").contains(r.text("kind")))
                    .toList(), m.toString());
            assertEquals(held, rows.stream().filter(r -> r.text("category").startsWith("Card payment"))
                    .map(Line::id).toList(), m.toString());

            // The list's two filters.
            assertEquals(listed.stream().map(Line::id).toList(),
                    f.rpc.transactions(in(m).with("uncategorized", true)).list().ids(), m.toString());
            assertEquals(held, f.rpc.transactions(in(m).with("payments", true)).list().ids(), m.toString());

            // The budget screen: the amount, the count beside it, and the row that opens them.
            Screen budget = f.rpc.ask("screen.budget", of(m)).screen();
            long spent = -without.stream().mapToLong(r -> r.cents("amount")).sum();
            assertEquals(spent, budget.stat("Uncategorized"), m.toString());
            // The count is of the transactions with an amount: one of nothing at all is listed and not counted.
            long amounts = without.stream().filter(r -> r.cents("amount") != 0).count();
            JsonNode note = budget.stats().get("Uncategorized").get("note");
            assertEquals(amounts == 0 ? null : amounts == 1 ? "1 transaction" : amounts + " transactions",
                    note == null ? null : note.stringValue(), m.toString());
            Line row = budget.lists().stream().map(l -> l.row("uncategorized")).filter(r -> r != null).findFirst()
                    .orElse(null);
            assertEquals(amounts == 0 ? null : spent, row == null ? null : row.cents("spent"), m.toString());

            // The spending report's column of the month.
            Line reported = f.rpc.ask("screen.spending", of(m).with("months", 1)).screen().list()
                    .row("uncategorized");
            assertEquals(spent, reported == null ? 0 : reported.cents("m" + m), m.toString());
        }
        assertEquals(List.of(39, 4L), List.of(paymentKeys.size(), moneyIn));

        // The dashboard: its count over every month, and its month's amount.
        Screen home = f.rpc.ask("ui.home").screen();
        JsonNode counts = home.blocks("stats").getLast().get("items");
        assertEquals(uncategorized, Shown.number(counts.get(1).get("value")));
        YearMonth newest = months.getLast();
        assertEquals(f.rpc.ask("screen.budget", of(newest)).screen().stat("Uncategorized"), home.stat("Uncategorized"));

        // The categories screen: what the categories hold, what has none, the payments and the money in are
        // everything. An excluded transaction is held by its reason, and one with a category by that as well.
        long inCategories = f.rpc.ask("screen.categories").screen().list().data().stream()
                .mapToLong(r -> r.number("transactions")).sum();
        assertEquals(Shown.number(counts.get(0).get("value")),
                inCategories - twice + uncategorized + paymentKeys.size() + moneyIn);

        // A rule: the payments it names are listed as payments, and a rule that is tried changes none.
        Screen rule = f.rpc.ask("screen.rule", ScreenCases.rule(ruleId(f, "Citi autopay"))).screen();
        assertEquals(List.of("Card payment", "Card payment", "Card payment", "Card payment", "Card payment"),
                rule.list().column("category"));
        assertTrue(paymentKeys.containsAll(rule.list().ids()));
        Screen preview = f.rpc.ask("rule.preview", draft(List.of("description", "contains", "AUTOPAY"),
                Long.toString(f.category("Groceries")), "", "")).screen();
        List<Line> matched = preview.list().data();
        List<Line> kept = matched.stream().filter(r -> paymentKeys.contains(r.id())).toList();
        assertEquals(Set.of("Card payment", "Card payment: Citi Card"),
                Set.copyOf(kept.stream().map(r -> r.text("category")).toList()));
        assertEquals(kept.size() + " of the matches are card payments and stay so: no rule gives a payment a "
                + "category.", Shown.texts(preview.blocks("text").getFirst().get("lines")).getFirst());
        assertTrue(kept.size() < matched.size());
        matched.stream().filter(r -> !kept.contains(r))
                .forEach(r -> assertTrue(r.text("category").endsWith(" → Groceries"), r.text("category")));
    }
}
