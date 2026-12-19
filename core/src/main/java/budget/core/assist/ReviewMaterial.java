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

import budget.core.assist.Material.CategoryLine;
import budget.core.assist.Material.FoundLine;
import budget.core.assist.Material.LookedLine;
import budget.core.assist.Material.RuleLine;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * What is sent to Claude of a review of all rules (03 §7.1), made by {@link Reviewed#material}: the
 * categories that can be given, every rule in order, the period's transactions, and what Claude asked to
 * see, when it did. The rules and the transactions are numbered from 1, and their texts are masked. It holds
 * no transaction key, no account id, no budget, no plan and no note, so none can be sent.
 */
public record ReviewMaterial(List<CategoryLine> categories, List<RuleLine> rules, List<TxnLine> transactions,
        Integer months, int leftOut, List<LookedLine> looked, int looksLeft) implements Sendable {
    public ReviewMaterial {
        categories = List.copyOf(categories);
        rules = List.copyOf(rules);
        transactions = List.copyOf(transactions);
        looked = List.copyOf(looked);
    }

    /** {@code named} is the rule that names the merchant, null unless that is another than what decides. */
    public record TxnLine(int n, FoundLine txn, String named) {}

    /**
     * The prompt that carries the material: each category, rule and transaction a line of JSON, what was
     * looked for as in {@link Material#prompt}, and then which period the transactions are of and how many
     * of it were left out.
     */
    @Override
    public String prompt() {
        StringBuilder out = new StringBuilder();
        Wire.section(out, "categories", Wire.categories(categories));
        Wire.section(out, "rules", Wire.rules(rules));
        Wire.section(out, "transactions", transactions.stream().map(ReviewMaterial::line).toList());
        if (!looked.isEmpty()) {
            Wire.section(out, "looked", Wire.looked(looked));
        }
        out.append("These are the posted transactions of ")
                .append(months == null ? "every month there is" : "the last " + months + " months");
        if (leftOut > 0) {
            out.append(", the newest ").append(transactions.size()).append(": ")
                    .append(leftOut == 1 ? "1 older one was" : leftOut + " older ones were").append(" left out");
        }
        out.append(". ").append(Prompts.ASK_REVIEW);
        if (looksLeft == 0) {
            out.append(Prompts.NO_MORE_LOOKING);
        }
        return out.toString();
    }

    private static Map<String, Object> line(TxnLine t) {
        Map<String, Object> out = Wire.ordered("n", t.n());
        out.putAll(Wire.line(t.txn()));
        Wire.putText(out, "named", t.named());
        return out;
    }

    @Override
    public Optional<String> digitLeft() {
        return Wire.digitLeftInRules(rules)
                .or(() -> transactions.stream().filter(t -> Wire.digitLeft(t.txn())).findFirst()
                        .map(t -> "transaction " + t.n()))
                .or(() -> Wire.digitLeftInLooked(looked));
    }

    /**
     * The JSON schema of the answer, with every bound the core holds an answer to that a schema can say, as
     * in {@link Material#schema}: a number is of a rule that was sent, and a rule is one the rule form holds.
     * {@code look} is there only while a round of looking is left.
     */
    @Override
    public String schema() {
        Map<String, Object> ruleNumber = Wire.ordered("type", "integer", "minimum", 1, "maximum", rules.size());
        Map<String, Object> added = Wire.closed(Map.of(), Wire.ordered(
                "before", Wire.ruleNumberOrNull(rules.size()), "rule", Wire.rule(categories)));
        Map<String, Object> suggestion = Wire.closed(Map.of(), Wire.ordered(
                "remove", Wire.ordered("type", "array", "items", ruleNumber),
                "add", Wire.ordered("type", "array", "items", added),
                "why", Wire.text()));
        Map<String, Object> answer = Wire.ordered("suggestions", Wire.ordered("type", "array", "items", suggestion));
        if (looksLeft > 0) {
            answer.put("look", Wire.looks());
        }
        answer.put("notes", Wire.ordered("type", "string"));
        return Wire.json(Wire.closed(Map.of(), answer));
    }
}
