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

import budget.core.app.BackupService;
import budget.core.app.ConfigApplyService;
import budget.core.app.ConfigExportService;
import budget.core.app.ImportRefused;
import budget.core.app.ImportReport;
import budget.core.app.IngestService.Upload;
import budget.core.app.IngestService.Uploaded;
import budget.core.app.Page;
import budget.core.app.Retention;
import budget.core.app.RuleService;
import budget.core.app.Services;
import budget.core.classify.CardPayments;
import budget.core.classify.CategoryKind;
import budget.core.classify.Classification;
import budget.core.classify.Kind;
import budget.core.ingest.FormatRegistry;
import budget.core.model.AccountConfig;
import budget.core.store.ChangeEntry;
import budget.core.store.ChangeLog;
import budget.core.store.Db;
import budget.core.store.Migrator;
import budget.core.store.Stored;
import budget.core.store.Stores;
import budget.core.store.TxnVersion;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * A migrated database and archive in a temporary folder with the core's services over them, the accounts of
 * 09 §4, and a clock set per import.
 */
final class RealHome implements AutoCloseable {
    private final SetClock clock = new SetClock();
    private final Db db;
    private final Stores stores = Stores.over(new ChangeLog(clock));
    private final Services services;
    private final List<AccountConfig> accounts;

    RealHome(Path home, FormatRegistry formats, List<AccountConfig> accounts) {
        this.accounts = accounts;
        db = new Db(home.resolve("budget.sqlite3"));
        new Migrator().migrate(db);
        ConfigExportService export = new ConfigExportService(db, stores, clock);
        services = Services.over(db, stores, home, formats, clock, export,
                new BackupService(db, stores, home, clock, new Retention(14, 24), export), Optional.empty());
        services.accounts().sync(accounts);
    }

    /** Imports a file as received at its {@code receivedAt}, named by its label only. A refusal is thrown. */
    ImportReport upload(RealFile f) {
        clock.now = f.receivedAt();
        List<Uploaded> done = services.ingest().upload(List.of(new Upload(f.label() + ".csv", f.bytes())));
        return switch (done.getFirst()) {
            case Uploaded.Reported(ImportReport report) -> report;
            case Uploaded.Refused(String name, String why) -> throw new ImportRefused(why);
        };
    }

    /** {@code txn_current} of every account, in each account's display order. */
    List<Stored<TxnVersion>> current() {
        List<Stored<TxnVersion>> out = new ArrayList<>();
        for (AccountConfig a : accounts) {
            out.addAll(current(a.id()));
        }
        return out;
    }

    List<Stored<TxnVersion>> current(String accountId) {
        return db.read(sql -> stores.txns().current(sql, accountId));
    }

    /** The card payments among the current transactions as the core pairs them (03 §5.1), by key. */
    Map<String, CardPayments.Payment> payments() {
        return db.read(services.categorizer()::payments);
    }

    /** The kind of every current transaction (03 §5.5) as {@code txn_class} and its category say, by key. */
    Map<String, Kind> kinds() {
        Map<Long, CategoryKind> categories = new HashMap<>();
        services.categories().all().forEach(c -> categories.put(c.id(), c.kind()));
        Map<String, Classification> classes = db.read(stores.classes()::all);
        Map<String, Kind> out = new HashMap<>();
        for (Stored<TxnVersion> s : current()) {
            Classification c = classes.get(s.value().key());
            out.put(s.value().key(), Kind.of(c.source(), c.categoryId() == null ? null
                    : categories.get(c.categoryId()), c.excluded(), s.value().amountCents() > 0));
        }
        return out;
    }

    List<Stored<TxnVersion>> versions() {
        return db.read(stores.txns()::all);
    }

    List<ChangeEntry> changes() {
        return db.read(stores.changes()::all);
    }

    /** The patterns of the uncategorised transactions of every account (03 §7). */
    List<RuleService.Found> patterns() {
        return services.rules().patterns();
    }

    /** What applying the file to this home would change. */
    ConfigApplyService.Outcome plan(byte[] file) {
        return services.config().plan(file, Page.NONE);
    }

    @Override
    public void close() {
        db.close();
    }

    private static final class SetClock extends Clock {
        private Instant now = Instant.EPOCH;

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
