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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.app.AssistService;
import budget.core.app.AssistService.Became;
import budget.core.app.Assistant;
import budget.core.app.HeldAssistant;
import budget.core.classify.Rule;
import budget.core.rpc.ScreensFixture.Core;
import budget.core.rpc.Shown.Form;
import budget.core.rpc.Shown.Line;
import budget.core.rpc.Shown.ListView;
import budget.core.rpc.Shown.Screen;
import budget.core.view.forms.ClaudeChoice;
import budget.core.view.screens.ProposalScreen;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * What Claude suggested, through the dispatcher, on the samples home with the proposal of {@link Suggested}.
 * Tests that write nothing share one copy of the home, each with a core of its own where it changes what the
 * core remembers; a test that saves a rule or applies works on a copy of its own.
 */
class ProposalScreensTest {
    private static final String RULES = "SELECT COUNT(*) AS n FROM change_log WHERE kind = 'rule'";
    private static final String DECISIONS = "SELECT COUNT(*) AS n FROM change_log WHERE kind = 'decision'";

    @TempDir
    static Path shared;
    static ScreensFixture f;
    static Core ready;

    @TempDir
    Path tmp;

    @BeforeAll
    static void build() {
        f = ScreensFixture.samples(shared);
        ready = Suggested.ready(f);
    }

    @AfterAll
    static void close() {
        f.close();
    }

    private static Params line(int n) {
        return ref("line", n);
    }

    private static Screen proposal(Core core) {
        return core.rpc.ask("screen.proposal").screen();
    }

    private static ListView rules(Core core) {
        return proposal(core).listWith("sets");
    }

    private static ListView once(Core core) {
        return proposal(core).listWith("category");
    }

    private static String state(Core core, int n) {
        return (n < Suggested.PURCHASE ? rules(core) : once(core)).row(n).text("state");
    }

    private static Rule rule(ScreensFixture fixture, String contains) {
        List<Rule> found = fixture.rules.all().stream()
                .filter(r -> r.spec().conditions().getFirst().value().equals(contains)).toList();
        assertEquals(1, found.size(), contains);
        return found.getFirst();
    }

    private static String classified(ScreensFixture fixture, String key) {
        return fixture.text("SELECT COALESCE(g.name, 'none') || ' by ' || k.source AS v FROM txn_class k "
                + "LEFT JOIN category g ON g.id = k.category_id WHERE k.txn_key = '" + key + "'");
    }

    @Test
    void aRuleLineSaysWhereItGoesHowManyOfThoseAskedAboutItDecidesAndHowManyOthersWouldChange() {
        ListView rules = rules(ready);
        assertEquals(List.of("New, tested last", "New, before rule 11", "In place of rule 2", "In place of rule 3",
                "—", "—"), rules.column("place"));
        // The charge of every other week: ten asked about, and one more that was given its category by hand.
        assertEquals(List.of("10", "10", "0", "—", "—", "—"), rules.column("decides"));
        assertEquals(List.of("1 would change", "—", "2 would change", "—", "—", "—"), rules.column("others"));
        assertEquals("warn", rules.row(Suggested.NARROWED).style("others"));
        assertEquals(List.of("Accepted", "Accepted", "Accepted", "Saved", "Refused", "Refused"),
                rules.column("state"));
        assertEquals(List.of("Accepted", "Accepted", "Accepted", "Refused"), once(ready).column("state"));
        assertEquals("6 to apply, 1 saved, 3 refused", proposal(ready).status());
        assertFalse(proposal(ready).actionIds().contains("answer"), "it has no question");
        int asked = ready.assist.proposal().orElseThrow().about().size();
        // Two rules decide ten each, and not the same ten; the rule that is saved decides none of those asked.
        assertEquals(List.of(new Became(20, 3, 0, asked - 23), asked), List.of(became(ready), became(ready).asked()));
        assertEquals(said(became(ready), "the suggested rules would decide 20, 3 are categorised once"),
                becameSaid(ready));
    }

    @Test
    void aLineIsAcceptedUntilTheUserSaysOtherwiseAndARefusedOneNever() {
        Core core = Suggested.ready(f);
        assertEquals("reload", core.rpc.ask("proposal.toggle", line(Suggested.GROCER)).nav());
        assertEquals("reload", core.rpc.ask("proposal.toggle", line(Suggested.TRIP)).nav());
        assertEquals(List.of("Not accepted", "Not accepted", "Accepted"), List.of(state(core, Suggested.GROCER),
                state(core, Suggested.TRIP), state(core, Suggested.RENT)));
        assertEquals("4 to apply, 2 not accepted, 1 saved, 3 refused", proposal(core).status());
        String reaches = " transactions Claude was not asked about. Opening a rule shows which.";
        assertEquals(List.of("Writes 1 new rule, 1 rule changed, 2 transactions given a category.",
                "2 of these rules also change" + reaches,
                "Each is an ordinary edit: a rule can be changed or deleted afterwards, and a category set again.",
                "5 other lines are dropped: not accepted, or refused."),
                core.rpc.ask("proposal.apply").form().lines());
        core.rpc.ask("proposal.toggle", line(Suggested.NARROWED));
        assertEquals(List.of("Writes 1 new rule, 2 transactions given a category.",
                "1 of these rules also changes" + reaches),
                core.rpc.ask("proposal.apply").form().lines().subList(0, 2));
        core.rpc.ask("proposal.toggle", line(Suggested.RENT));
        assertEquals(List.of("Writes 2 transactions given a category.",
                "Each is an ordinary edit: a rule can be changed or deleted afterwards, and a category set again.",
                "7 other lines are dropped: not accepted, or refused."),
                core.rpc.ask("proposal.apply").form().lines(), "a rule that is not written is not warned of");

        core.rpc.ask("proposal.toggle", line(Suggested.GROCER));
        assertEquals("Accepted", state(core, Suggested.GROCER));
        assertEquals("A line that is refused cannot be accepted.",
                core.rpc.error("proposal.toggle", line(Suggested.MARKED)).get("message").stringValue());
        assertEquals("The suggestions have no line 11.",
                core.rpc.error("proposal.toggle", line(11)).get("message").stringValue());
        assertEquals(AssistService.NO_PROPOSAL,
                f.rpc.error("proposal.toggle", line(1)).get("message").stringValue());
    }

    @Test
    void aLineOpensTheRuleFormFilledInOrItsTransaction() {
        Form added = ready.rpc.ask("proposal.open", line(Suggested.GROCER)).form();
        assertEquals("New rule", added.title());
        assertEquals(Map.of("field1", "description", "value1", "GAGEHIMELERU", "category",
                Long.toString(f.category("Groceries")), "note",
                "Suggested by Claude: A grocer, bought from most weeks."), RuleScreensTest.filled(added));
        assertEquals(f.rules.all().get(10).id(), added.submit().get("params").get("ref").get("before").asLong());
        Screen preview = ready.rpc.submit(added).screen();
        assertEquals("A new rule, as rule 11", preview.subtitle());

        Form edited = ready.rpc.ask("proposal.open", line(Suggested.NARROWED)).form();
        assertEquals("Edit rule 2", edited.title());
        assertEquals("RICA SUNAGASEV MONTHLY", edited.filled().get("value1"));
        assertEquals(f.rules.all().get(1).id(), edited.submit().get("params").get("ref").get("rule").asLong());

        assertEquals("Rule 3", ready.rpc.ask("proposal.open", line(Suggested.SAME)).screen().title());
        Shown trip = ready.rpc.ask("proposal.open", line(Suggested.TRIP));
        assertEquals(List.of("push", f.dated("2024-10-03", -6885)),
                List.of(trip.nav(), trip.screen().params().get("ref").get("txn").stringValue()));
        Shown refused = ready.rpc.ask("proposal.open", line(Suggested.NO_CATEGORY));
        assertEquals(List.of("none", "“Pets” is not a category that can be given."),
                List.of(refused.nav(), refused.message().get("text").stringValue()));
    }

    @Test
    void applyingWritesTheAcceptedLinesThatAreNotDoneAsOrdinaryEditsAndTheProposalIsGone() {
        try (ScreensFixture e = ScreensFixture.samples(tmp)) {
            Core core = Suggested.ready(e);
            long before = e.rules.all().get(10).id();
            String purchase = e.dated("2024-11-05", -53003);
            String trip = e.dated("2024-10-03", -6885);
            // The user saves the first line's rule by hand, from its form: tested last, as the line said.
            Screen preview = core.rpc.submit(core.rpc.ask("proposal.open", line(Suggested.RENT)).form()).screen();
            assertEquals("A new rule, as rule 13", preview.subtitle());
            assertEquals("Saved as rule 13. 11 transactions changed.",
                    core.rpc.follow(preview.call("save")).said("pop"));
            assertEquals("Saved", state(core, Suggested.RENT));
            core.rpc.ask("proposal.toggle", line(Suggested.TRIP));
            long rules = e.count(RULES);
            long decisions = e.count(DECISIONS);

            assertEquals("Wrote 2 rules and 2 categories.",
                    core.rpc.submit(core.rpc.ask("proposal.apply").form()).said("pop"));

            // The grocer's rule went in before the eleventh, so the one saved by hand is one further down.
            assertEquals(List.of(14, "Suggested by Claude: Paid every two weeks, as rent is."),
                    List.of(rule(e, "KUTEB ROTE").position(), rule(e, "KUTEB ROTE").spec().note()));
            Rule grocer = rule(e, "GAGEHIMELERU");
            assertEquals(List.of(11, "Suggested by Claude: A grocer, bought from most weeks.", 12),
                    List.of(grocer.position(), grocer.spec().note(),
                            e.rules.byId(before).orElseThrow().position()));
            assertEquals(List.of(2, "Suggested by Claude: The monthly plan only."),
                    List.of(rule(e, "RICA SUNAGASEV MONTHLY").position(),
                            rule(e, "RICA SUNAGASEV MONTHLY").spec().note()));
            assertEquals(List.of("Shopping by manual", "Home Care by manual", "none by none"),
                    List.of(classified(e, purchase), classified(e, Suggested.repair(e)), classified(e, trip)));
            assertEquals(List.of(rules + 2, decisions + 2), List.of(e.count(RULES), e.count(DECISIONS)));
            assertEquals(Optional.empty(), core.assist.proposal());
            assertEquals(List.of("No suggestions wait.",
                    "Claude is asked after an import that leaves transactions without a category."),
                    proposal(core).texts());
        }
    }

    @Test
    void aLineThatCannotBeWrittenStaysWithWhyAndThoseBeforeItAreWritten() {
        try (ScreensFixture e = ScreensFixture.samples(tmp)) {
            Core core = Suggested.ready(e);
            e.categories.setArchived(e.category("Groceries"), true);
            String why = "The category “Groceries” is archived. Bring it back to use it in a rule.";
            assertEquals(List.of("Cannot be applied", why),
                    List.of(state(core, Suggested.GROCER), rules(core).row(Suggested.GROCER).text("why")));

            Shown applied = core.rpc.submit(core.rpc.ask("proposal.apply").form());
            assertEquals("Wrote 1 rule, then a line could not be applied: " + why, applied.warned("reload"));
            assertEquals(13, rule(e, "KUTEB ROTE").position());
            assertEquals(List.of("Saved", "Cannot be applied", "Accepted", "Accepted"),
                    List.of(state(core, Suggested.RENT), state(core, Suggested.GROCER),
                            state(core, Suggested.NARROWED), state(core, Suggested.PURCHASE)));
            assertEquals("none by none", classified(e, e.dated("2024-11-05", -53003)));

            // Without that line the rest is written.
            core.rpc.ask("proposal.toggle", line(Suggested.GROCER));
            assertEquals("Wrote 1 rule and 3 categories.",
                    core.rpc.submit(core.rpc.ask("proposal.apply").form()).said("pop"));
            assertEquals(Optional.empty(), core.assist.proposal());
        }
    }

    private static Params question(long id) {
        return ref("question", id);
    }

    private static Form answering(Core core, long id) {
        return core.rpc.ask("proposal.answer.form", question(id)).form();
    }

    /** The form that the screen's action for answering a question opens. */
    private static Form next(Core core) {
        return core.rpc.follow(proposal(core).call("answer")).form();
    }

    private static Became became(Core core) {
        return core.assist.waiting().orElseThrow().became();
    }

    /** The screen's first text, which says what became of the transactions asked about. */
    private static List<String> becameSaid(Core core) {
        return Shown.texts(proposal(core).blocks("text").getFirst().get("lines"));
    }

    /** That text, where some have no suggestion: {@code counts} is what it says of each kind. */
    private static List<String> said(Became became, String counts) {
        return List.of("Of the " + became.asked() + " transactions Claude was asked about, " + counts + " and "
                + became.nothing() + " have no suggestion.", "Those " + became.nothing() + " stay without a "
                + "category; the patterns screen can ask about them again.",
                "Nothing is written until you apply; a line you do not accept is dropped then.");
    }

    /** How many of the transactions the proposal was asked about have no category in the database. */
    private static long uncategorized(ScreensFixture fixture, Core core) {
        return core.assist.proposal().orElseThrow().keys().stream()
                .filter(key -> classified(fixture, key).equals("none by none")).count();
    }

    /** The questions a screen shows: the first line of each text block between their heading and the notes. */
    private static List<String> questions(Screen screen) {
        List<String> firsts = screen.blocks("text").stream().map(b -> Shown.texts(b.get("lines")).getFirst())
                .filter(first -> !first.equals("Claude's notes")).toList();
        return firsts.subList(firsts.indexOf("Questions") + 1, firsts.size());
    }

    @Test
    void aQuestionIsAnsweredInWordsThatWaitUntilClaudeIsAskedAgainAndWhatComesBackJoins() {
        Core core = Suggested.questions(f);
        Screen shown = proposal(core);
        assertEquals("2 to apply, 3 questions open", shown.status());
        assertEquals(List.of("answer", "open", "accept", "ask", "apply", "categorize", "dismiss"), shown.actionIds());
        assertEquals(List.of("Answer a question", "N", "screen"), List.of(shown.label("answer"),
                shown.action("answer").get("key").stringValue(), shown.action("answer").get("scope").stringValue()));
        assertEquals(List.of("Questions", "Answer a question opens the next one: give its transactions a category, "
                + "the listed and the rest alike, or answer in words, which Ask again sends to Claude."),
                Shown.texts(shown.blocks("text").get(3).get("lines")));
        // Of a question's transactions the newest are listed, each opening the question; a row counts the rest.
        ListView unknownRows = shown.lists().get(2);
        assertEquals(List.of("Nov 30, 2024", "Nov 22, 2024", "Nov 16, 2024", "Nov 10, 2024", "Nov 5, 2024"),
                unknownRows.column("date"));
        assertEquals(List.of(Suggested.UNKNOWN),
                unknownRows.data().stream().map(l -> l.ref().get("question").asLong()).distinct().toList());
        Line rest = unknownRows.lines().getLast();
        assertEquals(List.of("group", "and 2 more of the 7 this question is about"),
                List.of(rest.kind(), rest.text("text")));
        assertNull(rest.ref());
        Form gym = core.rpc.ask("proposal.open", question(Suggested.GYM)).form();
        assertEquals(List.of("Answer Claude's question", Suggested.WORDS, "once"),
                List.of(gym.title(), gym.filled().get("answer"), gym.filled().get("as")));
        assertEquals("An answer in words waits until you ask again. It is sent to Claude as you write it, numbers "
                + "included.", gym.lines().getLast());
        assertEquals(gym, answering(core, Suggested.GYM));
        assertEquals("A question is answered, not accepted: open it.",
                core.rpc.error("proposal.toggle", question(Suggested.UNKNOWN)).get("message").stringValue());

        // The action answers the first open question without an answer, whichever that is then; once each has
        // one, the first open question, and it no longer leads.
        Form unknown = next(core);
        assertEquals(answering(core, Suggested.UNKNOWN), unknown);
        assertEquals(Map.of("answer", "Choose a category, or write an answer."),
                core.rpc.submit(unknown).form().errors());
        assertEquals(Map.of("answer", "With a category chosen nothing is sent to Claude: leave this empty.",
                "as", "Choose once or a rule.", "category", "Choose one of the categories listed."),
                core.rpc.submit(unknown, "category", "0", "as", "twice", "answer", "Rent.").form().errors());
        assertEquals("Your answer waits: Ask again sends it to Claude.",
                core.rpc.submit(unknown, "answer", " A plumber, 2 visits. ").said("reload"));
        Form repaired = next(core);
        assertEquals(answering(core, Suggested.REPAIRED), repaired);
        core.rpc.submit(repaired, "answer", "Of the house.").said("reload");
        assertEquals(List.of("open", "accept", "ask", "answer", "apply", "categorize", "dismiss"),
                proposal(core).actionIds());
        assertEquals(List.of(answering(core, Suggested.UNKNOWN), "A plumber, 2 visits."),
                List.of(next(core), next(core).filled().get("answer")));
        assertEquals("The answer is taken back.", core.rpc.submit(repaired, "answer", "").said("reload"));
        assertEquals("The answer is taken back.", core.rpc.submit(gym, "answer", "").said("reload"));
        assertEquals(answering(core, Suggested.GYM), next(core));
        assertEquals("answer", proposal(core).actionIds().getFirst());

        Form again = core.rpc.ask("proposal.ask").form();
        assertEquals(List.of("Ask Claude again?", Map.of("model", "opus", "effort", "high", "timeout_seconds", "600")),
                List.of(again.title(), again.filled()), "it is about what its proposal was asked about");
        assertEquals(List.of("Sends 1 answer of yours to Claude, with the transactions its question is about.",
                "2 questions without an answer stay as they are."), again.lines());
        assertEquals(Map.of("model", ClaudeChoice.NO_MODEL, "effort", ClaudeChoice.NO_EFFORT, "timeout_seconds",
                ClaudeChoice.NO_SECONDS), core.rpc.submit(again, "model", "--help", "effort", "most",
                        "timeout_seconds", "0", "max_transactions", "0").form().errors());
        assertTrue(core.claude.unasked(), "nothing a form sends is run unless it is one of the choices");
        assertEquals("Claude is asked again, with your answers.", core.rpc.submit(again, "model", "haiku", "effort",
                "low", "timeout_seconds", "30", "max_transactions", "7").said("reload"));
        Screen asking = proposal(core);
        assertEquals(List.of("Claude (haiku, low) is looking at " + Suggested.MANY + " transactions."),
                Shown.texts(asking.blocks().getFirst().get("lines")));
        Map<String, String> held = core.rpc.ask("import.form").form().filled();
        assertEquals(List.of("haiku", "low", "30", "100"), Stream.of("model", "effort", "timeout_seconds",
                "max_transactions").map(held::get).toList(),
                "every form that starts a job holds what was chosen last, and Ask again chooses no number");
        assertEquals("assist.poll", asking.node().get("refresh").get("call").get("method").stringValue());
        assertEquals(List.of("stop", "open", "accept", "apply", "categorize", "dismiss"), asking.actionIds());
        assertEquals(List.of("Questions"), Shown.texts(asking.blocks("text").get(4).get("lines")),
                "nothing says how to answer while none can be");
        assertEquals(AssistService.BUSY,
                core.rpc.error("proposal.answer.form", question(Suggested.GYM)).get("message").stringValue());
        HeldAssistant.Question sent = core.claude.question();
        assertEquals(new Assistant.With("haiku", "low", Duration.ofSeconds(30), 100), sent.with());
        String prompt = sent.prompt();
        assertEquals(List.of(
                "{\"txns\":[1,2,3,4,5,6,7],\"question\":\"Charges I cannot place. What are they?\","
                        + "\"answer\":\"A plumber, 2 visits.\"}"),
                prompt.lines().filter(l -> l.startsWith("{\"txns\"")).toList(),
                "only the question with an answer is sent");
        assertEquals("none", core.rpc.ask("assist.poll").nav());

        core.claude.answer("""
                {"once": [{"txn": 1, "category": "Housing", "why": "The plumber."}],
                 "questions": [{"txns": [2], "question": "And the second visit?"}], "notes": "One is left."}""");
        core.settled();
        assertEquals("reload", core.rpc.ask("assist.poll").nav(), "the user has the proposal's screen already");
        Screen joined = proposal(core);
        assertEquals("3 to apply, 3 questions open", joined.status());
        assertEquals("answer", joined.actionIds().getFirst());
        assertEquals(answering(core, Suggested.GYM), next(core));
        assertEquals(List.of("Is this a membership, or a single visit?",
                "Was this a repair of the house or of the car?", "And this one?", "And the second visit?"),
                questions(joined), "the question that was sent gave way; the others stay as they were");
        assertEquals(List.of("Accepted", "Accepted"), once(core).column("state"));
        assertEquals(List.of("Claude's notes", "I asked where a category would have been a guess.", "One is left."),
                Shown.texts(joined.blocks("text").getLast().get("lines")));
    }

    @Test
    void aQuestionAnsweredWithACategoryMakesLinesOrARuleAndApplyingKeepsWhatIsStillOpen() {
        try (ScreensFixture e = ScreensFixture.samples(tmp)) {
            Core core = Suggested.questions(e);
            String housing = Long.toString(e.category("Housing"));
            long asked = uncategorized(e, core);
            // The ten of the rule, the gym's among them; the fare; the seven and the repair; and the rest.
            assertEquals(new Became(10, 1, Suggested.MANY + 1, (int) asked - 19), became(core));
            assertEquals(said(became(core), "the suggested rules would decide 10, 1 is categorised once, the "
                    + "questions are about 8"), becameSaid(core));
            assertEquals(Suggested.MANY + " lines give Housing once, when you apply.",
                    core.rpc.submit(next(core), "category", housing).said("reload"));
            Became answered = new Became(10, 1 + Suggested.MANY, 1, (int) asked - 19);
            assertEquals(answered, became(core));
            assertEquals(Stream.concat(Stream.of("Travel"), Collections.nCopies(Suggested.MANY, "Housing").stream())
                    .toList(), once(core).column("category"), "every transaction of the question has its line");
            assertEquals("Your answer to: Charges I cannot place. What are they?",
                    once(core).lines().getLast().text("why"));
            assertEquals("9 to apply, 2 questions open", proposal(core).status());

            // As a rule: the rule form as the question's transaction starts one, with the category chosen.
            assertEquals(answering(core, Suggested.REPAIRED), next(core), "the gym's has an answer in words");
            Form gym = answering(core, Suggested.GYM);
            String named = proposal(core).lists().get(2).lines().getFirst().text("text");
            Form rule = core.rpc.submit(gym, "category", housing, "as", "rule", "answer", "").form();
            assertEquals("New rule", rule.title());
            assertEquals(List.of("description", housing), List.of(rule.filled().get("field1"),
                    rule.filled().get("category")));
            assertTrue(named.toLowerCase(Locale.ROOT).contains(rule.filled().get("value1")), rule.filled().toString());
            core.rpc.follow(core.rpc.submit(rule).screen().call("save")).said("pop");
            assertEquals(List.of("Answered: its transaction has a category."), proposal(core).blocks("text").stream()
                    .map(b -> Shown.texts(b.get("lines"))).filter(l -> l.getFirst().startsWith("Is this a member"))
                    .map(List::getLast).toList());

            Form sure = core.rpc.ask("proposal.apply").form();
            assertEquals("1 question stays open, and the suggestions with it, unless what is written gives the "
                    + "transactions a category.", sure.lines().getLast());
            String wrote = core.rpc.submit(sure).said("reload");
            assertTrue(wrote.endsWith(" 1 question is still open."), wrote);
            Screen left = proposal(core);
            assertEquals(List.of("0 to apply, 1 question open", List.of("answer", "open", "categorize", "dismiss")),
                    List.of(left.status(), left.actionIds()));
            assertEquals(List.of("Was this a repair of the house or of the car?"), questions(left));
            assertEquals(answering(core, Suggested.REPAIRED), next(core));
            // What is written bears the counts out: all that is left without a category is what Claude said
            // nothing of and what the open question is about.
            assertEquals(answered, became(core));
            assertEquals(said(answered, "rules decide 10, 8 are categorised once, the question is about 1"),
                    becameSaid(core));
            assertEquals(answered.nothing() + 1, uncategorized(e, core));

            e.decisions.setCategory(Suggested.repair(e), e.category("Home Care"));
            assertEquals(List.of("open", "apply", "categorize", "dismiss"), proposal(core).actionIds());
            assertEquals("Its transactions have a category now, so nothing is left to answer.", core.rpc.error(
                    "proposal.answer.form", question(Suggested.REPAIRED)).get("message").stringValue());
            Form close = core.rpc.ask("proposal.apply").form();
            assertEquals(List.of("Close Claude's suggestions?", "Close"), List.of(close.title(), close.submitLabel()));
            core.rpc.submit(close).said("pop");
            assertEquals(Optional.empty(), core.assist.proposal());
        }
    }

    /** The category form that Categorize opens on a row of the proposal, which is that row's transaction's. */
    private static Form categorizing(Core core, Line row) {
        return core.rpc.follow(proposal(core).call("categorize"), row.ref()).form();
    }

    @Test
    void aTransactionOfAQuestionIsGivenItsCategoryByItselfAndEveryRowSaysWhatItsTransactionHas() {
        try (ScreensFixture e = ScreensFixture.samples(tmp)) {
            Core core = Suggested.ready(e, """
                    {"rules": [], "once": [{"txn": 3, "category": "Travel", "why": "A fare."}],
                     "questions": [{"txns": [1, 2], "question": "A pair. What are they?"}], "notes": ""}""");
            Screen shown = proposal(core);
            assertEquals(List.of("open", "accept", "apply", "categorize", "dismiss"),
                    shown.actionIds().subList(1, 6));
            assertEquals(List.of("Categorize", "c", "row"), List.of(shown.label("categorize"),
                    shown.action("categorize").get("key").stringValue(),
                    shown.action("categorize").get("scope").stringValue()));
            ListView pair = shown.lists().get(1);
            assertEquals(List.of("Transaction", "Category", "Amount", "Date", "Account"), pair.titles());
            assertEquals(List.of("—", "—"), pair.column("category"));
            List<String> keys = pair.data().stream().map(l -> l.ref().get("txn").stringValue()).toList();
            assertEquals(List.of(2, List.of(1L, 1L)), List.of(Set.copyOf(keys).size(),
                    pair.data().stream().map(l -> l.ref().get("question").asLong()).toList()));

            // The form is the one a list of transactions opens for the row's transaction, and so is its submit.
            Form first = categorizing(core, pair.data().getFirst());
            assertEquals(core.rpc.ask("txn.categorize.form", ref(keys.getFirst())).form(), first);
            assertEquals("Categorized as Housing.",
                    core.rpc.submit(first, "category", Long.toString(e.category("Housing"))).said());
            assertEquals(List.of(List.of("Housing", "—"), List.of("A pair. What are they?", "Not answered.")),
                    List.of(proposal(core).lists().get(1).column("category"),
                            Shown.texts(proposal(core).blocks("text").get(3).get("lines"))));
            assertEquals("This transaction, once", answering(core, 1).labels("as").getFirst(),
                    "an answer is for what is left");
            core.rpc.submit(categorizing(core, pair.data().getLast()), "category",
                    Long.toString(e.category("Home Care"))).said();
            Screen both = proposal(core);
            assertEquals(List.of(List.of("Housing", "Home Care"),
                    List.of("A pair. What are they?", "Answered: its transactions have a category."),
                    "1 to apply"),
                    List.of(both.lists().get(1).column("category"),
                            Shown.texts(both.blocks("text").get(3).get("lines")), both.status()));
            assertFalse(both.actionIds().contains("answer"));
            assertEquals(List.of("Housing by manual", "Home Care by manual"),
                    keys.stream().map(key -> classified(e, key)).toList());
            // Given another category, the first says so at once.
            core.rpc.submit(categorizing(core, pair.data().getFirst()), "category",
                    Long.toString(e.category("Travel"))).said();
            assertEquals(List.of("Travel", "Home Care"), proposal(core).lists().get(1).column("category"));

            // A line that categorises once has a transaction of its own: with a category it has nothing left
            // to do, and it shows the one its transaction has.
            Line fare = once(core).data().getFirst();
            assertEquals(List.of("Accepted", "Travel"), List.of(fare.text("state"), fare.text("category")));
            core.rpc.submit(categorizing(core, fare), "category", Long.toString(e.category("Housing"))).said();
            Line had = once(core).data().getFirst();
            assertEquals(List.of("Has a category", "Housing", "0 to apply, 1 has a category"),
                    List.of(had.text("state"), had.text("category"), proposal(core).status()));

            assertEquals(List.of(AssistMethods.NOT_OF_THE_QUESTION, AssistService.NO_QUESTION),
                    Stream.of(Params.of("question", 1, "txn", Suggested.repair(e)),
                            Params.of("question", 9, "txn", keys.getFirst()))
                            .map(row -> core.rpc.error("proposal.categorize.form", Params.of("ref", row))
                                    .get("message").stringValue()).toList());
        }
        assertEquals(AssistMethods.NO_TRANSACTION_OF_ITS_OWN,
                ready.rpc.error("proposal.categorize.form", line(Suggested.RENT)).get("message").stringValue());
    }

    @Test
    void dismissingDropsTheProposalAndClearsAJobThatFailed() {
        Core core = Suggested.ready(f);
        Form sure = core.rpc.ask("proposal.dismiss").form();
        assertEquals(List.of("Dismiss Claude's suggestions?", "Dismiss"), List.of(sure.title(), sure.submitLabel()));
        assertEquals("Claude's suggestions are dismissed.", core.rpc.submit(sure).said("pop"));
        assertEquals(Optional.empty(), core.assist.proposal());
        assertEquals(AssistService.NO_PROPOSAL,
                core.rpc.error("proposal.dismiss", Params.of()).get("message").stringValue());

        Core failed = f.withClaude();
        failed.claude.fail(new IllegalStateException("a fault"));
        failed.assist.afterImport(List.of(Suggested.FILE));
        failed.settled();
        Form clear = failed.rpc.ask("proposal.dismiss").form();
        assertEquals(List.of("Clear Claude's failure?", "Clear"), List.of(clear.title(), clear.submitLabel()));
        assertEquals("Cleared.", failed.rpc.submit(clear).said("reload"));
        assertEquals(new AssistService.Job.None(), failed.assist.job());
    }
}
