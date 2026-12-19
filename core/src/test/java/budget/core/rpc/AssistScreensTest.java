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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.app.AssistFailed;
import budget.core.app.AssistService;
import budget.core.app.AssistService.Job;
import budget.core.app.Assistant;
import budget.core.app.HeldAssistant;
import budget.core.app.IngestService.Upload;
import budget.core.rpc.ScreensFixture.Core;
import budget.core.rpc.Shown.Form;
import budget.core.rpc.Shown.Screen;
import budget.core.view.Formatters;
import budget.core.view.forms.ClaudeChoice;
import budget.core.view.forms.ProposalForms;
import budget.core.view.screens.Ending;
import budget.core.view.screens.HomeScreen;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;

/**
 * Claude's job where the user meets it (03 §7.1): an upload starts it, the import's report and the dashboard
 * say how it stands, and {@code assist.poll} puts the proposal in front of the user once. Each test imports
 * invented files into an empty home of its own.
 */
class AssistScreensTest {
    private static final Upload CHECKING = ScreensFixture.SEVERAL.get(0);
    private static final Upload NEEDS_ACCOUNT = ScreensFixture.SEVERAL.get(4);
    private static final Upload APPLE = ScreensFixture.SEVERAL.get(5);
    static final String POLL = "{\"after\":2,\"call\":{\"method\":\"assist.poll\",\"params\":{}}}";
    private static final String WAITS = "Claude's suggestions wait.";
    private static final String ONCE = """
            {"rules": [], "once": [{"txn": 1, "category": "Groceries", "why": "A grocer."}], "notes": ""}""";

    @TempDir
    Path tmp;

    private static Shown upload(Core core, Upload... files) {
        return core.rpc.ask("import.upload", ScreenCases.upload(List.of(files).stream()
                .map(u -> ScreenCases.sent(u.name(), u.bytes())).toArray(Params[]::new)));
    }

    /** How many posted transactions of the account the uncategorized list shows. */
    private static long uncategorized(ScreensFixture e, String account) {
        return e.count("SELECT COUNT(*) AS n FROM txn_current t JOIN txn_class k ON k.txn_key = t.key "
                + "WHERE k.source = 'none' AND t.status = 'posted' AND t.account_id = '" + account + "'");
    }

    /** The first line of the form that asks by hand, with that many transactions without a category. */
    private static String asks(long uncategorised) {
        return "Asks Claude about the transactions without a category, in every account: "
                + Formatters.number(uncategorised) + " now, the newest first, as many as Transactions at most says.";
    }

    private static String looking(long transactions) {
        return looking(HeldAssistant.STANDARD, transactions);
    }

    private static String looking(Assistant.With with, long transactions) {
        return "Claude " + ClaudeChoice.said(with) + " is looking at " + Formatters.transactions(transactions) + ".";
    }

    @Test
    void anImportStartsTheJobItsReportAndTheDashboardSayHowItStandsAndTheProposalIsPushedOnce() {
        try (ScreensFixture e = ScreensFixture.empty(tmp)) {
            Core core = e.withClaude();
            Screen report = upload(core, CHECKING).screen();
            long asked = uncategorized(e, "bofa-checking");
            assertTrue(asked > 1);
            assertEquals(List.of(looking(asked)), report.ofClaude());
            assertEquals("text", report.types().getFirst(), "the job is said first");
            assertEquals(Optional.of(POLL), report.refresh());
            assertEquals("assist.cancel", report.call("stop").get("method").stringValue());
            Screen home = core.rpc.ask("ui.home").screen();
            assertEquals(List.of(List.of(looking(asked)), Optional.of(POLL)),
                    List.of(home.ofClaude(), home.refresh()));
            Ending today = ScreenCases.certificate(ProtocolGoldenTest.CLOCK.instant());
            List<List<String>> led = Rpc.of(core.toldOf(today)).ask("ui.home").screen().blocks().stream().limit(2)
                    .map(b -> Shown.texts(b.get("lines"))).toList();
            assertTrue(led.get(0).getFirst().startsWith("Server certificate ends today"), led.toString());
            assertEquals(List.of(looking(asked)), led.get(1), "what is ending is said before the job");
            assertEquals("none", core.rpc.follow(report.node().get("refresh").get("call")).nav());

            // While it asks, another import starts none, and its report says so.
            Job asking = core.assist.job();
            core.claude.question();
            Screen second = upload(core, APPLE).screen();
            assertEquals(List.of("Claude was not asked about this import: it was busy with an earlier one."),
                    second.ofClaude());
            assertEquals(List.of(Optional.empty(), false),
                    List.of(second.refresh(), second.actionIds().contains("stop")));
            assertEquals(asking, core.assist.job());

            core.claude.answer(ONCE);
            core.settled();
            Shown pushed = core.rpc.ask("assist.poll");
            assertEquals(List.of("push", "Suggested by Claude"), List.of(pushed.nav(), pushed.screen().title()));
            assertEquals("reload", core.rpc.ask("assist.poll").nav());
            for (Screen now : List.of(core.rpc.again(report), core.rpc.again(home))) {
                assertEquals(List.of(List.of(WAITS), Optional.empty()), List.of(now.ofClaude(), now.refresh()));
                assertEquals(pushed.screen(), core.rpc.follow(now.call("suggestions")).screen());
            }
            assertEquals(second.ofClaude(), core.rpc.again(second).ofClaude(),
                    "the import that was passed over still says so");
        }
    }

    private static final List<String> CHOICES = List.of("model", "effort", "timeout_seconds", "max_transactions");

    /** What the form's four fields of Claude hold, in the order of {@link #CHOICES}. */
    private static List<String> chosen(Shown.Form form) {
        return CHOICES.stream().map(form.filled()::get).toList();
    }

    @Test
    void theImportFormChoosesWhatClaudeIsRunWithAndAnImportThatSendsNoneOfItLeavesTheChoiceAsItIs() {
        try (ScreensFixture e = ScreensFixture.empty(tmp)) {
            assertEquals(List.of("files"), e.rpc.ask("import.form").form().fields(),
                    "without Claude there is nothing to choose");
            Core core = e.withClaude();
            Shown.Form form = core.rpc.ask("import.form").form();
            assertEquals(Stream.concat(Stream.of("files"), CHOICES.stream()).toList(), form.fields());
            assertEquals(List.of("opus", "high", "600", "100"), chosen(form));
            assertEquals(List.of(Assistant.MODELS, Assistant.EFFORTS),
                    List.of(form.options("model"), form.options("effort")));
            Params file = ScreenCases.sent(CHECKING.name(), CHECKING.bytes());

            Shown.Form refused = core.rpc.ask("import.upload", Params.of("values", Params.of("files", List.of(file),
                    "model", "opus", "effort", "--dangerous", "timeout_seconds", "soon", "max_transactions", "0")))
                    .form();
            assertEquals(Map.of("effort", ClaudeChoice.NO_EFFORT, "timeout_seconds", ClaudeChoice.NO_SECONDS,
                    "max_transactions", ClaudeChoice.NO_MOST), refused.errors());
            assertEquals(List.of("opus", "--dangerous", "soon", "0"), chosen(refused), "the form holds what was sent");
            assertEquals(0L, e.count("SELECT COUNT(*) AS n FROM txn_current"), "and nothing is imported");
            assertEquals(chosen(form), chosen(core.rpc.ask("import.form").form()), "or chosen");

            Assistant.With few = new Assistant.With("sonnet", "max", Duration.ofSeconds(45), 2);
            Screen report = core.rpc.ask("import.upload", Params.of("values", Params.of("files", List.of(file),
                    "model", "sonnet", "effort", "max", "timeout_seconds", "45", "max_transactions", "2"))).screen();
            long more = uncategorized(e, "bofa-checking") - 2;
            assertEquals(List.of(looking(few, 2), more + " more wait: Claude is asked about the newest 2 at a time."),
                    report.ofClaude());
            assertEquals(few, core.claude.question().with());
            assertTrue(core.assist.cancel());
            upload(core, APPLE);
            assertEquals(few, core.claude.question().with(), "as budget import sends it: with none of the four");
            assertEquals(List.of("sonnet", "max", "45", "2"), chosen(core.rpc.ask("import.form").form()));
            assertEquals(chosen(form), chosen(e.withClaude().rpc.ask("import.form").form()),
                    "a core that is started again holds what core.yaml says");
        }
    }

    /**
     * Each bound of the two numbers on the form that asks by hand, and what is no whole number. What says how
     * many more wait follows the number chosen: the form, what would be sent, and the job's line.
     */
    @Test
    void theTimeLimitAndTheMostTransactionsAreWholeNumbersInTheirRangesAndWhatWaitsFollowsTheNumber() {
        try (ScreensFixture e = ScreensFixture.empty(tmp)) {
            Core core = e.withClaude();
            upload(e.restarted(), CHECKING);
            long all = uncategorized(e, "bofa-checking");
            Form form = core.rpc.ask("assist.ask").form();
            assertEquals(CHOICES, form.fields());
            assertEquals(List.of("Time limit (seconds)", "Transactions at most"), CHOICES.subList(2, 4).stream()
                    .map(name -> form.field(name).get("label").stringValue()).toList());
            List<String> never = List.of("-5", "1.5", "soon", "", "1e2", "99999999999");
            Map.of("timeout_seconds", List.of(ClaudeChoice.NO_SECONDS, "0", "3601"),
                    "max_transactions", List.of(ClaudeChoice.NO_MOST, "0", "1001")).forEach((field, its) -> {
                for (String typed : Stream.concat(its.stream().skip(1), never.stream()).toList()) {
                    Form refused = core.rpc.submit(form, field, typed).form();
                    assertEquals(List.of(Map.of(field, its.getFirst()), typed),
                            List.of(refused.errors(), refused.filled().get(field)), field + " " + typed);
                }
            });
            assertEquals(List.of("Type a whole number of seconds, from 1 to 3600.",
                    "Type a whole number of transactions, from 1 to 1000."),
                    List.of(ClaudeChoice.NO_SECONDS, ClaudeChoice.NO_MOST));
            assertTrue(core.claude.unasked(), "nothing is asked");
            assertEquals(Optional.of(HeldAssistant.STANDARD), core.assist.chosen(), "or chosen");

            Assistant.With least = new Assistant.With("opus", "high", Duration.ofSeconds(1), 1);
            assertEquals("Claude is asked about 1 transaction.",
                    core.rpc.submit(form, "timeout_seconds", "1", "max_transactions", " 1 ").said());
            assertEquals(least, core.claude.question().with());
            String waits = Formatters.number(all - 1) + " more wait";
            assertEquals(List.of(looking(least, 1), waits + ": Claude is asked about the newest 1 at a time."),
                    core.rpc.ask("screen.patterns").screen().ofClaude());
            assertTrue(core.assist.cancel());
            Form newest = core.rpc.ask("assist.ask").form();
            assertEquals(List.of("opus", "high", "1", "1"), chosen(newest));
            assertEquals(form.lines(), newest.lines(), "the form leaves the number to its field");
            assertEquals("1 transaction without a category, the newest: " + waits,
                    core.rpc.ask("assist.shown").screen().status());

            assertEquals("Claude is asked about " + Formatters.transactions(all) + ".",
                    core.rpc.submit(newest, "timeout_seconds", "3600", "max_transactions", "1000").said());
            assertEquals(new Assistant.With("opus", "high", Duration.ofSeconds(3600), 1000),
                    core.claude.question().with());
            assertTrue(core.assist.cancel());
        }
    }

    @Test
    void thePatternsScreenShowsWhatWouldBeSentAndAsksByHandSayingWhatBecomesOfQuestionsThatWait() {
        try (ScreensFixture e = ScreensFixture.empty(tmp)) {
            Core core = e.withClaude();
            for (String method : List.of("assist.ask", "assist.shown")) {
                assertEquals(AssistService.NOTHING_UNCATEGORISED,
                        core.rpc.error(method, Params.of()).get("message").stringValue());
            }
            upload(e.restarted(), CHECKING);
            long all = uncategorized(e, "bofa-checking");
            assertEquals(List.of("open"), e.rpc.ask("screen.patterns").screen().actionIds(),
                    "without Claude there is nothing to ask");
            assertEquals(AssistService.NOT_SET_UP,
                    e.rpc.error("assist.ask", Params.of()).get("message").stringValue());

            Screen patterns = core.rpc.ask("screen.patterns").screen();
            assertEquals(List.of("open", "ask", "sent"), patterns.actionIds());
            Screen sent = core.rpc.follow(patterns.call("sent")).screen();
            String about = Formatters.transactions(all) + " without a category";
            assertEquals(List.of("What Claude would be sent", about), List.of(sent.title(), sent.status()));
            Form form = core.rpc.follow(patterns.call("ask")).form();
            assertEquals(List.of(asks(all)), form.lines());
            assertEquals("Asks Claude about the one transaction without a category.",
                    ProposalForms.askByHand(1, null, List.of()).text().getFirst().text());
            assertEquals(CHOICES, form.fields());
            assertTrue(core.claude.unasked(), "neither looking nor the form sends anything");

            Assistant.With chosen = HeldAssistant.with("haiku", "medium");
            assertEquals("Claude is asked about " + Formatters.transactions(all) + ".",
                    core.rpc.submit(form, "model", chosen.model(), "effort", chosen.effort()).said());
            HeldAssistant.Question asked = core.claude.question();
            assertEquals(chosen, asked.with());
            List<String> whole = new ArrayList<>(List.of("System prompt"));
            asked.system().lines().forEach(whole::add);
            whole.add("Prompt");
            asked.prompt().lines().forEach(whole::add);
            assertEquals(whole, sent.texts().subList(1, sent.texts().size()), "what was shown is what is sent");
            Screen asking = core.rpc.again(patterns);
            assertEquals(List.of(List.of(looking(chosen, all)), Optional.of(POLL)),
                    List.of(asking.ofClaude(), asking.refresh()));
            assertEquals(AssistService.BUSY, core.rpc.error("assist.ask", Params.of()).get("message").stringValue());

            core.claude.answer("""
                    {"rules": [], "once": [], "notes": "",
                     "questions": [{"txns": [1], "question": "What is this?"}]}""");
            core.settled();
            assertEquals(List.of(WAITS), core.rpc.again(patterns).ofClaude());
            assertEquals(List.of(asks(all), "The suggestions that "
                    + "wait give way to what comes back: 1 open question goes, and any answer you have not sent."),
                    core.rpc.ask("assist.ask").form().lines());
        }
    }

    /** The actions of a screen that start a job by hand: asking about the uncategorised, a review of the rules. */
    private static List<JsonNode> starts(Screen screen) {
        return Stream.of("ask", "review").map(screen::action).filter(Objects::nonNull).toList();
    }

    /**
     * Asking is offered where the uncategorised are (WP-55): on the dashboard after {@code Uncategorized}, on
     * a list narrowed to them after its first action, and on the patterns screen, the one action with the
     * one call, while Claude is set up, something is uncategorised and no job asks. The dashboard offers the
     * review of the rules as the rules screen does, wherever Claude is set up, and says under its tiles where
     * the uncategorised get a category.
     */
    @Test
    void askingIsOfferedOnTheDashboardAndAListOfTheUncategorizedAsOnThePatternsScreen() {
        try (ScreensFixture e = ScreensFixture.empty(tmp)) {
            Core core = e.withClaude();
            Params list = Params.of("uncategorized", true);
            Function<Rpc, List<Screen>> three = rpc -> List.of(rpc.ask("screen.patterns").screen(),
                    rpc.ask("ui.home").screen(), rpc.transactions(list));
            JsonNode review = core.rpc.ask("screen.rules").screen().action("review");
            assertEquals(List.of(List.of(), List.of(review), List.of()), three.apply(core.rpc).stream()
                    .map(AssistScreensTest::starts).toList(), "nothing is uncategorized yet");

            upload(e.restarted(), CHECKING);
            List<Screen> offered = three.apply(core.rpc);
            JsonNode ask = offered.getFirst().action("ask");
            assertEquals(List.of("Ask Claude", "T", "{\"method\":\"assist.ask\",\"params\":{}}"),
                    List.of(ask.get("label").stringValue(), ask.get("key").stringValue(), ask.get("call").toString()));
            assertEquals(List.of(List.of(ask), List.of(ask, review), List.of(ask)),
                    offered.stream().map(AssistScreensTest::starts).toList());
            Screen home = offered.get(1);
            assertEquals(List.of("uncategorized", "ask", "rules", "review"), home.actionIds().stream()
                    .filter(id -> Set.of("uncategorized", "ask", "rules", "review").contains(id)).toList());
            assertEquals(List.of("open", "ask"), offered.get(2).actionIds().subList(0, 2));
            assertTrue(home.texts().contains(HomeScreen.WAITING_OR_ASK), home.texts().toString());
            assertEquals(List.of(), starts(core.rpc.transactions(Params.of())), "a list of everything");

            // Without Claude none is offered, and the line names the ways there are.
            assertEquals(List.of(List.of(), List.of(), List.of()),
                    three.apply(e.rpc).stream().map(AssistScreensTest::starts).toList());
            assertTrue(e.rpc.ask("ui.home").screen().texts().contains(HomeScreen.WAITING));

            // While a job asks there is nothing to ask, and a review can still be started.
            core.rpc.submit(core.rpc.follow(ask.get("call")).form());
            core.claude.question();
            List<Screen> asking = three.apply(core.rpc);
            assertEquals(List.of(List.of(), List.of(review), List.of()),
                    asking.stream().map(AssistScreensTest::starts).toList());
            assertTrue(asking.get(1).texts().contains(HomeScreen.WAITING));
            assertTrue(core.assist.cancel());
            core.settled();
            assertEquals(offered.stream().map(AssistScreensTest::starts).toList(),
                    three.apply(core.rpc).stream().map(AssistScreensTest::starts).toList());

            // With everything in a category the dashboard has no line of it.
            Screen empty = core.rpc.ask("ui.home", Params.month("2020-01")).screen();
            assertTrue(Stream.of(HomeScreen.WAITING, HomeScreen.WAITING_OR_ASK).noneMatch(empty.texts()::contains));
        }
    }

    @Test
    void anImportWhileAProposalWaitsAsksAboutBothAndTheAnswerTakesItsPlace() {
        try (ScreensFixture e = ScreensFixture.empty(tmp)) {
            Core core = e.withClaude();
            upload(core, CHECKING);
            core.claude.question();
            core.claude.answer(ONCE);
            core.settled();
            assertEquals("push", core.rpc.ask("assist.poll").nav());
            Screen first = core.rpc.ask("screen.proposal").screen();

            Screen report = upload(core, APPLE).screen();
            long both = uncategorized(e, "bofa-checking") + uncategorized(e, "apple-card");
            assertEquals(List.of(looking(both)), report.ofClaude());
            assertEquals(List.of(looking(both), WAITS), core.rpc.ask("ui.home").screen().ofClaude());
            Screen waiting = core.rpc.ask("screen.proposal").screen();
            assertEquals(List.of(List.of(looking(both)), Optional.of(POLL)),
                    List.of(waiting.ofClaude(), waiting.refresh()),
                    "the proposal says that Claude is asked meanwhile");
            assertEquals(first.blocks(), waiting.blocks().subList(1, waiting.blocks().size()),
                    "and waits as it was until the answer");

            core.claude.question();
            core.claude.answer("""
                    {"rules": [], "once": [], "notes": "Nothing I can tell."}""");
            core.settled();
            Shown pushed = core.rpc.ask("assist.poll");
            assertEquals("push", pushed.nav());
            assertTrue(pushed.screen().texts().contains("Nothing I can tell."), "the second answer's");
            assertEquals(List.of(WAITS), core.rpc.again(report).ofClaude());
        }
    }

    @Test
    void stoppingClaudeLeavesNothingToSayAndAFailureIsSaidUntilItIsCleared() {
        try (ScreensFixture e = ScreensFixture.empty(tmp)) {
            Core core = e.withClaude();
            Screen report = upload(core, CHECKING).screen();
            assertEquals("Claude was stopped.", core.rpc.follow(report.call("stop")).said());
            core.settled();
            assertEquals("Claude was not asking.", core.rpc.ask("assist.cancel").said());
            Screen stopped = core.rpc.again(report);
            assertEquals(List.of(List.of(), Optional.empty(), false),
                    List.of(stopped.ofClaude(), stopped.refresh(), stopped.actionIds().contains("stop")));
            assertEquals("reload", core.rpc.ask("assist.poll").nav());

            core.claude.fail(new AssistFailed("The program could not be started.", "no such file"));
            Screen failing = upload(core, APPLE).screen();
            core.settled();
            assertEquals("reload", core.rpc.follow(failing.node().get("refresh").get("call")).nav());
            String why = "Claude could not be asked. The program could not be started.";
            assertEquals(List.of(List.of(why), Optional.empty()),
                    List.of(core.rpc.again(failing).ofClaude(), core.rpc.again(failing).refresh()));
            Screen home = core.rpc.ask("ui.home").screen();
            assertEquals(List.of(why), home.ofClaude());
            assertEquals("Cleared.", core.rpc.submit(core.rpc.follow(home.call("dismiss")).form()).said());
            assertEquals(List.of(), core.rpc.again(home).ofClaude());
            assertFalse(core.rpc.again(home).actionIds().contains("dismiss"));
        }
    }

    @Test
    void whereClaudeIsNotSetUpTheReportSaysSoAndAFileGivenItsAccountIsAnImportToo() {
        try (ScreensFixture e = ScreensFixture.empty(tmp)) {
            Screen report = upload(e.restarted(), CHECKING, APPLE).screen();
            assertEquals("Import of 2 files", report.title());
            assertEquals(List.of("Claude is not set up, so it was not asked about this import."), report.ofClaude());
            assertEquals(List.of("stats", "text"), report.types().subList(0, 2), "after what the import came to");
            assertNull(report.node().get("refresh"));
            assertEquals(List.of(), e.rpc.ask("ui.home").screen().ofClaude());

            Core core = e.withClaude();
            Screen waiting = upload(core, NEEDS_ACCOUNT).screen();
            assertEquals(List.of(), waiting.ofClaude());
            assertTrue(core.claude.unasked());
            Params file = Params.from(waiting.source().get("params"));
            assertEquals("reload",
                    core.rpc.ask("import.assign", file.with("values", Params.of("account", "citi-card"))).nav());
            assertEquals(List.of(looking(uncategorized(e, "citi-card"))), core.rpc.again(waiting).ofClaude());
        }
    }
}
