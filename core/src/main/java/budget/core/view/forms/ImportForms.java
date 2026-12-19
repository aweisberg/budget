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

package budget.core.view.forms;

import budget.core.app.BrowseService.AccountChoice;
import budget.core.app.BrowseService.FileSummary;
import budget.core.app.ReparseService;
import budget.core.model.FileStatus;
import budget.core.view.Call;
import budget.core.view.Cell;
import budget.core.view.Form;
import budget.core.view.Form.Field;
import budget.core.view.Formatters;
import budget.core.view.Message;
import budget.core.view.Style;
import budget.core.view.screens.ImportScreen;
import budget.core.view.screens.ImportsScreen;
import budget.core.view.screens.Labels;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * {@code import.form}, the account choice of {@code import.assign}, and the confirmations of
 * {@code import.withdraw} and {@code import.reparse}, with what each says when done and what
 * {@code import.upload} says of the files it was sent.
 */
public final class ImportForms {
    private ImportForms() {}

    /**
     * {@code filesError} is set when the user sent no file. {@code claude} are the fields that say what
     * Claude is run with when the import leaves something for it; none where Claude is not set up.
     */
    public static Form upload(String filesError, List<Field> claude) {
        List<Cell> text = new ArrayList<>(
                List.of(Cell.of("One or more bank exports. Each file's format decides its account.")));
        if (!claude.isEmpty()) {
            text.add(Cell.of("Claude is asked about what the import leaves without a category, with what is "
                    + "chosen here. Where that is more transactions than the most, it is asked about the newest.",
                    Style.MUTED));
        }
        List<Field> fields = new ArrayList<>(
                List.of(new Field("files", "Files", Field.Type.FILES, null, null, true, filesError)));
        fields.addAll(claude);
        return new Form("Import files", text, fields, Call.of("import.upload"), "Import", false);
    }

    public static Form assign(FileSummary f, String formatId, List<AccountChoice> accounts, String error) {
        return new Form("Assign an account",
                List.of(Cell.of("More than one account reads " + formatId + ". Choose the one " + f.name()
                        + " belongs to.")),
                List.of(new Field("account", "Account", Field.Type.CHOICE, null,
                        accounts.stream().map(a -> new Form.Option(a.id(), a.name(), null)).toList(), true, error)),
                Call.of("import.assign", ImportScreen.ref(f.id())), "Assign", false);
    }

    public static Form withdraw(FileSummary f, int removed) {
        return new Form("Withdraw " + f.name() + "?", List.of(
                Cell.of(Formatters.transactions(removed) + " " + Formatters.oneOrMany(removed, "rests", "rest")
                        + " only on this file and will be removed."),
                Cell.of("The file stays archived. Importing it again brings it back.")),
                List.of(), Call.of("import.withdraw", ImportScreen.ref(f.id())), "Withdraw", true);
    }

    /** What a reparse would change, before it is asked for. */
    public static Form reparse(ReparseService.Preview preview) {
        List<Cell> text = new ArrayList<>();
        text.add(Cell.of("Every file that is not withdrawn is read again from the archive with the parsers of "
                + "this version. What reads differently is added to the history; nothing is deleted."));
        text.add(preview.changesNothing()
                ? Cell.of("Nothing would change: " + (preview.files() == 1 ? "the file reads" : "all "
                        + Formatters.number(preview.files()) + " files read") + " as before.", Style.STRONG)
                : Cell.of(Formatters.number(preview.filesChanged()) + " of " + ImportsScreen.files(preview.files())
                        + " " + reads(preview.filesChanged()) + " differently. Transactions: "
                        + Formatters.number(preview.added()) + " would be added, "
                        + Formatters.number(preview.changed()) + " changed, " + Formatters.number(preview.removed())
                        + " removed.", preview.removed() > 0 ? Style.WARN : Style.STRONG));
        text.add(Cell.of("A snapshot of the database is taken first."));
        return new Form("Reparse the imported files?", text, List.of(), Call.of("import.reparse"), "Reparse",
                preview.removed() > 0);
    }

    /** Short enough for a status line: the imports screen says the rest. */
    public static String reparsed(ReparseService.Report report) {
        ReparseService.Preview done = report.done();
        if (done.changesNothing()) {
            return "Reparsed " + ImportsScreen.files(done.files()) + ". " + Message.UNCHANGED;
        }
        int changed = done.transactionsChanged();
        return "Reparsed: " + Formatters.number(done.filesChanged()) + " of " + ImportsScreen.files(done.files())
                + " " + reads(done.filesChanged()) + " differently, " + Formatters.transactions(changed)
                + " changed.";
    }

    private static String reads(int files) {
        return Formatters.oneOrMany(files, "reads", "read");
    }

    public static String duplicate(Instant receivedAt, ZoneId zone) {
        return "This file was imported before, on " + Labels.time(receivedAt, zone) + ". " + Message.UNCHANGED;
    }

    /** What an upload says of its one file when the file is not accepted. */
    public static String notImported(FileStatus status) {
        return "Not imported: " + why(status) + ".";
    }

    /** The same of a file whose bytes were held: that it was sent before does not make it imported. */
    public static String sentBefore(Instant receivedAt, ZoneId zone, FileStatus status) {
        return "This file was sent before, on " + Labels.time(receivedAt, zone) + ", and is not imported: "
                + why(status) + ".";
    }

    private static String why(FileStatus status) {
        return switch (status) {
            case FAILED -> "it failed a check";
            case UNRECOGNIZED -> "no format reads it";
            case NEEDS_ACCOUNT -> "more than one account reads its format, and it waits to be assigned one";
            case WITHDRAWN -> "it is withdrawn";
            case ACCEPTED -> throw new IllegalArgumentException("an accepted file is imported");
        };
    }

    /** What an upload of several says when {@code left} of them are not accepted now, the refused among them. */
    public static String notImported(long left, int sent) {
        return Formatters.number(left) + " of " + ImportsScreen.files(sent) + " "
                + Formatters.oneOrMany(left, "was", "were") + " not imported.";
    }

    /** A file of several that was not imported, and why. */
    public static String refused(String name, String why) {
        return name + " was not imported: " + why;
    }

    public static String withdrawn(int removed) {
        return "Withdrawn. " + Formatters.transactions(removed) + " removed.";
    }

    /** Why a file in {@code status} cannot be assigned an account. */
    public static String notWaiting(FileStatus status) {
        return "Only a file that needs an account can be assigned one; this one is " + state(status) + ".";
    }

    /** Why a file in {@code status} cannot be withdrawn. */
    public static String notAccepted(FileStatus status) {
        return "Only an accepted file can be withdrawn; this one is " + state(status) + ".";
    }

    private static String state(FileStatus status) {
        return Labels.fileStatus(status).text().toLowerCase(Locale.ROOT);
    }

    public static final String NO_FILES = "Choose at least one file to import.";
    public static final String NO_ACCOUNT = "Choose an account.";
}
