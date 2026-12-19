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

package budget.core.view.screens;

import static budget.core.model.Words.word;

import budget.core.app.BrowseService.Search;
import budget.core.app.AssistService.Offers;
import budget.core.app.BrowseService.Sort;
import budget.core.app.BrowseService.Txn;
import budget.core.app.BrowseService.TxnPage;
import budget.core.app.BrowseService.TxnQuery;
import budget.core.app.BrowseService.TxnTotals;
import budget.core.app.Page;
import budget.core.budget.Period;
import budget.core.classify.Category;
import budget.core.classify.Kind;
import budget.core.classify.NoCategory;
import budget.core.ingest.Status;
import budget.core.view.Action;
import budget.core.view.Block;
import budget.core.view.Call;
import budget.core.view.CallNav;
import budget.core.view.Cell;
import budget.core.view.Formatters;
import budget.core.view.ListBlock;
import budget.core.view.ListBlock.Field;
import budget.core.view.ListBlock.Field.Role;
import budget.core.view.ListBlock.Row;
import budget.core.view.Screen;
import budget.core.view.Style;
import budget.core.view.Text;
import budget.core.view.UiResult;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code screen.transactions {from, to, account, category, uncategorized, payments, money_in, hidden, q, sort,
 * reversed, statement_text, search, kind, amount_from, amount_to}}: the current transactions dated from one
 * date to another (03 §4.3), a month and a year among them. {@code sort} names the column the list is in the
 * order of, and {@code reversed} says that order is the other way round: each column of the list carries
 * the call that sorts by it, and {@code txn.sort.form} chooses among them. {@code search} says the list is
 * what the search form ({@code txn.search.form}) found; only then can it have {@code kind}, the word of one
 * kind (03 §5.5), and {@code amount_from} and {@code amount_to}, cents without a sign. A search pages, sorts,
 * totals and moves through periods as any list; its subtitle says it is one, and {@code clear_search} shows
 * the period whole.
 *
 * <p>Each row's amount is the transaction's total, the amount
 * times the copies that are not hidden. A transaction spread over months (03 §3) has a row for each of its
 * parts dated in the period, in place of its own: the row is on the part's date for the part's amount, says
 * {@code part k of N} beside its kind and {@code k of N} beside its date, which every width shows, and
 * opens the transaction. So the rows add up to the total rows: {@code Total} for what counts,
 * which is spending (03 §5.5), and one for each kind that does not when the list holds any: card payments,
 * transfers, excluded, money in. One kind of row is in none of them: the side that paid a card of the view
 * (03 §5.2), since the card's own side, which the row of card payments sums, is the same money. When the
 * list holds transactions marked what if (03 §4.4), one more total row says how many, what they come to,
 * and as its amount what was spent without them: {@code Total} stays as it is. The list is sent a page at a
 * time (05 §12): the total rows and the status are over everything it holds, and
 * {@code screen.transactions.more} answers the pages after the first.
 *
 * <p>Every row says its kind, and that cell and the amount are in the kind's style: a spend is the plain one.
 * A card payment counts or not by the view rule (03 §5.2), which {@link TxnQuery#counts} says. A list
 * narrowed to one category, or to one of the reasons to have none, has the one total; narrowed to the card
 * payments over all accounts that is what the cards were paid. Under such a list, and under a search for
 * that kind, a line says why the rows come to more than is summed.
 */
public final class TransactionsScreen {
    public static final String METHOD = "screen.transactions";
    /** Under a list of card payments alone that holds a side that paid, which is in no total. */
    public static final String BOTH_SIDES = "Each payment is listed on both of its sides, the card that was paid "
            + "and the account that paid it, each on its own date. It is summed once: what the card was paid.";
    public static final String RANGE_FORM = "txn.range.form";
    public static final String SEARCH_FORM = "txn.search.form";
    public static final String SORT_FORM = "txn.sort.form";
    /** Beside the merchant of a transaction that has a note. */
    public static final String NOTE_MARK = "✎";

    private TransactionsScreen() {}

    /** The param that narrows to one reason to have no category, which is also its value in the search form. */
    public static String param(NoCategory why) {
        return switch (why) {
            case UNCATEGORIZED -> "uncategorized";
            case PAYMENTS -> "payments";
            case MONEY_IN -> "money_in";
        };
    }

    /** The params that name this view: the period and the sort always, the rest when set. */
    public static Map<String, Object> params(TxnQuery q) {
        Map<String, Object> p = new LinkedHashMap<>();
        Labels.put(p, q.period());
        if (q.accountId() != null) {
            p.put("account", q.accountId());
        }
        if (q.categoryId() != null) {
            p.put("category", q.categoryId());
        }
        if (q.noCategory() != null) {
            p.put(param(q.noCategory()), true);
        }
        if (q.withHidden()) {
            p.put("hidden", true);
        }
        if (q.q() != null) {
            p.put("q", q.q());
        }
        if (q.search() != null) {
            p.put("search", true);
            if (q.search().kind() != null) {
                p.put("kind", word(q.search().kind()));
            }
            if (q.search().least() != null) {
                p.put("amount_from", q.search().least());
            }
            if (q.search().most() != null) {
                p.put("amount_to", q.search().most());
            }
        }
        p.put("sort", word(q.sort()));
        if (q.reversed()) {
            p.put("reversed", true);
        }
        if (q.statementText()) {
            p.put("statement_text", true);
        }
        return p;
    }

    /** The call of the form that chooses the period of this view, which keeps the rest of it. */
    public static Call choosing(TxnQuery q) {
        return Call.of(RANGE_FORM, Map.of("screen", params(q)));
    }

    /** A call that answers with {@code replace}. */
    static Call replacing(TxnQuery q) {
        return Call.replacing(METHOD, params(q));
    }

    /**
     * The call of the search form of this view, which is also the form's submit. What it finds takes the
     * place of the screen it was opened from when {@code nav} says so, as on the list itself, and else goes
     * on top.
     */
    public static Call searching(TxnQuery q, CallNav nav) {
        return Call.of(SEARCH_FORM, Map.of("screen", CallNav.said(params(q), nav)));
    }

    /** The call of the form that chooses the order of this view, which keeps the rest of it. */
    public static Call sorting(TxnQuery q) {
        return Call.of(SORT_FORM, Map.of("screen", params(q)));
    }

    /**
     * A column of the list, which is one of its orders (05 §5.2): its {@code sort} puts the list in the
     * column's first direction, and the other way round when the list is in that order already.
     */
    private static Field column(Sort sort, Role role, int priority, TxnQuery query) {
        boolean elastic = sort == Sort.MERCHANT || sort == Sort.DESCRIPTION;
        TxnQuery sorted = query.withSort(sort, query.sort() == sort && !query.reversed());
        return new Field(word(sort), TxnOrder.title(sort, query.statementText()), role, priority,
                sort == Sort.AMOUNT ? Field.Align.RIGHT : Field.Align.LEFT, elastic,
                new Field.Sort(TxnOrder.hint(sorted), replacing(sorted)),
                query.sort() == sort ? TxnOrder.sorted(sort, query.reversed()) : null);
    }

    /** What a row opens that stands for transactions: a category's, an account's, a line of a report. */
    static Action ofRow(String label) {
        return Labels.open(label, "Lists the transactions that make up this row's figures.", Call.of(METHOD));
    }

    /** The search action, the same wherever a screen has it. */
    static Action search(Call form) {
        return new Action("search", "Search",
                "Finds transactions by text, account, category, kind, amount or date.",
                Action.Role.NORMAL, "/", Action.Scope.SCREEN, form);
    }

    /** The rows of {@code page} after those the list has, and the call for the ones after them. */
    public static UiResult more(TxnQuery query, TxnPage found, Page page) {
        return UiResult.rows(found.rows().stream().map(t -> row(t, query)).toList(), next(query, found, page));
    }

    private static Call next(TxnQuery query, TxnPage found, Page page) {
        return Paging.more(METHOD, params(query), page, found.rows().size(), found.totals().count());
    }

    /**
     * {@code accountName} and {@code category} are null unless filtering by them; {@code reach} is from the
     * first to the last date of the view's transactions, null when there is none. {@code found} is the first
     * {@code page} of the list. {@code marks} says a transaction of the period is marked what if (03 §4.4), in
     * this list or not: the period's marks can then be cleared. A list narrowed to the uncategorised offers
     * to ask Claude about them, where {@code claude} says that can be done, after its first action as on
     * every screen that starts a job (03 §7.1).
     */
    public static Screen build(TxnQuery query, String accountName, Category category, Period reach, TxnPage found,
            Page page, boolean marks, Offers claude) {
        TxnTotals totals = found.totals();
        List<Row> rows = new ArrayList<>();
        found.rows().forEach(t -> rows.add(row(t, query)));
        if (totals.count() > 0) {
            rows.add(total("Total", totals.counted(), Style.STRONG));
            totals.notCounted().forEach(
                    (kind, cents) -> rows.add(total(Labels.notCounted(kind), cents, Labels.style(kind))));
        }
        if (totals.marked().count() > 0) {
            rows.add(total("Without " + WhatIf.count(totals.marked().count()) + " ("
                    + Formatters.money(totals.marked().cents()) + ")", totals.withoutMarked(), WhatIf.STYLE));
        }
        String period = Formatters.period(query.period());
        ListBlock list = new ListBlock(List.of(
                column(Sort.MERCHANT, Role.TITLE, 1, query),
                column(Sort.AMOUNT, Role.VALUE, 2, query),
                column(Sort.KIND, Role.META, 5, query),
                column(Sort.CATEGORY, Role.SUBTITLE, 3, query),
                column(Sort.DATE, Role.STATUS, 4, query),
                column(Sort.ACCOUNT, Role.META, 6, query),
                column(Sort.DESCRIPTION, Role.META, 7, query)),
                rows, ListBlock.Select.ROW, empty(query, category, period), next(query, found, page));

        List<Action> actions = new ArrayList<>();
        actions.add(TransactionScreen.ofRow());
        if (query.noCategory() == NoCategory.UNCATEGORIZED) {
            ClaudeNote.ask(claude).ifPresent(actions::add);
        }
        actions.addAll(Labels.period(choosing(query), query.period(), reach, p -> replacing(query.withPeriod(p))));
        actions.add(search(searching(query, CallNav.REPLACE)));
        if (query.search() != null) {
            actions.add(new Action("clear_search", "Clear search",
                    "Drops what was searched for and lists the whole period again.",
                    Action.Role.NORMAL, "C", Action.Scope.SCREEN, replacing(query.cleared())));
        }
        actions.add(TransactionScreen.categorize(Action.Role.NORMAL, Action.Scope.ROW,
                Call.of("txn.categorize.form")));
        actions.add(TransactionScreen.exclude(Action.Scope.ROW, Call.of("txn.exclude.form")));
        actions.add(TransactionScreen.note(Action.Scope.ROW, Call.of("txn.note.form")));
        actions.add(TransactionScreen.spread(Action.Scope.ROW, Call.of(TransactionScreen.SPREAD_FORM)));
        actions.add(WhatIf.toggle(Action.Scope.ROW, Call.of(WhatIf.METHOD)));
        if (marks) {
            actions.add(WhatIf.clear(query.period()));
        }
        actions.add(Labels.ruleFrom(Action.Scope.ROW, Call.of("rule.form")));
        actions.add(PatternsScreen.open());
        Labels.by(query.period(), reach, p -> replacing(query.withPeriod(p))).ifPresent(actions::add);
        actions.add(query.statementText()
                ? new Action("merchant_text", "Show merchant names",
                        "Lists each transaction by its merchant name instead of the text the bank wrote.",
                        Action.Role.NORMAL, "v", Action.Scope.SCREEN, replacing(query.withStatementText(false)))
                : new Action("merchant_text", "Show statement text",
                        "Lists each transaction by the text the bank wrote instead of its merchant name.",
                        Action.Role.NORMAL, "v", Action.Scope.SCREEN, replacing(query.withStatementText(true))));
        actions.add(new Action("sort", "Sort",
                "Chooses the column the list is in the order of, and which way round.",
                Action.Role.NORMAL, "o", Action.Scope.SCREEN, sorting(query)));

        String subtitle = (query.search() == null ? "" : "Search · ") + period
                + (accountName == null ? "" : " · " + accountName)
                + (category == null ? "" : " · " + category.name())
                + (query.noCategory() == null ? "" : " · " + Labels.noCategory(query.noCategory()))
                + (query.search() == null ? "" : sought(query.search()))
                + (query.withHidden() ? " · with hidden" : "")
                + (query.q() == null ? "" : " · matching “" + query.q() + "”")
                + (query.statementText() ? " · statement text" : "");
        String status = Formatters.transactions(totals.count()) + ", " + TxnOrder.status(query);
        List<Block> blocks = new ArrayList<>(List.of(list));
        boolean paymentsAlone = query.noCategory() == NoCategory.PAYMENTS
                || (query.search() != null && query.search().kind() == Kind.CARD_PAYMENT);
        if (paymentsAlone && totals.payingSides() > 0) {
            blocks.add(new Text(List.of(Cell.of(BOTH_SIDES, Style.MUTED))));
        }
        return new Screen(Call.of(METHOD, params(query)), "Transactions", subtitle, blocks, actions, status);
    }

    /**
     * The date is without its year unless the period has days of more than one. An excluded transaction is
     * struck through throughout ({@link Labels#row}). A pending transaction, and one
     * whose every copy is hidden, is muted throughout. Otherwise the kind and
     * the amount are in the kind's style and nothing else is styled: colour in this list means kind. A
     * transaction marked what if (03 §4.4) has {@link WhatIf#MARK} beside its merchant, which every width
     * shows, says so beside its kind, and has the two cells in the style of the marked.
     */
    private static Row row(Txn t, TxnQuery query) {
        boolean pending = t.status() == Status.PENDING;
        boolean oneYear = query.period().first().getYear() == query.period().last().getYear();
        Style dim = Labels.row(t) != null ? Labels.row(t) : pending || t.copies() == 0 ? Style.MUTED : null;
        Style ofKind = dim != null ? dim : WhatIf.style(t);
        String copies = t.hidden() > 0 ? " " + Formatters.count(t.copies(), t.count())
                : t.count() > 1 ? " " + Formatters.count(t.count()) : "";
        String part = t.part() == null ? "" : ", " + Formatters.number(t.part().part() + 1) + " of "
                + Formatters.number(t.part().parts());
        return Row.data(t.part() == null ? t.key() : t.key() + "#" + (t.part().part() + 1), Map.of("txn", t.key()),
                List.of(
                Cell.of((query.statementText() ? t.statementText() : t.merchant()) + copies
                        + (t.note() == null ? "" : " " + NOTE_MARK) + (t.whatIf() ? " " + WhatIf.MARK : ""), dim),
                Cell.of(Formatters.money(t.cents()), ofKind),
                Cell.of(WhatIf.kind(t), ofKind),
                Cell.of(Labels.category(t).text(), dim),
                Cell.of((oneYear ? Formatters.dateShort(t.countsOn()) : Formatters.date(t.countsOn())) + part
                        + (pending ? ", pending" : ""), dim),
                Cell.of(t.accountName(), dim), Cell.of(t.description(), dim)));
    }

    private static Row total(String label, long cents, Style style) {
        return Row.total(List.of(Cell.of(label, style), Cell.of(Formatters.money(cents), style), Cell.of(""),
                Cell.of(""), Cell.of(""), Cell.of(""), Cell.of("")));
    }

    /** The kind and the amounts a search narrows to, as the subtitle says them; empty when it has neither. */
    private static String sought(Search s) {
        String least = s.least() == null ? null : Formatters.money(s.least());
        String most = s.most() == null ? null : Formatters.money(s.most());
        return (s.kind() == null ? "" : " · " + Labels.kind(s.kind()))
                + (least == null && most == null ? "" : " · " + (most == null ? least + " or more"
                        : least == null ? "up to " + most : least.equals(most) ? least : least + " to " + most));
    }

    private static String empty(TxnQuery query, Category category, String period) {
        return query.q() != null ? "Nothing in " + period + " matches “" + query.q() + "”."
                : query.search() != null ? "Nothing in " + period + " is what the search asks for."
                : query.noCategory() != null ? "Nothing in " + period + " is " + switch (query.noCategory()) {
                    case UNCATEGORIZED -> "uncategorized";
                    case PAYMENTS -> "a card payment";
                    case MONEY_IN -> "money in";
                } + "."
                : category != null ? "Nothing in " + period + " is in " + category.name() + "."
                : "No transactions in " + period + ".";
    }
}
