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

package budget.core.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import org.junit.jupiter.api.Test;

class TxnKeyTest {
    private static final String CAFE = "v1\u001F2026-03-09\u001FCAFE\u001F14.25\u001F";

    /** Keys are frozen once real data is imported: if this fails, the change needs a migration. */
    @Test
    void keysArePinned() {
        assertEquals("t6pdasoyzg4mxaikgt64bbr3f", TxnKey.of("citi", TxnKey.POSTED, CAFE).value());
        assertEquals("teceifh7norqy4wxa4czmn5r6", TxnKey.of("robinhood", TxnKey.PENDING,
                "v1\u001F2026-03-30\u001F8:40 AM\u001FJordan Quinn Sample\u001F-649\u001FOrchard").value());
    }

    @Test
    void classAndAccountAreInTheKey() {
        TxnKey posted = TxnKey.of("citi", TxnKey.POSTED, CAFE);
        assertNotEquals(posted, TxnKey.of("citi", TxnKey.PENDING, CAFE));
        assertNotEquals(posted, TxnKey.of("citi2", TxnKey.POSTED, CAFE));
        assertEquals(posted, TxnKey.parse(posted.value()));
    }

    @Test
    void separatorCannotBeSmuggledThroughTheAccountId() {
        // "citi␟posted" + "␟posted␟..." would otherwise hash the same text as another account's key.
        assertThrows(IllegalArgumentException.class, () -> TxnKey.of("citi\u001Fposted", TxnKey.POSTED, CAFE));
        assertThrows(IllegalArgumentException.class, () -> TxnKey.of("", TxnKey.POSTED, CAFE));
        assertThrows(IllegalArgumentException.class, () -> TxnKey.of("citi", "POSTED", CAFE));
    }

    @Test
    void parseRefusesMalformedKeys() {
        for (String bad : List.of("", "t", "x6pdasoyzg4mxaikgt64bbr3f", "t6pdasoyzg4mxaikgt64bbr3",
                "t6pdasoyzg4mxaikgt64bbr3f0", "t6pdasoyzg4mxaikgt64bbr31", "T6PDASOYZG4MXAIKGT64BBR3F")) {
            assertThrows(IllegalArgumentException.class, () -> TxnKey.parse(bad), bad);
        }
    }
}
