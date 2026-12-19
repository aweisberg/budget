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
import static budget.core.view.screens.Labels.right;

import budget.core.app.BrowseService.FileSummary;
import budget.core.app.LedgerComparison;
import budget.core.app.ReparseService;
import budget.core.app.ReparseService.Newer;
import budget.core.view.Action;
import budget.core.view.Block;
import budget.core.view.Call;
import budget.core.view.Cell;
import budget.core.view.Formatters;
import budget.core.view.ListBlock;
import budget.core.view.ListBlock.Field.Role;
import budget.core.view.ListBlock.Row;
import budget.core.view.Screen;
import budget.core.view.Style;
import budget.core.view.Text;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * {@code screen.imports}: every file, newest received first. Above them, a notice when a format's parser is
 * newer than the one some file was read with, and what the newest reparse did. Reparse asks first.
 */
public final class ImportsScreen {
    public static final String METHOD = "screen.imports";

    private final ZoneId zone;

    public ImportsScreen(ZoneId zone) {
        this.zone = zone;
    }

    public Screen build(List<FileSummary> files, List<Newer> newer, Optional<ReparseService.Done> reparsed) {
        List<Block> blocks = new ArrayList<>();
        if (!newer.isEmpty()) {
            blocks.add(new Text(notice(newer)));
        }
        reparsed.ifPresent(r -> blocks.add(new Text(reparsed(r))));
        List<Row> rows = files.stream().map(f -> Row.data("f" + f.id(), Map.of("file", f.id()), List.of(
                Cell.of(f.name()), Labels.fileStatus(f.status()), Labels.orNone(f.accountName()),
                Cell.of(Labels.time(f.receivedAt(), zone)),
                f.rows() == null ? Labels.none() : Cell.of(Formatters.number(f.rows())),
                Labels.orNone(f.formatId())))).toList();
        ListBlock list = new ListBlock(List.of(
                elastic("file", "File", Role.TITLE, 1),
                field("state", "State", Role.STATUS, 2),
                field("account", "Account", Role.SUBTITLE, 3),
                field("received", "Received", Role.META, 4),
                right("rows", "Rows", Role.META, 5),
                field("format", "Format", Role.META, 6)),
                rows, ListBlock.Select.ROW, "No files are imported yet.");
        blocks.add(list);
        return new Screen(Call.of(METHOD), "Imports", null, blocks,
                List.of(Labels.importFiles(), ImportScreen.ofRow("Open"),
                        new Action("reparse", "Reparse",
                                "Reads every imported file again with today's parsers; shows what changes first.",
                                Action.Role.NORMAL, "R", Action.Scope.SCREEN, Call.of("import.reparse"))),
                files(files.size()));
    }

    private static List<Cell> notice(List<Newer> newer) {
        List<Cell> lines = new ArrayList<>();
        for (Newer n : newer) {
            lines.add(Cell.of("This version reads " + n.formatId() + " with a newer parser (version "
                    + n.parserVersion() + ") than " + files(n.files()) + " "
                    + Formatters.oneOrMany(n.files(), "was", "were") + " read with.", Style.WARN));
        }
        lines.add(Cell.of("Reparse shows what reading the files again would change."));
        return lines;
    }

    private List<Cell> reparsed(ReparseService.Done r) {
        List<Cell> lines = new ArrayList<>();
        lines.add(Cell.of("Last reparse, " + Labels.time(r.at(), zone) + ": " + files(r.files()) + " read again, "
                + (r.filesChanged() == 0 ? "all as before." : Formatters.counted(r.filesChanged(), "reads", "read")
                        + " differently."), Style.STRONG));
        if (r.added() + r.changed() + r.removed() > 0) {
            lines.add(Cell.of("Transactions: " + Formatters.number(r.added()) + " added, "
                    + Formatters.number(r.changed()) + " changed, " + Formatters.number(r.removed()) + " removed; "
                    + Formatters.number(r.ledger().before()) + " before, " + Formatters.number(r.ledger().after())
                    + " after."));
        }
        orphans(lines, r.ledger());
        return lines;
    }

    private static void orphans(List<Cell> lines, LedgerComparison.Counts ledger) {
        if (ledger.orphans() > 0) {
            lines.add(Cell.of(Formatters.counted(ledger.orphans(),
                    "decision is kept without its transaction, and applies again if it comes back.",
                    "decisions are kept without their transactions, and apply again if those come back."),
                    Style.WARN));
        }
    }

    /** {@code 1 file}, {@code 12 files}. */
    public static String files(int n) {
        return Formatters.counted(n, "file", "files");
    }
}
