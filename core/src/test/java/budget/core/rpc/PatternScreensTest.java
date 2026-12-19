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

import static budget.core.rpc.RuleScreensTest.filled;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import budget.core.rpc.Shown.Form;
import budget.core.rpc.Shown.Line;
import budget.core.rpc.Shown.Screen;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;

/**
 * The patterns (03 §7) through the dispatcher, as a client goes, over the invented rows of
 * {@link ScreensFixture#patterned}. The tests that only read share one home; one that writes builds its own.
 */
class PatternScreensTest {
    @TempDir
    static Path shared;
    static ScreensFixture f;

    @TempDir
    Path tmp;

    @BeforeAll
    static void build() {
        f = ScreensFixture.patterned(shared);
    }

    @AfterAll
    static void close() {
        f.close();
    }

    private static Screen patterns(ScreensFixture fixture) {
        return fixture.rpc.ask("screen.patterns").screen();
    }

    /** The row of the pattern with that key. */
    private static Line row(Screen patterns, String key) {
        return patterns.list().data().stream().filter(l -> l.text("pattern").equals(key)).findFirst().orElseThrow();
    }

    @Test
    void thePatternsOfEveryAccountAreListedByKeyTheOneThatSpentMostFirst() {
        Screen screen = patterns(f);

        assertEquals(List.of("Patterns", "16 uncategorized transactions, 7 patterns"),
                List.of(screen.title(), screen.status()));
        assertEquals(screen, f.rpc.follow(screen.source()).screen());
        assertEquals(List.of("pattern", "count", "total", "accounts", "first", "last"), screen.list().fields());
        assertEquals(List.of(
                List.of("harbor", "3", "-$2,400.00", "BofA Checking", "Jan 5, 2026", "Mar 5, 2026"),
                List.of("fernway", "1", "-$1,000.00", "BofA Checking", "Feb 17, 2026", "Feb 17, 2026"),
                List.of("irs treas", "1", "-$312.00", "BofA Checking", "Apr 15, 2026", "Apr 15, 2026"),
                List.of("invented", "4", "-$108.45", "Citi Card, Citi Card 2", "May 3, 2025", "Jun 4, 2025"),
                List.of("check", "2", "-$75.00", "BofA Checking", "Jan 20, 2026", "Mar 16, 2026"),
                List.of("wire", "1", "-$30.00", "BofA Checking", "Apr 20, 2026", "Apr 20, 2026"),
                List.of("willow", "4", "-$21.60", "Citi Card 2", "Jun 2, 2025", "Jun 10, 2025")),
                screen.list().data().stream().map(Line::texts).toList(),
                "the pay, the expense claim, the interest and the transfer back are money in, and in no pattern");
        // A row is named by the earliest transaction of its pattern: Enter makes a rule from that one.
        assertEquals(Params.of("txn", ScreenCases.patternKey(f, "HARBOR PROPERTY DES:RENT")).node(),
                row(screen, "harbor").ref());
        assertEquals(List.of("rule.form", "enter"), List.of(screen.call("open").get("method").stringValue(),
                screen.action("open").get("key").stringValue()));
    }

    @Test
    void theyOpenFromTheDashboardAndFromATransactionsListTheSameWhateverTheListIsOf() {
        JsonNode fromHome = f.rpc.ask("ui.home").screen().action("patterns");
        assertEquals(List.of("P", "screen.patterns"),
                List.of(fromHome.get("key").stringValue(), fromHome.get("call").get("method").stringValue()));
        assertEquals(fromHome, f.rpc.ask("screen.transactions").screen().action("patterns"));
        assertEquals(fromHome, f.rpc.ask("screen.transactions", Params.of("account", "citi-card-2")).screen()
                .action("patterns"));
        Shown shown = f.rpc.follow(fromHome.get("call"));
        assertEquals(List.of("push", patterns(f)), List.of(shown.nav(), shown.screen()));
    }

    @Test
    void aPatternBecomesARuleThroughTheFormAndThePreviewAndIsGoneFromTheList() {
        try (ScreensFixture e = ScreensFixture.patterned(tmp)) {
            Screen before = patterns(e);
            String transfers = Long.toString(e.category("Account Transfers"));

            // The transfer: the form holds the key's condition, its name and the category the structure of
            // the pattern suggests, and is sent as it is. The rule also catches the transfer back, money in.
            Form transfer = e.rpc.follow(before.call("open"), row(before, "fernway").ref()).form();
            assertEquals(Map.of("field1", "description", "value1", "fernway", "category", transfers, "merchant",
                    "Fernway"), filled(transfer));
            assertEquals(transfer, e.rpc.ask("rule.form",
                    ScreenCases.ref(row(before, "fernway").ref().get("txn").stringValue())).form(),
                    "the form a transaction of the pattern opens");
            Screen preview = e.rpc.submit(transfer.submit(), Params.from(transfer.values())).screen();
            assertEquals("Not saved yet. Saving changes 2 transactions.", preview.status());
            assertEquals(List.of("Money in → Account Transfers", "Uncategorized → Account Transfers"),
                    preview.list().column("category"));
            assertEquals(before, patterns(e), "a preview writes nothing");
            assertEquals("Saved as rule 1. 2 transactions changed.", e.rpc.follow(preview.call("save")).said("pop"));

            Screen after = patterns(e);
            assertEquals("15 uncategorized transactions, 6 patterns", after.status());
            assertFalse(after.list().column("pattern").contains("fernway"));

            // The key over two accounts: one rule names the purchases of both cards, and the pattern stays,
            // since a name is not a category.
            Form invented = e.rpc.follow(after.call("open"), row(after, "invented").ref()).form();
            assertEquals(Map.of("field1", "description", "value1", "invented", "merchant", "Invented"),
                    filled(invented));
            assertEquals("Saved as rule 1. 4 transactions changed.", e.rpc.follow(e.rpc.submit(invented.submit(),
                    Params.from(invented.values())).screen().call("save")).said("pop"));
            assertEquals(after, patterns(e));

            // The cheques: nothing is suggested, so the category is chosen in the form.
            Form cheques = e.rpc.follow(after.call("open"), row(after, "check").ref()).form();
            assertEquals(Map.of("field1", "description", "value1", "check", "merchant", "Check"), filled(cheques));
            Params chosen = Params.from(cheques.values()).with("category", Long.toString(e.category("Home Care")));
            assertEquals("Saved as rule 1. 2 transactions changed.",
                    e.rpc.follow(e.rpc.submit(cheques.submit(), chosen).screen().call("save")).said("pop"));
            assertEquals("13 uncategorized transactions, 5 patterns", patterns(e).status());

            // A pattern is gone as soon as nothing in it is uncategorized, however that came about.
            e.decisions.setCategory(row(after, "wire").ref().get("txn").stringValue(), e.category("Miscellaneous"));
            Screen last = patterns(e);
            assertEquals("12 uncategorized transactions, 4 patterns", last.status());
            assertEquals(List.of("harbor", "irs treas", "invented", "willow"), last.list().column("pattern"));
            assertEquals(Long.toString(e.category("Taxes")),
                    filled(e.rpc.follow(last.call("open"), row(last, "irs treas").ref()).form()).get("category"));
        }
    }
}
