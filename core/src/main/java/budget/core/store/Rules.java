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

import budget.core.classify.ConditionsJson;
import budget.core.classify.Rule;
import budget.core.classify.RuleSpec;
import budget.core.model.DomainException;
import java.util.List;
import java.util.Optional;

/**
 * {@code rule}: edited in place. Positions are always 1 to n without a gap: a new rule takes position 1 and
 * pushes the rest down, a move or a delete closes up behind it. Each operation that actually changes its rule
 * gets one {@code change_log} row of kind {@code rule} with that rule's row before and after ({@code before}
 * null for an insert, {@code after} null for a delete); the shift of the other rules follows from it and is not
 * logged row by row.
 */
public final class Rules {
    private static final String SELECT =
            "SELECT id, position, enabled, conditions_json, category_id, merchant_name, note, created_at FROM rule";

    private final ChangeLog changeLog;

    public Rules(ChangeLog changeLog) {
        this.changeLog = changeLog;
    }

    /** In position order: the order they are tested in. */
    public List<Rule> all(Sql sql) {
        return sql.query(SELECT + " ORDER BY position", Rules::map);
    }

    public Optional<Rule> byId(Sql sql, long id) {
        return sql.one(SELECT + " WHERE id = ?", Rules::map, id);
    }

    /** The new rule is enabled and tested first (03 §2.1). */
    public Rule insert(Sql sql, RuleSpec spec) {
        return insert(sql, spec, 1);
    }

    /**
     * The new rule is enabled and takes {@code position}, from 1 to one more than the number of rules; the
     * rule that had it and those after it are tested one later.
     */
    public Rule insert(Sql sql, RuleSpec spec, int position) {
        long count = sql.one("SELECT COUNT(*) AS n FROM rule", r -> r.lng("n")).orElseThrow();
        if (position < 1 || position > count + 1) {
            throw new DomainException("A new rule's position is from 1 to " + (count + 1) + ".");
        }
        String createdAt = changeLog.now().toString();
        sql.update("UPDATE rule SET position = position + 1 WHERE position >= ?", position);
        long id = sql.insert("INSERT INTO rule (position, enabled, conditions_json, category_id, merchant_name, "
                        + "note, created_at) VALUES (?, 1, ?, ?, ?, ?, ?)", position,
                ConditionsJson.write(spec.conditions()), spec.categoryId(), spec.merchantName(), spec.note(),
                createdAt);
        Rule added = required(sql, id);
        log(sql, null, added);
        return added;
    }

    /** Writes and logs nothing when {@code spec} is what the rule already says. */
    public Rule update(Sql sql, long id, RuleSpec spec) {
        Rule before = required(sql, id);
        if (spec.equals(before.spec())) {
            return before;
        }
        sql.update("UPDATE rule SET conditions_json = ?, category_id = ?, merchant_name = ?, note = ? WHERE id = ?",
                ConditionsJson.write(spec.conditions()), spec.categoryId(), spec.merchantName(), spec.note(), id);
        return logged(sql, before);
    }

    /** Puts the rule at {@code position}, 1 to the number of rules, and shifts those in between by one. */
    public Rule move(Sql sql, long id, int position) {
        Rule before = required(sql, id);
        long count = sql.one("SELECT COUNT(*) AS n FROM rule", r -> r.lng("n")).orElseThrow();
        if (position < 1 || position > count) {
            throw new DomainException("A rule's position is from 1 to " + count + ".");
        }
        int from = before.position();
        if (position == from) {
            return before;
        }
        if (position < from) {
            sql.update("UPDATE rule SET position = position + 1 WHERE position >= ? AND position < ?", position, from);
        } else {
            sql.update("UPDATE rule SET position = position - 1 WHERE position > ? AND position <= ?", from, position);
        }
        sql.update("UPDATE rule SET position = ? WHERE id = ?", position, id);
        return logged(sql, before);
    }

    /** Writes and logs nothing when the rule is already so. */
    public Rule setEnabled(Sql sql, long id, boolean enabled) {
        Rule before = required(sql, id);
        if (before.enabled() == enabled) {
            return before;
        }
        sql.update("UPDATE rule SET enabled = ? WHERE id = ?", enabled, id);
        return logged(sql, before);
    }

    public void delete(Sql sql, long id) {
        Rule before = required(sql, id);
        sql.update("DELETE FROM rule WHERE id = ?", id);
        sql.update("UPDATE rule SET position = position - 1 WHERE position > ?", before.position());
        log(sql, before, null);
    }

    private Rule required(Sql sql, long id) {
        return byId(sql, id).orElseThrow(() -> new DomainException("There is no rule " + id + "."));
    }

    private Rule logged(Sql sql, Rule before) {
        Rule after = required(sql, before.id());
        log(sql, before, after);
        return after;
    }

    private void log(Sql sql, Rule before, Rule after) {
        changeLog.append(sql, ChangeDetail.RuleEdit.of(before, after));
    }

    private static Rule map(Row r) {
        return new Rule(r.lng("id"), r.integer("position"), r.lng("enabled") != 0,
                new RuleSpec(ConditionsJson.read(r.str("conditions_json")), r.lngOrNull("category_id"),
                        r.str("merchant_name"), r.str("note")),
                r.instant("created_at"));
    }
}
