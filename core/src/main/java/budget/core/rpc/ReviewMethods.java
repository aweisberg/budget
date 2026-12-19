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
import budget.core.app.CategoryService;
import budget.core.app.Page;
import budget.core.app.ReviewService;
import budget.core.app.ReviewService.Standing;
import budget.core.app.RuleService;
import budget.core.classify.Category;
import budget.core.model.DomainException;
import budget.core.rpc.UiMethods.ConfirmParams;
import budget.core.view.Message;
import budget.core.view.Screen;
import budget.core.view.UiResult;
import budget.core.view.forms.ReviewForms;
import budget.core.view.screens.ClaudeNote;
import budget.core.view.screens.Paging;
import budget.core.view.screens.ReviewScreen;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The review of all rules (03 §7.1, 05 §9): {@code review.form} and its submit {@code review.ask} start the
 * job; {@code screen.review} is the review that waits. {@code review.toggle} accepts a suggestion or no
 * longer does, {@code review.open} answers the transactions it would change, and {@code review.apply} and
 * {@code review.dismiss} answer their confirmation until the submit adds {@code values}.
 */
final class ReviewMethods {
    /** The period the form starts with, in months. */
    private static final int USUAL = 12;

    private final ReviewService review;
    private final AssistService assist;
    private final ClaudeChoices choices;
    private final CategoryService categories;
    private final RuleService rules;
    private final Pages pages;

    ReviewMethods(ReviewService review, AssistService assist, ClaudeChoices choices, CategoryService categories,
            RuleService rules, Pages pages) {
        this.review = review;
        this.assist = assist;
        this.choices = choices;
        this.categories = categories;
        this.rules = rules;
        this.pages = pages;
    }

    /** The form's fields as sent; {@code months} is a number of months or {@link ReviewForms#EVERYTHING}. */
    public record AskValues(String months, String model, String effort, String timeoutSeconds) {
        ClaudeChoices.Sent claude() {
            return new ClaudeChoices.Sent(model, effort, timeoutSeconds, null);
        }
    }

    public record AskParams(AskValues values) {
        public AskParams {
            if (values == null) {
                throw new IllegalArgumentException("values is required");
            }
        }
    }

    public record SuggestionRef(Integer suggestion) {
        public SuggestionRef {
            if (suggestion == null) {
                throw new IllegalArgumentException("ref.suggestion is required");
            }
        }
    }

    public record SuggestionParams(SuggestionRef ref) {
        public SuggestionParams {
            if (ref == null) {
                throw new IllegalArgumentException("ref is required");
            }
        }
    }

    /** The {@code more} call of the transactions a suggestion changes (05 §12). */
    public record SuggestionMore(SuggestionRef ref, Integer after) {
        public SuggestionMore {
            if (ref == null) {
                throw new IllegalArgumentException("ref is required");
            }
        }
    }

    List<RpcMethod<?>> methods() {
        return List.of(
                RpcMethod.of(ClaudeNote.REVIEW, NoParams.class, p -> form(ReviewForms.sent(USUAL), null,
                        ClaudeChoices.Sent.NOTHING, Map.of())),
                RpcMethod.of(ReviewForms.ASK, AskParams.class, this::ask),
                RpcMethod.of(ReviewScreen.METHOD, NoParams.class, p -> UiResult.push(screen())),
                RpcMethod.of(ReviewScreen.TOGGLE, SuggestionParams.class, p -> {
                    review.toggle(p.ref().suggestion());
                    return UiResult.reload();
                }),
                RpcMethod.of(ReviewScreen.OPEN, SuggestionParams.class, this::open),
                RpcMethod.of(Paging.more(ReviewScreen.OPEN), SuggestionMore.class, p -> {
                    Page page = pages.after(p.after());
                    int n = p.ref().suggestion();
                    return ReviewScreen.more(n, review.effects(n, page), page);
                }),
                RpcMethod.of(ReviewScreen.APPLY, ConfirmParams.class, this::apply),
                RpcMethod.of(ClaudeNote.DISMISS_REVIEW, ConfirmParams.class, this::dismiss));
    }

    /** The review that waits, or that none does. */
    Screen screen() {
        return review.waiting().map(w -> ReviewScreen.build(w, categoriesById())).orElseGet(ReviewScreen::none);
    }

    /** The review's screen for a client when none was given it yet, which this says one now was. */
    Optional<Screen> unshown() {
        return review.takeUnshown() ? Optional.of(screen()) : Optional.empty();
    }

    /**
     * How many rules a review would read. The form is refused where its submit would be, with Claude not set
     * up, a job asking or no rule, so nothing is chosen for a review that cannot start.
     */
    private int startable() {
        if (!assist.setUp()) {
            throw new DomainException(AssistService.NOT_SET_UP);
        }
        if (assist.job() instanceof AssistService.Job.Asking) {
            throw new DomainException(AssistService.BUSY);
        }
        int saved = rules.all().size();
        if (saved == 0) {
            throw new DomainException(ReviewService.NO_RULES);
        }
        return saved;
    }

    private UiResult form(String months, String monthsError, ClaudeChoices.Sent claude, Map<String, String> errors) {
        return UiResult.none().withForm(ReviewForms.ask(startable(), months, monthsError,
                choices.fields(claude, errors, false)));
    }

    private UiResult ask(AskParams p) {
        ClaudeChoices.Sent claude = p.values().claude();
        String sent = p.values().months() == null ? ReviewForms.sent(USUAL) : p.values().months();
        boolean offered = ReviewForms.periods().contains(sent);
        Map<String, String> errors = choices.errors(claude);
        if (!offered || !errors.isEmpty()) {
            return form(sent, offered ? null : ReviewForms.NO_PERIOD, claude, errors);
        }
        startable();
        choices.choose(claude);
        review.ask(sent.equals(ReviewForms.EVERYTHING) ? null : Integer.valueOf(sent));
        return UiResult.said("Claude is asked to review the rules.");
    }

    private Map<Long, Category> categoriesById() {
        return categories.all().stream().collect(Collectors.toMap(Category::id, Function.identity()));
    }

    /** The suggestion's screen, or why it changes nothing as a warning where it was refused or fits no more. */
    private UiResult open(SuggestionParams p) {
        int n = p.ref().suggestion();
        Standing s = review.suggestion(n);
        if (!s.fits()) {
            return UiResult.none().withMessage(Message.warn(ReviewScreen.trouble(s)));
        }
        Page page = pages.first();
        return UiResult.push(ReviewScreen.changes(s, review.effects(n, page), categoriesById(), page));
    }

    private UiResult apply(ConfirmParams p) {
        if (p.values() == null) {
            return UiResult.none().withForm(ReviewForms.apply(review.together()));
        }
        return UiResult.pop().withMessage(Message.info(ReviewForms.applied(review.apply())));
    }

    /** From the review's screen it answers {@code pop}; a failure alone is cleared from the rules screen. */
    private UiResult dismiss(ConfirmParams p) {
        boolean waits = review.review().isPresent();
        if (!waits && !(assist.job() instanceof AssistService.Job.Failed failed && failed.review())) {
            throw new DomainException(ReviewService.NO_REVIEW);
        }
        if (p.values() == null) {
            return UiResult.none().withForm(ReviewForms.dismiss(waits));
        }
        review.dismiss();
        return waits ? UiResult.pop().withMessage(Message.info("Claude's review is dismissed."))
                : UiResult.said("Cleared.");
    }
}
