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

import budget.core.model.DomainException;
import budget.core.view.Action;
import budget.core.view.Action.Role;
import budget.core.view.Action.Scope;
import budget.core.view.Call;
import budget.core.view.Cell;
import budget.core.view.ClientContext;
import budget.core.view.Detail;
import budget.core.view.Download;
import budget.core.view.Form;
import budget.core.view.Formatters;
import budget.core.view.ListBlock;
import budget.core.view.ListBlock.Field;
import budget.core.view.ListBlock.Row;
import budget.core.view.Message;
import budget.core.view.Screen;
import budget.core.view.Stats;
import budget.core.view.Style;
import budget.core.view.Text;
import budget.core.view.UiResult;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Test-only methods that use every record of the protocol. All data is invented. */
final class Demo {
    private Demo() {}

    static MethodRegistry registry() {
        return new MethodRegistry(List.of(
                RpcMethod.of("demo.screen", NoParams.class, (p, c) -> UiResult.push(screen(c.size()))),
                RpcMethod.of("demo.form", NoParams.class,
                        (p, c) -> UiResult.none().withForm(form()).withMessage(Message.info("Pick a category."))),
                RpcMethod.of("demo.export", NoParams.class, (p, c) -> UiResult.none()
                        .withDownload(Download.of("budget.yaml", "application/yaml",
                                "categories: []\n".getBytes(StandardCharsets.UTF_8)))
                        .withMessage(Message.warn("Saved before the change."))),
                RpcMethod.of("demo.echo", Echo.class, (p, c) -> UiResult.reload()
                        .withMessage(Message.info(p.ref() + " " + p.refs() + " " + p.values() + " " + p.count()))),
                RpcMethod.of("demo.fail", Fail.class, (p, c) -> {
                    throw p.kind().equals("domain")
                            ? new DomainException("March 2026 has no budget yet.")
                            : new IllegalStateException("secret detail t4f2k");
                })));
    }

    record Echo(Map<String, Object> ref, List<Map<String, Object>> refs, Map<String, Object> values, Integer count) {}

    record Fail(String kind) {}

    static Screen screen(ClientContext.Size size) {
        int months = switch (size) {
            case COMPACT -> 2;
            case REGULAR -> 3;
            case WIDE -> 4;
        };
        List<Row> monthRows = new ArrayList<>();
        for (int i = 0; i < months; i++) {
            YearMonth m = YearMonth.of(2026, 3).minusMonths(months - 1 - i);
            long cents = 41_250 + 10_017L * i;
            monthRows.add(Row.data(null, null, List.of(Cell.of(Formatters.month(m)), Cell.of(Formatters.money(cents)))));
        }
        ListBlock byMonth = new ListBlock(List.of(
                new Field("month", "Month", Field.Role.TITLE, 1, Field.Align.LEFT),
                new Field("spent", "Spent", Field.Role.VALUE, 2, Field.Align.RIGHT)),
                monthRows, ListBlock.Select.NONE, null);

        Stats stats = new Stats(List.of(
                new Stats.Item("Budgeted", "An invented figure of what a month allows.",
                        Cell.of(Formatters.money(60_000)), null),
                new Stats.Item("Spent", "An invented figure with a meter beside it.",
                        Cell.meter(Formatters.percent(43_800, 60_000), Formatters.meter(43_800, 60_000), Style.WARN),
                        Formatters.money(43_800)),
                new Stats.Item("Remaining", "An invented figure in the style of a good one.",
                        Cell.of(Formatters.money(16_200), Style.GOOD), null)));

        ListBlock txns = new ListBlock(List.of(
                new Field("merchant", "Merchant", Field.Role.TITLE, 1, Field.Align.LEFT, true),
                new Field("amount", "Amount", Field.Role.VALUE, 2, Field.Align.RIGHT),
                new Field("category", "Category", Field.Role.SUBTITLE, 3, Field.Align.LEFT),
                new Field("date", "Date", Field.Role.STATUS, 4, Field.Align.LEFT),
                new Field("account", "Account", Field.Role.META, 5, Field.Align.LEFT),
                new Field("count", "Count", Field.Role.META, 6, Field.Align.RIGHT)),
                List.of(Row.group(cells(Formatters.date(LocalDate.of(2026, 3, 9)), "", "", "", "", "")),
                        Row.data("t1", Map.of("txn", "t1"), List.of(Cell.of("Corner Bakery"),
                                Cell.of(Formatters.money(-1_250), Style.BAD), Cell.of("Uncategorized", Style.MUTED),
                                Cell.of(Formatters.dateShort(LocalDate.of(2026, 3, 9))), Cell.of("Card"),
                                Cell.of(Formatters.count(2)))),
                        Row.data("t2", Map.of("txn", "t2"), cells("Paycheck", Formatters.money(250_000),
                                "Money in", Formatters.dateShort(LocalDate.of(2026, 3, 9)), "Checking", "")),
                        Row.total(cells("Total", Formatters.money(247_500), "", "", "", ""))),
                ListBlock.Select.MULTI, "No transactions this month.");

        Detail detail = new Detail(List.of(
                new Detail.Group(null, List.of(new Detail.Item("Account", Cell.of("Card")))),
                new Detail.Group("Sources", List.of(
                        new Detail.Item("File", Cell.of("card-2026-03.csv")),
                        new Detail.Item("Status", Cell.of("posted", Style.ACCENT))))));

        Text text = new Text(List.of(Cell.of("Two rows need a category."), Cell.of("Imported Mar 9.", Style.STRONG)));

        Call categorize = Call.of("txn.categorize.form");
        List<Action> actions = List.of(
                new Action("open", "Open", "Shows the transaction in full.", Role.PRIMARY, "enter", Scope.ROW,
                        Call.of("screen.transaction")),
                new Action("categorize", "Categorize", "Gives the transaction a category you choose.", Role.NORMAL,
                        "c", Scope.ROW, categorize),
                new Action("categorize_all", "Categorize all", "Gives every chosen transaction one category.",
                        Role.NORMAL, "a", Scope.SELECTION, categorize),
                new Action("hide", "Hide", "Takes the transaction out of every list and total.", Role.DESTRUCTIVE,
                        "x", Scope.ROW, Call.of("txn.hide")),
                new Action("previous", "Previous month", "Goes to February.", Role.PREVIOUS, "[", Scope.SCREEN,
                        Call.of("demo.screen", Map.of("month", "2026-02"))),
                new Action("next", "Next month", "Goes to April.", Role.NEXT, "]", Scope.SCREEN,
                        Call.of("demo.screen", Map.of("month", "2026-04"))));

        return new Screen(Call.of("demo.screen", Map.of("month", "2026-03")), "March 2026", "All accounts",
                List.of(stats, byMonth, txns, detail, text), actions, "2 uncategorized");
    }

    static Form form() {
        return new Form("Categorize", List.of(Cell.of("Corner Bakery " + Formatters.money(-1_250))), List.of(
                new Form.Field("note", "Note", Form.Field.Type.TEXT, "", null, false, null),
                new Form.Field("category", "Category", Form.Field.Type.CHOICE, "food", List.of(
                        new Form.Option("food", "Food", "most likely"),
                        new Form.Option("fun", "Fun", null)), true, null),
                new Form.Field("all", "Apply to similar", Form.Field.Type.TOGGLE, true, null, true, null),
                new Form.Field("amount", "Amount", Form.Field.Type.MONEY, "12.50", null, true, null),
                new Form.Field("month", "Month", Form.Field.Type.MONTH, "2026-03", null, true, null),
                new Form.Field("date", "Date", Form.Field.Type.DATE, "2026-02-30", null, true, "Not a date."),
                new Form.Field("file", "File", Form.Field.Type.FILE, null, null, false, null)),
                Call.of("txn.categorize", Map.of("ref", Map.of("txn", "t1"))), "Save", true);
    }

    static List<Cell> cells(String... texts) {
        return java.util.Arrays.stream(texts).map(Cell::of).toList();
    }
}
