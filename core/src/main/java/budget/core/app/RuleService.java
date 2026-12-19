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

package budget.core.app;

import budget.core.app.Categorizer.Resolved;
import budget.core.classify.Category;
import budget.core.classify.Classification;
import budget.core.classify.Condition;
import budget.core.classify.InvalidRule;
import budget.core.classify.MerchantKey;
import budget.core.classify.Patterns;
import budget.core.classify.Reasons;
import budget.core.classify.Rule;
import budget.core.classify.RuleEngine;
import budget.core.classify.RuleSpec;
import budget.core.classify.StructuralCategory;
import budget.core.model.DomainException;
import budget.core.store.Account;
import budget.core.store.Accounts;
import budget.core.store.Categories;
import budget.core.store.ChangeLog;
import budget.core.store.Db;
import budget.core.store.Overrides;
import budget.core.store.Rules;
import budget.core.store.Sql;
import budget.core.store.Stored;
import budget.core.store.Stores;
import budget.core.store.TxnClasses;
import budget.core.store.TxnVersion;
import budget.core.store.Txns;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Rules (03 §2.1): the list in the order they are tested, each edit as one transaction that logs the change and
 * recomputes every transaction's classification, and what an edit that is not made yet would change.
 *
 * <p>What changes is counted over the transactions that show, those with a copy that is not hidden, and a
 * transaction changes when its category or its merchant name does.
 */
public final class RuleService {
    /** The id of a rule that is not saved; no saved rule has it. */
    private static final long UNSAVED = 0;

    private final Db db;
    private final ChangeLog changes;
    private final Categorizer categorizer;
    private final Rules rules;
    private final Categories categories;
    private final Accounts accounts;
    private final Txns txns;
    private final TxnClasses classes;
    private final Overrides overrides;

    public RuleService(Db db, Stores stores, Categorizer categorizer) {
        this.db = db;
        this.changes = stores.changes();
        this.categorizer = categorizer;
        this.rules = stores.rules();
        this.categories = stores.categories();
        this.accounts = stores.accounts();
        this.txns = stores.txns();
        this.classes = stores.classes();
        this.overrides = stores.overrides();
    }

    /** Where a new rule is put among the saved ones. */
    public sealed interface Place {
        /** Tested first, as a rule the user writes is (03 §2.1). */
        Place FIRST = new First();
        /** Tested last, so that it takes nothing from a rule that is there. */
        Place LAST = new Last();

        record First() implements Place {}

        /** Tested just before the rule of that id where it is now; last when that rule is no longer there. */
        record Before(long ruleId) implements Place {}

        record Last() implements Place {}

        /** The position a rule put here takes among {@code saved}, which are in position order. */
        default int among(List<Rule> saved) {
            return switch (this) {
                case First first -> 1;
                case Before(long ruleId) -> saved.stream().filter(r -> r.id() == ruleId).findFirst()
                        .map(Rule::position).orElse(saved.size() + 1);
                case Last last -> saved.size() + 1;
            };
        }
    }

    /** An edit that was made: the rule after it, or as it was for a delete, and how many transactions changed. */
    public record Outcome(Rule rule, int changed) {}

    /**
     * One transaction a rule that is not saved yet matches: what it is now and what it would be. A category is
     * the id of the one it counts under ({@link Classification#countedId}), so of its reason when it is
     * excluded, null for none. {@code amountCents} is the amount of one copy, which is what a rule tests.
     * {@code paying} is the card a card payment pays, null for anything else: no rule changes that, and both
     * categories are then none. {@code moneyInNow} and {@code moneyInAfter} say that it has no category
     * because it is money in (03 §5.5), which a rule that gives it one changes.
     */
    public record Effect(String txnKey, LocalDate date, long amountCents, String statementText, Long categoryNow,
            Long categoryAfter, String merchantNow, String merchantAfter, PaidCard paying, boolean moneyInNow,
            boolean moneyInAfter) {
        public boolean changesCategory() {
            return !Objects.equals(categoryNow, categoryAfter);
        }

        public boolean changesMerchant() {
            return !merchantNow.equals(merchantAfter);
        }
    }

    /**
     * What saving a rule would do. {@code rule} is the rule as it would be saved, with the position it would
     * take. Of the {@code matched} transactions its conditions match, {@code categoryChanges} would change
     * category and {@code merchantChanges} merchant name; {@code keptByDecision} keep what a manual decision
     * says where the rule would set it, {@code keptAsPayment} are card payments, which no rule gives a
     * category, and {@code keptByRule} keep what a rule tested before this one says.
     * {@code changed} counts every transaction that would change, of which {@code others} are not matched: an
     * edit can let go of transactions the rule decides now. {@code listed} is one page of the matched,
     * which are newest first.
     */
    public record Preview(Rule rule, int matched, int categoryChanges, int merchantChanges, int keptByDecision,
            int keptAsPayment, int keptByRule, int changed, int others, List<Effect> listed) {}

    /**
     * What a rule made from a transaction starts with; each part is empty where there is nothing to suggest.
     * {@code categoryId} is the category that the structure of the transaction's pattern suggests (03 §7).
     */
    public record Starting(List<Condition> conditions, Optional<String> merchantName, Optional<Long> categoryId) {
        static final Starting NONE = new Starting(List.of(), Optional.empty(), Optional.empty());
    }

    /**
     * A pattern (03 §7) with the names of the accounts its transactions are of, in the order of the accounts,
     * and the category its structure suggests: null when it suggests none, or one this database does not have
     * or has archived.
     */
    public record Found(Patterns.Pattern pattern, List<String> accounts, Category suggested) {
        public Found {
            accounts = List.copyOf(accounts);
        }
    }

    /** In position order. */
    public List<Rule> all() {
        return db.read(rules::all);
    }

    public Optional<Rule> byId(long id) {
        return db.read(sql -> rules.byId(sql, id));
    }

    /** The new rule is enabled and takes position 1, so what it sets wins over every older rule. */
    public Outcome add(RuleSpec spec) {
        return add(spec, Place.FIRST);
    }

    /** The new rule is enabled and is put at {@code place}. */
    public Outcome add(RuleSpec spec, Place place) {
        return change(sql -> {
            requireCategory(sql, spec.categoryId(), null);
            return rules.insert(sql, spec, place.among(rules.all(sql)));
        });
    }

    public Outcome update(long id, RuleSpec spec) {
        return change(sql -> {
            requireCategory(sql, spec.categoryId(), rules.byId(sql, id).map(r -> r.spec().categoryId()).orElse(null));
            return rules.update(sql, id, spec);
        });
    }

    /** {@code position} is from 1 to the number of rules. */
    public Outcome move(long id, int position) {
        return change(sql -> rules.move(sql, id, position));
    }

    public Outcome setEnabled(long id, boolean enabled) {
        return change(sql -> rules.setEnabled(sql, id, enabled));
    }

    public Outcome delete(long id) {
        return change(sql -> {
            Rule before = rules.byId(sql, id).orElse(null);
            rules.delete(sql, id);
            return before;
        });
    }

    /**
     * Makes the edits of a rewrite in one go: all of them or, when one is refused, none. Each is logged as
     * the edit it is, and everything is classified again once.
     *
     * @return the rules that were added, in the rewrite's order and as they are after it, how many were
     *     removed, and how many transactions changed
     */
    public Rewritten rewrite(RuleRewrite rewrite) {
        return changing(sql -> {
            List<Long> added = new ArrayList<>();
            for (RuleRewrite.Add add : rewrite.adds()) {
                requireCategory(sql, add.spec().categoryId(), null);
                Place place = add.before() == null ? Place.LAST : new Place.Before(add.before());
                added.add(rules.insert(sql, add.spec(), place.among(rules.all(sql))).id());
            }
            rewrite.removes().forEach(id -> rules.delete(sql, id));
            return added.stream().map(id -> rules.byId(sql, id).orElseThrow()).toList();
        }, (added, changed) -> new Rewritten(added, rewrite.removes().size(), changed));
    }

    /** What a rewrite did. */
    public record Rewritten(List<Rule> added, int removed, int changed) {
        public Rewritten {
            added = List.copyOf(added);
        }
    }

    /**
     * What adding {@code spec}, or with {@code id} giving it to that rule, would change. Refuses what the edit
     * itself would refuse and writes nothing. The rules are tested on every transaction at each call, and
     * {@code page} says which of the matched are listed.
     */
    public Preview preview(Long id, RuleSpec spec, Page page) {
        return preview(id, spec, Place.FIRST, page);
    }

    /** The same for a new rule that would be put at {@code place}, which a rule that is edited ignores. */
    public Preview preview(Long id, RuleSpec spec, Place place, Page page) {
        return db.read(sql -> {
            List<Rule> saved = rules.all(sql);
            Rule now = id == null ? null : saved.stream().filter(r -> r.id() == id).findFirst()
                    .orElseThrow(() -> new DomainException("There is no rule " + id + "."));
            requireCategory(sql, spec.categoryId(), now == null ? null : now.spec().categoryId());
            Rule draft = now == null ? new Rule(UNSAVED, place.among(saved), true, spec, changes.now())
                    : new Rule(now.id(), now.position(), now.enabled(), spec, now.createdAt());
            List<Rule> drafted = new ArrayList<>(saved);
            if (now == null) {
                drafted.add(draft.position() - 1, draft);
            } else {
                drafted.set(saved.indexOf(now), draft);
            }
            Map<String, Resolved> then = categorizer.resolveAll(sql, drafted);
            Map<String, Classification> stored = classes.all(sql);
            Map<String, String> names = accounts.all(sql).stream()
                    .collect(Collectors.toMap(Account::id, Account::name));
            Reasons reasons = categorizer.reasons(sql);
            RuleEngine alone = new RuleEngine(List.of(new Rule(draft.id(), 1, true, spec, draft.createdAt())),
                    reasons);
            // A rule whose category is a reason sets the exclusion, and one of any other the category.
            boolean excludes = reasons.has(spec.categoryId());

            int matched = 0;
            int categoryChanges = 0;
            int merchantChanges = 0;
            int keptByDecision = 0;
            int keptAsPayment = 0;
            int keptByRule = 0;
            int changed = 0;
            int others = 0;
            List<Effect> matches = new ArrayList<>();
            for (Txns.Shown s : txns.shown(sql, Txns.Filter.ALL).reversed()) {
                TxnVersion t = s.txn();
                Resolved r = then.get(t.key());
                Classification before = stored.get(t.key());
                Classification after = r.classification();
                Effect e = new Effect(t.key(), t.date(), t.amountCents(),
                        t.merchantHint().isBlank() ? t.description() : t.merchantHint(),
                        before.countedId(), after.countedId(), before.merchant(), after.merchant(),
                        !after.payment() ? null
                                : new PaidCard(after.paidAccount(), names.get(after.paidAccount()),
                                        after.paidAccount().equals(t.accountId())),
                        before.moneyIn(), after.moneyIn());
                boolean changes = e.changesCategory() || e.changesMerchant();
                changed += changes ? 1 : 0;
                RuleEngine.Match match = alone.match(r.facts());
                if (match.isEmpty()) {
                    others += changes ? 1 : 0;
                    continue;
                }
                matched++;
                categoryChanges += e.changesCategory() ? 1 : 0;
                merchantChanges += e.changesMerchant() ? 1 : 0;
                boolean decidesCategory = excludes ? r.manual().decides() : r.manual().categoryId() != null;
                boolean decidesMerchant = r.manual().merchant() != null;
                // A payment's category is out of every rule's hands; its name is not.
                boolean setsCategory = spec.categoryId() != null && !after.payment();
                keptAsPayment += spec.categoryId() != null && after.payment() ? 1 : 0;
                if ((setsCategory && decidesCategory) || (spec.merchantName() != null && decidesMerchant)) {
                    keptByDecision++;
                } else if ((setsCategory && earlier(excludes ? r.rules().excluded() : r.rules().category(), draft))
                        || (spec.merchantName() != null && earlier(r.rules().merchant(), draft))) {
                    keptByRule++;
                }
                matches.add(e);
            }
            return new Preview(draft, matched, categoryChanges, merchantChanges, keptByDecision, keptAsPayment,
                    keptByRule, changed, others, List.copyOf(page.of(matches)));
        });
    }

    /** Whether the rule that sets a field is one tested before {@code draft}, which would otherwise set it. */
    private static boolean earlier(Optional<Rule> sets, Rule draft) {
        return draft.enabled() && sets.filter(r -> r.id() != draft.id()).isPresent();
    }

    /**
     * What a rule made from this transaction starts with (03 §2.1): the condition of its key
     * ({@link MerchantKey}), the name it was given by hand or by a rule and otherwise the key's, and the
     * category its pattern suggests. All are empty for a transaction that is not known. One that is no longer
     * current shows without its decision and outside the rules, so it starts from its text alone.
     */
    public Starting starting(String txnKey) {
        return db.read(sql -> txns.latest(sql, txnKey).map(Stored::value).map(t -> {
            Optional<MerchantKey> key = MerchantKey.of(t.description(), categorizer.normalizer());
            Optional<String> given = classes.byKey(sql, t.key()).flatMap(current ->
                    overrides.current(sql, t.key()).map(o -> o.value().merchant())
                            .or(() -> categorizer.rulesFor(sql, t).merchant().map(r -> r.spec().merchantName())));
            Optional<Long> category = patterns(sql).stream()
                    .filter(f -> f.pattern().members().stream().anyMatch(m -> m.key().equals(txnKey)))
                    .findFirst().map(Found::suggested).map(Category::id);
            return new Starting(key.map(k -> List.of(k.condition())).orElse(List.of()),
                    given.or(() -> key.map(MerchantKey::name)), category);
        }).orElse(Starting.NONE));
    }

    /**
     * The patterns (03 §7): the uncategorised transactions of every account by their key, the one that
     * spent most first. An excluded transaction counts for nothing and is in none.
     */
    public List<Found> patterns() {
        return db.read(this::patterns);
    }

    private List<Found> patterns(Sql sql) {
        Map<String, Category> byName = categories.all(sql).stream().filter(c -> !c.archived())
                .collect(Collectors.toMap(c -> c.name().toLowerCase(Locale.ROOT), Function.identity()));
        List<Account> all = accounts.all(sql);
        List<Patterns.Member> members = txns.shown(sql, Txns.Filter.uncategorized(null)).stream()
                .filter(s -> !s.classification().excluded())
                .map(s -> new Patterns.Member(s.txn().key(), s.txn().date(), s.copies(), s.txn().amountCents(),
                        s.txn().accountId(), s.txn().description()))
                .toList();
        return Patterns.of(members, categorizer.normalizer()).stream()
                .map(p -> new Found(p,
                        all.stream().filter(a -> p.accountIds().contains(a.id())).map(Account::name).toList(),
                        StructuralCategory.of(p).map(name -> byName.get(name.toLowerCase(Locale.ROOT))).orElse(null)))
                .toList();
    }

    /** A rule may keep an archived category it already has, and may not be given one. */
    private void requireCategory(Sql sql, Long categoryId, Long already) {
        if (categoryId == null || Objects.equals(categoryId, already)) {
            return;
        }
        Category c = categories.byId(sql, categoryId)
                .orElseThrow(() -> new InvalidRule(Category.noSuch(categoryId)));
        if (c.archived()) {
            throw new InvalidRule(
                    "The category “" + c.name() + "” is archived. Bring it back to use it in a rule.");
        }
    }

    private Outcome change(Function<Sql, Rule> edit) {
        return changing(edit, Outcome::new);
    }

    /** Makes an edit, classifies everything again, and says with what the edit gave how many transactions changed. */
    private <E, T> T changing(Function<Sql, E> edit, BiFunction<E, Integer, T> outcome) {
        return db.write(sql -> {
            Map<String, Classification> before = classes.all(sql);
            E made = edit.apply(sql);
            categorizer.recomputeAll(sql);
            Map<String, Classification> after = classes.all(sql);
            int changed = 0;
            for (Txns.Shown s : txns.shown(sql, Txns.Filter.ALL)) {
                Classification was = before.get(s.txn().key());
                Classification is = after.get(s.txn().key());
                if (!Objects.equals(was.countedId(), is.countedId()) || !was.merchant().equals(is.merchant())) {
                    changed++;
                }
            }
            return outcome.apply(made, changed);
        });
    }
}
