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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class CheckTest {

    @Test
    void passIsAboutTheWholeFile() {
        assertEquals(new Check("header-exact", Severity.ERROR, true, "", null),
                Check.pass("header-exact", Severity.ERROR));
    }

    @Test
    void failCarriesMessageAndLine() {
        assertEquals(new Check("field-count", Severity.WARN, false, "expected 5 fields, found 4", 7),
                Check.fail("field-count", Severity.WARN, "expected 5 fields, found 4", 7));
        assertEquals(null, Check.fail("balance", Severity.ERROR, "ending balance differs", null).lineNo());
    }

    @Test
    void aFailedCheckIsHeadedByItsSeverityItsLineAndItsMessage() {
        assertEquals("field-count (warn, line 1007): expected 5 fields, found 4",
                Check.fail("field-count", Severity.WARN, "expected 5 fields, found 4", 1007).heading());
        assertEquals("balance (error): ending balance differs",
                Check.fail("balance", Severity.ERROR, "ending balance differs", null).heading());
    }

    @Test
    void rejectsMissingParts() {
        assertThrows(NullPointerException.class, () -> Check.pass(null, Severity.ERROR));
        assertThrows(NullPointerException.class, () -> Check.pass("id", null));
        assertThrows(NullPointerException.class, () -> Check.fail("id", Severity.WARN, null, 1));
        assertThrows(IllegalArgumentException.class, () -> Check.fail("id", Severity.WARN, "m", 0));
    }
}
