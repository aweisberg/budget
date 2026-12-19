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

package budget.core.store;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import budget.core.model.AccountConfig;
import budget.core.model.AccountType;
import budget.core.model.ChangeKind;
import java.util.List;
import org.junit.jupiter.api.Test;

class AccountsTest extends WithStore {
    static final AccountConfig CHK = new AccountConfig("chk", "Checking", AccountType.CHECKING, "bofa-checking-csv");
    static final AccountConfig CARD = new AccountConfig("card", "Card", AccountType.CREDIT_CARD, "citi-card-csv");

    @Test
    void addRenameRemoveRelist() {
        assertEquals(2, sync(CHK, CARD));
        assertEquals(0, sync(CHK, CARD));
        assertEquals(List.of(new Account("chk", "Checking", AccountType.CHECKING, "bofa-checking-csv", true, 0),
                new Account("card", "Card", AccountType.CREDIT_CARD, "citi-card-csv", true, 1)), all());

        AccountConfig renamed = new AccountConfig("chk", "Everyday", AccountType.CHECKING, "bofa-checking-csv");
        assertEquals(1, sync(renamed, CARD));
        assertEquals(0, sync(renamed, CARD));

        assertEquals(1, sync(renamed));
        assertEquals(0, sync(renamed));
        assertEquals(new Account("card", "Card", AccountType.CREDIT_CARD, "citi-card-csv", false, 1), all().get(1));

        assertEquals(2, sync(CARD, renamed));
        assertEquals(List.of(new Account("card", "Card", AccountType.CREDIT_CARD, "citi-card-csv", true, 0),
                new Account("chk", "Everyday", AccountType.CHECKING, "bofa-checking-csv", true, 1)), all());

        List<ChangeEntry> log = s.log();
        assertEquals(6, log.size());
        log.forEach(e -> assertEquals(ChangeKind.ACCOUNT, e.kind()));
        log.forEach(e -> assertNull(e.fileId()));
        assertEquals("{\"before\":null,\"after\":{\"id\":\"chk\",\"name\":\"Checking\",\"type\":\"checking\","
                + "\"format_id\":\"bofa-checking-csv\",\"active\":1,\"sort_order\":0}}", log.get(0).detailJson());
        assertEquals("{\"before\":{\"id\":\"chk\",\"name\":\"Checking\",\"type\":\"checking\","
                + "\"format_id\":\"bofa-checking-csv\",\"active\":1,\"sort_order\":0},\"after\":{\"id\":\"chk\","
                + "\"name\":\"Everyday\",\"type\":\"checking\",\"format_id\":\"bofa-checking-csv\",\"active\":1,"
                + "\"sort_order\":0}}", log.get(2).detailJson());
        assertEquals(Store.NOW, log.get(0).at());
    }

    @Test
    void anAccountListedTwiceIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> sync(CHK, CHK));
        assertEquals(List.of(), all());
    }

    private int sync(AccountConfig... configs) {
        return s.write(sql -> s.accounts.sync(sql, List.of(configs)));
    }

    private List<Account> all() {
        return s.read(sql -> s.accounts.all(sql));
    }
}
