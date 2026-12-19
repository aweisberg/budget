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

import budget.core.app.BrowseService;
import budget.core.app.BrowseService.Txn;
import budget.core.app.BrowseService.TxnHistory;
import budget.core.app.CategoryService;
import budget.core.app.DecisionService;
import budget.core.app.DecisionService.Decision;
import budget.core.app.DecisionService.Setting;
import budget.core.app.WhatIfMarks;
import budget.core.budget.Period;
import budget.core.classify.Category;
import budget.core.classify.CategoryKind;
import budget.core.model.DomainException;
import budget.core.rpc.UiMethods.TxnParams;
import budget.core.rpc.UiMethods.TxnRef;
import budget.core.view.Cell;
import budget.core.view.Form;
import budget.core.view.Message;
import budget.core.view.UiResult;
import budget.core.view.forms.TxnForms;
import budget.core.view.screens.TransactionScreen;
import budget.core.view.screens.WhatIf;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The manual decisions on one transaction: its category, its exclusion, its merchant name, its note, its
 * hidden copies and the months it is spread over. The exclusion is beside the category: {@code txn.exclude}
 * leaves the category as it is, its undoing does too, and {@code txn.categorize} leaves the exclusion that a
 * decision made. Each {@code txn.*} method answers with its form when the call has no {@code values}, as its
 * {@code .form} twin always does, and otherwise makes the change and answers {@code reload} with a line saying
 * what happened. A transaction that takes no decision, because it is pending or out of the ledger, is refused
 * before any form is shown.
 *
 * <p>And the what-if marks (03 §4.4), which are no decision and have no form: {@code txn.whatif {ref}} marks
 * a transaction or unmarks it, and {@code txn.whatif.clear {from, to}} unmarks every one dated in a period.
 * Both answer {@code reload} with a line.
 */
public final class TxnMethods {
    static final String NO_TRANSACTION = "There is no such transaction.";

    private final BrowseService browse;
    private final CategoryService categories;
    private final DecisionService decisions;
    private final WhatIfMarks whatIf;

    TxnMethods(BrowseService browse, CategoryService categories, DecisionService decisions, WhatIfMarks whatIf) {
        this.browse = browse;
        this.categories = categories;
        this.decisions = decisions;
        this.whatIf = whatIf;
    }

    /** {@code category} is a category id, or empty to leave the category to the rules. */
    public record CategorizeValues(String category) {
        public CategorizeValues {
            if (category != null && !category.isEmpty()) {
                Long.parseLong(category);
            }
        }
    }

    public record CategorizeParams(TxnRef ref, CategorizeValues values) {
        public CategorizeParams {
            require(ref);
        }
    }

    /** {@code reason} is the id of an excluded category. */
    public record ExcludeValues(String reason, String note) {}

    /** {@code include} asks to undo the exclusion; its confirmation submits an empty {@code values}. */
    public record ExcludeParams(TxnRef ref, Boolean include, ExcludeValues values) {
        public ExcludeParams {
            require(ref);
        }
    }

    public record MerchantValues(String merchant) {}

    public record MerchantParams(TxnRef ref, MerchantValues values) {
        public MerchantParams {
            require(ref);
        }
    }

    public record NoteValues(String note) {}

    public record NoteParams(TxnRef ref, NoteValues values) {
        public NoteParams {
            require(ref);
        }
    }

    /** {@code hidden} is how many copies to hide. */
    public record HideValues(String hidden) {
        public HideValues {
            if (hidden != null) {
                Integer.parseInt(hidden);
            }
        }
    }

    public record HideParams(TxnRef ref, HideValues values) {
        public HideParams {
            require(ref);
        }
    }

    /** {@code months} is over how many months to spread it, or empty to end the spread. */
    public record SpreadValues(String months) {}

    public record SpreadParams(TxnRef ref, SpreadValues values) {
        public SpreadParams {
            require(ref);
        }
    }

    /** The period whose marks are cleared: {@code from} and {@code to}, as a list of transactions has them. */
    public record WhatIfClearParams(String from, String to) {
        public WhatIfClearParams {
            if (UiMethods.period(from, to) == null) {
                throw new IllegalArgumentException("from and to are required");
            }
        }
    }

    private static void require(TxnRef ref) {
        if (ref == null) {
            throw new IllegalArgumentException("ref is required");
        }
    }

    List<RpcMethod<?>> methods() {
        return List.of(
                RpcMethod.of("txn.categorize.form", TxnParams.class,
                        p -> categorize(new CategorizeParams(p.ref(), null))),
                RpcMethod.of("txn.categorize", CategorizeParams.class, this::categorize),
                RpcMethod.of("txn.exclude.form", TxnParams.class, p -> exclude(new ExcludeParams(p.ref(), null, null))),
                RpcMethod.of("txn.exclude", ExcludeParams.class, this::exclude),
                RpcMethod.of("txn.merchant.form", TxnParams.class, p -> merchant(new MerchantParams(p.ref(), null))),
                RpcMethod.of("txn.merchant", MerchantParams.class, this::merchant),
                RpcMethod.of("txn.note.form", TxnParams.class, p -> note(new NoteParams(p.ref(), null))),
                RpcMethod.of("txn.note", NoteParams.class, this::note),
                RpcMethod.of("txn.hide.form", TxnParams.class, p -> hide(new HideParams(p.ref(), null))),
                RpcMethod.of("txn.hide", HideParams.class, this::hide),
                RpcMethod.of(TransactionScreen.SPREAD_FORM, TxnParams.class,
                        p -> spread(new SpreadParams(p.ref(), null))),
                RpcMethod.of("txn.spread", SpreadParams.class, this::spread),
                RpcMethod.of(WhatIf.METHOD, TxnParams.class, this::whatIf),
                RpcMethod.of(WhatIf.CLEAR, WhatIfClearParams.class, this::clearWhatIfs));
    }

    /** The form that gives the transaction with that key a category. */
    UiResult categorizeForm(String key) {
        return categorize(new CategorizeParams(new TxnRef(key), null));
    }

    private UiResult categorize(CategorizeParams p) {
        TxnHistory h = open(p.ref());
        String key = h.txn().key();
        if (p.values() == null) {
            return form(categorizeForm(h, null));
        }
        String chosen = p.values().category();
        if (chosen == null) {
            return form(categorizeForm(h, TxnForms.NO_CATEGORY));
        }
        decisions.setCategory(key, chosen.isEmpty() ? null : Long.valueOf(chosen));
        Txn now = shown(key);
        if (chosen.isEmpty()) {
            return UiResult.said(TxnForms.leftToTheRules(now));
        }
        // A category of kind excluded is a reason wherever it is given: choosing one here excludes.
        boolean reason = now.excluded() != null && Long.toString(now.excluded().id()).equals(chosen);
        return UiResult.said(reason ? TxnForms.excluded(now.excluded()) : TxnForms.categorized(now.category()));
    }

    /** The category form, which says so when a rule excludes the transaction: a category given here wins. */
    private Form categorizeForm(TxnHistory h, String error) {
        List<Cell> intro = TransactionScreen.excluded(h.txn()) && !byDecision(h) ? TxnForms.excludedByRule(h)
                : List.<Cell>of();
        return TxnForms.categorize(h, browse.categoryChoices(h.txn()), intro, error);
    }

    /** Whether the decision in force gives the reason the transaction is excluded for. */
    private static boolean byDecision(TxnHistory h) {
        return h.decision() != null && h.decision().excluded() != null;
    }

    private UiResult exclude(ExcludeParams p) {
        TxnHistory h = open(p.ref());
        Txn t = h.txn();
        ExcludeValues v = p.values();
        boolean byDecision = byDecision(h);
        if (Boolean.TRUE.equals(p.include())) {
            if (!TransactionScreen.excluded(t)) {
                throw new DomainException(TxnForms.NOT_EXCLUDED);
            }
            if (!byDecision) {
                return form(categorizeForm(h, null));
            }
            if (v == null) {
                return form(TxnForms.includeAgain(h));
            }
            decisions.setExcluded(t.key(), null);
            return UiResult.said(TxnForms.includedAgain(shown(t.key())));
        }
        List<Category> reasons = categories.choices().stream().filter(c -> c.kind() == CategoryKind.EXCLUDED).toList();
        if (v == null) {
            return form(!TransactionScreen.excluded(t) ? TxnForms.exclude(t, reasons, null, null, null)
                    : byDecision ? TxnForms.includeAgain(h) : categorizeForm(h, null));
        }
        if (v.reason() == null || v.reason().isEmpty()) {
            return form(TxnForms.exclude(t, reasons, null, v.note(), TxnForms.NO_REASON));
        }
        Optional<Category> reason = reasons.stream().filter(c -> Long.toString(c.id()).equals(v.reason())).findFirst();
        if (reason.isEmpty()) {
            return form(TxnForms.exclude(t, reasons, null, v.note(), TxnForms.UNKNOWN_REASON));
        }
        List<Setting> settings = new ArrayList<>(List.of(new Setting.Excluded(reason.get().id())));
        if (v.note() != null && !v.note().isBlank()) {
            settings.add(new Setting.Note(v.note()));
        }
        decisions.set(t.key(), settings);
        return UiResult.said(TxnForms.excluded(reason.get()));
    }

    /** Typing the name the transaction already shows is no decision: it would only pin that name. */
    private UiResult merchant(MerchantParams p) {
        TxnHistory h = open(p.ref());
        Txn t = h.txn();
        if (p.values() == null || p.values().merchant() == null) {
            return form(TxnForms.merchant(t));
        }
        String wanted = p.values().merchant().strip();
        Decision before = decisions.current(t.key());
        if (before.merchant() == null && wanted.equals(t.merchant())) {
            return UiResult.said(Message.UNCHANGED);
        }
        Decision after = decisions.setMerchant(t.key(), wanted);
        return UiResult.said(after.equals(before) ? Message.UNCHANGED
                : TxnForms.renamed(shown(t.key()).merchant(), after.merchant() != null));
    }

    private UiResult note(NoteParams p) {
        Txn t = open(p.ref()).txn();
        if (p.values() == null || p.values().note() == null) {
            return form(TxnForms.note(t));
        }
        Decision before = decisions.current(t.key());
        Decision after = decisions.setNote(t.key(), p.values().note());
        return UiResult.said(after.equals(before) ? Message.UNCHANGED : TxnForms.noted(after.note() != null));
    }

    private UiResult hide(HideParams p) {
        Txn t = open(p.ref()).txn();
        if (p.values() == null || p.values().hidden() == null) {
            return form(TxnForms.hide(t));
        }
        Decision before = decisions.current(t.key());
        Decision after = decisions.setHiddenCount(t.key(), Integer.parseInt(p.values().hidden()));
        return UiResult.said(after.equals(before) ? Message.UNCHANGED
                : TxnForms.hidden(after.hiddenCount(), t.count()));
    }

    /**
     * Spreads a spend over months (03 §3), or with the field emptied ends its spread. Anything else is
     * refused before the form, unless it is spread from when it was a spend: its form then only ends that.
     */
    private UiResult spread(SpreadParams p) {
        TxnHistory h = open(p.ref());
        Txn t = h.txn();
        Integer now = h.decision() == null ? null : h.decision().spreadMonths();
        if (!t.canBeSpread() && now == null) {
            throw new DomainException(TxnForms.notSpread(t));
        }
        if (p.values() == null || p.values().months() == null) {
            return form(TxnForms.spread(t, now == null ? "" : now.toString(), null));
        }
        String typed = p.values().months().strip();
        Integer months = typed.isEmpty() ? null : typed.matches("\\d{1,3}") ? Integer.valueOf(typed) : -1;
        if (months != null && (!Setting.Spread.allowed(months) || !t.canBeSpread())) {
            return form(TxnForms.spread(t, typed,
                    t.canBeSpread() ? Setting.Spread.REFUSAL : TxnForms.notSpread(t)));
        }
        Decision before = decisions.current(t.key());
        if (decisions.setSpread(t.key(), months).equals(before)) {
            return UiResult.said(Message.UNCHANGED);
        }
        TxnHistory after = browse.transaction(t.key()).orElseThrow();
        return UiResult.said(months == null ? TxnForms.spreadEnded(after.txn()) : TxnForms.spread(after.spread()));
    }

    /**
     * Marks the transaction what if (03 §4.4), or unmarks it when it is marked. It is no decision: nothing is
     * written, and a pending transaction takes it. One that is not a spend is refused with the reason.
     */
    private UiResult whatIf(TxnParams p) {
        TxnHistory h = browse.transaction(p.ref().txn()).orElseThrow(() -> new DomainException(NO_TRANSACTION));
        if (!h.current()) {
            throw new DomainException(TransactionScreen.REMOVED);
        }
        if (!h.txn().canBeMarked()) {
            throw new DomainException(WhatIf.refusal(h.txn()));
        }
        return UiResult.said(whatIf.toggle(h.txn().key()) ? WhatIf.MARKED : WhatIf.UNMARKED);
    }

    private UiResult clearWhatIfs(WhatIfClearParams p) {
        Period period = UiMethods.period(p.from(), p.to());
        return UiResult.said(
                WhatIf.cleared(whatIf.clear(browse.marked(period).stream().map(Txn::key).toList()), period));
    }

    /** The transaction a decision is about; one that is unknown, removed or pending is refused. */
    private TxnHistory open(TxnRef ref) {
        TxnHistory h = browse.transaction(ref.txn()).orElseThrow(() -> new DomainException(NO_TRANSACTION));
        decisions.requireDecidable(ref.txn());
        return h;
    }

    /** The transaction as it shows after a change. */
    private Txn shown(String key) {
        return browse.transaction(key).orElseThrow().txn();
    }

    private static UiResult form(Form form) {
        return UiResult.none().withForm(form);
    }
}
