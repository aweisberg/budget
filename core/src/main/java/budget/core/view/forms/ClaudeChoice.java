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

import budget.core.app.Assistant;
import budget.core.view.Form.Field;
import budget.core.view.Form.Option;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;

/**
 * The choices of every form that starts a job of Claude's (03 §7.1): the model and the effort it is run with
 * and the seconds one run may take, and on a form whose job categorises the most transactions it is about. A
 * form holds what was chosen last; what it sends is taken only when it is one of the options, or a whole
 * number in its range.
 */
public final class ClaudeChoice {
    public static final String MODEL = "model";
    public static final String EFFORT = "effort";
    public static final String SECONDS = "timeout_seconds";
    public static final String MOST = "max_transactions";
    public static final String NO_MODEL = "Choose one of the models listed.";
    public static final String NO_EFFORT = "Choose one of the efforts listed.";
    public static final String NO_SECONDS = "Type a whole number of seconds, " + said(Assistant.SECONDS) + ".";
    public static final String NO_MOST = "Type a whole number of transactions, " + said(Assistant.TRANSACTIONS) + ".";

    private ClaudeChoice() {}

    /**
     * The four values as text: as a form sent them, where one is null that was not sent, or as its fields hold
     * them, where {@code most} is null on a form that has no such field.
     */
    public record Typed(String model, String effort, String seconds, String most) {
        public static Typed of(Assistant.With with) {
            return new Typed(with.model(), with.effort(), Long.toString(with.limit().toSeconds()),
                    Integer.toString(with.most()));
        }

        /** These, and for each that is null the one of {@code other}. */
        public Typed or(Typed other) {
            return new Typed(model == null ? other.model : model, effort == null ? other.effort : effort,
                    seconds == null ? other.seconds : seconds, most == null ? other.most : most);
        }

        /** These without the number of transactions, as on a form whose job is not about as many as chosen. */
        public Typed uncounted() {
            return new Typed(model, effort, seconds, null);
        }
    }

    /** The fields, holding {@code held}; {@code models} are the models offered, {@code errors} by field. */
    public static List<Field> fields(List<String> models, Typed held, Map<String, String> errors) {
        List<Field> fields = new ArrayList<>(List.of(
                new Field(MODEL, "Model", Field.Type.CHOICE, held.model(), options(models), false,
                        errors.get(MODEL)),
                new Field(EFFORT, "Effort", Field.Type.CHOICE, held.effort(), options(Assistant.EFFORTS), false,
                        errors.get(EFFORT)),
                new Field(SECONDS, "Time limit (seconds)", Field.Type.TEXT, held.seconds(), null, false,
                        errors.get(SECONDS))));
        if (held.most() != null) {
            fields.add(new Field(MOST, "Transactions at most", Field.Type.TEXT, held.most(), null, false,
                    errors.get(MOST)));
        }
        return fields;
    }

    private static List<Option> options(List<String> values) {
        return values.stream().map(v -> new Option(v, v, null)).toList();
    }

    /** What is wrong with what a form sent, by field; nothing is wrong with a value it did not send. */
    public static Map<String, String> errors(List<String> models, Typed sent) {
        Map<String, String> errors = new LinkedHashMap<>();
        if (sent.model() != null && !models.contains(sent.model())) {
            errors.put(MODEL, NO_MODEL);
        }
        if (sent.effort() != null && !Assistant.EFFORTS.contains(sent.effort())) {
            errors.put(EFFORT, NO_EFFORT);
        }
        if (sent.seconds() != null && number(sent.seconds(), Assistant.SECONDS).isEmpty()) {
            errors.put(SECONDS, NO_SECONDS);
        }
        if (sent.most() != null && number(sent.most(), Assistant.TRANSACTIONS).isEmpty()) {
            errors.put(MOST, NO_MOST);
        }
        return errors;
    }

    /** What the four come to, where none is null and {@link #errors} found nothing wrong with them. */
    public static Assistant.With read(Typed typed) {
        return new Assistant.With(typed.model(), typed.effort(),
                Duration.ofSeconds(number(typed.seconds(), Assistant.SECONDS).orElseThrow()),
                number(typed.most(), Assistant.TRANSACTIONS).orElseThrow());
    }

    /** The whole number that was typed, when it is one within {@code bounds}. */
    private static OptionalInt number(String typed, Assistant.Bounds bounds) {
        String digits = typed.strip();
        if (!digits.matches("[0-9]{1,9}")) {
            return OptionalInt.empty();
        }
        int number = Integer.parseInt(digits);
        return bounds.hold(number) ? OptionalInt.of(number) : OptionalInt.empty();
    }

    private static String said(Assistant.Bounds bounds) {
        return "from " + bounds.least() + " to " + bounds.most();
    }

    /** What the job's line says of the model and the effort, as {@code (opus, high)}. */
    public static String said(Assistant.With with) {
        return "(" + with.model() + ", " + with.effort() + ")";
    }
}
