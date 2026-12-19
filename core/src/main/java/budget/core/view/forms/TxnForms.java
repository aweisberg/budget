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

package budget.core.view.forms;

import budget.core.app.BrowseService.ByRules;
import budget.core.app.BrowseService.CategoryChoices;
import budget.core.app.BrowseService.Txn;
import budget.core.app.BrowseService.TxnHistory;
import budget.core.budget.Part;
import budget.core.classify.Category;
import budget.core.view.Call;
import budget.core.view.Cell;
import budget.core.view.Form;
import budget.core.view.Form.Field;
import budget.core.view.Formatters;
import budget.core.view.Style;
import budget.core.view.screens.Labels;
import budget.core.view.screens.TransactionScreen;
import java.util.ArrayList;
import java.util.List;

/**
 * The forms of the manual decisions on one transaction, and what each change says when it is done:
 * {@code txn.categorize}, {@code txn.exclude}, {@code txn.merchant}, {@code txn.note}, {@code txn.hide} and
 * {@code txn.spread}. Each
 * form submits to its own method (05, "Form, then change") and opens with a line saying which transaction it is.
 */
public final class TxnForms {
    public static final String NO_CATEGORY = "Choose a category.";
    public static final String NO_REASON = "Choose a reason.";
    public static final String UNKNOWN_REASON = "Choose one of the reasons listed.";
    public static final String NOT_EXCLUDED = "This transaction is not excluded, so there is nothing to undo.";

    private TxnForms() {}

    /**
     * The categories in the order given, then leaving it to the rules, or for what is left to itself a card
     * payment, leaving it one. The field starts on the transaction's category; without one, on the first choice
     * when the merchant's history put it there, and else on making no decision. {@code intro} follows the line
     * that says which transaction it is.
     */
    public static Form categorize(TxnHistory h, CategoryChoices offered, List<Cell> intro, String error) {
        Txn t = h.txn();
        List<Category> choices = offered.categories();
        List<Form.Option> options = new ArrayList<>();
        choices.forEach(c -> options.add(new Form.Option(Long.toString(c.id()), c.name(), c.group())));
        ByRules rules = h.rules();
        options.add(rules.payment() != null
                ? new Form.Option("", "No decision (leave it a card payment)", "left to itself it is a card payment"
                        + (rules.payment().cardSide() ? "" : " that pays " + rules.payment().name()))
                : rules.moneyIn()
                ? new Form.Option("", "No decision (leave it money in)", "left to itself it is money in: not counted")
                : new Form.Option("", "No decision (leave it to the rules)",
                        rules.category() == null && rules.excluded() == null ? "no rule gives it a category"
                                : "the rules say " + TransactionScreen.byRules(rules).text()));
        String value = t.category() != null && choices.contains(t.category()) ? Long.toString(t.category().id())
                : offered.likely() > 0 && t.paying() == null ? Long.toString(choices.getFirst().id()) : "";
        List<Cell> text = new ArrayList<>(List.of(which(t)));
        text.addAll(intro);
        return new Form("Categorize", text,
                List.of(new Field("category", "Category", Field.Type.CHOICE, value, options, false, error)),
                call("txn.categorize", t), "Categorize", false);
    }

    /**
     * What the category form says of a transaction that a rule, not a decision, excludes, and why the action
     * that includes it again leads here: a category given by hand wins over the rule.
     */
    public static List<Cell> excludedByRule(TxnHistory h) {
        return List.of(Cell.of(Labels.rule(h.rules().excludedRule()) + " excludes this transaction as "
                        + h.txn().excluded().name() + "."),
                Cell.of("To count it, choose its category here: your decision wins over the rule."));
    }

    /** {@code reasons} are the active excluded categories; {@code reason} and {@code note} are what was typed. */
    public static Form exclude(Txn t, List<Category> reasons, String reason, String note, String error) {
        List<Cell> text = new ArrayList<>(List.of(which(t)));
        if (reasons.isEmpty()) {
            text.add(Cell.of("There is no excluded category to give as the reason. Add one on the categories "
                    + "screen, of kind excluded, then exclude this transaction.", Style.WARN));
        } else {
            text.add(Cell.of("Its amount leaves spending and budgets. It keeps its category and stays in its lists, "
                    + "struck through."));
            text.add(Cell.of("A refunded purchase needs no excluding: its refund already counts against spending."));
        }
        return new Form("Exclude", text, List.of(
                new Field("reason", "Reason", Field.Type.CHOICE, reason,
                        reasons.stream().map(c -> new Form.Option(Long.toString(c.id()), c.name(), null)).toList(),
                        true, error),
                new Field("note", "Note", Field.Type.TEXT, note == null ? "" : note, null, false, null)),
                call("txn.exclude", t), "Exclude", false);
    }

    /**
     * The confirmation that clears the reason of the manual decision excluding the transaction. A category
     * the decision gives stays; without one the transaction is what it is left to itself.
     */
    public static Form includeAgain(TxnHistory h) {
        Txn t = h.txn();
        ByRules rules = h.rules();
        Category own = h.decision().category();
        return new Form("Include again?", List.of(which(t),
                Cell.of("Your decision excludes it as " + t.excluded().name() + "."),
                Cell.of(own != null ? "Including it again leaves it in " + own.name() + ", the category you gave it."
                        : rules.payment() != null ? "Including it again makes it a card payment again."
                        : rules.excluded() != null ? "Including it again hands it back to the rules, and "
                                + Labels.rule(rules.excludedRule()) + " excludes it as " + rules.excluded().name() + "."
                        : rules.moneyIn() ? "Including it again makes it money in again, which is not counted."
                        : rules.category() == null
                        ? "Including it again hands it back to the rules, which give it no category."
                        : "Including it again hands it back to the rules: "
                                + TransactionScreen.byRules(rules).text() + ".")),
                List.of(), TransactionScreen.includeAgain(t.key()),
                "Include again", false);
    }

    public static Form merchant(Txn t) {
        return new Form("Rename merchant", List.of(which(t),
                Cell.of("Leave it blank to go back to the name the rules or the statement text give.")),
                List.of(new Field("merchant", "Name", Field.Type.TEXT, t.merchant(), null, false, null)),
                call("txn.merchant", t), "Rename", false);
    }

    public static Form note(Txn t) {
        return new Form("Note", List.of(which(t), Cell.of("Leave it blank to clear the note.")),
                List.of(new Field("note", "Note", Field.Type.TEXT, t.note() == null ? "" : t.note(), null, false,
                        null)),
                call("txn.note", t), "Save", false);
    }

    /** How many copies to hide, from none to all; for a single copy, to show it or hide it. */
    public static Form hide(Txn t) {
        int count = t.count();
        List<Form.Option> options = new ArrayList<>();
        options.add(new Form.Option("0", count == 1 ? "Show" : "Hide none", null));
        for (int n = 1; n < count; n++) {
            options.add(new Form.Option(Integer.toString(n), "Hide " + Formatters.number(n) + " of "
                    + Formatters.number(count), null));
        }
        options.add(new Form.Option(Integer.toString(count), count == 1 ? "Hide" : "Hide all "
                + Formatters.number(count), null));
        return new Form(count == 1 ? "Hide transaction" : "Hide copies", List.of(which(t),
                Cell.of("Hidden copies leave every list and total. Nothing is deleted: they can be shown again "
                        + "here.")),
                List.of(new Field("hidden", count == 1 ? "Transaction" : "Copies", Field.Type.CHOICE,
                        Integer.toString(t.hidden()), options, true, null)),
                call("txn.hide", t), "Save", false);
    }

    /**
     * Over how many months the transaction counts; emptied, it counts whole on its date again. {@code months}
     * is what the field holds.
     */
    public static Form spread(Txn t, String months, String error) {
        return new Form("Spread", List.of(which(t),
                Cell.of("Counts it as equal parts, one a month from the month it was bought, in place of all of "
                        + "it on its date. Nothing else about it changes."),
                Cell.of("Leave it blank to count it whole again.")),
                List.of(new Field("months", "Months", Field.Type.TEXT, months, null, false, error)),
                call("txn.spread", t), "Save", false);
    }

    public static String notSpread(Txn t) {
        return Labels.onlyASpend("be spread over months", t);
    }

    /** {@code parts} are the transaction's once it is spread. */
    public static String spread(List<Part> parts) {
        return Formatters.moneyUnsigned(parts.stream().mapToLong(Part::cents).sum()) + " over "
                + Formatters.number(parts.size()) + " months: " + Labels.aMonth(parts) + ", "
                + Formatters.monthShort(parts.getFirst().month()) + " to "
                + Formatters.monthShort(parts.getLast().month()) + ".";
    }

    public static String spreadEnded(Txn now) {
        return "No longer spread: all of " + Formatters.moneyUnsigned(now.totalCents()) + " counts on "
                + Formatters.date(now.date()) + ".";
    }

    public static String categorized(Category c) {
        return "Categorized as " + c.name() + ".";
    }

    /** {@code now} is the transaction once it has no manual category. */
    public static String leftToTheRules(Txn now) {
        return switch (now.classification().source()) {
            case PAYMENT, MONEY_IN -> "Left to itself: ";
            case MANUAL, RULE, NONE -> "Left to the rules: ";
        } + undecided(now) + ".";
    }

    private static String undecided(Txn now) {
        return switch (now.classification().source()) {
            case PAYMENT -> "a card payment";
            case MONEY_IN -> "money in";
            case MANUAL, RULE, NONE -> (now.category() == null ? "uncategorized" : now.category().name())
                    + (now.excluded() == null ? "" : ", excluded as " + now.excluded().name());
        };
    }

    public static String excluded(Category reason) {
        return "Excluded: " + reason.name() + ".";
    }

    /** {@code now} is the transaction once its decision gives no reason, which a rule may still do. */
    public static String includedAgain(Txn now) {
        return now.excluded() != null
                ? "Your exclusion is cleared, and a rule still excludes it as " + now.excluded().name() + "."
                : "Included again: " + undecided(now) + ".";
    }

    /** {@code shown} is the name shown after the change; {@code manual} says whether it is the user's. */
    public static String renamed(String shown, boolean manual) {
        return manual ? "Renamed to " + shown + "." : "Your name is cleared: now " + shown + ".";
    }

    public static String noted(boolean has) {
        return has ? "Note saved." : "Note cleared.";
    }

    public static String hidden(int hidden, int count) {
        return hidden == 0 ? "Nothing is hidden."
                : count == 1 ? "Hidden."
                : hidden == count ? "All " + Formatters.number(count) + " copies hidden."
                : Formatters.number(hidden) + " of " + Formatters.number(count) + " copies hidden.";
    }

    /** The line that says which transaction a form is about: the amount is that of one copy. */
    static Cell which(Txn t) {
        return Cell.of(t.merchant() + " · " + Formatters.date(t.date()) + " · " + Formatters.money(t.amountCents())
                + (t.count() > 1 ? " " + Formatters.count(t.count()) : ""), Style.STRONG);
    }

    private static Call call(String method, Txn t) {
        return Call.of(method, Labels.txn(t.key()));
    }
}
