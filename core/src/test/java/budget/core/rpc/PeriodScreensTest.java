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

package budget.core.rpc;

import static budget.core.model.Words.word;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.app.BrowseService.AccountChoice;
import budget.core.budget.MonthRange;
import budget.core.budget.MonthView;
import budget.core.budget.Period;
import budget.core.budget.Period.Named;
import budget.core.classify.Kind;
import budget.core.rpc.Shown.Form;
import budget.core.rpc.Shown.Line;
import budget.core.rpc.Shown.ListView;
import budget.core.rpc.Shown.Screen;
import budget.core.view.forms.RangeForm;
import budget.core.view.screens.BudgetScreen;
import budget.core.view.screens.HomeScreen;
import budget.core.view.screens.Labels;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;

/**
 * Spending and transactions by year (03 §4.1) and over any two dates (03 §4.3), through the dispatcher, over
 * the samples, which no test here changes. They reach from June 2022 to May 2025: two whole years between two
 * that are covered in part. A year is checked against its months as the monthly screens show them, which
 * other classes check, and a period against its days.
 */
class PeriodScreensTest {
    private static final String PAYMENTS = "Card payments (not counted)";
    /** Monday to Sunday; on the Tuesday checking pays the Citi card. */
    private static final Period WEEK = dates("2024-08-12", "2024-08-18");
    private static final Period CUSTOM = dates("2024-07-20", "2024-08-11");
    private static final Params BY_YEAR = Params.of("by", "year");
    private static final List<Integer> YEARS = List.of(2022, 2023, 2024, 2025);

    @TempDir
    static Path home;
    static ScreensFixture f;

    @BeforeAll
    static void build() {
        f = ScreensFixture.samples(home);
        assertEquals(new MonthRange(YearMonth.parse("2022-06"), YearMonth.parse("2025-05")),
                f.budgets.span().orElseThrow());
    }

    @AfterAll
    static void close() {
        f.close();
    }

    private static Screen spending(Params params) {
        return f.rpc.ask("screen.spending", params).screen();
    }

    private static Period dates(String first, String last) {
        return new Period(LocalDate.parse(first), LocalDate.parse(last));
    }

    private static Screen over(Period period) {
        return spending(Params.of(period));
    }

    private static List<Period> days(Period period) {
        return period.first().datesUntil(period.last().plusDays(1)).map(d -> new Period(d, d)).toList();
    }

    /** What each row of a report says in one column, by the row's key of {@link #rows}; a row without, nothing. */
    private static Map<String, Long> amounts(Screen report, String field) {
        Map<String, Long> out = new HashMap<>();
        rows(report).forEach((row, line) -> out.put(row, line.text(field).isEmpty() ? 0 : line.cents(field)));
        return out;
    }

    /**
     * That the table of the period says in {@code Spent} what the column of a report by month or by year says:
     * row for row, a budgeted category that spent nothing being a row of the table alone.
     */
    private static void assertTheColumn(Screen column, String field, Period period) {
        Map<String, Long> expected = amounts(column, field);
        Map<String, Long> table = amounts(over(period), "spent");
        table.remove("0 total Discretionary");
        assertTrue(table.keySet().containsAll(expected.keySet()) && expected.size() > 4,
                expected.keySet().toString());
        table.forEach((row, cents) -> assertEquals(expected.getOrDefault(row, 0L), cents, row + " in " + field));
    }

    private static List<YearMonth> months(int year) {
        return IntStream.rangeClosed(1, 12).mapToObj(m -> YearMonth.of(year, m)).toList();
    }

    /**
     * Every row of a report, counted or apart, by what it is: the list it is in, then its id, or its kind and
     * label where it has none.
     */
    private static Map<String, Line> rows(Screen report) {
        Map<String, Line> rows = new LinkedHashMap<>();
        List<ListView> lists = report.lists();
        for (int i = 0; i < lists.size(); i++) {
            int list = i;
            lists.get(list).lines().forEach(l -> assertNull(rows.put(
                    list + " " + (l.id() != null ? l.id() : l.kind() + " " + l.text("category")), l)));
        }
        return rows;
    }

    /** An amount over that many months, to the nearest cent. */
    private static long perMonth(long cents, int months) {
        long nearest = (2 * Math.abs(cents) + months) / (2L * months);
        return cents < 0 ? -nearest : nearest;
    }

    @Test
    void everyRowOfEveryYearIsTheSumOfItsTwelveMonthsOnTheMonthlyReport() {
        Map<String, Line> byYear = rows(spending(BY_YEAR.with("years", YEARS.size())));
        int amounts = 0;
        for (int year : YEARS) {
            Map<String, Long> ofMonths = new HashMap<>();
            rows(spending(Params.of("months", 12, "month", year + "-12"))).forEach((row, line) -> ofMonths.put(row,
                    months(year).stream().mapToLong(m -> line.cents("m" + m)).sum()));
            assertTrue(byYear.keySet().containsAll(ofMonths.keySet()), year + " has a row the years have not");
            for (Map.Entry<String, Line> row : byYear.entrySet()) {
                long cents = row.getValue().cents("y" + year);
                assertEquals(ofMonths.getOrDefault(row.getKey(), 0L), cents, year + " " + row.getKey());
                amounts += cents == 0 ? 0 : 1;
            }
        }
        assertTrue(byYear.size() >= 10 && amounts > 2 * byYear.size(),
                amounts + " amounts, " + byYear.size() + " rows");
        assertTrue(byYear.keySet().containsAll(List.of("0 total Total", "0 uncategorized", "1 transfer",
                "1 excluded")), byYear.keySet().toString());
    }

    @Test
    void aYearCoveredInPartSaysItsMonthsAndPerMonthDividesByTheMonthsCovered() {
        Screen all = spending(BY_YEAR);
        assertEquals(List.of("Category", "2022 Jun–Dec", "2023", "2024", "2025 Jan–May", "Total", "Per month"),
                all.list().titles());
        assertEquals(all.list().titles(), all.lists().get(1).titles());
        Map<List<String>, Integer> covered = new LinkedHashMap<>();
        covered.put(List.of("y2022", "y2023", "y2024", "y2025"), 7 + 12 + 12 + 5);
        covered.put(List.of("y2022"), 7);
        covered.put(List.of("y2024", "y2025"), 12 + 5);
        covered.put(List.of("y2021"), 0);
        covered.forEach((columns, months) -> {
            Screen screen = spending(BY_YEAR.with("years", columns.size(),
                    "year", Integer.parseInt(columns.getLast().substring(1))));
            List<String> fields = new ArrayList<>(List.of("category"));
            fields.addAll(columns);
            fields.addAll(List.of("total", "per_month"));
            assertEquals(fields, screen.list().fields());
            Map<String, Line> rows = rows(screen);
            for (Map.Entry<String, Line> row : rows.entrySet()) {
                long total = columns.stream().mapToLong(row.getValue()::cents).sum();
                assertEquals(total, row.getValue().cents("total"), columns + " " + row.getKey());
                assertEquals(months == 0 ? 0 : perMonth(total, months), row.getValue().cents("per_month"),
                        columns + " " + row.getKey());
            }
            Line spent = rows.get("0 total Total");
            assertEquals(months > 0, spent.cents("total") > spent.cents("per_month") && spent.cents("per_month") > 0);
        });
    }

    @Test
    void theReportByYearHasTheYearsItsSizeAsksOfThoseThereAreWalksThemAndSwitchesWithTheMonths() {
        Map<String, List<String>> bySize = Map.of("compact", List.of("y2024", "y2025"),
                "regular", List.of("y2022", "y2023", "y2024", "y2025"),
                "wide", List.of("y2022", "y2023", "y2024", "y2025"));
        bySize.forEach((size, years) -> {
            Screen screen = f.rpc.as(size).ask("screen.spending", BY_YEAR).screen();
            assertEquals(Stream.of(List.of("category"), years, List.of("total", "per_month")).flatMap(List::stream)
                    .toList(), screen.list().fields(), size);
            assertEquals(List.of("{\"by\":\"year\",\"year\":2025}", years.getFirst().substring(1) + " – 2025",
                    "A row opens its transactions of 2025."),
                    List.of(screen.params().toString(), screen.subtitle(), screen.status()), size);
            assertEquals("value", screen.list().node().get("fields").get(years.size()).get("role").stringValue());
        });

        // Two years at a time, back to the first and no further: 2021 is no column beside 2022.
        Screen screen = spending(BY_YEAR.with("years", 2));
        assertNull(screen.action("next"));
        List<String> walked = new ArrayList<>();
        while (true) {
            walked.add(screen.params().toString() + " " + screen.subtitle());
            JsonNode previous = screen.action("previous");
            if (previous == null) {
                break;
            }
            Shown result = f.rpc.follow(previous.get("call"));
            assertEquals("replace", result.nav());
            screen = result.screen();
            assertTrue(screen.keys().contains("]"));
        }
        assertEquals(List.of("{\"by\":\"year\",\"years\":2,\"year\":2025} 2024 – 2025",
                "{\"by\":\"year\",\"years\":2,\"year\":2024} 2023 – 2024",
                "{\"by\":\"year\",\"years\":2,\"year\":2023} 2022 – 2023",
                "{\"by\":\"year\",\"years\":2,\"year\":2022} 2022"), walked);
        assertEquals(2023, f.rpc.follow(screen.call("next")).screen().params().get("year").asInt());

        // y keeps the newest period: a month's year, a year's December, and May of the year the data ends in.
        Screen august = spending(Params.of("months", 2, "month", "2023-08"));
        assertEquals(List.of("By year", "y"),
                List.of(august.label("by_year"), august.action("by_year").get("key").stringValue()));
        Shown year = f.rpc.follow(august.call("by_year"));
        assertEquals(List.of("replace", "{\"by\":\"year\",\"year\":2023}", "By month"),
                List.of(year.nav(), year.screen().params().toString(), year.screen().label("by_month")));
        assertEquals("{\"month\":\"2023-12\"}",
                f.rpc.follow(year.screen().call("by_month")).screen().params().toString());
        assertEquals("{\"month\":\"2025-05\"}",
                f.rpc.follow(spending(BY_YEAR).call("by_month")).screen().params().toString());
    }

    @Test
    void aRowOfTheReportByYearOpensItsTransactionsOfTheNewestYear() {
        Screen report = spending(BY_YEAR.with("years", 2, "year", 2024));
        int opened = 0;
        for (Line row : report.list().data()) {
            Shown result = f.rpc.follow(report.call("open"), row.ref());
            Screen held = result.screen();
            assertEquals(List.of("push", 2024), List.of(result.nav(), held.year()));
            assertTrue(held.subtitle().startsWith("2024 · "), held.subtitle());
            // A row says what was spent. One with nothing in the year opens an empty list, which has no total;
            // what is excluded is listed with the rest and is in a total of its own.
            Map<String, Long> totals = new HashMap<>(held.totals());
            totals.remove(Labels.notCounted(Kind.EXCLUDED));
            assertEquals(held.counted() == 0 ? Map.of() : Map.of("Total", -row.cents("y2024")), totals,
                    row.text("category"));
            opened += held.counted() == 0 ? 0 : 1;
        }
        assertTrue(opened > 3, opened + " rows");
        // A line of what is not counted opens the whole year, which totals its kind under the same name.
        List<Line> apart = report.lists().get(1).data();
        assertEquals(List.of("transfer", "excluded"), apart.stream().map(Line::id).toList());
        for (Line row : apart) {
            Screen held = f.rpc.follow(report.call("open"), row.ref()).screen();
            assertEquals(Params.year(2024).with("sort", "date").toString(), held.params().toString());
            assertEquals(row.cents("y2024"), held.totals().get(row.text("category")));
        }
        assertEquals(Params.year(2024).with("uncategorized", true, "sort", "date").toString(),
                f.rpc.follow(report.call("open"), report.list().row("uncategorized").ref()).screen().params()
                        .toString());
    }

    @Test
    void theTotalsOfAYearsListAreTheSumsOfItsMonthsInEveryYearAndEveryView() {
        // One row is sent of each list: its totals and its status are over everything it holds (05 §12).
        Rpc one = Rpc.of(f.paged(1));
        List<Params> views = new ArrayList<>(List.of(Params.of()));
        f.browse.accountChoices(null).stream().map(AccountChoice::id).forEach(a -> views.add(Params.of("account", a)));
        int kinds = 0;
        for (Params view : views) {
            for (int year : YEARS) {
                Map<String, Long> ofMonths = new HashMap<>();
                int count = 0;
                for (YearMonth month : months(year)) {
                    Screen list = one.transactions(view.with(Params.month(month)));
                    list.totals().forEach((label, cents) -> ofMonths.merge(label, cents, Long::sum));
                    count += list.counted();
                }
                Screen list = one.transactions(view.with(Params.year(year)));
                assertEquals(ofMonths, list.totals(), view + " " + year);
                assertEquals(count, list.counted(), view + " " + year);
                kinds += list.totals().size();
            }
        }
        assertTrue(views.size() > 4 && kinds > views.size() * YEARS.size(), kinds + " totals of " + views);
    }

    @Test
    void aYearsListWalksTheYearsOfItsAccountSwitchesWithItsMonthsAndKeepsItsFilters() {
        Screen all = f.rpc.transactions(Params.year(2025));
        assertNull(all.action("next"));
        List<String> walked = new ArrayList<>();
        for (Screen screen = all; screen != null; screen = screen.action("previous") == null ? null
                : f.rpc.follow(screen.call("previous")).screen()) {
            walked.add(screen.params().toString() + " " + screen.subtitle());
        }
        assertEquals(YEARS.reversed().stream().map(y -> Params.year(y).with("sort", "date") + " " + y).toList(),
                walked);
        Shown next = f.rpc.follow(f.rpc.transactions(Params.year(2022)).call("next"));
        assertEquals(List.of("replace", 2023), List.of(next.nav(), next.screen().year()));
        assertEquals(List.of("Earlier", "Later", "By month"),
                Stream.of("previous", "next", "by_month").map(next.screen()::label).toList());

        // The card's files are all of 2024: there is no year to go to.
        Params card = Params.of("account", ScreensFixture.CARD);
        Screen year = f.rpc.transactions(Params.year(2024).with(card));
        assertEquals(List.of(Params.year(2024).with(card).with("sort", "date").toString(), "2024 · Citi Card"),
                List.of(year.params().toString(), year.subtitle()));
        assertEquals(List.of(), year.actionIds().stream().filter(List.of("previous", "next")::contains).toList());

        // y from a month is its year, and back it is December, or the last month the list reaches.
        Params byAmount = card.with("sort", "amount");
        Screen august = f.rpc.transactions(Params.month("2023-08").with(byAmount));
        Shown ofAugust = f.rpc.follow(august.call("by_year"));
        assertEquals(List.of("replace", Params.year(2023).with(byAmount).toString()),
                List.of(ofAugust.nav(), ofAugust.screen().params().toString()));
        assertEquals(Params.month("2023-12").with(byAmount).toString(),
                f.rpc.follow(ofAugust.screen().call("by_month")).screen().params().toString());
        assertEquals(Params.month("2024-11").with(card).with("sort", "date").toString(),
                f.rpc.follow(year.call("by_month")).screen().params().toString());

        // The search form, the sort and the merchant column keep the year, and the form's values the rest.
        Screen none = f.rpc.search(year, "account", "", "category", "uncategorized", "q", "a").screen();
        assertEquals(List.of(
                Params.year(2024).with("uncategorized", true, "q", "a", "search", true, "sort", "date").toString(),
                "Search · 2024 · Uncategorized · matching “a”"), List.of(none.params().toString(), none.subtitle()));
        assertEquals("uncategorized", f.rpc.follow(none.call("search")).form().value("category").stringValue());
        for (JsonNode kept : List.of(none.list().sort("amount"), none.call("merchant_text"))) {
            assertEquals(2024, f.rpc.follow(kept).screen().year(), kept.toString());
        }

        assertEquals(List.of("No transactions in 2021.", "Nothing in 2024 is money in.",
                "Nothing in 2024 matches “no such shop”."), Stream.of(Params.year(2021),
                Params.year(2024).with(card).with("money_in", true), Params.year(2024).with("q", "no such shop"))
                .map(p -> f.rpc.transactions(p).list().node().get("empty_text").stringValue()).toList());
    }

    @Test
    void theTableOfAPeriodIsTheSumOfItsDaysAndThatOfAMonthOrAYearIsTheReportsColumn() {
        for (Period period : List.of(WEEK, CUSTOM)) {
            Map<String, Long> ofDays = new HashMap<>();
            for (Period day : days(period)) {
                amounts(over(day), "spent").forEach((row, cents) -> ofDays.merge(row, cents, Long::sum));
            }
            Screen table = over(period);
            assertEquals(ofDays, amounts(table, "spent"), period.toString());
            assertEquals(List.of(List.of("category", "spent"), List.of("Category", "Spent")),
                    List.of(table.list().fields(), table.list().titles()));
            assertTrue(ofDays.size() > 4 && ofDays.get("0 total Total") > 100_000, ofDays.toString());
        }
        assertEquals(List.of("Aug 12, 2024 – Aug 18, 2024", "A row opens its transactions of Aug 12, 2024 – Aug 18, "
                + "2024.", "The budget is by the month: a period of whole months is shown against it."),
                List.of(over(WEEK).subtitle(), over(WEEK).status(), over(WEEK).texts().getLast()));

        YearMonth august = YearMonth.parse(ScreensFixture.MONTH);
        assertTheColumn(spending(Params.of("months", 1, "month", august.toString())), "m" + august, Period.of(august));
        assertTheColumn(spending(BY_YEAR.with("years", 1, "year", 2024)), "y2024", Period.ofYear(2024));
        assertEquals(List.of("August 2024", "2024", "June 2024 – August 2024"),
                Stream.of(Period.of(august), Period.ofYear(2024), Named.THREE_MONTHS.at(august.atDay(9)))
                        .map(p -> over(p).subtitle()).toList());
    }

    @Test
    void theKeysMoveEachNamedRangeByItsLength() {
        // The last day of 2024, a Tuesday.
        Rpc yearEnd = Rpc.of(f.at("2024-12-31T15:00:00Z"));
        LocalDate today = LocalDate.parse("2024-12-31");
        Map<Named, List<Period>> moved = new LinkedHashMap<>();
        for (Named range : Named.values()) {
            Screen screen = yearEnd.ask("screen.spending", Params.of(range.at(today))).screen();
            assertEquals(Params.of(range.at(today)).toString(), screen.params().toString());
            Shown before = yearEnd.follow(screen.call("previous"));
            Shown after = yearEnd.follow(screen.call("next"));
            assertEquals(List.of("replace", "replace"), List.of(before.nav(), after.nav()));
            moved.put(range, List.of(before.screen().period(), after.screen().period()));
        }
        Map<Named, List<Period>> expected = new LinkedHashMap<>();
        expected.put(Named.DAY, List.of(dates("2024-12-30", "2024-12-30"), dates("2025-01-01", "2025-01-01")));
        expected.put(Named.WEEK, List.of(dates("2024-12-23", "2024-12-29"), dates("2025-01-06", "2025-01-12")));
        expected.put(Named.MONTH, List.of(dates("2024-11-01", "2024-11-30"), dates("2025-01-01", "2025-01-31")));
        expected.put(Named.THREE_MONTHS, List.of(dates("2024-07-01", "2024-09-30"),
                dates("2025-01-01", "2025-03-31")));
        expected.put(Named.SIX_MONTHS, List.of(dates("2024-01-01", "2024-06-30"), dates("2025-01-01", "2025-06-30")));
        // On the last day of the year the year to date is the year.
        expected.put(Named.YEAR_TO_DATE, List.of(dates("2023-01-01", "2023-12-31"),
                dates("2025-01-01", "2025-12-31")));
        expected.put(Named.YEAR, expected.get(Named.YEAR_TO_DATE));
        assertEquals(expected, moved);

        // A leap day, and the February that holds it.
        Rpc leap = Rpc.of(f.at("2024-02-29T15:00:00Z"));
        LocalDate leapDay = LocalDate.parse("2024-02-29");
        Screen day = leap.ask("screen.spending", Params.of(Named.DAY.at(leapDay))).screen();
        Screen month = leap.ask("screen.spending", Params.of(Named.MONTH.at(leapDay))).screen();
        assertEquals(List.of(dates("2024-02-29", "2024-02-29"), dates("2024-02-28", "2024-02-28"),
                dates("2024-03-01", "2024-03-01"), dates("2024-02-01", "2024-02-29"), dates("2024-01-01", "2024-01-31"),
                dates("2024-03-01", "2024-03-31")),
                Stream.of(day, leap.follow(day.call("previous")).screen(), leap.follow(day.call("next")).screen(),
                        month, leap.follow(month.call("previous")).screen(),
                        leap.follow(month.call("next")).screen()).map(Screen::period).toList());
        Screen toDate = leap.ask("screen.spending", Params.of(Named.YEAR_TO_DATE.at(leapDay))).screen();
        assertEquals(List.of(dates("2024-01-01", "2024-02-29"), dates("2023-11-01", "2023-12-31")),
                List.of(toDate.period(), leap.follow(toDate.call("previous")).screen().period()));

        // The fixture's clock is past the samples: the year it is in holds nothing, and nothing is after it.
        Screen empty = over(Period.ofYear(2026));
        assertEquals(List.of(Period.ofYear(2026), List.of("open", "range", "previous", "budget"), Set.of(0L)),
                List.of(empty.period(), empty.actionIds(), Set.copyOf(amounts(empty, "spent").values())));
        // Moving stops where the samples do, at either end.
        assertEquals(List.of(List.of("open", "range", "next", "budget"),
                List.of("open", "range", "previous", "budget")),
                Stream.of(dates("2022-05-30", "2022-06-05"), dates("2025-05-26", "2025-06-01"))
                        .map(p -> over(p).actionIds()).toList());
    }

    @Test
    void aPeriodOfWholeMonthsIsAgainstTheBudgetOfItsMonthsAndAnyOtherShowsSpendingOnly() {
        // April to June 2023, before the plan. Groceries has 250.00 a month and from May 300.00; Dining Out
        // 150.00 until its budget ends with May; Film Club 20.00 and nothing spent.
        Screen spring = over(dates("2023-04-01", "2023-06-30"));
        assertEquals(List.of(List.of("category", "target", "spent", "remaining"),
                List.of("Category", "Budget", "Spent", "Left")),
                List.of(spring.list().fields(), spring.list().titles()));
        assertEquals(List.of(), spring.texts());
        Map<String, Long> budget = Map.of("Groceries", 85_000L, "Dining Out", 30_000L, "Subscriptions", 4_500L,
                "Film Club", 6_000L);
        int budgeted = 0;
        for (Line row : spring.list().lines()) {
            String name = row.text("category");
            if (budget.containsKey(name)) {
                assertEquals(List.of(budget.get(name), budget.get(name) - row.cents("spent")),
                        List.of(row.cents("target"), row.cents("remaining")), name);
                assertEquals(row.cents("remaining") < 0 ? "bad" : "", row.style("remaining"), name);
                budgeted++;
            } else {
                assertEquals(List.of("", ""), List.of(row.text("target"), row.text("remaining")), name);
            }
        }
        assertEquals(4, budgeted);
        assertEquals(0, spring.list().lines().stream().filter(l -> l.text("category").equals("Film Club")).findFirst()
                .orElseThrow().cents("spent"));
        assertEquals(List.of("Total"), spring.list().totals().stream().map(l -> l.text("category")).toList());
        assertTrue(spring.list().lines().stream().anyMatch(l -> l.kind().equals("data") && l.text("target").isEmpty()
                && l.cents("spent") > 0), "a category without a budget has a row and no budget");

        // February to April 2025, under the plan: each month has 240,000.00, of which the budgets take 1,035.00.
        MonthRange months = new MonthRange(YearMonth.parse("2025-02"), YearMonth.parse("2025-04"));
        Screen planned = over(Period.of(months));
        List<MonthView> views = f.budgets.months(months);
        Map<String, Long> targets = new HashMap<>();
        Map<String, Long> spent = new HashMap<>();
        views.stream().flatMap(v -> v.groups().stream()).flatMap(g -> g.lines().stream()).forEach(l -> {
            targets.merge(l.category().name(), l.figures().target(), Long::sum);
            spent.merge(l.category().name(), l.figures().spent(), Long::sum);
        });
        assertEquals(Map.of("Groceries", 90_000L, "Subscriptions", 4_500L, "Housing", 210_000L, "Film Club", 6_000L),
                targets);
        List<Line> lines = planned.list().lines();
        for (Line row : lines.stream().filter(l -> targets.containsKey(l.text("category"))).toList()) {
            String name = row.text("category");
            assertEquals(List.of(targets.get(name), spent.get(name), targets.get(name) - spent.get(name)),
                    List.of(row.cents("target"), row.cents("spent"), row.cents("remaining")), name);
        }
        Line discretionary = planned.list().totals().get(0);
        Line total = planned.list().totals().get(1);
        long spending = views.stream().mapToLong(v -> v.summary().spending()).sum();
        long byBudgets = spent.values().stream().mapToLong(Long::longValue).sum();
        assertEquals(List.of("Discretionary", 3 * 23_896_500L, spending - byBudgets,
                3 * 23_896_500L - (spending - byBudgets)), List.of(discretionary.text("category"),
                discretionary.cents("target"), discretionary.cents("spent"), discretionary.cents("remaining")));
        assertEquals(List.of("Total", 3 * ScreensFixture.TOTAL, spending, 3 * ScreensFixture.TOTAL - spending),
                List.of(total.text("category"), total.cents("target"), total.cents("spent"), total.cents("remaining")));
        assertTrue(spending > 0, "something was spent");

        // Whole months or not. A month's first to today, and to later in it, is the month so far; a past
        // month in part, a day and a week are no months.
        Rpc may = Rpc.of(f.at("2025-05-20T15:00:00Z"));
        Map<Period, Boolean> against = new LinkedHashMap<>();
        against.put(dates("2025-05-01", "2025-05-31"), true);
        against.put(dates("2025-05-01", "2025-05-20"), true);
        against.put(dates("2025-05-01", "2025-05-25"), true);
        against.put(dates("2025-01-01", "2025-05-20"), true);
        against.put(dates("2025-05-01", "2025-05-19"), false);
        against.put(dates("2025-04-01", "2025-04-20"), false);
        against.put(dates("2025-05-02", "2025-05-31"), false);
        against.put(dates("2025-05-20", "2025-05-20"), false);
        against.put(dates("2025-05-19", "2025-05-25"), false);
        against.forEach((period, whole) -> {
            Screen screen = may.ask("screen.spending", Params.of(period)).screen();
            assertEquals(whole, screen.list().has("target") && screen.list().has("remaining"), period.toString());
            assertEquals(whole ? 0 : 1, screen.texts().size(), period.toString());
            if (whole) {
                int count = period.months().months().size();
                assertEquals(count * ScreensFixture.TOTAL, screen.list().totals().getLast().cents("target"),
                        period.toString());
            }
        });
    }

    @Test
    void aRowOfTheTableOpensItsTransactionsOfThePeriod() {
        int opened = 0;
        for (Period period : List.of(WEEK, CUSTOM)) {
            Screen table = over(period);
            for (Line row : table.list().data()) {
                Shown result = f.rpc.follow(table.call("open"), row.ref());
                Screen held = result.screen();
                assertEquals(List.of("push", period), List.of(result.nav(), held.period()));
                assertTrue(held.subtitle().startsWith(table.subtitle() + " · "), held.subtitle());
                assertEquals(Map.of("Total", -row.cents("spent")), held.totals(), row.text("category"));
                opened++;
            }
            // A line of what is not counted opens the whole period, which totals its kind under the same name.
            for (Line row : table.lists().get(1).data()) {
                Screen held = f.rpc.follow(table.call("open"), row.ref()).screen();
                assertEquals(Params.of(period).with("sort", "date").toString(), held.params().toString());
                assertEquals(row.cents("spent"), held.totals().get(row.text("category")));
                opened++;
            }
            // Over all accounts the list's total is the table's.
            assertEquals(-amounts(table, "spent").get("0 total Total"),
                    f.rpc.transactions(Params.of(period)).totals().get("Total"));
        }
        assertTrue(opened > 4, opened + " rows");
    }

    @Test
    void theListOfAPeriodIsItsDaysInEveryViewAndTheViewRuleHoldsOverIt() {
        Rpc one = Rpc.of(f.paged(1));
        List<Params> views = new ArrayList<>(List.of(Params.of()));
        f.browse.accountChoices(null).stream().map(AccountChoice::id).forEach(a -> views.add(Params.of("account", a)));
        for (Period period : List.of(WEEK, CUSTOM)) {
            for (Params view : views) {
                Map<String, Long> ofDays = new HashMap<>();
                int count = 0;
                for (Period day : days(period)) {
                    Screen list = one.transactions(view.with(Params.of(day)));
                    list.totals().forEach((label, cents) -> ofDays.merge(label, cents, Long::sum));
                    count += list.counted();
                }
                Screen list = one.transactions(view.with(Params.of(period)));
                assertEquals(ofDays, list.totals(), view + " " + period);
                assertEquals(count, list.counted(), view + " " + period);
            }
        }

        // In the week checking pays the Citi card 328.45. Over all accounts neither side counts and the row of
        // payments is the card's side; in checking's own view its side is spending; the card's view sets its
        // side aside.
        Screen all = f.rpc.transactions(Params.of(WEEK));
        Screen checking = f.rpc.transactions(Params.of(WEEK).with("account", "bofa-checking"));
        Screen card = f.rpc.transactions(Params.of(WEEK).with("account", ScreensFixture.CARD));
        assertEquals(List.of(32845L, 32845L), List.of(all.totals().get(PAYMENTS), card.totals().get(PAYMENTS)));
        assertNull(checking.totals().get(PAYMENTS));
        Line paid = checking.list().row(f.augustPayment());
        assertEquals(List.of("Card payment", -32845L), List.of(paid.text("kind"), paid.cents("amount")));
        long accounts = views.stream().skip(1)
                .mapToLong(v -> f.rpc.transactions(v.with(Params.of(WEEK))).totals().getOrDefault("Total", 0L)).sum();
        assertEquals(all.totals().get("Total") - 32845, accounts);

        // A week has no year to switch to, moves by a week, and shows its dates without the year unless it
        // has days of two.
        assertNull(all.action("by_year"));
        assertEquals(dates("2024-08-05", "2024-08-11"), f.rpc.follow(all.call("previous")).screen().period());
        assertTrue(all.list().data().stream().noneMatch(l -> l.text("date").contains("2024")));
        Screen newYear = f.rpc.transactions(Params.of(dates("2024-12-30", "2025-01-05")));
        List<String> shown = newYear.list().data().stream().map(l -> l.text("date")).toList();
        assertTrue(shown.size() > 3 && shown.stream().allMatch(d -> d.matches("(Dec \\d+, 2024|Jan \\d, 2025).*")),
                shown.toString());
    }

    @Test
    void theFormChoosesANamedRangeAtTheClocksDateOrTwoDatesAndSaysWhatIsWrongWithThem() {
        Rpc may = Rpc.of(f.at("2025-05-20T15:00:00Z"));
        LocalDate today = LocalDate.parse("2025-05-20");
        Params narrowed = Params.of("account", ScreensFixture.CARD, "sort", "amount");
        // From the columns the form starts at the newest of them and its table comes after; a table and a
        // list are replaced.
        record From(Screen screen, Period shows, String nav) {}
        for (From from : List.of(
                new From(may.ask("screen.spending", Params.of("months", 3, "month", "2025-05")).screen(),
                        Period.of(YearMonth.parse("2025-05")), "push"),
                new From(may.ask("screen.spending", Params.of(WEEK)).screen(), WEEK, "replace"),
                new From(may.ask("screen.transactions", narrowed.with(Params.of(WEEK))).screen(), WEEK, "replace"))) {
            Screen screen = from.screen();
            String nav = from.nav();
            String method = screen.source().get("method").stringValue();
            JsonNode action = screen.action("range");
            assertEquals(List.of("Period", "p", "screen"), List.of(action.get("label").stringValue(),
                    action.get("key").stringValue(), action.get("scope").stringValue()), method);
            Form form = may.follow(action.get("call")).form();
            assertEquals(List.of("Period", "Show", List.of("The dates are read for a custom period only."),
                    Map.of("range", from.shows().equals(WEEK) ? "custom" : "month", "from",
                            from.shows().first().toString(), "to", from.shows().last().toString()), Map.of()),
                    List.of(form.title(), form.submitLabel(), form.lines(), form.filled(), form.errors()), method);
            assertEquals(List.of("day", "week", "month", "three_months", "six_months", "year_to_date", "year",
                    "custom"), form.options("range"));
            assertEquals(List.of("Today", "This week", "This month", "3 months", "6 months", "Year to date",
                    "This year", "Custom"), form.labels("range"));
            assertEquals(List.of("May 20, 2025", "May 19, 2025 – May 25, 2025", "May 2025", "March 2025 – May 2025",
                    "December 2024 – May 2025", "Jan 1, 2025 – May 20, 2025", "2025", "the two dates below"),
                    form.hints("range"));

            // A named range is taken at the clock's date, whatever the dates hold.
            for (Named range : Named.values()) {
                Shown chosen = may.submit(form.submit(), Params.of("range", word(range), "from", "soon", "to", ""));
                assertEquals(List.of(nav, method, range.at(today)), List.of(chosen.nav(),
                        chosen.screen().source().get("method").stringValue(), chosen.screen().period()), method);
            }
            Shown custom = may.submit(form.submit(),
                    Params.of("range", "custom", "from", " 2024-07-20", "to", "2024-08-11 "));
            assertEquals(List.of(nav, CUSTOM), List.of(custom.nav(), custom.screen().period()), method);
            assertEquals(dates("2024-08-12", "2024-08-12"), may.submit(form.submit(),
                    Params.of("range", "custom", "from", "2024-08-12", "to", "2024-08-12")).screen().period());

            // What is wrong is said beside the date, and the form keeps what was typed.
            Map<Params, Map<String, String>> refused = new LinkedHashMap<>();
            refused.put(Params.of("range", "custom", "from", "20/07/2024", "to", ""),
                    Map.of("from", RangeForm.BAD_DATE, "to", RangeForm.BAD_DATE));
            refused.put(Params.of("range", "custom", "from", "2024-02-30", "to", "2024-03-01"),
                    Map.of("from", RangeForm.BAD_DATE));
            refused.put(Params.of("range", "custom", "from", "2024-08-11", "to", "2024-07-20"),
                    Map.of("to", RangeForm.WRONG_WAY));
            refused.forEach((typed, errors) -> {
                Form again = may.submit(form.submit(), typed).form();
                assertEquals(errors, again.errors(), typed.toString());
                assertEquals(typed.toString(), Params.from(again.values()).toString());
                assertEquals(form.submit(), again.submit());
            });
        }
        assertEquals(List.of("Type a date as YYYY-MM-DD, such as 2026-03-09.", "This is before the first date."),
                List.of(RangeForm.BAD_DATE, RangeForm.WRONG_WAY));

        // The list keeps the rest of its view.
        Screen list = may.ask("screen.transactions", narrowed.with(Params.of(WEEK))).screen();
        Screen chosen = may.submit(may.follow(list.call("range")).form().submit(),
                Params.of("range", "custom", "from", "2024-07-20", "to", "2024-08-11")).screen();
        assertEquals(Params.of(CUSTOM).with(narrowed).toString(), chosen.params().toString());
        assertTrue(chosen.subtitle().startsWith("Jul 20, 2024 – Aug 11, 2024 · "), chosen.subtitle());
    }

    private static Screen home(Rpc rpc, Period period) {
        return rpc.ask("ui.home", Params.of(period)).screen();
    }

    private static Period months(String first, String last) {
        return Period.of(new MonthRange(YearMonth.parse(first), YearMonth.parse(last)));
    }

    /** What a screen says in lines of text that are not headings. */
    private static List<String> said(Screen screen) {
        return screen.blocks("text").stream().flatMap(b -> Shown.texts(b.get("lines")).stream()).toList();
    }

    /**
     * The dashboard of a calendar month is what it was before it took a period: named, it is the dashboard of
     * the clock in that month but for where it reloads from. Only the current month looks ahead, since that is
     * where looking ahead starts.
     */
    @Test
    void theDashboardOfAMonthIsTheSameNamedOrCurrentAndOnlyTheCurrentMonthLooksAhead() {
        for (String month : List.of("2023-03", "2025-05", "2022-08")) {
            Rpc rpc = Rpc.of(f.at(month + "-20T15:00:00Z"));
            Screen current = rpc.ask("ui.home").screen();
            Screen named = home(rpc, Period.of(YearMonth.parse(month)));
            assertEquals(List.of(current.subtitle(), current.blocks(), current.node().get("actions")),
                    List.of(named.subtitle(), named.blocks(), named.node().get("actions")), month);
            assertEquals(List.of("{}", Params.of(Period.of(YearMonth.parse(month))).toString()),
                    List.of(current.params().toString(), named.params().toString()), month);
        }
        Screen april = Rpc.of(f.at("2025-04-20T15:00:00Z")).ask("ui.home").screen();
        Screen fromMay = home(Rpc.of(f.at("2025-05-20T15:00:00Z")), Period.of(YearMonth.parse("2025-04")));
        String ahead = said(april).stream().filter(line -> line.startsWith("Discretionary by the end of"))
                .findFirst().orElseThrow();
        Function<Screen, List<JsonNode>> figures = screen -> screen.blocks().stream()
                .filter(b -> !b.get("type").stringValue().equals("text")).toList();
        assertEquals(List.of(figures.apply(april), said(april).stream().filter(line -> !line.equals(ahead)).toList()),
                List.of(figures.apply(fromMay), said(fromMay)));
    }

    /**
     * Several whole months are against the budget as the spending screen of the same period has them, so the
     * dashboard is checked against that screen and no figure is worked out here: every budget row, the three
     * headline numbers as the sums of those rows, under a plan discretionary as the table's row has it, and
     * what has no category. Before the plan: the first quarter of 2023, where budgets start in three
     * different months. Under it: February to April 2025.
     */
    @Test
    void theDashboardOfSeveralMonthsIsThePeriodAgainstTheBudgetAsTheSpendingScreenHasIt() {
        Map<Period, List<String>> stats = new LinkedHashMap<>();
        stats.put(months("2023-01", "2023-03"), List.of("Budgeted", "Spent", "Left", "Uncategorized"));
        stats.put(months("2025-02", "2025-04"), List.of("Discretionary", "Discretionary spent",
                "Discretionary left", "Budgeted", "Spent", "Left", "Uncategorized"));
        stats.forEach((period, labels) -> {
            Screen home = home(f.rpc, period);
            Screen table = over(period);
            String name = table.subtitle();
            assertEquals(List.of(name, labels), List.of(home.subtitle(), List.copyOf(home.stats().keySet())));

            List<Line> budgets = table.list().data().stream().filter(l -> !l.text("target").isEmpty()).toList();
            List<Line> rows = home.listWith("remaining").data();
            assertEquals(List.of(true, budgets.stream().map(Line::id).collect(Collectors.toSet())),
                    List.of(budgets.size() >= 4, rows.stream().map(Line::id).collect(Collectors.toSet())), name);
            for (Line row : rows) {
                Line same = table.list().row(row.id());
                assertEquals(List.of(same.text("category"), same.text("spent"), same.text("target"),
                        same.text("remaining"), same.style("remaining"), same.ref()),
                        List.of(row.text("category"), row.text("spent"), row.text("target"), row.text("remaining"),
                                row.style("remaining"), row.ref()), name);
            }
            List<Long> left = rows.stream().map(r -> r.cents("remaining")).toList();
            assertEquals(left.stream().sorted().toList(), left, "the most overspent first");
            assertEquals(Stream.of("target", "spent", "remaining")
                    .map(field -> budgets.stream().mapToLong(l -> l.cents(field)).sum()).toList(),
                    Stream.of("Budgeted", "Spent", "Left").map(home::stat).toList(), name);
            if (labels.contains("Discretionary")) {
                Line discretionary = table.list().totals().getFirst();
                assertEquals(List.of("Discretionary", discretionary.cents("target"), discretionary.cents("spent"),
                        discretionary.cents("remaining")), List.of(discretionary.text("category"),
                                home.stat("Discretionary"), home.stat("Discretionary spent"),
                                home.stat("Discretionary left")), name);
            }
            assertEquals(List.of(table.list().row("uncategorized").cents("spent"),
                    uncategorized(period) + " transactions"), List.of(home.stat("Uncategorized"),
                            home.stats().get("Uncategorized").get("note").stringValue()), name);
            // Nothing is rolled over and nothing is ahead: one line says where carry-over is.
            assertEquals(List.of("A period is shown without what rolled over: that is on the budget of a month."),
                    said(home).stream().filter(line -> !line.equals("Budgets, the most overspent first")
                            && !line.equals("Accounts") && !line.equals(HomeScreen.WAITING)).toList(), name);
            assertEquals(List.of("category", "spent", "target", "remaining"), home.listWith("remaining").fields());
        });
    }

    /** How many transactions of a period have no category and an amount. */
    private static long uncategorized(Period period) {
        return f.rpc.transactions(Params.of(period).with("uncategorized", true)).list().data().stream()
                .filter(l -> l.cents("amount") != 0).count();
    }

    /**
     * Any other period, and whole months that have no budget, are what was spent, by category, the largest
     * first: the rows and the total of the spending screen of the period.
     */
    @Test
    void theDashboardOfAnyOtherPeriodIsWhatWasSpentByCategoryAsTheSpendingScreenHasIt() {
        String byTheMonth = "The budget is by the month: a period of whole months is shown against it.";
        Period summer = months("2022-06", "2022-08");
        Map<Period, List<String>> says = new LinkedHashMap<>();
        says.put(WEEK, List.of(byTheMonth));
        says.put(CUSTOM, List.of(byTheMonth));
        says.put(summer, List.of("A period is shown without what rolled over: that is on the budget of a month.",
                "No budget is set in June 2022 – August 2022. To set one, open Budget and choose New budget."));
        says.forEach((period, lines) -> {
            Screen home = home(f.rpc.as("wide"), period);
            Screen table = over(period);
            String name = table.subtitle();
            assertEquals(List.of(name, List.of("Spending", "Uncategorized")),
                    List.of(home.subtitle(), List.copyOf(home.stats().keySet())));
            assertEquals(List.of(table.list().totals().getLast().cents("spent"),
                    table.list().row("uncategorized").cents("spent")),
                    List.of(home.stat("Spending"), home.stat("Uncategorized")), name);
            assertNull(home.listWith("remaining"), name);
            List<Line> rows = home.listWith("spent").data();
            Map<String, Long> spent = new HashMap<>();
            table.list().data().stream().filter(l -> l.category() != null)
                    .forEach(l -> spent.put(l.id(), l.cents("spent")));
            assertEquals(List.of(true, spent), List.of(!spent.isEmpty() && spent.size() <= 12,
                    rows.stream().collect(Collectors.toMap(Line::id, r -> r.cents("spent")))), name);
            List<Long> amounts = rows.stream().map(r -> r.cents("spent")).toList();
            assertEquals(amounts.stream().sorted((a, b) -> Long.compare(b, a)).toList(), amounts, "the largest first");
            rows.forEach(row -> assertEquals(table.list().row(row.id()).ref(), row.ref(), name));
            assertEquals(lines, said(home).stream().filter(line -> !line.equals("Spending by category")
                    && !line.equals("Accounts") && !line.equals(HomeScreen.WAITING)).toList(), name);
        });
    }

    /**
     * The accounts and the counts under them are of everything, whatever the period. The moves go by the
     * period's own length and stop where the samples do, at either end; each takes the dashboard's place.
     */
    @Test
    void theDashboardMovesByItsPeriodToEitherEndOfTheDataAndItsAccountsAreOfEverything() {
        Screen newest = f.rpc.ask("ui.home").screen();
        assertEquals(List.of("May 2025", List.of("import", "budget", "transactions", "range", "previous", "spending")),
                List.of(newest.subtitle(), newest.actionIds().subList(0, 6)));
        Shown april = f.rpc.follow(newest.call("previous"));
        assertEquals(List.of("replace", "April 2025", Period.of(YearMonth.parse("2025-04"))),
                List.of(april.nav(), april.screen().subtitle(), april.screen().period()));
        assertEquals(Period.of(YearMonth.parse("2025-05")),
                f.rpc.follow(april.screen().call("next")).screen().period(), "the month it came from, now by name");

        Screen first = home(f.rpc, Period.of(YearMonth.parse("2022-06")));
        assertEquals(List.of("import", "budget", "transactions", "range", "next", "spending"),
                first.actionIds().subList(0, 6));
        Screen quarter = home(f.rpc, months("2023-01", "2023-03"));
        assertEquals(List.of(months("2022-10", "2022-12"), months("2023-04", "2023-06")),
                List.of(f.rpc.follow(quarter.call("previous")).screen().period(),
                        f.rpc.follow(quarter.call("next")).screen().period()));
        assertEquals(List.of(first.actionIds().subList(0, 5),
                        List.of("import", "budget", "transactions", "range", "previous")),
                Stream.of(dates("2022-05-30", "2022-06-05"), dates("2025-05-26", "2025-06-01"))
                        .map(p -> home(f.rpc, p).actionIds().subList(0, 5)).toList());

        for (Screen other : List.of(first, quarter, home(f.rpc, WEEK))) {
            assertEquals(List.of(texts(newest.listWith("account")), newest.blocks("stats").getLast()),
                    List.of(texts(other.listWith("account")), other.blocks("stats").getLast()), other.subtitle());
        }
    }

    /**
     * What the dashboard opens, it opens in its period: the lists, a row of its budgets or categories, an
     * account, and the spending report, which of a month is the columns that end with it. The budget is of the
     * month the period ends in, and looking ahead is from the current month whatever the period.
     */
    @Test
    void whatTheDashboardOpensItOpensInItsPeriod() {
        Period august = Period.of(YearMonth.parse("2024-08"));
        for (Period period : List.of(august, months("2023-01", "2023-03"), WEEK)) {
            Screen home = home(f.rpc, period);
            String name = home.subtitle();
            Params in = Params.of(period);
            assertEquals(List.of(in.with("sort", "date").toString(),
                    in.with("uncategorized", true, "sort", "date").toString(),
                    "{\"month\":\"" + YearMonth.from(period.last()) + "\"}",
                    period.equals(august) ? "{\"month\":\"2024-08\"}" : in.toString(),
                    "{\"method\":\"screen.ahead\",\"params\":{}}"),
                    List.of(f.rpc.follow(home.call("transactions")).screen().params().toString(),
                            f.rpc.follow(home.call("uncategorized")).screen().params().toString(),
                            f.rpc.follow(home.call("budget")).screen().params().toString(),
                            f.rpc.follow(home.call("spending")).screen().params().toString(),
                            home.call("ahead").toString()), name);
            Line row = home.lists().getFirst().data().getFirst();
            Line account = home.listWith("account").row(ScreensFixture.CARD);
            assertEquals(List.of(in.with("category", row.category(), "sort", "date").toString(),
                    in.with("account", ScreensFixture.CARD, "sort", "date").toString()),
                    Stream.of(row, account).map(l -> f.rpc.follow(home.call("open"), l.ref()).screen().params()
                            .toString()).toList(), name);
        }
        // Without a period that is the current month: here the clock's, which is not the newest with anything.
        Rpc march = Rpc.of(f.at("2023-03-20T15:00:00Z"));
        Screen current = march.ask("ui.home").screen();
        assertEquals(List.of("2023-03", "2023-03", "{\"month\":\"2023-03\"}"),
                List.of(march.follow(current.call("transactions")).screen().month(),
                        march.follow(current.call("open"), current.listWith("account").data().getFirst().ref())
                                .screen().month(),
                        march.follow(current.call("spending")).screen().params().toString()));
    }

    private static List<List<String>> texts(ListView list) {
        return list.data().stream().map(Line::texts).toList();
    }

    /**
     * The dashboard's form is the one of every screen of a period: a named range at the clock's date or two
     * dates, each answered with the dashboard of that period in the place of the one shown.
     */
    @Test
    void theFormOfTheDashboardChoosesItsPeriod() {
        Rpc may = Rpc.of(f.at("2025-05-20T15:00:00Z"));
        LocalDate today = LocalDate.parse("2025-05-20");
        Screen home = may.ask("ui.home").screen();
        Form form = may.follow(home.call("range")).form();
        assertEquals(List.of("Period", List.of("The dates are read for a custom period only."),
                Map.of("range", "month", "from", "2025-05-01", "to", "2025-05-31")),
                List.of(form.title(), form.lines(), form.filled()));
        for (Named range : Named.values()) {
            Shown chosen = may.submit(form.submit(), Params.of("range", word(range), "from", "", "to", ""));
            assertEquals(List.of("replace", home(may, range.at(today))), List.of(chosen.nav(), chosen.screen()),
                    range.toString());
        }
        Shown custom = may.submit(form.submit(), Params.of("range", "custom", "from", "2024-07-20", "to",
                "2024-08-11"));
        assertEquals(List.of("replace", "ui.home", CUSTOM, "Jul 20, 2024 – Aug 11, 2024"),
                List.of(custom.nav(), custom.screen().source().get("method").stringValue(), custom.screen().period(),
                        custom.screen().subtitle()));
        // The form of the period shown starts from it, and says what is wrong beside the date.
        Form again = may.follow(custom.screen().call("range")).form();
        assertEquals(Map.of("range", "custom", "from", "2024-07-20", "to", "2024-08-11"), again.filled());
        Form refused = may.submit(again.submit(), Params.of("range", "custom", "from", "2024-08-11", "to",
                "2024-07-20")).form();
        assertEquals(List.of(Map.of("to", RangeForm.WRONG_WAY), again.submit()),
                List.of(refused.errors(), refused.submit()));
    }

    /** The screens that are of a period, each of one in the middle of the samples, by what they are. */
    private static Map<String, Screen> ofAPeriod(Rpc rpc) {
        Map<String, Screen> screens = new LinkedHashMap<>();
        screens.put("the dashboard", home(rpc, Period.of(YearMonth.parse("2024-08"))));
        screens.put("the dashboard of a quarter", home(rpc, months("2024-04", "2024-06")));
        screens.put("the budget", rpc.ask("screen.budget", Params.of("month", "2024-08")).screen());
        screens.put("spending by month", rpc.ask("screen.spending", Params.of("month", "2024-08")).screen());
        screens.put("spending by year", rpc.ask("screen.spending", BY_YEAR.with("year", 2023)).screen());
        screens.put("spending over a week", rpc.ask("screen.spending", Params.of(WEEK)).screen());
        screens.put("the list", rpc.transactions(Params.month("2024-08")));
        screens.put("the list of an account", rpc.transactions(Params.of(CUSTOM).with("account",
                ScreensFixture.CARD)));
        return screens;
    }

    /**
     * One key, one place (03 §4.3): after what a screen leads with come p, which opens the period form, and
     * [ and ], which move by the period's own length and say only which way: the subtitle says the period.
     * A key twice on a screen is refused where the screen is made.
     */
    @Test
    void everyScreenOfAPeriodHasThePeriodFormAndTheTwoMovesFirstAfterTheActionItLeadsWith() {
        ofAPeriod(f.rpc).forEach((name, screen) -> {
            // The dashboard leads with the three actions a phone shows (10 §5): importing a file, the budget
            // and all transactions. Every other screen leads with opening its row.
            List<String> leads = name.startsWith("the dashboard") ? List.of("u", "b", "t") : List.of("enter");
            assertEquals(List.of(Stream.concat(leads.stream(), Stream.of("p", "[", "]")).toList(),
                    List.of("Period", "Earlier", "Later")),
                    List.of(screen.keys().subList(0, leads.size() + 3), Stream.of("range", "previous", "next")
                            .map(screen::label).toList()), name);
            assertEquals("Period", f.rpc.follow(screen.call("range")).form().title(), name);
        });
    }

    /**
     * The budget is of a calendar month, so a month chosen in its form is that month's budget, and any other
     * period is the spending table of it, in the budget's place, which the form says; {@code b} there is the
     * budget of the month the period ends in, in the table's place.
     */
    @Test
    void aPeriodChosenOnTheBudgetIsAMonthsBudgetOrAnyOtherPeriodsSpendingWhereBComesBack() {
        Rpc may = Rpc.of(f.at("2025-05-20T15:00:00Z"));
        LocalDate today = LocalDate.parse("2025-05-20");
        Screen march = may.ask("screen.budget", Params.of("month", "2023-03")).screen();
        JsonNode action = march.action("range");
        assertEquals(List.of("Period", "p", "screen"), List.of(action.get("label").stringValue(),
                action.get("key").stringValue(), action.get("scope").stringValue()));
        Form form = may.follow(action.get("call")).form();
        assertEquals(List.of(List.of(BudgetScreen.OTHER_PERIODS, "The dates are read for a custom period only."),
                Map.of("range", "custom", "from", "2023-03-01", "to", "2023-03-31")),
                List.of(form.lines(), form.filled()));
        assertEquals("month", may.follow(may.ask("screen.budget").screen().call("range")).form().filled()
                .get("range"), "the budget of the clock's month is of this month");

        for (Named range : Named.values()) {
            Shown chosen = may.submit(form.submit(), Params.of("range", word(range), "from", "", "to", ""));
            Screen expected = range == Named.MONTH ? may.ask("screen.budget", Params.of("month", "2025-05")).screen()
                    : may.ask("screen.spending", Params.of(range.at(today))).screen();
            assertEquals(List.of("replace", expected), List.of(chosen.nav(), chosen.screen()), range.toString());
        }
        Shown april = may.submit(form.submit(),
                Params.of("range", "custom", "from", "2023-04-01", "to", "2023-04-30"));
        assertEquals(List.of("replace", may.ask("screen.budget", Params.of("month", "2023-04")).screen()),
                List.of(april.nav(), april.screen()));

        // Whole months are against the budget, without what rolled over; the week is spending alone.
        Period quarter = Period.of(new MonthRange(YearMonth.parse("2023-01"), YearMonth.parse("2023-03")));
        for (Period period : List.of(quarter, WEEK)) {
            Screen table = may.submit(form.submit(), Params.of("range", "custom", "from",
                    period.first().toString(), "to", period.last().toString())).screen();
            assertEquals(List.of("screen.spending", period, period.equals(quarter)),
                    List.of(table.source().get("method").stringValue(), table.period(),
                            table.list().has("remaining")));
            assertNull(table.list().fields().stream().filter(n -> n.equals("carry_in")).findFirst().orElse(null));
            assertEquals(List.of("Budget", "b"), List.of(table.label("budget"),
                    table.action("budget").get("key").stringValue()));
            Shown back = may.follow(table.call("budget"));
            assertEquals(List.of("replace", may.ask("screen.budget",
                    Params.of("month", YearMonth.from(period.last()).toString())).screen()),
                    List.of(back.nav(), back.screen()));
        }
        assertEquals(march, may.follow(over(quarter).call("budget")).screen());

        Form again = may.submit(form.submit(),
                Params.of("range", "custom", "from", "2023-04-30", "to", "2023-04-01")).form();
        assertEquals(List.of(Map.of("to", RangeForm.WRONG_WAY), form.submit(), form.lines()),
                List.of(again.errors(), again.submit(), again.lines()));
    }

    @Test
    void aPeriodNamedTwiceOrWronglyIsInvalidParams() {
        Map<String, List<Params>> refused = Map.of(
                "screen.transactions", List.of(Params.of("from", "2024-08-01"), Params.of("to", "2024-08-31"),
                        Params.of("from", "2024-08", "to", "2024-08-31"),
                        Params.of("from", "2024-02-30", "to", "2024-03-01"),
                        Params.of("from", "2024-08-31", "to", "2024-08-01"),
                        Params.of("from", 20240801, "to", 20240831),
                        Params.of("ref", Params.of("category", 4, "from", "2024-08-01"))),
                "screen.transactions.more", List.of(Params.of("sort", "date", "after", 200),
                        Params.of("from", "2024-08-01", "sort", "date", "after", 200)),
                "txn.search.form", List.of(Params.of(WEEK), Params.of("screen", Params.of("to", "2024-08-31"))),
                "txn.range.form", List.of(Params.of(WEEK), Params.of("screen", Params.of("to", "2024-08-31")),
                        Params.of("screen", Params.of(WEEK), "values", Params.of("from", "2024-08-12")),
                        Params.of("screen", Params.of(WEEK), "values", Params.of("range", "fortnight"))),
                "ui.home", List.of(Params.of("from", "2024-08-12"), Params.of(WEEK).with("nav", "push"),
                        Params.of("from", "2024-08-18", "to", "2024-08-12")),
                "home.range.form", List.of(Params.of(), Params.of("from", "2024-08-12"),
                        Params.of(WEEK).with("values", Params.of("range", "fortnight"))),
                "budget.range.form", List.of(Params.of(), Params.of("month", "2024-8"),
                        Params.of("month", "2024-08", "values", Params.of("range", "fortnight"))),
                "spending.range.form", List.of(Params.of(), Params.of("from", "2024-08-12"),
                        Params.of(WEEK).with("nav", "push"), Params.of(WEEK).with("values", Params.of("range", ""))),
                "screen.spending", List.of(Params.of("by", "week"), Params.of("by", "month"), Params.of("year", 2024),
                        Params.of("years", 2), BY_YEAR.with("month", "2024-08"), BY_YEAR.with("months", 2),
                        BY_YEAR.with("years", 0), BY_YEAR.with("years", 21), BY_YEAR.with("year", 0),
                        Params.of(WEEK).with("months", 2), BY_YEAR.with(Params.of(WEEK)),
                        Params.of("from", "2024-08-12"), Params.of("from", "2024-08-18", "to", "2024-08-12")));
        refused.forEach((method, calls) -> calls.forEach(params -> assertEquals(-32602,
                f.rpc.error(method, params).get("code").asInt(), method + " " + params)));
        assertEquals(List.of("y2005"), spending(BY_YEAR.with("years", 20, "year", 2005)).list().fields().subList(1, 2));
    }
}
