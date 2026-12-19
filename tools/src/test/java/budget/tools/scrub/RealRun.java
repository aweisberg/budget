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

package budget.tools.scrub;

import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import budget.core.app.ImportReport;
import budget.core.app.ImportReport.Outcome;
import budget.core.ingest.FormatRegistry;
import budget.core.model.AccountConfig;
import budget.core.model.AccountType;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * What the runs over the user's own exports share: the folder, its files, the accounts of 09 §4, and how an
 * item reports. Everything an item prints or fails with is labels, check ids, line numbers, counts and
 * shapes: never a cell, a date, an amount or a file name. Each item writes its lines to the file named by
 * {@code budget.real.summary}, or to standard output.
 */
final class RealRun {
    static final String CHECKING = "bofa-checking";
    static final List<AccountConfig> ACCOUNTS = List.of(
            new AccountConfig(CHECKING, "BofA Checking", AccountType.CHECKING, "bofa-checking-csv"),
            new AccountConfig("citi-card", "Citi Card", AccountType.CREDIT_CARD, "citi-card-csv"),
            new AccountConfig("robinhood-card", "Robinhood Gold Card", AccountType.CREDIT_CARD, "robinhood-card-csv"),
            new AccountConfig("apple-card", "Apple Card", AccountType.CREDIT_CARD, "apple-card-csv"));

    private RealRun() {}

    /** What an item found: whether it held, one line of detail, and further lines. */
    record Result(boolean ok, String detail, List<String> more) {
        static Result of(boolean ok, String detail) {
            return new Result(ok, detail, List.of());
        }
    }

    /** The core's logger with its routine lines turned off. Whoever asks holds it, or the level is lost. */
    static Logger quiet() {
        Logger budget = Logger.getLogger("budget");
        budget.setLevel(Level.WARNING);
        return budget;
    }

    /** {@code $BUDGET_REAL_DATA}. The test that asks is skipped when it is not a folder. */
    static Path folder() {
        String env = System.getenv("BUDGET_REAL_DATA");
        assumeTrue(env != null && !env.isEmpty() && Files.isDirectory(Path.of(env)), "no BUDGET_REAL_DATA folder");
        return Path.of(env);
    }

    /** The folder's files in the order they were received. The test that asks is skipped when there are none. */
    static List<RealFile> files(Path folder, FormatRegistry registry) throws IOException {
        List<RealFile> files;
        try {
            files = RealFile.load(folder, registry);
        } catch (IOException e) {
            throw new IOException("the folder's files could not be read: " + e.getClass().getSimpleName());
        }
        assumeTrue(!files.isEmpty(), "BUDGET_REAL_DATA holds no files");
        return files;
    }

    /** Files not accepted, with their outcome and failed check ids and lines. */
    static List<String> refusals(Map<String, ImportReport> reports) {
        List<String> out = new ArrayList<>();
        reports.forEach((label, r) -> {
            if (r.outcome() != Outcome.ACCEPTED) {
                List<String> failed = r.checks() == null ? List.of() : r.checks().stream().filter(c -> !c.passed())
                        .map(c -> c.id() + (c.lineNo() == null ? "" : " line " + c.lineNo())).toList();
                out.add(label + " " + r.outcome() + (failed.isEmpty() ? "" : " (" + String.join(", ", failed) + ")"));
            }
        });
        return out;
    }

    /** Runs one item: writes its summary line, then fails if it did not hold. */
    static void item(String name, Callable<Result> body) {
        Result r;
        try {
            r = body.call();
        } catch (Exception | Error e) {
            StackTraceElement at = Arrays.stream(e.getStackTrace())
                    .filter(s -> s.getClassName().startsWith("budget.")).findFirst().orElse(null);
            r = Result.of(false, "stopped by " + e.getClass().getSimpleName()
                    + (at == null ? "" : " at " + at.getFileName() + ":" + at.getLineNumber()));
        }
        List<String> lines = new ArrayList<>();
        lines.add(name + ": " + (r.ok() ? "ok" : "FAILED") + ", " + r.detail());
        lines.addAll(r.more());
        summary(lines);
        if (!r.ok()) {
            fail(name + ": " + r.detail());
        }
    }

    private static void summary(List<String> lines) {
        String target = System.getProperty("budget.real.summary");
        if (target == null || target.isEmpty()) {
            lines.forEach(System.out::println);
            return;
        }
        try {
            Files.write(Path.of(target), lines, StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new IllegalStateException("cannot write the summary file", e);
        }
    }
}
