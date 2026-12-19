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

import budget.core.budget.Period;
import budget.core.view.Call;
import budget.core.view.UiResult;
import budget.core.view.forms.RangeForm;
import budget.core.view.forms.RangeForm.Draft;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;

/**
 * What the range form submits (03 §4.3): {@code range} is the word of a named range, or
 * {@link RangeForm#CUSTOM} with {@code from} and {@code to} as they were typed.
 */
public record RangeValues(String range, String from, String to) {
    public RangeValues {
        if (range == null) {
            throw new IllegalArgumentException("range is required");
        }
        if (!range.equals(RangeForm.CUSTOM)) {
            UiMethods.named(Period.Named.values(), range);
        }
        from = from == null ? "" : from.strip();
        to = to == null ? "" : to.strip();
    }

    /**
     * What a method that chooses a period answers. Without {@code values} it is the form, filled in from the
     * period {@code shown}; with them, {@code screen} of the period they choose at {@code today}, or the form
     * again, as it was typed, with what is wrong beside the date it is wrong in. {@code submit} is the
     * method's own call, and {@code note} the form's line about the screen it is opened from, null for none.
     */
    static UiResult choose(RangeValues values, Period shown, LocalDate today, Call submit, String note,
            Function<Period, UiResult> screen) {
        if (values == null) {
            return form(Draft.of(shown, today), today, submit, Map.of(), note);
        }
        if (!values.range.equals(RangeForm.CUSTOM)) {
            return screen.apply(UiMethods.named(Period.Named.values(), values.range).at(today));
        }
        Map<String, String> errors = new LinkedHashMap<>();
        LocalDate first = date(values.from, RangeForm.FROM, errors);
        LocalDate last = date(values.to, RangeForm.TO, errors);
        if (errors.isEmpty() && last.isBefore(first)) {
            errors.put(RangeForm.TO, RangeForm.WRONG_WAY);
        }
        return errors.isEmpty() ? screen.apply(new Period(first, last))
                : form(new Draft(values.range, values.from, values.to), today, submit, errors, note);
    }

    private static UiResult form(Draft draft, LocalDate today, Call submit, Map<String, String> errors,
            String note) {
        return UiResult.none().withForm(RangeForm.build(draft, today, submit, errors, note));
    }

    /** The date typed; null, with the field's error, when it is no date. */
    static LocalDate date(String typed, String field, Map<String, String> errors) {
        try {
            return LocalDate.parse(typed);
        } catch (DateTimeException e) {
            errors.put(field, RangeForm.BAD_DATE);
            return null;
        }
    }
}
