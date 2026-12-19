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

package budget.tools.scrub;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Locale;
import org.junit.jupiter.api.Test;

class AllowListTest {
    private final AllowList list = AllowList.standard();

    @Test
    void structuralWordsAreListedIgnoringCase() {
        for (String w : new String[] {"DES", "ID", "INDN", "CO", "PPD", "WEB", "CCD", "Check", "null", "AUTOPAY",
                "RAUTOPAY", "AUTO", "PMT", "PAYMENT", "THANK", "YOU", "Refund", "BKOFAMERICA", "ATM", "WITHDRWL",
                "MOBILE", "DEPOSIT", "Zelle", "Conf", "WIRE", "TRN", "USA"}) {
            assertTrue(list.contains(w), w);
            assertTrue(list.contains(w.toLowerCase(Locale.ROOT)), w);
            assertTrue(list.contains(w.toUpperCase(Locale.ROOT)), w);
        }
        assertTrue(list.contains("check"));
        assertTrue(list.contains("Des"));
    }

    @Test
    void mixedCaseFormsOfListedShapesPass() {
        for (String text : new String[] {"Payment", "Refund", "Ach Deposit Internet Transfer From Account Ending In",
                "Daily Cash Adjustment", "Gold Annual Subscription", "GOLD ANNUAL SUBSCRIPTIO"}) {
            for (String w : text.split(" ")) {
                assertTrue(list.contains(w), w);
            }
        }
    }

    @Test
    void runsOfUpperCaseXAreAllowed() {
        assertTrue(list.contains("X"));
        assertTrue(list.contains("XXXXXXXXXXXX"));
        assertFalse(list.contains("xxxx"));
        assertFalse(list.contains("XXXY"));
        assertTrue(list.containsIgnoringCase("xxxx"));
    }

    @Test
    void inventedNamesAreNotListed() {
        for (String n : Fixtures.NAMES) {
            assertFalse(list.containsIgnoringCase(n), n);
        }
        for (String n : new String[] {"Jordan", "Sample", "Riley", "HEARTHSTONE", "NORTHWIND", "BRAMBLETON",
                "Craftly", "Subscript", "Golden", "Annually"}) {
            assertFalse(list.containsIgnoringCase(n), n);
        }
    }

    @Test
    void malformedListsAreRefused() {
        assertThrows(IllegalStateException.class, () -> AllowList.parse("DES\n\nID\n"));
        assertThrows(IllegalStateException.class, () -> AllowList.parse("DES\nDES\n"));
        assertThrows(IllegalStateException.class, () -> AllowList.parse("Check\nCHECK\n"));
        assertThrows(IllegalStateException.class, () -> AllowList.parse("CO ID\n"));
        assertThrows(IllegalStateException.class, () -> AllowList.parse("ID2\n"));
    }
}
