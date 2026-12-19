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

import budget.core.app.ConfigPlan.Effects;
import budget.core.app.ReviewService;
import budget.core.app.ReviewService.Applied;
import budget.core.app.ReviewService.Together;
import budget.core.view.Call;
import budget.core.view.Cell;
import budget.core.view.Form;
import budget.core.view.Form.Field;
import budget.core.view.Form.Option;
import budget.core.view.Formatters;
import budget.core.view.Style;
import budget.core.view.screens.ClaudeNote;
import budget.core.view.screens.ReviewScreen;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/** The forms of the review of all rules (03 §7.1): the one that starts it, and its confirmations. */
public final class ReviewForms {
    public static final String ASK = "review.ask";
    public static final String MONTHS = "months";
    /** The choice of every transaction there is. */
    public static final String EVERYTHING = "all";
    public static final String NO_PERIOD = "Choose one of the periods listed.";

    private ReviewForms() {}

    /** How far back the review looks, as the form sends it: a number of months, or everything. */
    public static String sent(Integer months) {
        return months == null ? EVERYTHING : Integer.toString(months);
    }

    /** Every period the form offers, as it sends them. */
    public static List<String> periods() {
        return Stream.concat(ReviewService.MONTHS.stream().map(ReviewForms::sent), Stream.of(EVERYTHING)).toList();
    }

    /**
     * How far to look back, holding {@code months} as it was sent, and what Claude is run with
     * ({@code claude}). {@code rules} is how many rules there are.
     */
    public static Form ask(int rules, String months, String monthsError, List<Field> claude) {
        List<Option> periods = new ArrayList<>();
        ReviewService.MONTHS.forEach(m -> periods.add(new Option(sent(m), "The last " + m + " months", null)));
        periods.add(new Option(EVERYTHING, "Everything", "every transaction there is"));
        List<Field> fields = new ArrayList<>(List.of(new Field(MONTHS, "Transactions", Field.Type.CHOICE, months,
                periods, false, monthsError)));
        fields.addAll(claude);
        return new Form("Review the rules with Claude", List.of(
                Cell.of("Claude reads " + Formatters.oneOrMany(rules, "the rule", "all " + Formatters.number(rules)
                        + " rules") + " against the posted transactions of a period, and suggests rules to remove, "
                        + "to merge and to put right."),
                Cell.of("The rules, and of each transaction its date, amount, account and masked text, are sent "
                        + "to Claude: of more than " + Formatters.number(ReviewService.MOST) + " transactions the "
                        + "newest. Nothing changes until you accept a suggestion and apply.", Style.MUTED)),
                fields, Call.of(ASK), "Review", false);
    }

    /** What everything accepted would do together. */
    public static Form apply(Together together) {
        Effects effects = together.effects();
        List<Cell> text = new ArrayList<>(List.of(Cell.of("Makes " + Formatters.counted(together.suggestions(),
                "suggestion", "suggestions") + " as rule edits, together.", Style.STRONG)));
        if (effects.changed() == 0) {
            text.add(Cell.of("No transaction changes category or merchant name."));
        } else {
            text.add(Cell.of(Formatters.transactions(effects.changed()) + " would change: "
                    + Formatters.number(effects.categoryChanges()) + " the category, "
                    + Formatters.number(effects.merchantChanges()) + " the merchant name.",
                    effects.categoryChanges() > 0 ? Style.WARN : null));
        }
        text.add(Cell.of("Each is an ordinary edit: a rule can be changed, added again or deleted afterwards. The "
                + "suggestions you did not accept are dropped.", Style.MUTED));
        return new Form("Apply Claude's review?", text, List.of(), Call.of(ReviewScreen.APPLY), "Apply", false);
    }

    /** {@code review} says that a review waits; without one it is a failure that is cleared. */
    public static Form dismiss(boolean review) {
        return !review ? ProposalForms.clearFailure(ClaudeNote.DISMISS_REVIEW) : new Form("Dismiss Claude's review?",
                List.of(Cell.of("No rule is changed, and the suggestions are gone.")), List.of(),
                Call.of(ClaudeNote.DISMISS_REVIEW), "Dismiss", true);
    }

    public static String applied(Applied a) {
        List<String> parts = new ArrayList<>();
        if (a.removed() > 0) {
            parts.add(Formatters.counted(a.removed(), "rule", "rules") + " removed");
        }
        if (a.added() > 0) {
            parts.add(Formatters.counted(a.added(), "rule", "rules") + " added");
        }
        return String.join(", ", parts) + ". " + (a.changed() == 0 ? "No transaction changed."
                : Formatters.counted(a.changed(), "transaction", "transactions") + " changed.");
    }
}
