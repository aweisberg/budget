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

import budget.core.ingest.Observation;
import budget.core.ingest.ParsedFile;
import budget.core.ingest.RawRecord;
import budget.core.ingest.RecordKind;
import budget.core.ledger.LedgerDiff;
import budget.core.ledger.LedgerFile;
import budget.core.ledger.LedgerTxn;
import budget.core.ledger.Reconciler;
import budget.core.ledger.Source;
import budget.core.model.TxnKey;
import budget.core.model.TxnOp;
import budget.core.store.CurrentFile;
import budget.core.store.ImportFile;
import budget.core.store.ImportFiles;
import budget.core.store.Json;
import budget.core.store.Parse;
import budget.core.store.RawRecords;
import budget.core.store.RawRow;
import budget.core.store.Sql;
import budget.core.store.Stored;
import budget.core.store.Stores;
import budget.core.store.TxnSources;
import budget.core.store.TxnVersion;
import budget.core.store.Txns;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Recomputes an account's ledger from its accepted files and appends the difference to the log (02 §4, §4.1).
 * Also the one place that maps between the pure forms ({@link LedgerFile}, {@link LedgerTxn}, {@link Observation})
 * and the stored ones: a {@code LedgerFile.ref} is the file id, a {@link Source} is the raw record of that
 * file's current parse at that line.
 */
public class LedgerService {
    private static final System.Logger LOG = System.getLogger(LedgerService.class.getName());

    private final Reconciler reconciler;
    private final ImportFiles files;
    private final RawRecords raw;
    private final Txns txns;
    private final TxnSources sources;

    public LedgerService(Stores stores, Reconciler reconciler) {
        this.reconciler = reconciler;
        this.files = stores.files();
        this.raw = stores.raw();
        this.txns = stores.txns();
        this.sources = stores.sources();
    }

    /**
     * Appends {@code add}, {@code change} and {@code remove} versions and new sources under {@code changeId}.
     * {@code add} versions are appended in the reconciler's order, which is what first-version ids, and so
     * display order, follow.
     */
    public LedgerChange reconcile(Sql sql, String accountId, long changeId) {
        Plan plan = plan(sql, accountId, load(sql, accountId));
        Map<TxnKey, Long> currentIds = new HashMap<>();
        Map<TxnKey, TxnVersion> currentRows = new HashMap<>();
        plan.current.forEach(s -> {
            currentIds.put(TxnKey.parse(s.value().key()), s.id());
            currentRows.put(TxnKey.parse(s.value().key()), s.value());
        });
        for (LedgerTxn t : plan.diff.add()) {
            Long prev = txns.latest(sql, t.key().value()).map(Stored::id).orElse(null);
            txns.append(sql, version(t, changeId, TxnOp.ADD, prev));
        }
        for (LedgerTxn t : plan.diff.change()) {
            txns.append(sql, version(t, changeId, TxnOp.CHANGE, currentIds.get(t.key())));
        }
        for (LedgerTxn t : plan.diff.remove()) {
            TxnVersion v = currentRows.get(t.key());
            txns.append(sql, new TxnVersion(v.key(), changeId, TxnOp.REMOVE, currentIds.get(t.key()), v.accountId(),
                    v.status(), v.date(), v.amountCents(), v.count(), v.description(), v.merchantHint(),
                    v.attrsJson()));
        }
        Map<String, Set<Long>> linked = sources.byAccount(sql, accountId);
        int linkedNow = 0;
        for (LedgerTxn t : plan.computed) {
            Set<Long> have = linked.getOrDefault(t.key().value(), Set.of());
            for (Source s : t.sources()) {
                long rawId = plan.rawIds.get(s);
                if (!have.contains(rawId)) {
                    sources.add(sql, t.key().value(), rawId);
                    linkedNow++;
                }
            }
        }
        LOG.log(System.Logger.Level.INFO, "change {0}: {1} add, {2} change, {3} remove, {4} sources",
                plain(changeId, plan.change.adds(), plan.change.changes(), plan.change.removes(), linkedNow));
        return plan.change;
    }

    /** What {@link #reconcile} would do if {@code fileId}, with its current parse, were accepted too. Writes nothing. */
    public LedgerChange preview(Sql sql, String accountId, long fileId) {
        List<Loaded> loaded = new ArrayList<>(load(sql, accountId));
        if (loaded.stream().noneMatch(l -> l.file.id() == fileId)) {
            loaded.add(load(sql, files.byId(sql, fileId).orElseThrow()));
        }
        return plan(sql, accountId, loaded).change;
    }

    /** What {@link #reconcile} would do if {@code fileId} were no longer accepted. Writes nothing. */
    public LedgerChange previewWithout(Sql sql, String accountId, long fileId) {
        return plan(sql, accountId, load(sql, accountId).stream().filter(l -> l.file.id() != fileId).toList()).change;
    }

    /**
     * What {@link #reconcile} would do if the account's accepted files were exactly {@code accepted}, each as
     * {@link #ledgerFile} gives it: how a reparse asks before it stores anything. Writes nothing.
     */
    LedgerChange previewOf(Sql sql, String accountId, List<LedgerFile> accepted) {
        return plan(sql, accountId, accepted, Map.of()).change;
    }

    /** A file as the reconciler takes it, with the observations of a parse that may not be stored. */
    static LedgerFile ledgerFile(ImportFile f, List<Observation> observations) {
        return new LedgerFile(Long.toString(f.id()), f.file().sha256(), f.file().receivedAt(), observations);
    }

    /** The account's accepted files with their current parse. */
    List<Loaded> load(Sql sql, String accountId) {
        return files.accepted(sql, accountId).stream().map(CurrentFile::file).map(f -> load(sql, f)).toList();
    }

    /** A file with its current parse, whatever its status. */
    Loaded load(Sql sql, ImportFile f) {
        List<Stored<RawRow>> rows = raw.currentParse(sql, f.id()).map(Parse::records).orElse(List.of());
        String ref = Long.toString(f.id());
        Map<Source, Long> rawIds = new HashMap<>();
        rows.forEach(r -> rawIds.put(new Source(ref, r.value().lineNo()), r.id()));
        List<Observation> obs = rows.stream().map(Stored::value)
                .filter(r -> r.kind() == RecordKind.TXN && r.status() != null)
                .sorted(Comparator.comparing(RawRow::chronoIndex))
                .map(this::observation)
                .toList();
        return new Loaded(f, ledgerFile(f, obs), rawIds);
    }

    private Plan plan(Sql sql, String accountId, List<Loaded> loaded) {
        Map<Source, Long> rawIds = new HashMap<>();
        loaded.forEach(l -> rawIds.putAll(l.rawIds));
        return plan(sql, accountId, loaded.stream().map(Loaded::ledgerFile).toList(), rawIds);
    }

    private Plan plan(Sql sql, String accountId, List<LedgerFile> accepted, Map<Source, Long> rawIds) {
        List<Stored<TxnVersion>> current = txns.current(sql, accountId);
        List<LedgerTxn> before = current.stream().map(s -> ledgerTxn(s.value())).toList();
        List<LedgerTxn> computed = reconciler.reconcile(accountId, accepted);
        LedgerDiff diff = LedgerDiff.diff(before, computed);
        Map<TxnKey, LedgerChange.Tally> tallies = new LinkedHashMap<>();
        before.forEach(t -> tallies.put(t.key(), new LedgerChange.Tally(t.status(), t.count(), 0)));
        computed.forEach(t -> tallies.merge(t.key(), new LedgerChange.Tally(t.status(), 0, t.count()),
                (a, b) -> new LedgerChange.Tally(a.status(), a.before(), b.after())));
        Set<TxnKey> touched = new LinkedHashSet<>();
        Stream.of(diff.add(), diff.change(), diff.remove()).flatMap(List::stream).forEach(t -> touched.add(t.key()));
        LedgerChange change = new LedgerChange(diff.add().size(), diff.change().size(), diff.remove().size(), touched,
                tallies);
        return new Plan(current, computed, diff, rawIds, change);
    }

    /** One accepted file: its row, its pure form, and the raw record id of each of its lines. */
    record Loaded(ImportFile file, LedgerFile ledgerFile, Map<Source, Long> rawIds) {}

    private record Plan(List<Stored<TxnVersion>> current, List<LedgerTxn> computed, LedgerDiff diff,
            Map<Source, Long> rawIds, LedgerChange change) {}

    private TxnVersion version(LedgerTxn t, long changeId, TxnOp op, Long prevId) {
        return new TxnVersion(t.key().value(), changeId, op, prevId, t.accountId(), t.status(), t.date(),
                t.amountCents(), t.count(), t.description(), t.merchantHint(), Json.write(t.attrs()));
    }

    /** The log does not store newest file, display position or sources, and {@link LedgerDiff} does not compare them. */
    private LedgerTxn ledgerTxn(TxnVersion v) {
        return new LedgerTxn(TxnKey.parse(v.key()), v.accountId(), v.status(), v.date(), v.amountCents(), v.count(),
                v.description(), v.merchantHint(), v.attrs(), "", 0, List.of());
    }

    private Observation observation(RawRow r) {
        return new Observation(r.lineNo(), r.status(), r.date(), r.amountCents(), r.description(), r.merchantHint(),
                r.identity(), Json.texts(r.attrsJson()));
    }

    /** A parse as stored: each record, with its observation's columns where it has one. */
    List<RawRow> rawRows(ParsedFile parsed) {
        Map<Integer, Integer> chrono = new HashMap<>();
        List<Observation> obs = parsed.observations();
        for (int i = 0; i < obs.size(); i++) {
            chrono.put(obs.get(i).lineNo(), i);
        }
        List<RawRow> out = new ArrayList<>();
        for (RawRecord r : parsed.records()) {
            Integer i = chrono.get(r.lineNo());
            String fields = Json.write(r.fields());
            if (i == null) {
                out.add(new RawRow(r.lineNo(), r.kind(), fields, null, null, null, null, null, null, null, null));
            } else {
                Observation o = obs.get(i);
                out.add(new RawRow(r.lineNo(), r.kind(), fields, i, o.status(), o.date(), o.amountCents(),
                        o.description(), o.merchantHint(), o.identity(), Json.write(o.attrs())));
            }
        }
        return out;
    }
}
