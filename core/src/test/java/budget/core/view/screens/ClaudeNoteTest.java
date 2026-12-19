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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import budget.core.app.Assistant;
import budget.core.app.AssistService.Job;
import budget.core.app.AssistService.Offers;
import budget.core.app.AssistService.Said;
import budget.core.view.Action;
import budget.core.view.Call;
import budget.core.view.Cell;
import budget.core.view.Screen;
import budget.core.view.Text;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ClaudeNoteTest {
    private static final Screen PLAIN = new Screen(Call.of("screen.import"), "a.csv", null, List.of(), List.of(), null);

    /** A job of this is about 250 transactions at most, which is not what a core is told at first. */
    private static final Assistant.With WITH = new Assistant.With("sonnet", "max", Duration.ofSeconds(600), 250);

    private static List<String> said(Screen screen) {
        return ((Text) screen.blocks().getFirst()).lines().stream().map(Cell::text).toList();
    }

    @Test
    void aScreenWithNothingToSayOfClaudeIsAsItWas() {
        Said nothing = new Said(new Job.None(), false, null);
        assertSame(PLAIN, ClaudeNote.onReport(PLAIN, nothing));
        assertSame(PLAIN, ClaudeNote.onDashboard(PLAIN, nothing));
    }

    @Test
    void whatWasLeftOutOfTheQuestionIsCounted() {
        Job asking = new Job.Asking(Instant.EPOCH, WITH.most(), 1234, Set.of(1L), 0, 0, WITH, 0);
        Screen one = ClaudeNote.onReport(PLAIN, new Said(asking(1, 0, 0), false, null));
        assertEquals(List.of("Claude (sonnet, max) is looking at 1 transaction."), said(one));
        assertEquals(List.of("Claude (sonnet, max) is looking at 250 transactions.",
                "1,234 more wait: Claude is asked about the newest 250 at a time."),
                said(ClaudeNote.onReport(PLAIN, new Said(asking, false, null))));
    }

    private static Job.Asking asking(int transactions, int round, int earlier) {
        return new Job.Asking(Instant.EPOCH, transactions, 0, Set.of(1L), round, earlier, WITH, 0);
    }

    @Test
    void onceClaudeAskedToSeeMoreTheJobSaysWhatThatFound() {
        assertEquals(List.of("Claude (sonnet, max) is looking at 14 transactions, and at 3 earlier ones it asked for.",
                "Claude (sonnet, max) is looking at 14 transactions, and at 1 earlier one it asked for.",
                "Claude (sonnet, max) is looking at 14 transactions. It asked for earlier ones, and none were found."),
                List.of(ClaudeNote.looking(asking(14, 1, 3)), ClaudeNote.looking(asking(14, 3, 1)),
                        ClaudeNote.looking(asking(14, 2, 0))));
    }

    @Test
    void aFailureIsClearedFromTheDashboardUnlessAProposalWaitsWhoseDismissalClearsIt() {
        Job failed = new Job.Failed("The program could not be started.", Set.of(1L), false);
        List<String> ids = List.of("dismiss");
        assertEquals(ids, ids(ClaudeNote.onDashboard(PLAIN, new Said(failed, false, null))));
        assertEquals(List.of("suggestions"), ids(ClaudeNote.onDashboard(PLAIN, new Said(failed, true, null))));
        assertEquals(List.of(), ids(ClaudeNote.onReport(PLAIN, new Said(failed, false, null))));
        assertEquals(List.of("Claude could not be asked. The program could not be started.",
                "Claude's suggestions wait."), said(ClaudeNote.onDashboard(PLAIN, new Said(failed, true, null))));
    }

    /**
     * A client with little room offers the first actions: so what can be done about Claude now leads, and
     * what starts a job follows the screen's first action, on every screen alike.
     */
    @Test
    void whatCanBeDoneAboutClaudeNowLeadsAndWhatStartsAJobFollowsTheScreensFirstAction() {
        Screen listed = new Screen(Call.of("screen.rules"), "Rules", null, List.of(), List.of(
                TransactionsScreen.ofRow("Open"), action("new", "+"), action("edit", "e")), null);
        Job reviewing = new Job.Asking(Instant.EPOCH, 14, 0, Set.of(), 0, 0, WITH, 3);
        Job failed = new Job.Failed("The program could not be started.", Set.of(), true);
        Offers idle = new Offers(true, true);
        Offers busy = new Offers(true, false);
        assertEquals(List.of("open", "review", "new", "edit"),
                ids(ClaudeNote.onRules(listed, new Job.None(), false, idle)));
        assertEquals(List.of("stop", "reviewed", "open", "review", "new", "edit"),
                ids(ClaudeNote.onRules(listed, reviewing, true, busy)));
        assertEquals(List.of("dismiss", "open", "review", "new", "edit"),
                ids(ClaudeNote.onRules(listed, failed, false, idle)));
        assertEquals(List.of("open", "new", "edit"),
                ids(ClaudeNote.onRules(listed, new Job.None(), false, Offers.NONE)));

        // Asking is offered while it has something to do, and what would be sent wherever Claude is set up.
        Job looking = asking(14, 0, 0);
        assertEquals(List.of("suggestions", "open", "ask", "sent", "new", "edit"),
                ids(ClaudeNote.onPatterns(listed, new Said(new Job.None(), true, null), idle)));
        assertEquals(List.of("stop", "suggestions", "open", "sent", "new", "edit"),
                ids(ClaudeNote.onPatterns(listed, new Said(looking, true, null), busy)));
        assertEquals(List.of("open", "new", "edit"),
                ids(ClaudeNote.onPatterns(listed, new Said(new Job.None(), false, null), Offers.NONE)));
        assertEquals(List.of("stop", "suggestions", "open", "new", "edit"),
                ids(ClaudeNote.onDashboard(listed, new Said(looking, true, null))));
        assertEquals(List.of("stop", "suggestions", "open", "new", "edit"),
                ids(ClaudeNote.onReport(listed, new Said(looking, true, null))));
        assertEquals(List.of("stop", "open", "new", "edit"), ids(ClaudeNote.onProposal(listed, looking)));
        assertEquals(List.of("suggestions", "ask", "sent"),
                ids(ClaudeNote.onPatterns(PLAIN, new Said(new Job.None(), true, null), idle)),
                "a screen with no action");
    }

    private static Action action(String id, String key) {
        return new Action(id, id, "Does what the test names.", Action.Role.NORMAL, key, Action.Scope.SCREEN,
                Call.of("rule.form"));
    }

    private static List<String> ids(Screen screen) {
        return screen.actions().stream().map(a -> a.id()).toList();
    }
}
