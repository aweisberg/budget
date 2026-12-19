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

import budget.core.assist.Asked.FoundTxn;
import budget.core.assist.Asked.Looked;
import budget.core.assist.ReviewMaterial.TxnLine;
import budget.core.classify.Category;
import budget.core.classify.Rule;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * What a review of all rules is about (03 §7.1), as the core holds it: the categories, the accounts' names by
 * id, every rule in order with what it does in the period, and the period's posted transactions, the newest
 * first, each with what decides and what names it. A rule's number is its place in the list, from 1, and an
 * answer's numbers are read against this, so what the user does while Claude is asked cannot make a number
 * mean another rule.
 *
 * <p>{@code months} is how far back the period goes, null for everything there is. {@code leftOut} is how
 * many older transactions of the period are not here because there are too many to send. {@code looked} and
 * {@code looksLeft} are as in {@link Asked}.
 */
public record Reviewed(List<Category> categories, Map<String, String> accounts, List<ReviewedRule> rules,
        List<ReviewedTxn> transactions, Integer months, int leftOut, List<Looked> looked, int looksLeft) {
    public Reviewed {
        categories = List.copyOf(categories);
        accounts = Map.copyOf(accounts);
        rules = List.copyOf(rules);
        transactions = List.copyOf(transactions);
        looked = List.copyOf(looked);
    }

    /** How many of the period's transactions the rule gives their category, and how many their name. */
    public record ReviewedRule(Rule rule, int decides, int names) {}

    /** {@code namedBy} is the id of the rule that gives the merchant name, null where none does. */
    public record ReviewedTxn(FoundTxn txn, Long namedBy) {}

    /** The categories a suggested rule may give: not archived, and not a reason for exclusion. */
    public List<Category> offered() {
        return Masked.offered(categories);
    }

    /** The rule of that number, if there is one. */
    public Optional<Rule> rule(Integer n) {
        return n == null || n < 1 || n > rules.size() ? Optional.empty() : Optional.of(rules.get(n - 1).rule());
    }

    /**
     * What is sent ({@link Masked}): the texts through the mask, an account by its name, a rule by its
     * number. A transaction says which rule names it only where that is another than the one that decides
     * it. No transaction key, account id or note.
     */
    public ReviewMaterial material() {
        Masked masked = new Masked(categories, accounts, rules.stream().map(ReviewedRule::rule).toList());
        List<TxnLine> lines = new ArrayList<>();
        for (ReviewedTxn t : transactions) {
            boolean another = t.namedBy() != null && !t.namedBy().equals(t.txn().ruleId());
            lines.add(new TxnLine(lines.size() + 1, masked.found(t.txn()),
                    another ? masked.ruleWord(t.namedBy()) : null));
        }
        return new ReviewMaterial(masked.offered(),
                rules.stream().map(r -> masked.rule(r.rule(), r.decides(), r.names())).toList(), lines, months,
                leftOut, masked.looked(looked), looksLeft);
    }
}
