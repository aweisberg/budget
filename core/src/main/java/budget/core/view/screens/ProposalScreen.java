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
import static budget.core.view.screens.Labels.right;

import budget.core.app.AssistService.Asks;
import budget.core.app.AssistService.Became;
import budget.core.app.AssistService.Standing;
import budget.core.app.AssistService.Waiting;
import budget.core.assist.Answer;
import budget.core.assist.Asked.AskedTxn;
import budget.core.assist.Material.ConditionLine;
import budget.core.classify.Category;
import budget.core.view.Action;
import budget.core.view.Block;
import budget.core.view.Call;
import budget.core.view.Cell;
import budget.core.view.Formatters;
import budget.core.view.ListBlock;
import budget.core.view.ListBlock.Field.Role;
import budget.core.view.ListBlock.Row;
import budget.core.view.Screen;
import budget.core.view.Style;
import budget.core.view.Text;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * {@code screen.proposal}: what Claude suggests for the transactions an import left uncategorised (03 §7.1),
 * the proposal that waits. The rules, then the transactions to categorise once, each line a row whose
 * {@code ref} is {@code {line}}; then Claude's questions, each with its words, how it stands and the
 * newest {@link #LISTED} of its transactions, whose rows have the {@code ref} {@code {question}}, with a row
 * that counts the rest; then Claude's notes. Every line that is
 * not refused is accepted until the user says otherwise; nothing is written before they apply. A list's
 * title says what the line does and its status whether it is accepted, so a client with room for little
 * else keeps both.
 */
public final class ProposalScreen {
    public static final String METHOD = "screen.proposal";
    public static final String TITLE = "Suggested by Claude";

    private ProposalScreen() {}

    public static final String ASK = "proposal.ask";
    public static final String ANSWER = "proposal.answer";
    public static final String ANSWER_FORM = "proposal.answer.form";
    public static final String CATEGORIZE = "proposal.categorize.form";
    /** What a line says that has nothing left to do: its rule is saved, or its transaction has a category. */
    private static final String SAVED = "Saved";
    private static final String HAS = "Has a category";
    /** What the action that answers the next question is called, which the screen's text says too. */
    private static final String ANSWERS = "Answer a question";

    /**
     * As many of a question's transactions as the screen and the answer form list, the newest. Thirteen
     * questions with a hundred rows cannot be seen together; answering lists every transaction before
     * anything is written, as once lines or in the rule's preview.
     */
    public static final int LISTED = 5;

    /** What stands for the transactions of a question that are not listed. */
    public static String more(int beyond) {
        return "and " + Formatters.number(beyond) + " more";
    }

    public static Map<String, Object> ref(int line) {
        return Map.of("line", line);
    }

    public static Map<String, Object> questionRef(long id) {
        return Map.of("question", id);
    }

    /** The ref of a transaction's row under a question: the question, and the transaction beside it. */
    public static Map<String, Object> questionRef(long id, String txnKey) {
        Map<String, Object> ref = new LinkedHashMap<>(questionRef(id));
        ref.put("txn", txnKey);
        return ref;
    }

    /** The action that opens the proposal from another screen. */
    public static Action open() {
        return new Action("suggestions", "Claude's suggestions",
                "Opens what Claude suggested for uncategorized transactions, to accept or refuse.",
                Action.Role.NORMAL, "Z", Action.Scope.SCREEN, Call.of(METHOD));
    }

    /** The screen when no proposal waits. */
    public static Screen none() {
        return new Screen(Call.of(METHOD), TITLE, null, List.of(new Text(List.of(
                Cell.of("No suggestions wait.", Style.STRONG),
                Cell.of("Claude is asked after an import that leaves transactions without a category.",
                        Style.MUTED)))), List.of(), null);
    }

    /** {@code categories} are every category by id; {@code accounts} the accounts' names by id. */
    public static Screen build(Waiting waiting, Map<Long, Category> categories, Map<String, String> accounts) {
        List<Row> rules = new ArrayList<>();
        List<Row> once = new ArrayList<>();
        for (Standing s : waiting.lines()) {
            switch (s.entry().line()) {
                case Answer.RuleLine r -> rules.add(row(s, List.of(
                        Cell.of(RuleWords.sets(r.spec(), categories)), state(s),
                        Cell.of(RuleWords.conditions(r.spec())), Cell.of(place(s, r)),
                        s.done() || s.trouble() != null ? Labels.none() : Cell.of(Formatters.number(s.decides())),
                        s.others() == 0 ? Labels.none()
                                : Cell.of(Formatters.number(s.others()) + " would change", Style.WARN),
                        why(s))));
                case Answer.RefusedRule r -> rules.add(row(s, List.of(
                        Cell.of(sets(r)), state(s), Cell.of(conditions(r.conditions())),
                        Labels.none(), Labels.none(), Labels.none(), why(s))));
                case Answer.OnceLine o -> once.add(row(s, List.of(
                        Cell.of(text(s.txn())), state(s), Cell.of(categories.get(
                                s.done() ? waiting.has().getOrDefault(o.txnKey(), o.categoryId()) : o.categoryId())
                                .name()),
                        Labels.money(s.txn().amountCents()), Cell.of(Formatters.date(s.txn().date())),
                        Labels.orNone(accounts.get(s.txn().accountId())), why(s))));
                case Answer.RefusedOnce o -> once.add(row(s, List.of(
                        s.txn() == null ? Labels.none() : Cell.of(text(s.txn())), state(s),
                        Labels.orNone(o.category()),
                        s.txn() == null ? Labels.none() : Labels.money(s.txn().amountCents()),
                        s.txn() == null ? Labels.none() : Cell.of(Formatters.date(s.txn().date())),
                        s.txn() == null ? Labels.none() : Labels.orNone(accounts.get(s.txn().accountId())),
                        why(s))));
            }
        }
        long pending = waiting.lines().stream().filter(Standing::pending).count();
        List<Block> blocks = new ArrayList<>();
        List<Cell> first = became(waiting);
        first.add(Cell.of("Nothing is written until you apply; a line you do not accept is dropped then.",
                Style.MUTED));
        blocks.add(new Text(first));
        if (!rules.isEmpty()) {
            blocks.add(new Text(List.of(Cell.of("Rules", Style.STRONG))));
            blocks.add(new ListBlock(List.of(
                    elastic("sets", "Sets", Role.TITLE, 1),
                    field("state", "State", Role.STATUS, 2),
                    elastic("when", "When", Role.SUBTITLE, 3),
                    field("place", "As", Role.META, 4),
                    right("decides", "Of those asked", Role.META, 5),
                    field("others", "Others", Role.META, 6),
                    elastic("why", "Why", Role.META, 7)), rules, ListBlock.Select.ROW, null));
        }
        if (!once.isEmpty()) {
            blocks.add(new Text(List.of(Cell.of("Categorised once", Style.STRONG))));
            blocks.add(new ListBlock(List.of(
                    elastic("text", "Transaction", Role.TITLE, 1),
                    field("state", "State", Role.STATUS, 2),
                    field("category", "Category", Role.SUBTITLE, 3),
                    right("amount", "Amount", Role.VALUE, 4),
                    field("date", "Date", Role.META, 5),
                    field("account", "Account", Role.META, 7),
                    elastic("why", "Why", Role.META, 6)), once, ListBlock.Select.ROW, null));
        }
        if (rules.isEmpty() && once.isEmpty() && waiting.questions().isEmpty()) {
            blocks.add(new Text(List.of(Cell.of("Claude suggests nothing for them.", Style.STRONG))));
        }
        Asks next = waiting.asking() ? null : next(waiting.questions());
        if (!waiting.questions().isEmpty()) {
            List<Cell> said = new ArrayList<>(List.of(Cell.of("Questions", Style.STRONG)));
            if (next != null) {
                said.add(Cell.of(ANSWERS + " opens the next one: give its transactions a category, the listed and "
                        + "the rest alike, or answer in words, which Ask again sends to Claude.", Style.MUTED));
            }
            blocks.add(new Text(said));
        }
        boolean rows = !rules.isEmpty() || !once.isEmpty();
        for (Asks q : waiting.questions()) {
            blocks.add(new Text(List.of(Cell.of(q.posed().ask().question(), Style.STRONG), stands(q))));
            if (!q.txns().isEmpty()) {
                rows = true;
                blocks.add(transactions(q, waiting.has(), categories, accounts));
            }
        }
        if (!waiting.proposal().notes().isEmpty()) {
            List<Cell> notes = new ArrayList<>(List.of(Cell.of("Claude's notes", Style.STRONG)));
            waiting.proposal().notes().lines().filter(l -> !l.isBlank()).forEach(l -> notes.add(Cell.of(l.strip())));
            blocks.add(new Text(notes));
        }
        List<Action> actions = new ArrayList<>();
        Action answer = next == null ? null : new Action("answer", ANSWERS,
                "Answers what Claude asked: with a category, once or as a rule, or in your own words.",
                Action.Role.NORMAL, "N",
                Action.Scope.SCREEN, Call.of(ANSWER_FORM, Map.of("ref", questionRef(next.posed().id()))));
        boolean unanswered = next != null && next.posed().answer() == null;
        if (unanswered) {
            actions.add(answer);
        }
        if (rows) {
            actions.add(Labels.open("Open",
                    "Opens what the row is about: the suggested rule, the transaction, or the question.",
                    Call.of("proposal.open")));
        }
        if (!rules.isEmpty() || !once.isEmpty()) {
            actions.add(Labels.accept(Action.Scope.ROW, Call.of("proposal.toggle")));
        }
        if (waiting.answered() && !waiting.asking()) {
            actions.add(new Action("ask", "Ask again",
                    "Sends your answers to Claude; the suggestions give way to what comes back.",
                    Action.Role.NORMAL, "T", Action.Scope.SCREEN, Call.of(ASK)));
        }
        if (answer != null && !unanswered) {
            actions.add(answer);
        }
        if (pending > 0 || waiting.open() == 0) {
            actions.add(pending == 0
                    ? new Action("apply", "Close",
                            "Puts the suggestions away once you confirm; none is accepted, so none is written.",
                            Action.Role.PRIMARY, "y", Action.Scope.SCREEN, Call.of("proposal.apply"))
                    : new Action("apply", "Apply",
                            "Writes the accepted suggestions as rules and categories, once you confirm.",
                            Action.Role.PRIMARY, "y", Action.Scope.SCREEN, Call.of("proposal.apply")));
        }
        if (!once.isEmpty() || waiting.questions().stream().anyMatch(q -> !q.txns().isEmpty())) {
            actions.add(TransactionScreen.categorize(Action.Role.NORMAL, Action.Scope.ROW, Call.of(CATEGORIZE)));
        }
        actions.add(new Action("dismiss", "Dismiss",
                "Throws the suggestions away once you confirm; nothing of them is written.",
                Action.Role.DESTRUCTIVE, "D", Action.Scope.SCREEN, Call.of("proposal.dismiss")));
        return new Screen(Call.of(METHOD), TITLE, null, blocks, actions, status(waiting));
    }

    /**
     * The question the action answers: the first open one that has no answer yet, and when each has an
     * answer in words, the first open one. Null when none is open.
     */
    private static Asks next(List<Asks> questions) {
        List<Asks> open = questions.stream().filter(Asks::open).toList();
        return open.stream().filter(q -> q.posed().answer() == null).findFirst()
                .orElse(open.isEmpty() ? null : open.getFirst());
    }

    /**
     * What became of the transactions asked about: the four counts, which add up to how many there were,
     * and of those nothing here is about, that they are still to do.
     */
    private static List<Cell> became(Waiting waiting) {
        Became b = waiting.became();
        boolean suggested = waiting.lines().stream()
                .anyMatch(s -> s.entry().line() instanceof Answer.RuleLine && !s.done());
        long asking = waiting.questions().stream().filter(q -> !q.posed().refused()).count();
        List<String> parts = new ArrayList<>();
        if (b.rules() > 0) {
            parts.add((suggested ? "the suggested rules would decide " : "rules decide ")
                    + Formatters.number(b.rules()));
        }
        if (b.once() > 0) {
            parts.add(Formatters.counted(b.once(), "is", "are") + " categorised once");
        }
        if (b.questions() > 0) {
            parts.add(Formatters.oneOrMany(asking, "the question is", "the questions are") + " about "
                    + Formatters.number(b.questions()));
        }
        if (b.nothing() > 0) {
            parts.add(Formatters.counted(b.nothing(), "has", "have") + " no suggestion");
        }
        String last = parts.removeLast();
        List<Cell> said = new ArrayList<>(List.of(Cell.of("Of the " + Formatters.transactions(b.asked())
                + " Claude was asked about, " + (parts.isEmpty() ? "" : String.join(", ", parts) + " and ") + last
                + ".", Style.MUTED)));
        if (b.nothing() > 0) {
            said.add(Cell.of(Formatters.oneOrMany(b.nothing(), "That one stays",
                    "Those " + Formatters.number(b.nothing()) + " stay") + " without a category; the patterns "
                    + "screen can ask about " + Formatters.oneOrMany(b.nothing(), "it", "them") + " again.",
                    Style.MUTED));
        }
        return said;
    }

    /**
     * The newest of a question's transactions, each a row that opens the question and says what category
     * its transaction has now, and how many more. {@code has} is the category of each that has one.
     */
    private static ListBlock transactions(Asks q, Map<String, Long> has, Map<Long, Category> categories,
            Map<String, String> accounts) {
        long id = q.posed().id();
        List<Row> rows = new ArrayList<>();
        for (AskedTxn t : q.txns().subList(0, Math.min(LISTED, q.txns().size()))) {
            rows.add(Row.data("q" + id + "." + (rows.size() + 1), questionRef(id, t.key()), List.of(
                    Cell.of(text(t)),
                    has.containsKey(t.key()) ? Labels.category(categories.get(has.get(t.key()))) : Labels.none(),
                    Labels.money(t.amountCents()), Cell.of(Formatters.date(t.date())),
                    Labels.orNone(accounts.get(t.accountId())))));
        }
        if (q.txns().size() > LISTED) {
            rows.add(Row.group(List.of(Cell.of(more(q.txns().size() - LISTED) + " of the "
                    + Formatters.number(q.txns().size()) + " this question is about"), Cell.of(""), Cell.of(""),
                    Cell.of(""), Cell.of(""))));
        }
        return new ListBlock(List.of(
                elastic("text", "Transaction", Role.TITLE, 1),
                field("category", "Category", Role.SUBTITLE, 2),
                right("amount", "Amount", Role.VALUE, 3),
                field("date", "Date", Role.META, 4),
                field("account", "Account", Role.META, 5)), rows, ListBlock.Select.ROW, null);
    }

    /** How a question stands: refused and why, answered by what was done, answered in words, or not answered. */
    private static Cell stands(Asks q) {
        if (q.posed().ask() instanceof Answer.RefusedQuestion refused) {
            return Cell.of("Refused: " + refused.refusal(), Style.BAD);
        }
        if (q.done()) {
            return Cell.of("Answered: " + Formatters.oneOrMany(q.txns().size(), "its transaction has",
                    "its transactions have") + " a category.", Style.GOOD);
        }
        return q.posed().answer() == null ? Cell.of("Not answered.", Style.MUTED)
                : Cell.of("Your answer, sent when you ask again: " + q.posed().answer());
    }

    private static Row row(Standing s, List<Cell> cells) {
        return Row.data(Integer.toString(s.n()), ref(s.n()), cells);
    }

    private static Cell state(Standing s) {
        if (s.entry().refused()) {
            return Cell.of("Refused", Style.BAD);
        }
        if (s.done()) {
            return Cell.of(s.entry().line() instanceof Answer.RuleLine ? SAVED : HAS, Style.GOOD);
        }
        if (!s.entry().accepted()) {
            return Cell.of("Not accepted", Style.MUTED);
        }
        return s.entry().failed() != null || s.trouble() != null ? Cell.of("Cannot be applied", Style.BAD)
                : Cell.of("Accepted");
    }

    /** Why the line cannot be taken or applied, where it cannot; and otherwise Claude's reason. */
    private static Cell why(Standing s) {
        String refusal = switch (s.entry().line()) {
            case Answer.RefusedRule r -> r.refusal();
            case Answer.RefusedOnce o -> o.refusal();
            default -> s.done() ? null : s.trouble() != null ? s.trouble() : s.entry().failed();
        };
        return refusal != null ? Cell.of(refusal, Style.BAD) : Labels.orNone(emptyToNull(s.entry().line().why()));
    }

    private static String place(Standing s, Answer.RuleLine r) {
        if (r.replaces() != null) {
            return s.replaces() == null ? "In place of a rule that is gone"
                    : "In place of rule " + Formatters.number(s.replaces().position());
        }
        return s.before() == null ? "New, tested last"
                : "New, before rule " + Formatters.number(s.before().position());
    }

    /** The text a transaction asked about is listed by: its source's merchant text, or its description. */
    public static String text(AskedTxn t) {
        return t.merchantHint().isBlank() ? t.description() : t.merchantHint();
    }

    /** What a refused rule would have set, as far as the answer said. */
    private static String sets(Answer.RefusedRule r) {
        return sets(r.category(), r.merchant());
    }

    /** What a rule an answer gave would set, as it said it: each is null where it said none. */
    static String sets(String category, String merchant) {
        List<String> parts = new ArrayList<>();
        if (category != null) {
            parts.add(category);
        }
        if (merchant != null) {
            parts.add("named “" + merchant + "”");
        }
        return parts.isEmpty() ? "Nothing" : String.join(", ", parts);
    }

    static String conditions(List<ConditionLine> conditions) {
        return conditions.isEmpty() ? "No condition" : conditions.stream()
                .map(c -> c.field() + " " + RuleWords.operator(c.op()) + " “" + c.value() + "”")
                .collect(Collectors.joining(" and "));
    }

    private static String status(Waiting waiting) {
        long pending = waiting.lines().stream().filter(Standing::pending).count();
        long saved = waiting.lines().stream().filter(s -> s.done() && s.entry().line() instanceof Answer.RuleLine)
                .count();
        long has = waiting.lines().stream().filter(s -> s.done() && s.entry().line() instanceof Answer.OnceLine)
                .count();
        long refused = waiting.lines().stream().filter(s -> s.entry().refused()).count();
        long declined = waiting.lines().size() - pending - saved - has - refused;
        return Formatters.number(pending) + " to apply" + some(declined, "not accepted")
                + some(saved, SAVED.toLowerCase(Locale.ROOT))
                + some(has, Formatters.oneOrMany(has, "has", "have") + " a category")
                + some(refused, "refused") + (waiting.open() == 0 ? ""
                        : ", " + Formatters.counted(waiting.open(), "question open", "questions open"));
    }

    private static String some(long n, String what) {
        return n == 0 ? "" : ", " + Formatters.number(n) + " " + what;
    }

    private static String emptyToNull(String text) {
        return text.isEmpty() ? null : text;
    }
}
