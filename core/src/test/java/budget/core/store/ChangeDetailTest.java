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

import static org.junit.jupiter.api.Assertions.assertEquals;

import budget.core.budget.BudgetRow;
import budget.core.budget.Keeps;
import budget.core.budget.PlanTotal;
import budget.core.classify.Category;
import budget.core.classify.CategoryKind;
import budget.core.classify.CategorySpec;
import budget.core.classify.Condition.TextMatch;
import budget.core.classify.Condition.TextOp;
import budget.core.classify.Field;
import budget.core.classify.Rule;
import budget.core.classify.RuleSpec;
import budget.core.model.AccountType;
import budget.core.model.ChangeKind;
import budget.core.store.ChangeDetail.AccountEdit;
import budget.core.store.ChangeDetail.Apply;
import budget.core.store.ChangeDetail.Assign;
import budget.core.store.ChangeDetail.BudgetEdit;
import budget.core.store.ChangeDetail.CategoryEdit;
import budget.core.store.ChangeDetail.Counts;
import budget.core.store.ChangeDetail.Decision;
import budget.core.store.ChangeDetail.Import;
import budget.core.store.ChangeDetail.Ledger;
import budget.core.store.ChangeDetail.Reparse;
import budget.core.store.ChangeDetail.RuleEdit;
import budget.core.store.ChangeDetail.Withdraw;
import java.time.Instant;
import java.time.YearMonth;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** The JSON of every kind of {@code change_log} row, as it has been written since each kind was first written. */
class ChangeDetailTest {
    private static final Category PETS = new Category(4, new CategorySpec("Pets", "Home", CategoryKind.EXPENSE, 3),
            false);
    private static final Category VETS = new Category(4, new CategorySpec("Vets", "Home", CategoryKind.EXCLUDED, 5),
            true);
    private static final Rule KETTLE = new Rule(7, 2, true,
            new RuleSpec(List.of(new TextMatch(Field.DESCRIPTION, TextOp.CONTAINS, "KETTLE")), 4L, "Kettle", null),
            Instant.parse("2026-03-01T10:00:00Z"));
    private static final BudgetRow MARCH = new BudgetRow(4, YearMonth.of(2026, 3), 12_500L, Keeps.ALWAYS);
    private static final PlanTotal TOTAL = new PlanTotal(YearMonth.of(2026, 3), 600_000);
    private static final Account CARD = new Account("citi", "Citi", AccountType.CREDIT_CARD, "citi-card-csv", true, 1);

    private static final String PETS_ROW = "{\"id\":4,\"name\":\"Pets\",\"grp\":\"Home\",\"kind\":\"expense\","
            + "\"archived\":0,\"sort_order\":3}";
    private static final String KETTLE_ROW = "{\"id\":7,\"position\":2,\"enabled\":1,\"conditions_json\":"
            + "\"{\\\"all\\\":[{\\\"field\\\":\\\"description\\\",\\\"op\\\":\\\"contains\\\","
            + "\\\"value\\\":\\\"KETTLE\\\"}]}\","
            + "\"category_id\":4,\"merchant_name\":\"Kettle\",\"note\":null,\"created_at\":\"2026-03-01T10:00:00Z\"}";
    private static final String MARCH_ROW = "{\"category_id\":4,\"start_month\":\"2026-03\",\"amount_cents\":12500,"
            + "\"keeps\":\"always\"}";
    private static final String TOTAL_ROW = "{\"category_id\":null,\"start_month\":\"2026-03\",\"amount_cents\":600000,"
            + "\"keeps\":null}";
    private static final String OFFERED = "{\"offered_name\":\"may.csv\",\"channel\":\"upload\"";

    /** Every kind of row and every form it takes, each with the JSON it is. */
    private static Map<String, ChangeDetail> forms() {
        Import offered = Import.offered("may.csv", Channel.UPLOAD);
        Map<String, Integer> formats = new LinkedHashMap<>();
        formats.put("citi-card-csv", 3);
        formats.put("apple-card-csv", 1);
        Map<String, ChangeDetail> forms = new LinkedHashMap<>();
        forms.put(OFFERED + "}", offered);
        forms.put(OFFERED + ",\"duplicate\":true}", offered.asDuplicate());
        forms.put(OFFERED + ",\"resumed\":true}", offered.asResumed());
        forms.put(OFFERED + ",\"restored\":true}", offered.asRestored());
        forms.put("{\"account_id\":\"citi\"}", new Assign("citi"));
        forms.put("{}", new Withdraw());
        forms.put("{\"snapshot\":\"backups/a.sqlite3\",\"formats\":{\"citi-card-csv\":3,\"apple-card-csv\":1},"
                + "\"files\":9,\"files_changed\":2,\"versions\":{\"add\":1,\"change\":4,\"remove\":0},"
                + "\"ledger\":{\"before\":50,\"after\":51,\"disappeared\":2,\"orphans\":1}}",
                new Reparse("backups/a.sqlite3", formats, 9, 2, new Counts(1, 4, 0), new Ledger(50, 51, 2, 1)));
        forms.put("{\"txn_key\":\"citi|posted|k1\",\"field\":\"hidden_count\"}",
                Decision.of("citi|posted|k1", List.of(Decision.Field.HIDDEN_COUNT)));
        forms.put("{\"txn_key\":\"citi|posted|k1\",\"field\":\"excluded\"}",
                Decision.of("citi|posted|k1", List.of(Decision.Field.EXCLUDED)));
        forms.put("{\"txn_key\":\"citi|posted|k1\",\"field\":\"spread_months\"}",
                Decision.of("citi|posted|k1", List.of(Decision.Field.SPREAD_MONTHS)));
        forms.put("{\"txn_key\":\"citi|posted|k1\",\"fields\":[\"category\",\"excluded\",\"merchant\",\"note\"]}",
                Decision.of("citi|posted|k1", List.of(Decision.Field.CATEGORY, Decision.Field.EXCLUDED,
                        Decision.Field.MERCHANT, Decision.Field.NOTE)));
        forms.put("{\"before\":null,\"after\":" + PETS_ROW + "}", CategoryEdit.of(null, PETS));
        forms.put("{\"before\":" + PETS_ROW + ",\"after\":{\"id\":4,\"name\":\"Vets\",\"grp\":\"Home\","
                + "\"kind\":\"excluded\",\"archived\":1,\"sort_order\":5}}", CategoryEdit.of(PETS, VETS));
        forms.put("{\"before\":null,\"after\":" + KETTLE_ROW + "}", RuleEdit.of(null, KETTLE));
        forms.put("{\"before\":" + KETTLE_ROW + ",\"after\":null}", RuleEdit.of(KETTLE, null));
        forms.put("{\"before\":null,\"after\":" + MARCH_ROW + "}", BudgetEdit.of(null, MARCH));
        forms.put("{\"before\":" + MARCH_ROW + ",\"after\":{\"category_id\":4,\"start_month\":\"2026-06\","
                + "\"amount_cents\":null,\"keeps\":\"month\"}}",
                BudgetEdit.of(MARCH, BudgetRow.end(4, YearMonth.of(2026, 6))));
        forms.put("{\"before\":" + MARCH_ROW + ",\"after\":null}", BudgetEdit.of(MARCH, null));
        forms.put("{\"before\":" + MARCH_ROW + ",\"after\":" + MARCH_ROW.replace("always", "year")
                + "}", BudgetEdit.of(MARCH, new BudgetRow(4, YearMonth.of(2026, 3), 12_500L, Keeps.YEAR)));
        forms.put("{\"before\":null,\"after\":" + TOTAL_ROW + "}", BudgetEdit.of(null, TOTAL));
        forms.put("{\"before\":" + TOTAL_ROW + ",\"after\":null}", BudgetEdit.of(TOTAL, null));
        forms.put("{\"before\":null,\"after\":{\"id\":\"citi\",\"name\":\"Citi\",\"type\":\"credit_card\","
                + "\"format_id\":\"citi-card-csv\",\"active\":1,\"sort_order\":1}}", AccountEdit.of(null, CARD));
        forms.put("{\"sha256\":\"abc\",\"file\":\"applied/abc.yaml\","
                + "\"categories\":{\"add\":1,\"change\":2,\"remove\":3},"
                + "\"rules\":{\"add\":4,\"change\":5,\"remove\":6},\"budgets\":{\"add\":7,\"change\":8,\"remove\":9},"
                + "\"decisions\":{\"add\":10,\"change\":11,\"remove\":12},\"skipped\":13,\"transactions_changed\":14}",
                new Apply("abc", "applied/abc.yaml", new Counts(1, 2, 3), new Counts(4, 5, 6), new Counts(7, 8, 9),
                        new Counts(10, 11, 12), 13, 14));
        return forms;
    }

    private static ChangeEntry row(ChangeKind kind, String detailJson) {
        return new ChangeEntry(1, Store.NOW, kind, null, detailJson);
    }

    @Test
    void everyKindOfRowIsWrittenAsItsJsonAndReadBackFromIt() {
        Map<String, ChangeDetail> forms = forms();
        forms.forEach((json, detail) -> {
            assertEquals(json, Json.write(detail));
            ChangeEntry row = row(detail.kind(), json);
            assertEquals(detail, row.detail(), json);
            assertEquals(-1, row.parent(), json);
        });
        assertEquals(EnumSet.allOf(ChangeKind.class),
                forms.values().stream().map(ChangeDetail::kind).collect(Collectors.toSet()));
    }

    @Test
    void aPartIsReadAsTheRowItWouldBeByItselfAndNamesItsParent() {
        forms().forEach((json, detail) -> {
            String sep = json.equals("{}") ? "" : ",";
            ChangeEntry part = row(detail.kind(), json.substring(0, json.length() - 1) + sep + "\"parent\":12}");
            assertEquals(detail, part.detail(), json);
            assertEquals(12, part.parent(), json);
        });
    }

    @Test
    void aRowThatSaysLessOrMoreThanItsKindHoldsIsReadForWhatItSays() {
        // A row without some of its kind's names, as a build that adds one will find the rows before it.
        ChangeEntry apply = row(ChangeKind.APPLY, "{\"sha256\":\"abc\",\"skipped\":2,\"transactions_changed\":5}");
        assertEquals(new Apply("abc", null, null, null, null, null, 2, 5), apply.detail());
        // And a row with a name this build does not know, as an import's that was given an account once.
        ChangeEntry more = row(ChangeKind.ASSIGN, "{\"account_id\":\"citi\",\"by\":\"hand\"}");
        assertEquals(new Assign("citi"), more.detail());
        ChangeEntry given = row(ChangeKind.IMPORT, OFFERED + ",\"account_id\":\"citi\"}");
        assertEquals(Import.offered("may.csv", Channel.UPLOAD), given.detail());
    }
}
