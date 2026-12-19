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

import budget.core.budget.BudgetRow;
import budget.core.budget.PlanTotal;
import budget.core.classify.Category;
import budget.core.classify.ConditionsJson;
import budget.core.classify.Rule;
import budget.core.model.ChangeKind;
import budget.core.model.Words;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.PropertyNamingStrategies.SnakeCaseStrategy;
import tools.jackson.databind.annotation.JsonNaming;

/**
 * What a {@code change_log} row says in its {@code detail_json}, for each kind of row (04 §3). A record here
 * is the JSON: its components in their order, each under its name in snake case, and a null written as null
 * unless the component is marked as left out. Whatever writes a row or reads one does it through its record,
 * so no name of the format is spelled anywhere else.
 *
 * <p>Reading takes a name a row does not have as null or 0 and passes over names it does not know, among them
 * the {@code parent} of a part ({@link ChangeLog#under}): a later build may add a name to a kind.
 */
public sealed interface ChangeDetail {

    /** The kind of row this is the detail of. */
    default ChangeKind kind() {
        for (ChangeKind kind : ChangeKind.values()) {
            if (of(kind) == getClass()) {
                return kind;
            }
        }
        throw new IllegalStateException("no kind of change holds a " + getClass().getSimpleName());
    }

    static ChangeDetail read(ChangeKind kind, String detailJson) {
        return Json.read(detailJson, of(kind));
    }

    /** What a row of the kind holds in its detail. */
    private static Class<? extends ChangeDetail> of(ChangeKind kind) {
        return switch (kind) {
            case IMPORT -> Import.class;
            case ASSIGN -> Assign.class;
            case WITHDRAW -> Withdraw.class;
            case REPARSE -> Reparse.class;
            case DECISION -> Decision.class;
            case CATEGORY -> CategoryEdit.class;
            case RULE -> RuleEdit.class;
            case BUDGET -> BudgetEdit.class;
            case ACCOUNT -> AccountEdit.class;
            case APPLY -> Apply.class;
        };
    }

    /**
     * An attempt to import the file the row names: the name and the channel it was offered under. At most
     * one of the three outcomes is set, and written: the file was
     * {@code duplicate} of one already settled, {@code resumed} an attempt that had left no state, or
     * {@code restored} a withdrawn file.
     */
    @JsonNaming(SnakeCaseStrategy.class)
    record Import(
            String offeredName,
            String channel,
            @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean duplicate,
            @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean resumed,
            @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean restored) implements ChangeDetail {

        /** An attempt whose outcome is not known yet, or is none of the three. */
        public static Import offered(String offeredName, Channel channel) {
            return new Import(offeredName, Text.of(channel), false, false, false);
        }

        public Import asDuplicate() {
            return new Import(offeredName, channel, true, false, false);
        }

        public Import asResumed() {
            return new Import(offeredName, channel, false, true, false);
        }

        public Import asRestored() {
            return new Import(offeredName, channel, false, false, true);
        }
    }

    /** The file the row names was given to an account. */
    @JsonNaming(SnakeCaseStrategy.class)
    record Assign(String accountId) implements ChangeDetail {}

    /** The file the row names was withdrawn. */
    record Withdraw() implements ChangeDetail {}

    /**
     * Every accepted file read again: the snapshot taken first, the parser version of every registered
     * format in the registry's order, and counts of the files, of the versions the ledger got and of the
     * ledger before and after.
     */
    @JsonNaming(SnakeCaseStrategy.class)
    record Reparse(String snapshot, Map<String, Integer> formats, int files, int filesChanged, Counts versions,
            Ledger ledger) implements ChangeDetail {}

    /**
     * An edit of the decision on one transaction: what it set, as {@code field} when that is one thing and
     * as {@code fields} when it is more. The values are in the version of the decision written under the row.
     */
    @JsonNaming(SnakeCaseStrategy.class)
    record Decision(
            String txnKey,
            @JsonInclude(JsonInclude.Include.NON_NULL) String field,
            @JsonInclude(JsonInclude.Include.NON_NULL) List<String> fields) implements ChangeDetail {

        /** What of a decision an edit can set; the row has its name in lower case. */
        public enum Field { CATEGORY, EXCLUDED, MERCHANT, NOTE, HIDDEN_COUNT, SPREAD_MONTHS }

        /** {@code set} holds at least one field. */
        public static Decision of(String txnKey, List<Field> set) {
            List<String> words = set.stream().map(Words::word).toList();
            return words.size() == 1 ? new Decision(txnKey, words.getFirst(), null)
                    : new Decision(txnKey, null, words);
        }
    }

    /**
     * An edit of a {@code category} row (04 §3): the row before and after, with its columns in the table's
     * order and as the table holds them. {@code before} is null for a row that was not there.
     */
    record CategoryEdit(Row before, Row after) implements ChangeDetail {
        @JsonNaming(SnakeCaseStrategy.class)
        public record Row(long id, String name, String grp, String kind, int archived, int sortOrder) {
            static Row of(Category c) {
                return c == null ? null
                        : new Row(c.id(), c.name(), c.group(), Text.of(c.kind()), c.archived() ? 1 : 0, c.sortOrder());
            }
        }

        static CategoryEdit of(Category before, Category after) {
            return new CategoryEdit(Row.of(before), Row.of(after));
        }
    }

    /** An edit of a {@code rule} row, as {@link CategoryEdit}; {@code after} is null for a rule deleted. */
    record RuleEdit(Row before, Row after) implements ChangeDetail {
        @JsonNaming(SnakeCaseStrategy.class)
        public record Row(long id, int position, int enabled, String conditionsJson, Long categoryId,
                String merchantName, String note, String createdAt) {
            static Row of(Rule r) {
                return r == null ? null : new Row(r.id(), r.position(), r.enabled() ? 1 : 0,
                        ConditionsJson.write(r.spec().conditions()), r.spec().categoryId(), r.spec().merchantName(),
                        r.spec().note(), r.createdAt().toString());
            }
        }

        static RuleEdit of(Rule before, Rule after) {
            return new RuleEdit(Row.of(before), Row.of(after));
        }
    }

    /**
     * An edit of a {@code budget} row, as {@link CategoryEdit}; {@code after} is null for a row removed. A row
     * without a category is one of {@code plan_total} (03 §4.2), which has no {@code keeps}.
     */
    record BudgetEdit(Row before, Row after) implements ChangeDetail {
        @JsonNaming(SnakeCaseStrategy.class)
        public record Row(Long categoryId, String startMonth, Long amountCents, String keeps) {
            static Row of(BudgetRow b) {
                return b == null ? null
                        : new Row(b.categoryId(), Text.of(b.startMonth()), b.amountCents(), Text.of(b.keeps()));
            }

            static Row of(PlanTotal t) {
                return t == null ? null : new Row(null, Text.of(t.startMonth()), t.amountCents(), null);
            }
        }

        static BudgetEdit of(BudgetRow before, BudgetRow after) {
            return new BudgetEdit(Row.of(before), Row.of(after));
        }

        static BudgetEdit of(PlanTotal before, PlanTotal after) {
            return new BudgetEdit(Row.of(before), Row.of(after));
        }
    }

    /** An edit of an {@code account} row, as {@link CategoryEdit}. */
    record AccountEdit(Row before, Row after) implements ChangeDetail {
        @JsonNaming(SnakeCaseStrategy.class)
        public record Row(String id, String name, String type, String formatId, int active, int sortOrder) {
            static Row of(Account a) {
                return a == null ? null
                        : new Row(a.id(), a.name(), Text.of(a.type()), a.formatId(), a.active() ? 1 : 0, a.sortOrder());
            }
        }

        static AccountEdit of(Account before, Account after) {
            return new AccountEdit(Row.of(before), Row.of(after));
        }
    }

    /**
     * An authored file applied (04 §4): its hash, where its bytes are kept, and counts. The changes it made
     * are the rows that follow as its parts.
     */
    @JsonNaming(SnakeCaseStrategy.class)
    record Apply(String sha256, String file, Counts categories, Counts rules, Counts budgets, Counts decisions,
            int skipped, int transactionsChanged) implements ChangeDetail {}

    /** How many things were added, changed and removed. */
    record Counts(int add, int change, int remove) {}

    /**
     * How many transactions the ledger held before and after, how many of those before are in it no more,
     * and how many of these carry a decision.
     */
    record Ledger(int before, int after, int disappeared, int orphans) {}
}
