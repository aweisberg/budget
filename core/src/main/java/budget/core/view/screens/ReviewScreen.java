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

import budget.core.app.ConfigPlan.Effects;
import budget.core.app.Page;
import budget.core.app.ReviewService.Review;
import budget.core.app.ReviewService.Standing;
import budget.core.app.ReviewService.Waiting;
import budget.core.assist.ReviewAnswer;
import budget.core.assist.ReviewAnswer.Change;
import budget.core.assist.ReviewAnswer.Refused;
import budget.core.classify.Category;
import budget.core.classify.Rule;
import budget.core.classify.RuleSpec;
import budget.core.view.Action;
import budget.core.view.Block;
import budget.core.view.Call;
import budget.core.view.Cell;
import budget.core.view.ListBlock.Field.Role;
import budget.core.view.Formatters;
import budget.core.view.ListBlock;
import budget.core.view.ListBlock.Row;
import budget.core.view.Screen;
import budget.core.view.Style;
import budget.core.view.Text;
import budget.core.view.UiResult;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * {@code screen.review} (03 §7.1): what Claude suggests after reading every rule, a row for each suggestion
 * with the rules that go, the rules that come, the reason, and how many transactions would get another
 * category and how many another merchant name. None is accepted until the user accepts it. A suggestion
 * that changes a category says so in its state, which every client keeps. {@code review.open} is the
 * suggestion's own screen: its rules each on a line, and the transactions that would change, a page at a
 * time (05 §12); it can be accepted there too.
 */
public final class ReviewScreen {
    public static final String METHOD = "screen.review";
    public static final String OPEN = "review.open";
    public static final String TOGGLE = "review.toggle";
    public static final String APPLY = "review.apply";
    public static final String TITLE = "Claude's review of the rules";

    private ReviewScreen() {}

    public static Map<String, Object> ref(int suggestion) {
        return Map.of("suggestion", suggestion);
    }

    /** The action that opens the review that waits, from the rules screen. */
    public static Action open() {
        return new Action("reviewed", "Claude's review",
                "Opens the changes to the rules that Claude suggested, to accept or refuse each.",
                Action.Role.NORMAL, "L", Action.Scope.SCREEN, Call.of(METHOD));
    }

    /** The screen when no review waits. */
    public static Screen none() {
        return new Screen(Call.of(METHOD), TITLE, null, List.of(new Text(List.of(
                Cell.of("No review waits.", Style.STRONG),
                Cell.of("Claude reviews the rules when you ask it to, from the rules screen.", Style.MUTED)))),
                List.of(), null);
    }

    /** {@code categories} are every category by id. */
    public static Screen build(Waiting waiting, Map<Long, Category> categories) {
        Review review = waiting.review();
        List<Block> blocks = new ArrayList<>();
        blocks.add(new Text(List.of(Cell.of("Claude read " + Formatters.counted(review.rules(), "rule", "rules")
                + " against " + period(review) + ". Nothing changes until you accept a suggestion and apply. What "
                + "a suggestion would change is counted over every transaction, not only those.", Style.MUTED))));
        List<Row> rows = new ArrayList<>();
        for (Standing s : waiting.suggestions()) {
            rows.add(Row.data(Integer.toString(s.n()), ref(s.n()), List.of(Cell.of(title(s)), state(s), why(s),
                    s.fits() ? categoryChanges(s.effects()) : Labels.none(),
                    s.fits() ? EffectRows.count(s.effects().merchantChanges()) : Labels.none(),
                    Labels.orNone(emptyToNull(String.join("; ", goes(s, categories)))),
                    Labels.orNone(emptyToNull(String.join("; ", comes(s, categories)))))));
        }
        if (rows.isEmpty()) {
            blocks.add(new Text(List.of(Cell.of("Claude suggests no change.", Style.STRONG))));
        } else {
            blocks.add(new ListBlock(List.of(
                    field("change", "Suggestion", Role.TITLE, 1),
                    field("state", "State", Role.STATUS, 2),
                    elastic("why", "Why", Role.SUBTITLE, 5),
                    Labels.right("categories", "Category changes", Role.META, 3),
                    Labels.right("names", "Name changes", Role.META, 4),
                    elastic("goes", "Goes", Role.META, 6),
                    elastic("comes", "Comes", Role.META, 7)), rows, ListBlock.Select.ROW, null));
        }
        if (!review.notes().isEmpty()) {
            List<Cell> notes = new ArrayList<>(List.of(Cell.of("Claude's notes", Style.STRONG)));
            review.notes().lines().filter(l -> !l.isBlank()).forEach(l -> notes.add(Cell.of(l.strip())));
            blocks.add(new Text(notes));
        }
        int pending = waiting.pending().size();
        List<Action> actions = new ArrayList<>();
        if (!rows.isEmpty()) {
            actions.add(Labels.open("What it changes",
                    "Lists the transactions this suggestion would give another category or name.", Call.of(OPEN)));
            actions.add(Labels.accept(Action.Scope.ROW, Call.of(TOGGLE)));
        }
        if (pending > 0) {
            actions.add(new Action("apply", "Apply",
                    "Makes the accepted changes to the rules, once you confirm.",
                    Action.Role.PRIMARY, "y", Action.Scope.SCREEN, Call.of(APPLY)));
        }
        actions.add(new Action("dismiss", "Dismiss",
                "Throws the review away once you confirm; no rule is changed.",
                Action.Role.DESTRUCTIVE, "D", Action.Scope.SCREEN, Call.of(ClaudeNote.DISMISS_REVIEW)));
        long refused = waiting.suggestions().stream().filter(s -> s.entry().refused()).count();
        long stale = waiting.suggestions().stream().filter(s -> s.trouble() != null).count();
        String status = Formatters.number(pending) + " accepted of " + Formatters.number(rows.size())
                + (refused == 0 ? "" : ", " + Formatters.number(refused) + " refused")
                + (stale == 0 ? "" : ", " + Formatters.counted(stale, "no longer fits", "no longer fit"));
        return new Screen(Call.of(METHOD), TITLE, null, blocks, actions, status);
    }

    private static String period(Review review) {
        return review.months() == null ? Formatters.transactions(review.transactions()) + ", all there are"
                : Formatters.transactions(review.transactions()) + " of the last " + review.months() + " months";
    }

    /**
     * The suggestion's own screen: what it does, and the first {@code page} of the transactions it would
     * change, each as it is and as it would be.
     */
    public static Screen changes(Standing s, Effects effects, Map<Long, Category> categories, Page page) {
        List<Cell> said = new ArrayList<>(List.of(Cell.of(title(s), Style.STRONG)));
        goes(s, categories).forEach(rule -> said.add(Cell.of("Goes: " + rule)));
        comes(s, categories).forEach(rule -> said.add(Cell.of("Comes: " + rule)));
        said.add(why(s));
        List<Block> blocks = new ArrayList<>(List.of(new Text(said),
                EffectRows.stats(effects.changed(), categoryChanges(effects), effects.merchantChanges())));
        Map<String, Object> params = Map.of("ref", ref(s.n()));
        List<Action> actions = new ArrayList<>(List.of(Labels.accept(Action.Scope.SCREEN, Call.of(TOGGLE, params))));
        if (effects.changed() == 0) {
            blocks.add(new Text(List.of(Cell.of("No transaction changes: the rules decide the same as before.",
                    Style.MUTED))));
        } else {
            blocks.add(new Text(List.of(Cell.of(Formatters.oneOrMany(effects.changed(),
                    "The transaction that changes", "The transactions that change"), Style.STRONG))));
            blocks.add(EffectRows.list(effects.categoryChanges() == 0, rows(effects), next(s.n(), effects, page)));
            actions.addFirst(TransactionScreen.ofRow());
        }
        return new Screen(Call.of(OPEN, params), "What the suggestion changes", null, blocks,
                actions, s.entry().accepted() ? "Accepted" : "Not accepted");
    }

    /** How many transactions would get another category: a warning where any would. */
    private static Cell categoryChanges(Effects effects) {
        return effects.categoryChanges() == 0 ? EffectRows.count(0)
                : Cell.of(Formatters.number(effects.categoryChanges()), Style.WARN);
    }

    /** The rows of {@code page} after those the list has, and the call for the ones after them. */
    public static UiResult more(int suggestion, Effects effects, Page page) {
        return UiResult.rows(rows(effects), next(suggestion, effects, page));
    }

    private static Call next(int suggestion, Effects effects, Page page) {
        return Paging.more(OPEN, Map.of("ref", ref(suggestion)), page, effects.listed().size(), effects.changed());
    }

    private static List<Row> rows(Effects effects) {
        return effects.listed().stream().map(ConfigPlanScreen::row).toList();
    }

    /** What the suggestion does, by how many rules go and come. */
    private static String title(Standing s) {
        int goes;
        int comes;
        switch (s.entry().suggestion()) {
            case Change c -> {
                goes = c.removes().size();
                comes = c.adds().size();
            }
            case Refused r -> {
                goes = r.remove().size();
                comes = r.add().size();
            }
        }
        if (comes == 0) {
            return goes == 0 ? "Nothing" : "Remove " + Formatters.counted(goes, "rule", "rules");
        }
        if (goes == 0) {
            return "Add " + Formatters.counted(comes, "rule", "rules");
        }
        return goes > 1 && comes == 1 ? "Merge " + Formatters.number(goes) + " rules into one"
                : "Replace " + Formatters.counted(goes, "rule", "rules") + " with " + Formatters.number(comes);
    }

    /** Accepted or not, and that it changes categories where it does; or why it cannot be accepted. */
    private static Cell state(Standing s) {
        if (s.entry().refused()) {
            return Cell.of("Refused", Style.BAD);
        }
        if (!s.fits()) {
            return Cell.of("No longer fits", Style.BAD);
        }
        String accepted = s.entry().accepted() ? "Accepted" : "Not accepted";
        return s.effects().categoryChanges() > 0 ? Cell.of(accepted + ", changes categories", Style.WARN)
                : Cell.of(accepted, s.entry().accepted() ? null : Style.MUTED);
    }

    /** The rules that go, each in words; of a refused suggestion only how many it named. */
    private static List<String> goes(Standing s, Map<Long, Category> categories) {
        return switch (s.entry().suggestion()) {
            case Change c -> c.removes().stream().map(r -> words(r, categories)).toList();
            case Refused r -> r.remove().isEmpty() ? List.of()
                    : List.of(Formatters.counted(r.remove().size(), "rule", "rules") + ", by a number");
        };
    }

    /** The rules that come, each in words; of a refused suggestion as far as the answer said them. */
    private static List<String> comes(Standing s, Map<Long, Category> categories) {
        return switch (s.entry().suggestion()) {
            case Change c -> c.adds().stream().map(a -> words(a.spec(), categories)).toList();
            case Refused r -> r.add().stream().map(ReviewScreen::words).toList();
        };
    }

    private static String words(Rule rule, Map<Long, Category> categories) {
        return words(rule.spec(), categories) + (rule.enabled() ? "" : " (disabled)");
    }

    /** A rule in {@link RuleWords}' words: what it sets, and when. */
    private static String words(RuleSpec spec, Map<Long, Category> categories) {
        return RuleWords.sets(spec, categories) + ", when " + RuleWords.conditions(spec);
    }

    private static String words(ReviewAnswer.SaidAdded said) {
        return ProposalScreen.sets(said.category(), said.merchant()) + ", when "
                + ProposalScreen.conditions(said.conditions());
    }

    /** Why the suggestion cannot be accepted: it was refused, or fits no more. Null where it can be. */
    public static String trouble(Standing s) {
        return s.entry().suggestion() instanceof Refused refused ? refused.refusal() : s.trouble();
    }

    /** Why the suggestion cannot be taken, where it cannot; and otherwise Claude's reason. */
    private static Cell why(Standing s) {
        String trouble = trouble(s);
        return trouble != null ? Cell.of(trouble, Style.BAD)
                : Labels.orNone(emptyToNull(s.entry().suggestion().why()));
    }

    private static String emptyToNull(String text) {
        return text.isEmpty() ? null : text;
    }
}
