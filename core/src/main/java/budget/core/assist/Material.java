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

import budget.core.classify.CategoryKind;
import budget.core.classify.Mask;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * What is sent to Claude of a question (03 §7.1), made by {@link Asked#material}: the categories that can be
 * given, every rule in order, and the transactions asked about; then the questions the user answered, when
 * they ask again, and what Claude asked to see, when it did. The rules and the transactions are numbered
 * from 1, and their statement texts are masked. It holds no transaction key, no account id, no budget, no plan
 * and no note, so none can be sent.
 */
public record Material(List<CategoryLine> categories, List<RuleLine> rules, List<TxnLine> transactions,
        List<QuestionLine> questions, List<LookedLine> looked, int looksLeft) implements Sendable {
    public Material {
        categories = List.copyOf(categories);
        rules = List.copyOf(rules);
        transactions = List.copyOf(transactions);
        questions = List.copyOf(questions);
        looked = List.copyOf(looked);
    }

    public record CategoryLine(String name, String group, CategoryKind kind) {}

    /** A condition as text: its field and its operator as JSON spells them, and its value. */
    public record ConditionLine(String field, String op, String value) {}

    /**
     * {@code category} and {@code merchant} are null where the rule does not set them. {@code decides} is how
     * many transactions the rule gives their category, and {@code names} how many their merchant name, which
     * only a review says: null where it is not said.
     */
    public record RuleLine(int n, List<ConditionLine> conditions, String category, String merchant, boolean enabled,
            int decides, Integer names) {
        public RuleLine {
            conditions = List.copyOf(conditions);
        }

        /** A rule of which it is not said how many transactions it names. */
        public RuleLine(int n, List<ConditionLine> conditions, String category, String merchant, boolean enabled,
                int decides) {
            this(n, conditions, category, merchant, enabled, decides, null);
        }
    }

    /** {@code amount} is as the screens write one; {@code merchant} is null where the source gives no text. */
    public record TxnLine(int n, LocalDate date, String amount, String account, String description,
            String merchant) {}

    /** A question by the numbers of its transactions, and the user's answer to it. */
    public record QuestionLine(List<Integer> txns, String question, String answer) {
        public QuestionLine {
            txns = List.copyOf(txns);
        }
    }

    /** What was looked for, as Claude said it, and what was found; {@code trouble} is null when it was made. */
    public record LookedLine(String text, Integer months, int inAll, List<FoundLine> found, String trouble) {
        public LookedLine {
            found = List.copyOf(found);
        }
    }

    /** {@code decided} says what gives the category; {@code merchant} and {@code category} may be null. */
    public record FoundLine(LocalDate date, String amount, String account, String description, String merchant,
            String decided, String category) {}

    /**
     * The prompt that carries the material: each category, rule and transaction a line of JSON, and so each
     * question; what was looked for is a line for each look, followed by the lines of what it found.
     */
    @Override
    public String prompt() {
        StringBuilder out = new StringBuilder();
        Wire.section(out, "categories", Wire.categories(categories));
        Wire.section(out, "rules", Wire.rules(rules));
        Wire.section(out, "transactions", transactions.stream().map(Material::line).toList());
        if (!questions.isEmpty()) {
            Wire.section(out, "questions", questions.stream().map(q -> Wire.ordered("txns", q.txns(),
                    "question", q.question(), "answer", q.answer())).toList());
        }
        if (!looked.isEmpty()) {
            Wire.section(out, "looked", Wire.looked(looked));
        }
        out.append(questions.isEmpty() ? Prompts.ASK : Prompts.ASK_AGAIN);
        if (looksLeft == 0) {
            out.append(Prompts.NO_MORE_LOOKING);
        }
        return out.toString();
    }

    private static Map<String, Object> line(TxnLine t) {
        Map<String, Object> out = Wire.ordered("n", t.n(), "date", t.date().toString(), "amount", t.amount(),
                "account", t.account(), "description", t.description());
        Wire.putText(out, "merchant", t.merchant());
        return out;
    }

    @Override
    public Optional<String> digitLeft() {
        return Wire.digitLeftInRules(rules)
                .or(() -> transactions.stream().filter(t -> Mask.holdsDigit(t.description())
                        || t.merchant() != null && Mask.holdsDigit(t.merchant())).findFirst()
                        .map(t -> "transaction " + t.n()))
                .or(() -> Wire.digitLeftInLooked(looked));
    }

    /**
     * The JSON schema of the answer, with every bound the core holds an answer to that a schema can say: a
     * number is of a rule or a transaction that was sent, a category is one of those listed, a rule has as
     * many conditions as the rule form holds, and no condition holds the mask's mark. With no rule sent the
     * greatest rule number is 0 under a least of 1, so no number is valid and there is no special case.
     * {@code look} is there only while a round of looking is left.
     */
    @Override
    public String schema() {
        Map<String, Object> ruleNumber = Wire.ruleNumberOrNull(rules.size());
        Map<String, Object> ruleLine = Wire.closed(Map.of(), Wire.ordered("replace", ruleNumber,
                "before", ruleNumber, "rule", Wire.rule(categories), "why", Wire.text()));
        Map<String, Object> txnNumber = Wire.ordered("type", "integer", "minimum", 1,
                "maximum", transactions.size());
        Map<String, Object> onceLine = Wire.closed(Map.of(), Wire.ordered("txn", txnNumber,
                "category", Wire.category(categories), "why", Wire.text()));
        Map<String, Object> question = Wire.closed(Map.of(), Wire.ordered(
                "txns", Wire.ordered("type", "array", "items", txnNumber, "minItems", 1),
                "question", Wire.text()));
        Map<String, Object> answer = Wire.ordered(
                "rules", Wire.ordered("type", "array", "items", ruleLine),
                "once", Wire.ordered("type", "array", "items", onceLine),
                "questions", Wire.ordered("type", "array", "items", question));
        if (looksLeft > 0) {
            answer.put("look", Wire.looks());
        }
        answer.put("notes", Wire.ordered("type", "string"));
        return Wire.json(Wire.closed(Map.of(), answer));
    }
}
