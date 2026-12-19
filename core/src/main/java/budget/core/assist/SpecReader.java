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

import budget.core.assist.Material.ConditionLine;
import budget.core.classify.Category;
import budget.core.classify.Condition;
import budget.core.classify.Field;
import budget.core.classify.InvalidRule;
import budget.core.classify.Mask;
import budget.core.classify.Rule;
import budget.core.classify.RuleSpec;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import tools.jackson.databind.JsonNode;

/**
 * Reads a rule that an answer gives into what a rule holds: its category by name among those offered, a
 * condition on the account by the account's name, and nothing that would save the mask's mark (03 §7.1).
 */
final class SpecReader {
    private final Map<String, Category> offered = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    private final Map<String, String> accountIds = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

    /** {@code accounts} are the accounts' names by id. */
    SpecReader(List<Category> offered, Map<String, String> accounts) {
        offered.forEach(c -> this.offered.put(c.name(), c));
        accounts.forEach((id, name) -> accountIds.put(name, id));
    }

    /** A rule as the answer said it; {@code category} and {@code merchant} are empty where it gave none. */
    record Said(List<ConditionLine> conditions, String category, String merchant) {
        Said {
            conditions = List.copyOf(conditions);
        }

        String categoryOrNull() {
            return category.isEmpty() ? null : category;
        }

        String merchantOrNull() {
            return merchant.isEmpty() ? null : merchant;
        }
    }

    static Said said(JsonNode rule) {
        List<ConditionLine> conditions = new ArrayList<>();
        rule.path("conditions").forEach(c -> conditions.add(
                new ConditionLine(text(c, "field"), text(c, "op"), c.path("value").asString(""))));
        return new Said(conditions, text(rule, "category"), text(rule, "merchant"));
    }

    static String text(JsonNode node, String name) {
        JsonNode member = node.path(name);
        return member.isString() ? member.stringValue().strip() : "";
    }

    static Integer number(JsonNode node, String name) {
        return number(node.path(name));
    }

    static Integer number(JsonNode member) {
        return member.isIntegralNumber() && member.canConvertToInt() ? Integer.valueOf(member.intValue()) : null;
    }

    /**
     * The rule a line says, without a note. A merchant name with the mark can only be the name of one of
     * {@code ownNames}, the rules the line takes the place of, as that was sent, and is read as that rule's
     * own; any other would be saved with the mark where digits belong.
     *
     * @throws InvalidRule when the rule form would refuse it or could not open it, a condition holds the
     *     mark, or it names a category that is not offered or an account there is not
     */
    RuleSpec spec(Said said, List<Rule> ownNames) {
        if (said.conditions().size() > RuleSpec.FORM_CONDITIONS) {
            throw new InvalidRule("A rule has at most " + RuleSpec.FORM_CONDITIONS + " conditions.");
        }
        List<Condition> conditions = new ArrayList<>();
        for (ConditionLine c : said.conditions()) {
            conditions.add(condition(c));
        }
        return new RuleSpec(conditions, said.category().isEmpty() ? null : given(said.category()).id(),
                named(said.merchant(), ownNames), null);
    }

    private static String named(String merchant, List<Rule> ownNames) {
        if (!Mask.holdsMark(merchant)) {
            return merchant;
        }
        return ownNames.stream().map(r -> r.spec().merchantName())
                .filter(own -> own != null && Mask.of(own).equals(merchant)).findFirst()
                .orElseThrow(() -> new InvalidRule("A merchant name cannot hold " + Mask.DIGITS
                        + ": it stands for digits that were masked. Only a rule put in place of another"
                        + " may give that rule's name as it was shown."));
    }

    /** The condition a line says, as a rule holds it: one on the account by the account's id. */
    private Condition condition(ConditionLine c) {
        if (Mask.holdsMark(c.value())) {
            throw new InvalidRule("A condition cannot hold " + Mask.DIGITS
                    + ": it stands for digits that were masked, and matches nothing.");
        }
        Field field = Field.parse(c.field());
        if (field != Field.ACCOUNT) {
            return Condition.text(field, c.op(), c.value());
        }
        String id = accountIds.get(c.value().strip());
        if (id == null) {
            throw new InvalidRule("There is no account “" + c.value().strip() + "”.");
        }
        return Condition.text(field, c.op(), id);
    }

    /** The category of that name, which a suggestion may give. */
    Category given(String name) {
        Category c = offered.get(name);
        if (c == null) {
            throw new InvalidRule(name.isEmpty() ? "A transaction that is categorised once is given a category."
                    : "“" + name + "” is not a category that can be given.");
        }
        return c;
    }
}
