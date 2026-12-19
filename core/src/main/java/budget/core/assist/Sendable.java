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

package budget.core.assist;

import budget.core.assist.Material.CategoryLine;
import java.util.List;
import java.util.Optional;

/** What one run of Claude is sent besides the system prompt (06 §6). */
public interface Sendable {
    /** The categories an answer may give. With none there is nothing to ask. */
    List<CategoryLine> categories();

    /** The prompt that carries the material. */
    String prompt();

    /** The JSON schema the answer has to meet. */
    String schema();

    /**
     * Where a text that went through the mask still holds a digit, which is a fault of the mask: nothing is
     * sent then (06 §6). Empty when none does.
     */
    Optional<String> digitLeft();
}
