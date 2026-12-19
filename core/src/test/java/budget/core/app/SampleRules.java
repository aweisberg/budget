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

import budget.core.classify.Category;
import budget.core.classify.Condition;
import budget.core.classify.Condition.RegexMatch;
import budget.core.classify.Condition.TextMatch;
import budget.core.classify.Condition.TextOp;
import budget.core.classify.Field;
import budget.core.classify.RuleSpec;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * A handful of invented rules that fit the scrubbed samples, over the default categories. They name the
 * accounts {@code bofa-checking}, {@code citi-card} and {@code apple-card}. Between them they use every field
 * and every operator. The one for Safojekiles sets only a merchant name, so the category of what it names is
 * left to the others: the Apple Card rows among them are groceries by the list of the Apple Card's grocers.
 * The one for Ukejo's pay makes it a transfer, which counts for nothing: left to the broad rule it would be a
 * refund of dining out. The three for Ukejo overlap: the broad one is added first, so the two narrow ones are
 * tested before it. The one for Subscriptions is of two small charges on the Apple Card.
 */
public final class SampleRules {
    private SampleRules() {}

    /** In the order to add them: each new rule is tested before the ones added earlier. */
    public static List<RuleSpec> specs(Function<String, Long> categoryId) {
        return List.of(
                rule(categoryId.apply("Dining Out"), null,
                        text(Field.MERCHANT, TextOp.STARTS_WITH, "Ukejo")),
                rule(categoryId.apply("Account Transfers"), "Ukejo Payroll",
                        text(Field.MERCHANT, TextOp.EQUALS, "UKEJO ISO.")),
                rule(categoryId.apply("Account Transfers"), null,
                        new RegexMatch(Field.MERCHANT, "^(payment|ach deposit)")),
                rule(categoryId.apply("Account Transfers"), "Citi autopay",
                        text(Field.DESCRIPTION, TextOp.STARTS_WITH, "AUTOPAY "),
                        text(Field.ACCOUNT, TextOp.EQUALS, "citi-card")),
                rule(categoryId.apply("Account Transfers"), null,
                        text(Field.MERCHANT, TextOp.ENDS_WITH, " AUTOPAY"),
                        text(Field.ACCOUNT, TextOp.EQUALS, "bofa-checking")),
                rule(categoryId.apply("Groceries"), "Ezageh Hunaza",
                        new RegexMatch(Field.MERCHANT, "^ezageh\\s+hunaza\\b")),
                rule(categoryId.apply("Shopping"), "Edanoc",
                        text(Field.MERCHANT, TextOp.CONTAINS, "edanoc")),
                rule(categoryId.apply("Groceries"), null,
                        new RegexMatch(Field.MERCHANT, "^(ugudejof|hosipafob|safojekiles|vocitine|etezud|faditim"
                                + "|resikaj|vehek|ak \\*nijopudo|isutez|abe okitu|raj otopo|coda ined|oneku ugehigu"
                                + "|lah\\.)"),
                        text(Field.ACCOUNT, TextOp.EQUALS, "apple-card")),
                rule(null, "Safojekiles",
                        text(Field.DESCRIPTION, TextOp.CONTAINS, "SAFOJEKILES")),
                rule(categoryId.apply("Subscriptions"), null,
                        text(Field.DESCRIPTION, TextOp.CONTAINS, "RICA SUNAGASEV")));
    }

    /** Adds the rules; the default categories must be there. */
    public static void install(CategoryService categories, RuleService rules) {
        Map<String, Long> ids = categories.all().stream().collect(Collectors.toMap(Category::name, Category::id));
        specs(name -> {
            Long id = ids.get(name);
            if (id == null) {
                throw new IllegalStateException("no category " + name);
            }
            return id;
        }).forEach(rules::add);
    }

    private static RuleSpec rule(Long categoryId, String merchantName, Condition... conditions) {
        return new RuleSpec(List.of(conditions), categoryId, merchantName, null);
    }

    private static Condition text(Field field, TextOp op, String value) {
        return new TextMatch(field, op, value);
    }
}
