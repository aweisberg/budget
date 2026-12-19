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
import budget.core.assist.Material.CategoryLine;
import budget.core.assist.Material.ConditionLine;
import budget.core.assist.Material.FoundLine;
import budget.core.assist.Material.LookedLine;
import budget.core.assist.Material.RuleLine;
import budget.core.classify.Category;
import budget.core.classify.CategoryKind;
import budget.core.classify.Condition;
import budget.core.classify.Field;
import budget.core.classify.Mask;
import budget.core.classify.Rule;
import budget.core.model.Money;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.stream.IntStream;

/**
 * Makes the lines both materials have from what the core holds (06 §6): a statement text, a condition's
 * value and a rule's merchant name through the mask, a category and an account by name, a rule by its
 * number, an amount as the screens write one. A rule's category goes whole, as the list of categories gives
 * it: an answer has to name one of those.
 */
final class Masked {
    private final List<Category> categories;
    private final Map<String, String> accounts;
    private final List<Rule> rules;

    /** {@code rules} in the order they are numbered, from 1. */
    Masked(List<Category> categories, Map<String, String> accounts, List<Rule> rules) {
        this.categories = categories;
        this.accounts = accounts;
        this.rules = rules;
    }

    /** The categories an answer may give: not archived, and not a reason for exclusion. */
    static List<Category> offered(List<Category> categories) {
        return categories.stream().filter(c -> !c.archived() && c.kind() != CategoryKind.EXCLUDED).toList();
    }

    List<CategoryLine> offered() {
        return offered(categories).stream().map(c -> new CategoryLine(c.name(), c.group(), c.kind())).toList();
    }

    /** {@code names} is null where it is not said how many transactions the rule names. */
    RuleLine rule(Rule r, int decides, Integer names) {
        return new RuleLine(number(r.id()).orElseThrow(), r.spec().conditions().stream().map(this::line).toList(),
                r.spec().categoryId() == null ? null : categoryName(r.spec().categoryId()),
                r.spec().merchantName() == null ? null : Mask.of(r.spec().merchantName()), r.enabled(), decides,
                names);
    }

    /** A condition as it is sent: one on the account names it, since an id is the core's own. */
    private ConditionLine line(Condition c) {
        String value = c.value();
        return new ConditionLine(c.field().tag(), c.operator(),
                Mask.of(c.field() == Field.ACCOUNT ? accounts.getOrDefault(value, value) : value));
    }

    /** The number of the rule of that id, if it is one of those sent. */
    OptionalInt number(Long ruleId) {
        return IntStream.range(0, rules.size()).filter(i -> Long.valueOf(rules.get(i).id()).equals(ruleId))
                .map(i -> i + 1).findFirst();
    }

    /** A rule as a transaction's line names it: by its number, or as a rule that was not sent. */
    String ruleWord(Long ruleId) {
        OptionalInt n = number(ruleId);
        return n.isPresent() ? "rule " + n.getAsInt() : "a rule";
    }

    String account(String accountId) {
        return accounts.getOrDefault(accountId, "");
    }

    /** The source's merchant text masked, null where it gives none or only repeats the description. */
    static String merchantText(String description, String merchantHint) {
        return merchantHint.isBlank() || merchantHint.equals(description) ? null : Mask.of(merchantHint);
    }

    /** A transaction with what decides it, as it is sent: masked, and decided by a rule's number, not its id. */
    FoundLine found(FoundTxn t) {
        String decided = switch (t.decidedBy()) {
            case RULE -> ruleWord(t.ruleId());
            case MANUAL -> "by hand";
            case PAYMENT -> "card payment";
            case MONEY_IN -> "money in";
            case NONE -> "nothing";
        };
        return new FoundLine(t.date(), Money.shown(t.amountCents()), account(t.accountId()),
                Mask.of(t.description()), merchantText(t.description(), t.merchantHint()), decided,
                t.categoryId() == null ? null : categoryName(t.categoryId()));
    }

    List<LookedLine> looked(List<Looked> looked) {
        return looked.stream().map(l -> new LookedLine(l.look().text(), l.look().months(), l.inAll(),
                l.found().stream().map(this::found).toList(), l.trouble())).toList();
    }

    private String categoryName(long id) {
        return categories.stream().filter(c -> c.id() == id).map(Category::name).findFirst().orElse("");
    }
}
