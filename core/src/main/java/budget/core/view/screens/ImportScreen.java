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

package budget.core.view.screens;

import static budget.core.view.screens.Labels.elastic;
import static budget.core.view.screens.Labels.field;

import budget.core.app.Archived;
import budget.core.app.BrowseService.FileDetail;
import budget.core.app.BrowseService.FileStateChange;
import budget.core.app.BrowseService.FileSummary;
import budget.core.app.CheckLines;
import budget.core.app.ImportReport;
import budget.core.ingest.Check;
import budget.core.ingest.Excerpt;
import budget.core.ingest.Severity;
import budget.core.model.FileStatus;
import budget.core.view.Action;
import budget.core.view.Block;
import budget.core.view.Call;
import budget.core.view.Cell;
import budget.core.view.Detail;
import budget.core.view.Detail.Item;
import budget.core.view.Formatters;
import budget.core.view.ListBlock;
import budget.core.view.ListBlock.Field.Role;
import budget.core.view.ListBlock.Row;
import budget.core.view.Screen;
import budget.core.view.Stats;
import budget.core.view.Style;
import budget.core.view.Text;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * {@code screen.import {ref: {file}}}: the file's stored import report, the lines of the file that its failed
 * checks name, its checks failures first, and its states over time. Offers to assign an account while it waits
 * for one, and to withdraw it while it is accepted.
 */
public final class ImportScreen {
    public static final String METHOD = "screen.import";
    private static final String NO_LINES = "The lines that the checks name cannot be shown: ";

    private final ZoneId zone;

    public ImportScreen(ZoneId zone) {
        this.zone = zone;
    }

    /** What a row that is an imported file opens, and a transaction's way to the file it came from. */
    static Action ofRow(String label) {
        return Labels.open(label, "Shows the imported file: what was read from it, its checks and its state.",
                Call.of(METHOD));
    }

    public static Map<String, Object> ref(long fileId) {
        return Map.of("ref", Map.of("file", fileId));
    }

    public Screen build(FileDetail d) {
        FileSummary f = d.file();
        ImportReport r = d.report();
        ImportReport.Ledger l = r == null ? null : r.ledger();
        Stats stats = new Stats(List.of(
                stat("Rows", "Rows of transactions the file holds, posted, pending and voided.",
                        r == null || r.rows() == null ? null : r.rows().total()),
                added(l == null ? null : l.chargesAdded()), known(l == null ? null : l.chargesKnown()),
                pendingReplaced(l == null ? null : l.pendingReplaced()),
                superseded(l == null ? null : l.chargesSuperseded())));

        List<Item> items = new ArrayList<>(List.of(
                new Item("File", Cell.of(f.name())),
                new Item("State", Labels.fileStatus(f.status())),
                new Item("Format", r == null || r.format() == null ? Cell.of("Not recognized", Style.WARN)
                        : Cell.of(r.format().id() + ", parser " + r.format().parserVersion())),
                new Item("Account", Labels.orNone(f.accountName())),
                new Item("Dates", r == null || r.dates() == null ? Labels.none()
                        : Cell.of(Formatters.dateRange(r.dates().first(), r.dates().last()))),
                new Item("Received", Cell.of(Labels.time(f.receivedAt(), zone)))));
        if (r != null && r.rows() != null) {
            items.add(new Item("Rows", Cell.of(Formatters.number(r.rows().posted()) + " posted, "
                    + Formatters.number(r.rows().pending()) + " pending, " + Formatters.number(r.rows().voided())
                    + " void")));
        }
        items.add(new Item("Archived as", Cell.of(d.archivePath())));
        if (r != null) {
            items.add(new Item("SHA-256", Cell.of(r.file().sha256())));
        }

        List<Row> checks = new ArrayList<>();
        for (Check c : r == null ? List.<Check>of() : r.checks()) {
            Cell result = c.passed() ? Cell.of("Passed", Style.GOOD)
                    : c.severity() == Severity.ERROR ? Cell.of("Failed", Style.BAD) : Cell.of("Warning", Style.WARN);
            checks.add(Row.data(c.id(), null, List.of(Cell.of(c.id()), result,
                    c.message().isEmpty() ? Labels.none() : Cell.of(c.message()),
                    c.lineNo() == null ? Labels.none() : Cell.of("Line " + Formatters.number(c.lineNo())))));
        }
        List<Row> states = new ArrayList<>();
        for (int i = 0; i < d.states().size(); i++) {
            FileStateChange s = d.states().get(i);
            states.add(Row.data("s" + (i + 1), null, List.of(Labels.fileStatus(s.status()),
                    Cell.of(Labels.time(s.at(), zone)), Cell.of(Labels.change(s.change())),
                    Labels.orNone(s.accountName()))));
        }

        List<Action> actions = new ArrayList<>();
        if (f.status() == FileStatus.NEEDS_ACCOUNT) {
            actions.add(new Action("assign", "Assign an account",
                    "Says which account this file is of, so that its transactions can be added.",
                    Action.Role.PRIMARY, "s", Action.Scope.SCREEN, Call.of("import.assign", ref(f.id()))));
        }
        if (f.status() == FileStatus.ACCEPTED) {
            actions.add(new Action("withdraw", "Withdraw",
                    "Removes this file's transactions; the file stays archived and can be imported again.",
                    Action.Role.DESTRUCTIVE, "w", Action.Scope.SCREEN, Call.of("import.withdraw", ref(f.id()))));
        }
        List<Block> blocks = new ArrayList<>(List.of(stats, new Detail(List.of(new Detail.Group(null, items)))));
        blocks.addAll(lines(d.lines()));
        blocks.addAll(List.of(new Text(List.of(Cell.of("Checks", Style.STRONG))),
                new ListBlock(List.of(field("check", "Check", Role.TITLE, 1),
                        field("result", "Result", Role.STATUS, 2),
                        elastic("message", "Message", Role.SUBTITLE, 3),
                        field("line", "Line", Role.META, 4)),
                        checks, ListBlock.Select.NONE, "No checks ran: the file was not parsed."),
                new Text(List.of(Cell.of("History", Style.STRONG))),
                new ListBlock(List.of(field("state", "State", Role.TITLE, 1),
                        field("when", "When", Role.STATUS, 2),
                        field("cause", "Cause", Role.SUBTITLE, 3),
                        field("account", "Account", Role.META, 4)),
                        states, ListBlock.Select.NONE, null)));
        return new Screen(Call.of(METHOD, ref(f.id())), f.name(),
                Labels.fileStatus(f.status()).text() + (f.accountName() == null ? "" : " · " + f.accountName()),
                blocks, actions, null);
    }

    /**
     * A block for each failed check that names a line, headed as the log heads the check so that it stands on
     * its own above the list of checks: the lines as labelled values, the label the number with its mark, so
     * that a client keeps both beside a line it has to break. One line in their place when the archive does
     * not give the file.
     */
    private static List<Block> lines(CheckLines lines) {
        return switch (lines) {
            case CheckLines.Shown(List<CheckLines.Named> named) -> named.stream().map(ImportScreen::lines).toList();
            case Archived.Lost lost -> List.of(new Text(List.of(Cell.of(switch (lost) {
                case UNREADABLE -> NO_LINES + "the archived file could not be read.";
                case CHANGED -> NO_LINES + "the archived file is no longer the file that was imported.";
            }, Style.WARN))));
        };
    }

    private static Block lines(CheckLines.Named named) {
        String title = named.check().heading();
        return switch (named.excerpt()) {
            case Excerpt.Lines(List<Excerpt.Line> lines) -> new Detail(List.of(new Detail.Group(title, lines.stream()
                    .map(l -> new Item(l.label(), l.named() ? Cell.of(l.text(), Style.STRONG) : Cell.of(l.text())))
                    .toList())));
            case Excerpt.PastEnd past -> new Text(List.of(Cell.of(title, Style.STRONG), Cell.of(past.sentence())));
        };
    }

    /** What an import did to the ledger, counted in charges (02 §4): one file's, or several added up. */
    static Stats.Item added(Integer charges) {
        return stat("Added", "Charges the import brought that no earlier file had.", charges);
    }

    static Stats.Item known(Integer charges) {
        return stat("Already known", "Charges in the import that an earlier file had brought before.", charges);
    }

    static Stats.Item pendingReplaced(Integer charges) {
        return stat("Pending replaced", "Pending charges that went when the import brought them posted.", charges);
    }

    static Stats.Item superseded(Integer charges) {
        return stat("Superseded", "Earlier charges that went: a newer file covers their dates without them.", charges);
    }

    private static Stats.Item stat(String label, String hint, Integer n) {
        return new Stats.Item(label, hint, n == null ? Labels.none() : Cell.of(Formatters.number(n)), null);
    }
}
