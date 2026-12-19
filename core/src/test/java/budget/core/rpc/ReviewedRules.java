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

import budget.core.app.AssistFailed;
import budget.core.classify.Rule;
import budget.core.classify.RuleSpec;
import budget.core.rpc.ScreensFixture.Core;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Claude asked to review the twelve rules of the samples home ({@link ScreensFixture#samples}) against every
 * transaction, and what it is answered: {@link #ANSWER}, whose suggestions are numbered as the constants
 * here say.
 */
final class ReviewedRules {
    private ReviewedRules() {}

    /** Rules 9 and 10 as one, before rule 9: the payroll loses its name, and no category changes. */
    static final int MERGE = 1;
    /** Rule 11 with another category: every transaction it decides changes category. */
    static final int FOOD = 2;
    /** Rules 5 and 6 go, which decide nothing. */
    static final int UNUSED = 3;
    /** A new rule, tested first, for the charge that comes every two weeks. */
    static final int RENT = 4;
    /** The disabled rule goes; {@link Cores} changes its note afterwards, so this fits no more. */
    static final int BROAD = 5;
    /** Refused: there is no rule 99. */
    static final int NO_RULE = 6;
    /** Refused: its category is not one there is. */
    static final int NO_CATEGORY = 7;

    static final String ANSWER = """
            {"suggestions": [
              {"remove": [9, 10], "why": "Both are transfers; one rule can say so.", "add": [
                {"before": 9, "rule": {"conditions": [
                  {"field": "merchant", "op": "regex", "value": "^(payment|ach deposit|ukejo iso\\\\.)"}],
                  "category": "Account Transfers"}}]},
              {"remove": [11], "why": "Ukejo sells food to cook, not meals.", "add": [
                {"before": null, "rule": {"conditions": [
                  {"field": "merchant", "op": "starts_with", "value": "Ukejo"}], "category": "Groceries"}}]},
              {"remove": [5, 6], "add": [], "why": "Neither has matched a transaction."},
              {"remove": [], "why": "Paid every two weeks, as rent is, and no rule names it.", "add": [
                {"before": 1, "rule": {"conditions": [
                  {"field": "description", "op": "contains", "value": "KUTEB ROTE"}],
                  "category": "Housing", "merchant": "Kuteb Rote"}}]},
              {"remove": [12], "add": [], "why": "It is disabled and too broad to enable."},
              {"remove": [99], "add": [], "why": "It repeats an earlier rule."},
              {"remove": [], "why": "A kennel.", "add": [
                {"before": null, "rule": {"conditions": [
                  {"field": "description", "op": "contains", "value": "ZODUTE"}], "category": "Pets"}}]}],
             "notes": "The long rule for groceries is right as it is.\\nI could not tell what Vapubojonum is."}
            """;

    private static final String NOTHING = """
            {"suggestions": [], "notes": "The rules are in good order."}""";

    /** A core of {@code f} that is asking for a review: the question is taken and has no answer yet. */
    static Core asking(ScreensFixture f) {
        Core core = f.withClaude();
        core.review.ask(null);
        core.claude.question();
        return core;
    }

    /** A core of {@code f} whose review is what Claude answered so, and which no client was given yet. */
    static Core unshown(ScreensFixture f, String answer) {
        Core core = asking(f);
        core.claude.answer(answer);
        core.settled();
        return core;
    }

    /** The same, given to a client already, with these suggestions accepted. */
    static Core ready(ScreensFixture f, String answer, int... accepted) {
        Core core = unshown(f, answer);
        core.review.takeUnshown();
        for (int n : accepted) {
            core.review.toggle(n);
        }
        return core;
    }

    /** Changes the note of the disabled rule of {@code f}, which no transaction feels: {@link #BROAD} is stale. */
    static void renote(ScreensFixture f) {
        Rule broad = f.rules.all().getLast();
        f.rules.update(broad.id(), new RuleSpec(broad.spec().conditions(), broad.spec().categoryId(),
                broad.spec().merchantName(), "Far too broad"));
    }

    /**
     * The cores of the golden cases. All but {@code applying} are over {@code home}, each in a state of its
     * own: {@code asking} is asking; {@code unshown} and {@code waiting} have the review of {@link #ANSWER},
     * which no client was given yet, with nothing accepted; {@code accepted} has {@link #MERGE} and
     * {@link #UNUSED} accepted; {@code toggling} and {@code dismissing} are twins of {@code waiting} for the
     * one case that changes each; {@code nothing} has a review that suggests no change; {@code failed} a
     * review whose job failed; {@code starting} is the core the one case that starts a review is sent to.
     * After they were asked the disabled rule's note was changed, so {@link #BROAD} fits no more in any of
     * them. {@code applying} is a twin of {@code accepted} over a copy of its own, which the one case that
     * applies changes.
     */
    record Cores(ScreensFixture applied, Core asking, Core unshown, Core waiting, Core accepted, Core toggling,
            Core dismissing, Core nothing, Core failed, Core starting, Core applying) implements AutoCloseable {
        static Cores in(ScreensFixture home, Path folder) throws IOException {
            ScreensFixture applied = ScreensFixture.samples(Files.createDirectory(folder.resolve("claude-reviewed")));
            Core failed = home.withClaude();
            failed.claude.fail(new AssistFailed("The program ended with an error (exit status 1).",
                    "exit status: 1"));
            failed.review.ask(null);
            failed.settled();
            Cores cores = new Cores(applied, ReviewedRules.asking(home), ReviewedRules.unshown(home, ANSWER),
                    ready(home, ANSWER),
                    ready(home, ANSWER, MERGE, UNUSED), ready(home, ANSWER), ready(home, ANSWER),
                    ready(home, NOTHING), failed, home.withClaude(), ready(applied, ANSWER, MERGE, UNUSED));
            renote(home);
            return cores;
        }

        @Override
        public void close() {
            applied.close();
        }
    }
}
