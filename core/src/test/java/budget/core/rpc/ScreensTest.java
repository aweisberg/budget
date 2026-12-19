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

import static budget.core.rpc.ScreenCases.ref;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.LogCapture;
import budget.core.Samples;
import budget.core.app.BrowseService;
import budget.core.app.BrowseService.Txn;
import budget.core.app.BrowseService.TxnQuery;
import budget.core.app.FixedCiti;
import budget.core.app.IngestService.Upload;
import budget.core.budget.Period;
import budget.core.ingest.formats.citi.CitiCardCsv;
import budget.core.rpc.Shown.Line;
import budget.core.rpc.Shown.ListView;
import budget.core.rpc.Shown.Screen;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;

/** The first screens through the dispatcher, over the golden fixture or, for changes, a fresh one. */
class ScreensTest {
    @TempDir
    static Path shared;
    static ScreensFixture f;

    @TempDir
    Path tmp;

    @BeforeAll
    static void build() {
        f = ScreensFixture.samples(shared);
    }

    @AfterAll
    static void close() {
        f.close();
    }

    @Test
    void monthsWalkToTheOldestAndBackKeepingSortAndFilter() {
        Screen screen = f.rpc.ask("screen.transactions",
                Params.of("account", "apple-card", "q", "a", "sort", "merchant")).screen();
        List<String> down = new ArrayList<>();
        for (String step : List.of("previous", "next")) {
            List<String> walked = new ArrayList<>();
            while (true) {
                JsonNode p = screen.params();
                assertEquals(List.of("apple-card", "a", "merchant"),
                        List.of(p.get("account").stringValue(), p.get("q").stringValue(), p.get("sort").stringValue()));
                walked.add(screen.month());
                JsonNode a = screen.action(step);
                if (a == null) {
                    break;
                }
                Shown r = f.rpc.follow(a.get("call"));
                assertEquals("replace", r.nav());
                screen = r.screen();
            }
            if (down.isEmpty()) {
                down = walked;
                assertEquals("2025-01", walked.getFirst());
                assertEquals("2022-06", walked.getLast());
            } else {
                assertEquals(down.reversed(), walked);
            }
            for (int i = 1; i < walked.size(); i++) {
                YearMonth a = YearMonth.parse(walked.get(i - 1));
                assertEquals(step.equals("previous") ? a.minusMonths(1) : a.plusMonths(1),
                        YearMonth.parse(walked.get(i)));
            }
        }
    }

    @Test
    void theTotalIsTheSumOfTheRows() {
        for (YearMonth m = YearMonth.of(2022, 6); !m.isAfter(YearMonth.of(2025, 5)); m = m.plusMonths(1)) {
            ListView list = f.rpc.ask("screen.transactions", Params.month(m)).screen().list();
            List<Line> data = list.data();
            long sum = data.stream().mapToLong(r -> r.cents("amount")).sum();
            long expected = f.browse.transactions(TxnQuery.of(Period.of(m))).stream()
                    .mapToLong(Txn::totalCents).sum();
            assertEquals(expected, sum, m.toString());
            List<Line> total = list.totals();
            assertEquals(data.isEmpty(), total.isEmpty(), m.toString());
            assertEquals(Searches.inTotals(data), total.stream().mapToLong(r -> r.cents("amount")).sum(),
                    m.toString());
        }
    }

    @Test
    void homeCountsLeaveOutWhatIsHiddenWhole() {
        Screen screen = f.rpc.ask("ui.home").screen();
        String shown = "SELECT COUNT(*) AS n FROM txn_current t JOIN txn_total tt ON tt.txn_key = t.key "
                + "WHERE tt.copies > 0";
        assertEquals(f.count("SELECT COUNT(*) AS n FROM txn_current") - 1, f.count(shown));
        // The month's totals come first; the counts over everything are the last stats.
        JsonNode stats = screen.blocks("stats").getLast().get("items");
        assertEquals(f.count(shown), Shown.number(stats.get(0).get("value")));
        assertEquals("Uncategorized, all months", stats.get(1).get("label").stringValue());
        assertEquals(f.count(shown + " AND (SELECT source = 'none' AND excluded_id IS NULL FROM txn_class k "
                        + "WHERE k.txn_key = t.key)"),
                Shown.number(stats.get(1).get("value")));
        assertEquals("warn", stats.get(1).get("value").get("style").stringValue());
        for (Line row : screen.lists().getLast().data()) {
            assertEquals(f.count(shown + " AND t.account_id = '" + row.id() + "'"), row.number("transactions"),
                    row.id());
        }
    }

    /**
     * One core, told of the end once, whose clock moves: without the line its dashboard is the one a core
     * told of nothing answers, at every size and of every period.
     */
    @Test
    void theDashboardLeadsWithWhatIsEndingFromSixtyDaysBeforeAndCountsByTheClockAsItMoves() {
        Instant end = Instant.parse("2023-05-18T15:00:00Z");
        ScreensFixture.SetClock clock = new ScreensFixture.SetClock(end);
        Rpc told = Rpc.of(f.at(clock, Optional.of(ScreenCases.certificate(end))));
        Rpc untold = Rpc.of(f.at(clock, Optional.empty()));
        String guide = "Guide, \"Renewing the server's certificate\": scripts/pki issue-server on the core's Mac.";
        Map<Integer, String> said = Map.of(61, "", 60, "",
                59, "Server certificate ends in 59 days (May 18, 2023). " + guide,
                1, "Server certificate ends in 1 day (May 18, 2023). " + guide,
                0, "Server certificate ends today (May 18, 2023). " + guide);
        List<Params> periods = List.of(Params.of(), Params.month("2023-03"),
                Params.of("from", "2023-01-01", "to", "2023-03-31"));
        said.forEach((days, line) -> {
            clock.set(end.minus(Duration.ofDays(days)));
            for (String size : List.of("compact", "regular", "wide")) {
                for (Params period : periods) {
                    String at = days + " days, " + size + ", " + period;
                    JsonNode with = told.as(size).response("ui.home", period);
                    JsonNode without = untold.as(size).response("ui.home", period);
                    if (!line.isEmpty()) {
                        ArrayNode blocks = (ArrayNode) with.get("result").get("screen").get("blocks");
                        assertEquals(Params.of("type", "text", "lines",
                                List.of(Params.of("text", line, "style", "warn"))).node(), blocks.remove(0), at);
                    }
                    assertEquals(without, with, at);
                }
            }
        });
    }

    @Test
    void provenanceListsBothCutsAndTheRemoval() {
        Screen both = f.rpc.ask("screen.transaction", ref(ScreenCases.overlapKey(f))).screen();
        List<Line> sources = both.lists().get(1).data();
        assertEquals(List.of("apple-card-csv-1-early.csv", "apple-card-csv-1-late.csv"),
                sources.stream().map(r -> r.text("file")).toList());
        assertEquals(List.of(2L, 4L), sources.stream().map(r -> r.ref().get("file").asLong()).toList());

        Screen removed = f.rpc.ask("screen.transaction", ref(ScreenCases.removedKey(f))).screen();
        assertTrue(removed.texts().getFirst().contains("removed"));
        Line last = removed.list().data().getLast();
        assertEquals(List.of("Removed", "Nov 25, 2026, 9:00 AM", "Withdrawal", "bofa-checking-csv-1-early.csv"),
                last.texts());
        assertEquals(ScreensFixture.BOFA_EARLY, last.ref().get("file").asLong());
    }

    @Test
    void uploadThroughTheDispatcher() {
        try (ScreensFixture e = ScreensFixture.empty(tmp)) {
            Params apple = ScreenCases.sent("apple.csv", Samples.bytes("apple-card-csv/1-late.csv"));
            Shown r = e.rpc.ask("import.upload", ScreenCases.upload(apple));
            assertEquals(1, e.count("SELECT COUNT(*) AS n FROM import_file"));
            assertEquals("push", r.nav());
            assertEquals("{\"method\":\"screen.import\",\"params\":{\"ref\":{\"file\":1}}}",
                    r.screen().source().toString());
            assertEquals("Accepted · Apple Card", r.screen().subtitle());

            for (Params bad : List.of(Params.of("name", "a.csv", "data_b64", "%%%"), Params.of("name", "a.csv"),
                    Params.of("data_b64", ""))) {
                assertEquals(-32602, e.rpc.error("import.upload", ScreenCases.upload(apple, bad)).get("code").asInt(),
                        bad.toString());
            }
            assertEquals(-32602, e.rpc.error("import.upload", Params.of("values", Params.of("files", apple)))
                    .get("code").asInt(), "one file that is not in a list");
            for (Params missing : List.of(ScreenCases.upload(), Params.of("values", Params.of()), Params.of())) {
                assertEquals("Choose at least one file to import.",
                        e.rpc.ask("import.upload", missing).form().errors().get("files"));
            }
            assertEquals(1, e.count("SELECT COUNT(*) AS n FROM import_file"));
        }
    }

    @Test
    void aFileThatAReparseReadAgainHasNoCountsOfItsImportAndIsStillOneOfTheImport() {
        try (ScreensFixture r = ScreensFixture.reparsed(tmp)) {
            Screen screen = r.rpc.ask("screen.imported", Params.of("files", List.of(1, 2))).screen();
            assertEquals(List.of("Accepted", "Accepted"), screen.list().column("state"));
            assertEquals("—", screen.list().lines().getFirst().text("result"));
            assertEquals("2 of 2", screen.statText("Files imported"));
            assertEquals(r.count("SELECT SUM(count) AS n FROM txn_current WHERE account_id = 'robinhood-card'"),
                    screen.statCount("Added"), "the other file's");
        }
    }

    @Test
    void anUploadOfOneFileWarnsUnlessTheFileIsAcceptedHoweverOftenItIsSent() {
        try (ScreensFixture e = ScreensFixture.empty(tmp)) {
            List<String> said = new ArrayList<>();
            for (int sent : List.of(0, 0, 2, 2, 3, 3, 4, 4)) {
                Upload file = ScreensFixture.SEVERAL.get(sent);
                JsonNode message = e.rpc.ask("import.upload",
                        ScreenCases.upload(ScreenCases.sent(file.name(), file.bytes()))).message();
                said.add(message == null ? null : message.get("level").stringValue() + ": "
                        + message.get("text").stringValue());
            }
            String before = "warn: This file was sent before, on Nov 1, 2026, 7:00 AM, and is not imported: ";
            String failed = "it failed a check.";
            String unrecognized = "no format reads it.";
            String waits = "more than one account reads its format, and it waits to be assigned one.";
            assertEquals(Arrays.asList(null,
                    "info: This file was imported before, on Nov 1, 2026, 7:00 AM. Nothing changed.",
                    "warn: Not imported: " + failed, before + failed,
                    "warn: Not imported: " + unrecognized, before + unrecognized,
                    "warn: Not imported: " + waits, before + waits), said);
        }
    }

    @Test
    void aFileSentAgainIsADuplicateOnlyWhereItIsAcceptedAndOtherwiseShowsItsOwnState() {
        try (ScreensFixture e = ScreensFixture.several(tmp)) {
            Screen first = e.rpc.ask("screen.imported", Params.of("files", ScreensFixture.SEVERAL_FILES)).screen();
            Params[] sent = ScreensFixture.SEVERAL.stream().map(u -> ScreenCases.sent(u.name(), u.bytes()))
                    .toArray(Params[]::new);
            Shown again = e.rpc.ask("import.upload", ScreenCases.upload(sent));
            assertEquals("{\"level\":\"warn\",\"text\":\"3 of 6 files were not imported.\"}",
                    again.message().toString());
            Screen screen = again.screen();
            assertEquals(List.of("Duplicate", "Duplicate", "Failed", "Unrecognized", "Needs account", "Duplicate"),
                    screen.list().column("state"));
            assertEquals(first.list().column("result").subList(2, 5), screen.list().column("result").subList(2, 5),
                    "a file that is not in says why, sent now or before");
            assertEquals("Open it to assign its account", screen.list().lines().get(4).text("result"));
            assertEquals("0 of 6", screen.statText("Files imported"));

            // Every file held and accepted: nothing is wrong, and nothing was added to look through.
            Shown held = e.rpc.ask("import.upload", ScreenCases.upload(sent[0], sent[1], sent[5]));
            assertNull(held.message());
            assertEquals(List.of("Duplicate", "Duplicate", "Duplicate"), held.screen().list().column("state"));
            assertEquals("0 of 3", held.screen().statText("Files imported"));
            assertEquals(0, held.screen().statCount("Added"));
            assertEquals(0, held.screen().statCount("Uncategorized"));
            assertEquals(List.of("open"), held.screen().actionIds());
        }
    }

    @Test
    void theFilesNotImportedCountThoseRefusedAndEachOfThoseIsNamedWithItsReason() {
        try (ScreensFixture e = ScreensFixture.several(tmp)) {
            e.rpc.ask("import.withdraw", Params.of("ref", Params.of("file", 1)).with("values", Params.of()));
            e.without("robinhood-card");
            Params[] sent = ScreensFixture.SEVERAL.stream().map(u -> ScreenCases.sent(u.name(), u.bytes()))
                    .toArray(Params[]::new);
            Shown r = e.rpc.ask("import.upload", ScreenCases.upload(sent[0], sent[1], sent[2]));
            assertEquals("2 of 3 files were not imported. " + ScreensFixture.ROBINHOOD.name()
                    + " was not imported: Account robinhood-card is not active.",
                    r.message().get("text").stringValue());
            assertEquals("warn", r.message().get("level").stringValue());
            assertEquals(List.of("Duplicate", "Failed"), r.screen().list().column("state"));

            assertEquals(ScreensFixture.ROBINHOOD.name() + " was not imported: Account robinhood-card is not active.",
                    e.rpc.error("import.upload", ScreenCases.upload(sent[1])).get("message").stringValue());
        }
    }

    @Test
    void severalFilesAnswerOneReportThatFollowsWhatIsDoneWithThem() {
        try (ScreensFixture e = ScreensFixture.empty(tmp)) {
            e.clock.set(Instant.parse("2026-11-09T14:00:00Z"));
            Params[] sent = ScreensFixture.SEVERAL.stream().filter(u -> u != ScreensFixture.ROBINHOOD)
                    .map(u -> ScreenCases.sent(u.name(), u.bytes())).toArray(Params[]::new);
            Shown r = e.rpc.ask("import.upload", ScreenCases.upload(sent));
            assertEquals("push", r.nav());
            assertEquals("{\"level\":\"warn\",\"text\":\"3 of 5 files were not imported.\"}", r.message().toString());
            Screen screen = r.screen();
            assertEquals("{\"method\":\"screen.imported\",\"params\":{\"files\":[1,2,3,4,5]}}",
                    screen.source().toString());
            assertEquals("Import of 5 files", screen.title());
            assertEquals(List.of("Accepted", "Failed", "Unrecognized", "Needs account", "Accepted"),
                    screen.list().column("state"));
            assertEquals("2 of 5", screen.statText("Files imported"));
            String charges = "SELECT SUM(count) AS n FROM txn_current";
            long added = e.count(charges);
            assertEquals(added, screen.statCount("Added"));
            long uncategorized = e.count("SELECT COUNT(*) AS n FROM txn_current t JOIN txn_class k "
                    + "ON k.txn_key = t.key WHERE k.source = 'none' AND t.status = 'posted'");
            assertTrue(uncategorized > 1 && uncategorized < added, "some of what was added is money in");
            assertEquals(uncategorized, screen.statCount("Uncategorized"));
            assertEquals("2 of 5 files imported, " + added + " transactions added, " + uncategorized
                    + " without a category", screen.status());
            assertEquals(List.of("open", "uncategorized"), screen.actionIds());
            Shown list = e.rpc.ask("screen.transactions", Params.from(screen.call("uncategorized").get("params")));
            assertEquals(uncategorized, list.screen().list().data().size());

            // A row opens its file's report, where the one that waits is given its account.
            Line waiting = screen.list().lines().get(3);
            Params file = Params.of("ref", waiting.ref());
            assertEquals("citi-invented.csv", e.rpc.ask("screen.import", file).screen().title());
            e.rpc.ask("import.assign", file.with("values", Params.of("account", "citi-card")));
            String diner = e.described("INVENTED DINER");
            Screen assigned = e.rpc.ask("screen.imported", Params.from(screen.params())).screen();
            assertEquals("3 of 5", assigned.statText("Files imported"));
            assertEquals(added + 1, assigned.statCount("Added"));
            assertEquals(uncategorized + 1, assigned.statCount("Uncategorized"), "what the assigned file added");
            List<String> listed = e.rpc.ask("screen.transactions",
                    Params.from(assigned.call("uncategorized").get("params"))).screen().list().ids();
            assertEquals(uncategorized + 1, listed.size());
            assertTrue(listed.contains(diner));
            e.decisions.setCategory(diner, e.category("Dining Out"));
            Screen after = e.rpc.ask("screen.imported", Params.from(screen.params())).screen();
            assertEquals(added + 1, after.statCount("Added"));
            assertEquals(uncategorized, after.statCount("Uncategorized"), "the diner's charge has its category");

            // The same files again, and one that is new: only that one is imported now.
            Shown again = e.rpc.ask("import.upload",
                    ScreenCases.upload(sent[0], ScreenCases.sent(ScreensFixture.ROBINHOOD.name(),
                            ScreensFixture.ROBINHOOD.bytes()), sent[4]));
            assertEquals(List.of("Duplicate", "Accepted", "Duplicate"),
                    again.screen().list().column("state"));
            assertNull(again.message());
            assertEquals("1 of 3", again.screen().statText("Files imported"));
            assertEquals(e.count(charges) - added - 1, again.screen().statCount("Added"));
        }
    }

    @Test
    void assignThenWithdraw() {
        try (ScreensFixture e = ScreensFixture.empty(tmp)) {
            e.offer("2026-11-23T14:00:00Z", ScreensFixture.NEEDS_ACCOUNT, "diner.csv");
            Params file = ref("file", 1);
            assertEquals(List.of("citi-card", "citi-card-2"),
                    e.rpc.ask("import.assign", file).form().options("account"));
            assertEquals("reload",
                    e.rpc.ask("import.assign", file.with("values", Params.of("account", "citi-card-2"))).nav());
            assertEquals("Accepted · Citi Card 2", e.rpc.ask("screen.import", file).screen().subtitle());
            assertEquals(1, e.count("SELECT COUNT(*) AS n FROM txn_current WHERE account_id = 'citi-card-2'"));

            assertEquals("1 transaction rests only on this file and will be removed.",
                    e.rpc.ask("import.withdraw", file).form().lines().getFirst());
            Shown done = e.rpc.ask("import.withdraw", file.with("values", Params.of()));
            assertEquals("reload", done.nav());
            assertEquals("Withdrawn. 1 transaction removed.", done.message().get("text").stringValue());
            assertEquals(0, e.count("SELECT COUNT(*) AS n FROM txn_current"));
            assertEquals("Withdrawn · Citi Card 2", e.rpc.ask("screen.import", file).screen().subtitle());
            assertEquals(-32000, e.rpc.error("import.withdraw", file).get("code").asInt());
        }
    }

    @Test
    void aFailedCheckThatNamesALineShowsTheFileThere() {
        try (ScreensFixture m = ScreensFixture.mistyped(tmp)) {
            Screen screen = m.rpc.ask("screen.import", ref("file", ScreensFixture.MISTYPED_FILE)).screen();
            assertEquals(List.of("stats", "detail", "detail", "text", "list", "text", "list"), screen.types());
            Map<String, JsonNode> lines = screen.group(CitiCardCsv.DATE
                    + " (error, line 10): date is not a valid MM/DD/YYYY");
            assertEquals(List.of("   7", "   8", "   9", "> 10", "  11", "  12", "  13"), List.copyOf(lines.keySet()));
            assertEquals("Cleared,05/09/2025,\"INVENTED FUEL STOP\",41.00,", lines.get("   9").stringValue());
            assertEquals("Cleared,13/45/2025,\"INVENTED TEA ROOM\",9.25,", Shown.text(lines.get("> 10")));
            assertEquals("strong", lines.get("> 10").get("style").stringValue());
            assertEquals("Cleared,05/06/2025,\"INVENTED   CAFE\",4.75,", lines.get("  11").stringValue());

            Shown again = m.rpc.ask("import.upload",
                    ScreenCases.upload(ScreenCases.sent("again.csv", ScreensFixture.MISTYPED)));
            assertEquals(screen.blocks(), again.screen().blocks(), "the report an upload answers has them too");
        }
    }

    @Test
    void anArchiveThatDoesNotGiveTheFileSaysSoInPlaceOfItsLinesAndInTheLog() throws IOException {
        String cannot = "The lines that the checks name cannot be shown: ";
        try (ScreensFixture m = ScreensFixture.mistyped(tmp); LogCapture logs = LogCapture.of(BrowseService.class)) {
            m.offer("2026-11-04T14:00:00Z", ScreensFixture.CAFES, "citi-invented.csv", ScreensFixture.CARD);
            Files.delete(m.archived(3));
            assertEquals(List.of("Checks", "History"), m.rpc.ask("screen.import", ref("file", 3)).screen().texts());
            assertEquals(List.of(), logs.warnings(), "a file whose checks name no line is not read");

            Path lost = m.archived(ScreensFixture.LOST_FILE);
            Screen gone = m.rpc.ask("screen.import", ref("file", ScreensFixture.LOST_FILE)).screen();
            assertEquals(List.of(cannot + "the archived file could not be read.", "Checks", "History"), gone.texts());
            assertEquals(1, gone.blocks("detail").size());
            assertEquals(List.of("file 2 could not be read from " + tmp.relativize(lost)), logs.warnings());
            assertInstanceOf(NoSuchFileException.class, logs.thrown().getFirst());

            Path kept = m.archived(ScreensFixture.MISTYPED_FILE);
            Files.setPosixFilePermissions(kept, PosixFilePermissions.fromString("rw-------"));
            Files.writeString(kept, "Not what was imported.\n");
            Screen changed = m.rpc.ask("screen.import", ref("file", ScreensFixture.MISTYPED_FILE)).screen();
            assertEquals(List.of(cannot + "the archived file is no longer the file that was imported.", "Checks",
                    "History"), changed.texts());
            assertEquals(1, changed.blocks("detail").size());
            assertEquals("file 1 at " + tmp.relativize(kept) + " is not the file that was imported, which had "
                    + ScreensFixture.MISTYPED.length + " bytes and sha256 "
                    + m.text("SELECT sha256 AS v FROM import_file WHERE id = 1"), logs.warnings().getLast());
        }
    }

    @Test
    void aCheckThatNamesALineTheFileDoesNotHaveSaysSo() {
        try (ScreensFixture e = ScreensFixture.started(tmp, FixedCiti.failing("INVENTED CAFE", 9))) {
            e.offer("2026-11-02T14:00:00Z", ScreensFixture.CAFES, "citi-invented.csv", ScreensFixture.CARD);
            e.reparse.reparse();
            assertEquals(List.of("stand-in (error, line 9): This file is no longer read.",
                    "Line 9 is past the end of the file, which has 4 lines.", "Checks", "History"),
                    e.rpc.ask("screen.import", ref("file", 1)).screen().texts());
        }
    }
}
