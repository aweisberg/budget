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

import budget.core.app.AssistService;
import budget.core.app.AssistService.Applied;
import budget.core.app.AssistService.Asks;
import budget.core.app.AssistService.Standing;
import budget.core.app.AssistService.Waiting;
import budget.core.app.CategoryService;
import budget.core.app.RuleService;
import budget.core.assist.Answer;
import budget.core.assist.Asked.AskedTxn;
import budget.core.classify.Category;
import budget.core.classify.CategoryKind;
import budget.core.classify.Rule;
import budget.core.model.DomainException;
import budget.core.rpc.RuleMethods.RuleRef;
import budget.core.rpc.UiMethods.ConfirmParams;
import budget.core.view.Formatters;
import budget.core.view.Message;
import budget.core.view.Screen;
import budget.core.view.UiResult;
import budget.core.view.forms.ProposalForms;
import budget.core.view.forms.RuleDraft;
import budget.core.view.screens.ClaudeNote;
import budget.core.view.screens.ProposalScreen;
import budget.core.view.screens.SentScreen;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Claude's job and what it suggested (03 §7.1, 05 §9): {@code assist.poll} and {@code assist.cancel}, and the
 * proposal that waits with what the user does with it.
 * {@code proposal.toggle} accepts a line or no longer does; {@code proposal.open} answers what the row is
 * about, the rule form filled in or the transaction's screen for a line, the answer form for a question;
 * {@code proposal.apply} and {@code proposal.dismiss} answer their confirmation until the submit adds
 * {@code values}. {@code proposal.categorize.form {ref}} answers the form that gives one transaction a
 * category, as a list of transactions has it: the one of a row under a question, or of a line that
 * categorises once. {@code proposal.answer.form} and {@code proposal.answer} are that form and its submit,
 * and {@code proposal.ask} asks Claude again with the answers that wait. From the patterns screen,
 * {@code assist.ask} starts the import's job by hand and {@code assist.shown} answers what it would send.
 */
final class AssistMethods {
    static final String NOT_OF_THE_QUESTION = "The question is not about that transaction.";
    static final String NO_TRANSACTION_OF_ITS_OWN = "This line has no transaction of its own to give a category: "
            + "a rule is accepted or not.";

    private final AssistService assist;
    private final ClaudeChoices choices;
    private final CategoryService categories;
    private final RuleService rules;
    private final RuleMethods ruleMethods;
    private final Function<String, UiResult> transaction;
    private final Function<String, UiResult> categorize;
    private final Supplier<Optional<Screen>> review;

    /**
     * {@code transaction} answers the screen of the transaction with that key and {@code categorize} the
     * form that gives it a category; {@code review} the screen of a review that was shown to no client yet,
     * once.
     */
    AssistMethods(AssistService assist, ClaudeChoices choices, CategoryService categories, RuleService rules,
            RuleMethods ruleMethods, Function<String, UiResult> transaction, Function<String, UiResult> categorize,
            Supplier<Optional<Screen>> review) {
        this.assist = assist;
        this.choices = choices;
        this.categories = categories;
        this.rules = rules;
        this.ruleMethods = ruleMethods;
        this.transaction = transaction;
        this.categorize = categorize;
        this.review = review;
    }

    /**
     * A row of the proposal's screen: a line by its number, or a question by its id, and beside the question
     * the transaction of the row, which only giving that one a category reads.
     */
    public record LineRef(Integer line, Long question, String txn) {
        public LineRef {
            if ((line == null) == (question == null)) {
                throw new IllegalArgumentException("ref names a line or a question");
            }
        }
    }

    /** The answer form's fields as typed; all are null when the form is only asked for. */
    public record AnswerValues(String category, String as, String answer) {}

    public record AnswerParams(LineRef ref, AnswerValues values) {
        public AnswerParams {
            if (ref == null || ref.question() == null) {
                throw new IllegalArgumentException("ref.question is required");
            }
        }
    }

    /** A form whose only fields are what Claude is run with; without {@code values} it is asked for. */
    public record ChoiceParams(ClaudeChoices.Sent values) {}

    public record LineParams(LineRef ref) {
        public LineParams {
            if (ref == null) {
                throw new IllegalArgumentException("ref is required");
            }
        }
    }

    List<RpcMethod<?>> methods() {
        return List.of(
                RpcMethod.of(ProposalScreen.METHOD, NoParams.class, p -> UiResult.push(screen())),
                RpcMethod.of("proposal.toggle", LineParams.class, p -> {
                    if (p.ref().line() == null) {
                        throw new DomainException("A question is answered, not accepted: open it.");
                    }
                    assist.toggle(p.ref().line());
                    return UiResult.reload();
                }),
                RpcMethod.of("proposal.open", LineParams.class, this::open),
                RpcMethod.of(ProposalScreen.CATEGORIZE, LineParams.class, this::categorize),
                RpcMethod.of(ProposalScreen.ANSWER_FORM, AnswerParams.class, p -> answerForm(p.ref().question())),
                RpcMethod.of(ProposalScreen.ANSWER, AnswerParams.class, this::answer),
                RpcMethod.of(ProposalScreen.ASK, ChoiceParams.class, this::askAgain),
                RpcMethod.of("proposal.apply", ConfirmParams.class, this::apply),
                RpcMethod.of(ClaudeNote.DISMISS, ConfirmParams.class, this::dismiss),
                RpcMethod.of(ClaudeNote.POLL, NoParams.class, p -> poll()),
                RpcMethod.of(ClaudeNote.ASK, ChoiceParams.class, this::askByHand),
                RpcMethod.of(ClaudeNote.SHOWN, NoParams.class, p -> UiResult.push(SentScreen.build(shown()))),
                RpcMethod.of(ClaudeNote.CANCEL, NoParams.class, p -> UiResult.said(
                        assist.cancel() ? "Claude was stopped." : "Claude was not asking.")));
    }

    /**
     * The refresh call of a screen that shows the job (05 §9): nothing while it asks; then the screen of the
     * review or of the proposal it made, once; otherwise the screen is to load again, which says what the
     * job came to and asks no more.
     */
    private UiResult poll() {
        if (assist.job() instanceof AssistService.Job.Asking) {
            return UiResult.none();
        }
        return review.get().map(UiResult::push)
                .orElseGet(() -> assist.takeUnshown() ? UiResult.push(screen()) : UiResult.reload());
    }

    /** What asking by hand would send now. */
    private AssistService.Shown shown() {
        AssistService.Shown shown = assist.shown();
        if (shown.transactions() == 0) {
            throw new DomainException(AssistService.NOTHING_UNCATEGORISED);
        }
        return shown;
    }

    /**
     * Asking by hand is a form, for what Claude is run with (03 §7.1), that says what becomes of a proposal
     * that waits; its submit starts the job. It is refused before the form where the submit would be.
     */
    private UiResult askByHand(ChoiceParams p) {
        if (!assist.setUp()) {
            throw new DomainException(AssistService.NOT_SET_UP);
        }
        if (assist.job() instanceof AssistService.Job.Asking) {
            throw new DomainException(AssistService.BUSY);
        }
        AssistService.Shown shown = shown();
        ClaudeChoices.Sent sent = ClaudeChoices.Sent.orNothing(p.values());
        Map<String, String> errors = choices.errors(sent);
        if (p.values() == null || !errors.isEmpty()) {
            return UiResult.none().withForm(ProposalForms.askByHand(shown.transactions() + shown.more(),
                    assist.waiting().orElse(null), choices.fields(sent, errors, true)));
        }
        choices.choose(sent);
        return UiResult.said("Claude is asked about " + Formatters.transactions(assist.askByHand()) + ".");
    }

    private Waiting waiting() {
        return assist.waiting().orElseThrow(() -> new DomainException(AssistService.NO_PROPOSAL));
    }

    private static Standing line(Waiting waiting, int n) {
        if (n < 1 || n > waiting.lines().size()) {
            throw new DomainException("The suggestions have no line " + n + ".");
        }
        return waiting.lines().get(n - 1);
    }

    /**
     * Ask again is a form, for the model, the effort and the time limit (03 §7.1): it is about what its
     * proposal was asked about, so it has no number of transactions. Its submit starts the job. It is refused
     * before the form where the submit would be: with no answer to send, or while Claude is asked.
     */
    private UiResult askAgain(ChoiceParams p) {
        Waiting waiting = waiting();
        if (assist.job() instanceof AssistService.Job.Asking) {
            throw new DomainException(AssistService.BUSY);
        }
        if (!waiting.answered()) {
            throw new DomainException(AssistService.NO_ANSWER);
        }
        ClaudeChoices.Sent sent = ClaudeChoices.Sent.orNothing(p.values()).uncounted();
        Map<String, String> errors = choices.errors(sent);
        if (p.values() == null || !errors.isEmpty()) {
            return UiResult.none().withForm(ProposalForms.askAgain(waiting, choices.fields(sent, errors, false)));
        }
        choices.choose(sent);
        assist.askAgain();
        return UiResult.said("Claude is asked again, with your answers.");
    }

    private Map<Long, Category> categoriesById() {
        return categories.all().stream().collect(Collectors.toMap(Category::id, Function.identity()));
    }

    /** The proposal, with what its job is doing where one asks or failed. */
    private Screen screen() {
        return assist.waiting().map(w -> ClaudeNote.onProposal(
                ProposalScreen.build(w, categoriesById(), w.accounts()), assist.job()))
                .orElseGet(ProposalScreen::none);
    }

    private List<Category> offered() {
        return categories.choices().stream().filter(c -> c.kind() != CategoryKind.EXCLUDED).toList();
    }

    /** The form that answers a question, holding the answer it has. */
    private UiResult answerForm(long question) {
        Asks q = assist.answerable(question);
        return UiResult.none().withForm(ProposalForms.answer(q, offered(),
                new ProposalForms.Typed(null, null, q.posed().answer()), Map.of()));
    }

    /**
     * A category answers for the transactions the question still has, once or as a rule: once makes lines of
     * the proposal, a rule answers the rule form filled in from the first of them, as a rule made from that
     * transaction starts (03 §7), with the category. Words wait for Ask again; none take an answer back.
     */
    private UiResult answer(AnswerParams p) {
        long id = p.ref().question();
        Asks q = assist.answerable(id);
        if (p.values() == null) {
            return answerForm(id);
        }
        ProposalForms.Typed typed = new ProposalForms.Typed(p.values().category(), p.values().as(),
                p.values().answer());
        List<Category> offered = offered();
        Optional<Category> category = offered.stream()
                .filter(c -> Long.toString(c.id()).equals(typed.category())).findFirst();
        Map<String, String> errors = new LinkedHashMap<>();
        if (!typed.category().isEmpty() && category.isEmpty()) {
            errors.put(ProposalForms.CATEGORY, ProposalForms.NO_CATEGORY);
        }
        if (!List.of(ProposalForms.ONCE, ProposalForms.RULE).contains(typed.as())) {
            errors.put(ProposalForms.AS, ProposalForms.NO_WAY);
        }
        if (!typed.category().isEmpty() && !typed.words().isEmpty()) {
            errors.put(ProposalForms.WORDS, ProposalForms.BOTH);
        } else if (typed.category().isEmpty() && typed.words().isEmpty() && q.posed().answer() == null) {
            errors.put(ProposalForms.WORDS, ProposalForms.NOTHING);
        }
        if (!errors.isEmpty()) {
            return UiResult.none().withForm(ProposalForms.answer(q, offered, typed, errors));
        }
        if (category.isEmpty()) {
            assist.answer(id, typed.words());
            return UiResult.said(typed.words().isEmpty() ? "The answer is taken back."
                    : "Your answer waits: Ask again sends it to Claude.");
        }
        if (typed.as().equals(ProposalForms.ONCE)) {
            return UiResult.said(ProposalForms.answeredOnce(assist.answerOnce(id, category.get().id()),
                    category.get()));
        }
        String first = q.left().getFirst().key();
        RuleService.Starting starting = rules.starting(first);
        return ruleMethods.filled(new RuleRef(null, first, null, null), RuleDraft.starting(starting.conditions(),
                category.get().id(), starting.merchantName().orElse(null), null));
    }

    /**
     * A rule line answers the rule form filled in, as a new rule where the line puts it or as an edit of the
     * rule it takes the place of; once its rule is saved, that rule's screen. A once line answers its
     * transaction's screen. A refused line that names neither says why it is refused.
     */
    private UiResult open(LineParams p) {
        if (p.ref().line() == null) {
            return answerForm(p.ref().question());
        }
        Standing s = line(waiting(), p.ref().line());
        return switch (s.entry().line()) {
            case Answer.RuleLine r -> {
                Optional<Rule> saved = rules.all().stream()
                        .filter(rule -> AssistService.sets(rule.spec(), r.spec())).findFirst();
                if (saved.isPresent()) {
                    yield ruleMethods.shown(saved.get().id());
                }
                RuleRef ref = r.replaces() != null ? new RuleRef(r.replaces(), null, null, null)
                        : RuleRef.at(AssistService.place(r));
                yield ruleMethods.filled(ref, RuleDraft.of(AssistService.written(r, s.replaces())));
            }
            case Answer.OnceLine o -> transaction.apply(o.txnKey());
            case Answer.RefusedOnce o when o.txnKey() != null -> transaction.apply(o.txnKey());
            case Answer.RefusedOnce o -> UiResult.none().withMessage(Message.warn(o.refusal()));
            case Answer.RefusedRule r -> UiResult.none().withMessage(Message.warn(r.refusal()));
        };
    }

    /**
     * The form that gives one transaction a category, as a list of transactions has it: the transaction of
     * the row under a question, or of a line that categorises once. What it submits is that list's own call.
     */
    private UiResult categorize(LineParams p) {
        Waiting waiting = waiting();
        if (p.ref().line() == null) {
            Asks q = waiting.questions().stream().filter(a -> a.posed().id() == p.ref().question()).findFirst()
                    .orElseThrow(() -> new DomainException(AssistService.NO_QUESTION));
            return categorize.apply(q.txns().stream().map(AskedTxn::key).filter(key -> key.equals(p.ref().txn()))
                    .findFirst().orElseThrow(() -> new DomainException(NOT_OF_THE_QUESTION)));
        }
        AskedTxn txn = line(waiting, p.ref().line()).txn();
        if (txn == null) {
            throw new DomainException(NO_TRANSACTION_OF_ITS_OWN);
        }
        return categorize.apply(txn.key());
    }

    /** With nothing that failed and no question open the proposal is gone, and so is its screen. */
    private UiResult apply(ConfirmParams p) {
        if (p.values() == null) {
            return UiResult.none().withForm(ProposalForms.apply(waiting()));
        }
        Applied applied = assist.apply();
        if (applied.failed() != null) {
            return UiResult.reload().withMessage(Message.warn(ProposalForms.failed(applied)));
        }
        return (applied.questions() == 0 ? UiResult.pop() : UiResult.reload())
                .withMessage(Message.info(ProposalForms.applied(applied)));
    }

    /** From the proposal's screen it answers {@code pop}; a failure alone is cleared from where it is shown. */
    private UiResult dismiss(ConfirmParams p) {
        boolean proposal = assist.proposal().isPresent();
        if (!proposal && !(assist.job() instanceof AssistService.Job.Failed)) {
            throw new DomainException(AssistService.NO_PROPOSAL);
        }
        if (p.values() == null) {
            return UiResult.none().withForm(ProposalForms.dismiss(proposal));
        }
        assist.dismiss();
        return proposal ? UiResult.pop().withMessage(Message.info("Claude's suggestions are dismissed."))
                : UiResult.said("Cleared.");
    }
}
