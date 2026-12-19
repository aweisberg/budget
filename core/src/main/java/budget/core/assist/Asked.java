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

package budget.core.assist;

import budget.core.assist.Material.QuestionLine;
import budget.core.assist.Material.TxnLine;
import budget.core.classify.Category;
import budget.core.classify.Classification;
import budget.core.classify.Mask;
import budget.core.classify.Rule;
import budget.core.model.Money;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * What a question to Claude is about, as the core holds it (03 §7.1): every category, the accounts' names by
 * id, every rule in order with how many current transactions it decides, and the transactions asked about.
 * A number of the material is a place in these lists, from 1. An answer's numbers are read against this, so
 * what the user does while Claude is asked cannot make a line mean another rule or transaction.
 *
 * <p>When the user asks again, {@code questions} are the open questions they answered in words, and the
 * transactions are theirs. {@code looked} is what Claude asked to see in this job so far, with what was found, and
 * {@code looksLeft} how many more times it may ask to.
 */
public record Asked(List<Category> categories, Map<String, String> accounts, List<AskedRule> rules,
        List<AskedTxn> transactions, List<OpenQuestion> questions, List<Looked> looked, int looksLeft) {
    public Asked {
        categories = List.copyOf(categories);
        accounts = Map.copyOf(accounts);
        rules = List.copyOf(rules);
        transactions = List.copyOf(transactions);
        questions = List.copyOf(questions);
        looked = List.copyOf(looked);
    }

    /** A first question: nothing was asked before, nothing was looked for, and every round of looking is left. */
    public Asked(List<Category> categories, Map<String, String> accounts, List<AskedRule> rules,
            List<AskedTxn> transactions) {
        this(categories, accounts, rules, transactions, List.of(), List.of(), Look.ROUNDS);
    }

    public record AskedRule(Rule rule, int decides) {}

    /** A question Claude asked earlier that is still open, and the user's answer to it in words. */
    public record OpenQuestion(List<String> txnKeys, String question, String answer) {
        public OpenQuestion {
            txnKeys = List.copyOf(txnKeys);
            Objects.requireNonNull(answer, "answer");
        }
    }

    /**
     * What a look came to: of {@code inAll} transactions that hold the text the newest, or none and
     * {@code trouble}, which says why the look could not be made.
     */
    public record Looked(Look look, int inAll, List<FoundTxn> found, String trouble) {
        public Looked {
            found = List.copyOf(found);
        }
    }

    /**
     * A transaction a look found, with what decides its category now: {@code ruleId} where a rule does, and
     * {@code categoryId} where it has one.
     */
    public record FoundTxn(LocalDate date, long amountCents, String accountId, String description,
            String merchantHint, Classification.Source decidedBy, Long ruleId, Long categoryId) {}

    /**
     * {@code amountCents} is of one copy. {@code merchantHint} is empty where the source gives none; one that
     * only repeats the description is not sent.
     */
    public record AskedTxn(String key, LocalDate date, long amountCents, String accountId, String description,
            String merchantHint) {}

    /** The categories an answer may give: not archived, and not a reason for exclusion. */
    public List<Category> offered() {
        return Masked.offered(categories);
    }

    /** The rule of that number, if there is one. */
    public Optional<Rule> rule(Integer n) {
        return n == null || n < 1 || n > rules.size() ? Optional.empty() : Optional.of(rules.get(n - 1).rule());
    }

    /** The transaction of that number, if there is one. */
    public Optional<AskedTxn> transaction(Integer n) {
        return n == null || n < 1 || n > transactions.size() ? Optional.empty()
                : Optional.of(transactions.get(n - 1));
    }

    /**
     * What is sent ({@link Masked}): the texts through the mask, an account by its name. A question is
     * Claude's own words and an answer the user's, sent as written; a question's transactions go by their
     * numbers. No transaction key, account id or note.
     */
    public Material material() {
        Masked masked = new Masked(categories, accounts, rules.stream().map(AskedRule::rule).toList());
        List<TxnLine> txnLines = new ArrayList<>();
        List<String> keys = new ArrayList<>();
        for (AskedTxn t : transactions) {
            keys.add(t.key());
            txnLines.add(new TxnLine(txnLines.size() + 1, t.date(), Money.shown(t.amountCents()),
                    masked.account(t.accountId()), Mask.of(t.description()),
                    Masked.merchantText(t.description(), t.merchantHint())));
        }
        return new Material(masked.offered(),
                rules.stream().map(r -> masked.rule(r.rule(), r.decides(), null)).toList(), txnLines,
                questions.stream().map(q -> new QuestionLine(
                        q.txnKeys().stream().map(key -> keys.indexOf(key) + 1).toList(), q.question(), q.answer()))
                        .toList(),
                masked.looked(looked), looksLeft);
    }
}
