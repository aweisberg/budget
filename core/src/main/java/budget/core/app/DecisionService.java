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

import budget.core.classify.Category;
import budget.core.classify.CategoryKind;
import budget.core.classify.Manual;
import budget.core.classify.Reasons;
import budget.core.ingest.Status;
import budget.core.model.DomainException;
import budget.core.model.Words;
import budget.core.store.Categories;
import budget.core.store.ChangeDetail;
import budget.core.store.ChangeDetail.Decision.Field;
import budget.core.store.ChangeLog;
import budget.core.store.Db;
import budget.core.store.OverrideVersion;
import budget.core.store.Overrides;
import budget.core.store.Sql;
import budget.core.store.Stored;
import budget.core.store.Stores;
import budget.core.store.TxnVersion;
import budget.core.store.Txns;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Manual decisions on one transaction (03 §2, §3, §6): its category, its exclusion, merchant name, note, hidden
 * copies and the months it is spread over. The exclusion is beside the category: excluding a transaction
 * leaves the category it has, and including it again does too. Each
 * edit that changes something, of one field or of several at once, appends a new {@code txn_override} version,
 * which carries every other field forward, under a {@code change_log} row of kind
 * {@code decision}, and recomputes that transaction's classification, all in one transaction. An edit that
 * changes nothing writes nothing.
 *
 * <p>Only a posted transaction that is in the ledger now takes decisions: a pending one's key disappears when
 * it posts (02 §5).
 */
public final class DecisionService {
    private static final System.Logger LOG = System.getLogger(DecisionService.class.getName());

    private final Db db;
    private final ChangeLog changes;
    private final Categorizer categorizer;
    private final Categories categories;
    private final Txns txns;
    private final Overrides overrides;

    public DecisionService(Db db, Stores stores, Categorizer categorizer) {
        this.db = db;
        this.changes = stores.changes();
        this.categorizer = categorizer;
        this.categories = stores.categories();
        this.txns = stores.txns();
        this.overrides = stores.overrides();
    }

    /**
     * What the user has decided for a transaction, as {@link Reasons#read} reads it: {@code excludedId} is the
     * reason it is excluded for, and {@code categoryId} is never one. {@code spreadMonths} is over how many
     * months it counts (03 §3), null when it is not spread. {@link #NONE} is nothing at all.
     */
    public record Decision(Long categoryId, Long excludedId, String merchant, String note, int hiddenCount,
            Integer spreadMonths) {
        public static final Decision NONE = new Decision(null, null, null, null, 0, null);
    }

    /** One edit: when it was made and what the decision was from then on. */
    public record Version(Instant at, Decision decision) {}

    /** A new value for one field of a decision. Null or blank text clears the merchant name or the note. */
    public sealed interface Setting {
        /**
         * The category, or with null none, which hands the category back to the rules. A category of kind
         * {@code excluded} is a reason wherever it is given, so it sets that and leaves the category.
         */
        record Category(Long categoryId) implements Setting {}

        /** The reason the transaction is excluded for, a category of kind {@code excluded}; null includes it again. */
        record Excluded(Long reasonId) implements Setting {}

        record Merchant(String merchant) implements Setting {}

        record Note(String note) implements Setting {}

        /** How many copies to hide, from none to all of them (03 §6). */
        record HiddenCount(int hiddenCount) implements Setting {
            /** The refusal of a number that a transaction of {@code copies} copies cannot hide. */
            static String refusal(int copies) {
                return copies == 1 ? "This transaction has one copy: hide 0 or 1."
                        : "This transaction has " + copies + " copies: hide from 0 to " + copies + ".";
            }
        }

        /** Over how many months the transaction counts, one equal part a month (03 §3); null ends the spread. */
        record Spread(Integer months) implements Setting {
            public static final int LEAST = 2;
            public static final int MOST = 120;
            public static final String REFUSAL = "A purchase is spread over " + LEAST + " to " + MOST + " months.";

            public static boolean allowed(int months) {
                return months >= LEAST && months <= MOST;
            }
        }
    }

    /** Sets the category, or with null clears it, which hands the category back to the rules. */
    public Decision setCategory(String txnKey, Long categoryId) {
        return set(txnKey, List.of(new Setting.Category(categoryId)));
    }

    /** Excludes the transaction for the reason, or with null includes it again; its category stays. */
    public Decision setExcluded(String txnKey, Long reasonId) {
        return set(txnKey, List.of(new Setting.Excluded(reasonId)));
    }

    /** Sets the merchant name shown; null or blank clears it. */
    public Decision setMerchant(String txnKey, String merchant) {
        return set(txnKey, List.of(new Setting.Merchant(merchant)));
    }

    /** Sets the note; null or blank clears it. */
    public Decision setNote(String txnKey, String note) {
        return set(txnKey, List.of(new Setting.Note(note)));
    }

    /** Hides that many copies of the transaction, from none to all of them (03 §6). */
    public Decision setHiddenCount(String txnKey, int hiddenCount) {
        return set(txnKey, List.of(new Setting.HiddenCount(hiddenCount)));
    }

    /** Spreads the transaction over that many months, or with null ends the spread (03 §3). */
    public Decision setSpread(String txnKey, Integer months) {
        return set(txnKey, List.of(new Setting.Spread(months)));
    }

    /**
     * Sets several fields as one edit: one version under one {@code change_log} row, which names the fields
     * that changed ({@code field} for one, {@code fields} for more). A refusal of any of them changes nothing.
     */
    public Decision set(String txnKey, List<Setting> settings) {
        return db.write(sql -> {
            TxnVersion txn = decidable(sql, txnKey);
            Optional<Stored<OverrideVersion>> current = overrides.current(sql, txnKey);
            Decision before = decision(sql, current);
            Decision after = before;
            for (Setting c : settings) {
                after = apply(sql, txn, after, c);
            }
            List<Field> fields = changed(before, after);
            if (fields.isEmpty()) {
                return before;
            }
            long changeId = append(sql, changes, txnKey, current, after, fields);
            categorizer.recomputeAll(sql);
            LOG.log(System.Logger.Level.INFO, "change {0}: decision on {1}",
                    plain(changeId, fields.stream().map(Words::word).collect(Collectors.joining(", "))));
            return after;
        });
    }

    /**
     * Makes the transaction's decision exactly {@code decision}, as an applied file states it, inside the
     * caller's transaction: one version under one row of {@code log}, which names what changed.
     * An archived category is taken, since a file states what is. Writes nothing when the decision is already
     * so, and recomputes nothing: the caller does, once.
     */
    void replace(Sql sql, ChangeLog log, String txnKey, Decision decision) {
        decidable(sql, txnKey);
        Optional<Stored<OverrideVersion>> current = overrides.current(sql, txnKey);
        List<Field> fields = changed(decision(sql, current), decision);
        if (!fields.isEmpty()) {
            append(sql, log, txnKey, current, decision, fields);
        }
    }

    /** The fields in which two decisions differ, as the log names them. */
    private static List<Field> changed(Decision before, Decision after) {
        List<Field> fields = new ArrayList<>();
        if (!Objects.equals(before.categoryId(), after.categoryId())) {
            fields.add(Field.CATEGORY);
        }
        if (!Objects.equals(before.excludedId(), after.excludedId())) {
            fields.add(Field.EXCLUDED);
        }
        if (!Objects.equals(before.merchant(), after.merchant())) {
            fields.add(Field.MERCHANT);
        }
        if (!Objects.equals(before.note(), after.note())) {
            fields.add(Field.NOTE);
        }
        if (before.hiddenCount() != after.hiddenCount()) {
            fields.add(Field.HIDDEN_COUNT);
        }
        if (!Objects.equals(before.spreadMonths(), after.spreadMonths())) {
            fields.add(Field.SPREAD_MONTHS);
        }
        return fields;
    }

    /** The new version and its {@code change_log} row; returns the row's id. */
    private long append(Sql sql, ChangeLog log, String txnKey, Optional<Stored<OverrideVersion>> current,
            Decision after, List<Field> fields) {
        long changeId = log.append(sql, ChangeDetail.Decision.of(txnKey, fields));
        overrides.append(sql, new OverrideVersion(txnKey, changeId, current.map(Stored::id).orElse(null),
                after.categoryId(), after.excludedId(), after.merchant(), after.note(), after.hiddenCount(),
                after.spreadMonths()));
        return changeId;
    }

    /** The decision with one field set; {@code d} itself when that is what it already says. Refuses by throwing. */
    private Decision apply(Sql sql, TxnVersion txn, Decision d, Setting setting) {
        return switch (setting) {
            case Setting.Category c -> {
                if (Objects.equals(c.categoryId(), d.categoryId())) {
                    yield d;
                }
                if (c.categoryId() != null && usable(sql, c.categoryId()).kind() == CategoryKind.EXCLUDED) {
                    yield apply(sql, txn, d, new Setting.Excluded(c.categoryId()));
                }
                yield new Decision(c.categoryId(), d.excludedId(), d.merchant(), d.note(), d.hiddenCount(),
                        d.spreadMonths());
            }
            case Setting.Excluded e -> {
                if (Objects.equals(e.reasonId(), d.excludedId())) {
                    yield d;
                }
                if (e.reasonId() != null) {
                    Category reason = usable(sql, e.reasonId());
                    if (reason.kind() != CategoryKind.EXCLUDED) {
                        throw new DomainException("The category “" + reason.name() + "” is not of kind excluded, "
                                + "so it is no reason to exclude a transaction.");
                    }
                }
                yield new Decision(d.categoryId(), e.reasonId(), d.merchant(), d.note(), d.hiddenCount(),
                        d.spreadMonths());
            }
            case Setting.Merchant m -> new Decision(d.categoryId(), d.excludedId(), textOrNull(m.merchant()), d.note(),
                    d.hiddenCount(), d.spreadMonths());
            case Setting.Note n -> new Decision(d.categoryId(), d.excludedId(), d.merchant(), textOrNull(n.note()),
                    d.hiddenCount(), d.spreadMonths());
            case Setting.HiddenCount h -> {
                if (h.hiddenCount() < 0 || h.hiddenCount() > txn.count()) {
                    throw new DomainException(Setting.HiddenCount.refusal(txn.count()));
                }
                yield new Decision(d.categoryId(), d.excludedId(), d.merchant(), d.note(), h.hiddenCount(),
                        d.spreadMonths());
            }
            case Setting.Spread s -> {
                if (s.months() != null && !Setting.Spread.allowed(s.months())) {
                    throw new DomainException(Setting.Spread.REFUSAL);
                }
                yield new Decision(d.categoryId(), d.excludedId(), d.merchant(), d.note(), d.hiddenCount(),
                        s.months());
            }
        };
    }

    /** A category a decision may newly name: one that is there and not archived. */
    private Category usable(Sql sql, long categoryId) {
        Category category = categories.required(sql, categoryId);
        if (category.archived()) {
            throw new DomainException("The category “" + category.name() + "” is archived. Bring it back to use it.");
        }
        return category;
    }

    /** The decision in force, {@link Decision#NONE} when there is none; also for a transaction no longer current. */
    public Decision current(String txnKey) {
        return db.read(sql -> decision(sql, overrides.current(sql, txnKey)));
    }

    /** Every edit, oldest first. */
    public List<Version> history(String txnKey) {
        return db.read(sql -> {
            Reasons reasons = categorizer.reasons(sql);
            return overrides.history(sql, txnKey).stream()
                    .map(o -> new Version(changes.byId(sql, o.value().changeId()).orElseThrow().at(),
                            decision(reasons, o.value())))
                    .toList();
        });
    }

    /** Refuses, as every edit does, a transaction that takes no decision: one not in the ledger now, or pending. */
    public void requireDecidable(String txnKey) {
        db.read(sql -> decidable(sql, txnKey));
    }

    private TxnVersion decidable(Sql sql, String txnKey) {
        TxnVersion txn = txns.currentByKey(sql, txnKey).map(Stored::value)
                .orElseThrow(() -> new DomainException("This transaction is not in the ledger."));
        if (txn.status() == Status.PENDING) {
            throw new DomainException("This transaction has not posted yet. A pending transaction is replaced "
                    + "by a new one when it posts, so it cannot keep a decision.");
        }
        return txn;
    }

    /** The decision in force as it is read, {@link Decision#NONE} for none. */
    private Decision decision(Sql sql, Optional<Stored<OverrideVersion>> current) {
        return current.map(o -> decision(categorizer.reasons(sql), o.value())).orElse(Decision.NONE);
    }

    /** A version as it is read: one from before the reason had its own field gave it as the category. */
    static Decision decision(Reasons reasons, OverrideVersion o) {
        Manual read = reasons.read(o.categoryId(), o.excludedId(), o.merchant());
        return new Decision(read.categoryId(), read.excludedId(), o.merchant(), o.note(), o.hiddenCount(),
                o.spreadMonths());
    }

    private static String textOrNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
