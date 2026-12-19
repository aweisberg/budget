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

/** What the log says of a file that failed its checks (06 §5). An import and a reparse say it alike. */
final class FailedChecks {
    private FailedChecks() {}

    /**
     * The file with its format and account, then every check that did not pass, each on a line of its own in
     * the words the user is shown, and under one that names a line of the file, the excerpt of the file there.
     */
    static String warning(long fileId, String formatId, String accountId, List<Check> checks, byte[] bytes) {
        StringBuilder text = new StringBuilder("file ").append(fileId).append(" failed its checks, format ")
                .append(formatId).append(", account ").append(accountId).append(':');
        for (Check c : checks) {
            if (c.passed()) {
                continue;
            }
            text.append("\n    ").append(c.heading());
            if (c.lineNo() != null) {
                Excerpt.of(bytes, c.lineNo()).text().forEach(line -> text.append("\n        ").append(line));
            }
        }
        return text.toString();
    }
}
