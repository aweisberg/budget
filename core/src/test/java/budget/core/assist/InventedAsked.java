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

import budget.core.assist.Asked.AskedRule;
import budget.core.assist.Asked.AskedTxn;
import budget.core.assist.Asked.FoundTxn;
import budget.core.assist.Asked.Looked;
import budget.core.assist.Asked.OpenQuestion;
import budget.core.assist.Reviewed.ReviewedRule;
import budget.core.assist.Reviewed.ReviewedTxn;
import budget.core.classify.Category;
import budget.core.classify.CategoryKind;
import budget.core.classify.CategorySpec;
import budget.core.classify.Classification.Source;
import budget.core.classify.Condition;
import budget.core.classify.Field;
import budget.core.classify.Rule;
import budget.core.classify.RuleSpec;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * A small invented question: six categories of which four can be given, two accounts, four rules whose ids
 * are not their numbers, and three transactions; and a review of the same rules. Every text that could give
 * something away holds a digit.
 */
public final class InventedAsked {
    private InventedAsked() {}

    public static final long GROCERIES = 1;
    public static final long DINING = 2;
    public static final long SAVINGS = 3;
    public static final long KIDS = 6;
    /** The ids of the rules numbered 1 to 4. */
    public static final List<Long> RULE_IDS = List.of(11L, 7L, 30L, 4L);
    /** The keys of the transactions numbered 1 to 3; the third's merchant text only repeats its description. */
    public static final List<String> KEYS = List.of("key-of-the-first", "key-of-the-second", "key-of-the-third");
    public static final String NOTE = "a note of the user's own";

    public static final Asked ASKED = new Asked(
            List.of(category(GROCERIES, "Groceries", "Food", CategoryKind.EXPENSE, false),
                    category(DINING, "Dining", "Food", CategoryKind.EXPENSE, false),
                    category(SAVINGS, "Savings", "", CategoryKind.TRANSFER, false),
                    category(4, "Reimbursed", "", CategoryKind.EXCLUDED, false),
                    category(5, "Old hobby", "Fun", CategoryKind.EXPENSE, true),
                    category(KIDS, "Kids 529", "Family", CategoryKind.EXPENSE, false)),
            Map.of("harbor-card", "Harbor Card", "elm-checking", "Elm Checking"),
            List.of(rule(0, true, 12, DINING, "Willow Kettle", text(Field.DESCRIPTION, "contains", "WILLOW KETTLE")),
                    rule(1, true, 3, GROCERIES, null, text(Field.DESCRIPTION, "regex", "^FERN\\s+MARKET"),
                            text(Field.ACCOUNT, "equals", "harbor-card")),
                    rule(2, false, 0, null, "Pine Depot", text(Field.MERCHANT, "equals", "Pine Depot 42")),
                    rule(3, true, 1, KIDS, "Plan 529", text(Field.DESCRIPTION, "contains", "PLAN 529"))),
            List.of(new AskedTxn(KEYS.get(0), LocalDate.parse("2026-03-02"), -123456, "harbor-card",
                            "MOSSY OAK HARDWARE 0042 SPRINGFIELD", "Mossy Oak Hardware"),
                    new AskedTxn(KEYS.get(1), LocalDate.parse("2026-03-03"), 2500, "elm-checking",
                            "ACH REF 99812 BRIAR GYM", ""),
                    new AskedTxn(KEYS.get(2), LocalDate.parse("2026-03-04"), -799, "harbor-card",
                            "TIDE POOL BOOKS", "TIDE POOL BOOKS")));

    /** What the user's answer to the first question of {@link #AGAIN} says, with a number of their own. */
    public static final String ANSWERED = "A gym, 2 visits a week for the kids.";

    /**
     * The same asked again, after one round of looking: a question about the first two transactions and one
     * about the third, each with the user's answer; a look that found 73 transactions, of which two are
     * here, one decided by the second rule and one by hand; and a look that could not be made.
     */
    public static final Asked AGAIN = new Asked(ASKED.categories(), ASKED.accounts(), ASKED.rules(),
            ASKED.transactions(),
            List.of(new OpenQuestion(KEYS.subList(0, 2), "Is the gym for the household?", ANSWERED),
                    new OpenQuestion(KEYS.subList(2, 3), "What does Tide Pool sell?", "Books.")),
            List.of(new Looked(new Look("briar", 12), 73, List.of(
                            new FoundTxn(LocalDate.parse("2026-02-03"), -4500, "elm-checking",
                                    "ACH REF 77120 BRIAR GYM", "Briar Gym 7", Source.RULE, RULE_IDS.get(1), GROCERIES),
                            new FoundTxn(LocalDate.parse("2026-01-03"), -4500, "elm-checking", "BRIAR GYM", "",
                                    Source.MANUAL, null, DINING),
                            new FoundTxn(LocalDate.parse("2025-12-03"), 4500, "harbor-card", "BRIAR GYM REFUND",
                                    "BRIAR GYM REFUND", Source.NONE, null, null)), null),
                    new Looked(new Look("OAK #", 6), 0, List.of(), new Look("OAK #", 6).trouble())),
            Look.ROUNDS - 1);

    /**
     * A review of the same rules against the last twelve months, of whose transactions the newest six are
     * here and two were left out: one decided and named by the first rule, one decided by the second and
     * named by the fourth, one decided by hand, a card payment, money in, and one that nothing decides.
     */
    public static final Reviewed REVIEWED = new Reviewed(ASKED.categories(), ASKED.accounts(),
            List.of(reviewed(0, 2, 2), reviewed(1, 1, 0), reviewed(2, 0, 0), reviewed(3, 0, 1)),
            List.of(reviewed("2026-03-05", -1850, "harbor-card", "WILLOW KETTLE 0312", "", Source.RULE,
                            RULE_IDS.get(0), DINING, RULE_IDS.get(0)),
                    reviewed("2026-03-04", -6120, "harbor-card", "FERN MARKET PLAN 529", "Fern Market 12",
                            Source.RULE, RULE_IDS.get(1), GROCERIES, RULE_IDS.get(3)),
                    reviewed("2026-03-03", -4500, "elm-checking", "BRIAR GYM", "", Source.MANUAL, null, DINING, null),
                    reviewed("2026-03-02", -20000, "elm-checking", "HARBOR CARD PAYMENT 88", "", Source.PAYMENT,
                            null, null, null),
                    reviewed("2026-03-01", 310000, "elm-checking", "PAYROLL 4471", "", Source.MONEY_IN, null, null,
                            null),
                    reviewed("2026-02-27", -799, "harbor-card", "TIDE POOL BOOKS", "TIDE POOL BOOKS", Source.NONE,
                            null, null, null)),
            12, 2, List.of(), Look.ROUNDS);

    private static ReviewedRule reviewed(int at, int decides, int names) {
        return new ReviewedRule(ASKED.rules().get(at).rule(), decides, names);
    }

    private static ReviewedTxn reviewed(String date, long amountCents, String accountId, String description,
            String merchantHint, Source decidedBy, Long ruleId, Long categoryId, Long namedBy) {
        return new ReviewedTxn(new FoundTxn(LocalDate.parse(date), amountCents, accountId, description,
                merchantHint, decidedBy, ruleId, categoryId), namedBy);
    }

    private static Category category(long id, String name, String group, CategoryKind kind, boolean archived) {
        return new Category(id, new CategorySpec(name, group, kind, (int) id), archived);
    }

    private static Condition text(Field field, String operator, String value) {
        return Condition.text(field, operator, value);
    }

    private static AskedRule rule(int at, boolean enabled, int decides, Long categoryId, String merchant,
            Condition... conditions) {
        return new AskedRule(new Rule(RULE_IDS.get(at), at + 1, enabled,
                new RuleSpec(List.of(conditions), categoryId, merchant, NOTE), Instant.EPOCH), decides);
    }
}
