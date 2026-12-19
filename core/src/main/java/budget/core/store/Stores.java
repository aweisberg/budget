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

/**
 * The readers and writers of the tables, over one change log: built once where the services of a database
 * are wired, and handed to each. None of them keeps anything but the log it writes to, so one set serves any
 * database. A second set is made only over another log: with {@link #under}, the parts of one change.
 */
public record Stores(
        ChangeLog changes,
        Accounts accounts,
        Categories categories,
        Rules rules,
        Budgets budgets,
        PlanTotals plan,
        ImportFiles files,
        RawRecords raw,
        Txns txns,
        TxnSources sources,
        Overrides overrides,
        TxnClasses classes,
        Allocations allocations,
        Snapshots snapshots) {

    public static Stores over(ChangeLog changes) {
        Categories categories = new Categories(changes);
        return new Stores(changes, new Accounts(changes), categories, new Rules(changes),
                new Budgets(changes, categories), new PlanTotals(changes), new ImportFiles(), new RawRecords(),
                new Txns(), new TxnSources(), new Overrides(), new TxnClasses(), new Allocations(), new Snapshots());
    }

    /** These stores, with every row they log marked as a part of the change {@code parentId}. */
    public Stores under(long parentId) {
        return over(changes.under(parentId));
    }
}
