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

import budget.core.assist.Asked.AskedTxn;
import budget.core.assist.Material.ConditionLine;
import budget.core.classify.Category;
import budget.core.classify.InvalidRule;
import budget.core.classify.Rule;
import budget.core.classify.RuleSpec;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * What Claude answered, read against what was asked (03 §7.1): each rule number is that rule's id and each
 * transaction number its key from here on. A line or a question the core cannot honour is kept, as refused
 * and with why, and does not refuse the others.
 *
 * <p>An answer that looks ({@code looks} is not empty) says nothing else: its lines, questions and notes do
 * not count and are not read.
 */
public record Answer(List<Line> lines, List<Ask> questions, List<Look> looks, String notes) implements Reply {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    public Answer {
        lines = List.copyOf(lines);
        questions = List.copyOf(questions);
        looks = List.copyOf(looks);
    }

    /**
     * What the proposal an answer joins has taken already: the rules its lines replace, by id, and the
     * transactions its lines categorise, by key. A line for one of them is a second line.
     */
    public record Taken(Set<Long> replaced, Set<String> categorized) {
        public static final Taken NOTHING = new Taken(Set.of(), Set.of());

        public Taken {
            replaced = Set.copyOf(replaced);
            categorized = Set.copyOf(categorized);
        }
    }

    /** One suggestion. {@code why} is Claude's reason, empty where it gave none. */
    public sealed interface Line {
        String why();
    }

    /**
     * A rule to add or to put in place of another. {@code replaces} is the id of the rule it takes the place
     * of, and {@code before} of the rule it is to be tested before; at most one is set, and with neither
     * the rule goes to the end. The spec has no note.
     */
    public record RuleLine(Long replaces, Long before, RuleSpec spec, String why) implements Line {}

    /** A transaction to give a category once. */
    public record OnceLine(String txnKey, long categoryId, String why) implements Line {}

    /**
     * A rule line that is refused, as it was answered: what could be read of it, and why the core does not
     * take it. {@code replace} and {@code before} are the numbers given.
     */
    public record RefusedRule(Integer replace, Integer before, List<ConditionLine> conditions, String category,
            String merchant, String why, String refusal) implements Line {
        public RefusedRule {
            conditions = List.copyOf(conditions);
        }
    }

    /** A once line that is refused; {@code txnKey} is null when its number is of no transaction asked about. */
    public record RefusedOnce(Integer txn, String txnKey, String category, String why, String refusal)
            implements Line {}

    /** Something asked of the user about transactions that were asked about and got no line. */
    public sealed interface Ask {
        String question();
    }

    public record Question(List<String> txnKeys, String question) implements Ask {
        public Question {
            txnKeys = List.copyOf(txnKeys);
        }
    }

    /**
     * A question that is refused, as it was answered: the numbers it gave, null for what was no number, the
     * keys of those that are of transactions asked about, and why the core does not take it.
     */
    public record RefusedQuestion(List<Integer> txns, List<String> txnKeys, String question, String refusal)
            implements Ask {
        public RefusedQuestion {
            txns = Collections.unmodifiableList(new ArrayList<>(txns));
            txnKeys = List.copyOf(txnKeys);
        }
    }

    /** The answer cannot be read at all: it is not the object that was asked for. */
    public static final class Unreadable extends RuntimeException {
        private static final long serialVersionUID = 1L;

        Unreadable(String message) {
            super(message);
        }
    }

    /** The answer to a question that joins no proposal. */
    public static Answer read(String json, Asked asked) {
        return read(json, asked, Taken.NOTHING);
    }

    /**
     * Reads the structured answer: the rules, then the once lines, then the questions, each kind in the order
     * given. While a round of looking is left, an answer with {@code look} is only that, the first
     * {@link Look#MOST} of them as they were said; with none left, {@code look} is not read.
     *
     * @throws Unreadable when it is not a JSON object whose {@code rules}, {@code once}, {@code questions}
     *     and {@code look} are lists
     */
    public static Answer read(String json, Asked asked, Taken taken) {
        JsonNode root;
        try {
            root = JSON.readTree(json);
        } catch (JacksonException e) {
            throw new Unreadable("The answer is not JSON.");
        }
        if (!root.isObject() || !Stream.of("rules", "once", "questions", "look").allMatch(name -> list(root, name))) {
            throw new Unreadable("The answer is not an object whose rules, once, questions and look are lists.");
        }
        if (asked.looksLeft() > 0 && !root.path("look").isEmpty()) {
            return new Answer(List.of(), List.of(), looks(root), "");
        }
        Reader reader = new Reader(asked, taken);
        List<Line> lines = new ArrayList<>();
        root.path("rules").forEach(node -> lines.add(reader.rule(node)));
        root.path("once").forEach(node -> lines.add(reader.once(node)));
        List<Ask> questions = new ArrayList<>();
        root.path("questions").forEach(node -> questions.add(reader.question(node)));
        return new Answer(lines, questions, List.of(), SpecReader.text(root, "notes"));
    }

    /** What an answer that looks asks to see: the first {@link Look#MOST} of its looks, as they were said. */
    static List<Look> looks(JsonNode root) {
        List<Look> looks = new ArrayList<>();
        root.path("look").forEach(node -> looks.add(new Look(node.path("text").asString("").strip(),
                SpecReader.number(node, "months"))));
        return looks.subList(0, Math.min(Look.MOST, looks.size()));
    }

    /** Whether the member is a list, or is left out, which is an empty one. */
    static boolean list(JsonNode root, String name) {
        return root.path(name).isMissingNode() || root.path(name).isNull() || root.path(name).isArray();
    }

    /** One answer's lines and questions against what was asked; it remembers what earlier ones took. */
    private static final class Reader {
        private final Asked asked;
        private final SpecReader specs;
        private final Set<Long> replaced;
        private final Set<String> categorized;
        private final Set<String> questioned = new HashSet<>();

        Reader(Asked asked, Taken taken) {
            this.asked = asked;
            replaced = new HashSet<>(taken.replaced());
            categorized = new HashSet<>(taken.categorized());
            specs = new SpecReader(asked.offered(), asked.accounts());
        }

        Line rule(JsonNode node) {
            Integer replace = SpecReader.number(node, "replace");
            Integer before = SpecReader.number(node, "before");
            SpecReader.Said said = SpecReader.said(node.path("rule"));
            String why = SpecReader.text(node, "why");
            try {
                if (replace != null && before != null) {
                    throw new InvalidRule("A rule takes the place of a rule or is put before one, not both.");
                }
                Optional<Rule> replaces = replace == null ? Optional.empty() : Optional.of(numbered(replace));
                Optional<Rule> isBefore = before == null ? Optional.empty() : Optional.of(numbered(before));
                RuleSpec spec = specs.spec(said, replaces.stream().toList());
                if (replaces.isPresent() && !replaced.add(replaces.get().id())) {
                    throw new InvalidRule("Rule " + replace + " is replaced by an earlier line.");
                }
                return new RuleLine(replaces.map(Rule::id).orElse(null), isBefore.map(Rule::id).orElse(null), spec,
                        why);
            } catch (InvalidRule e) {
                return new RefusedRule(replace, before, said.conditions(), said.categoryOrNull(),
                        said.merchantOrNull(), why, e.getMessage());
            }
        }

        Line once(JsonNode node) {
            Integer n = SpecReader.number(node, "txn");
            String category = SpecReader.text(node, "category");
            String why = SpecReader.text(node, "why");
            Optional<AskedTxn> txn = asked.transaction(n);
            try {
                if (txn.isEmpty()) {
                    throw new InvalidRule(noTransaction(n));
                }
                Category to = specs.given(category);
                if (!categorized.add(txn.get().key())) {
                    throw new InvalidRule("Transaction " + n + " is given a category by an earlier line.");
                }
                return new OnceLine(txn.get().key(), to.id(), why);
            } catch (InvalidRule e) {
                return new RefusedOnce(n, txn.map(AskedTxn::key).orElse(null), category.isEmpty() ? null : category,
                        why, e.getMessage());
            }
        }

        /** A question is taken whole or not at all: one transaction it cannot be about refuses it. */
        Ask question(JsonNode node) {
            List<Integer> numbers = new ArrayList<>();
            node.path("txns").forEach(n -> numbers.add(SpecReader.number(n)));
            String words = SpecReader.text(node, "question");
            List<String> keys = numbers.stream().map(asked::transaction).flatMap(Optional::stream)
                    .map(AskedTxn::key).distinct().toList();
            try {
                if (words.isEmpty()) {
                    throw new InvalidRule("A question needs its words.");
                }
                if (numbers.isEmpty()) {
                    throw new InvalidRule("A question is about at least one transaction.");
                }
                for (Integer n : numbers) {
                    String key = asked.transaction(n).orElseThrow(() -> new InvalidRule(noTransaction(n))).key();
                    if (categorized.contains(key)) {
                        throw new InvalidRule("Transaction " + n + " is given a category by a line, so there is "
                                + "nothing to ask about it.");
                    }
                    if (questioned.contains(key)) {
                        throw new InvalidRule("Transaction " + n + " is asked about by an earlier question.");
                    }
                }
                questioned.addAll(keys);
                return new Question(keys, words);
            } catch (InvalidRule e) {
                return new RefusedQuestion(numbers, keys, words, e.getMessage());
            }
        }

        private String noTransaction(Integer n) {
            return "There is no transaction " + (n == null ? "of that number" : n)
                    + ": those asked about are numbered from 1 to " + asked.transactions().size() + ".";
        }

        private Rule numbered(int n) {
            return asked.rule(n).orElseThrow(() -> new InvalidRule("There is no rule " + n
                    + ": the rules are numbered from 1 to " + asked.rules().size() + "."));
        }
    }
}
