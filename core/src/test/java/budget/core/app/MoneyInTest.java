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

import budget.core.app.BrowseService.TxnQuery;
import budget.core.app.BrowseService.TxnTotals;
import budget.core.budget.MonthView;
import budget.core.budget.Period;
import budget.core.classify.Classification;
import budget.core.classify.Classification.Source;
import budget.core.classify.Kind;
import budget.core.store.Stored;
import budget.core.store.TxnVersion;
import java.nio.file.Path;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Money in (03 §5.5) in {@code txn_class} and in the figures: on the committed samples, what a credit on
 * checking is as it is given a category by hand, as the decision is cleared, and under a rule.
 */
class MoneyInTest {
    private static final String CHECKING = "bofa-checking";

    @TempDir
    Path home;

    Pipeline p;

    @AfterEach
    void close() {
        p.close();
    }

    private Kind kind(String key) {
        return p.browse.transaction(key).orElseThrow().txn().kind();
    }

    /** What the screens of a month are built from, and the kind of one transaction. */
    private record Figures(Kind kind, long spending, long groceries, long moneyIn, long total, long ofChecking) {}

    private Figures figures(String key, YearMonth month) {
        MonthView view = p.budgets.month(month);
        long groceries = view.unbudgeted().stream().filter(u -> u.category().name().equals("Groceries"))
                .mapToLong(MonthView.Unbudgeted::spent).sum();
        TxnQuery checking = Narrowed.in(Period.of(month)).account(CHECKING).query();
        TxnTotals all = p.browse.transactions(TxnQuery.of(Period.of(month)), Page.WHOLE).totals();
        return new Figures(kind(key), view.summary().spending(), groceries,
                all.notCounted().getOrDefault(Kind.MONEY_IN, 0L), all.counted(),
                p.browse.transactions(checking, Page.WHOLE).totals().counted());
    }

    @Test
    void aCreditOnCheckingIsMoneyInUntilACategorySaysWhatItIsAndAgainOnceTheDecisionIsCleared() {
        p = SamplesHome.imported(home);
        Map<String, Classification> classes = p.classes();
        List<TxnVersion> checking = p.current(CHECKING).stream().map(Stored::value).toList();
        TxnVersion credit = checking.stream().filter(t -> t.amountCents() > 0).findFirst().orElseThrow();
        String key = credit.key();
        YearMonth month = YearMonth.from(credit.date());
        long cents = credit.amountCents() * credit.count();
        Figures before = figures(key, month);
        assertEquals(List.of(Source.MONEY_IN, Kind.MONEY_IN), List.of(classes.get(key).source(), before.kind()));
        assertEquals(0, before.groceries());

        // An expense category makes it a refund: it reduces that category, and spending with it.
        p.decisions.setCategory(key, p.category("Groceries"));
        assertEquals(new Figures(Kind.REFUND, before.spending() - cents, -cents, before.moneyIn() - cents,
                before.total() + cents, before.ofChecking() + cents), figures(key, month));

        assertEquals(Source.MANUAL, p.classes().get(key).source());

        p.decisions.setCategory(key, null);
        assertEquals(before, figures(key, month));
        assertEquals(classes, p.classes());

        // A rule's category comes before money in, for every credit the rule catches.
        long caught = checking.stream().filter(t -> t.description().equals(credit.description())
                && YearMonth.from(t.date()).equals(month)).mapToLong(t -> t.amountCents() * t.count()).sum();
        p.rules.add(Pipeline.rule(p.category("Groceries"), null, Pipeline.description(credit.description())));
        assertEquals(new Figures(Kind.REFUND, before.spending() - caught, -caught, before.moneyIn() - caught,
                before.total() + caught, before.ofChecking() + caught), figures(key, month));
        assertEquals(Source.RULE, p.classes().get(key).source());
    }
}
