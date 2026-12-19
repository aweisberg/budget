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

import budget.core.app.ConfigDocument.BudgetEntry;
import budget.core.app.ConfigDocument.CategoryEntry;
import budget.core.app.ConfigDocument.DecisionEntry;
import budget.core.app.ConfigPlan.BudgetChange;
import budget.core.app.ConfigPlan.CategoryChange;
import budget.core.app.ConfigPlan.DecisionChange;
import budget.core.app.ConfigPlan.Effect;
import budget.core.app.ConfigPlan.Effects;
import budget.core.app.ConfigPlan.RuleChange;
import budget.core.app.ConfigPlan.TotalChange;
import budget.core.app.ConfigYaml.Problem;
import budget.core.budget.BudgetCalculator;
import budget.core.budget.BudgetRow;
import budget.core.budget.PlanTotal;
import budget.core.classify.CardPayments;
import budget.core.classify.Category;
import budget.core.classify.CategoryKind;
import budget.core.classify.Classification;
import budget.core.classify.Classifier;
import budget.core.classify.Manual;
import budget.core.classify.MerchantNormalizer;
import budget.core.classify.Reasons;
import budget.core.classify.Rule;
import budget.core.classify.RuleEngine;
import budget.core.classify.RuleSpec;
import budget.core.classify.TxnFacts;
import budget.core.store.OverrideVersion;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Works out what applying a file would change (04 §4). Pure: the file and what the database holds in, the plan
 * out, so the same call says what would happen and what then does.
 *
 * <p>What a file means. For categories, rules and budgets it is the whole of what is authored:
 * <ul>
 * <li>A category is the saved one of its name, ignoring case. A name that is new, with the group, kind and
 * order of exactly one saved category whose name the file no longer has, is that category renamed. A saved
 * category the file leaves out is archived, never deleted; one that is archived already is left as it is.
 * <li>The rules become the file's list in its order; see {@link RuleDiff}.
 * <li>A budget row of the file is set. For an expense category the file gives rows, the saved rows it does
 * not give are removed. For one it gives none (also a category it leaves out), past months keep their numbers:
 * the budget is ended from the current month if it runs then, and only rows that start later are removed. The
 * rows of a category that is not an expense category are ignored, as everywhere.
 * </ul>
 * For decisions the file adds: a transaction it lists gets what it says, and no other is touched. One listed
 * whose transaction is not in the ledger now, or is pending, is passed over. A category of kind
 * {@code excluded} is a reason wherever it is given ({@link Reasons}), by the kinds the file gives: so a
 * decision that names one as its category excludes for it.
 */
final class ConfigPlanner {
    private final MerchantNormalizer normalizer;
    private final BudgetCalculator calculator = new BudgetCalculator();

    ConfigPlanner(MerchantNormalizer normalizer) {
        this.normalizer = normalizer;
    }

    /**
     * A current transaction: whether it takes a decision, how many copies it has, whether any of them shows,
     * what it is classified as now, and how the pairing of card payments sees it now (03 §5.1).
     */
    record Txn(String key, boolean posted, int count, boolean shows, LocalDate date, long amountCents,
            String statementText, TxnFacts facts, Classification classified, CardPayments.Txn pairing) {}

    /**
     * What the database holds. {@code txns} are the current transactions, newest first; {@code accountNames}
     * are the accounts' names by id; {@code month} is the current month.
     */
    record Current(Authored authored, List<Txn> txns, Map<String, String> accountNames, YearMonth month) {}

    sealed interface Result {
        record Planned(ConfigPlan plan) implements Result {}

        record Refused(List<Problem> problems) implements Result {}
    }

    Result plan(ConfigDocument file, Current now, Page page) {
        return new Planning(file, now).plan(page);
    }

    /**
     * The first of the file's categories that would take a name another category still has, when the changes
     * are made in order as the store makes them: one category at a time, refusing a name that is taken. Two
     * categories given each other's names are such, and so is a chain of renames that passes through a name
     * before its holder has left it.
     *
     * <p>A category is the saved one of its name, so what {@link #plan} works out renames a category only to
     * a name that no saved category has, and a file whose names change places is planned as those categories
     * keeping their names and taking each other's group, kind and order. This check is what keeps apply from
     * ever being refused for a name, whatever becomes of that rule.
     */
    static Optional<CategoryEntry> takesAHeldName(List<Category> saved, List<CategoryChange> changes) {
        Map<String, Long> holders = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        saved.forEach(c -> holders.put(c.name(), c.id()));
        long added = 0;
        for (CategoryChange change : changes) {
            switch (change) {
                case CategoryChange.Add add -> {
                    if (holders.putIfAbsent(add.entry().name(), --added) != null) {
                        return Optional.of(add.entry());
                    }
                }
                case CategoryChange.Alter alter -> {
                    Long holder = holders.get(alter.after().name());
                    if (holder != null && holder != alter.before().id()) {
                        return Optional.of(alter.after());
                    }
                    holders.remove(alter.before().name());
                    holders.put(alter.after().name(), alter.before().id());
                }
                case CategoryChange.Archive _ -> { }
            }
        }
        return Optional.empty();
    }

    /**
     * What one decision comes to: what it gives as {@link Reasons#read} reads it, with the id made up for a
     * category the file adds, its note, its hidden copies and the months it is spread over.
     */
    private record Decided(Manual gives, String note, int hiddenCount, Integer spreadMonths) {
        static final Decided NOTHING = new Decided(Manual.NONE, null, 0, null);

        /** The decision in force, {@code null} for none. */
        static Decided of(OverrideVersion was, Reasons reasons) {
            return was == null ? NOTHING
                    : new Decided(reasons.read(was.categoryId(), was.excludedId(), was.merchant()), was.note(),
                            was.hiddenCount(), was.spreadMonths());
        }
    }

    private final class Planning {
        private final ConfigDocument file;
        private final Current now;
        private final Map<Long, Category> saved;
        /** The id of each of the file's categories by name, ignoring case; below zero for one the file adds. */
        private final Map<String, Long> ids = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        /** The saved categories the file has, by id, as the file has them. */
        private final Map<Long, CategoryEntry> kept = new HashMap<>();
        private final List<Problem> problems = new ArrayList<>();
        /** The categories that exclude once the file is applied; set when the categories are planned. */
        private Reasons reasons;

        Planning(ConfigDocument file, Current now) {
            this.file = file;
            this.now = now;
            this.saved = now.authored().byId();
        }

        Result plan(Page page) {
            List<CategoryChange> categories = categories();
            reasons = reasons();
            takesAHeldName(now.authored().categories(), categories).ifPresent(e -> problems.add(new Problem(
                    "categories[" + file.categories().indexOf(e) + "].name", "The name “" + e.name() + "” is "
                    + "still another category's when this one would take it. Rename in two steps: apply a file "
                    + "that gives the other category a name not in use, and then this one.")));
            List<RuleDiff.Want> wanted = file.rules().stream().map(r -> new RuleDiff.Want(new RuleSpec(
                    r.conditions(), id(r.category()), r.merchantName(), r.note()), r.enabled())).toList();
            RuleDiff.Result rules = RuleDiff.of(now.authored().rules(), wanted);
            List<TotalChange> totals = totals();
            List<BudgetChange> budgets = budgets();
            List<DecisionChange> decisions = new ArrayList<>();
            List<String> skipped = new ArrayList<>();
            Map<String, Decided> decided = decisions(decisions, skipped);
            if (!problems.isEmpty()) {
                return new Result.Refused(problems);
            }
            return new Result.Planned(new ConfigPlan(categories, changes(rules), totals, budgets, decisions, skipped,
                    effects(rules, wanted, decided, page)));
        }

        private Long id(String category) {
            return category == null ? null : Objects.requireNonNull(ids.get(category), "a category of the file");
        }

        /** The additions and changes in the file's order, then what the file leaves out. */
        private List<CategoryChange> categories() {
            Map<String, Category> byName = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            now.authored().categories().forEach(c -> byName.put(c.name(), c));
            List<CategoryEntry> fresh = file.categories().stream().filter(e -> !byName.containsKey(e.name())).toList();
            Set<String> inFile = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            file.categories().forEach(e -> inFile.add(e.name()));
            List<Category> gone = now.authored().categories().stream().filter(c -> !inFile.contains(c.name())).toList();

            List<CategoryChange> changes = new ArrayList<>();
            int added = 0;
            for (CategoryEntry e : file.categories()) {
                Category was = byName.get(e.name());
                if (was == null) {
                    List<Category> alike = gone.stream().filter(c -> alike(e, c)).toList();
                    boolean renamed = alike.size() == 1
                            && fresh.stream().filter(f -> alike(f, alike.getFirst())).count() == 1;
                    was = renamed ? alike.getFirst() : null;
                }
                if (was == null) {
                    ids.put(e.name(), (long) -++added);
                    changes.add(new CategoryChange.Add(e));
                } else {
                    ids.put(e.name(), was.id());
                    kept.put(was.id(), e);
                    if (!was.spec().equals(e.spec()) || was.archived() != e.archived()) {
                        changes.add(new CategoryChange.Alter(was, e));
                    }
                }
            }
            now.authored().categories().stream().filter(c -> !kept.containsKey(c.id()) && !c.archived())
                    .forEach(c -> changes.add(new CategoryChange.Archive(c)));
            return changes;
        }

        /** The file's categories of kind excluded, and the saved ones of that kind that the file leaves out. */
        private Reasons reasons() {
            Set<Long> excluding = new HashSet<>();
            saved.values().stream().filter(c -> !kept.containsKey(c.id()) && c.kind() == CategoryKind.EXCLUDED)
                    .forEach(c -> excluding.add(c.id()));
            file.categories().stream().filter(e -> e.spec().kind() == CategoryKind.EXCLUDED)
                    .forEach(e -> excluding.add(id(e.name())));
            return new Reasons(excluding);
        }

        private static boolean alike(CategoryEntry e, Category c) {
            return e.spec().group().equals(c.group()) && e.spec().kind() == c.kind()
                    && e.spec().sortOrder() == c.sortOrder();
        }

        /** The additions and changes in the file's order, then the totals the file leaves out. */
        private List<TotalChange> totals() {
            Map<YearMonth, PlanTotal> have = new TreeMap<>();
            now.authored().plan().totals().forEach(t -> have.put(t.startMonth(), t));
            List<TotalChange> changes = new ArrayList<>();
            for (PlanTotal total : file.plan()) {
                PlanTotal was = have.remove(total.startMonth());
                if (was == null) {
                    changes.add(new TotalChange.Add(total));
                } else if (!was.equals(total)) {
                    changes.add(new TotalChange.Alter(was, total));
                }
            }
            have.values().forEach(t -> changes.add(new TotalChange.Remove(t)));
            return changes;
        }

        private List<BudgetChange> budgets() {
            List<BudgetChange> changes = new ArrayList<>();
            Map<Long, Map<YearMonth, BudgetRow>> have = new LinkedHashMap<>();
            now.authored().budgets().forEach(
                    b -> have.computeIfAbsent(b.categoryId(), id -> new TreeMap<>()).put(b.startMonth(), b));
            Map<Long, Set<YearMonth>> given = new HashMap<>();
            for (BudgetEntry e : file.budgets()) {
                long id = id(e.category());
                given.computeIfAbsent(id, k -> new HashSet<>()).add(e.startMonth());
                BudgetRow was = have.getOrDefault(id, Map.of()).get(e.startMonth());
                if (was == null) {
                    changes.add(new BudgetChange.Add(e));
                } else if (!Objects.equals(was.amountCents(), e.amountCents()) || was.keeps() != e.keeps()) {
                    changes.add(new BudgetChange.Alter(was, e));
                }
            }
            for (Map.Entry<Long, Map<YearMonth, BudgetRow>> rows : have.entrySet()) {
                long id = rows.getKey();
                CategoryEntry entry = kept.get(id);
                String name = entry != null ? entry.name() : saved.get(id).name();
                CategoryKind kind = entry != null ? entry.spec().kind() : saved.get(id).kind();
                Set<YearMonth> months = given.getOrDefault(id, Set.of());
                List<BudgetRow> stay = new ArrayList<>();
                for (BudgetRow row : rows.getValue().values()) {
                    boolean leftOut = kind == CategoryKind.EXPENSE && !months.contains(row.startMonth());
                    if (leftOut && (!months.isEmpty() || row.startMonth().isAfter(now.month()))) {
                        changes.add(new BudgetChange.Remove(name, row));
                    } else {
                        stay.add(row);
                    }
                }
                if (kind == CategoryKind.EXPENSE && months.isEmpty()
                        && calculator.inForce(stay, now.month()).isPresent()) {
                    changes.add(new BudgetChange.End(name, now.month()));
                }
            }
            return changes;
        }

        private List<RuleChange> changes(RuleDiff.Result rules) {
            List<RuleChange> changes = new ArrayList<>();
            for (int j = 0; j < file.rules().size(); j++) {
                RuleDiff.Place place = rules.places().get(j);
                switch (place.kind()) {
                    case KEEP -> { }
                    case MOVE -> changes.add(new RuleChange.Move(place.rule(), j + 1));
                    case ALTER -> changes.add(new RuleChange.Alter(place.rule(), j + 1, file.rules().get(j)));
                    case ADD -> changes.add(new RuleChange.Add(j + 1, file.rules().get(j)));
                }
            }
            rules.removed().forEach(r -> changes.add(new RuleChange.Remove(r)));
            return changes;
        }

        /** The decision in force as it is read now, by the kinds that are saved. */
        private DecisionEntry entry(OverrideVersion was) {
            return Authored.entry(was, saved, now.authored().reasons());
        }

        /** Fills in the changes and the keys passed over, and returns what each changed transaction comes to. */
        private Map<String, Decided> decisions(List<DecisionChange> changes, List<String> skipped) {
            Map<String, OverrideVersion> inForce = new HashMap<>();
            now.authored().decisions().forEach(o -> inForce.put(o.txnKey(), o));
            Map<String, Txn> txns = new HashMap<>();
            now.txns().forEach(t -> txns.put(t.key(), t));
            Map<Long, String> names = new HashMap<>();
            file.categories().forEach(c -> names.put(id(c.name()), c.name()));
            Map<String, Decided> decided = new HashMap<>();
            for (int i = 0; i < file.decisions().size(); i++) {
                DecisionEntry given = file.decisions().get(i);
                OverrideVersion was = inForce.get(given.txnKey());
                Decided before = Decided.of(was, reasons);
                Decided after = new Decided(reasons.read(id(given.category()), id(given.excluded()), given.merchant()),
                        given.note(), given.hiddenCount(), given.spreadMonths());
                if (after.equals(before)) {
                    continue;
                }
                // As it is read: a reason that the file gives as the category is written as the reason.
                DecisionEntry e = new DecisionEntry(given.txnKey(), names.get(after.gives().categoryId()),
                        names.get(after.gives().excludedId()), given.merchant(), given.note(), given.hiddenCount(),
                        given.spreadMonths());
                Txn txn = txns.get(e.txnKey());
                if (txn == null || !txn.posted()) {
                    skipped.add(e.txnKey());
                    continue;
                }
                if (e.hiddenCount() > txn.count()) {
                    problems.add(new Problem("decisions[" + i + "].hidden",
                            DecisionService.Setting.HiddenCount.refusal(txn.count())));
                    continue;
                }
                decided.put(e.txnKey(), after);
                changes.add(before.equals(Decided.NOTHING) ? new DecisionChange.Add(e)
                        : e.decidesNothing() ? new DecisionChange.Clear(entry(was))
                        : new DecisionChange.Alter(entry(was), e));
            }
            return decided;
        }

        /**
         * Classifies every current transaction as it would be under the file's rules and decisions, with the
         * card payments paired again under those decisions, and compares with what it is now. A category the
         * file adds has no id yet and goes by the one made up for it.
         */
        private Effects effects(RuleDiff.Result diff, List<RuleDiff.Want> wanted, Map<String, Decided> decided,
                Page page) {
            List<Rule> rules = new ArrayList<>();
            for (int j = 0; j < wanted.size(); j++) {
                Rule was = diff.places().get(j).rule();
                rules.add(new Rule(was == null ? -1 - j : was.id(), j + 1, wanted.get(j).enabled(),
                        wanted.get(j).spec(), was == null ? Instant.EPOCH : was.createdAt()));
            }
            RuleEngine engine = new RuleEngine(rules, reasons);
            Classifier classifier = new Classifier(engine, normalizer);
            Map<String, Decided> decisions = new HashMap<>();
            now.authored().decisions().forEach(o -> decisions.put(o.txnKey(), Decided.of(o, reasons)));
            decisions.putAll(decided);
            Map<String, CardPayments.Payment> payments = CardPayments.among(now.txns().stream().map(t -> {
                Decided manual = decisions.getOrDefault(t.key(), Decided.NOTHING);
                CardPayments.Txn p = t.pairing();
                return new CardPayments.Txn(p.key(), p.accountId(), p.accountType(), p.status(), p.date(),
                        p.amountCents(), Math.max(t.count() - manual.hiddenCount(), 0), p.byFormat(),
                        manual.gives().decides());
            }).toList());
            Map<Long, String> names = new HashMap<>();
            saved.values().forEach(c -> names.put(c.id(), c.name()));
            file.categories().forEach(e -> names.put(id(e.name()), e.name()));

            int changed = 0;
            int categoryChanges = 0;
            int merchantChanges = 0;
            List<Effect> effects = new ArrayList<>();
            for (Txn t : now.txns()) {
                if (!t.shows()) {
                    continue;
                }
                Decided manual = decisions.getOrDefault(t.key(), Decided.NOTHING);
                CardPayments.Payment payment = payments.get(t.key());
                Classification then = classifier.classify(t.facts(), t.pairing().accountType(),
                        engine.match(t.facts()), manual.gives(), payment == null ? null : payment.paidAccount());
                boolean category = !Objects.equals(t.classified().countedId(), then.countedId())
                        || !Objects.equals(t.classified().paidAccount(), then.paidAccount());
                boolean merchant = !t.classified().merchant().equals(then.merchant());
                if (!category && !merchant) {
                    continue;
                }
                changed++;
                categoryChanges += category ? 1 : 0;
                merchantChanges += merchant ? 1 : 0;
                Long was0 = t.classified().countedId();
                effects.add(new Effect(t.key(), t.date(), t.amountCents(), t.statementText(),
                        was0 == null ? null : saved.get(was0).name(),
                        then.countedId() == null ? null : names.get(then.countedId()),
                        t.classified().merchant(), then.merchant(), paid(t, t.classified()), paid(t, then),
                        t.classified().moneyIn(), then.moneyIn()));
            }
            return new Effects(changed, categoryChanges, merchantChanges, page.of(effects));
        }

        /** The card {@code t} pays as {@code c} classifies it, null where that is no card payment. */
        private PaidCard paid(Txn t, Classification c) {
            return !c.payment() ? null : new PaidCard(c.paidAccount(), now.accountNames().get(c.paidAccount()),
                    c.paidAccount().equals(t.pairing().accountId()));
        }
    }
}
