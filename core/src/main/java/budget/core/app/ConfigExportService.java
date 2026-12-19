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

import budget.core.store.Budgets;
import budget.core.store.Categories;
import budget.core.store.Db;
import budget.core.store.Overrides;
import budget.core.store.PlanTotals;
import budget.core.store.Rules;
import budget.core.store.Sql;
import budget.core.store.Stored;
import budget.core.store.Stores;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

/**
 * The authored-data export (04 §4): everything the user has authored as one YAML file, which can be edited and
 * applied back, and which with the archive is enough to recreate the database's content.
 */
public final class ConfigExportService {
    private final Db db;
    private final Clock clock;
    private final Categories categories;
    private final Rules rules;
    private final PlanTotals plan;
    private final Budgets budgets;
    private final Overrides overrides;

    public ConfigExportService(Db db, Stores stores, Clock clock) {
        this.db = db;
        this.clock = clock;
        this.categories = stores.categories();
        this.rules = stores.rules();
        this.plan = stores.plan();
        this.budgets = stores.budgets();
        this.overrides = stores.overrides();
    }

    /** The file for the database as it is now. It is valid also when nothing has been authored. */
    public String export() {
        ConfigDocument document = db.read(sql -> authored(sql).document());
        return ConfigYaml.write(document, LocalDateTime.now(clock).truncatedTo(ChronoUnit.MINUTES));
    }

    Authored authored(Sql sql) {
        return new Authored(categories.all(sql), rules.all(sql), plan.all(sql), budgets.all(sql),
                overrides.currentAll(sql).stream().map(Stored::value).toList());
    }
}
