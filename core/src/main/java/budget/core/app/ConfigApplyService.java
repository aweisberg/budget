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

import static budget.core.model.LogParams.plain;

import budget.core.app.ConfigDocument.RuleEntry;
import budget.core.app.ConfigPlan.Counts;
import budget.core.app.ConfigPlanner.Current;
import budget.core.app.ConfigYaml.Problem;
import budget.core.classify.CardPayments;
import budget.core.classify.Category;
import budget.core.classify.Classification;
import budget.core.classify.Rule;
import budget.core.ingest.Status;
import budget.core.model.DomainException;
import budget.core.store.Account;
import budget.core.store.Accounts;
import budget.core.store.AppliedFiles;
import budget.core.store.ChangeDetail;
import budget.core.store.ChangeLog;
import budget.core.store.Db;
import budget.core.store.Sha256;
import budget.core.store.Sql;
import budget.core.store.Stores;
import budget.core.store.TxnClasses;
import budget.core.store.TxnVersion;
import budget.core.store.Txns;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Applies an authored-data file (04 §4): {@link #plan} says what a file would change and writes nothing;
 * {@link #apply} takes a snapshot, keeps the file, plans again inside one transaction and makes exactly those
 * changes, each
 * logged as it would be from a screen and all of them parts of one {@code change_log} row of kind
 * {@code apply}, then recomputes every classification once. Either everything is applied or nothing is.
 * What a file means is in {@link ConfigPlanner}.
 */
public final class ConfigApplyService {
    private static final System.Logger LOG = System.getLogger(ConfigApplyService.class.getName());
    private static final Txns.Filter EVERY = new Txns.Filter(null, null, null, null, null, true);

    private final Db db;
    private final ChangeLog changes;
    private final Categorizer categorizer;
    private final ConfigExportService export;
    private final DecisionService decisions;
    private final BackupService backups;
    private final AppliedFiles files;
    private final Clock clock;
    private final ConfigPlanner planner;
    private final Stores stores;
    private final Accounts accounts;
    private final Txns txns;
    private final TxnClasses classes;

    public ConfigApplyService(Db db, Stores stores, Categorizer categorizer, ConfigExportService export,
            DecisionService decisions, BackupService backups, AppliedFiles files, Clock clock) {
        this.db = db;
        this.stores = stores;
        this.changes = stores.changes();
        this.categorizer = categorizer;
        this.export = export;
        this.decisions = decisions;
        this.backups = backups;
        this.files = files;
        this.clock = clock;
        this.planner = new ConfigPlanner(categorizer.normalizer());
        this.accounts = stores.accounts();
        this.txns = stores.txns();
        this.classes = stores.classes();
    }

    /** What a file comes to: what is wrong with it, or what applying it would change. */
    public sealed interface Outcome {
        /** The SHA-256 of the file's bytes, in hex. */
        String sha256();

        record Refused(String sha256, List<Problem> problems) implements Outcome {}

        record Planned(String sha256, ConfigPlan plan) implements Outcome {}
    }

    /** What was applied: the plan that was carried out, and its {@code change_log} row, null when it was empty. */
    public record Applied(String sha256, ConfigPlan plan, Long changeId) {}

    /**
     * Reads and checks the whole file and says what applying it would change. {@code page} says which of the
     * transactions that change are listed.
     */
    public Outcome plan(byte[] file, Page page) {
        String sha256 = sha256(file);
        return switch (read(file)) {
            case ConfigYaml.Read.Invalid invalid -> new Outcome.Refused(sha256, invalid.problems());
            case ConfigYaml.Read.Valid valid -> switch (db.read(sql -> plan(sql, valid.document(), page))) {
                case ConfigPlanner.Result.Refused refused -> new Outcome.Refused(sha256, refused.problems());
                case ConfigPlanner.Result.Planned planned -> new Outcome.Planned(sha256, planned.plan());
            };
        };
    }

    /**
     * Applies the file. A file that changes nothing takes no snapshot, is not kept and writes nothing.
     * Otherwise the snapshot comes first, then the file is kept (see {@link AppliedFiles}), and if either
     * fails nothing is applied. The {@code apply} row names the kept file.
     *
     * @throws ConfigRefused when something is wrong with the file
     * @throws BackupFailed when the snapshot cannot be taken
     * @throws DomainException when the file cannot be kept
     */
    public Applied apply(byte[] file) {
        String sha256 = sha256(file);
        try {
            ConfigDocument document = document(file);
            ConfigPlan first = db.read(sql -> planned(sql, document));
            if (first.isEmpty()) {
                return new Applied(sha256, first, null);
            }
            backups.snapshot(SnapshotReason.APPLY);
            return write(sha256, keep(file, sha256), document);
        } catch (ConfigRefused e) {
            throw refused(sha256, e);
        }
    }

    /** Logs everything that is wrong with a file that was to be applied; the user is shown the first. */
    private static ConfigRefused refused(String sha256, ConfigRefused e) {
        LOG.log(System.Logger.Level.WARNING, "file {0} not applied, problems {1}:{2}",
                plain(sha256.substring(0, 16), e.problems().size(), e.problems().stream()
                        .map(p -> "\n    " + (p.path().isEmpty() ? "" : p.path() + ": ") + p.message())
                        .collect(Collectors.joining())));
        return e;
    }

    private static ConfigDocument document(byte[] file) {
        return switch (read(file)) {
            case ConfigYaml.Read.Invalid invalid -> throw new ConfigRefused(invalid.problems());
            case ConfigYaml.Read.Valid valid -> valid.document();
        };
    }

    /** The one transaction that plans the file against the database as it is and makes those changes. */
    private Applied write(String sha256, String kept, ConfigDocument document) {
        return db.write(sql -> {
            ConfigPlan plan = planned(sql, document);
            if (plan.isEmpty()) {
                return new Applied(sha256, plan, null);
            }
            long changeId = changes.append(sql, detail(sha256, kept, plan));
            new ConfigApplier(sql, stores.under(changeId), decisions).change(plan);
            categorizer.recomputeAll(sql);
            ConfigPlan left = planned(sql, document);
            if (!left.isEmpty()) {
                throw new IllegalStateException("the file was applied and would still change something: "
                        + counts(left));
            }
            LOG.log(System.Logger.Level.INFO, "change {0}: file {1} applied: {2}; {3} decisions passed over; "
                            + "{4} transactions changed",
                    plain(changeId, sha256.substring(0, 16), counts(plan), plan.skipped().size(),
                            plan.effects().changed()));
            return new Applied(sha256, plan, changeId);
        });
    }

    private String keep(byte[] file, String sha256) {
        try {
            return files.keep(file);
        } catch (IOException e) {
            LOG.log(System.Logger.Level.WARNING, "file " + sha256.substring(0, 16) + " not kept and not applied", e);
            throw new DomainException("The file could not be kept in " + AppliedFiles.FOLDER
                    + "/, so nothing was applied: " + e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : " " + e.getMessage()));
        }
    }

    private static ConfigYaml.Read read(byte[] file) {
        try {
            return ConfigYaml.read(StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(file)).toString());
        } catch (CharacterCodingException e) {
            return new ConfigYaml.Read.Invalid(List.of(new Problem(ConfigYaml.FILE,
                    "The file is not text in UTF-8, which is how an export is written.")));
        }
    }

    private ConfigPlan planned(Sql sql, ConfigDocument document) {
        return switch (plan(sql, document, Page.NONE)) {
            case ConfigPlanner.Result.Refused refused -> throw new ConfigRefused(refused.problems());
            case ConfigPlanner.Result.Planned planned -> planned.plan();
        };
    }

    private ConfigPlanner.Result plan(Sql sql, ConfigDocument document, Page page) {
        return planner.plan(document, current(sql), page);
    }

    /**
     * What each of the rewrites of the rules would do to the transactions that show, as planning a file says
     * it: the saved data as a file, with the rules as that rewrite alone leaves them. The database is read
     * once for all of them; {@code page} says which of the transactions each lists.
     */
    public List<ConfigPlan.Effects> effects(List<RuleRewrite> rewrites, Page page) {
        return db.read(sql -> {
            Current now = current(sql);
            ConfigDocument saved = now.authored().document();
            Map<Long, Category> byId = now.authored().byId();
            return rewrites.stream().map(rewrite -> {
                List<RuleEntry> rules = rewrite.over(now.authored().rules()).stream().map(slot -> switch (slot) {
                    case RuleRewrite.Slot.Kept kept -> Authored.entry(kept.rule(), byId);
                    case RuleRewrite.Slot.Added added -> Authored.entry(
                            new Rule(0, 1, true, added.spec(), Instant.EPOCH), byId);
                }).toList();
                ConfigDocument file = new ConfigDocument(saved.categories(), rules, saved.plan(), saved.budgets(),
                        saved.decisions());
                return switch (planner.plan(file, now, page)) {
                    case ConfigPlanner.Result.Planned planned -> planned.plan().effects();
                    case ConfigPlanner.Result.Refused refused -> throw new IllegalStateException(
                            "the saved data with other rules is refused as a file: " + refused.problems());
                };
            }).toList();
        });
    }

    private Current current(Sql sql) {
        Map<String, Classification> classified = classes.all(sql);
        Map<String, CardPayments.Txn> pairing = categorizer.pairing(sql);
        List<ConfigPlanner.Txn> current = txns.shown(sql, EVERY).reversed().stream().map(s -> {
            TxnVersion t = s.txn();
            Classification now = classified.get(t.key());
            return new ConfigPlanner.Txn(t.key(), t.status() == Status.POSTED, t.count(), s.copies() > 0, t.date(),
                    t.amountCents(), t.merchantHint().isBlank() ? t.description() : t.merchantHint(),
                    categorizer.facts(t), now != null ? now : categorizer.unclassified(sql, t), pairing.get(t.key()));
        }).toList();
        Map<String, String> names = accounts.all(sql).stream().collect(Collectors.toMap(Account::id, Account::name));
        return new Current(export.authored(sql), current, names, YearMonth.now(clock));
    }

    /** The file's hash, where it is kept, and counts: what the {@code apply} row holds. */
    private static ChangeDetail.Apply detail(String sha256, String kept, ConfigPlan plan) {
        return new ChangeDetail.Apply(sha256, kept, counted(plan.categories()), counted(plan.rules()),
                counted(budgetRows(plan)), counted(plan.decisions()), plan.skipped().size(), plan.effects().changed());
    }

    /** The plan's totals with the budgets, as the log has them: a total's row there is a {@code budget} row. */
    private static List<ConfigPlan.Change> budgetRows(ConfigPlan plan) {
        return Stream.<ConfigPlan.Change>concat(plan.totals().stream(), plan.budgets().stream()).toList();
    }

    private static ChangeDetail.Counts counted(List<? extends ConfigPlan.Change> changes) {
        Counts c = Counts.of(changes);
        return new ChangeDetail.Counts(c.add(), c.change(), c.remove());
    }

    private static String counts(ConfigPlan plan) {
        return "categories " + counts(Counts.of(plan.categories())) + ", rules " + counts(Counts.of(plan.rules()))
                + ", budgets " + counts(Counts.of(budgetRows(plan))) + ", decisions "
                + counts(Counts.of(plan.decisions()));
    }

    private static String counts(Counts c) {
        return "+" + c.add() + " ~" + c.change() + " -" + c.remove();
    }

    /** The SHA-256 of a file's bytes, in hex: what names a file between its plan and its apply. */
    public static String sha256(byte[] file) {
        return Sha256.hex(file);
    }
}
