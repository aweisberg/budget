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

import budget.core.app.AssistService.Applied;
import budget.core.app.AssistService.Asks;
import budget.core.app.AssistService.Standing;
import budget.core.app.AssistService.Waiting;
import budget.core.assist.Answer;
import budget.core.classify.Category;
import budget.core.view.Call;
import budget.core.view.Cell;
import budget.core.view.Form;
import budget.core.view.Form.Field;
import budget.core.view.Form.Option;
import budget.core.view.Formatters;
import budget.core.view.Style;
import budget.core.view.screens.ClaudeNote;
import budget.core.view.screens.ProposalScreen;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The forms of the proposal (03 §7.1): its confirmations and the answer to a question, and what each says. */
public final class ProposalForms {
    public static final String CATEGORY = "category";
    public static final String AS = "as";
    public static final String WORDS = "answer";
    public static final String ONCE = "once";
    public static final String RULE = "rule";
    public static final String NOTHING = "Choose a category, or write an answer.";
    public static final String BOTH = "With a category chosen nothing is sent to Claude: leave this empty.";
    public static final String NO_CATEGORY = "Choose one of the categories listed.";
    public static final String NO_WAY = "Choose once or a rule.";

    private ProposalForms() {}

    /** What the answer form holds, as it was typed. */
    public record Typed(String category, String as, String words) {
        public Typed {
            category = category == null ? "" : category.strip();
            as = as == null || as.isBlank() ? ONCE : as.strip();
            words = words == null ? "" : words.strip();
        }
    }

    /**
     * The answer to a question: a category for its transactions that are still uncategorised, once or as a
     * rule, or words for Claude. {@code offered} are the categories that can be given; {@code typed} is what
     * the form holds; {@code errors} are by field.
     */
    public static Form answer(Asks q, List<Category> offered, Typed typed, Map<String, String> errors) {
        int left = q.left().size();
        List<Cell> text = new ArrayList<>(List.of(Cell.of(q.posed().ask().question(), Style.STRONG)));
        q.left().stream().limit(ProposalScreen.LISTED).forEach(t -> text.add(Cell.of(Formatters.date(t.date())
                + "  " + Formatters.money(t.amountCents()) + "  " + ProposalScreen.text(t))));
        if (left > ProposalScreen.LISTED) {
            text.add(Cell.of(ProposalScreen.more(left - ProposalScreen.LISTED)));
        }
        text.add(Cell.of("An answer in words waits until you ask again. It is sent to Claude as you write it, "
                + "numbers included.", Style.MUTED));
        List<Option> categories = new ArrayList<>(List.of(new Option("", "(none: answer in words)", null)));
        offered.forEach(c -> categories.add(new Option(Long.toString(c.id()), c.name(), c.group())));
        return new Form("Answer Claude's question", text, List.of(
                new Field(CATEGORY, "Category", Field.Type.CHOICE, typed.category(), categories, false,
                        errors.get(CATEGORY)),
                new Field(AS, "As", Field.Type.CHOICE, typed.as(), List.of(
                        new Option(ONCE, left == 1 ? "This transaction, once"
                                : "These " + Formatters.number(left) + " transactions, once", "with a category"),
                        new Option(RULE, "A rule", "with a category: the rule form, filled in from "
                                + (left == 1 ? "the transaction" : "the first of them"))), false, errors.get(AS)),
                new Field(WORDS, "Answer", Field.Type.TEXT, typed.words(), null, false, errors.get(WORDS))),
                Call.of(ProposalScreen.ANSWER, Map.of("ref", ProposalScreen.questionRef(q.posed().id()))), "Answer",
                false);
    }

    /** Ask again: how many answers are sent, and what Claude is run with ({@code claude}). */
    public static Form askAgain(Waiting waiting, List<Field> claude) {
        long answered = waiting.questions().stream().filter(Asks::answered).count();
        long open = waiting.open() - answered;
        List<Cell> text = new ArrayList<>(List.of(Cell.of("Sends " + Formatters.counted(answered,
                "answer", "answers") + " of yours to Claude, with the transactions "
                + Formatters.oneOrMany(answered, "its question is", "their questions are") + " about.")));
        if (open > 0) {
            text.add(Cell.of(Formatters.counted(open, "question without an answer stays",
                    "questions without an answer stay") + " as " + Formatters.oneOrMany(open, "it is", "they are")
                    + ".", Style.MUTED));
        }
        return new Form("Ask Claude again?", text, claude, Call.of(ProposalScreen.ASK), "Ask again", false);
    }

    /**
     * Asking by hand: how many transactions have no category ({@code uncategorised}, at least one), what
     * becomes of a proposal that waits ({@code waits}, null when none does), and what Claude is run with
     * ({@code claude}). How many of them the job is about is the form's own field to say, which the user may
     * change before sending it.
     */
    public static Form askByHand(int uncategorised, Waiting waits, List<Field> claude) {
        List<Cell> text = new ArrayList<>(List.of(Cell.of(uncategorised == 1
                ? "Asks Claude about the one transaction without a category."
                : "Asks Claude about the transactions without a category, in every account: "
                        + Formatters.number(uncategorised) + " now, the newest first, as many as Transactions at "
                        + "most says.")));
        if (waits != null) {
            text.add(Cell.of("The suggestions that wait give way to what comes back" + (waits.open() == 0 ? "."
                    : ": " + Formatters.counted(waits.open(), "open question goes", "open questions go")
                            + ", and any answer you have not sent."), Style.WARN));
        }
        return new Form("Ask Claude?", text, claude, Call.of(ClaudeNote.ASK), "Ask", false);
    }

    public static String answeredOnce(int lines, Category category) {
        return Formatters.counted(lines, "line gives", "lines give") + " " + category.name()
                + " once, when you apply.";
    }

    /**
     * Counts what applying would write, and what it would drop. It warns of the rules that change transactions
     * Claude was not asked about, since a narrow table does not show that column; it gives no sum of those
     * transactions, because two rules can change the same one.
     */
    public static Form apply(Waiting waiting) {
        List<Standing> pending = waiting.lines().stream().filter(Standing::pending).toList();
        long added = pending.stream().filter(s -> s.entry().line() instanceof Answer.RuleLine r
                && r.replaces() == null).count();
        long replaced = pending.stream().filter(s -> s.entry().line() instanceof Answer.RuleLine r
                && r.replaces() != null).count();
        long once = pending.size() - added - replaced;
        long declined = waiting.lines().stream()
                .filter(s -> !s.entry().accepted() && !s.entry().refused() && !s.done()).count();
        long refused = waiting.lines().stream().filter(s -> s.entry().refused()).count();
        List<Cell> text = new ArrayList<>();
        if (pending.isEmpty()) {
            text.add(Cell.of("No accepted line is left to write.", Style.STRONG));
        } else {
            List<String> writes = new ArrayList<>();
            if (added > 0) {
                writes.add(Formatters.counted(added, "new rule", "new rules"));
            }
            if (replaced > 0) {
                writes.add(Formatters.counted(replaced, "rule changed", "rules changed"));
            }
            if (once > 0) {
                writes.add(Formatters.counted(once, "transaction", "transactions") + " given a category");
            }
            text.add(Cell.of("Writes " + String.join(", ", writes) + ".", Style.STRONG));
            long reaching = pending.stream().filter(s -> s.others() > 0).count();
            if (reaching > 0) {
                text.add(Cell.of(Formatters.counted(reaching, "of these rules also changes",
                        "of these rules also change") + " transactions Claude was not asked about. Opening a "
                        + "rule shows which.", Style.WARN));
            }
            text.add(Cell.of("Each is an ordinary edit: a rule can be changed or deleted afterwards, and a "
                    + "category set again."));
        }
        if (declined + refused > 0) {
            text.add(Cell.of(Formatters.counted(declined + refused, "other line is", "other lines are")
                    + " dropped: not accepted, or refused.", Style.MUTED));
        }
        if (waiting.open() > 0) {
            text.add(Cell.of(Formatters.counted(waiting.open(), "question stays", "questions stay")
                    + " open, and the suggestions with " + Formatters.oneOrMany(waiting.open(), "it", "them")
                    + ", unless what is written gives the transactions a category."));
        }
        boolean closes = pending.isEmpty() && waiting.open() == 0;
        return new Form(closes ? "Close Claude's suggestions?" : "Apply Claude's suggestions?", text,
                List.of(), Call.of("proposal.apply"), closes ? "Close" : "Apply", false);
    }

    /** {@code proposal} says that suggestions wait; without them it is a failure that is cleared. */
    public static Form dismiss(boolean proposal) {
        return !proposal ? clearFailure(ClaudeNote.DISMISS) : new Form("Dismiss Claude's suggestions?",
                List.of(Cell.of("Nothing of them is written, and they are gone. An import that leaves "
                        + "transactions without a category asks again.")),
                List.of(), Call.of(ClaudeNote.DISMISS), "Dismiss", true);
    }

    /** The confirmation that clears a job's failure, which {@code method} then does. */
    public static Form clearFailure(String method) {
        return new Form("Clear Claude's failure?", List.of(Cell.of("The line that says Claude could not be asked "
                + "goes; its log keeps what happened.")), List.of(), Call.of(method), "Clear", false);
    }

    public static String applied(Applied a) {
        return "Wrote " + written(a) + "." + (a.questions() == 0 ? ""
                : " " + Formatters.counted(a.questions(), "question is", "questions are") + " still open.");
    }

    public static String failed(Applied a) {
        return a.rules() + a.once() == 0 ? "A line could not be applied, and nothing was written: " + a.failed()
                : "Wrote " + written(a) + ", then a line could not be applied: " + a.failed();
    }

    private static String written(Applied a) {
        List<String> parts = new ArrayList<>();
        if (a.rules() > 0) {
            parts.add(Formatters.counted(a.rules(), "rule", "rules"));
        }
        if (a.once() > 0) {
            parts.add(Formatters.counted(a.once(), "category", "categories"));
        }
        return parts.isEmpty() ? "nothing" : String.join(" and ", parts);
    }
}
