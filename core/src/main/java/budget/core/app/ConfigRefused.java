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

import budget.core.app.ConfigYaml.Problem;
import budget.core.model.DomainException;
import java.util.List;

/** A file that cannot be applied as it is: everything wrong with it, each with its path in the document. */
public final class ConfigRefused extends DomainException {
    private final transient List<Problem> problems;

    public ConfigRefused(List<Problem> problems) {
        super(message(problems));
        this.problems = List.copyOf(problems);
    }

    public List<Problem> problems() {
        return problems;
    }

    private static String message(List<Problem> problems) {
        Problem first = problems.getFirst();
        String where = first.path().isEmpty() ? "" : first.path() + ": ";
        return problems.size() == 1 ? "The file cannot be applied. " + where + first.message()
                : "The file cannot be applied: " + problems.size() + " things are wrong with it. The first: " + where
                        + first.message();
    }
}
