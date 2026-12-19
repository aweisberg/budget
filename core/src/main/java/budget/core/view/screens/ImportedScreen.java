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

import budget.core.app.BrowseService.Imported;
import budget.core.app.BrowseService.ImportedFile;
import budget.core.app.ImportReport;
import budget.core.app.ImportReport.Dates;
import budget.core.app.ImportReport.Ledger;
import budget.core.budget.Period;
import budget.core.ingest.Severity;
import budget.core.model.FileStatus;
import budget.core.view.Action;
import budget.core.view.Call;
import budget.core.view.Cell;
import budget.core.view.Formatters;
import budget.core.view.ListBlock;
import budget.core.view.ListBlock.Field.Role;
import budget.core.view.ListBlock.Row;
import budget.core.view.Screen;
import budget.core.view.Stats;
import budget.core.view.Style;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.ToIntFunction;

/**
 * {@code screen.imported {files}}: the one report of an import of several files (02 §7). The totals over the
 * files it brought in, then a row for each file in the order imported, which opens the file's own report.
 * While something they added has no category, the way to the uncategorised transactions of their dates.
 */
public final class ImportedScreen {
    public static final String METHOD = "screen.imported";

    private final ZoneId zone;

    public ImportedScreen(ZoneId zone) {
        this.zone = zone;
    }

    public static Map<String, Object> params(List<Long> fileIds) {
        return Map.of("files", fileIds);
    }

    public Screen build(Imported imported) {
        List<ImportedFile> files = imported.files();
        List<ImportReport> imports = files.stream().filter(ImportedFile::imported).map(ImportedFile::report).toList();
        // A file that a reparse read again has no counts of its import (02 §8.1).
        List<Ledger> counts = imports.stream().map(ImportReport::ledger).filter(Objects::nonNull).toList();
        int added = sum(counts, Ledger::chargesAdded);
        int uncategorized = imported.uncategorized();
        Stats totals = new Stats(List.of(
                new Stats.Item("Files imported", "How many of the files chosen were read, checked and taken in.",
                        Cell.of(of(imports.size(), files.size())), null),
                ImportScreen.added(added),
                ImportScreen.known(sum(counts, Ledger::chargesKnown)),
                ImportScreen.pendingReplaced(sum(counts, Ledger::pendingReplaced)),
                ImportScreen.superseded(sum(counts, Ledger::chargesSuperseded)),
                new Stats.Item(Labels.UNCATEGORIZED, "Transactions these files added that wait for a category.",
                        Cell.of(Formatters.number(uncategorized), uncategorized > 0 ? Style.WARN : null), null)));

        List<Row> rows = new ArrayList<>();
        for (ImportedFile f : files) {
            rows.add(Row.data("i" + (rows.size() + 1), Map.of("file", f.file().id()), List.of(
                    Cell.of(f.file().name()),
                    f.held() ? Cell.of("Duplicate", Style.MUTED) : Labels.fileStatus(f.file().status()),
                    Labels.orNone(f.file().accountName()), result(f))));
        }
        ListBlock list = new ListBlock(List.of(
                elastic("file", "File", Role.TITLE, 1),
                field("state", "State", Role.STATUS, 2),
                field("account", "Account", Role.META, 4),
                elastic("result", "Result", Role.SUBTITLE, 3)),
                rows, ListBlock.Select.ROW, null);

        List<Action> actions = new ArrayList<>(List.of(ImportScreen.ofRow("Open")));
        if (uncategorized > 0) {
            // What is uncategorised was added by a file, and a file that added something has dates.
            List<Dates> dates = imports.stream().map(ImportReport::dates).filter(Objects::nonNull).toList();
            actions.add(Labels.uncategorized(new Period(
                    dates.stream().map(Dates::first).min(Comparator.naturalOrder()).orElseThrow(),
                    dates.stream().map(Dates::last).max(Comparator.naturalOrder()).orElseThrow())));
        }
        return new Screen(Call.of(METHOD, params(files.stream().map(f -> f.file().id()).toList())),
                "Import of " + ImportsScreen.files(files.size()), null, List.of(totals, list), actions,
                (imports.size() == files.size() ? ImportsScreen.files(files.size())
                        : of(imports.size(), files.size()) + " files") + " imported, "
                        + Formatters.transactions(added) + " added, "
                        + (uncategorized == 0 ? "none" : Formatters.number(uncategorized)) + " without a category");
    }

    /**
     * What sending one file came to: when it was received where it was in already, its counts where this
     * import brought it in, and for a file that is not in, sent now or before, what to do where it waits for an
     * account and otherwise the message of the first check it failed.
     */
    private Cell result(ImportedFile f) {
        if (f.held()) {
            return Cell.of("Imported before, on " + Labels.time(f.file().receivedAt(), zone));
        }
        if (f.imported()) {
            Ledger l = f.report().ledger();
            return l == null ? Labels.none() : Cell.of(Formatters.number(l.chargesAdded()) + " added, "
                    + Formatters.number(l.chargesKnown()) + " already known"
                    + some(l.pendingReplaced(), "pending replaced") + some(l.chargesSuperseded(), "superseded"));
        }
        if (f.file().status() == FileStatus.NEEDS_ACCOUNT) {
            return Cell.of("Open it to assign its account");
        }
        return f.report() == null ? Labels.none() : f.report().checks().stream()
                .filter(c -> !c.passed() && c.severity() == Severity.ERROR && !c.message().isEmpty()).findFirst()
                .map(c -> Cell.of(c.message())).orElseGet(Labels::none);
    }

    private static String some(int n, String what) {
        return n == 0 ? "" : ", " + Formatters.number(n) + " " + what;
    }

    private static String of(int part, int whole) {
        return Formatters.number(part) + " of " + Formatters.number(whole);
    }

    private static int sum(List<Ledger> counts, ToIntFunction<Ledger> count) {
        return counts.stream().mapToInt(count).sum();
    }
}
