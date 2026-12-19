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

package budget.core;

import static org.junit.jupiter.api.Assertions.assertThrows;

import budget.core.classify.InvalidRule;
import budget.core.model.DomainException;

/** What the core says when it refuses something, which it must: the test fails if it does not refuse. */
public final class Refusals {
    private Refusals() {}

    public static String refusal(Runnable action) {
        return assertThrows(DomainException.class, action::run).getMessage();
    }

    /** The refusal of a rule or of a part of one, which is an {@link InvalidRule}. */
    public static String invalidRule(Runnable action) {
        return assertThrows(InvalidRule.class, action::run).getMessage();
    }
}
