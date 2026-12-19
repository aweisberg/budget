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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.app.AssistFailed;
import budget.core.app.AssistService;
import budget.core.app.Assistant;
import budget.core.app.HeldAssistant;
import budget.core.app.ReviewService;
import budget.core.assist.Prompts;
import budget.core.classify.Rule;
import budget.core.rpc.ScreensFixture.Core;
import budget.core.rpc.Shown.Form;
import budget.core.rpc.Shown.Line;
import budget.core.rpc.Shown.ListView;
import budget.core.rpc.Shown.Screen;
import budget.core.view.forms.ClaudeChoice;
import budget.core.view.forms.ReviewForms;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The review of all rules, through the dispatcher, on the samples home with the review of
 * {@link ReviewedRules}. Tests that write nothing share one copy of the home, each with a core of its own;
 * the test that applies works on a copy of its own.
 */
class ReviewScreensTest {
    private static final String WAITS = "Claude's review of the rules waits.";
    /** What every transaction is given, in the order of their keys. */
    private static final String CATEGORIES = "SELECT group_concat(COALESCE(category_id, 0)) AS v FROM "
            + "(SELECT category_id FROM txn_class ORDER BY txn_key)";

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

    private static Params suggestion(int n) {
        return ref("suggestion", n);
    }

    private static ListView suggestions(Core core) {
        return core.rpc.ask("screen.review").screen().list();
    }

    private static String refused(Core core, String method, Params params) {
        return core.rpc.error(method, params).get("message").stringValue();
    }

    @Test
    void theRulesScreenStartsAReviewSaysHowItStandsAndTheReviewIsPushedOnce() {
        assertFalse(f.rpc.ask("screen.rules").screen().actionIds().contains("review"),
                "without Claude there is nothing to start");
        assertEquals(AssistService.NOT_SET_UP, refused(f.restarted(), "review.form", Params.of()));
        Core core = f.withClaude();
        Screen rules = core.rpc.ask("screen.rules").screen();
        assertEquals(List.of(List.of(), Optional.empty()), List.of(rules.ofClaude(), rules.refresh()));
        Form form = core.rpc.follow(rules.call("review")).form();
        assertEquals(List.of("months", "model", "effort", "timeout_seconds"), form.fields(),
                "a review has its own measure of how many transactions it reads");
        assertEquals(Map.of("months", "12", "model", "opus", "effort", "high", "timeout_seconds", "600"),
                form.filled());
        assertEquals(List.of("3", "6", "12", "all"), form.options("months"));

        assertEquals(Map.of("months", ReviewForms.NO_PERIOD, "model", ClaudeChoice.NO_MODEL, "timeout_seconds",
                ClaudeChoice.NO_SECONDS), core.rpc.submit(form, "months", "5", "model", "--help", "timeout_seconds",
                        "3601").form().errors());
        assertTrue(core.claude.unasked());
        assertEquals("Claude is asked to review the rules.", core.rpc.submit(form, "months", "all", "model", "sonnet",
                "effort", "low", "timeout_seconds", "1200", "max_transactions", "7").said());
        var asked = core.claude.question();
        assertEquals(List.of(Prompts.REVIEW, new Assistant.With("sonnet", "low", Duration.ofSeconds(1200),
                HeldAssistant.STANDARD.most())), List.of(asked.system(), asked.with()),
                "the review's run has the limit chosen, and its form chooses no number of transactions");
        long sent = asked.prompt().lines().filter(l -> l.contains("\"amount\":")).count();
        String reviewing = "Claude (sonnet, low) is reviewing 12 rules against " + sent + " transactions.";
        Screen asking = core.rpc.again(rules);
        assertEquals(List.of(List.of(reviewing), Optional.of(AssistScreensTest.POLL)),
                List.of(asking.ofClaude(), asking.refresh()));
        assertEquals("assist.cancel", asking.call("stop").get("method").stringValue());
        assertEquals(List.of(reviewing), core.rpc.ask("ui.home").screen().ofClaude(),
                "the dashboard says what the job is doing whichever it is");
        assertEquals(List.of(), core.rpc.ask("screen.patterns").screen().ofClaude());
        // One job at a time, whatever it is about.
        for (String method : List.of("review.form", "assist.ask")) {
            assertEquals(AssistService.BUSY, refused(core, method, Params.of()));
        }
        assertEquals("none", core.rpc.ask("assist.poll").nav());

        core.claude.answer(ReviewedRules.ANSWER);
        core.settled();
        Shown pushed = core.rpc.ask("assist.poll");
        assertEquals(List.of("push", "Claude's review of the rules"), List.of(pushed.nav(), pushed.screen().title()));
        assertEquals("reload", core.rpc.ask("assist.poll").nav());
        Screen waits = core.rpc.again(rules);
        assertEquals(List.of(List.of(WAITS), Optional.empty()), List.of(waits.ofClaude(), waits.refresh()));
        assertEquals(pushed.screen(), core.rpc.follow(waits.call("reviewed")).screen());
        assertEquals(List.of(), core.rpc.ask("ui.home").screen().ofClaude(), "a review is reached from its rules");
    }

    @Test
    void aSuggestionIsAcceptedOnlyByTheUserAndSaysWhatItWouldChange() {
        Core core = ReviewedRules.ready(f, ReviewedRules.ANSWER);
        Screen shown = core.rpc.ask("screen.review").screen();
        assertEquals("0 accepted of 7, 2 refused", shown.status());
        assertEquals(List.of("open", "accept", "dismiss"), shown.actionIds());
        ListView list = shown.list();
        assertEquals(List.of("Merge 2 rules into one", "Replace 1 rule with 1", "Remove 2 rules", "Add 1 rule",
                "Remove 1 rule", "Remove 1 rule", "Add 1 rule"), list.column("change"));
        assertEquals(List.of("Not accepted", "Not accepted, changes categories", "Not accepted",
                "Not accepted, changes categories", "Not accepted", "Refused", "Refused"), list.column("state"));
        assertEquals(List.of("0", "111", "0", "10", "0", "—", "—"), list.column("categories"));
        assertEquals(List.of("23", "0", "0", "11", "0", "—", "—"), list.column("names"));
        Line merge = list.row(ReviewedRules.MERGE);
        assertEquals(List.of("Account Transfers, when merchant matches “^(payment|ach deposit)”; Account Transfers, "
                + "named “Ukejo Payroll”, when merchant equals “UKEJO ISO.”",
                "Account Transfers, when merchant matches “^(payment|ach deposit|ukejo iso\\.)”",
                "Both are transfers; one rule can say so."),
                List.of(merge.text("goes"), merge.text("comes"), merge.text("why")));
        Line food = list.row(ReviewedRules.FOOD);
        assertEquals(List.of("warn", "warn"), List.of(food.style("state"), food.style("categories")),
                "a suggestion that changes a category is marked");
        assertEquals("“Pets” is not a category that can be given.", list.row(ReviewedRules.NO_CATEGORY).text("why"));

        // What a suggestion would change, each transaction as it is and as it would be, a page at a time.
        Screen changes = core.paged(50).ask("review.open", suggestion(ReviewedRules.FOOD)).screen();
        assertEquals(List.of(111L, 111L, 0L), List.of(changes.statCount("Transactions that change"),
                changes.statCount("Category changes"), changes.statCount("Name changes")));
        assertEquals(List.of("Replace 1 rule with 1", "Goes: Dining Out, when merchant starts with “Ukejo”",
                "Comes: Groceries, when merchant starts with “Ukejo”", "Ukejo sells food to cook, not meals."),
                Shown.texts(changes.blocks("text").getFirst().get("lines")));
        Rpc.Whole whole = core.paged(50).whole(changes);
        assertEquals(List.of(111, 2), List.of(whole.screen().list().data().size(), whole.calls()));
        assertEquals(List.of("Dining Out → Groceries"),
                whole.screen().list().column("category").stream().distinct().toList());
        Line first = changes.list().data().getFirst();
        assertEquals("screen.transaction", core.rpc.follow(changes.call("open"), first.ref()).screen()
                .source().get("method").stringValue());
        for (int n : List.of(ReviewedRules.NO_RULE, ReviewedRules.NO_CATEGORY)) {
            assertEquals(list.row(n).text("why"), core.rpc.ask("review.open", suggestion(n)).warned("none"));
            assertEquals("A suggestion that is refused cannot be accepted.",
                    refused(core, "review.toggle", suggestion(n)));
        }

        assertEquals(ReviewService.NONE_ACCEPTED, refused(core, "review.apply", Params.of()));
        assertEquals("reload", core.rpc.follow(shown.call("accept"), merge.ref()).nav());
        assertEquals("Accepted", suggestions(core).row(ReviewedRules.MERGE).text("state"));
        // And from the suggestion's own screen.
        Screen unused = core.rpc.ask("review.open", suggestion(ReviewedRules.UNUSED)).screen();
        assertEquals(List.of(List.of("accept"), "Not accepted"), List.of(unused.actionIds(), unused.status()));
        assertEquals("reload", core.rpc.follow(unused.call("accept")).nav());
        assertEquals("Accepted", core.rpc.again(unused).status());
        Screen two = core.rpc.ask("screen.review").screen();
        assertEquals(List.of("2 accepted of 7, 2 refused", List.of("open", "accept", "apply", "dismiss")),
                List.of(two.status(), two.actionIds()));
        core.rpc.follow(two.call("accept"), merge.ref());
        assertEquals("Not accepted", suggestions(core).row(ReviewedRules.MERGE).text("state"));
        assertEquals("The review has no suggestion 99.", refused(core, "review.open", suggestion(99)));
    }

    @Test
    void applyingMakesTheAcceptedSuggestionsAsRuleEditsAndOneAnEditMadeStaleCannotBeAccepted() {
        try (ScreensFixture copy = ScreensFixture.samples(tmp)) {
            Core core = ReviewedRules.ready(copy, ReviewedRules.ANSWER, ReviewedRules.MERGE, ReviewedRules.UNUSED,
                    ReviewedRules.BROAD);
            ReviewedRules.renote(copy);
            ListView list = suggestions(core);
            Line stale = list.row(ReviewedRules.BROAD);
            assertEquals(List.of("No longer fits", ReviewService.STALE, "—"),
                    List.of(stale.text("state"), stale.text("why"), stale.text("categories")));
            assertEquals(ReviewService.STALE,
                    core.rpc.ask("review.open", suggestion(ReviewedRules.BROAD)).warned("none"));
            assertEquals("2 accepted of 7, 2 refused, 1 no longer fits",
                    core.rpc.ask("screen.review").screen().status());

            String before = copy.text(CATEGORIES);
            Form sure = core.rpc.ask("review.apply").form();
            assertEquals(List.of("Makes 2 suggestions as rule edits, together.",
                    "23 transactions would change: 0 the category, 23 the merchant name.",
                    "Each is an ordinary edit: a rule can be changed, added again or deleted afterwards. The "
                            + "suggestions you did not accept are dropped."), sure.lines());
            assertEquals("4 rules removed, 1 rule added. 23 transactions changed.",
                    core.rpc.submit(sure).said("pop"));
            assertEquals(before, copy.text(CATEGORIES), "no transaction changed category");
            List<Rule> rules = copy.rules.all();
            assertEquals(9, rules.size());
            assertEquals(List.of(7, "Suggested by Claude: Both are transfers; one rule can say so."),
                    List.of(rules.get(6).position(), rules.get(6).spec().note()));
            assertEquals(Optional.empty(), core.review.review());
            assertEquals("No review waits.", core.rpc.ask("screen.review").screen().texts().getFirst());
            assertEquals(List.of(), core.rpc.ask("screen.rules").screen().ofClaude());
            assertEquals(ReviewService.NO_REVIEW, refused(core, "review.toggle", suggestion(ReviewedRules.FOOD)));
        }
    }

    @Test
    void dismissingDropsTheReviewAndClearsAReviewThatFailed() {
        Core core = ReviewedRules.ready(f, ReviewedRules.ANSWER);
        Form sure = core.rpc.ask("review.dismiss").form();
        assertEquals(List.of("Dismiss Claude's review?", "Dismiss"), List.of(sure.title(), sure.submitLabel()));
        assertEquals("Claude's review is dismissed.", core.rpc.submit(sure).said("pop"));
        assertEquals(Optional.empty(), core.review.review());
        assertEquals(ReviewService.NO_REVIEW, refused(core, "review.dismiss", Params.of()));

        Core failed = f.withClaude();
        failed.claude.fail(new AssistFailed("The program ended with an error (exit status 1).", "exit status: 1"));
        failed.review.ask(3);
        failed.settled();
        String why = "Claude could not be asked. The program ended with an error (exit status 1).";
        Screen rules = failed.rpc.ask("screen.rules").screen();
        assertEquals(List.of(List.of(why), Optional.empty()), List.of(rules.ofClaude(), rules.refresh()));
        assertEquals(List.of(why), failed.rpc.ask("ui.home").screen().ofClaude());
        assertEquals(List.of(), failed.rpc.ask("screen.patterns").screen().ofClaude(),
                "a review's failure is not said where the other job is");
        Form clear = failed.rpc.follow(rules.call("dismiss")).form();
        assertEquals(List.of("Clear Claude's failure?", "Clear"), List.of(clear.title(), clear.submitLabel()));
        assertEquals("Cleared.", failed.rpc.submit(clear).said());
        assertEquals(new AssistService.Job.None(), failed.assist.job());
        assertEquals(List.of(), failed.rpc.again(rules).ofClaude());
    }
}
