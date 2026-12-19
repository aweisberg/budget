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

package budget.core.view.forms;

import static budget.core.model.Words.word;

import budget.core.budget.Period;
import budget.core.budget.Period.Named;
import budget.core.view.Call;
import budget.core.view.Cell;
import budget.core.view.Form;
import budget.core.view.Form.Field;
import budget.core.view.Form.Option;
import budget.core.view.Formatters;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The form that chooses the period of a screen (03 §4.3): one of the
 * named ranges, each taken at the clock's date, or custom, which reads the two dates typed.
 */
public final class RangeForm {
    public static final String RANGE = "range";
    public static final String FROM = "from";
    public static final String TO = "to";
    public static final String CUSTOM = "custom";
    public static final String BAD_DATE = "Type a date as YYYY-MM-DD, such as 2026-03-09.";
    public static final String WRONG_WAY = "This is before the first date.";

    private RangeForm() {}

    /** What is in the fields: the word of a named range or {@link #CUSTOM}, and the two dates as typed. */
    public record Draft(String range, String from, String to) {
        /** The form of a screen that shows {@code shown}: its name at {@code today} if it has one, and its dates. */
        public static Draft of(Period shown, LocalDate today) {
            return new Draft(shown.named(today).map(n -> word(n)).orElse(CUSTOM), shown.first().toString(),
                    shown.last().toString());
        }
    }

    /**
     * {@code submit} answers the screen of the period chosen; {@code errors} are by field name. {@code note}
     * is a line of the screen's own about what a period chosen there shows, null when it has none.
     */
    public static Form build(Draft draft, LocalDate today, Call submit, Map<String, String> errors, String note) {
        List<Option> ranges = new ArrayList<>();
        for (Named n : Named.values()) {
            ranges.add(new Option(word(n), label(n), Formatters.period(n.at(today))));
        }
        ranges.add(new Option(CUSTOM, "Custom", "the two dates below"));
        List<Cell> text = new ArrayList<>();
        if (note != null) {
            text.add(Cell.of(note));
        }
        text.add(Cell.of("The dates are read for a custom period only."));
        return new Form("Period", text, List.of(
                new Field(RANGE, "Period", Field.Type.CHOICE, draft.range(), ranges, true, null),
                new Field(FROM, "First date", Field.Type.DATE, draft.from(), null, false, errors.get(FROM)),
                new Field(TO, "Last date", Field.Type.DATE, draft.to(), null, false, errors.get(TO))),
                submit, "Show", false);
    }

    private static String label(Named range) {
        return switch (range) {
            case DAY -> "Today";
            case WEEK -> "This week";
            case MONTH -> "This month";
            case THREE_MONTHS -> "3 months";
            case SIX_MONTHS -> "6 months";
            case YEAR_TO_DATE -> "Year to date";
            case YEAR -> "This year";
        };
    }
}
