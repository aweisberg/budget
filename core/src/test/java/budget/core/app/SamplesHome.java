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

import budget.core.BuiltHome;
import budget.core.Samples;
import budget.core.app.BrowseService.Sort;
import budget.core.app.BrowseService.TxnQuery;
import budget.core.app.IngestService.Upload;
import budget.core.budget.Keeps;
import budget.core.budget.MonthRange;
import budget.core.budget.Period;
import budget.core.ingest.Status;
import budget.core.ingest.formats.Formats;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import java.util.stream.Stream;

/**
 * The home the tests over the committed samples share: an account for each of the four formats, the default
 * categories, and both cuts of the first export of each format, imported an hour apart in the order of the
 * formats. It is built once in a test run; a test works on a copy, with the clock where the last import left it.
 */
public final class SamplesHome {
    /** When the first of {@link #files} is received; each of the others an hour after the one before it. */
    static final Instant FIRST_IMPORT = Instant.parse("2026-12-01T10:00:00Z");
    private static final Instant LAST_IMPORT = Instant.parse("2026-12-01T17:00:00Z");
    /** Over how many months each purchase of {@link #spread} is spread. */
    static final int SPREAD_MONTHS = 12;
    private static final BuiltHome IMPORTED = new BuiltHome("samples-imported", home -> build(home).close());
    private static final BuiltHome RULED = new BuiltHome("samples-ruled", home -> {
        try (Pipeline p = imported(home)) {
            SampleRules.install(p.categories, p.rules);
        }
    });
    private static final BuiltHome PLANNED = new BuiltHome("samples-planned", home -> {
        try (Pipeline p = ruled(home)) {
            YearMonth first = p.budgets.span().orElseThrow().first();
            p.budgets.setBudget(p.category("Groceries"), first, 60000, Keeps.ALWAYS);
            p.budgets.setBudget(p.category("Dining Out"), first.plusMonths(2), 20000, Keeps.MONTH);
            p.budgets.setBudget(p.category("Shopping"), first.plusMonths(2), 50000, Keeps.YEAR);
            p.budgets.setTotal(first.plusMonths(3), 400000);
            p.budgets.setTotal(first.plusMonths(15), 450000);
        }
    });
    private static final BuiltHome SPREAD = new BuiltHome("samples-spread", home -> {
        try (Pipeline p = planned(home)) {
            MonthRange span = p.budgets.span().orElseThrow();
            TxnQuery largestFirst = TxnQuery.of(Period.of(span)).withSort(Sort.AMOUNT);
            p.browse.transactions(largestFirst).stream()
                    .filter(t -> t.canBeMarked() && t.status() == Status.POSTED).limit(2)
                    .forEach(t -> p.decisions.setSpread(t.key(), SPREAD_MONTHS));
        }
    });

    private SamplesHome() {}

    /**
     * A new home with nothing imported: the default categories and an account for each format, named after
     * it, as {@code citi-card} is for {@code citi-card-csv}.
     */
    static Pipeline started(Path home) {
        Pipeline p = new Pipeline(home);
        p.accounts(Formats.all().stream().map(f -> f.id().replace("-csv", "") + ":" + f.id()).toArray(String[]::new));
        p.categories.seedDefaults();
        return p;
    }

    /** A copy of the home, in the empty folder {@code to}. */
    static Pipeline imported(Path to) {
        return opened(IMPORTED, to);
    }

    /** The files of that copy, closed, for a test that opens them with something else than a pipeline. */
    public static void copyImported(Path to) {
        IMPORTED.copyTo(to);
    }

    /** A copy of the home after {@link SampleRules} were installed in it, in the empty folder {@code to}. */
    static Pipeline ruled(Path to) {
        return opened(RULED, to);
    }

    /**
     * A copy of the ruled home under a plan (03 §4.2): a budget of each {@link Keeps}, Groceries from the first
     * month with a transaction and the other two from two months later, and a total from the month after
     * that which changes a year on.
     */
    static Pipeline planned(Path to) {
        return opened(PLANNED, to);
    }

    /**
     * A copy of the planned home with its two largest posted spends each spread over {@link #SPREAD_MONTHS}
     * months (03 §3). The larger is of March 2025 in Dining Out, which has a budget, so that its parts run past
     * the last month with a transaction; the other is of September 2024 and has no category.
     */
    static Pipeline spread(Path to) {
        return opened(SPREAD, to);
    }

    private static Pipeline opened(BuiltHome home, Path to) {
        home.copyTo(to);
        Pipeline p = new Pipeline(to);
        p.clock.set(LAST_IMPORT);
        return p;
    }

    /** The samples the home holds, in the order they are imported: of each format the early cut, then the late. */
    static List<Upload> files() {
        return Formats.all().stream().flatMap(format -> Stream.of("1-early.csv", "1-late.csv")
                .map(cut -> new Upload(format.id() + "-" + cut, Samples.bytes(format.id() + "/" + cut)))).toList();
    }

    /** The one place the samples are imported into this home. */
    private static Pipeline build(Path home) {
        Pipeline p = started(home);
        Instant at = FIRST_IMPORT;
        for (Upload file : files()) {
            p.upload(at.toString(), file.bytes(), file.name());
            at = at.plus(Duration.ofHours(1));
        }
        return p;
    }
}
