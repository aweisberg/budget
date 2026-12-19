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

import budget.core.app.AssistService;
import budget.core.app.AssistService.Job;
import budget.core.app.AssistService.Missed;
import budget.core.app.AssistService.Offers;
import budget.core.app.AssistService.Said;
import budget.core.app.ReviewService;
import budget.core.view.Action;
import budget.core.view.Block;
import budget.core.view.Call;
import budget.core.view.Cell;
import budget.core.view.Formatters;
import budget.core.view.Screen;
import budget.core.view.Style;
import budget.core.view.Text;
import budget.core.view.forms.ClaudeChoice;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * What a screen says of Claude (03 §7.1): the job that is asking or failed and what waits, before the
 * screen's own blocks, with the actions that go with it and, while the job asks, the refresh by which the
 * client learns what it came to (05 §5); and why an import started no job, after the screen's first block,
 * since nothing can be done about it there. The rules screen says this of the review of the rules, and
 * every other screen of the suggestions for what is uncategorised; the dashboard says what the job is doing
 * whichever it is. The two actions that start a job by hand are made here, for every screen that offers one.
 */
public final class ClaudeNote {
    public static final String POLL = "assist.poll";
    public static final String CANCEL = "assist.cancel";
    public static final String DISMISS = "proposal.dismiss";
    public static final String ASK = "assist.ask";
    public static final String SHOWN = "assist.shown";
    public static final String REVIEW = "review.form";
    public static final String DISMISS_REVIEW = "review.dismiss";

    /** Seconds between two calls of {@link #POLL}. */
    static final int EVERY = 2;

    private ClaudeNote() {}

    /** An import's report with what there is to say of that import. */
    public static Screen onReport(Screen report, Said said) {
        return on(report, said.job(), waits(said), null, List.of(), said.missed());
    }

    /** The dashboard with what there is to say, and the way to clear a failure when no proposal waits. */
    public static Screen onDashboard(Screen dashboard, Said said) {
        return on(dashboard, said.job(), waits(said), said.waits() ? null : DISMISS, List.of(), null);
    }

    /** The proposal's screen with what a job is doing: it asks, again or about another import, or it failed. */
    public static Screen onProposal(Screen proposal, Job job) {
        return on(proposal, job, null, null, List.of(), null);
    }

    /**
     * Asking by hand about what is uncategorised, where that has something to do (03 §7.1): the patterns
     * screen, the dashboard and a list of the uncategorised offer it, each this one, on a key all three have
     * free.
     */
    public static Optional<Action> ask(Offers offers) {
        return !offers.ask() ? Optional.empty() : Optional.of(new Action("ask", "Ask Claude",
                "Sends the uncategorized transactions to Claude; what it suggests waits for you.",
                Action.Role.NORMAL, "T", Action.Scope.SCREEN, Call.of(ASK)));
    }

    /** Starting a review of the rules, where Claude is set up: the rules screen and the dashboard offer it. */
    public static Optional<Action> review(Offers offers) {
        return !offers.setUp() ? Optional.empty() : Optional.of(new Action("review", "Review with Claude",
                "Asks Claude which rules to merge, correct or remove; nothing changes until you apply.",
                Action.Role.NORMAL, "V", Action.Scope.SCREEN, Call.of(REVIEW)));
    }

    /**
     * The patterns screen: the job about what is uncategorised, the proposal that waits and, where Claude is
     * set up, the way to ask by hand while that has something to do, and to see what would be sent.
     */
    public static Screen onPatterns(Screen patterns, Said said, Offers offers) {
        List<Action> own = new ArrayList<>();
        ask(offers).ifPresent(own::add);
        if (offers.setUp()) {
            own.add(new Action("sent", "What Claude would be sent",
                    "Shows the exact text asking Claude would send, without sending anything.",
                    Action.Role.NORMAL, "I", Action.Scope.SCREEN, Call.of(SHOWN)));
        }
        return on(patterns, said.job().review() ? new Job.None() : said.job(), waits(said),
                said.waits() ? null : DISMISS, own, null);
    }

    /**
     * The rules screen: the job that reviews the rules, the review that waits ({@code waits}) and, where
     * Claude is set up, the way to start a review.
     */
    public static Screen onRules(Screen rules, Job job, boolean waits, Offers offers) {
        return on(rules, job.review() ? job : new Job.None(), !waits ? null : new Waits(
                "Claude's review of the rules waits.", ReviewScreen.open()), waits ? null : DISMISS_REVIEW,
                review(offers).stream().toList(), null);
    }

    /** That something of Claude's waits, and the action that opens it. */
    private record Waits(String line, Action open) {}

    private static Waits waits(Said said) {
        return said.waits() ? new Waits("Claude's suggestions wait.", ProposalScreen.open()) : null;
    }

    /** What the job is doing: what it was asked about and, once it asked to see more, what that found. */
    static String looking(Job.Asking a) {
        String asked = "Claude " + ClaudeChoice.said(a.with()) + (a.rules() == 0 ? " is looking at "
                : " is reviewing " + Formatters.counted(a.rules(), "rule", "rules") + " against ")
                + Formatters.transactions(a.transactions());
        if (a.round() == 0) {
            return asked + ".";
        }
        return a.earlier() == 0 ? asked + ". It asked for earlier ones, and none were found."
                : asked + ", and at " + Formatters.counted(a.earlier(), "earlier one", "earlier ones")
                        + " it asked for.";
    }

    /**
     * {@code waits} is null when nothing waits; {@code clears} is the method that clears a failure from this
     * screen, null where it cannot be cleared; {@code own} are the screen's actions that start a job.
     */
    private static Screen on(Screen screen, Job job, Waits waits, String clears, List<Action> own, Missed missed) {
        List<Cell> lines = new ArrayList<>();
        List<Action> now = new ArrayList<>();
        Screen.Refresh refresh = null;
        switch (job) {
            case Job.None none -> { }
            case Job.Asking a -> {
                lines.add(Cell.of(looking(a), Style.STRONG));
                if (a.more() > 0) {
                    lines.add(Cell.of(a.rules() == 0
                            ? Formatters.number(a.more()) + " more wait: Claude is asked about the newest "
                                    + Formatters.number(a.with().most()) + " at a time."
                            : Formatters.number(a.more()) + " older ones of the period are left out: a review is "
                                    + "sent the newest " + Formatters.number(ReviewService.MOST) + "."));
                }
                now.add(new Action("stop", "Stop Claude",
                        "Stops the question Claude is working on; what it had found so far is dropped.",
                        Action.Role.NORMAL, "X", Action.Scope.SCREEN, Call.of(CANCEL)));
                refresh = new Screen.Refresh(EVERY, Call.of(POLL));
            }
            case Job.Failed f -> {
                lines.add(Cell.of("Claude could not be asked. " + f.why(), Style.WARN));
                if (clears != null) {
                    now.add(new Action("dismiss", "Clear Claude's failure",
                            "Removes the line saying Claude could not be asked; its log keeps what happened.",
                            Action.Role.NORMAL, "D", Action.Scope.SCREEN, Call.of(clears)));
                }
            }
        }
        if (waits != null) {
            lines.add(Cell.of(waits.line(), Style.STRONG));
            now.add(waits.open());
        }
        if (lines.isEmpty() && missed == null && own.isEmpty()) {
            return screen;
        }
        List<Block> blocks = new ArrayList<>(screen.blocks());
        if (missed != null) {
            blocks.add(Math.min(1, blocks.size()), new Text(List.of(Cell.of(switch (missed) {
                case NOT_SET_UP -> "Claude is not set up, so it was not asked about this import.";
                case BUSY -> "Claude was not asked about this import: it was busy with an earlier one.";
            }, Style.MUTED))));
        }
        if (!lines.isEmpty()) {
            blocks.addFirst(new Text(lines));
        }
        return new Screen(screen.source(), screen.title(), screen.subtitle(), blocks,
                ordered(now, screen.actions(), own), screen.status(), refresh);
    }

    /**
     * The actions in the order a client offers them, of which a narrow one shows the first: what can be done
     * about Claude at this moment ({@code now}), then the screen's first action, then those that start a job
     * ({@code own}), then the rest of the screen's.
     */
    private static List<Action> ordered(List<Action> now, List<Action> screen, List<Action> own) {
        int first = Math.min(1, screen.size());
        List<Action> actions = new ArrayList<>(now);
        actions.addAll(screen.subList(0, first));
        actions.addAll(own);
        actions.addAll(screen.subList(first, screen.size()));
        return actions;
    }
}
