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

import static budget.core.model.LogParams.plain;

import budget.core.classify.CardPayments;
import budget.core.classify.Classification;
import budget.core.classify.Classifier;
import budget.core.classify.Manual;
import budget.core.classify.MerchantNormalizer;
import budget.core.classify.Reasons;
import budget.core.classify.Rule;
import budget.core.classify.RuleEngine;
import budget.core.classify.TxnFacts;
import budget.core.ingest.FormatRegistry;
import budget.core.model.AccountType;
import budget.core.store.Account;
import budget.core.store.Accounts;
import budget.core.store.Categories;
import budget.core.store.OverrideVersion;
import budget.core.store.Overrides;
import budget.core.store.Rules;
import budget.core.store.Sql;
import budget.core.store.Stored;
import budget.core.store.Stores;
import budget.core.store.TxnClasses;
import budget.core.store.TxnVersion;
import budget.core.store.Txns;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Keeps {@code txn_class} equal to what the current transactions, rules and manual decisions give (03 §2): one
 * row per current transaction and none for any other key. Card payments are paired over all transactions
 * (03 §5.1), so one change can reclassify a transaction it never touched, and every recompute is of
 * everything. It runs inside the caller's transaction and writes only the rows that differ, so recomputing a
 * cache that is already right writes nothing.
 */
public final class Categorizer {
    private static final System.Logger LOG = System.getLogger(Categorizer.class.getName());

    private final MerchantNormalizer normalizer;
    private final FormatRegistry formats;
    private final Rules rules;
    private final Categories categories;
    private final Accounts accounts;
    private final Txns txns;
    private final Overrides overrides;
    private final TxnClasses classes;

    /** {@code formats} tell the card side of a payment among each account's transactions. */
    public Categorizer(Stores stores, MerchantNormalizer normalizer, FormatRegistry formats) {
        this.normalizer = normalizer;
        this.formats = formats;
        this.rules = stores.rules();
        this.categories = stores.categories();
        this.accounts = stores.accounts();
        this.txns = stores.txns();
        this.overrides = stores.overrides();
        this.classes = stores.classes();
    }

    /** What a recompute did to {@code txn_class}: rows written because missing or different, and rows removed. */
    public record Recompute(int written, int removed) {}

    /**
     * Recomputes every row: after any import, withdrawal, assignment or reparse, after any change to rules,
     * categories or manual decisions, and when the core starts. A key that is no longer current loses its row.
     */
    public Recompute recomputeAll(Sql sql) {
        Map<String, Classification> wanted = classifyAll(sql, rules.all(sql));
        Map<String, Classification> stale = classes.all(sql);
        int written = 0;
        for (Map.Entry<String, Classification> e : wanted.entrySet()) {
            if (!e.getValue().equals(stale.remove(e.getKey()))) {
                classes.put(sql, e.getKey(), e.getValue());
                written++;
            }
        }
        stale.keySet().forEach(key -> classes.remove(sql, key));
        LOG.log(System.Logger.Level.INFO, "classified {0} transactions, {1} of them card payments and {2} "
                        + "money in: {3} rows written, {4} removed",
                plain(wanted.size(), wanted.values().stream().filter(Classification::payment).count(),
                        wanted.values().stream().filter(Classification::moneyIn).count(), written, stale.size()));
        return new Recompute(written, stale.size());
    }

    /**
     * A current transaction as the rules, its manual decision and the pairing of card payments resolve it: the
     * rules that apply to it whatever else says, what the decision gives, the payment it is a side of
     * ({@code null} for none), and the classification they give it.
     */
    record Resolved(TxnVersion txn, TxnFacts facts, RuleEngine.Match rules, Manual manual,
            CardPayments.Payment payment, Classification classification) {
        /** The rule that gives the category; none where the decision does, and none for a card payment. */
        Optional<Rule> categoryRule() {
            return classification.source() == Classification.Source.RULE ? rules.category() : Optional.empty();
        }

        /** The rule that excludes it; none where the decision says what it counts as, or for a card payment. */
        Optional<Rule> excludedRule() {
            return manual.decides() || classification.payment() ? Optional.empty() : rules.excluded();
        }

        /** The rule that gives the merchant name; none where the decision does. */
        Optional<Rule> merchantRule() {
            return manual.merchant() != null ? Optional.empty() : rules.merchant();
        }
    }

    /**
     * The current transactions with what pairing and the rules are told of each, in no particular order;
     * {@code decisions} has what the decision gives each transaction that has one.
     */
    private record Current(List<TxnVersion> txns, Map<String, Manual> decisions, Map<String, TxnFacts> facts,
            Map<String, CardPayments.Txn> pairing, Reasons reasons) {}

    /** The categories that exclude, as they are saved. */
    Reasons reasons(Sql sql) {
        return Reasons.among(categories.all(sql));
    }

    private Current current(Sql sql) {
        Reasons reasons = reasons(sql);
        Map<String, OverrideVersion> versions = new HashMap<>();
        overrides.currentAll(sql).forEach(o -> versions.put(o.value().txnKey(), o.value()));
        Map<String, Manual> decisions = new HashMap<>();
        Map<String, Account> byId = new HashMap<>();
        accounts.all(sql).forEach(a -> byId.put(a.id(), a));
        List<TxnVersion> current = new ArrayList<>();
        Map<String, TxnFacts> facts = new HashMap<>();
        Map<String, CardPayments.Txn> pairing = new HashMap<>();
        for (Stored<TxnVersion> stored : txns.currentAll(sql)) {
            TxnVersion t = stored.value();
            TxnFacts f = facts(t);
            Account account = byId.get(t.accountId());
            OverrideVersion version = versions.get(t.key());
            Manual manual = version == null ? Manual.NONE
                    : reasons.read(version.categoryId(), version.excludedId(), version.merchant());
            if (version != null) {
                decisions.put(t.key(), manual);
            }
            boolean byFormat = formats.byId(account.formatId())
                    .map(format -> format.cardPayment(t.description(), t.attrs())).orElse(false);
            current.add(t);
            facts.put(t.key(), f);
            pairing.put(t.key(), new CardPayments.Txn(t.key(), t.accountId(), account.type(), t.status(), t.date(),
                    t.amountCents(), Math.max(t.count() - (version == null ? 0 : version.hiddenCount()), 0),
                    byFormat, manual.decides()));
        }
        return new Current(current, decisions, facts, pairing, reasons);
    }

    /**
     * Every current transaction resolved under {@code rules}, given in position order, by key. Writes nothing,
     * so it also answers what a rule that is not saved yet would change.
     */
    Map<String, Resolved> resolveAll(Sql sql, List<Rule> rules) {
        Current now = current(sql);
        RuleEngine engine = new RuleEngine(rules, now.reasons());
        Classifier classifier = new Classifier(engine, normalizer);
        Map<String, CardPayments.Payment> payments = CardPayments.among(now.pairing().values());
        Map<String, Resolved> out = new HashMap<>();
        for (TxnVersion txn : now.txns()) {
            TxnFacts facts = now.facts().get(txn.key());
            RuleEngine.Match match = engine.match(facts);
            Manual manual = now.decisions().getOrDefault(txn.key(), Manual.NONE);
            CardPayments.Payment payment = payments.get(txn.key());
            out.put(txn.key(), new Resolved(txn, facts, match, manual, payment, classifier.classify(facts,
                    now.pairing().get(txn.key()).accountType(), match, manual,
                    payment == null ? null : payment.paidAccount())));
        }
        return out;
    }

    /** Every current transaction resolved under the saved rules, by key. */
    Map<String, Resolved> resolveAll(Sql sql) {
        return resolveAll(sql, rules.all(sql));
    }

    /** Every current transaction's classification as it would be under {@code rules}, by key. Writes nothing. */
    Map<String, Classification> classifyAll(Sql sql, List<Rule> rules) {
        Map<String, Classification> out = new HashMap<>();
        resolveAll(sql, rules).forEach((key, r) -> out.put(key, r.classification()));
        return out;
    }

    /**
     * Every current transaction as the pairing of card payments sees it now (03 §5.1), by key: for a caller
     * that asks what the payments would be under other decisions.
     */
    Map<String, CardPayments.Txn> pairing(Sql sql) {
        return current(sql).pairing();
    }

    /** The card payments among the current transactions, by key. */
    public Map<String, CardPayments.Payment> payments(Sql sql) {
        return CardPayments.among(pairing(sql).values());
    }

    /**
     * The card payment the current transaction {@code key} is a side of when no manual decision gives it a
     * category or a reason, as things otherwise stand; empty when it is none even then.
     */
    Optional<CardPayments.Payment> paymentLeftAlone(Sql sql, String key) {
        Map<String, CardPayments.Txn> pairing = pairing(sql);
        pairing.computeIfPresent(key, (k, t) -> t.undecided());
        return Optional.ofNullable(CardPayments.among(pairing.values()).get(key));
    }

    /** The rules that apply to a transaction, whatever its manual decision says. */
    RuleEngine.Match rulesFor(Sql sql, TxnVersion txn) {
        return new RuleEngine(rules.all(sql), reasons(sql)).match(facts(txn));
    }

    /**
     * What the current transaction is when no manual decision gives it a category, a reason or a name, as things
     * otherwise stand. {@code match} is {@link #rulesFor} of it and {@code alone} {@link #paymentLeftAlone},
     * null for none.
     */
    Classification leftAlone(Sql sql, TxnVersion txn, RuleEngine.Match match, CardPayments.Payment alone) {
        return new Classifier(new RuleEngine(List.of(), Reasons.NONE), normalizer).classify(facts(txn),
                type(sql, txn), match, Manual.NONE, alone == null ? null : alone.paidAccount());
    }

    /**
     * What to show for a transaction without a {@code txn_class} row, which is one that is no longer current:
     * its normalised merchant and no category.
     */
    public Classification unclassified(Sql sql, TxnVersion txn) {
        return new Classifier(new RuleEngine(List.of(), Reasons.NONE), normalizer).classify(facts(txn),
                type(sql, txn), Manual.NONE);
    }

    private AccountType type(Sql sql, TxnVersion txn) {
        return accounts.byId(sql, txn.accountId()).orElseThrow().type();
    }

    MerchantNormalizer normalizer() {
        return normalizer;
    }

    TxnFacts facts(TxnVersion t) {
        return new TxnFacts(t.description(), t.merchantHint(), t.accountId(), t.amountCents());
    }
}
