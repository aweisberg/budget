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

package budget.core.ingest;

import static budget.core.model.Words.word;

import java.util.Objects;

/** Result of one self-check or cross-file check. {@code lineNo} is null when the check is about the whole file. */
public record Check(String id, Severity severity, boolean passed, String message, Integer lineNo) {
    public Check {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(severity, "severity");
        Objects.requireNonNull(message, "message");
        if (lineNo != null && lineNo < 1) {
            throw new IllegalArgumentException("lineNo must be 1 or more");
        }
    }

    /** A check that did not pass, as the log and the import report head it. */
    public String heading() {
        return id + " (" + word(severity) + (lineNo == null ? "" : ", line " + lineNo)
                + "): " + message;
    }

    public static Check pass(String id, Severity severity) {
        return new Check(id, severity, true, "", null);
    }

    public static Check fail(String id, Severity severity, String message, Integer lineNo) {
        return new Check(id, severity, false, message, lineNo);
    }
}
