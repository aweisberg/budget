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

import budget.core.app.AssistService;
import budget.core.view.Form.Field;
import budget.core.view.forms.ClaudeChoice;
import budget.core.view.forms.ClaudeChoice.Typed;
import java.util.List;
import java.util.Map;

/**
 * The model, the effort, the time limit and the most transactions on the forms that start a job (03 §7.1),
 * against the choice the core holds: what a form is filled in with, what is wrong with what it sent, and the
 * choosing.
 */
final class ClaudeChoices {
    private final AssistService assist;

    ClaudeChoices(AssistService assist) {
        this.assist = assist;
    }

    /** The values as a form sent them, the numbers as they were typed; each is null where it sent none. */
    public record Sent(String model, String effort, String timeoutSeconds, String maxTransactions) {
        static final Sent NOTHING = new Sent(null, null, null, null);

        static Sent orNothing(Sent sent) {
            return sent == null ? NOTHING : sent;
        }

        /** As a form sends them that has no field for the most transactions: that one is not read. */
        Sent uncounted() {
            return new Sent(model, effort, timeoutSeconds, null);
        }

        private Typed typed() {
            return new Typed(model, effort, timeoutSeconds, maxTransactions);
        }
    }

    /**
     * The fields holding what {@code sent} comes to, a value that was not sent being the one chosen last;
     * none where Claude is not set up. {@code counted} is whether the form has the most transactions.
     */
    List<Field> fields(Sent sent, Map<String, String> errors, boolean counted) {
        return assist.chosen().map(now -> {
            Typed held = sent.typed().or(Typed.of(now));
            return ClaudeChoice.fields(assist.models(), counted ? held : held.uncounted(), errors);
        }).orElse(List.of());
    }

    /** What is wrong with what a form sent, by field; nothing where Claude is not set up. */
    Map<String, String> errors(Sent sent) {
        return assist.setUp() ? ClaudeChoice.errors(assist.models(), sent.typed()) : Map.of();
    }

    /**
     * Makes what a form sent the choice, when {@link #errors} found nothing wrong with it; a value it did not
     * send stays as chosen. A form that sent none leaves the choice as it stands, and so does a core where
     * Claude is not set up.
     */
    void choose(Sent sent) {
        if (!sent.equals(Sent.NOTHING)) {
            assist.chosen().ifPresent(now -> assist.choose(ClaudeChoice.read(sent.typed().or(Typed.of(now)))));
        }
    }
}
