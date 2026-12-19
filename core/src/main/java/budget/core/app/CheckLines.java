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

import budget.core.ingest.Check;
import budget.core.ingest.Excerpt;
import java.util.List;

/**
 * The lines of a file that its failed checks name, for the import report: read from the archived file when
 * the report is asked for, so nothing of them is stored, or {@link Archived.Lost} when the archive does not
 * give the file.
 */
public sealed interface CheckLines permits CheckLines.Shown, Archived.Lost {
    /** Every failed check that names a line, in the report's order, with the file there. */
    record Shown(List<Named> named) implements CheckLines {
        public Shown {
            named = List.copyOf(named);
        }
    }

    record Named(Check check, Excerpt excerpt) {}
}
