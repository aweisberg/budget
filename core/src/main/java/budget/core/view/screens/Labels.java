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

import budget.core.app.BrowseService.Txn;
import budget.core.budget.Part;
import budget.core.app.PaidCard;
import budget.core.budget.Period;
import budget.core.classify.Category;
import budget.core.classify.Kind;
import budget.core.classify.NoCategory;
import budget.core.classify.Rule;
import budget.core.model.ChangeKind;
import budget.core.model.FileStatus;
import budget.core.model.TxnOp;
import budget.core.view.Action;
import budget.core.view.Call;
import budget.core.view.Cell;
import budget.core.view.Formatters;
import budget.core.view.ListBlock.Field;
import budget.core.view.Style;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * Words and pieces shared by the screens and forms. An action key means one thing on every screen that has
 * it, but for the keys that {@code ProtocolGoldenTest} lists with what each of them means.
 */
public final class Labels {
    public static final String UNCATEGORIZED = "Uncategorized";
    /** The filter that keeps the card payments. */
    public static final String CARD_PAYMENTS = "Card payments";
    /** What stands for a category on money in that has none (03 §5.5), and its kind's name. */
    public static final String MONEY_IN = "Money in";

    private Labels() {}

    /** A file's status as a styled cell. */
    public static Cell fileStatus(FileStatus status) {
        return switch (status) {
            case ACCEPTED -> Cell.of("Accepted", Style.GOOD);
            case FAILED -> Cell.of("Failed", Style.BAD);
            case UNRECOGNIZED -> Cell.of("Unrecognized", Style.WARN);
            case NEEDS_ACCOUNT -> Cell.of("Needs account", Style.WARN);
            case WITHDRAWN -> Cell.of("Withdrawn", Style.MUTED);
        };
    }

    /** The kind of change that gave a file its state or a transaction its version. */
    public static String change(ChangeKind kind) {
        return switch (kind) {
            case IMPORT -> "Import";
            case ASSIGN -> "Account assigned";
            case WITHDRAW -> "Withdrawal";
            case REPARSE -> "Reparse";
            // None of these gives a file a state or a transaction a version.
            case DECISION, CATEGORY, RULE, BUDGET, ACCOUNT, APPLY -> word(kind);
        };
    }

    public static String op(TxnOp op) {
        return switch (op) {
            case ADD -> "Added";
            case CHANGE -> "Changed";
            case REMOVE -> "Removed";
        };
    }

    public static String time(Instant at, ZoneId zone) {
        return Formatters.dateTime(LocalDateTime.ofInstant(at, zone));
    }

    /** A category's name; none reads {@code Uncategorized}, and one whose amounts are not counted is muted. */
    public static Cell category(Category c) {
        return c == null ? Cell.of(UNCATEGORIZED, Style.WARN)
                : Cell.of(c.name(), c.kind().counts() ? null : Style.MUTED);
    }

    /** What stands for a category on a card payment: on the side that paid, with the card's name. */
    public static String payment(PaidCard paying) {
        return paying.cardSide() ? "Card payment" : "Card payment: " + paying.name();
    }

    /**
     * What a category column says of a transaction: its category, for a card payment {@link #payment}, and
     * for money in without a category that. The last two are muted like a category that is not counted.
     */
    public static Cell category(Txn t) {
        return t.paying() != null ? Cell.of(payment(t.paying()), Style.MUTED)
                : t.classification().moneyIn() ? Cell.of(MONEY_IN, Style.MUTED)
                : category(t.category());
    }

    /**
     * {@link #category(Txn)} for what is known by a category's name: with none, a card payment by the card
     * it pays, money in by {@code moneyIn}, and anything else reads {@code Uncategorized}.
     */
    public static String category(String name, PaidCard paying, boolean moneyIn) {
        return name != null ? name : paying != null ? payment(paying) : moneyIn ? MONEY_IN : UNCATEGORIZED;
    }

    /** A transaction's kind in words (03 §5.5). */
    public static String kind(Kind kind) {
        return switch (kind) {
            case SPEND -> "Spend";
            case REFUND -> "Refund";
            case CARD_PAYMENT -> "Card payment";
            case TRANSFER -> "Transfer";
            case EXCLUDED -> "Excluded";
            case MONEY_IN -> MONEY_IN;
        };
    }

    /** A transaction's kind in words, which for an excluded one say the reason: {@code Excluded: Reimbursed}. */
    public static String kind(Txn t) {
        return t.kind() == Kind.EXCLUDED ? kind(Kind.EXCLUDED) + ": " + t.excluded().name() : kind(t.kind());
    }

    /** Why what only a spend with an amount takes is refused of a transaction that is none, in one line. */
    public static String onlyASpend(String can, Txn t) {
        String why = switch (t.kind()) {
            case SPEND -> t.copies() == 0 ? "is hidden" : "has no amount";
            case REFUND -> "is a refund";
            case CARD_PAYMENT -> "is a card payment";
            case TRANSFER -> "is a transfer";
            case EXCLUDED -> "is excluded";
            case MONEY_IN -> "is money in";
        };
        return "Only a spend can " + can + ", and this transaction " + why + ".";
    }

    /** What each part of a spread purchase comes to, and the last where rounding leaves it another amount. */
    public static String aMonth(List<Part> parts) {
        long each = parts.getFirst().cents();
        long last = parts.getLast().cents();
        return Formatters.moneyUnsigned(each) + " a month"
                + (last == each ? "" : ", " + Formatters.moneyUnsigned(last) + " the last");
    }

    /** The style of a kind's own cells: none for a spend, so that it is the plain one among the coloured. */
    public static Style style(Kind kind) {
        return switch (kind) {
            case SPEND -> null;
            case REFUND -> Style.GOOD;
            case CARD_PAYMENT -> Style.PAYMENT;
            case TRANSFER -> Style.TRANSFER;
            case EXCLUDED -> Style.EXCLUDED;
            case MONEY_IN -> Style.MONEY_IN;
        };
    }

    /**
     * The style of every cell of a transaction's row in a list: struck through for an excluded one, which is
     * listed and counts for nothing; null for any other, whose cells have their own.
     */
    public static Style row(Txn t) {
        return t.kind() == Kind.EXCLUDED ? Style.STRUCK : null;
    }

    /** The label of the total of the amounts of a kind that a list does not count. */
    public static String notCounted(Kind kind) {
        return switch (kind) {
            case CARD_PAYMENT -> "Card payments (not counted)";
            case TRANSFER -> "Transfers (not counted)";
            case EXCLUDED -> "Excluded (not counted)";
            case MONEY_IN -> "Money in (not counted)";
            case SPEND, REFUND -> throw new IllegalArgumentException(kind + " is counted");
        };
    }

    /** A rule by its position, with its note when it has one: {@code Rule 3 “Coffee”}. */
    public static String rule(Rule r) {
        return "Rule " + r.position() + (r.spec().note() == null ? "" : " “" + r.spec().note() + "”");
    }

    /** The params that name one transaction. */
    public static Map<String, Object> txn(String key) {
        return Map.of("ref", Map.of("txn", key));
    }

    /**
     * The ref of a row that is one category in one period, which is what {@code screen.transactions} opens
     * and, in a month, {@code budget.form} sets a budget for.
     */
    public static Map<String, Object> categoryIn(long categoryId, Period period) {
        Map<String, Object> ref = new LinkedHashMap<>();
        ref.put("category", categoryId);
        put(ref, period);
        return ref;
    }

    /** The ref of a row that is what is uncategorised in one period. */
    public static Map<String, Object> uncategorizedIn(Period period) {
        Map<String, Object> ref = new LinkedHashMap<>();
        ref.put(TransactionsScreen.param(NoCategory.UNCATEGORIZED), true);
        put(ref, period);
        return ref;
    }

    /** The ref of a row that is a period and nothing narrower: {@code screen.transactions} opens all of it. */
    public static Map<String, Object> in(Period period) {
        Map<String, Object> ref = new LinkedHashMap<>();
        put(ref, period);
        return ref;
    }

    /** A period as params and refs name it: {@code from} and {@code to}, each a date as {@code 2026-03-09}. */
    public static void put(Map<String, Object> params, Period period) {
        params.put("from", period.first().toString());
        params.put("to", period.last().toString());
    }

    /** What a list narrowed to one reason to have no category is called. */
    public static String noCategory(NoCategory why) {
        return switch (why) {
            case UNCATEGORIZED -> UNCATEGORIZED;
            case PAYMENTS -> CARD_PAYMENTS;
            case MONEY_IN -> MONEY_IN;
        };
    }

    /** An amount of money; nothing at all is muted. */
    public static Cell money(long cents) {
        return money(cents, null);
    }

    /** An amount of money in the style given, or without one as {@link #money(long)}. */
    public static Cell money(long cents, Style style) {
        return Cell.of(Formatters.money(cents), style != null ? style : cents == 0 ? Style.MUTED : null);
    }

    public static Cell none() {
        return Cell.of("—", Style.MUTED);
    }

    public static Cell orNone(String text) {
        return text == null ? none() : Cell.of(text);
    }

    public static Field field(String name, String title, Field.Role role, int priority) {
        return new Field(name, title, role, priority, Field.Align.LEFT);
    }

    /** A column of free text of any length: a merchant's name, a statement's text, a note, a file's name. */
    public static Field elastic(String name, String title, Field.Role role, int priority) {
        return new Field(name, title, role, priority, Field.Align.LEFT, true);
    }

    public static Field right(String name, String title, Field.Role role, int priority) {
        return new Field(name, title, role, priority, Field.Align.RIGHT);
    }

    /** What Enter or a tap does with a row: {@code hint} says what opens. */
    public static Action open(String label, String hint, Call call) {
        return new Action("open", label, hint, Action.Role.NORMAL, "enter", Action.Scope.ROW, call);
    }

    /** Opens the form that changes the rule of the row or the screen. */
    public static Action editRule(Action.Scope scope, Call call) {
        return new Action("edit", "Edit",
                "Changes the rule's conditions or what it sets; you see the effect before saving.",
                Action.Role.NORMAL, "e", scope, call);
    }

    public static Action toggleRule(Action.Scope scope, Call call) {
        return new Action("toggle", "Enable or disable", "Switches the rule off without deleting it, or on again.",
                Action.Role.NORMAL, "o", scope, call);
    }

    /** Accepts one of Claude's suggestions or takes the acceptance back: of a proposal's and of a review's. */
    public static Action accept(Action.Scope scope, Call call) {
        return new Action("accept", "Accept or not",
                "Switches this suggestion between accepted and not; only accepted ones are applied.",
                Action.Role.NORMAL, "o", scope, call);
    }

    /** Makes a rule from the transaction of the row or the screen. */
    public static Action ruleFrom(Action.Scope scope, Call call) {
        return new Action("rule", "Rule from this",
                "Starts a rule from this transaction's text; you see its effect before saving.",
                Action.Role.NORMAL, "+", scope, call);
    }

    /**
     * The actions of a screen that is of a period (03 §4.3), the same on every one and first after the action
     * the screen leads with: {@code p} opens {@code form}, which chooses the period, and {@code [} and
     * {@code ]} move by the period's own length, to the one before and to the one after, each while
     * {@code reach} goes beyond this one on that side. {@code reach} is from the first to the last date there
     * is anything on, null when there is nothing; {@code to} is the call that answers the screen of a period.
     * The labels are short, so that a footer has room for the screen's own actions after them: how far a move
     * goes is in the subtitle, which says the period.
     */
    public static List<Action> period(Call form, Period period, Period reach, Function<Period, Call> to) {
        List<Action> actions = new ArrayList<>();
        actions.add(new Action("range", "Period",
                "Chooses which month, year or dates this screen is about.",
                Action.Role.NORMAL, "p", Action.Scope.SCREEN, form));
        if (reach != null && reach.first().isBefore(period.first())) {
            actions.add(new Action("previous", "Earlier",
                    "Goes to the period just before the one shown.",
                    Action.Role.PREVIOUS, "[", Action.Scope.SCREEN, to.apply(period.plus(-1))));
        }
        if (reach != null && period.last().isBefore(reach.last())) {
            actions.add(new Action("next", "Later",
                    "Goes to the period just after the one shown.",
                    Action.Role.NEXT, "]", Action.Scope.SCREEN, to.apply(period.plus(1))));
        }
        return actions;
    }

    /**
     * The action that shows a screen of a calendar month by year and one of a calendar year by month (03
     * §4.1): a month's year, and of a year its last month, or the month {@code reach} ends in when the year
     * holds it. No other period has it.
     */
    public static Optional<Action> by(Period period, Period reach, Function<Period, Call> to) {
        return period.switched(reach == null ? null : YearMonth.from(reach.last())).map(other -> {
            String unit = other.isYear() ? "year" : "month";
            return new Action("by_" + unit, "By " + unit,
                    other.isYear() ? "Widens the period from this month to the whole year it is in."
                            : "Narrows the period from this year to its latest month.",
                    Action.Role.NORMAL, "y", Action.Scope.SCREEN, to.apply(other));
        });
    }

    public static Action imports() {
        return new Action("imports", "Imports",
                "Lists every file that was imported, and what was read from each.",
                Action.Role.NORMAL, "i", Action.Scope.SCREEN, Call.of(ImportsScreen.METHOD));
    }

    public static Action importFiles() {
        return new Action("import", "Import files",
                "Reads bank exports you choose and adds their transactions.",
                Action.Role.PRIMARY, "u", Action.Scope.SCREEN, Call.of("import.form"));
    }

    /** Opens the uncategorised transactions of a period. */
    public static Action uncategorized(Period period) {
        return new Action("uncategorized", UNCATEGORIZED,
                "Lists the transactions of the period that have no category yet.",
                Action.Role.NORMAL, "z", Action.Scope.SCREEN,
                Call.of(TransactionsScreen.METHOD, uncategorizedIn(period)));
    }
}
