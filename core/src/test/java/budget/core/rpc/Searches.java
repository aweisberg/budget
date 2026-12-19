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

import static budget.core.model.Words.word;
import static org.junit.jupiter.api.Assertions.assertEquals;

import budget.core.classify.Kind;
import budget.core.rpc.Shown.Line;
import budget.core.rpc.Shown.Screen;
import budget.core.view.screens.Labels;
import budget.core.view.screens.TransactionsScreen;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * What the tests of a search share, whatever the fixture: every row there is, read from the list itself, and
 * what a search must find of them, told from what each row says. Nothing here reads the tables.
 */
final class Searches {
    private Searches() {}

    /**
     * The list of every transaction that shows, over all accounts and all dates, as a client that reads it to
     * the end has it: what the search form answers when only all dates is set, which is no search.
     */
    static Screen everything(Rpc rpc) {
        Screen all = found(rpc, rpc.ask("screen.transactions").screen(), "all_dates", true);
        assertEquals(List.of(), all.actionIds().stream().filter(id -> id.equals("clear_search")).toList());
        return all;
    }

    /** What the search form of {@code from} finds, filled in as it opens but for {@code changes}, read to the end. */
    static Screen found(Rpc rpc, Screen from, Object... changes) {
        return rpc.whole(rpc.search(from, changes).screen()).screen();
    }

    /** Whether the row says it is of the kind (03 §5.5); an excluded one says its reason too. */
    static boolean says(Line row, Kind kind) {
        String said = row.text("kind");
        return kind == Kind.EXCLUDED ? said.startsWith(Labels.kind(kind) + ": ") : said.equals(Labels.kind(kind));
    }

    /** The rows a list holds of those of {@code rows} that pass, in their order. */
    static List<String> ids(List<Line> rows, Predicate<Line> passes) {
        return rows.stream().filter(passes).map(Line::id).toList();
    }

    /**
     * Whether the row is the side of a card payment that paid: its category names the card, which the card's
     * own side does not. Over all accounts such a row is in no total (03 §5.2): the card's side is the same
     * money.
     */
    static boolean paid(Line row) {
        return says(row, Kind.CARD_PAYMENT) && row.text("category").startsWith(Labels.kind(Kind.CARD_PAYMENT) + ": ");
    }

    /** What the total rows of a list over all accounts come to: its rows but for the sides that paid a card. */
    static long inTotals(List<Line> rows) {
        return sum(rows, r -> !paid(r));
    }

    /**
     * The total rows of a list of these rows over all accounts that is narrowed to no category: {@code Total} is
     * the spends less the refunds, and each other kind there is has its own, counted in nothing; the card
     * payments' is what the cards were paid. A list of no rows has none.
     */
    static Map<String, Long> totals(List<Line> rows) {
        Map<String, Long> out = new LinkedHashMap<>();
        if (!rows.isEmpty()) {
            out.put("Total", sum(rows, r -> says(r, Kind.SPEND) || says(r, Kind.REFUND)));
        }
        for (Kind kind : List.of(Kind.CARD_PAYMENT, Kind.TRANSFER, Kind.EXCLUDED, Kind.MONEY_IN)) {
            if (rows.stream().anyMatch(r -> says(r, kind) && !paid(r))) {
                out.put(Labels.notCounted(kind), sum(rows, r -> says(r, kind) && !paid(r)));
            }
        }
        return out;
    }

    static long sum(List<Line> rows, Predicate<Line> passes) {
        return rows.stream().filter(passes).mapToLong(r -> r.cents("amount")).sum();
    }

    /**
     * A search for each kind finds the rows of {@code all} that say they are of it, in their order, and totals
     * them as any list does; every row is of exactly one kind. Under the card payments, where a side that paid
     * is among them, a line says that both sides are listed. {@code all} is {@link #everything}.
     */
    static void eachKindFindsTheRowsThatSayIt(Rpc rpc, Screen all) {
        List<Line> rows = all.list().data();
        int found = 0;
        for (Kind kind : Kind.values()) {
            Screen of = found(rpc, all, "kind", word(kind));
            List<Line> saying = rows.stream().filter(r -> says(r, kind)).toList();
            assertEquals(saying.stream().map(Line::id).toList(), of.list().ids(), kind.toString());
            assertEquals(List.of(saying.size(), totals(saying)), List.of(of.counted(), of.totals()), kind.toString());
            assertEquals("Search · " + all.subtitle() + " · " + Labels.kind(kind), of.subtitle());
            assertEquals(saying.stream().anyMatch(Searches::paid) ? List.of(TransactionsScreen.BOTH_SIDES) : List.of(),
                    of.texts(), kind.toString());
            found += saying.size();
        }
        assertEquals(rows.size(), found);
    }
}
