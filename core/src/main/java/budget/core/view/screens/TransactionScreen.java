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

import static budget.core.view.screens.Labels.elastic;
import static budget.core.view.screens.Labels.field;

import budget.core.app.BrowseService.ByRules;
import budget.core.app.BrowseService.Decided;
import budget.core.app.BrowseService.SourceLine;
import budget.core.app.BrowseService.Txn;
import budget.core.budget.Part;
import budget.core.app.BrowseService.TxnHistory;
import budget.core.app.BrowseService.Version;
import budget.core.classify.Category;
import budget.core.classify.Classification;
import budget.core.ingest.Status;
import budget.core.model.TxnOp;
import budget.core.view.Action;
import budget.core.view.Block;
import budget.core.view.Call;
import budget.core.view.Cell;
import budget.core.view.Detail;
import budget.core.view.Detail.Item;
import budget.core.view.Formatters;
import budget.core.view.ListBlock;
import budget.core.view.ListBlock.Field.Role;
import budget.core.view.ListBlock.Row;
import budget.core.view.Screen;
import budget.core.view.Style;
import budget.core.view.Text;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * {@code screen.transaction {ref: {txn}}}: one transaction with its category and merchant name and where each
 * came from, for a card payment the card it pays and its other side, then the manual decisions made on it,
 * oldest first, then its provenance: every version oldest first and the source rows it rests on. A row of
 * either provenance list opens the import report of its file. A posted transaction that is in the ledger
 * offers the decisions; a pending or removed one says why it does not. One that is in the ledger can be marked
 * what if (03 §4.4), and says beside its kind that it is.
 */
public final class TransactionScreen {
    public static final String METHOD = "screen.transaction";
    public static final String SPREAD_FORM = "txn.spread.form";
    public static final String REMOVED = "This transaction was removed: no accepted file holds it any more.";
    /** Said of a card side that has no other side: {@link budget.core.classify.CardPayments#WINDOW} in words. */
    public static final String NOT_FOUND = "Not found: no other account shows this amount within three months";

    private final ZoneId zone;

    public TransactionScreen(ZoneId zone) {
        this.zone = zone;
    }

    /** Whether a transaction is excluded: it has a reason, beside its category, that takes it out of the numbers. */
    public static boolean excluded(Txn t) {
        return t.excluded() != null;
    }

    public Screen build(TxnHistory h) {
        Txn t = h.txn();
        boolean pending = t.status() == Status.PENDING;
        List<Block> blocks = new ArrayList<>();
        if (!h.current()) {
            blocks.add(new Text(List.of(Cell.of(REMOVED, Style.WARN), Cell.of("It takes no decisions while it is "
                    + "out of the ledger. Those made before apply again if it comes back.", Style.MUTED))));
        } else if (pending) {
            blocks.add(new Text(List.of(Cell.of("This transaction has not posted yet, so it takes no decisions: "
                    + "a new one replaces it when it posts.", Style.MUTED))));
        }
        List<Detail.Group> groups = new ArrayList<>();
        groups.add(new Detail.Group(null, summary(h)));
        if (h.current()) {
            groups.add(new Detail.Group("Category", category(h)));
        }
        if (!h.spread().isEmpty()) {
            groups.add(new Detail.Group("Spread over months", spread(h.spread())));
        }
        groups.add(new Detail.Group("Merchant", merchant(h)));
        blocks.add(new Detail(groups));

        if (!h.decisions().isEmpty()) {
            blocks.add(new Text(List.of(Cell.of("Decisions", Style.STRONG))));
            blocks.add(new ListBlock(List.of(
                    elastic("decision", "Decision", Role.TITLE, 1),
                    field("when", "When", Role.STATUS, 2)),
                    decisions(h.decisions()), ListBlock.Select.NONE, null));
        }

        List<Row> versions = new ArrayList<>();
        for (int i = 0; i < h.versions().size(); i++) {
            Version v = h.versions().get(i);
            versions.add(Row.data("v" + (i + 1), v.fileId() == null ? null : Map.of("file", v.fileId()), List.of(
                    Cell.of(Labels.op(v.op()), v.op() == TxnOp.REMOVE ? Style.BAD : null),
                    Cell.of(Labels.time(v.at(), zone)), Cell.of(Labels.change(v.change())),
                    Labels.orNone(v.fileName()))));
        }
        blocks.add(new Text(List.of(Cell.of("History", Style.STRONG))));
        blocks.add(new ListBlock(List.of(
                field("change", "Change", Role.TITLE, 1),
                field("when", "When", Role.STATUS, 2),
                field("cause", "Cause", Role.SUBTITLE, 3),
                elastic("file", "File", Role.META, 4)),
                versions, ListBlock.Select.ROW, null));

        List<Row> sources = new ArrayList<>();
        for (int i = 0; i < h.sources().size(); i++) {
            SourceLine s = h.sources().get(i);
            sources.add(Row.data("s" + (i + 1), Map.of("file", s.fileId()), List.of(Cell.of(s.fileName()),
                    Cell.of("Line " + Formatters.number(s.lineNo())), Cell.of(Labels.time(s.receivedAt(), zone)))));
        }
        blocks.add(new Text(List.of(Cell.of("Source rows", Style.STRONG))));
        blocks.add(new ListBlock(List.of(
                elastic("file", "File", Role.TITLE, 1),
                Labels.right("line", "Line", Role.VALUE, 2),
                field("received", "Received", Role.STATUS, 3)),
                sources, ListBlock.Select.ROW, "No source rows."));

        String subtitle = Formatters.date(t.date()) + " · " + t.accountName() + " · "
                + Formatters.money(t.totalCents());
        return new Screen(Call.of(METHOD, Labels.txn(t.key())), t.merchant(), subtitle, blocks,
                !h.current() ? List.of(file()) : pending ? List.of(file(), whatIf(t)) : actions(h), null);
    }

    private static List<Item> summary(TxnHistory h) {
        Txn t = h.txn();
        Cell status = !h.current() ? Cell.of("Removed", Style.BAD)
                : t.status() == Status.PENDING ? Cell.of("Pending", Style.MUTED) : Cell.of("Posted");
        List<Item> items = new ArrayList<>(List.of(
                new Item("Merchant", Cell.of(t.merchant())),
                new Item("Amount", Cell.of(Formatters.money(t.amountCents()), WhatIf.style(t))),
                new Item("Kind", Cell.of(WhatIf.kind(t), WhatIf.style(t))),
                new Item("Date", Cell.of(Formatters.date(t.date()))),
                new Item("Status", status),
                new Item("Count", Cell.of(Formatters.number(t.count())))));
        if (t.hidden() > 0) {
            items.add(new Item("Hidden", Cell.of(t.count() == 1 ? "Yes: it is left out of every list and total"
                    : (t.copies() == 0 ? "All " + Formatters.number(t.count())
                            : Formatters.number(t.hidden()) + " of " + Formatters.number(t.count()))
                            + " copies: they are left out of every list and total", Style.WARN)));
        }
        items.add(new Item("Account", Cell.of(t.accountName())));
        if (t.note() != null) {
            items.add(new Item("Note", Cell.of(t.note())));
        }
        return items;
    }

    /**
     * The category, for an excluded transaction the reason beside it and what excludes it, what decided the
     * category, and under a manual decision what it would be without. A card payment has the card it pays and
     * its other side in the category's place.
     */
    private static List<Item> category(TxnHistory h) {
        Txn t = h.txn();
        ByRules rules = h.rules();
        List<Item> items = new ArrayList<>();
        items.add(new Item("Category", Labels.category(t)));
        if (excluded(t)) {
            items.add(new Item("Excluded", Cell.of("Yes: left out of spending and budgets. Reason: "
                    + t.excluded().name())));
            items.add(new Item("Excluded by", Cell.of(h.decision() != null && h.decision().excluded() != null
                    ? "Your decision" : Labels.rule(rules.excludedRule()))));
        }
        if (t.paying() != null) {
            items.add(new Item("Pays", Cell.of(t.paying().name())));
            if (h.otherSides().isEmpty()) {
                items.add(new Item("Other side", Cell.of(NOT_FOUND, Style.WARN)));
            }
            h.otherSides().forEach(o -> items.add(new Item("Other side", Cell.of(o.merchant() + " · "
                    + Formatters.date(o.date()) + " · " + o.accountName()))));
        }
        items.add(new Item("Decided by", switch (t.classification().source()) {
            case MANUAL -> Cell.of("Your decision");
            case PAYMENT -> Cell.of(t.paying().cardSide() ? "The statement, which calls it a payment"
                    : "The card's statement: this is the other side of a payment it shows");
            case RULE -> Cell.of(Labels.rule(rules.categoryRule()));
            case MONEY_IN -> Cell.of("Nothing: money that comes in is not counted and needs no category", Style.MUTED);
            case NONE -> Cell.of("Nothing: no rule gives it a category", Style.MUTED);
        }));
        if (t.classification().source() == Classification.Source.MANUAL) {
            items.add(new Item(rules.payment() != null || rules.moneyIn() ? "Left to itself" : "The rules say",
                    byRules(rules)));
        }
        return items;
    }

    /** The total, over how many months, what a month comes to, and the first and the last of them. */
    private static List<Item> spread(List<Part> parts) {
        return List.of(
                new Item("Total", Cell.of(Formatters.moneyUnsigned(parts.stream().mapToLong(Part::cents).sum()))),
                new Item("Months", Cell.of(Formatters.number(parts.size()))),
                new Item("Counts", Cell.of(Labels.aMonth(parts))),
                new Item("First month", Cell.of(Formatters.month(parts.getFirst().month()))),
                new Item("Last month", Cell.of(Formatters.month(parts.getLast().month()))));
    }

    /**
     * What the transaction is without a manual decision: a card payment, or the category the rules give with
     * the rule, or money in, or that there is none; and after it the reason a rule excludes it for.
     */
    public static Cell byRules(ByRules rules) {
        Category c = rules.category();
        String excluded = rules.excluded() == null ? ""
                : ", excluded as " + rules.excluded().name() + " (" + Labels.rule(rules.excludedRule()) + ")";
        return rules.payment() != null ? Cell.of(Labels.payment(rules.payment()))
                : c != null ? Cell.of(c.name() + " (" + Labels.rule(rules.categoryRule()) + ")" + excluded)
                : Cell.of((rules.moneyIn() ? Labels.MONEY_IN : Labels.UNCATEGORIZED) + excluded, Style.MUTED);
    }

    /** Where the name shown came from, beside the text of the statement. */
    private static List<Item> merchant(TxnHistory h) {
        Txn t = h.txn();
        List<Item> items = new ArrayList<>();
        if (h.current()) {
            items.add(new Item("Name from", h.decision() != null && h.decision().merchant() != null
                    ? Cell.of("Your name for it")
                    : h.rules().merchantRule() != null ? Cell.of(Labels.rule(h.rules().merchantRule()))
                    : Cell.of("The statement text, cleaned up")));
        }
        if (!t.merchantHint().isBlank() && !t.merchantHint().equals(t.description())) {
            items.add(new Item("Statement text", Cell.of(t.merchantHint())));
        }
        items.add(new Item("Description", Cell.of(t.description())));
        return items;
    }

    /** One row per edit, saying what it changed from the decision before it. */
    private List<Row> decisions(List<Decided> decisions) {
        List<Row> rows = new ArrayList<>();
        Decided before = new Decided(null, null, null, null, null, 0, null);
        for (int i = 0; i < decisions.size(); i++) {
            Decided d = decisions.get(i);
            List<String> changed = new ArrayList<>();
            if (!Objects.equals(d.category(), before.category())) {
                changed.add(d.category() == null ? "Category left to the rules" : "Category: " + d.category().name());
            }
            if (!Objects.equals(d.excluded(), before.excluded())) {
                changed.add(d.excluded() == null ? "Included again" : "Excluded: " + d.excluded().name());
            }
            if (!Objects.equals(d.merchant(), before.merchant())) {
                changed.add(d.merchant() == null ? "Merchant name cleared" : "Merchant: " + d.merchant());
            }
            if (!Objects.equals(d.note(), before.note())) {
                changed.add(d.note() == null ? "Note cleared" : "Note: " + d.note());
            }
            if (d.hiddenCount() != before.hiddenCount()) {
                changed.add(d.hiddenCount() == 0 ? "Nothing hidden"
                        : "Hidden: " + Formatters.counted(d.hiddenCount(), "copy", "copies"));
            }
            if (!Objects.equals(d.spreadMonths(), before.spreadMonths())) {
                changed.add(d.spreadMonths() == null ? "No longer spread"
                        : "Spread over " + Formatters.number(d.spreadMonths()) + " months");
            }
            rows.add(Row.data("d" + (i + 1), null, List.of(Cell.of(String.join("; ", changed)),
                    Cell.of(Labels.time(d.at(), zone)))));
            before = d;
        }
        return rows;
    }

    /** What a row of the sources opens: the file it came from. */
    private static Action file() {
        return ImportScreen.ofRow("Open import");
    }

    /** What a row that is a transaction opens, on every screen that lists transactions. */
    static Action ofRow() {
        return Labels.open("Open", "Shows the transaction in full: its source, its history and what can be changed.",
                Call.of(METHOD));
    }

    /** Hides the transaction or brings it back; of one that an export holds several times, its copies. */
    private static Action hide(Txn t, Call form) {
        String label = t.count() > 1 ? "Hide copies" : t.hidden() > 0 ? "Show again" : "Hide";
        String hint = t.count() > 1 ? "Chooses how many copies of this transaction are hidden; nothing is deleted."
                : t.hidden() > 0 ? "Brings the hidden transaction back into the lists and totals."
                : "Takes the transaction out of every list and total; nothing is deleted.";
        return new Action("hide", label, hint, Action.Role.NORMAL, "h", Action.Scope.SCREEN, form);
    }

    /** Gives the transaction of the row or the screen a category by hand (03 §6). */
    static Action categorize(Action.Role role, Action.Scope scope, Call form) {
        return new Action("categorize", "Categorize",
                "Gives the transaction a category you choose, which then wins over the rules.", role, "c", scope, form);
    }

    static Action exclude(Action.Scope scope, Call form) {
        return new Action("exclude", "Exclude",
                "Leaves the transaction out of spending and budgets, for a reason you choose.",
                Action.Role.NORMAL, "x", scope, form);
    }

    static Action note(Action.Scope scope, Call form) {
        return new Action("note", "Note", "Writes a note of your own on the transaction, or clears the one it has.",
                Action.Role.NORMAL, "n", scope, form);
    }

    /** A mark is no decision, so a pending transaction takes it: it counts as spending like any other. */
    private static Action whatIf(Txn t) {
        return WhatIf.toggle(Action.Scope.SCREEN, Call.of(WhatIf.METHOD, Labels.txn(t.key())));
    }

    /** Spreads the transaction of the row or the screen over months, or ends its spread (03 §3). */
    static Action spread(Action.Scope scope, Call form) {
        return new Action("spread", "Spread",
                "Counts a purchase in equal monthly parts instead of all in the month it was bought.",
                Action.Role.NORMAL, "s", scope, form);
    }

    /** The call that undoes a manual exclusion, or says which rule excludes the transaction. */
    public static Call includeAgain(String key) {
        Map<String, Object> params = new LinkedHashMap<>(Labels.txn(key));
        params.put("include", true);
        return Call.of("txn.exclude", params);
    }

    private static List<Action> actions(TxnHistory h) {
        Txn t = h.txn();
        Map<String, Object> ref = Labels.txn(t.key());
        Action exclude = excluded(t)
                ? new Action("include", "Include again",
                        "Undoes your exclusion, so the transaction counts again as the rules decide.",
                        Action.Role.NORMAL, "x", Action.Scope.SCREEN, includeAgain(t.key()))
                : exclude(Action.Scope.SCREEN, Call.of("txn.exclude.form", ref));
        List<Action> actions = new ArrayList<>(List.of(file(),
                categorize(Action.Role.PRIMARY, Action.Scope.SCREEN, Call.of("txn.categorize.form", ref)),
                exclude,
                new Action("merchant", "Rename merchant",
                        "Names the merchant yourself for this transaction; blank returns to the rules' name.",
                        Action.Role.NORMAL, "e", Action.Scope.SCREEN, Call.of("txn.merchant.form", ref)),
                note(Action.Scope.SCREEN, Call.of("txn.note.form", ref)),
                hide(t, Call.of("txn.hide.form", ref)),
                spread(Action.Scope.SCREEN, Call.of(SPREAD_FORM, ref)),
                whatIf(t),
                Labels.ruleFrom(Action.Scope.SCREEN, Call.of("rule.form", ref))));
        // Of several other sides, which only copies make, the first paired is the one opened.
        if (!h.otherSides().isEmpty()) {
            actions.add(new Action("other_side", "Open other side",
                    "Opens the other half of this card payment, in the account at its other end.",
                    Action.Role.NORMAL, "P", Action.Scope.SCREEN,
                    Call.of(METHOD, Labels.txn(h.otherSides().getFirst().key()))));
        }
        return actions;
    }
}
