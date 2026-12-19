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

import budget.core.view.Block;
import budget.core.view.Cell;
import budget.core.view.Formatters;
import budget.core.view.Screen;
import budget.core.view.Style;
import budget.core.view.Text;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Something the core is served with that ends, as whoever starts the core tells the view: {@code what} names
 * it as a sentence begins, {@code remedy} is the sentence of what to do about it, and a screen says so from
 * {@code warnDays} days before.
 *
 * <p>The days are the calendar's, from today to the day it ends on where the clock is, so that the count and
 * the date shown agree: in 1 day is tomorrow's date. They are counted when asked, and are negative once that
 * day is past.
 */
public record Ending(String what, Instant at, int warnDays, String remedy) {
    public Ending {
        Objects.requireNonNull(what, "what ends");
        Objects.requireNonNull(at, "when it ends");
        Objects.requireNonNull(remedy, "what to do");
    }

    public long daysLeft(Clock clock) {
        return ChronoUnit.DAYS.between(LocalDate.now(clock), day(clock));
    }

    public boolean soon(Clock clock) {
        return daysLeft(clock) < warnDays;
    }

    /** {@code screen}, led while the end is {@link #soon} by the one line that says so. */
    public Screen on(Screen screen, Clock clock) {
        if (!soon(clock)) {
            return screen;
        }
        List<Block> blocks = new ArrayList<>(screen.blocks());
        blocks.addFirst(new Text(List.of(Cell.of(line(clock), Style.WARN))));
        return new Screen(screen.source(), screen.title(), screen.subtitle(), blocks, screen.actions(),
                screen.status(), screen.refresh());
    }

    String line(Clock clock) {
        long days = daysLeft(clock);
        String day = Formatters.date(day(clock));
        String ends = days < 0 ? " ended " + day
                : days == 0 ? " ends today (" + day + ")"
                : " ends in " + Formatters.counted(days, "day", "days") + " (" + day + ")";
        return what + ends + ". " + remedy;
    }

    private LocalDate day(Clock clock) {
        return LocalDate.ofInstant(at, clock.getZone());
    }
}
