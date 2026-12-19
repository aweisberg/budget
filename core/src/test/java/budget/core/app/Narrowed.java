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

import budget.core.app.BrowseService.Search;
import budget.core.app.BrowseService.TxnQuery;
import budget.core.budget.Period;
import budget.core.classify.Kind;
import budget.core.classify.NoCategory;

/**
 * A transactions query that a test narrows by name, as in
 * {@code Narrowed.in(MARCH).account("citi").q("book").query()}: the record takes its nine values in a row, and
 * has withers only for what a screen changes in a query it has.
 */
public record Narrowed(TxnQuery query) {
    /** Every transaction of the period, newest first, to narrow from. */
    public static Narrowed in(Period period) {
        return new Narrowed(TxnQuery.of(period));
    }

    public Narrowed account(String id) {
        return with(id, query.categoryId(), query.noCategory(), query.withHidden(), query.q(), query.search());
    }

    public Narrowed category(long id) {
        return with(query.accountId(), id, query.noCategory(), query.withHidden(), query.q(), query.search());
    }

    public Narrowed noCategory(NoCategory reason) {
        return with(query.accountId(), query.categoryId(), reason, query.withHidden(), query.q(), query.search());
    }

    public Narrowed withHidden() {
        return with(query.accountId(), query.categoryId(), query.noCategory(), true, query.q(), query.search());
    }

    public Narrowed q(String text) {
        return with(query.accountId(), query.categoryId(), query.noCategory(), query.withHidden(), text,
                query.search());
    }

    /** As a search finds: one kind, and the amount without its sign from {@code least} to {@code most} cents. */
    public Narrowed search(Kind kind, Long least, Long most) {
        return with(query.accountId(), query.categoryId(), query.noCategory(), query.withHidden(), query.q(),
                new Search(kind, least, most));
    }

    private Narrowed with(String accountId, Long categoryId, NoCategory noCategory, boolean withHidden, String q,
            Search search) {
        return new Narrowed(new TxnQuery(query.period(), accountId, categoryId, noCategory, withHidden, q,
                query.sort(), query.reversed(), query.statementText(), search));
    }
}
