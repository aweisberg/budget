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

import budget.core.rpc.Shown.Line;
import budget.core.rpc.Shown.Screen;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The kind of every transaction on the screens (03 §5.5), through the dispatcher, over the invented month of
 * {@link ScreensFixture#kinds}: what each row is called, the style of its kind and amount, and which total it
 * is in, on checking, on the card and over both.
 */
class KindScreensTest {
    private static final Params MARCH = Params.month("2026-03");
    private static final Params OF_MARCH = Params.of("month", "2026-03");

    @TempDir
    static Path home;
    static ScreensFixture f;

    @BeforeAll
    static void build() {
        f = ScreensFixture.kinds(home);
    }

    @AfterAll
    static void close() {
        f.close();
    }

    /** A row as {@code description: amount, kind, category}, then the styles of those three cells. */
    private static String shown(Line row) {
        return row.text("description").split(" DES:")[0] + ": " + row.text("amount") + ", " + row.text("kind") + ", "
                + row.text("category") + " [" + row.style("amount") + "|" + row.style("kind") + "|"
                + row.style("category") + "]";
    }

    private static List<String> shown(Screen screen) {
        return screen.list().lines().stream()
                .map(l -> l.kind().equals("data") ? shown(l) : l.text("merchant") + ": " + l.text("amount") + " ["
                        + l.style("merchant") + "|" + l.style("amount") + "]").toList();
    }

    @Test
    void checkingShowsMoneyInATransferThePaymentItMadeASpendAndARefundAndCountsWhatItPaidOut() {
        Screen checking = f.rpc.transactions(MARCH.with("account", "bofa-checking"));
        assertEquals(List.of("merchant", "amount", "kind", "category", "date", "account", "description"),
                checking.list().fields());
        assertEquals(List.of(
                "Interest Earned: $0.15, Money in, Money in [money_in|money_in|]",
                "INVENTED HARDWARE RETURN: $45.00, Refund, Home Care [good|good|]",
                "FERNWAY BROKERAGE: -$1,000.00, Transfer, Account Transfers [transfer|transfer|]",
                "PINEGATE MILLS: $2,510.00, Money in, Money in [money_in|money_in|]",
                "INVENTED CARD: -$129.50, Card payment, Card payment: Citi Card [payment|payment|]",
                "HARBOR PROPERTY: -$800.00, Spend, Uncategorized [||]",
                // The rent and the card's payment less the return: the payment counts where its card is not.
                "Total: -$884.50 [strong|strong]",
                "Transfers (not counted): -$1,000.00 [transfer|transfer]",
                "Money in (not counted): $2,510.15 [money_in|money_in]"), shown(checking));
    }

    @Test
    void aSearchForAKindFindsTheRowsThatSayIt() {
        Screen all = Searches.everything(f.rpc);
        assertEquals(f.rpc.transactions(MARCH).list().ids(), all.list().ids());
        Searches.eachKindFindsTheRowsThatSayIt(f.rpc, all);
    }

    @Test
    void theCardShowsItsPaymentApartAndCountsItsCreditAsARefund() {
        assertEquals(List.of(
                "INVENTED DINER: -$21.50, Excluded: Reimbursed, Uncategorized [struck|struck|struck]",
                "INVENTED BOOKSHOP: $30.00, Refund, Uncategorized [good|good|]",
                "AUTOPAY 480922317745013RAUTOPAY AUTO-PMT: $129.50, Card payment, Card payment [payment|payment|]",
                "INVENTED BOOKSHOP: -$30.00, Spend, Uncategorized [||]",
                "INVENTED CAFE: -$4.75, Spend, Uncategorized [||]",
                "INVENTED GROCER: -$64.20, Spend, Uncategorized [||]",
                "Total: -$68.95 [strong|strong]",
                "Card payments (not counted): $129.50 [payment|payment]",
                "Excluded (not counted): -$21.50 [excluded|excluded]"),
                shown(f.rpc.transactions(MARCH.with("account", ScreensFixture.CARD))));
    }

    @Test
    void overBothNoSideOfThePaymentCountsAndTheBudgetScreenAndTheReportSpendWhatTheListsTotalSays() {
        Screen all = f.rpc.transactions(MARCH);
        assertEquals(12, all.list().data().size());
        // The rent less the return, and the card's purchases less its refund.
        assertEquals(Map.of("Total", -82395L, "Card payments (not counted)", 12950L,
                "Transfers (not counted)", -100000L, "Excluded (not counted)", -2150L,
                "Money in (not counted)", 251015L), all.totals());
        assertEquals(List.of("Total", "Card payments (not counted)", "Transfers (not counted)",
                "Excluded (not counted)", "Money in (not counted)"), List.copyOf(all.totals().keySet()));

        Screen budget = f.rpc.ask("screen.budget", OF_MARCH).screen();
        assertEquals(82395, budget.spending());
        assertEquals(List.of("Home Care: -$45.00", "Uncategorized: $868.95"), budget.listWith("spent").data().stream()
                .map(l -> l.text("category") + ": " + l.text("spent")).toList(), "the refund reduces its category");
        assertEquals(List.of("Transfers (not counted): -$1,000.00", "Excluded (not counted): -$21.50"),
                budget.listWith("amount").lines().stream()
                        .map(l -> l.text("category") + ": " + l.text("amount")).toList());
        Screen report = f.rpc.ask("screen.spending", OF_MARCH.with("months", 1)).screen();
        assertEquals(List.of("Total: $823.95"), report.list().totals().stream()
                .map(l -> l.text("category") + ": " + l.text("m2026-03")).toList(), "and no income or net");
    }

    @Test
    void aListNarrowedToMoneyInHoldsWhatNothingGivesACategoryUnderOneTotal() {
        Screen checking = f.rpc.transactions(MARCH.with("account", "bofa-checking", "money_in", true));
        assertEquals(List.of(
                "Interest Earned: $0.15, Money in, Money in [money_in|money_in|]",
                "PINEGATE MILLS: $2,510.00, Money in, Money in [money_in|money_in|]",
                "Total: $2,510.15 [strong|strong]"), shown(checking));
        assertEquals("March 2026 · BofA Checking · Money in", checking.subtitle());

        // Over all accounts it is the same two: the return is a refund by hand. The card itself holds none.
        Screen all = f.rpc.transactions(MARCH.with("money_in", true));
        assertEquals(List.of(checking.list().ids(), Map.of("Total", 251015L), "March 2026 · Money in",
                MARCH.with("money_in", true, "sort", "date").toString()),
                List.of(all.list().ids(), all.totals(), all.subtitle(), all.params().toString()));
        Screen card = f.rpc.transactions(MARCH.with("account", ScreensFixture.CARD, "money_in", true));
        assertEquals(List.of(List.of(), "Nothing in March 2026 is money in."),
                List.of(card.list().lines(), card.list().node().get("empty_text").stringValue()));

        // The search form names it, a sort keeps it, and a page at a time the list and its total are the same.
        assertEquals("money_in", f.rpc.follow(all.call("search")).form().value("category").stringValue());
        assertEquals(MARCH.with("money_in", true, "sort", "amount").toString(),
                f.rpc.follow(all.list().sort("amount")).screen().params().toString());
        Rpc paged = Rpc.of(f.paged(1));
        Screen first = paged.ask("screen.transactions", MARCH.with("money_in", true)).screen();
        assertEquals(List.of(1, all.totals(), true), List.of(first.list().data().size(), first.totals(),
                first.more().get("params").get("money_in").asBoolean()));
        assertEquals(all, paged.whole(first).screen());
    }

    @Test
    void aTransactionSaysItsKindAndMoneyInSaysThatNothingNeedsDeciding() {
        Map<String, String> pay = f.rpc.ask("screen.transaction", ScreenCases.ref(f.described("PINEGATE MILLS")))
                .screen().detail();
        assertEquals(List.of("Money in", "Money in",
                "Nothing: money that comes in is not counted and needs no category"),
                List.of(pay.get("Kind"), pay.get("Category"), pay.get("Decided by")));
        Map<String, String> back = f.rpc.ask("screen.transaction",
                ScreenCases.ref(f.described("INVENTED HARDWARE RETURN"))).screen().detail();
        assertEquals(List.of("Refund", "Home Care", "Your decision", "Money in"),
                List.of(back.get("Kind"), back.get("Category"), back.get("Decided by"), back.get("Left to itself")));
    }
}
