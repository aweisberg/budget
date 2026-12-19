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

import java.util.List;
import java.util.Map;

/** One export format (01 §7). Implementations are pure: no I/O, no clock. */
public interface SourceFormat {
    /** Stable id, e.g. {@code bofa-checking-csv}. */
    String id();

    /** Bumped when the output for the same bytes would change. */
    int parserVersion();

    /** Looks at the probe only. */
    boolean detect(FileProbe probe);

    /** Never throws for bad content: problems become failed checks. */
    ParsedFile parse(byte[] bytes);

    /**
     * Whether a transaction of this format is the card side of a card payment (03 §5.1), told from what is
     * stored of it. The sign is not asked: a payment that was reversed is one too.
     */
    default boolean cardPayment(String description, Map<String, String> attrs) {
        return false;
    }

    default List<Check> crossCheck(List<AcceptedFile> existing, ParsedFile incoming) {
        return List.of();
    }
}
