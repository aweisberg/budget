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
import java.util.Objects;

/** An already accepted file of the same account, as cross-file checks see it. */
public record AcceptedFile(String originalName, List<Observation> observations) {
    public AcceptedFile {
        Objects.requireNonNull(originalName, "originalName");
        observations = List.copyOf(observations);
    }
}
