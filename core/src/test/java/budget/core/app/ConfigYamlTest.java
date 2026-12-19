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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.app.ConfigDocument.BudgetEntry;
import budget.core.app.ConfigDocument.CategoryEntry;
import budget.core.app.ConfigDocument.DecisionEntry;
import budget.core.app.ConfigDocument.RuleEntry;
import budget.core.app.ConfigYaml.Problem;
import budget.core.app.ConfigYaml.Read;
import budget.core.budget.Keeps;
import budget.core.budget.PlanTotal;
import budget.core.classify.CategoryKind;
import budget.core.classify.CategorySpec;
import budget.core.classify.Condition;
import budget.core.classify.Condition.RegexMatch;
import budget.core.classify.Field;
import budget.core.store.Account;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class ConfigYamlTest {
    private static final LocalDateTime GENERATED = LocalDateTime.of(2026, 12, 8, 3, 0);
    private static final String KEY = "tabcdefghijklmnopqrstuvwx";
    private static final String OTHER_KEY = "t234567abcdefghijklmnopqr";

    /** A small valid file; each validation case changes one line of it or adds one. */
    private static final String VALID = """
            version: 1
            categories:
              - {name: "Groceries", group: "Food", kind: "expense", order: 1, archived: false}
              - {name: "Account Transfers", group: "Transfers", kind: "transfer", order: 1, archived: false}
            rules:
              - conditions:
                  - {field: "description", op: "contains", value: "WILLOW KETTLE"}
                  - {field: "account", op: "equals", value: "citi-card"}
                category: "Groceries"
                enabled: true
            plan:
              - {from: "2026-01", total: "3000.00"}
            budgets:
              - {category: "Groceries", start: "2026-01", amount: "400.00", keeps: "always"}
            decisions:
              - key: "tabcdefghijklmnopqrstuvwx"
                category: "Groceries"
                hidden: 1
            """;

    private static ConfigDocument everything() {
        return new ConfigDocument(
                List.of(new CategoryEntry(new CategorySpec("Groceries", "Food", CategoryKind.EXPENSE, 1), false),
                        new CategoryEntry(new CategorySpec("Say \"cheese\" \\ and: more # things", "", CategoryKind.EXCLUDED,
                                -3), true),
                        new CategoryEntry(new CategorySpec("Café – Æther 💶", "Größe", CategoryKind.TRANSFER, 0), false),
                        new CategoryEntry(new CategorySpec("null", "true", CategoryKind.EXPENSE, 12), false)),
                List.of(new RuleEntry(List.of(Condition.text(Field.DESCRIPTION, "contains", "WILLOW KETTLE"),
                                Condition.text(Field.ACCOUNT, "equals", "citi-card")),
                                "Groceries", "Willow Kettle", "A note\nof two lines\tand a tab", true),
                        new RuleEntry(List.of(new RegexMatch(Field.MERCHANT, "^a\\s+b\\b[\"']{2}$"),
                                Condition.text(Field.DESCRIPTION, "ends_with", "-12345")), null, "1234", null, false),
                        new RuleEntry(List.of(Condition.text(Field.MERCHANT, "starts_with", " leading and trailing ")),
                                "null", null, null, true)),
                List.of(new PlanTotal(YearMonth.of(2026, 1), 300000L), new PlanTotal(YearMonth.of(2026, 9), 0L),
                        new PlanTotal(YearMonth.of(2027, 1), 312345L)),
                List.of(new BudgetEntry("Groceries", YearMonth.of(2026, 1), 40000L, Keeps.ALWAYS),
                        new BudgetEntry("Groceries", YearMonth.of(2026, 6), null, Keeps.MONTH),
                        new BudgetEntry("Groceries", YearMonth.of(2026, 9), 5L, Keeps.MONTH),
                        new BudgetEntry("null", YearMonth.of(2026, 9), 6L, Keeps.YEAR)),
                List.of(new DecisionEntry(KEY, "Groceries", "Say \"cheese\" \\ and: more # things", "Corner Shop",
                                "birthday", 2, null),
                        new DecisionEntry(OTHER_KEY, null, null, null,
                                "a note \u0001\u2028\ufeff with what does not print", 0, null)));
    }

    @Test
    void whatIsWrittenIsReadBackTheSameAndWrittenTheSameAgain() {
        ConfigDocument doc = everything();
        String text = ConfigYaml.write(doc, GENERATED);
        ConfigDocument read = assertInstanceOf(Read.Valid.class, ConfigYaml.read(text)).document();
        assertEquals(doc.categories(), read.categories());
        assertEquals(doc.rules(), read.rules());
        assertEquals(doc.plan(), read.plan());
        assertEquals(doc.budgets(), read.budgets());
        assertEquals(doc.decisions(), read.decisions());
        assertEquals(text, ConfigYaml.write(read, GENERATED));
    }

    @Test
    void theFileIsLaidOutOneRowToALineWithItsHeader() {
        String text = ConfigYaml.write(new ConfigDocument(
                List.of(new CategoryEntry(new CategorySpec("Groceries", "Food", CategoryKind.EXPENSE, 1), false)),
                List.of(new RuleEntry(List.of(Condition.text(Field.DESCRIPTION, "contains", "WILLOW KETTLE"),
                        Condition.text(Field.ACCOUNT, "equals", "citi-card")), "Groceries", null, null, true)),
                List.of(new PlanTotal(YearMonth.of(2026, 1), 300000L), new PlanTotal(YearMonth.of(2026, 7), 325050L)),
                List.of(new BudgetEntry("Groceries", YearMonth.of(2026, 1), 40000L, Keeps.ALWAYS),
                        new BudgetEntry("Groceries", YearMonth.of(2026, 6), null, Keeps.ALWAYS)),
                List.of(new DecisionEntry(KEY, "Groceries", "Reimbursed", null, null, 1, 12),
                        new DecisionEntry(OTHER_KEY, null, "Reimbursed", null, "Riley paid it back", 0, null))),
                GENERATED);
        String body = text.substring(text.indexOf("version:"));
        assertEquals("""
                version: 1

                categories:
                  - {name: "Groceries", group: "Food", kind: "expense", order: 1, archived: false}

                rules:
                  - conditions:
                      - {field: "description", op: "contains", value: "WILLOW KETTLE"}
                      - {field: "account", op: "equals", value: "citi-card"}
                    category: "Groceries"
                    enabled: true

                plan:
                  - {from: "2026-01", total: "3000.00"}
                  - {from: "2026-07", total: "3250.50"}

                budgets:
                  - {category: "Groceries", start: "2026-01", amount: "400.00", keeps: "always"}
                  - {category: "Groceries", start: "2026-06", amount: null}

                decisions:
                  - key: "tabcdefghijklmnopqrstuvwx"
                    category: "Groceries"
                    excluded: "Reimbursed"
                    hidden: 1
                    spread: 12
                  - key: "t234567abcdefghijklmnopqr"
                    excluded: "Reimbursed"
                    note: "Riley paid it back"
                """, body);
        String header = text.substring(0, text.indexOf("version:"));
        assertTrue(header.startsWith("# Budget: everything you have authored. Generated 2026-12-08 03:00.\n"), header);
        assertTrue(header.lines().allMatch(line -> line.startsWith("#")), header);
        assertTrue(header.contains("tests description, merchant or account"), header);
        assertTrue(header.contains("Apply a file"), header);
    }

    @Test
    void anEmptyDocumentIsValid() {
        ConfigDocument empty = new ConfigDocument(List.of(), List.of(), List.of(), List.of(), List.of());
        String text = ConfigYaml.write(empty, GENERATED);
        assertTrue(text.endsWith(
                "version: 1\n\ncategories: []\n\nrules: []\n\nplan: []\n\nbudgets: []\n\ndecisions: []\n"), text);
        assertEquals(new Read.Valid(empty), ConfigYaml.read(text));
    }

    @Test
    void aHandWrittenFileMayLeaveOutWhatHasADefaultAndWriteThingsLoosely() {
        Read read = ConfigYaml.read("""
                version: 1
                categories:
                  - name: Groceries
                    kind: expense
                  - {name: "  Dining Out ", kind: expense, group: Food, order: 2, archived: true}
                rules:
                  - conditions:
                      - field: merchant
                        op: equals
                        value: Willow Kettle
                    category: dining out
                    note: "  "
                plan:
                  - {total: 3000, from: "2026-03"}
                  - {from: "2026-09", total: "3100.5"}
                budgets:
                  - {category: GROCERIES, start: "2026-03", amount: 400}
                  - {category: Groceries, start: "2026-04", amount: 412.5, keeps: always}
                  - {category: Groceries, start: "2026-05", amount: null, keeps: year}
                  - {category: Groceries, start: "2026-06", amount: "7.00", keeps: "year"}
                """);
        assertEquals(new Read.Valid(new ConfigDocument(
                List.of(new CategoryEntry(new CategorySpec("Groceries", "", CategoryKind.EXPENSE, 0), false),
                        new CategoryEntry(new CategorySpec("Dining Out", "Food", CategoryKind.EXPENSE, 2), true)),
                List.of(new RuleEntry(List.of(Condition.text(Field.MERCHANT, "equals", "Willow Kettle")), "Dining Out",
                        null, null, true)),
                List.of(new PlanTotal(YearMonth.of(2026, 3), 300000L), new PlanTotal(YearMonth.of(2026, 9), 310050L)),
                List.of(new BudgetEntry("Groceries", YearMonth.of(2026, 3), 40000L, Keeps.MONTH),
                        new BudgetEntry("Groceries", YearMonth.of(2026, 4), 41250L, Keeps.ALWAYS),
                        new BudgetEntry("Groceries", YearMonth.of(2026, 5), null, Keeps.MONTH),
                        new BudgetEntry("Groceries", YearMonth.of(2026, 6), 700L, Keeps.YEAR)),
                List.of())), read);
    }

    @Test
    void theValidFileOfTheCasesIsValid() {
        assertInstanceOf(Read.Valid.class, ConfigYaml.read(VALID));
    }

    /** The valid file with one line replaced, or with {@code from} null one line added at the end. */
    private static Arguments wrong(String path, String says, String from, String to) {
        String text = from == null ? VALID + to + "\n" : VALID.replace(from, to);
        assertFalse(text.equals(VALID), "the case changes nothing: " + from);
        return Arguments.of(path, says, text);
    }

    static Stream<Arguments> wrongFiles() {
        String text = "      - {field: \"description\", op: \"contains\", value: \"WILLOW KETTLE\"}";
        String account = "      - {field: \"account\", op: \"equals\", value: \"citi-card\"}";
        String budget = "  - {category: \"Groceries\", start: \"2026-01\", amount: \"400.00\", keeps: \"always\"}";
        String total = "  - {from: \"2026-01\", total: \"3000.00\"}";
        return Stream.of(
                // The file as a whole
                wrong("version", "reads version 1", "version: 1", "version: 2"),
                wrong("version", "reads version 1", "version: 1", "version: \"1\""),
                wrong("version", "must say", "version: 1\n", ""),
                wrong("colour", "no key “colour”", null, "colour: \"red\""),
                wrong("rules", "written twice", null, "rules: []"),
                wrong("budgets", "must have this list", "budgets:\n" + budget + "\n", ""),
                wrong("budgets", "must have this list", "budgets:\n" + budget + "\n", "budgets: null\n"),
                wrong("plan", "written “plan: []”", "plan:\n" + total + "\n", ""),
                wrong("rules", "This is a list", "rules:\n", "rules: \"none\"\nold:\n"),
                // Categories
                wrong("categories[0].shade", "no key “shade”", "order: 1, archived: false}\n  - {name: \"Account",
                        "order: 1, shade: 3}\n  - {name: \"Account"),
                wrong("categories[0].order", "whole number", "kind: \"expense\", order: 1", "kind: \"expense\", order: \"1\""),
                wrong("categories[0].order", "whole number", "kind: \"expense\", order: 1", "kind: \"expense\", order: 1.5"),
                wrong("categories[0].archived", "true or false", "order: 1, archived: false}\n  - {name: \"Account",
                        "order: 1, archived: \"no\"}\n  - {name: \"Account"),
                wrong("categories[1].name", "This is text", "name: \"Account Transfers\"", "name: 2026"),
                wrong("categories[1].name", "needs a name", "name: \"Account Transfers\"", "name: \"  \""),
                wrong("categories[1].name", "needs a name", "{name: \"Account Transfers\", ", "{"),
                wrong("categories[1].name", "Two categories are named “Groceries”", "name: \"Account Transfers\"",
                        "name: \"GROCERIES\""),
                wrong("categories[1].kind", "expense, transfer or excluded", "kind: \"transfer\"",
                        "kind: \"saving\""),
                wrong("categories[1].kind", "expense, transfer or excluded", "kind: \"transfer\"", "kind: \"income\""),
                wrong("categories[1].kind", "expense, transfer or excluded", "kind: \"transfer\", ", ""),
                wrong("categories[1].group", "single value", "group: \"Transfers\"", "group: [\"Transfers\"]"),
                wrong("categories[1]", "mapping with the keys", "  - {name: \"Account Transfers\", group: "
                        + "\"Transfers\", kind: \"transfer\", order: 1, archived: false}", "  - \"Account Transfers\""),
                // Rules: the references and the shape
                wrong("rules[0].category", "no category “Dining Out”", "    category: \"Groceries\"\n    enabled",
                        "    category: \"Dining Out\"\n    enabled"),
                wrong("rules[0].enabled", "true or false", "enabled: true", "enabled: 1"),
                wrong("rules[0].when", "no key “when”", "    enabled: true", "    when: \"always\""),
                wrong("rules[0].conditions", "This is a list", "  - conditions:\n" + text + "\n" + account,
                        "  - conditions: \"all\""),
                // Rules: everything a rule itself refuses
                wrong("rules[0].conditions", "at least one condition", "  - conditions:\n" + text + "\n" + account,
                        "  - conditions: []"),
                wrong("rules[0].conditions", "at least one condition", "  - conditions:\n" + text + "\n" + account
                        + "\n    category", "  - category"),
                wrong("rules[0]", "a category, a merchant name or both", "    category: \"Groceries\"\n    enabled",
                        "    note: \"a note is not enough\"\n    enabled"),
                wrong("rules[0].conditions[0]", "written {field", text, "      - \"description contains X\""),
                wrong("rules[0].conditions[0]", "needs a field and an op", text, "      - {field: \"description\"}"),
                wrong("rules[0].conditions[0].field", "no field “payee”", "field: \"description\"", "field: \"payee\""),
                wrong("rules[0].conditions[0].op", "no operator “has”", "op: \"contains\"", "op: \"has\""),
                wrong("rules[0].conditions[1].op", "does not take “contains”", "op: \"equals\"", "op: \"contains\""),
                wrong("rules[0].conditions[0].op", "does not take “contains”", "field: \"description\"",
                        "field: \"account\""),
                wrong("rules[0].conditions[0].value", "needs a value", "value: \"WILLOW KETTLE\"", "value: \"\""),
                wrong("rules[0].conditions[0].value", "is text", "value: \"WILLOW KETTLE\"", "value: 365"),
                wrong("rules[0].conditions[0].value", "a value, and nothing else", ", value: \"WILLOW KETTLE\"", ""),
                wrong("rules[0].conditions[0].min", "a value, and nothing else", "value: \"WILLOW KETTLE\"",
                        "value: \"WILLOW KETTLE\", min: 1"),
                wrong("rules[0].conditions[0].value", "not a valid pattern", "op: \"contains\", value: \"WILLOW KETTLE\"",
                        "op: \"regex\", value: \"(unclosed\""),
                wrong("rules[0].conditions[0].value", "needs a pattern", "op: \"contains\", value: \"WILLOW KETTLE\"",
                        "op: \"regex\", value: \"\""),
                wrong("rules[0].conditions[1].field", "written twice", "field: \"account\", ",
                        "field: \"account\", field: \"account\", "),
                // Budgets
                // The plan
                wrong("plan[0].from", "A month is written", "from: \"2026-01\"", "from: \"2026-00\""),
                wrong("plan[0].from", "A month is written", "from: \"2026-01\", ", ""),
                wrong("plan[0].total", "two decimals", "total: \"3000.00\"", "total: \"plenty\""),
                wrong("plan[0].total", "cannot be less than zero", "total: \"3000.00\"", "total: \"-0.01\""),
                wrong("plan[0].total", "says its total", ", total: \"3000.00\"", ""),
                wrong("plan[0].total", "says its total", "total: \"3000.00\"", "total: null"),
                wrong("plan[0].per", "no key “per”", "total: \"3000.00\"}", "total: \"3000.00\", per: \"year\"}"),
                wrong("plan[1].from", "Two rows of the plan start in 2026-01", total,
                        total + "\n  - {total: \"1.00\", from: \"2026-01\"}"),
                wrong("plan[0]", "mapping with the keys", total, "  - \"3000.00\""),
                wrong("budgets[0].category", "no category “Dining Out”", "{category: \"Groceries\", start",
                        "{category: \"Dining Out\", start"),
                wrong("budgets[0].category", "names its category", "{category: \"Groceries\", start", "{start"),
                wrong("budgets[0].category", "“Account Transfers” is not one", "{category: \"Groceries\", start",
                        "{category: \"account transfers\", start"),
                wrong("budgets[0].start", "A month is written", "start: \"2026-01\"", "start: \"2026-13\""),
                wrong("budgets[0].start", "A month is written", "start: \"2026-01\"", "start: \"January 2026\""),
                wrong("budgets[0].start", "A month is written", "start: \"2026-01\", ", ""),
                wrong("budgets[0].start", "This is text", "start: \"2026-01\"", "start: 2026"),
                wrong("budgets[0].amount", "two decimals", "amount: \"400.00\"", "amount: \"four hundred\""),
                wrong("budgets[0].amount", "two decimals", "amount: \"400.00\"", "amount: \"400.005\""),
                wrong("budgets[0].amount", "two decimals", "amount: \"400.00\"", "amount: true"),
                wrong("budgets[0].amount", "less than zero", "amount: \"400.00\"", "amount: \"-1.00\""),
                wrong("budgets[0].amount", "or null to end", "amount: \"400.00\", ", ""),
                wrong("budgets[0].keeps", "is month, year or always", "keeps: \"always\"", "keeps: \"forever\""),
                wrong("budgets[0].keeps", "This is text", "keeps: \"always\"", "keeps: true"),
                wrong("budgets[1].start", "two budget rows that start in 2026-01", budget,
                        budget + "\n" + budget.replace("Groceries", "groceries").replace("400.00", "410.00")),
                // Decisions
                wrong("decisions[0].key", "by its key", "key: \"tabcdefghijklmnopqrstuvwx\"", "key: \"t123\""),
                wrong("decisions[0].key", "by its key", "  - key: \"tabcdefghijklmnopqrstuvwx\"\n    category",
                        "  - category"),
                wrong("decisions[1].key", "listed twice", null, "  - key: \"tabcdefghijklmnopqrstuvwx\""),
                wrong("decisions[0].category", "no category “Gifts”", "    category: \"Groceries\"\n    hidden",
                        "    category: \"Gifts\"\n    hidden"),
                wrong("decisions[0].excluded", "no category “Gifts”", "hidden: 1", "excluded: \"Gifts\""),
                wrong("decisions[0].excluded", "“Groceries” is not of kind excluded", "hidden: 1",
                        "excluded: \"Groceries\""),
                wrong("decisions[0].excluded", "This is text", "hidden: 1", "excluded: true"),
                wrong("decisions[0].hidden", "less than zero", "hidden: 1", "hidden: -1"),
                wrong("decisions[0].hidden", "whole number", "hidden: 1", "hidden: \"one\""),
                wrong("decisions[0].merchant", "This is text", "hidden: 1", "merchant: 7"),
                wrong("decisions[0].spread", "spread over 2 to 120 months", "hidden: 1", "spread: 1"),
                wrong("decisions[0].spread", "spread over 2 to 120 months", "hidden: 1", "spread: 121"),
                wrong("decisions[0].spread", "whole number", "hidden: 1", "spread: \"a year\""),
                wrong("decisions[0].splits", "no key “splits”", "hidden: 1",
                        "hidden: 1\n    splits:\n      - {category: null, amount: \"-25.00\"}"),
                wrong("decisions", "This is a list", "decisions:\n", "decisions: {}\nold:\n"));
    }

    @ParameterizedTest(name = "{0}: {1}")
    @MethodSource("wrongFiles")
    void eachThingWrongIsReportedWithItsPath(String path, String says, String text) {
        Read read = ConfigYaml.read(text);
        List<Problem> problems = assertInstanceOf(Read.Invalid.class, read).problems();
        assertTrue(problems.stream().anyMatch(p -> p.path().equals(path) && p.message().contains(says)),
                () -> "expected " + path + ": …" + says + "… among " + problems);
    }

    @Test
    void oneWrongLineIsOneProblem() {
        for (Arguments a : wrongFiles().toList()) {
            String text = (String) a.get()[2];
            if (text.contains("\nold:\n")) {
                continue;
            }
            List<Problem> problems = ((Read.Invalid) ConfigYaml.read(text)).problems();
            assertEquals(1, problems.size(), () -> a.get()[0] + ": " + problems);
        }
    }

    /** A file from when a rule could test the amount or an attribute of the source. */
    @Test
    void aConditionOnWhatIsNoFieldAnyMoreIsRefusedAtItsRuleAndFieldInOneSentence() {
        Read read = ConfigYaml.read(VALID.replace(
                "      - {field: \"account\", op: \"equals\", value: \"citi-card\"}\n",
                "      - {field: \"amount\", op: \"between\", min: -5000, max: -1}\n"
                        + "      - {field: \"attr:type\", op: \"equals\", value: \"Payment\"}\n"));
        assertEquals(List.of(
                new Problem("rules[0].conditions[1].field",
                        "There is no field “amount”: a condition tests description, merchant or account."),
                new Problem("rules[0].conditions[2].field",
                        "There is no field “attr:type”: a condition tests description, merchant or account.")),
                ((Read.Invalid) read).problems());
    }

    @Test
    void everyProblemOfAFileIsReportedInOneReading() {
        Read read = ConfigYaml.read("""
                version: 3
                categories:
                  - {name: "Groceries", kind: "expense"}
                  - {name: "groceries", kind: "food"}
                rules:
                  - conditions:
                      - {field: "payee", op: "contains", value: "X"}
                      - {field: "account", op: "contains", value: "X"}
                    category: "Nowhere"
                plan:
                  - {from: "soon", total: "lots"}
                budgets:
                  - {category: "Groceries", start: "soon", amount: "lots"}
                decisions:
                  - {key: "nope", hidden: -2}
                """);
        assertEquals(List.of("version", "categories[1].name", "categories[1].kind", "rules[0].conditions[0].field",
                "rules[0].conditions[1].op", "rules[0].category", "plan[0].from", "plan[0].total",
                "budgets[0].start", "budgets[0].amount",
                "decisions[0].key", "decisions[0].hidden"),
                ((Read.Invalid) read).problems().stream().map(Problem::path).toList());
    }

    @Test
    void whatIsNotYamlOrNotAMappingIsOneProblem() {
        assertEquals(List.of(new Problem("", "The file is empty.")), ((Read.Invalid) ConfigYaml.read("")).problems());
        assertEquals(List.of(new Problem("", "The file is empty.")),
                ((Read.Invalid) ConfigYaml.read("# only a comment\n")).problems());
        assertEquals(List.of(new Problem("", "The file is a mapping that starts with “version: 1”.")),
                ((Read.Invalid) ConfigYaml.read("- 1\n- 2\n")).problems());
        List<Problem> broken = ((Read.Invalid) ConfigYaml.read("version: 1\ncategories: [\n")).problems();
        assertEquals(1, broken.size());
        assertTrue(broken.getFirst().path().startsWith("line "), broken.toString());
        assertTrue(broken.getFirst().message().startsWith("This is not valid YAML"), broken.toString());
    }
}
