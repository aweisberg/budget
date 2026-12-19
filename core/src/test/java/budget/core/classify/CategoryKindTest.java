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

package budget.core.classify;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Arrays;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class CategoryKindTest {
    @Test
    void onlyExpenseCounts() {
        assertEquals(
                Map.of(CategoryKind.EXPENSE, true, CategoryKind.TRANSFER, false, CategoryKind.EXCLUDED, false),
                Arrays.stream(CategoryKind.values())
                        .collect(Collectors.toMap(Function.identity(), CategoryKind::counts)));
    }
}
