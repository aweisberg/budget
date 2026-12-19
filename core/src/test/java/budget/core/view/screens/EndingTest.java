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

import budget.core.view.Action;
import budget.core.view.Block;
import budget.core.view.Call;
import budget.core.view.Cell;
import budget.core.view.Screen;
import budget.core.view.Style;
import budget.core.view.Text;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;

class EndingTest {
    private static final ZoneId ZONE = ZoneOffset.ofHours(-5);
    private static final Instant NOW = Instant.parse("2027-01-10T17:00:00Z");
    private static final Block OWN = new Text(List.of(Cell.of("Accounts")));
    private static final Screen PLAIN = new Screen(Call.of("ui.home"), "Budget", "Jan 2027", List.of(OWN),
            List.of(TransactionsScreen.ofRow("Open")), "1 file",
            new Screen.Refresh(2, Call.of("assist.poll")));

    private static Ending in(long days) {
        return new Ending("The lease", NOW.plus(Duration.ofDays(days)), 60, "Ask for another.");
    }

    private static Clock at(Instant now, ZoneId zone) {
        return Clock.fixed(now, zone);
    }

    @Test
    void nothingIsSaidUntilFewerDaysAreLeftThanItWarnsFrom() {
        Clock clock = at(NOW, ZONE);
        for (int days : List.of(61, 60)) {
            assertSame(PLAIN, in(days).on(PLAIN, clock), days + " days");
            assertEquals(days, in(days).daysLeft(clock));
        }
        assertEquals(List.of("The lease ends in 59 days (Mar 10, 2027). Ask for another.",
                "The lease ends in 1 day (Jan 11, 2027). Ask for another.",
                "The lease ends today (Jan 10, 2027). Ask for another.",
                "The lease ended Jan 9, 2027. Ask for another."),
                List.of(59, 1, 0, -1).stream().map(days -> in(days).line(clock)).toList());
    }

    @Test
    void theLineLeadsTheScreenAsAWarningAndTheRestIsAsItWas() {
        Clock clock = at(NOW, ZONE);
        Screen said = in(59).on(PLAIN, clock);
        assertEquals(List.of(new Text(List.of(Cell.of(in(59).line(clock), Style.WARN))), OWN), said.blocks());
        assertEquals(PLAIN, new Screen(said.source(), said.title(), said.subtitle(), List.of(OWN), said.actions(),
                said.status(), said.refresh()));
    }

    /** Three in the morning of the 11th in London is ten in the evening of the 10th five hours west. */
    @Test
    void theDaysAreTheCalendarsWhereTheClockIsAndFollowIt() {
        Ending ending = new Ending("The lease", Instant.parse("2027-01-11T03:00:00Z"), 60, "Ask for another.");
        Clock london = at(NOW, ZoneOffset.UTC);
        assertEquals(List.of(0L, 1L), List.of(ending.daysLeft(at(NOW, ZONE)), ending.daysLeft(london)));
        assertEquals("The lease ends in 1 day (Jan 11, 2027). Ask for another.", ending.line(london));
        // A minute before midnight there, at midnight and a day on: the count is of days, not of hours.
        assertEquals(List.of(1L, 0L, -1L), List.of("2027-01-10T04:59:00Z", "2027-01-10T05:00:00Z",
                "2027-01-11T05:00:00Z").stream().map(now -> ending.daysLeft(at(Instant.parse(now), ZONE))).toList());
    }
}
