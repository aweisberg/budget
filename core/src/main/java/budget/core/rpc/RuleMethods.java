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
import budget.core.app.BrowseService;
import budget.core.app.BrowseService.AccountChoice;
import budget.core.app.BrowseService.RuleStanding;
import budget.core.app.BrowseService.Txn;
import budget.core.app.CategoryService;
import budget.core.app.Page;
import budget.core.app.ReviewService;
import budget.core.app.RuleService;
import budget.core.app.RuleService.Outcome;
import budget.core.app.RuleService.Place;
import budget.core.app.RuleService.Preview;
import budget.core.classify.Category;
import budget.core.classify.InvalidRule;
import budget.core.classify.Rule;
import budget.core.model.DomainException;
import budget.core.view.Call;
import budget.core.view.CallNav;
import budget.core.view.Form;
import budget.core.view.Message;
import budget.core.view.UiResult;
import budget.core.view.forms.RuleDraft;
import budget.core.view.forms.RuleForms;
import budget.core.view.screens.Paging;
import budget.core.view.screens.ClaudeNote;
import budget.core.view.screens.PatternsScreen;
import budget.core.view.screens.RulePreviewScreen;
import budget.core.view.screens.RuleScreen;
import budget.core.view.screens.RulesScreen;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The rules: the list, one rule, the patterns that rules are yet to be made for (03 §7), and the way a rule
 * is made or changed. {@code rule.form} answers the form, whose submit is {@code rule.preview}; that answers
 * the form again with its errors, or the preview screen, whose actions are {@code rule.save} and
 * {@code rule.form} with what was typed. So a rule is saved only from its preview, and {@code rule.save}
 * answers {@code pop}, which takes the user back to where the form was opened. {@code rule.move},
 * {@code rule.toggle} and {@code rule.delete} act on the row and answer {@code reload}; the delete asks first.
 *
 * <p>A draft travels as {@code values}, the form's fields, with the {@code ref} it started from: the saved
 * rule being edited, the transaction a new rule is made from, or where a new rule that Claude suggested is
 * to go (03 §7.1).
 */
final class RuleMethods {
    private static final String NO_RULE = "There is no such rule.";

    private final BrowseService browse;
    private final CategoryService categories;
    private final RuleService rules;
    private final AssistService assist;
    private final ReviewService review;
    private final RuleScreen screen;
    private final Pages pages;

    RuleMethods(BrowseService browse, CategoryService categories, RuleService rules, AssistService assist,
            ReviewService review, ZoneId zone, Pages pages) {
        this.assist = assist;
        this.review = review;
        this.browse = browse;
        this.categories = categories;
        this.rules = rules;
        this.screen = new RuleScreen(zone);
        this.pages = pages;
    }

    /**
     * A saved rule, or the transaction a new rule starts from, or where a new rule is to go: before the rule
     * {@code before}, or {@code last}. At most one of them; a new rule with none is tested first.
     */
    public record RuleRef(Long rule, String txn, Long before, Boolean last) {
        public RuleRef {
            if (Stream.of(rule, txn, before, last).filter(Objects::nonNull).count() > 1) {
                throw new IllegalArgumentException("a ref names a rule, a transaction or a place");
            }
        }

        /** The ref of a new rule that is to go there. */
        static RuleRef at(Place place) {
            return switch (place) {
                case Place.First first -> new RuleRef(null, null, null, null);
                case Place.Before(long ruleId) -> new RuleRef(null, null, ruleId, null);
                case Place.Last last -> new RuleRef(null, null, null, true);
            };
        }

        Place place() {
            return before != null ? new Place.Before(before) : Boolean.TRUE.equals(last) ? Place.LAST : Place.FIRST;
        }
    }

    /** {@code values} are the form's fields by name; {@code nav} is {@code replace} when sent from a preview. */
    public record DraftParams(RuleRef ref, Map<String, String> values, CallNav nav) {
        Long ruleId() {
            return ref == null ? null : ref.rule();
        }

        String txnKey() {
            return ref == null ? null : ref.txn();
        }

        Place place() {
            return ref == null ? Place.FIRST : ref.place();
        }
    }

    public record RuleParams(RuleRef ref) {
        public RuleParams {
            requireRule(ref);
        }
    }

    /** The {@code more} call of a rule's transactions (05 §12). */
    public record RuleMore(RuleRef ref, Integer after) {
        public RuleMore {
            requireRule(ref);
        }
    }

    /** The {@code more} call of a preview's matches (05 §12): the draft the preview is named by. */
    public record DraftMore(RuleRef ref, Map<String, String> values, Integer after) {
        public DraftMore {
            if (values == null) {
                throw new IllegalArgumentException("values is required");
            }
        }

        DraftParams screen() {
            return new DraftParams(ref, values, null);
        }
    }

    public enum To { UP, DOWN, TOP }

    public record MoveParams(RuleRef ref, To to) {
        public MoveParams {
            requireRule(ref);
            if (to == null) {
                throw new IllegalArgumentException("to is required");
            }
        }
    }

    /** {@code values} is the confirmation's submit, an empty object. */
    public record DeleteParams(RuleRef ref, Map<String, Object> values) {
        public DeleteParams {
            requireRule(ref);
        }
    }

    private static void requireRule(RuleRef ref) {
        if (ref == null || ref.rule() == null) {
            throw new IllegalArgumentException("ref.rule is required");
        }
    }

    List<RpcMethod<?>> methods() {
        return List.of(
                RpcMethod.of(RulesScreen.METHOD, NoParams.class, p -> UiResult.push(ClaudeNote.onRules(
                        RulesScreen.build(rules.all(), categoriesById(), browse.ruleStanding()), assist.job(),
                        review.review().isPresent(), assist.offers()))),
                RpcMethod.of(RuleScreen.METHOD, RuleParams.class, p -> shown(p.ref().rule())),
                RpcMethod.of(Paging.more(RuleScreen.METHOD), RuleMore.class, this::moreUses),
                RpcMethod.of(PatternsScreen.METHOD, NoParams.class, p -> UiResult.push(ClaudeNote.onPatterns(
                        PatternsScreen.build(rules.patterns()), assist.said(), assist.offers()))),
                RpcMethod.of("rule.form", DraftParams.class, this::form),
                RpcMethod.of(RulePreviewScreen.METHOD, DraftParams.class, this::preview),
                RpcMethod.of(Paging.more(RulePreviewScreen.METHOD), DraftMore.class, this::morePreview),
                RpcMethod.of("rule.save", DraftParams.class, this::save),
                RpcMethod.of("rule.move", MoveParams.class, this::move),
                RpcMethod.of("rule.toggle", RuleParams.class, this::toggle),
                RpcMethod.of("rule.delete", DeleteParams.class, this::delete));
    }

    /** The screen of a saved rule, on top. */
    UiResult shown(long ruleId) {
        Rule rule = rules.byId(ruleId).orElseThrow(() -> new DomainException(NO_RULE));
        return UiResult.push(screen.build(rule, rules.all().size(), categoriesById(),
                browse.ruleUses(ruleId, pages.first()), pages.first()));
    }

    private UiResult moreUses(RuleMore p) {
        Page page = pages.after(p.after());
        return RuleScreen.more(rule(p.ref()), browse.ruleUses(p.ref().rule(), page), page);
    }

    /** The form: with what was typed, else what the rule being edited says, else what the transaction suggests. */
    private UiResult form(DraftParams p) {
        if (p.values() != null) {
            return form(p, RuleDraft.of(p.values()), Map.of());
        }
        if (p.ruleId() != null) {
            return form(p, RuleDraft.of(rule(p.ref()).spec()), Map.of());
        }
        if (p.txnKey() == null) {
            return form(p, RuleDraft.starting(List.of(), null, null, null), Map.of());
        }
        Txn t = txn(p.txnKey());
        boolean offered = t.category() != null && !t.category().archived();
        RuleService.Starting starting = rules.starting(t.key());
        Optional<Long> category = offered ? Optional.of(t.category().id()) : starting.categoryId();
        return form(p, RuleDraft.starting(starting.conditions(), category.orElse(null),
                starting.merchantName().orElse(null), null), Map.of());
    }

    /** The form holding {@code draft}, which started from {@code ref}. */
    UiResult filled(RuleRef ref, RuleDraft draft) {
        return form(new DraftParams(ref, null, null), draft, Map.of());
    }

    private UiResult form(DraftParams p, RuleDraft draft, Map<String, String> errors) {
        Rule edited = p.ruleId() == null ? null : rule(p.ref());
        Long kept = edited == null ? null : edited.spec().categoryId();
        List<Category> offered = categories.all().stream()
                .filter(c -> !c.archived() || Long.valueOf(c.id()).equals(kept)).toList();
        Form form = RuleForms.form(draft, errors, edited, p.txnKey() == null ? null : txn(p.txnKey()), offered,
                Call.of(RulePreviewScreen.METHOD, CallNav.said(started(p), p.nav())));
        return UiResult.none().withForm(form);
    }

    private UiResult preview(DraftParams p) {
        if (p.ruleId() != null) {
            rule(p.ref());
        }
        RuleDraft draft = RuleDraft.of(p.values() == null ? Map.of() : p.values());
        RuleDraft.Checked checked = check(draft);
        if (checked.spec() == null) {
            return form(p, draft, checked.errors());
        }
        Page page = pages.first();
        Preview preview;
        try {
            preview = rules.preview(p.ruleId(), checked.spec(), p.place(), page);
        } catch (InvalidRule e) {
            return form(p, draft, Map.of(RuleDraft.CATEGORY, e.getMessage()));
        }
        return UiResult.shown(p.nav(),
                RulePreviewScreen.build(preview, p.ruleId() != null, categoriesById(), named(p, draft), page));
    }

    /**
     * A preview is named by a draft that checks, so one that does not was changed on its way. What the
     * rule may no longer be, because a category was archived since, is said as it would be on saving.
     */
    private UiResult morePreview(DraftMore more) {
        Page page = pages.after(more.after());
        DraftParams p = more.screen();
        if (p.ruleId() != null) {
            rule(p.ref());
        }
        RuleDraft draft = RuleDraft.of(p.values());
        RuleDraft.Checked checked = check(draft);
        if (checked.spec() == null) {
            throw new InvalidParams("values");
        }
        try {
            return RulePreviewScreen.more(rules.preview(p.ruleId(), checked.spec(), p.place(), page), categoriesById(),
                    named(p, draft), page);
        } catch (InvalidRule e) {
            throw new DomainException(e.getMessage());
        }
    }

    /** What names the preview of a draft: the {@code ref} it started from and its values. */
    private static Map<String, Object> named(DraftParams p, RuleDraft draft) {
        Map<String, Object> named = started(p);
        named.put("values", draft.values());
        return named;
    }

    /** Saves what a preview showed. What can no longer be saved comes back as the form over the preview. */
    private UiResult save(DraftParams p) {
        DraftParams again = new DraftParams(p.ref(), p.values(), CallNav.REPLACE);
        RuleDraft draft = RuleDraft.of(p.values() == null ? Map.of() : p.values());
        RuleDraft.Checked checked = check(draft);
        if (checked.spec() == null) {
            return form(again, draft, checked.errors());
        }
        try {
            if (p.ruleId() == null) {
                Outcome added = rules.add(checked.spec(), p.place());
                return UiResult.pop().withMessage(Message.info(
                        RuleForms.added(added.rule().position(), added.changed())));
            }
            Rule before = rule(p.ref());
            Outcome saved = rules.update(before.id(), checked.spec());
            return UiResult.pop().withMessage(Message.info(saved.rule().equals(before) ? Message.UNCHANGED
                    : RuleForms.saved(saved.rule(), saved.changed())));
        } catch (InvalidRule e) {
            return form(again, draft, Map.of(RuleDraft.CATEGORY, e.getMessage()));
        }
    }

    private UiResult move(MoveParams p) {
        Rule rule = rule(p.ref());
        int last = rules.all().size();
        int position = switch (p.to()) {
            case UP -> Math.max(1, rule.position() - 1);
            case DOWN -> Math.min(last, rule.position() + 1);
            case TOP -> 1;
        };
        if (position == rule.position()) {
            return UiResult.said(Message.UNCHANGED);
        }
        Outcome moved = rules.move(rule.id(), position);
        return UiResult.said(RuleForms.moved(moved.rule(), moved.changed()));
    }

    private UiResult toggle(RuleParams p) {
        Rule rule = rule(p.ref());
        Outcome toggled = rules.setEnabled(rule.id(), !rule.enabled());
        return UiResult.said(RuleForms.toggled(toggled.rule(), toggled.changed()));
    }

    private UiResult delete(DeleteParams p) {
        Rule rule = rule(p.ref());
        if (p.values() == null) {
            return UiResult.none().withForm(RuleForms.delete(rule, categoriesById(),
                    browse.ruleStanding().getOrDefault(rule.id(), RuleStanding.NONE)));
        }
        Outcome deleted = rules.delete(rule.id());
        return UiResult.said(RuleForms.deleted(deleted.rule(), deleted.changed()));
    }

    private RuleDraft.Checked check(RuleDraft draft) {
        return draft.check(browse.accountChoices(null).stream().map(AccountChoice::id).toList());
    }

    /** The {@code ref} a draft started from, as params to pass on. */
    private static Map<String, Object> started(DraftParams p) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (p.ruleId() != null) {
            out.put("ref", RulesScreen.ref(p.ruleId()));
        } else if (p.txnKey() != null) {
            out.put("ref", Map.of("txn", p.txnKey()));
        } else if (p.place() instanceof Place.Before(long ruleId)) {
            out.put("ref", Map.of("before", ruleId));
        } else if (p.place() instanceof Place.Last) {
            out.put("ref", Map.of("last", true));
        }
        return out;
    }

    private Rule rule(RuleRef ref) {
        return rules.byId(ref.rule()).orElseThrow(() -> new DomainException(NO_RULE));
    }

    private Txn txn(String key) {
        return browse.transaction(key).orElseThrow(() -> new DomainException(TxnMethods.NO_TRANSACTION)).txn();
    }

    private Map<Long, Category> categoriesById() {
        return categories.all().stream().collect(Collectors.toMap(Category::id, Function.identity()));
    }
}
