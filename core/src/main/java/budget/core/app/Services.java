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

import budget.core.classify.MerchantNormalizer;
import budget.core.ingest.FormatRegistry;
import budget.core.ledger.Reconciler;
import budget.core.store.AppliedFiles;
import budget.core.store.ArchiveStore;
import budget.core.store.Db;
import budget.core.store.Stores;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Optional;

/**
 * The services over one database and one log, wired in one place, and the one thing a core keeps in memory
 * between requests: the what-if marks (03 §4.4), which start empty.
 */
public record Services(
        LedgerService ledger,
        Categorizer categorizer,
        AccountService accounts,
        CategoryService categories,
        IngestService ingest,
        BrowseService browse,
        DecisionService decisions,
        RuleService rules,
        BudgetService budgets,
        ConfigApplyService config,
        AssistService assist,
        ReviewService review,
        WhatIfMarks whatIf) {

    /**
     * {@code export} and {@code backups} are made before these, because a database is snapshotted before it
     * is migrated, and migrated before anything here reads it. {@code assistant} is what answers as Claude,
     * empty when Claude is not set up (09 §4).
     */
    public static Services over(Db db, Stores stores, Path home, FormatRegistry formats, Clock clock,
            ConfigExportService export, BackupService backups, Optional<Assistant> assistant) {
        Categorizer categorizer = new Categorizer(stores, new MerchantNormalizer(), formats);
        DecisionService decisions = new DecisionService(db, stores, categorizer);
        LedgerService ledger = new LedgerService(stores, new Reconciler());
        ArchiveStore archive = new ArchiveStore(home, clock);
        WhatIfMarks whatIf = new WhatIfMarks();
        BrowseService browse = new BrowseService(db, stores, archive, ledger, categorizer, whatIf);
        RuleService rules = new RuleService(db, stores, categorizer);
        ConfigApplyService config = new ConfigApplyService(db, stores, categorizer, export, decisions, backups,
                new AppliedFiles(home), clock);
        AssistService assist = new AssistService(db, stores, browse, rules, decisions, assistant, clock);
        return new Services(ledger, categorizer, new AccountService(db, stores),
                new CategoryService(db, stores, categorizer),
                new IngestService(db, stores, archive, formats, ledger, categorizer), browse,
                decisions, rules, new BudgetService(db, stores), config, assist,
                new ReviewService(db, stores, categorizer, rules, config, assist, clock), whatIf);
    }
}
