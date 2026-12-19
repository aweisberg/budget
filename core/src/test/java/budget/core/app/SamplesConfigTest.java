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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.app.ConfigApplyService.Applied;
import budget.core.app.ConfigApplyService.Outcome;
import budget.core.app.ConfigPlan.Counts;
import budget.core.budget.Keeps;
import budget.core.budget.MonthRange;
import budget.core.classify.Category;
import budget.core.classify.CategoryKind;
import budget.core.classify.CategorySpec;
import budget.core.classify.Classification;
import budget.core.classify.Condition.TextMatch;
import budget.core.classify.Condition.TextOp;
import budget.core.classify.Field;
import budget.core.classify.Rule;
import budget.core.ingest.Status;
import budget.core.store.Stored;
import budget.core.store.TxnVersion;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The committed samples under the sample rules, with a few budgets and decisions: what is exported from one
 * home and applied to another that imported the same files. Assertions compare counts and exported text made
 * of invented rules, so a failure prints no row.
 */
class SamplesConfigTest {
    @TempDir
    Path home;

    @TempDir
    Path other;

    Pipeline p;
    Pipeline fresh;

    @BeforeEach
    void open() {
        p = SamplesHome.ruled(home);
        fresh = SamplesHome.imported(other);
    }

    @AfterEach
    void close() {
        p.close();
        fresh.close();
    }

    /** The posted transactions of an account, newest first. */
    private List<TxnVersion> posted(String account) {
        return p.current(account).stream().map(Stored::value).filter(t -> t.status() == Status.POSTED).toList();
    }

    /**
     * Over the sample rules the home has: one of them disabled, a category of the user's own, an archived
     * one, a plan of two totals, budgets that keep what is left in each of the three ways, decisions of
     * every sort, two of them exclusions, one beside a category given by hand, and a rule that excludes what
     * a sample rule makes dining out.
     */
    private void author() {
        p.rules.setEnabled(p.rules.all().get(3).id(), false);
        long pets = p.categories.add(new CategorySpec("Pets", "Home", CategoryKind.EXPENSE, 3)).id();
        MonthRange span = p.budgets.span().orElseThrow();
        YearMonth start = span.first().plusMonths(2);
        p.budgets.setBudget(p.category("Groceries"), span.first(), 60000, Keeps.ALWAYS);
        p.budgets.setBudget(p.category("Dining Out"), start, 20000, Keeps.MONTH);
        p.budgets.setBudget(p.category("Dining Out"), start.plusMonths(3), 25000, Keeps.ALWAYS);
        p.budgets.setBudget(p.category("Shopping"), start, 50000, Keeps.ALWAYS);
        p.budgets.endBudget(p.category("Shopping"), span.last().minusMonths(1));
        p.budgets.setBudget(pets, start, 4000, Keeps.YEAR);
        p.budgets.setTotal(start, 400000);
        p.budgets.setTotal(start.plusMonths(12), 450000);

        List<TxnVersion> citi = posted("citi-card");
        List<TxnVersion> bofa = posted("bofa-checking");
        p.decisions.setCategory(citi.get(0).key(), pets);
        p.decisions.setMerchant(citi.get(1).key(), "A name of my own");
        p.decisions.set(citi.get(2).key(), List.of(new DecisionService.Setting.Category(p.category("Clothing")),
                new DecisionService.Setting.Note("a note: with \"quotes\" and a # sign")));
        p.decisions.setHiddenCount(bofa.get(0).key(), 1);
        p.decisions.setNote(bofa.get(1).key(), "set and then cleared");
        p.decisions.setNote(bofa.get(1).key(), null);
        p.decisions.setCategory(bofa.get(2).key(), p.category("Home Care"));
        p.decisions.set(citi.get(3).key(), List.of(new DecisionService.Setting.Category(p.category("Travel")),
                new DecisionService.Setting.Excluded(p.category("Reimbursed"))));
        p.decisions.setExcluded(citi.get(4).key(), p.category("Reimbursed"));
        p.rules.add(Pipeline.rule(p.category("Reimbursed"), null,
                new TextMatch(Field.MERCHANT, TextOp.STARTS_WITH, "Ukejo")));
        p.categories.setArchived(p.category("Clothing"), true);
    }

    /**
     * Each {@code txn_class} row with what it counts under by name, or the card it pays, its merchant, its
     * source, its rule by position, and its own category and its reason.
     */
    private static Map<String, List<Object>> classes(Pipeline p) {
        Map<Long, String> names = new HashMap<>();
        p.categories.all().forEach(c -> names.put(c.id(), c.name()));
        Map<Long, Integer> positions = new HashMap<>();
        p.rules.all().forEach(r -> positions.put(r.id(), r.position()));
        Map<String, List<Object>> out = new TreeMap<>();
        p.classes().forEach((key, c) -> out.put(key, List.of(
                c.payment() ? "pays " + c.paidAccount() : names.getOrDefault(c.countedId(), ""),
                c.merchant(), c.source(),
                c.ruleId() == null ? 0 : positions.get(c.ruleId()),
                names.getOrDefault(c.categoryId(), ""), names.getOrDefault(c.excludedId(), ""))));
        return out;
    }

    /** What changes a transaction for a plan: what it counts under or the card it pays, and the merchant name. */
    private static Map<String, List<Object>> shown(Map<String, List<Object>> classes) {
        Map<String, List<Object>> out = new TreeMap<>();
        classes.forEach((key, c) -> out.put(key, c.subList(0, 2)));
        return out;
    }

    private static long differing(Map<String, List<Object>> a, Map<String, List<Object>> b) {
        return a.entrySet().stream().filter(e -> !e.getValue().equals(b.get(e.getKey()))).count()
                + b.keySet().stream().filter(k -> !a.containsKey(k)).count();
    }

    @Test
    void anExportAppliedToAFreshHomeWithTheSameImportsReproducesEverythingAuthored() {
        author();
        String text = p.export.export();
        byte[] file = text.getBytes(StandardCharsets.UTF_8);
        assertTrue(assertInstanceOf(Outcome.Planned.class, p.config.plan(file, Page.WHOLE)).plan().isEmpty());
        assertEquals(p.classes().keySet(), fresh.classes().keySet());
        assertTrue(differing(classes(p), classes(fresh)) > 100, "the rules and decisions classify many of them");

        ConfigPlan plan = assertInstanceOf(Outcome.Planned.class, fresh.config.plan(file, Page.WHOLE)).plan();
        // Pets is new and Clothing is archived; eleven rules; two totals; six budget rows; seven decisions, the
        // cleared one not.
        assertEquals(List.of(new Counts(1, 1, 0), new Counts(11, 0, 0), new Counts(2, 0, 0), new Counts(6, 0, 0),
                new Counts(7, 0, 0)),
                List.of(Counts.of(plan.categories()), Counts.of(plan.rules()), Counts.of(plan.totals()),
                        Counts.of(plan.budgets()), Counts.of(plan.decisions())));
        assertEquals(List.of(), plan.skipped());
        assertEquals(differing(shown(classes(p)), shown(classes(fresh))), plan.effects().changed());
        assertEquals(plan.effects().changed(), plan.effects().listed().size());

        Applied applied = fresh.config.apply(file);
        assertNotNull(applied.changeId());

        assertEquals(text, fresh.export.export(), "categories, rules, the plan, budgets and decisions, each by name");
        assertEquals(p.budgets.plan(), fresh.budgets.plan());
        assertEquals(p.categories.all().stream().map(Category::spec).toList(),
                fresh.categories.all().stream().map(Category::spec).toList());
        assertEquals(p.rules.all().stream().map(Rule::enabled).toList(),
                fresh.rules.all().stream().map(Rule::enabled).toList());
        assertEquals(p.count("budget"), fresh.count("budget"));
        assertEquals(p.count("txn_class"), fresh.count("txn_class"));
        assertEquals(0, differing(classes(p), classes(fresh)), "txn_class rows that differ");
        // Among them the exclusions: one beside the category given by hand, the others beside a rule's.
        assertEquals(1, classes(fresh).values().stream().filter(c -> c.subList(4, 6).equals(
                List.of("Travel", "Reimbursed"))).count());
        assertTrue(classes(fresh).values().stream().filter(c -> c.subList(4, 6).equals(
                List.of("Dining Out", "Reimbursed"))).count() > 1);
        assertEquals(2 + 11 + 1 + 2 + 6 + 7, fresh.db.read(sql -> fresh.changes.parts(sql, applied.changeId())).size(),
                "one row per change, and one more for the rule that is added disabled");
        assertTrue(assertInstanceOf(Outcome.Planned.class, fresh.config.plan(file, Page.WHOLE)).plan().isEmpty());

        // The classifications are the stored ones, not only what a recompute would give.
        Map<String, Classification> stored = fresh.classes();
        fresh.db.write(sql -> {
            fresh.categorizer.recomputeAll(sql);
            return null;
        });
        assertEquals(stored, fresh.classes());
    }
}
