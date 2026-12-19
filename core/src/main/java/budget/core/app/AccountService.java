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

import budget.core.model.AccountConfig;
import budget.core.store.Accounts;
import budget.core.store.Db;
import budget.core.store.Stores;
import java.util.List;

/**
 * The accounts (04 §3): the table mirrors the list in {@code core.yaml}, and is made to match it when the
 * core starts.
 */
public final class AccountService {
    private final Db db;
    private final Accounts accounts;

    public AccountService(Db db, Stores stores) {
        this.db = db;
        this.accounts = stores.accounts();
    }

    /**
     * Makes the table match {@code configured}, whose order is the sort order: one transaction, a
     * {@code change_log} row for each account row that changes. Returns how many changed.
     */
    public int sync(List<AccountConfig> configured) {
        return db.write(sql -> accounts.sync(sql, configured));
    }
}
