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

import static budget.core.app.Pipeline.rule;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.Samples;
import budget.core.app.Categorizer.Recompute;
import budget.core.classify.Classification;
import budget.core.classify.Classification.Source;
import budget.core.classify.Condition.RegexMatch;
import budget.core.classify.Condition.TextMatch;
import budget.core.classify.Condition.TextOp;
import budget.core.classify.Field;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The committed samples through import and classification. Messages carry counts only, never rows. */
class SamplesClassifyTest {
    @TempDir
    Path home;

    Pipeline p;

    @AfterEach
    void close() {
        p.close();
    }

    private Set<String> currentKeys() {
        return p.db.read(sql -> new HashSet<>(sql.query("SELECT key FROM txn_current", r -> r.str("key"))));
    }

    private long cardPayments() {
        return p.classes().values().stream().filter(Classification::payment).count();
    }

    private long byRule(long ruleId) {
        return p.classes().values().stream().filter(c -> c.source() == Source.RULE && c.ruleId() == ruleId).count();
    }

    @Test
    void importsWithdrawalAndRuleChangesKeepOneRowPerCurrentTransaction() {
        p = SamplesHome.started(home);
        long shopping = p.rules.add(rule(p.category("Shopping"), "Edanoc",
                new TextMatch(Field.MERCHANT, TextOp.CONTAINS, "edanoc"))).rule().id();
        // The card payments are told without a rule, and this one that matches them decides none of them.
        long payments = p.rules.add(rule(p.category("Account Transfers"), null,
                new TextMatch(Field.DESCRIPTION, TextOp.STARTS_WITH, "AUTOPAY "))).rule().id();

        p.upload("2026-12-01T10:00:00Z", Samples.bytes("citi-card-csv/1-early.csv"), "early.csv");
        Set<String> early = currentKeys();
        assertEquals(early, p.classes().keySet());
        assertEquals(List.of(687L, 115L, 8L, 0L),
                List.of((long) early.size(), byRule(shopping), cardPayments(), byRule(payments)));

        p.upload("2026-12-01T11:00:00Z", Samples.bytes("citi-card-csv/1-late.csv"), "late.csv");
        Set<String> both = currentKeys();
        assertEquals(both, p.classes().keySet());
        assertTrue(both.containsAll(early));
        assertEquals(List.of(1034L, 140L, 12L, 0L),
                List.of((long) both.size(), byRule(shopping), cardPayments(), byRule(payments)));

        Map<String, Classification> before = p.classes();
        long groceries = p.rules.add(rule(p.category("Groceries"), "Ezageh Hunaza",
                new RegexMatch(Field.MERCHANT, "^ezageh\\s+hunaza\\b"))).rule().id();
        assertEquals(both, p.classes().keySet());
        assertEquals(List.of(42L, 140L, 12L), List.of(byRule(groceries), byRule(shopping), cardPayments()));
        Set<String> changed = p.classes().entrySet().stream()
                .filter(e -> !e.getValue().equals(before.get(e.getKey()))).map(Map.Entry::getKey)
                .collect(Collectors.toSet());
        assertEquals(42, changed.size());

        Map<String, Classification> full = p.classes();
        p.db.write(sql -> sql.update("DELETE FROM txn_class"));
        assertEquals(new Recompute(1034, 0), p.db.write(p.categorizer::recomputeAll));
        assertEquals(full, p.classes());

        p.ingest.withdraw(2);
        assertEquals(early, currentKeys());
        assertEquals(early, p.classes().keySet());
        assertEquals(early.stream().collect(Collectors.toMap(k -> k, full::get)), p.classes());
    }

    @Test
    void theSampleRulesCategoriseAReasonableShare() {
        p = SamplesHome.ruled(home);
        Map<Long, String> names = p.categories.all().stream().collect(Collectors.toMap(c -> c.id(), c -> c.name()));
        Map<Long, Integer> positions = p.rules.all().stream().collect(Collectors.toMap(r -> r.id(), r -> r.position()));
        Map<String, Integer> byCategory = new TreeMap<>();
        Map<Source, Integer> bySource = new TreeMap<>();
        Map<Integer, Integer> byRulePosition = new TreeMap<>();
        for (Classification c : p.classes().values()) {
            byCategory.merge(c.payment() ? "a card payment" : c.moneyIn() ? "money in"
                    : c.categoryId() == null ? "none" : names.get(c.categoryId()), 1, Integer::sum);
            bySource.merge(c.source(), 1, Integer::sum);
            if (c.ruleId() != null) {
                byRulePosition.merge(positions.get(c.ruleId()), 1, Integer::sum);
            }
        }
        assertEquals(currentKeys(), p.classes().keySet());
        assertEquals(2849, p.classes().size());
        Map<Source, Long> named = p.classes().values().stream().filter(c -> c.merchant().equals("Safojekiles"))
                .collect(Collectors.groupingBy(Classification::source, Collectors.counting()));
        assertEquals(Map.of(Source.PAYMENT, 86, Source.RULE, 731, Source.MONEY_IN, 8, Source.NONE, 2024), bySource);
        // The rule for checking's autopay debits still decides the ten that no card side pairs with.
        assertEquals(Map.of("a card payment", 86, "Account Transfers", 47, "Dining Out", 162,
                "Groceries", 190, "Shopping", 330, "Subscriptions", 2, "money in", 8, "none", 2024), byCategory);
        assertEquals(Map.of(1, 2, 2, 49, 3, 86, 4, 330, 5, 104, 6, 16, 7, 12, 8, 43, 9, 37, 10, 162),
                byRulePosition);
        assertEquals(Map.of(Source.RULE, 12L, Source.NONE, 49L), named, "named by one rule, categorised by another");
        assertEquals(0, p.classes().values().stream().filter(c -> c.merchant().isBlank()).count());
    }
}
