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
import static budget.core.app.Pipeline.description;
import static budget.core.app.Pipeline.rule;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.LogCapture;
import budget.core.app.AssistService.Job;
import budget.core.app.AssistService.Missed;
import budget.core.app.ConfigApplyService.Outcome;
import budget.core.app.ConfigDocument.RuleEntry;
import budget.core.app.Pipeline.AfterA;
import budget.core.app.ReviewService.Applied;
import budget.core.app.ReviewService.Standing;
import budget.core.app.ReviewService.Together;
import budget.core.app.RuleService.Place;
import budget.core.assist.Prompts;
import budget.core.assist.ReviewAnswer.Change;
import budget.core.classify.Rule;
import budget.core.classify.RuleSpec;
import budget.core.model.DomainException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The review of all rules on the ledger of 02 §9 after file A, all invented: a cafe's rule, a bookshop's
 * rule and one that only names the bookshop, and a grocer's rule. Claude is {@link HeldAssistant}. It is
 * 1 April 2024, so the three transactions are of the last three months.
 */
class ReviewServiceTest {
    private static final Duration SOON = Duration.ofSeconds(30);
    /** A merge of the bookshop's two rules, the removal of the one that names, and a rule there is not. */
    private static final String ANSWER = """
            {"suggestions": [
              {"remove": [2, 3], "why": "One rule can do both.", "add": [{"before": 2, "rule": {"conditions": [
                {"field": "description", "op": "contains", "value": "BOOKS"}],
                "category": "Shopping", "merchant": "Bookshop"}}]},
              {"remove": [3], "add": [], "why": "It only names."},
              {"remove": [9], "add": [], "why": "Nothing."}],
             "notes": "The grocer's rule is fine."}""";

    @TempDir
    Path home;
    private final HeldAssistant claude = new HeldAssistant();
    private Pipeline p;
    private AfterA a;
    private AssistService assist;
    private ReviewService review;
    private Rule cafe;
    private Rule books;
    private Rule naming;
    private Rule grocer;

    @BeforeEach
    void open() {
        a = Pipeline.afterA(home);
        p = a.p();
        p.clock.set(Instant.parse("2024-04-01T12:00:00Z"));
        assist = new AssistService(p.db, p.stores, p.browse, p.rules, p.decisions, Optional.of(claude), p.clock);
        review = over(assist, ReviewService.MOST);
        cafe = p.rules.add(rule(a.dining(), "Cafe", description("CAFE")), Place.LAST).rule();
        books = p.rules.add(rule(a.shopping(), null, description("BOOKS")), Place.LAST).rule();
        naming = p.rules.add(rule(null, "Bookshop", description("BOO")), Place.LAST).rule();
        grocer = p.rules.add(rule(a.groceries(), null, description("GROCER")), Place.LAST).rule();
    }

    @AfterEach
    void close() {
        assist.close();
        assertTrue(assist.awaitEnd(SOON));
        p.close();
    }

    private ReviewService over(AssistService jobs, int most) {
        return new ReviewService(p.db, p.stores, p.categorizer, p.rules, p.config, jobs, p.clock, most);
    }

    /** A review of everything that Claude answered with {@link #ANSWER}. */
    private void reviewed() {
        review.ask(null);
        claude.question();
        claude.answer(ANSWER);
        assertTrue(assist.awaitEnd(SOON));
    }

    private List<Standing> standing() {
        return review.waiting().orElseThrow().suggestions();
    }

    private static List<Integer> counts(ConfigPlan.Effects e) {
        return List.of(e.changed(), e.categoryChanges(), e.merchantChanges());
    }

    /** The category and the merchant name of every transaction, by key. */
    private Map<String, List<Object>> shown() {
        Map<String, List<Object>> out = new HashMap<>();
        p.db.read(sql -> p.stores.classes().all(sql))
                .forEach((key, c) -> out.put(key, Arrays.asList(c.countedId(), c.merchant())));
        return out;
    }

    private String refusal(Runnable call) {
        return assertThrows(DomainException.class, call::run).getMessage();
    }

    @Test
    void theRulesAreSentWithWhatTheyDoInThePeriodAndItsTransactionsWithWhatDecidesThemAndTheAnswerWaits() {
        try (LogCapture log = LogCapture.of(AssistService.class, ReviewService.class)) {
            review.ask(3);

            assertEquals(new Job.Asking(p.clock.instant(), 3, 0, Set.of(), 0, 0, STANDARD, 4), assist.job());
            HeldAssistant.Question asked = claude.question();
            assertEquals(Prompts.REVIEW, asked.system());
            assertEquals("""
                    <rules>
                    {"n":1,"conditions":[{"field":"description","op":"contains","value":"CAFE"}],\
                    "category":"Dining Out","merchant":"Cafe","decides":1,"names":1}
                    {"n":2,"conditions":[{"field":"description","op":"contains","value":"BOOKS"}],\
                    "category":"Shopping","decides":1,"names":0}
                    {"n":3,"conditions":[{"field":"description","op":"contains","value":"BOO"}],\
                    "merchant":"Bookshop","decides":0,"names":1}
                    {"n":4,"conditions":[{"field":"description","op":"contains","value":"GROCER"}],\
                    "category":"Groceries","decides":1,"names":0}
                    </rules>

                    <transactions>
                    {"n":1,"date":"2024-03-16","amount":"-$52.10","account":"citi","description":"GROCER",\
                    "decided":"rule 4","category":"Groceries"}
                    {"n":2,"date":"2024-03-12","amount":"-$30.00","account":"citi","description":"BOOKS",\
                    "decided":"rule 2","category":"Shopping","named":"rule 3"}
                    {"n":3,"date":"2024-03-09","amount":"-$14.25","account":"citi","description":"CAFE",\
                    "decided":"rule 1","category":"Dining Out"}
                    </transactions>

                    These are the posted transactions of the last 3 months. Review the rules against them.
                    """, asked.prompt().substring(asked.prompt().indexOf("<rules>")));
            assertTrue(asked.prompt().startsWith("<categories>\n{\"name\":"), asked.prompt());
            assertTrue(asked.schema().contains("\"suggestions\""), asked.schema());
            assertEquals(Optional.empty(), review.review());

            p.clock.set(p.clock.instant().plusSeconds(40));
            claude.answer(ANSWER);

            assertTrue(assist.awaitEnd(SOON));
            assertEquals(new Job.None(), assist.job());
            ReviewService.Review waits = review.review().orElseThrow();
            assertEquals(List.of(3, 3, false, "The grocer's rule is fine."),
                    Arrays.asList(waits.months(), waits.transactions(), waits.shown(), waits.notes()));
            assertEquals(List.of(false, false, false), waits.suggestions().stream().map(e -> e.accepted()).toList(),
                    "none is accepted until the user accepts it");
            assertEquals(List.of(false, false, true), waits.suggestions().stream().map(e -> e.refused()).toList());
            Change merge = (Change) waits.suggestions().getFirst().suggestion();
            assertEquals(List.of(books, naming), merge.removes());
            assertEquals(books, merge.adds().getFirst().before());
            assertEquals(List.of("assist: asking (opus, high) about 3 transactions, 4 rules",
                    "review: answered in 40000 ms: 2 suggestions, 1 refused"), log.lines());
            assertTrue(review.takeUnshown());
            assertFalse(review.takeUnshown(), "the screen is put in front of the user once");
        }
    }

    @Test
    void ofAPeriodWithTooManyTransactionsTheNewestAreSentAndTheRulesAreCountedOverAllOfIt() {
        ReviewService few = over(assist, 2);
        p.clock.set(Instant.parse("2024-06-05T12:00:00Z"));

        few.ask(3);
        assertEquals(new Job.Asking(p.clock.instant(), 2, 1, Set.of(), 0, 0, STANDARD, 4), assist.job());
        String prompt = claude.question().prompt();
        assertTrue(prompt.contains("\"description\":\"BOOKS\"") && !prompt.contains("\"description\":\"CAFE\""),
                prompt);
        assertTrue(prompt.contains("\"merchant\":\"Cafe\",\"decides\":1,\"names\":1"), prompt);
        assertTrue(prompt.endsWith("These are the posted transactions of the last 3 months, the newest 2: "
                + "1 older one was left out. Review the rules against them.\n"), prompt);
        assertTrue(assist.cancel());

        p.clock.set(Instant.parse("2024-06-13T12:00:00Z"));
        review.ask(3);
        prompt = claude.question().prompt();
        assertEquals(new Job.Asking(p.clock.instant(), 1, 0, Set.of(), 0, 0, STANDARD, 4), assist.job());
        assertTrue(prompt.contains("\"description\":\"GROCER\"") && !prompt.contains("\"description\":\"BOOKS\""),
                "a period is from the day so many months ago: " + prompt);
        assertTrue(prompt.contains("\"category\":\"Shopping\",\"decides\":0,\"names\":0"), prompt);
    }

    @Test
    void aReviewThatLooksIsAskedAgainWithWhatWasFoundButForWhatItWasSent() {
        p.clock.set(Instant.parse("2024-06-13T12:00:00Z"));
        review.ask(3);
        claude.question();
        claude.answer("{\"look\": [{\"text\": \"o\", \"months\": 12}]}");

        String prompt = claude.question().prompt();
        assertTrue(prompt.contains("""
                <looked>
                {"looked_for":"o","months":12,"found":1}
                {"date":"2024-03-12","amount":"-$30.00","account":"citi","description":"BOOKS",\
                "decided":"rule 2","category":"Shopping"}
                </looked>
                """), prompt);
        assertEquals(new Job.Asking(p.clock.instant(), 1, 0, Set.of(), 1, 1, STANDARD, 4), assist.job());
    }

    @Test
    void aReviewIsRefusedWithoutRulesWithoutClaudeForAnotherPeriodAndWhileAnotherJobAsks() {
        assertTrue(refusal(() -> review.ask(5)).startsWith("A review looks back 3, 6 or 12 months"));
        AssistService without = new AssistService(p.db, p.stores, p.browse, p.rules, p.decisions,
                Optional.empty(), p.clock);
        assertEquals(AssistService.NOT_SET_UP, refusal(() -> over(without, 1).ask(12)));

        review.ask(12);
        claude.question();
        assertEquals(AssistService.BUSY, refusal(() -> review.ask(6)));
        assertEquals(AssistService.BUSY, refusal(assist::askByHand));
        long file = p.file(Pipeline.A);
        p.rules.delete(grocer.id());
        assist.afterImport(List.of(file));
        assertEquals(Missed.BUSY, assist.said(List.of(file)).missed(), "an import passes over");
        assertTrue(assist.job().review());
        assertTrue(assist.cancel());

        assist.afterImport(List.of(file));
        claude.question();
        assertEquals(AssistService.BUSY, refusal(() -> review.ask(6)), "and a review waits for an import's job");
        assertFalse(assist.job().review());
        assertTrue(assist.cancel());

        List.of(cafe, books, naming).forEach(r -> p.rules.delete(r.id()));
        assertEquals(ReviewService.NO_RULES, refusal(() -> review.ask(null)));
        assertTrue(claude.unasked());
    }

    @Test
    void aReviewThatFailsSaysSoAsAReviewAndIsClearedByDismissingAndANewReviewTakesThePlaceOfOneThatWaits() {
        try (LogCapture log = LogCapture.of(AssistService.class)) {
            review.ask(null);
            claude.question();
            claude.answer("[]");
            assertTrue(assist.awaitEnd(SOON));

            assertEquals(new Job.Failed("The answer is not an object whose suggestions and look are lists.",
                    Set.of(), true), assist.job());
            assertTrue(log.warnings().getLast().contains("--- prompt ---"), log.warnings().getLast());
        }
        assertFalse(assist.forget(false), "it is not the other kind of job that failed");
        assertTrue(review.dismiss());
        assertEquals(new Job.None(), assist.job());
        assertFalse(review.dismiss());

        reviewed();
        long first = review.review().orElseThrow().serial();
        assertTrue(review.toggle(2));
        reviewed();

        assertTrue(review.review().orElseThrow().serial() > first);
        assertFalse(standing().get(1).entry().accepted(), "the new review starts with nothing accepted");
        assertTrue(review.dismiss());
        assertEquals(Optional.empty(), review.waiting());
        assertEquals(ReviewService.NO_REVIEW, refusal(() -> review.toggle(1)));
        assertEquals(ReviewService.NO_REVIEW, refusal(review::apply));
    }

    @Test
    void whatASuggestionWouldChangeIsCountedOverEverythingAndIsWhatApplyingAFileWithTheSameChangeSays() {
        reviewed();

        List<Standing> standing = standing();
        assertEquals(List.of(List.of(0, 0, 0), List.of(1, 0, 1)),
                standing.subList(0, 2).stream().map(s -> counts(s.effects())).toList());
        assertEquals(Arrays.asList(null, null, null), standing.stream().map(Standing::trouble).toList());
        assertNull(standing.get(2).effects(), "a refused suggestion changes nothing");
        assertEquals("A suggestion that is refused changes nothing.", refusal(() -> review.effects(3, Page.WHOLE)));
        assertEquals("The review has no suggestion 4.", refusal(() -> review.effects(4, Page.WHOLE)));

        ConfigPlan.Effects listed = review.effects(2, Page.WHOLE);
        assertEquals(List.of(a.books()), listed.listed().stream().map(ConfigPlan.Effect::txnKey).toList());
        assertEquals(List.of("Bookshop", "Books"), List.of(listed.listed().getFirst().merchantNow(),
                listed.listed().getFirst().merchantAfter()));

        ConfigDocument exported = ((ConfigYaml.Read.Valid) ConfigYaml.read(p.export.export())).document();
        List<RuleEntry> without = new ArrayList<>(exported.rules());
        without.remove(2);
        byte[] file = ConfigYaml.write(new ConfigDocument(exported.categories(), without, exported.plan(),
                exported.budgets(), exported.decisions()), LocalDateTime.of(2024, 4, 1, 12, 0))
                .getBytes(StandardCharsets.UTF_8);
        assertEquals(((Outcome.Planned) p.config.plan(file, Page.WHOLE)).plan().effects(), listed);
        assertEquals(counts(p.config.apply(file).plan().effects()), counts(standing.get(1).effects()));
    }

    @Test
    void aSuggestionMadeStaleByAnEditSaysSoAndCannotBeAcceptedOrApplied() {
        reviewed();
        assertTrue(review.toggle(1));
        assertEquals("A suggestion that is refused cannot be accepted.", refusal(() -> review.toggle(3)));

        p.rules.update(naming.id(), rule(null, "Book Shop", description("BOO")));

        List<Standing> standing = standing();
        assertEquals(Arrays.asList(ReviewService.STALE, ReviewService.STALE, null),
                standing.stream().map(Standing::trouble).toList());
        assertEquals(List.of(false, false, false), standing.stream().map(Standing::pending).toList());
        assertTrue(standing.getFirst().entry().accepted());
        assertEquals(ReviewService.STALE + " It cannot be accepted.", refusal(() -> review.toggle(2)));
        assertEquals(ReviewService.STALE, refusal(() -> review.effects(2, Page.WHOLE)));
        assertEquals(ReviewService.NONE_ACCEPTED, refusal(review::together));
        assertEquals(ReviewService.NONE_ACCEPTED, refusal(review::apply));
        assertFalse(review.toggle(1), "what was accepted can be let go of");

        p.rules.update(naming.id(), naming.spec());
        assertEquals(Arrays.asList(null, null, null), standing().stream().map(Standing::trouble).toList(),
                "a rule that says again what it said fits again");
        p.rules.move(books.id(), 1);
        p.rules.setEnabled(grocer.id(), false);
        assertEquals(List.of(true, true, false), standing().stream().map(Standing::fits).toList(),
                "a rule that moved, and one the suggestions do not name");
        p.rules.setEnabled(books.id(), false);
        assertEquals(List.of(false, true, false), standing().stream().map(Standing::fits).toList());
        p.rules.setEnabled(books.id(), true);
        p.rules.delete(naming.id());
        assertEquals(List.of(false, false, false), standing().stream().map(Standing::fits).toList());
    }

    @Test
    void twoSuggestionsThatTouchOneRuleAreCountedAndAppliedTogetherAsOrdinaryRuleEdits() {
        reviewed();
        Map<String, List<Object>> before = shown();
        assertEquals(ReviewService.NONE_ACCEPTED, refusal(review::together));
        assertTrue(review.toggle(1));
        assertTrue(review.toggle(2));

        assertEquals(new Together(2, new ConfigPlan.Effects(0, 0, 0, List.of())), review.together(),
                "together the merged rule gives the name that the removed one gave");
        try (LogCapture log = LogCapture.of(ReviewService.class)) {
            assertEquals(new Applied(2, 1, 2, 0), review.apply());
            assertEquals(List.of("review: applied 2 suggestions: 1 rules added, 2 removed, 0 transactions changed"),
                    log.lines());
        }

        List<Rule> now = p.rules.all();
        assertEquals(List.of(cafe.spec(), new RuleSpec(List.of(description("BOOKS")), a.shopping(), "Bookshop",
                "Suggested by Claude: One rule can do both."), grocer.spec()), now.stream().map(Rule::spec).toList());
        assertEquals(before, shown(), "no transaction changed");
        assertEquals(Optional.empty(), review.review(), "the review is gone, with what was not accepted");
    }
}
