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

import budget.core.rpc.ScreensFixture.Core;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * Claude asked about the Citi file of the samples home ({@link ScreensFixture#samples}), and what it is
 * answered: {@link #ANSWER}, whose lines are numbered as the constants here say.
 */
final class Suggested {
    private Suggested() {}

    static final long FILE = ScreensFixture.CITI;
    /** A new rule, tested last: the charge that comes every two weeks is Housing. */
    static final int RENT = 1;
    /** A new rule before the rule tested eleventh: the grocer. */
    static final int GROCER = 2;
    /** In place of the second rule, with a condition that lets go of both transactions it decides. */
    static final int NARROWED = 3;
    /** In place of the third rule, saying what it says already: done. */
    static final int SAME = 4;
    /** Refused: its condition holds the mask's mark. */
    static final int MARKED = 5;
    /** Refused: its category is not one there is. */
    static final int NO_CATEGORY = 6;
    /** Once: a purchase of 530.03 in November 2024 is Shopping. */
    static final int PURCHASE = 7;
    /** Once: a charge of 68.85 in October 2024 is Travel. */
    static final int TRIP = 8;
    /** Once: the charge of 908.52 in October 2024 is Home Care. */
    static final int REPAIR = 9;
    /** Refused: no such transaction. */
    static final int NO_TXN = 10;

    static final String ANSWER = """
            {"rules": [
              {"replace": null, "before": null, "why": "Paid every two weeks, as rent is.", "rule": {"conditions": [
                {"field": "description", "op": "contains", "value": "KUTEB ROTE"}],
                "category": "Housing", "merchant": "Kuteb Rote"}},
              {"replace": null, "before": 11, "why": "A grocer, bought from most weeks.", "rule": {"conditions": [
                {"field": "description", "op": "contains", "value": "GAGEHIMELERU"}], "category": "Groceries"}},
              {"replace": 2, "before": null, "why": "The monthly plan only.", "rule": {"conditions": [
                {"field": "description", "op": "contains", "value": "RICA SUNAGASEV MONTHLY"}],
                "category": "Subscriptions"}},
              {"replace": 3, "before": null, "why": "As it is.", "rule": {"conditions": [
                {"field": "description", "op": "contains", "value": "SAFOJEKILES"}], "merchant": "Safojekiles"}},
              {"replace": null, "before": null, "why": "A parking meter.", "rule": {"conditions": [
                {"field": "description", "op": "starts_with", "value": "Okekefi*#"}], "category": "Car"}},
              {"replace": null, "before": null, "why": "Looks like a kennel.", "rule": {"conditions": [
                {"field": "description", "op": "contains", "value": "ZODUTE"}], "category": "Pets"}}],
             "once": [
              {"txn": %d, "category": "Shopping", "why": "A single large purchase."},
              {"txn": %d, "category": "Travel", "why": "A fare, by its amount."},
              {"txn": %d, "category": "Home Care", "why": "A repair."},
              {"txn": 999, "category": "Travel", "why": "A fare."}],
             "notes": "I could not tell what Vapubojonum is.\\nA category for pets seems to be missing."}
            """;

    /** The ids of the questions of {@link #ASKING}: about seven transactions; answered in words; done; refused. */
    static final long UNKNOWN = 1;
    static final long GYM = 2;
    static final long REPAIRED = 3;
    static final long NO_SUCH = 4;
    /** How many transactions {@link #UNKNOWN} is about: more than a question lists. */
    static final int MANY = 7;
    /** What the fixture answers {@link #GYM} with, in words that hold a number. */
    static final String WORDS = "A gym, 2 visits a week.";

    /**
     * An answer that asks: the rule of {@link #RENT} and the once line of {@link #TRIP}, as lines 1 and 2,
     * and four questions. The numbers are of seven transactions no line is about, of one more, and of the
     * repair, which is given a category by hand afterwards.
     */
    private static final String ASKING = """
            {"rules": [
              {"replace": null, "before": null, "why": "Paid every two weeks, as rent is.", "rule": {"conditions": [
                {"field": "description", "op": "contains", "value": "KUTEB ROTE"}],
                "category": "Housing", "merchant": "Kuteb Rote"}}],
             "once": [{"txn": %d, "category": "Travel", "why": "A fare, by its amount."}],
             "questions": [
              {"txns": %s, "question": "Charges I cannot place. What are they?"},
              {"txns": [%d], "question": "Is this a membership, or a single visit?"},
              {"txns": [%d], "question": "Was this a repair of the house or of the car?"},
              {"txns": [999], "question": "And this one?"}],
             "notes": "I asked where a category would have been a guess."}
            """;

    /**
     * A core of {@code f} whose proposal has questions: asked about the file, answered {@link #ASKING}, and
     * {@link #GYM} answered in words.
     */
    static Core questions(ScreensFixture f) {
        Asking a = asked(f);
        int trip = number(a.prompt(), "-$68.85");
        int repair = number(a.prompt(), "-$908.52");
        int gym = number(a.prompt(), "-$621.77");
        // Not the rent, which the rule line would decide in any case of its letters.
        List<Integer> unknown = a.prompt().lines()
                .filter(l -> l.contains("\"amount\":") && !l.toUpperCase(Locale.ROOT).contains("KUTEB ROTE"))
                .map(l -> Integer.valueOf(l.substring("{\"n\":".length(), l.indexOf(','))))
                .filter(n -> n != trip && n != repair && n != gym).limit(MANY).toList();
        Core core = answered(a.core(), ASKING.formatted(trip, unknown, gym, repair));
        core.assist.takeUnshown();
        core.assist.answer(GYM, WORDS);
        return core;
    }

    /** The same, with the question about the many answered in words as well. */
    static Core inWords(ScreensFixture f) {
        Core core = questions(f);
        core.assist.answer(UNKNOWN, "A plumber, 2 visits.");
        return core;
    }

    /** The same, asking again: the question is taken and has no answer yet. */
    static Core askingAgain(ScreensFixture f) {
        Core core = questions(f);
        core.assist.askAgain();
        core.claude.question();
        return core;
    }

    /** A core of {@code f} that is asking about the file: the question is taken and has no answer yet. */
    static Core asking(ScreensFixture f) {
        return asked(f).core();
    }

    private record Asking(Core core, String prompt) {}

    private static Asking asked(ScreensFixture f) {
        Core core = f.withClaude();
        core.assist.afterImport(List.of(FILE));
        return new Asking(core, core.claude.question().prompt());
    }

    /** A core of {@code f} whose proposal waits: asked about the file and answered {@link #ANSWER}. */
    static Core ready(ScreensFixture f) {
        Asking a = asked(f);
        return answered(a.core(), ANSWER.formatted(number(a.prompt(), "-$530.03"), number(a.prompt(), "-$68.85"),
                number(a.prompt(), "-$908.52")));
    }

    /** A core of {@code f} whose proposal is what Claude answered so, asked about the file. */
    static Core ready(ScreensFixture f, String answer) {
        return answered(asking(f), answer);
    }

    private static Core answered(Core core, String answer) {
        core.claude.answer(answer);
        core.settled();
        return core;
    }

    /** The number the question gives the first transaction of that amount. */
    private static int number(String prompt, String amount) {
        String line = prompt.lines().filter(l -> l.contains("\"amount\":\"" + amount + "\"")).findFirst()
                .orElseThrow();
        return Integer.parseInt(line.substring("{\"n\":".length(), line.indexOf(',')));
    }

    /** The key of the transaction that {@link #REPAIR} is about. */
    static String repair(ScreensFixture f) {
        return f.dated("2024-10-06", -90852);
    }

    /**
     * The cores of the golden cases. All but {@code applying} are over one copy of the samples home, each in
     * a state of its own, and nothing is written to it once they are made: {@code asking} is asking, and an
     * import of the late Apple file found it busy; {@code unshown} and {@code ready} have the proposal of
     * {@link #ANSWER}, which no client was given yet, {@code declined} with {@link #GROCER} not accepted and
     * given to a client already; {@code toggling} and {@code dismissing} are twins of {@code ready} and
     * {@code cancelling} of {@code asking}, for the one case that changes each; {@code closed} has a
     * proposal with nothing left to write; {@code failing} one whose only line gives a category that was
     * archived since; {@code failed} a job that failed; {@code without} is a core where Claude is not set up,
     * after an import. After they were asked, the transaction of {@link #REPAIR} was given a category by
     * hand, so that line is done in all of them. {@code applying} is over a copy of its own, which the one
     * case that applies changes. {@code questions} has the proposal of {@link Suggested#questions}, whose
     * third question the repair's category has made done; {@code answering}, {@code answeringOnce} and
     * {@code againAsking} are its twins for the one case that changes each, and {@code askedAgain} is asking
     * again; {@code inWords} has that proposal with an answer in words to each question that is open there.
     * {@code byHand} is a twin of {@code ready} that the one case that asks by hand is sent to, and
     * {@code idle} a core where Claude is set up and was asked nothing. {@code reviews} are the cores whose
     * rules Claude reviewed, over the same home.
     */
    record Cores(ScreensFixture home, ScreensFixture applied, Core asking, Core unshown, Core ready, Core declined,
            Core toggling, Core dismissing, Core cancelling, Core closed, Core failing, Core failed, Core without,
            Core applying, Core questions, Core answering, Core answeringOnce, Core againAsking, Core askedAgain,
            Core inWords, Core byHand, Core idle, ReviewedRules.Cores reviews) implements AutoCloseable {
        static final String SAVED = """
                {"rules": [{"replace": 3, "before": null, "why": "As it is.", "rule": {"conditions": [
                   {"field": "description", "op": "contains", "value": "SAFOJEKILES"}], "merchant": "Safojekiles"}}],
                 "once": [], "notes": ""}""";
        static final String ARCHIVED = """
                {"rules": [{"replace": null, "before": null, "why": "A clothes shop.", "rule": {"conditions": [
                   {"field": "description", "op": "contains", "value": "ZODUTE"}], "category": "Clothing"}}],
                 "once": [], "notes": ""}""";

        static Cores in(Path folder) throws IOException {
            ScreensFixture home = ScreensFixture.samples(Files.createDirectory(folder.resolve("claude")));
            ScreensFixture applied = ScreensFixture.samples(Files.createDirectory(folder.resolve("claude-applied")));
            Core asking = Suggested.asking(home);
            asking.assist.afterImport(List.of(ScreensFixture.APPLE_LATE));
            Core declined = Suggested.ready(home);
            declined.assist.toggle(GROCER);
            declined.assist.takeUnshown();
            Core failed = home.withClaude();
            failed.claude.fail(new budget.core.app.AssistFailed(
                    "The program ended with an error (exit status 1).", "exit status: 1"));
            failed.assist.afterImport(List.of(FILE));
            failed.settled();
            Core without = home.restarted();
            without.assist.afterImport(List.of(FILE));
            Cores cores = new Cores(home, applied, asking, Suggested.ready(home), Suggested.ready(home), declined,
                    Suggested.ready(home), Suggested.ready(home), Suggested.asking(home),
                    Suggested.ready(home, SAVED),
                    Suggested.ready(home, ARCHIVED), failed, without, Suggested.ready(applied),
                    Suggested.questions(home), Suggested.questions(home), Suggested.questions(home),
                    Suggested.questions(home), Suggested.askingAgain(home), Suggested.inWords(home),
                    Suggested.ready(home), home.withClaude(), ReviewedRules.Cores.in(home, folder));
            home.decisions.setCategory(repair(home), home.category("Home Care"));
            home.categories.setArchived(home.category("Clothing"), true);
            return cores;
        }

        @Override
        public void close() {
            home.close();
            applied.close();
            reviews.close();
        }
    }
}
