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

import static budget.core.Refusals.refusal;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import budget.core.classify.Condition;
import budget.core.classify.Condition.RegexMatch;
import budget.core.classify.Condition.TextMatch;
import budget.core.classify.Condition.TextOp;
import budget.core.classify.Field;
import budget.core.classify.Rule;
import budget.core.classify.RuleSpec;
import budget.core.model.ChangeKind;
import budget.core.model.DomainException;
import java.util.List;
import java.util.function.Function;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RulesTest extends WithStore {
    @BeforeEach
    void aCategory() {
        s.write(sql -> sql.update("INSERT INTO category (id, name, kind) VALUES (1, 'Dining Out', 'expense')"));
    }

    static RuleSpec spec(String contains) {
        return new RuleSpec(List.of(new TextMatch(Field.DESCRIPTION, TextOp.CONTAINS, contains)), 1L, null, null);
    }

    /** Adds rules a, b, c ... in that order, so the last one added is at position 1. */
    private void add(String... names) {
        for (String n : names) {
            s.write(sql -> s.rules.insert(sql, spec(n)));
        }
    }

    /** The rules in position order, each as the text its one condition looks for. */
    private List<String> order() {
        List<Rule> all = s.read(s.rules::all);
        assertEquals(IntStream.rangeClosed(1, all.size()).boxed().toList(), all.stream().map(Rule::position).toList(),
                "positions are 1 to n");
        return all.stream().map(r -> ((TextMatch) r.spec().conditions().getFirst()).value()).toList();
    }

    @Test
    void aNewRuleCanTakeAnyPositionUpToOnePastTheLast() {
        add("a", "b");
        assertEquals(2, s.write(sql -> s.rules.insert(sql, spec("c"), 2)).position());
        assertEquals(4, s.write(sql -> s.rules.insert(sql, spec("d"), 4)).position());
        assertEquals(List.of("b", "c", "a", "d"), order());
        for (int position : List.of(0, 6)) {
            assertEquals("A new rule's position is from 1 to 5.", assertThrows(DomainException.class,
                    () -> s.write(sql -> s.rules.insert(sql, spec("e"), position))).getMessage());
        }
    }

    @Test
    void aNewRuleLandsAtPositionOneEnabled() {
        add("a", "b", "c");
        assertEquals(List.of("c", "b", "a"), order());
        Rule newest = s.read(sql -> s.rules.byId(sql, 3)).orElseThrow();
        assertEquals(new Rule(3, 1, true, spec("c"), Store.NOW), newest);
    }

    @Test
    void aRuleKeepsEverythingItSays() {
        List<Condition> conditions = List.of(new TextMatch(Field.ACCOUNT, TextOp.EQUALS, "citi-card"),
                new RegexMatch(Field.MERCHANT, "^willow\\s"));
        RuleSpec full = new RuleSpec(conditions, 1L, "Willow Kettle", "the café on the corner");
        RuleSpec merchantOnly = new RuleSpec(conditions, null, "Willow Kettle", null);
        assertEquals(full, s.write(sql -> s.rules.insert(sql, full)).spec());
        assertEquals(merchantOnly, s.write(sql -> s.rules.update(sql, 1, merchantOnly)).spec());
        assertEquals(merchantOnly, s.read(s.rules::all).getFirst().spec());
    }

    @Test
    void movingToFirstLastAndMiddleKeepsPositionsDense() {
        add("e", "d", "c", "b", "a");
        assertEquals(List.of("a", "b", "c", "d", "e"), order());
        long d = 2;
        assertEquals(1, s.write(sql -> s.rules.move(sql, d, 1)).position());
        assertEquals(List.of("d", "a", "b", "c", "e"), order());
        s.write(sql -> s.rules.move(sql, d, 5));
        assertEquals(List.of("a", "b", "c", "e", "d"), order());
        s.write(sql -> s.rules.move(sql, d, 3));
        assertEquals(List.of("a", "b", "d", "c", "e"), order());
        s.write(sql -> s.rules.move(sql, d, 4));
        assertEquals(List.of("a", "b", "c", "d", "e"), order());
    }

    @Test
    void aPositionOutsideTheListIsRefused() {
        add("b", "a");
        for (int position : List.of(0, 3, -1)) {
            assertEquals("A rule's position is from 1 to 2.",
                    refusal(() -> s.write(sql -> s.rules.move(sql, 1, position))));
        }
        assertEquals(List.of("a", "b"), order());
    }

    @Test
    void deletingClosesTheGap() {
        add("d", "c", "b", "a");
        s.write(sql -> {
            s.rules.delete(sql, 3);
            return null;
        });
        assertEquals(List.of("a", "c", "d"), order());
        s.write(sql -> {
            s.rules.delete(sql, 4);
            return null;
        });
        assertEquals(List.of("c", "d"), order());
        s.write(sql -> {
            s.rules.delete(sql, 1);
            return null;
        });
        assertEquals(List.of("c"), order());
        add("z");
        assertEquals(List.of("z", "c"), order());
    }

    @Test
    void eachChangeLogsItsRuleBeforeAndAfter() {
        add("b", "a");
        s.write(sql -> s.rules.update(sql, 1, spec("B")));
        s.write(sql -> s.rules.setEnabled(sql, 1, false));
        s.write(sql -> s.rules.move(sql, 1, 1));
        s.write(sql -> {
            s.rules.delete(sql, 1);
            return null;
        });

        List<ChangeEntry> log = s.log();
        assertEquals(6, log.size());
        log.forEach(e -> assertEquals(ChangeKind.RULE, e.kind()));
        String row = "{\"id\":1,\"position\":%d,\"enabled\":%d,\"conditions_json\":\"{\\\"all\\\":[{\\\"field\\\":"
                + "\\\"description\\\",\\\"op\\\":\\\"contains\\\",\\\"value\\\":\\\"%s\\\"}]}\",\"category_id\":1,"
                + "\"merchant_name\":null,\"note\":null,\"created_at\":\"2026-12-07T15:30:00Z\"}";
        assertEquals("{\"before\":null,\"after\":" + row.formatted(1, 1, "b") + "}", log.get(0).detailJson());
        assertEquals("{\"before\":" + row.formatted(2, 1, "b") + ",\"after\":" + row.formatted(2, 1, "B") + "}",
                log.get(2).detailJson());
        assertEquals("{\"before\":" + row.formatted(2, 1, "B") + ",\"after\":" + row.formatted(2, 0, "B") + "}",
                log.get(3).detailJson());
        assertEquals("{\"before\":" + row.formatted(2, 0, "B") + ",\"after\":" + row.formatted(1, 0, "B") + "}",
                log.get(4).detailJson());
        assertEquals("{\"before\":" + row.formatted(1, 0, "B") + ",\"after\":null}", log.get(5).detailJson());
    }

    @Test
    void aChangeThatChangesNothingWritesNothing() {
        add("b", "a");
        s.write(sql -> s.rules.update(sql, 1, spec("b")));
        s.write(sql -> s.rules.setEnabled(sql, 1, true));
        s.write(sql -> s.rules.move(sql, 1, 2));
        assertEquals(2, s.log().size());
    }

    @Test
    void aRuleThatDoesNotExistIsRefused() {
        for (Function<Sql, Object> change : List.<Function<Sql, Object>>of(
                sql -> s.rules.update(sql, 7, spec("x")), sql -> s.rules.move(sql, 7, 1),
                sql -> s.rules.setEnabled(sql, 7, false), sql -> {
                    s.rules.delete(sql, 7);
                    return null;
                })) {
            assertEquals("There is no rule 7.", refusal(() -> s.write(change)));
        }
        assertEquals(0, s.log().size());
    }
}
