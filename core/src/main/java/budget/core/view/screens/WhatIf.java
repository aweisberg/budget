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

import budget.core.app.BrowseService.Txn;
import budget.core.budget.Period;
import budget.core.view.Action;
import budget.core.view.Call;
import budget.core.view.Formatters;
import budget.core.view.Style;

/**
 * The words of "what if I hadn't spent that" (03 §4.4) that more than one screen says: the action that marks a
 * transaction and the one that clears a period's marks, how a marked transaction shows, and what the two
 * methods answer.
 */
public final class WhatIf {
    public static final String METHOD = "txn.whatif";
    public static final String CLEAR = "txn.whatif.clear";
    /** Beside the merchant of a marked transaction, which a list shows at every width; its kind says it too. */
    public static final String MARK = "⊘";
    /** The style of what is marked, and of what is worked out without it. */
    public static final Style STYLE = Style.ACCENT;
    public static final String MARKED = "Marked as a what-if.";
    public static final String UNMARKED = "No longer a what-if.";

    private WhatIf() {}

    /** Marks the transaction of the row or the screen, or unmarks it when it is marked. */
    public static Action toggle(Action.Scope scope, Call call) {
        return new Action("what_if", "What if",
                "Marks the transaction to see totals as if it were not spent; again to unmark.",
                Action.Role.NORMAL, "w", scope, call);
    }

    /** Unmarks every marked transaction dated in the period. */
    public static Action clear(Period period) {
        return new Action("clear_what_ifs", "Clear what-ifs",
                "Unmarks every what-if of the period shown; no transaction is changed.",
                Action.Role.NORMAL, "W", Action.Scope.SCREEN, Call.of(CLEAR, Labels.in(period)));
    }

    /** {@code 1 what-if}, {@code 12 what-ifs}. */
    public static String count(int n) {
        return Formatters.counted(n, "what-if", "what-ifs");
    }

    /** The style of a transaction's kind and amount: its kind's, unless it is marked. */
    public static Style style(Txn t) {
        return t.whatIf() ? STYLE : Labels.style(t.kind());
    }

    /**
     * A transaction's kind in words (03 §5.5), which say so when it is marked, and which part it is when the
     * row is a part of one spread over months (03 §3).
     */
    public static String kind(Txn t) {
        return Labels.kind(t) + (t.whatIf() ? ", what if" : "") + (t.part() == null ? ""
                : ", part " + Formatters.number(t.part().part() + 1) + " of " + Formatters.number(t.part().parts()));
    }

    /** Why a transaction that {@link Txn#canBeMarked cannot be marked} cannot, in one line. */
    public static String refusal(Txn t) {
        return Labels.onlyASpend("be marked what if", t);
    }

    /** What clearing a period answers. */
    public static String cleared(int n, Period period) {
        String in = " in " + Formatters.period(period) + ".";
        return n == 0 ? "Nothing is marked what if" + in : "Cleared " + count(n) + in;
    }
}
