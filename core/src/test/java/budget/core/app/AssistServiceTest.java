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

package budget.core.app;

import static budget.core.app.HeldAssistant.STANDARD;
import static budget.core.app.Pipeline.CITI;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.LogCapture;
import budget.core.app.AssistService.Applied;
import budget.core.app.AssistService.Asks;
import budget.core.app.AssistService.Entry;
import budget.core.app.AssistService.Job;
import budget.core.app.AssistService.Missed;
import budget.core.app.AssistService.Posed;
import budget.core.app.AssistService.Proposal;
import budget.core.app.AssistService.Said;
import budget.core.app.AssistService.Waiting;
import budget.core.app.BrowseService.FileSummary;
import budget.core.app.Pipeline.AfterA;
import budget.core.assist.Answer.OnceLine;
import budget.core.assist.Answer.Question;
import budget.core.assist.Answer.RefusedRule;
import budget.core.assist.Answer.RuleLine;
import budget.core.assist.Asked.AskedTxn;
import budget.core.assist.Look;
import budget.core.assist.Prompts;
import budget.core.model.DomainException;
import budget.core.store.Txns;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AssistServiceTest {
    private static final Duration SOON = Duration.ofSeconds(30);
    private static final String NOTHING = "{\"rules\": [], \"once\": [], \"notes\": \"\"}";

    @TempDir
    Path home;
    private final HeldAssistant claude = new HeldAssistant();
    private Pipeline p;
    private AssistService assist;

    @AfterEach
    void close() {
        if (assist != null) {
            assist.close();
            assertTrue(assist.awaitEnd(SOON));
        }
        if (p != null) {
            p.close();
        }
    }

    private AssistService over(Pipeline pipeline, Optional<Assistant> assistant) {
        p = pipeline;
        assist = new AssistService(p.db, p.stores, p.browse, p.rules, p.decisions, assistant, p.clock);
        return assist;
    }

    /** The ledger after file A with Claude set up, and the id of that file. */
    private long afterA() {
        over(Pipeline.afterA(home).p(), Optional.of(claude));
        return p.file(Pipeline.A);
    }

    private Job ended() {
        assertTrue(assist.awaitEnd(SOON));
        return assist.job();
    }

    @Test
    void whatAnImportLeftUncategorisedIsAskedAboutOffTheRequestThreadAndTheAnswerIsTheProposal() {
        AfterA a = Pipeline.afterA(home);
        over(a.p(), Optional.of(claude));
        long rule = p.rules.add(Pipeline.rule(a.groceries(), null, Pipeline.description("GROCER"))).rule().id();
        long file = p.file(Pipeline.A);
        try (LogCapture log = LogCapture.of(AssistService.class)) {
            assist.afterImport(List.of(file));

            assertEquals(new Job.Asking(p.clock.instant(), 2, 0, Set.of(file), 0, 0, STANDARD, 0), assist.job());
            HeldAssistant.Question asked = claude.question();
            assertEquals(Prompts.SYSTEM, asked.system());
            assertTrue(asked.prompt().contains("""
                    <rules>
                    {"n":1,"conditions":[{"field":"description","op":"contains","value":"GROCER"}],\
                    "category":"Groceries","decides":1}
                    </rules>

                    <transactions>
                    {"n":1,"date":"2024-03-12","amount":"-$30.00","account":"citi","description":"BOOKS"}
                    {"n":2,"date":"2024-03-09","amount":"-$14.25","account":"citi","description":"CAFE"}
                    </transactions>
                    """), asked.prompt());
            assertTrue(asked.schema().contains("\"maximum\":2"), asked.schema());
            assertEquals(Optional.empty(), assist.proposal());

            p.clock.set(p.clock.instant().plusSeconds(90));
            claude.answer("""
                    {"rules": [{"replace": null, "before": 1, "why": "A cafe.", "rule": {"conditions": [
                       {"field": "description", "op": "contains", "value": "CAFE"}], "category": "Dining Out"}}],
                     "once": [{"txn": 1, "category": "Shopping", "why": "Books."},
                              {"txn": 3, "category": "Shopping", "why": "Nothing."}],
                     "notes": "That is all."}""");

            assertEquals(new Job.None(), ended());
            Proposal proposal = assist.proposal().orElseThrow();
            assertEquals(Set.of(file), proposal.files());
            assertEquals(List.of(a.books(), a.cafe()), proposal.keys());
            assertEquals(new Entry(new RuleLine(null, rule, Pipeline.rule(a.dining(), null,
                    Pipeline.description("CAFE")), "A cafe."), true, null), proposal.lines().get(0));
            assertEquals(new Entry(new OnceLine(a.books(), a.shopping(), "Books."), true, null),
                    proposal.lines().get(1));
            assertEquals(List.of(true, false), List.of(proposal.lines().get(2).refused(),
                    proposal.lines().get(2).accepted()));
            assertEquals("That is all.", proposal.notes());
            assertFalse(proposal.shown());
            assertEquals(List.of("assist: asking (opus, high) about 2 transactions, 1 rules",
                    "assist: answered in 90000 ms: 1 rules, 1 once, 0 questions, 1 refused"), log.lines());
        }
    }

    private static Assistant.With limited(long millis, int most) {
        return new Assistant.With(STANDARD.model(), STANDARD.effort(), Duration.ofMillis(millis), most);
    }

    @Test
    void aJobIsMadeWithWhatWasChosenLastAndOnlyWhatIsOfferedOrInItsRangeCanBeChosen() {
        long file = afterA();
        assertEquals(Optional.of(STANDARD), assist.chosen());
        assertEquals(Assistant.MODELS, assist.models());
        Assistant.With other = new Assistant.With("haiku", "low", Duration.ofSeconds(3600), 1000);

        assist.choose(limited(1000, 1));
        assist.choose(other);
        for (Assistant.With unknown : List.of(HeldAssistant.with("--version", "low"),
                HeldAssistant.with("haiku", "highest"), HeldAssistant.with("", ""), limited(0, 100),
                limited(-1000, 100), limited(1500, 100), limited(3_601_000, 100), limited(600_000, 0),
                limited(600_000, 1001))) {
            assertThrows(DomainException.class, () -> assist.choose(unknown), unknown.toString());
        }
        assertEquals(Optional.of(other), assist.chosen());
        assist.afterImport(List.of(file));
        assist.choose(STANDARD);

        assertEquals(other, ((Job.Asking) assist.job()).with(), "a job keeps what it was started with");
        assertEquals(other, claude.question().with());
        assertEquals(Optional.of(STANDARD), assist.chosen());
    }

    /**
     * The runs of each kind of job about the uncategorised: an import's, its further run once it looked, one
     * asked by hand and Ask again. What is chosen while a job asks is for the next job.
     */
    @Test
    void eachRunHasTheTimeLimitAndTheJobIsAboutAsManyAsWereChosenWhenItBegan() {
        long file = afterA();
        Assistant.With few = new Assistant.With("haiku", "low", Duration.ofSeconds(45), 2);
        assist.choose(few);
        assertEquals(List.of(2, 1), List.of(assist.shown().transactions(), assist.shown().more()));

        assist.afterImport(List.of(file));
        assertEquals(new Job.Asking(p.clock.instant(), 2, 1, Set.of(file), 0, 0, few, 0), assist.job());
        HeldAssistant.Question newest = claude.question();
        assertEquals(List.of(few, List.of("GROCER", "BOOKS")), List.of(newest.with(), descriptions(newest.prompt())));
        Assistant.With one = new Assistant.With("sonnet", "max", Duration.ofSeconds(90), 1);
        assist.choose(one);
        claude.answer(look("grocer", 120));
        assertEquals(few, claude.question().with(), "the run after a look is the job's");
        claude.answer("{}");
        assertEquals(new Job.None(), ended());

        assertEquals(1, assist.askByHand());
        assertEquals(new Job.Asking(p.clock.instant(), 1, 2, Set.of(file), 0, 0, one, 0), assist.job());
        assertEquals(one, claude.question().with());
        assist.choose(STANDARD);
        assertEquals(3, assist.shown().transactions());
        claude.answer("{}");
        ended();
        assist.askByHand();
        claude.question();
        claude.answer("{\"questions\": [{\"txns\": [1, 2], \"question\": \"What are they?\"}]}");
        ended();

        // Ask again is about what its questions are about, however few were chosen.
        assist.choose(one);
        assist.answer(assist.waiting().orElseThrow().questions().getFirst().posed().id(), "A hobby.");
        assist.askAgain();
        assertEquals(new Job.Asking(p.clock.instant(), 2, 0, Set.of(file), 0, 0, one, 0), assist.job());
        assertEquals(one, claude.question().with());
    }

    @Test
    void theModelOfCoreYamlIsOfferedWhenItIsAnotherAndNothingIsChosenWhereClaudeIsNotSetUp() {
        Assistant.With own = HeldAssistant.with("a-model-of-ones-own", "max");
        AssistService with = over(Pipeline.afterA(home).p(), Optional.of(new Assistant() {
            @Override
            public With standard() {
                return own;
            }

            @Override
            public String ask(String system, String prompt, String schema, With how) {
                throw new AssertionError("nothing is asked");
            }
        }));
        assertEquals(Optional.of(own), with.chosen());
        assertEquals(List.of("opus", "sonnet", "haiku", "fable", own.model()), with.models());

        AssistService without = new AssistService(p.db, p.stores, p.browse, p.rules, p.decisions,
                Optional.empty(), p.clock);
        assertEquals(Optional.empty(), without.chosen());
        assertEquals(AssistService.NOT_SET_UP,
                assertThrows(DomainException.class, () -> without.choose(STANDARD)).getMessage());
    }

    @Test
    void askedByHandItIsAboutEverythingUncategorisedAsShownAndItsAnswerTakesThePlaceOfAProposalThatWaits() {
        long file = afterA();
        assist.afterImport(List.of(file));
        claude.question();
        claude.answer("{\"questions\": [{\"txns\": [1], \"question\": \"What is it?\"}]}");
        assertEquals(new Job.None(), ended());
        long first = assist.proposal().orElseThrow().serial();
        AssistService.Shown shown = assist.shown();

        assist.askByHand();

        assertEquals(new Job.Asking(p.clock.instant(), 3, 0, Set.of(file), 0, 0, STANDARD, 0), assist.job());
        HeldAssistant.Question asked = claude.question();
        assertEquals(new AssistService.Shown(Prompts.SYSTEM, asked.prompt(), 3, 0), shown,
                "what was shown is what is sent");
        assertEquals(Prompts.SYSTEM, asked.system());
        assertTrue(asked.prompt().contains("\"description\":\"GROCER\""), asked.prompt());
        assertEquals(AssistService.BUSY,
                assertThrows(DomainException.class, assist::askByHand).getMessage());
        claude.answer("{}");

        assertEquals(new Job.None(), ended());
        Proposal second = assist.proposal().orElseThrow();
        assertTrue(second.serial() > first);
        assertEquals(List.of(List.of(), Set.of(file)), List.of(second.questions(), second.files()),
                "the questions of the proposal that waited went with it");
    }

    @Test
    void byHandNothingIsAskedWithoutClaudeOrWithNothingUncategorisedAndWhatWouldBeSentIsShownAllTheSame() {
        AfterA a = Pipeline.afterA(home);
        over(a.p(), Optional.empty());
        assertEquals(AssistService.NOT_SET_UP,
                assertThrows(DomainException.class, assist::askByHand).getMessage());
        assertEquals(3, assist.shown().transactions());

        over(p, Optional.of(claude));
        p.rules.add(Pipeline.rule(a.shopping(), null, Pipeline.anything()));
        assertEquals(AssistService.NOTHING_UNCATEGORISED,
                assertThrows(DomainException.class, assist::askByHand).getMessage());
        AssistService.Shown nothing = assist.shown();
        assertEquals(List.of(0, 0), List.of(nothing.transactions(), nothing.more()));
        assertTrue(nothing.prompt().contains("<transactions>\n(none)\n</transactions>"), nothing.prompt());
        assertTrue(claude.unasked());
    }

    @Test
    void nothingIsAskedWhenClaudeIsNotSetUpOrTheImportLeftNothingUncategorised() {
        AfterA a = Pipeline.afterA(home);
        long file = over(a.p(), Optional.empty()).setUp() ? 0 : p.file(Pipeline.A);
        assist.afterImport(List.of(file));
        assertEquals(new Said(new Job.None(), false, Missed.NOT_SET_UP), assist.said(List.of(file)));
        assertEquals(new Said(new Job.None(), false, null), assist.said());

        over(p, Optional.of(claude));
        assertTrue(assist.setUp());
        p.rules.add(Pipeline.rule(a.shopping(), null, Pipeline.anything()));
        assist.afterImport(List.of(file));
        assist.afterImport(List.of());
        assertEquals(new Job.None(), ended());
        assertEquals(new Said(new Job.None(), false, null), assist.said(List.of(file)));
        assertTrue(claude.unasked());
    }

    @Test
    void whileAJobIsAskingAnotherImportStartsNoneAndCancellingStopsTheAsking() {
        long a = afterA();
        long b = p.upload(Pipeline.B_AT, Pipeline.B, "b.csv").file().id();
        try (LogCapture log = LogCapture.of(AssistService.class)) {
            assist.afterImport(List.of(a));
            Job asking = assist.job();
            claude.question();

            assist.afterImport(List.of(b));
            assertEquals(asking, assist.job());
            assertEquals(new Said(new Job.None(), false, Missed.BUSY), assist.said(List.of(b)));
            assertEquals(new Said(asking, false, null), assist.said(List.of(a)));
            assertEquals(new Said(asking, false, null), assist.said());

            assertTrue(assist.cancel());
            assertEquals(new Job.None(), ended());
            assertFalse(assist.cancel(), "nothing is asking now");
            assertEquals(Optional.empty(), assist.proposal());
            assertTrue(claude.unasked());
            assertEquals("assist: cancelled", log.lines().getLast());
        }
    }

    @Test
    void closingStopsAJobThatIsAsking() {
        long file = afterA();
        assist.afterImport(List.of(file));
        claude.question();
        assist.close();
        assertEquals(new Job.None(), ended());
    }

    @Test
    void aJobThatFailsSaysWhyAndTheLogHasEverythingWithThePrompt() {
        long file = afterA();
        try (LogCapture log = LogCapture.of(AssistService.class)) {
            claude.fail(new AssistFailed("The program ended with an error (exit status 3).", "exit status: 3\nboom"));
            assist.afterImport(List.of(file));
            assertEquals(new Job.Failed("The program ended with an error (exit status 3).", Set.of(file), false),
                    ended());
            String logged = log.warnings().getLast();
            for (String part : List.of("exit status 3", "boom", "--- prompt ---", "\"description\":\"BOOKS\"")) {
                assertTrue(logged.contains(part), logged);
            }

            claude.answer("[]");
            assist.afterImport(List.of(file));
            assertEquals(new Job.Failed("The answer is not an object whose rules, once, questions and look are "
                    + "lists.", Set.of(file), false), ended());
            assertTrue(log.warnings().getLast().contains("the answer: []"), log.warnings().getLast());

            claude.fail(new IllegalStateException("a fault"));
            assist.afterImport(List.of(file));
            assertEquals(new Job.Failed("The core failed while asking; its log says how.", Set.of(file), false),
                    ended());
            assertInstanceOf(IllegalStateException.class, log.thrown().getLast());
            assertEquals(Optional.empty(), assist.proposal());
        }
    }

    @Test
    void withNoCategoryToGiveNothingIsSent() {
        over(Pipeline.withCiti(home), Optional.of(claude));
        long file = p.upload(Pipeline.A_AT, Pipeline.A, "a.csv").file().id();
        assist.afterImport(List.of(file));
        assertEquals(new Job.Failed("There is no category that can be given, so nothing was asked.", Set.of(file),
                false), ended());
        assertTrue(claude.unasked());
    }

    @Test
    void withAProposalWaitingTheNextJobIsAlsoAboutWhatItLeftUncategorisedAndItsAnswerTakesItsPlace() {
        AfterA a = Pipeline.afterA(home);
        over(a.p(), Optional.of(claude));
        long first = p.file(Pipeline.A);
        claude.answer(NOTHING);
        assist.afterImport(List.of(first));
        claude.question();
        ended();
        Proposal waiting = assist.proposal().orElseThrow();
        assertEquals(List.of(a.grocer(), a.books(), a.cafe()), waiting.keys());

        p.decisions.setCategory(a.cafe(), a.dining());
        long second = p.upload(Pipeline.B_AT, Pipeline.B, "b.csv").file().id();
        assist.afterImport(List.of(second));
        assertEquals(Set.of(first, second), ((Job.Asking) assist.job()).files());
        String prompt = claude.question().prompt();
        assertEquals(List.of("FUEL", "GROCER", "BOOKSHOP"), descriptions(prompt), "the cafe has a category now");
        assertEquals(Optional.of(waiting), assist.proposal(), "the earlier proposal waits until the answer");

        claude.answer(NOTHING);
        ended();
        Proposal next = assist.proposal().orElseThrow();
        assertEquals(Set.of(first, second), next.files());
        assertEquals(List.of(p.key(CITI, "FUEL"), a.grocer(), p.key(CITI, "BOOKSHOP")), next.keys());
    }

    @Test
    void aQuestionIsAboutTheNewestTransactionsUpToTheMostAndNoTextOfTheSamplesKeepsADigit() {
        over(SamplesHome.imported(home), Optional.of(claude));
        List<Long> files = p.browse.files().stream().map(FileSummary::id).toList();
        int uncategorised = p.db.read(sql -> p.txns.uncategorizedOf(sql, files, List.of())).size();
        assertTrue(uncategorised > STANDARD.most(), "the samples leave more than one question holds");

        assist.afterImport(files);
        Job.Asking asking = assertInstanceOf(Job.Asking.class, assist.job());
        assertEquals(STANDARD.most(), asking.transactions());
        assertEquals(uncategorised - STANDARD.most(), asking.more());
        List<String> dates = claude.question().prompt().lines().filter(l -> l.startsWith("{\"n\":"))
                .map(l -> l.substring(l.indexOf("\"date\":\"") + 8, l.indexOf("\"date\":\"") + 18)).toList();
        assertEquals(STANDARD.most(), dates.size());
        assertEquals(dates.stream().sorted(Comparator.reverseOrder()).toList(), dates);
    }

    private static String question(int txn, String words) {
        return "{\"txns\": [" + txn + "], \"question\": \"" + words + "\"}";
    }

    private String refused(Runnable call) {
        return assertThrows(DomainException.class, call::run).getMessage();
    }

    /** After file A with nothing categorised, asked, and answered with that; the grocer is 1, the books 2. */
    private AfterA answered(String answer) {
        AfterA a = Pipeline.afterA(home);
        over(a.p(), Optional.of(claude));
        assist.afterImport(List.of(p.file(Pipeline.A)));
        claude.question();
        claude.answer(answer);
        ended();
        return a;
    }

    @Test
    void aQuestionWaitsInTheProposalUntilItIsAnsweredOrItsTransactionsHaveACategory() {
        AfterA a = answered("""
                {"questions": [%s, {"txns": [3, 2], "question": "Books and coffee?"}, %s]}""".formatted(
                        question(1, "Is the grocer food?"), question(9, "Which?")));
        List<Posed> posed = assist.proposal().orElseThrow().questions();
        assertEquals(List.of(new Posed(1, new Question(List.of(a.grocer()), "Is the grocer food?"), null),
                new Posed(2, new Question(List.of(a.cafe(), a.books()), "Books and coffee?"), null)),
                posed.subList(0, 2));
        assertTrue(posed.get(2).refused());
        Waiting waiting = assist.waiting().orElseThrow();
        assertEquals(List.of(true, true, false), waiting.questions().stream().map(Asks::open).toList());
        assertEquals(List.of(a.books(), a.cafe()),
                waiting.questions().get(1).left().stream().map(AskedTxn::key).toList(),
                "the newest first, in whatever order Claude named them");

        assist.answer(1, " Yes, food. ");
        assertEquals("Yes, food.", assist.proposal().orElseThrow().questions().getFirst().answer());
        assertTrue(assist.waiting().orElseThrow().answered());
        assist.answer(1, " ");
        assertFalse(assist.waiting().orElseThrow().answered(), "no words take the answer back");

        assertEquals("That is not a category that can be given.",
                refused(() -> assist.answerOnce(2, p.category("Reimbursed"))));
        p.decisions.setCategory(a.cafe(), a.dining());
        assertEquals(1, assist.answerOnce(2, a.shopping()), "the cafe has a category by now");
        Proposal now = assist.proposal().orElseThrow();
        assertEquals(List.of(new Entry(new OnceLine(a.books(), a.shopping(), "Your answer to: Books and coffee?"),
                true, null)), now.lines());
        assertEquals(List.of(1L, 3L), now.questions().stream().map(Posed::id).toList());

        assertEquals(AssistService.NO_QUESTION, refused(() -> assist.answer(2, "Both.")));
        assertEquals("A question that is refused cannot be answered.", refused(() -> assist.answer(3, "This.")));
        p.decisions.setCategory(a.grocer(), a.groceries());
        assertTrue(assist.waiting().orElseThrow().questions().getFirst().done());
        assertEquals("Its transactions have a category now, so nothing is left to answer.",
                refused(() -> assist.answerOnce(1, a.groceries())));

        assertEquals(new Applied(0, 1, null, 0), assist.apply());
        assertEquals(Optional.empty(), assist.proposal(), "no line and no open question is left");
    }

    @Test
    void askingAgainSendsTheAnsweredQuestionsAndWhatComesBackJoinsWhileTheOthersStay() {
        String replace = """
                {"replace": 1, "before": null, "why": "Wider.", "rule": {"conditions": [
                  {"field": "description", "op": "contains", "value": "%s"}], "category": "Groceries"}}""";
        AfterA a = Pipeline.afterA(home);
        over(a.p(), Optional.of(claude));
        long rule = p.rules.add(Pipeline.rule(a.groceries(), null, Pipeline.description("GROCER"))).rule().id();
        long file = p.file(Pipeline.A);
        assist.afterImport(List.of(file));
        claude.question();
        claude.answer("{\"rules\": [" + replace.formatted("GROC") + "], \"questions\": ["
                + question(1, "What are the books for?") + ", " + question(2, "Is the cafe a habit?")
                + "], \"notes\": \"First.\"}");
        ended();
        assist.toggle(1);
        assist.takeUnshown();
        Proposal first = assist.proposal().orElseThrow();
        assertEquals(AssistService.NO_ANSWER, refused(assist::askAgain));

        try (LogCapture log = LogCapture.of(AssistService.class)) {
            assist.answer(1, "Gifts, 2 of them.");
            assist.askAgain();
            assertEquals(new Job.Asking(p.clock.instant(), 1, 0, Set.of(file), 0, 0, STANDARD, 0), assist.job());
            String prompt = claude.question().prompt();
            assertEquals("""
                    <transactions>
                    {"n":1,"date":"2024-03-12","amount":"-$30.00","account":"citi","description":"BOOKS"}
                    </transactions>

                    <questions>
                    {"txns":[1],"question":"What are the books for?","answer":"Gifts, 2 of them."}
                    </questions>

                    These are the transactions of the questions the person answered, each question with its \
                    answer. Suggest rules for them, and the ones to categorise once. Ask again only what an answer \
                    leaves open.
                    """, prompt.substring(prompt.indexOf("<transactions>")));
            assertTrue(assist.waiting().orElseThrow().asking());
            assertEquals(List.of(AssistService.BUSY, AssistService.BUSY),
                    List.of(refused(assist::askAgain), refused(() -> assist.answer(2, "Daily."))));

            claude.answer("{\"rules\": [" + replace.formatted("GROCER STORE") + "], \"questions\": ["
                    + question(1, "Gifts for whom?") + "], \"notes\": \"Second.\"}");
            assertEquals(new Job.None(), ended());
            Proposal joined = assist.proposal().orElseThrow();
            assertEquals(List.of(first.serial(), true), List.of(joined.serial(), joined.shown()));
            assertEquals(first.lines().getFirst(), joined.lines().getFirst(), "not accepted, and still so");
            assertEquals(rule, ((RuleLine) joined.lines().getFirst().line()).replaces());
            assertEquals("Rule 1 is replaced by an earlier line.",
                    assertInstanceOf(RefusedRule.class, joined.lines().get(1).line()).refusal());
            assertEquals(List.of(first.questions().get(1),
                    new Posed(3, new Question(List.of(a.books()), "Gifts for whom?"), null)), joined.questions(),
                    "the question that was not answered was not sent, and is as it was");
            assertEquals("First.\nSecond.", joined.notes());
            assertFalse(assist.waiting().orElseThrow().asking());
            assertEquals(List.of("assist: asking again: 1 questions",
                    "assist: asking (opus, high) about 1 transactions, 1 rules",
                    "assist: answered in 0 ms: 0 rules, 0 once, 1 questions, 1 refused"), log.lines());
        }

        // The one that stayed is answered after the job, and sent by itself.
        assist.answer(2, "Daily.");
        assist.askAgain();
        assertTrue(claude.question().prompt().contains("""
                <questions>
                {"txns":[1],"question":"Is the cafe a habit?","answer":"Daily."}
                </questions>
                """));
        claude.answer("{\"once\": [{\"txn\": 1, \"category\": \"Dining Out\", \"why\": \"A habit.\"}]}");
        ended();
        Proposal again = assist.proposal().orElseThrow();
        assertEquals(new Entry(new OnceLine(a.cafe(), a.dining(), "A habit."), true, null), again.lines().getLast());
        assertEquals(List.of(3L), again.questions().stream().map(Posed::id).toList());

        assertEquals(new Applied(0, 1, null, 1), assist.apply());
        Proposal left = assist.proposal().orElseThrow();
        assertEquals(List.of(List.of(), List.of(3L)),
                List.of(left.lines(), left.questions().stream().map(Posed::id).toList()));
        assertTrue(assist.dismiss());
        assertEquals(Optional.empty(), assist.proposal());
    }

    @Test
    void dismissingStopsTheAskingAgainAndAnAnswerForSuggestionsThatAreGoneIsDropped() {
        AfterA a = answered("{\"questions\": [" + question(1, "Is the grocer food?") + "]}");
        assist.answer(1, "Yes.");
        assist.askAgain();
        claude.question();
        assertTrue(assist.dismiss());
        assertEquals(new Job.None(), ended());
        assertTrue(claude.unasked());

        assist.afterImport(List.of(p.file(Pipeline.A)));
        claude.question();
        claude.answer("{\"questions\": [" + question(1, "Is the grocer food?") + "]}");
        ended();
        assist.answer(2, "Yes.");
        assist.askAgain();
        claude.question();
        for (String key : List.of(a.grocer(), a.books(), a.cafe())) {
            p.decisions.setCategory(key, a.groceries());
        }
        assertEquals(new Applied(0, 0, null, 0), assist.apply());
        try (LogCapture log = LogCapture.of(AssistService.class)) {
            claude.answer(NOTHING);
            assertEquals(new Job.None(), ended());
            assertEquals(Optional.empty(), assist.proposal());
            assertEquals("assist: the suggestions the answer was for are gone", log.lines().getLast());
        }
    }

    private static String look(String text, int months) {
        return "{\"look\": [{\"text\": \"" + text + "\", \"months\": " + months + "}]}";
    }

    private static String looked(String prompt) {
        return prompt.substring(prompt.indexOf("<looked>"));
    }

    @Test
    void anAnswerThatLooksIsAskedAgainWithWhatWasFoundThreeTimesAtMost() {
        AfterA a = Pipeline.afterA(home);
        over(a.p(), Optional.of(claude));
        p.rules.add(Pipeline.rule(a.groceries(), null, Pipeline.description("GROCER")));
        long file = p.file(Pipeline.A);
        // The grocer's charge of 16 March 2024 is within 33 months of this day and not within 32.
        p.clock.set(Instant.parse("2026-12-07T12:00:00Z"));
        try (LogCapture log = LogCapture.of(AssistService.class)) {
            assist.afterImport(List.of(file));
            assertTrue(claude.question().schema().contains("\"look\""));
            claude.answer("""
                    {"rules": [{"replace": 1, "before": null, "why": "Not read.", "rule": {"conditions": [
                       {"field": "description", "op": "contains", "value": "CAFE"}], "category": "Dining Out"}}],
                     "look": [{"text": "groc", "months": 120}, {"text": "cafe", "months": 120},
                              {"text": "GROCER", "months": 12}, {"text": "BOOK #", "months": 1}]}""");

            String grocer = """
                    {"date":"2024-03-16","amount":"-$52.10","account":"citi","description":"GROCER",\
                    "decided":"%s","category":"%s"}
                    """;
            String first = """
                    <looked>
                    {"looked_for":"groc","months":120,"found":1}
                    %s\
                    {"looked_for":"cafe","months":120,"found":0}
                    {"looked_for":"GROCER","months":12,"found":0}
                    {"looked_for":"BOOK #","months":1,"found":0,"why":"A text with # finds nothing: it stands for \
                    digits you cannot see, and the real text has something else there."}
                    """.formatted(grocer.formatted("rule 1", "Groceries"));
            String again = "</looked>\n\nSuggest rules for these transactions, and the ones to categorise once.\n";
            HeldAssistant.Question second = claude.question();
            assertEquals(first + again, looked(second.prompt()));
            assertEquals(new Job.Asking(p.clock.instant(), 2, 0, Set.of(file), 1, 1, STANDARD, 0), assist.job());
            assertEquals(Optional.empty(), assist.proposal(), "nothing else of an answer that looks counts");

            p.decisions.setCategory(a.grocer(), a.dining());
            claude.answer(look("Grocer", 33));
            String both = first + "{\"looked_for\":\"Grocer\",\"months\":33,\"found\":1}\n"
                    + grocer.formatted("by hand", "Dining Out");
            assertEquals(both + again, looked(claude.question().prompt()), "what was found earlier stays as found");

            claude.answer(look("grocer", 32));
            HeldAssistant.Question last = claude.question();
            assertEquals(both + "{\"looked_for\":\"grocer\",\"months\":32,\"found\":0}\n" + again
                    + "You have looked as often as you may: no more can be looked for, so decide with what is "
                    + "here.\n", looked(last.prompt()));
            assertFalse(last.schema().contains("\"look\""), last.schema());
            assertEquals(new Job.Asking(p.clock.instant(), 2, 0, Set.of(file), 3, 2, STANDARD, 0), assist.job());

            claude.answer("""
                    {"rules": [], "once": [{"txn": 1, "category": "Shopping", "why": "Books."}],
                     "look": [{"text": "grocer", "months": 120}]}""");
            assertEquals(new Job.None(), ended());
            assertEquals(List.of(new Entry(new OnceLine(a.books(), a.shopping(), "Books."), true, null)),
                    assist.proposal().orElseThrow().lines());
            assertTrue(claude.unasked(), "a look that comes when none is left is not made");
            assertEquals(List.of("assist: asking (opus, high) about 2 transactions, 1 rules",
                    "assist: round 1: 4 looks found 1 transactions", "assist: round 2: 1 looks found 1 transactions",
                    "assist: round 3: 1 looks found 0 transactions",
                    "assist: answered in 0 ms: 0 rules, 1 once, 0 questions, 0 refused"), log.lines());
        }
    }

    @Test
    void cancellingStopsTheRunThatIsAskingWhicheverRoundItIs() {
        long file = afterA();
        assist.afterImport(List.of(file));
        claude.question();
        claude.answer(look("grocer", 120));
        claude.question();

        assertTrue(assist.cancel());
        assertEquals(new Job.None(), ended());
        assertEquals(Optional.empty(), assist.proposal());
        assertTrue(claude.unasked());
    }

    @Test
    void aLookShowsTheNewestFiftyOfWhatItFindsMaskedAndSaysHowManyThereAre() {
        over(SamplesHome.imported(home), Optional.of(claude));
        List<Long> files = p.browse.files().stream().map(FileSummary::id).toList();
        int withDigit = (int) p.db.read(sql -> p.txns.shown(sql, Txns.Filter.ALL)).stream()
                .filter(s -> s.txn().description().matches(".*\\d.*")).count();
        assertTrue(withDigit > Look.SHOWN, "the samples hold enough descriptions with a digit");

        assist.afterImport(files);
        claude.question();
        claude.answer(look("0", 120));
        List<String> found = looked(claude.question().prompt()).lines().toList();

        assertTrue(found.get(1).matches("\\{\"looked_for\":\"0\",\"months\":120,\"found\":\\d+,\"shown\":50}"),
                found.get(1));
        List<String> lines = found.subList(2, found.indexOf("</looked>"));
        assertEquals(Look.SHOWN, lines.size());
        List<String> dates = lines.stream().map(l -> l.substring(9, 19)).toList();
        assertEquals(dates.stream().sorted(Comparator.reverseOrder()).toList(), dates);
        assertTrue(lines.stream().allMatch(l -> l.contains("#") && l.contains("\"decided\":\"")), lines.toString());
        assertEquals(new Job.Asking(p.clock.instant(), STANDARD.most(),
                ((Job.Asking) assist.job()).more(), Set.copyOf(files), 1, Look.SHOWN, STANDARD, 0), assist.job());
    }

    private static List<String> descriptions(String prompt) {
        String mark = "\"description\":\"";
        return prompt.lines().filter(l -> l.startsWith("{\"n\":") && l.contains(mark))
                .map(l -> l.substring(l.indexOf(mark) + mark.length(), l.indexOf('"', l.indexOf(mark) + mark.length())))
                .toList();
    }
}
