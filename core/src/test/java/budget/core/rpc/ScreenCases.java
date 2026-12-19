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

package budget.core.rpc;

import static budget.core.model.Words.word;

import budget.core.app.ConfigApplyService;
import budget.core.budget.Keeps;
import budget.core.view.screens.Ending;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import tools.jackson.databind.JsonNode;

/**
 * The golden cases of the screens and forms, over {@link ScreensFixture}. Names are the method, then the
 * variant. None of them changes anything, but for the one that applies a file to a fixture of its own: a
 * change that is made would show in every case after it.
 */
final class ScreenCases {
    private ScreenCases() {}

    record Case(JsonRpcDispatcher dispatcher, String request) {}

    /** A current Apple Card transaction that both Apple cuts observed. */
    static String overlapKey(ScreensFixture f) {
        return f.text("SELECT t.key AS v FROM txn_current t WHERE t.account_id = 'apple-card' AND "
                + "(SELECT COUNT(DISTINCT r.file_id) FROM txn_source s JOIN raw_record r ON r.id = s.raw_record_id "
                + "WHERE s.txn_key = t.key) = 2 ORDER BY t.date DESC, t.key LIMIT 1");
    }

    /** A transaction the withdrawal of the early BofA cut removed. */
    static String removedKey(ScreensFixture f) {
        return f.text("SELECT key AS v FROM txn WHERE op = 'remove' ORDER BY date DESC, key LIMIT 1");
    }

    /** The pending transaction of the small fixture, or its first posted one. */
    static String smallKey(ScreensFixture small, String status) {
        return small.text("SELECT key AS v FROM txn_current WHERE status = '" + status
                + "' ORDER BY date, key LIMIT 1");
    }

    /** The earliest transaction of the patterned fixture's checking whose description starts so. */
    static String patternKey(ScreensFixture patterned, String description) {
        return patterned.text("SELECT key AS v FROM txn_current WHERE account_id = 'bofa-checking' AND "
                + "description LIKE '" + description + "%' ORDER BY date, key LIMIT 1");
    }

    /** The ref of a row: what it is of, such as {@code txn}, and its key or id. */
    static Params ref(String of, Object id) {
        return Params.of("ref", Params.of(of, id));
    }

    static Params ref(String key) {
        return ref("txn", key);
    }

    static Params rule(long id) {
        return ref("rule", id);
    }

    static Params category(long id) {
        return ref("category", id);
    }

    /** Adds a case: its name, the method, the params. */
    private interface Add {
        void add(String name, String method, Params params);
    }

    /** The id of the fixture's rule with that note, or of its only rule that gives that merchant name. */
    static long ruleId(ScreensFixture f, String noteOrName) {
        return f.rules.all().stream().filter(r -> noteOrName.equals(r.spec().note())
                || noteOrName.equals(r.spec().merchantName())).findFirst().orElseThrow().id();
    }

    /** What a rule form sends: {@code rows} are field, operator and value in turn, at most four of them. */
    static Params ruleValues(List<String> rows, String category, String merchant, String note) {
        Params out = Params.of();
        for (int n = 1; n <= 4; n++) {
            boolean used = n * 3 <= rows.size();
            out = out.with("field" + n, used ? rows.get(n * 3 - 3) : "", "op" + n,
                    used ? rows.get(n * 3 - 2) : "contains", "value" + n, used ? rows.get(n * 3 - 1) : "");
        }
        return out.with("category", category, "merchant", merchant, "note", note);
    }

    /** {@link #ruleValues} as the {@code values} of a call. */
    static Params draft(List<String> rows, String category, String merchant, String note) {
        return Params.of("values", ruleValues(rows, category, merchant, note));
    }

    /** What a category form sends, as the {@code values} of a call. */
    static Params categoryValues(String name, String group, String kind, String order) {
        return Params.of("values", Params.of("name", name, "group", group, "kind", kind, "sort_order", order));
    }

    /** The disabled rule of the samples home, which tests the description for less, as it is edited. */
    static final List<String> NARROWER = List.of("description", "contains", "zuvan");
    /**
     * The seventh rule of the samples home with a third condition, which two of the ten debits it matches
     * meet: one is a card payment, the other one of the five the rule decides.
     */
    static final List<String> LETS_GO = List.of("merchant", "ends_with", " AUTOPAY", "account", "equals",
            "bofa-checking", "description", "contains", "ID:4");

    /** How many rows a page holds in the golden cases of a list that is sent a page at a time. */
    private static final int PAGE = 20;

    /** A rule that matches more than a page holds: every description that ends in USA, Groceries. */
    private static Params many(ScreensFixture f) {
        return draft(List.of("description", "ends_with", "USA"), Long.toString(f.category("Groceries")), "", "");
    }

    /** {@code paged} adds a case that is sent {@link #PAGE} rows a page: the first page of what matches. */
    private static void rules(ScreensFixture f, ScreensFixture small, Add sizes, Add one, Add inSmall, Add paged) {
        String groceries = Long.toString(f.category("Groceries"));
        // Twice on the 6th: Groceries by decision, renamed.
        Params decided = ref(f.august(6, "GAGEHIMELERU"));
        Params autopay = rule(ruleId(f, "Citi autopay"));
        // Tested seventh: the debits of checking that pay the card.
        Params paysCard = rule(f.rules.all().get(6).id());
        Params disabled = rule(ruleId(f, "Too broad"));
        // Tested last: merchant starts with Ukejo, Dining Out.
        Params last = rule(f.rules.all().get(f.rules.all().size() - 2).id());
        Params market = draft(List.of("description", "contains", "GAGEHIMELERU"), groceries, "Gagehimeleru Market",
                "The weekly shop");

        sizes.add("screen.rules", "screen.rules", Params.of());
        sizes.add("screen.rule", "screen.rule", autopay);
        sizes.add("rule.form", "rule.form", decided);
        sizes.add("rule.preview", "rule.preview", decided.with(market));
        sizes.add("rule.delete", "rule.delete", autopay);
        one.add("screen.rule.disabled", "screen.rule", disabled);
        one.add("rule.form.new", "rule.form", Params.of());
        one.add("rule.form.edit", "rule.form", autopay);
        // Twice on the 13th, nothing decided: named after its key.
        one.add("rule.form.statement-text", "rule.form", ref(f.august(13, "GAGEHIMELERU")));
        one.add("rule.form.again", "rule.form", decided.with(market).with("nav", "replace"));
        one.add("rule.preview.replace", "rule.preview", market.with("nav", "replace"));
        paged.add("rule.preview.many", "rule.preview", many(f));
        one.add("rule.preview.nothing", "rule.preview",
                draft(List.of("merchant", "equals", "No Such Shop"), "", "Nowhere", ""));
        paged.add("rule.preview.edit", "rule.preview", last.with(
                draft(List.of("merchant", "contains", "ukejo"), Long.toString(f.category("Dining Out")), "", "")));
        one.add("rule.preview.edit-lets-go", "rule.preview", paysCard.with(draft(LETS_GO,
                Long.toString(f.category("Account Transfers")), "", "")));
        paged.add("rule.preview.disabled", "rule.preview", disabled.with(
                draft(NARROWER, Long.toString(f.category("Housing")), "", "Too broad")));

        one.add("rule.preview.no-conditions", "rule.preview", draft(List.of(), groceries, "", ""));
        one.add("rule.preview.sets-nothing", "rule.preview",
                draft(List.of("description", "contains", "GAGEHIMELERU"), "", "  ", "A note is not enough"));
        one.add("rule.preview.bad-conditions", "rule.preview", draft(List.of(
                "account", "starts_with", "citi", "merchant", "between", "5"), groceries, "", ""));
        one.add("rule.preview.bad-values", "rule.preview", draft(List.of(
                "description", "regex", "(unclosed", "account", "equals", "savings", "merchant", "contains", "",
                "", "contains", "left behind"), groceries, "", ""));
        // What a form of before sends: the amount and an attribute of the source are no fields any more.
        one.add("rule.preview.unknown-field", "rule.preview", draft(List.of(
                "amount", "lt", "-50.00", "attr:type", "equals", "Payment"), groceries, "", ""));
        one.add("rule.preview.unknown-category", "rule.preview",
                draft(List.of("description", "contains", "GAGEHIMELERU"), "99", "", ""));
        one.add("rule.preview.bad-category", "rule.preview",
                draft(List.of("description", "contains", "GAGEHIMELERU"), "food", "", ""));
        one.add("rule.preview.archived-category", "rule.preview",
                draft(List.of("description", "contains", "GAGEHIMELERU"), Long.toString(f.category("Film Club")), "",
                        ""));
        one.add("rule.preview.no-values", "rule.preview", decided);
        one.add("rule.save.sets-nothing", "rule.save",
                decided.with(draft(List.of("description", "contains", "GAGEHIMELERU"), "", "", "")));
        one.add("rule.save.archived-category", "rule.save", autopay.with(
                draft(List.of("description", "starts_with", "AUTOPAY "), Long.toString(f.category("Film Club")),
                        "", "")));
        one.add("rule.save.unchanged", "rule.save", autopay.with(draft(List.of("description", "starts_with",
                "AUTOPAY ", "account", "equals", "citi-card"), Long.toString(f.category("Account Transfers")),
                "Citi autopay", "")));
        one.add("rule.move.unchanged", "rule.move", rule(f.rules.all().getFirst().id()).with("to", "top"));
        one.add("rule.delete.acts-on-nothing", "rule.delete", disabled);
        one.add("refused.no-rule", "screen.rule", rule(99));
        one.add("refused.edit-no-rule", "rule.form", rule(99));
        one.add("refused.preview-no-rule", "rule.preview", rule(99).with(market));
        one.add("refused.move-nowhere", "rule.move", autopay.with("to", "sideways"));
        one.add("refused.rule-from-unknown", "rule.form", ref("tnosuchkey"));
    }

    private static void categories(ScreensFixture f, Add sizes, Add one) {
        Params groceries = category(f.category("Groceries"));

        sizes.add("screen.categories", "screen.categories", Params.of());
        sizes.add("category.form", "category.form", groceries);
        one.add("category.form.new", "category.form", Params.of());
        one.add("category.save.no-values", "category.save", Params.of());
        one.add("category.save.blank-name", "category.save", categoryValues("  ", "Living", "expense", ""));
        one.add("category.save.duplicate-name", "category.save",
                categoryValues("dining out", "Lifestyle", "expense", ""));
        one.add("category.save.archived-name", "category.save",
                categoryValues("Film Club", "Lifestyle", "expense", ""));
        one.add("category.save.rename-to-another", "category.save",
                groceries.with(categoryValues("Dining Out", "Living", "expense", "0")));
        one.add("category.save.bad-kind-and-order", "category.save",
                groceries.with(categoryValues("Groceries", "Living", "saving", "first")));
        one.add("category.save.unchanged", "category.save",
                groceries.with(categoryValues("Groceries", "Living", "expense", "4")));
        one.add("screen.transactions.of-category", "screen.transactions", category(f.category("Account Transfers")));
        one.add("refused.edit-no-category", "category.form", category(99));
        one.add("refused.archive-no-category", "category.archive", category(99));
    }

    /** A file as a form sends it. */
    static Params file(String name, String text) {
        return file(name, text.getBytes(StandardCharsets.UTF_8));
    }

    static Params file(String name, byte[] bytes) {
        return Params.of("file", sent(name, bytes));
    }

    /** A file as a form sends it. */
    static Params sent(String name, byte[] bytes) {
        return Params.of("name", name, "data_b64", Base64.getEncoder().encodeToString(bytes));
    }

    /** The params of an {@code import.upload} of files, each as {@link #sent} makes it. */
    static Params upload(Params... files) {
        return Params.of("values", Params.of("files", List.of(files)));
    }

    /** A file with a good deal wrong with it, whatever it is applied to. */
    static final String WRONG_FILE = """
            version: 2
            categories:
              - {name: "Groceries", group: "Living", kind: "expense", order: 0, archived: false}
              - {name: "groceries", group: "Living", kind: "spending", order: 1, archived: false}
              - {name: "Account Transfers", group: "Transfers", kind: "transfer", order: 0, archived: false}
            rules:
              - conditions:
                  - {field: "description", op: "resembles", value: "MARKET"}
                category: "Dining Out"
                enabled: true
              - conditions: []
                merchant: "Corner Market"
                enabled: yes
            plan:
              - {from: "2026-03", total: "-2500.00"}
            budgets:
              - {category: "Groceries", start: "March", amount: "40", keeps: "month"}
              - {category: "Account Transfers", start: "2026-03", amount: "100.00", keeps: "month"}
            colour: green
            """;

    /**
     * The small fixture's export, edited by hand: Dining Out is renamed, Clothing is left out, there are two
     * rules, a total and a budget, the first posted transaction is decided, and two decisions are for
     * transactions that take none: the pending one, and one that is not there.
     */
    static String editedExport(ScreensFixture small) {
        String text = small.export.export();
        for (String[] edit : new String[][] {
                {"name: \"Dining Out\"", "name: \"Restaurants\""},
                {"  - {name: \"Clothing\", group: \"Lifestyle\", kind: \"expense\", order: 4, archived: false}\n",
                        ""},
                {"rules: []\n", """
                        rules:
                          - conditions:
                              - {field: "description", op: "contains", value: "BAKERY"}
                            category: "Restaurants"
                            enabled: true
                          - conditions:
                              - {field: "merchant", op: "equals", value: "Craftly"}
                              - {field: "account", op: "equals", value: "robinhood-card"}
                            category: "Shopping"
                            merchant: "Craftly Beads"
                            note: "Beads and wire"
                            enabled: true
                        """},
                {"plan: []\n", """
                        plan:
                          - {from: "2026-03", total: "2500.00"}
                        """},
                {"budgets: []\n", """
                        budgets:
                          - {category: "Restaurants", start: "2026-03", amount: "120.00", keeps: "always"}
                        """},
                {"decisions: []\n", """
                        decisions:
                          - key: "%s"
                            category: "Subscriptions"
                            note: "Once a year"
                          - key: "%s"
                            category: "Groceries"
                          - key: "tnotherenotherenotherenot"
                            note: "From another database"
                        """.formatted(smallKey(small, "posted"), smallKey(small, "pending"))}}) {
            if (!text.contains(edit[0])) {
                throw new IllegalStateException("the export has no " + edit[0]);
            }
            text = text.replace(edit[0], edit[1]);
        }
        return text;
    }

    /**
     * The fixtures of reparse. {@code behind} was read by a parser that is fixed since, and {@code reparsed}
     * is the same after its reparse. {@code reparsing} is a twin of {@code behind} that only the one case
     * that runs the reparse is sent to.
     */
    record Upkeep(ScreensFixture behind, ScreensFixture reparsing, ScreensFixture reparsed)
            implements AutoCloseable {
        static Upkeep in(Path home) throws IOException {
            return new Upkeep(ScreensFixture.behind(Files.createDirectory(home.resolve("behind"))),
                    ScreensFixture.behind(Files.createDirectory(home.resolve("reparsing"))),
                    ScreensFixture.reparsed(Files.createDirectory(home.resolve("reparsed"))));
        }

        @Override
        public void close() {
            List.of(behind, reparsing, reparsed).forEach(ScreensFixture::close);
        }
    }

    /**
     * {@code applied} is a twin of {@code small} that only the one case that applies a file is sent to: it is
     * changed by it, and that case answers as it does only the first time.
     */
    static Map<String, Case> cases(ScreensFixture f, ScreensFixture empty, ScreensFixture small,
            ScreensFixture applied, Upkeep upkeep, ScreensFixture mistyped, ScreensFixture patterned,
            ScreensFixture kinds, ScreensFixture spread, ScreensFixture several, Suggested.Cores claude) {
        Map<String, Case> cases = new LinkedHashMap<>();
        int[] id = {100};
        var add = new Object() {
            void at(String name, JsonRpcDispatcher dispatcher, String method, Params params, String size) {
                cases.put(name, new Case(dispatcher,
                        Rpc.request(id[0]++, method, params.with("client", Rpc.client(size)))));
            }

            void sizes(String name, String method, Params params) {
                sizes(name, f.dispatcher, method, params);
            }

            void sizes(String name, JsonRpcDispatcher dispatcher, String method, Params params) {
                for (String size : List.of("compact", "regular", "wide")) {
                    at(name + "." + size, dispatcher, method, params, size);
                }
            }

            void one(String name, String method, Params params) {
                at(name, f.dispatcher, method, params, "regular");
            }

            void small(String name, String method, Params params) {
                at(name, small.dispatcher, method, params, "regular");
            }

            void on(String name, JsonRpcDispatcher dispatcher, String method, Params params) {
                at(name, dispatcher, method, params, "regular");
            }

            /** The {@code more} call of the screen that {@code method} answers. */
            void more(String name, JsonRpcDispatcher dispatcher, String method, Params params) {
                JsonNode more = Rpc.of(dispatcher).ask(method, params).screen().more();
                on(name, dispatcher, more.get("method").stringValue(), Params.from(more.get("params")));
            }
        };
        Params none = Params.of();
        Params inAugust = Params.month(ScreensFixture.MONTH);
        Params month = inAugust.with("account", ScreensFixture.CARD);
        // Twice on the 6th: Groceries by decision, renamed, a note, one of two copies hidden.
        Params decided = ref(f.august(6, "GAGEHIMELERU"));
        // Twice on the 13th: nothing decided.
        Params twice = ref(f.august(13, "GAGEHIMELERU"));
        // No category, and the same merchant's charge of the 14th is Housing by decision.
        Params history = ref(f.august(28, "KUTEB"));
        Params excluded = ref(f.august(23, "GU UNOLIFIF"));
        Params byRule = ref(f.august(24, "Thankyou"));
        Params plain = ref(f.august(5, "ZEBUMUS"));
        Params removed = ref(removedKey(f));
        Params appleLate = ref("file", ScreensFixture.APPLE_LATE);
        Params waiting = ref("file", ScreensFixture.WAITING);

        // In March 2023, where the budgets are; the fixture's own clock stands a year after its last transaction.
        add.sizes("ui.home", f.at("2023-03-20T15:00:00Z"), "ui.home", none);
        add.sizes("screen.transactions", "screen.transactions", month);
        add.sizes("screen.transaction", "screen.transaction", decided);
        add.sizes("screen.imports", "screen.imports", none);
        add.sizes("screen.import", "screen.import", appleLate);
        Params searched = Params.of("screen", month.with("category", f.category("Groceries"), "hidden", true,
                "q", "market", "search", true, "kind", "spend", "amount_from", 1000, "amount_to", 20000,
                "sort", "amount", "statement_text", true, "nav", "replace"));
        add.sizes("txn.search.form", "txn.search.form", searched);
        Params typed = Params.from(Rpc.of(f.dispatcher).ask("txn.search.form", searched).form().values());
        add.sizes("txn.categorize.form", "txn.categorize.form", history);
        add.sizes("txn.exclude.form", "txn.exclude.form", plain);
        add.sizes("txn.merchant.form", "txn.merchant.form", plain);
        add.sizes("txn.note.form", "txn.note.form", decided);
        add.sizes("txn.hide.form", "txn.hide.form", decided);
        add.sizes("import.form", "import.form", none);
        add.sizes("import.assign", "import.assign", waiting);
        add.sizes("import.withdraw", "import.withdraw", appleLate);

        add.one("screen.transactions.default", "screen.transactions", none);
        add.one("screen.transactions.by-amount", "screen.transactions",
                Params.month("2024-12").with("account", "bofa-checking", "sort", "amount"));
        add.one("screen.transactions.search-empty", "screen.transactions",
                inAugust.with("q", "no such shop"));
        add.one("txn.search.form.found", "txn.search.form", searched.with("values", typed.with("q", "",
                "category", "", "amount_from", "25", "amount_to", "", "all_dates", true, "hidden", false)));

        add.one("screen.transactions.statement-text", "screen.transactions", month.with("statement_text", true));
        add.one("screen.transactions.statement-text-sorted", "screen.transactions",
                month.with("sort", "merchant", "statement_text", true));
        add.one("screen.transactions.category", "screen.transactions",
                month.with("category", f.category("Groceries")));
        add.one("screen.transactions.uncategorized", "screen.transactions", month.with("uncategorized", true));
        add.one("screen.transactions.hidden", "screen.transactions", month.with("hidden", true));
        add.one("screen.transactions.uncategorized-empty", "screen.transactions",
                Params.month("2025-01").with("account", "apple-card", "uncategorized", true));
        add.small("screen.transactions.pending", "screen.transactions", none);
        add.one("screen.transaction.undecided", "screen.transaction", ref(overlapKey(f)));
        add.one("screen.transaction.excluded", "screen.transaction", excluded);
        add.one("screen.transaction.excluded-by-rule", "screen.transaction", byRule);
        add.one("screen.transaction.removed", "screen.transaction", removed);
        add.small("screen.transaction.pending", "screen.transaction", ref(smallKey(small, "pending")));
        add.one("txn.categorize.form.decided", "txn.categorize.form", decided);
        add.one("txn.categorize.no-category", "txn.categorize", plain.with("values", none));
        add.one("txn.exclude.form.include-again", "txn.exclude.form", excluded);
        add.one("txn.exclude.include-again", "txn.exclude", excluded.with("include", true));
        add.one("txn.exclude.form.by-rule", "txn.exclude.form", byRule);
        add.small("txn.exclude.form.no-reasons", "txn.exclude.form", ref(smallKey(small, "posted")));
        add.one("txn.exclude.no-reason", "txn.exclude",
                plain.with("values", Params.of("reason", "", "note", "Split with Dana")));
        add.one("txn.exclude.unknown-reason", "txn.exclude",
                plain.with("values", Params.of("reason", Long.toString(f.category("Groceries")), "note", "")));
        add.one("txn.hide.form.single", "txn.hide.form", plain);
        add.one("txn.hide.form.twice", "txn.hide.form", twice);
        add.one("txn.note.unchanged", "txn.note", decided.with("values", Params.of("note", "The weekly shop")));
        add.one("txn.hide.bad-count", "txn.hide", plain.with("values", Params.of("hidden", "many")));
        add.one("screen.import.withdrawn", "screen.import", ref("file", ScreensFixture.BOFA_EARLY));
        add.one("screen.import.unrecognized", "screen.import", ref("file", ScreensFixture.UNRECOGNIZED_FILE));
        add.one("screen.import.failed", "screen.import", ref("file", ScreensFixture.FAILED));
        add.one("screen.import.needs-account", "screen.import", waiting);
        add.one("import.upload.duplicate", "import.upload", upload(sent("again.csv", ScreensFixture.FAILING)));
        add.one("import.upload.no-files", "import.upload", upload());
        add.one("import.upload.bad-base64", "import.upload",
                upload(Params.of("name", "x.csv", "data_b64", "not base64!")));
        add.one("import.assign.no-account", "import.assign", waiting.with("values", Params.of("account", "")));
        add.one("refused.assign-accepted", "import.assign", appleLate);
        add.one("refused.assign-wrong-account", "import.assign",
                waiting.with("values", Params.of("account", "apple-card")));
        add.one("refused.withdraw-failed", "import.withdraw", ref("file", ScreensFixture.FAILED));
        add.one("refused.upload-not-a-list", "import.upload",
                Params.of("values", Params.of("files", "diner.csv")));
        add.one("refused.no-transaction", "screen.transaction", ref("tnosuchkey"));
        add.one("refused.no-file", "screen.import", ref("file", 99));
        add.one("refused.no-account", "screen.transactions", Params.of("account", "savings"));
        add.one("refused.no-category", "screen.transactions", Params.of("category", 99));
        add.one("refused.decide-unknown", "txn.note.form", ref("tnosuchkey"));
        add.one("refused.decide-removed", "txn.note.form", removed);
        add.small("refused.decide-pending", "txn.categorize.form", ref(smallKey(small, "pending")));
        add.one("refused.categorize-unknown", "txn.categorize", plain.with("values", Params.of("category", "99")));
        add.small("refused.categorize-archived", "txn.categorize", ref(smallKey(small, "posted"))
                .with("values", Params.of("category", Long.toString(small.category("Reimbursed")))));
        add.one("refused.hide-too-many", "txn.hide", twice.with("values", Params.of("hidden", "3")));
        add.one("refused.include-not-excluded", "txn.exclude", plain.with("include", true));
        JsonRpcDispatcher paged = f.paged(PAGE);
        rules(f, small, add::sizes, add::one, add::small, (name, method, params) -> add.on(name, paged, method,
                params));
        categories(f, add::sizes, add::one);

        // The fixture's clock is months after its last transaction: the dashboard is of the last month that has one.
        add.one("ui.home.newest-month", "ui.home", none);
        add.on("ui.home.no-budget", f.at("2022-08-20T15:00:00Z"), "ui.home", none);
        add.small("ui.home.nothing-categorized", "ui.home", none);

        // After the imports of the fixture, so that each has an age.
        JsonRpcDispatcher later = f.at("2026-12-03T15:00:00Z");
        add.sizes("screen.accounts", later, "screen.accounts", none);
        add.on("screen.accounts.empty", empty.dispatcher, "screen.accounts", none);

        // March 2023: Groceries carries an overspent February in, Dining Out is overspent, nothing is spent
        // on Subscriptions, and Film Club is archived with a budget.
        Params march = Params.of("month", "2023-03");
        add.sizes("screen.budget", "screen.budget", march);
        add.one("screen.budget.no-budget", "screen.budget", Params.of("month", "2022-08"));
        add.one("screen.budget.not-counted", "screen.budget", Params.of("month", ScreensFixture.MONTH));
        add.one("screen.budget.this-month", "screen.budget", none);
        add.one("screen.budget.replace", "screen.budget", Params.of("month", "2023-04", "nav", "replace"));
        add.on("screen.budget.empty", empty.dispatcher, "screen.budget", none);
        add.one("refused.budget-bad-month", "screen.budget", Params.of("month", "March"));

        Params groceries = budgetCell(f.category("Groceries"));
        Params club = budgetCell(f.category("Film Club"));
        add.sizes("budget.form", "budget.form", groceries);
        add.one("budget.form.new", "budget.form", march);
        add.one("budget.form.this-month", "budget.form", none);
        add.one("budget.form.never-budgeted", "budget.form", budgetCell(f.category("Health")));
        add.one("budget.form.archived", "budget.form", club);
        add.one("budget.set.no-values", "budget.set", groceries);
        add.one("budget.set.negative", "budget.set",
                groceries.with(budgetValues("-5.00", "2023-03", Keeps.ALWAYS, false)));
        add.one("budget.set.archived", "budget.set", club.with(budgetValues("25.00", "2023-04", Keeps.MONTH, false)));
        add.one("budget.set.not-expense", "budget.set",
                march.with(budgetChosen(Long.toString(f.category("Account Transfers")), "100.00", "2023-03")));
        add.one("budget.set.archived-chosen", "budget.set",
                march.with(budgetChosen(Long.toString(f.category("Film Club")), "100.00", "2023-03")));
        add.one("budget.set.nothing-typed", "budget.set", march.with(budgetChosen("", "", "soon")));
        add.one("budget.set.bad-amount-and-month", "budget.set",
                groceries.with(budgetValues("12.5", "2023-13", Keeps.ALWAYS, false)));
        // Groceries' last change: one from an earlier month would replace it.
        add.one("budget.set.unchanged", "budget.set",
                groceries.with(budgetValues("300.00", "2023-05", Keeps.ALWAYS, false)));
        add.one("budget.set.end-unchanged", "budget.set", budgetCell(f.category("Dining Out"))
                .with(budgetValues("", "2023-07", Keeps.MONTH, true)));
        add.one("refused.budget-not-expense", "budget.form", budgetCell(f.category("Account Transfers")));
        add.one("refused.budget-no-category", "budget.form", budgetCell(99));
        add.one("refused.budget-chosen-unknown", "budget.set", march.with(budgetChosen("99", "1.00", "2023-03")));

        // Ending in August 2023: three, six and twelve months of groceries, dining out and subscriptions.
        Params august = Params.of("month", "2023-08");
        add.sizes("screen.spending", "screen.spending", august);
        add.one("screen.spending.default", "screen.spending", none);
        add.one("screen.spending.months", "screen.spending", Params.of("months", 2, "month", ScreensFixture.MONTH));
        add.one("screen.spending.replace", "screen.spending", Params.of("month", "2023-07", "nav", "replace"));
        add.on("screen.spending.empty", empty.dispatcher, "screen.spending", none);
        add.one("refused.spending-too-many-months", "screen.spending", Params.of("months", 99));

        add.on("ui.home.empty", empty.dispatcher, "ui.home", none);

        String edited = editedExport(small);
        add.sizes("config.apply.form", "config.apply.form", none);
        add.one("config.apply.no-file", "config.apply", Params.of("values", none));
        add.sizes("config.apply.changes", small.dispatcher, "config.apply",
                Params.of("values", file("budget-config-edited.yaml", edited)));
        add.small("config.apply.unchanged", "config.apply", file("budget-config.yaml", small.export.export()));
        add.small("config.apply.errors", "config.apply", file("budget-config-wrong.yaml", WRONG_FILE));
        add.on("config.apply.applied", applied.dispatcher, "config.apply", file("budget-config-edited.yaml", edited)
                .with("sha256", ConfigApplyService.sha256(edited.getBytes(StandardCharsets.UTF_8))));
        add.small("refused.apply-another-file", "config.apply", file("budget-config-edited.yaml", edited)
                .with("sha256", ConfigApplyService.sha256(WRONG_FILE.getBytes(StandardCharsets.UTF_8))));

        // Reparse: what it would do, the answer when it is done, and the imports screen with the notice of a
        // newer parser and with what the last one did.
        add.sizes("import.reparse", upkeep.behind().dispatcher, "import.reparse", none);
        add.one("import.reparse.nothing", "import.reparse", none);
        add.on("import.reparse.done", upkeep.reparsing().dispatcher, "import.reparse", Params.of("values", none));
        add.on("screen.imports.newer-parser", upkeep.behind().dispatcher, "screen.imports", none);
        add.on("screen.imports.reparsed", upkeep.reparsed().dispatcher, "screen.imports", none);

        // Card payments (03 §5): the Citi card's autopay of the 13th, and checking's debit that pays it. Over
        // all accounts both sides are set aside; in checking's own view its side counts.
        Params paid = ref(f.augustPayment());
        add.one("screen.transactions.payments", "screen.transactions",
                inAugust.with("payments", true));
        add.one("screen.transactions.checking", "screen.transactions",
                inAugust.with("account", "bofa-checking"));
        add.one("screen.transaction.payment", "screen.transaction", ref(f.august(13, "AUTOPAY")));
        add.one("screen.transaction.paid", "screen.transaction", paid);
        add.one("txn.categorize.form.payment", "txn.categorize.form", paid);

        // The lines of the file that a failed check names, above the checks, and the line in their place when
        // the archive no longer gives the file.
        add.sizes("screen.import.lines", mistyped.dispatcher, "screen.import",
                ref("file", ScreensFixture.MISTYPED_FILE));
        add.on("screen.import.lines-lost", mistyped.dispatcher, "screen.import",
                ref("file", ScreensFixture.LOST_FILE));

        // Patterns (03 §7), over invented rows of three accounts; the rule form that the pattern of the
        // transfer opens, with its key's condition and the category its structure suggests. Then the samples,
        // where the sample rules leave more patterns than a screen holds.
        JsonRpcDispatcher invented = patterned.dispatcher;
        add.sizes("screen.patterns", invented, "screen.patterns", none);
        add.on("screen.patterns.none", empty.dispatcher, "screen.patterns", none);
        add.on("rule.form.pattern", invented, "rule.form",
                ref(patternKey(patterned, "FERNWAY BROKERAGE DES:TRANSFER")));
        add.sizes("screen.patterns.samples", "screen.patterns", none);

        // Paging (05 §12): a first page that has more to come, and what its more call answers. The previews
        // above that match more than a page are first pages too.
        JsonRpcDispatcher few = f.paged(5);
        Params used = rule(f.rules.all().get(f.rules.all().size() - 2).id());
        add.on("screen.transactions.paged", few, "screen.transactions", month);
        add.more("screen.transactions.more", few, "screen.transactions", month);
        add.on("screen.rule.paged", few, "screen.rule", used);
        add.more("screen.rule.more", few, "screen.rule", used);
        add.more("rule.preview.more", paged, "rule.preview", many(f));
        JsonRpcDispatcher single = small.paged(1);
        Params changes = file("budget-config-edited.yaml", edited);
        add.on("config.apply.changes.paged", single, "config.apply", changes);
        add.more("config.apply.more", single, "config.apply", changes);

        // The kinds (03 §5.5), over invented rows of one month. Checking, where there is money in, a transfer,
        // a card payment that counts in this view, a spend and a refund; the card, where the payment does not
        // count and a credit is a refund; all accounts; and the month's budget, with the money in apart. Then
        // a transaction that is money in, and the form that would give it a category.
        JsonRpcDispatcher ofKinds = kinds.dispatcher;
        Params inKinds = Params.month("2026-03");
        Params pay = ref(kinds.described("PINEGATE MILLS"));
        add.sizes("screen.transactions.kinds", ofKinds, "screen.transactions",
                inKinds.with("account", "bofa-checking"));
        add.on("screen.transactions.kinds.card", ofKinds, "screen.transactions",
                inKinds.with("account", ScreensFixture.CARD));
        add.on("screen.transactions.kinds.all", ofKinds, "screen.transactions", inKinds);
        add.on("screen.budget.kinds", ofKinds, "screen.budget", Params.of("month", "2026-03"));
        add.on("screen.transaction.money-in", ofKinds, "screen.transaction", pay);
        add.on("txn.categorize.form.money-in", ofKinds, "txn.categorize.form", pay);
        // The list narrowed to the money in that has no category.
        add.on("screen.transactions.kinds.money-in", ofKinds, "screen.transactions",
                inKinds.with("money_in", true));

        // By year (03 §4.1). The report with a column for each year the samples reach, the first and the
        // last covered in part; the first year alone, which has a year after it and none before. Then the
        // transactions of a year between two others, five rows at a time with the totals of the year, and
        // the rows after them.
        Params byYear = Params.of("by", "year");
        add.sizes("screen.spending.by-year", "screen.spending", byYear);
        add.one("screen.spending.by-year.one", "screen.spending", byYear.with("years", 1, "year", 2022));
        Params year = Params.year(2023);
        add.sizes("screen.transactions.year", few, "screen.transactions", year);
        add.more("screen.transactions.year.more", few, "screen.transactions", year);

        // The plan (03 §4.2). March 2025, its third month: discretionary and the budgets that keep carry
        // February in, and there is spending in a category without a budget and in no category. The form of
        // the total there, in a month before the plan, and where there is no plan yet; what it refuses. Then
        // a budget entered for a year, and one that keeps what there is no word for.
        Params planned = Params.of("month", ScreensFixture.PLANNED.toString());
        add.sizes("screen.budget.plan", "screen.budget", planned);
        add.sizes("plan.form", "plan.form", planned);
        add.one("plan.form.no-total", "plan.form", march);
        add.on("plan.form.first", empty.dispatcher, "plan.form", none);
        add.one("plan.set.no-values", "plan.set", planned);
        add.one("plan.set.nothing-typed", "plan.set", planned.with(totalValues("", "month", "soon")));
        add.one("plan.set.negative", "plan.set", planned.with(totalValues("-2880000", "year", "2025-01")));
        add.one("plan.set.unchanged", "plan.set", planned.with(totalValues("2880000", "year", "2025-01")));
        add.one("budget.set.per-year-unchanged", "budget.set", groceries.with("values", Params.of("amount", "3600",
                "per", "year", "month", "2023-05", "keeps", "always", "end", false)));
        add.one("refused.budget-bad-keeps", "budget.set", groceries.with("values", Params.of("amount", "250.00",
                "per", "month", "month", "2023-01", "keeps", "forever", "end", false)));
        // A total is removed by the month it starts in, and none starts in March 2025.
        add.one("plan.set.remove-none-starts", "plan.set", planned.with("values",
                Params.of("amount", "", "per", "month", "month", "2025-03", "remove", true)));
        // Looking ahead (03 §4.2) from May 2025, the newest month with a transaction, where the plan has four
        // whole months behind it; from the month it begins in, which has no usual spending yet; and without a
        // plan. The dashboard's line of what is ahead is in ui.home.newest-month.
        add.sizes("screen.ahead", "screen.ahead", none);
        add.on("screen.ahead.young-plan", f.at("2025-01-20T15:00:00Z"), "screen.ahead", none);
        add.on("screen.ahead.no-plan", empty.dispatcher, "screen.ahead", none);
        // Spending over any two dates (03 §4.3): a week, which is spending only, and three months of the plan
        // against what they were budgeted.
        add.one("screen.spending.week", "screen.spending", Params.of("from", "2024-08-12", "to", "2024-08-18"));
        add.one("screen.spending.three-months", "screen.spending", Params.of("from", "2025-02-01", "to", "2025-04-30"));
        // The form that chooses a period, from the table of a week and from a list of August 2024; and as it
        // comes back when the two dates are the wrong way round and when one is no date.
        Params week = Params.of("from", "2024-08-12", "to", "2024-08-18", "nav", "replace");
        add.sizes("spending.range.form", "spending.range.form", week);
        add.one("spending.range.form.wrong-way", "spending.range.form", week.with("values",
                Params.of("range", "custom", "from", "2024-08-18", "to", "2024-08-12")));
        add.one("txn.range.form", "txn.range.form", Params.of("screen", inAugust.with("account", "citi-card")));
        add.one("txn.range.form.no-date", "txn.range.form", Params.of("screen", inAugust, "values",
                Params.of("range", "custom", "from", "12 Aug", "to", "2024-08-18")));

        // What if (03 §4.4). The marks are in a core's memory, so these cases are sent to cores of their own
        // over the same fixture, and every case above is of a core without a mark. In the first, two of
        // March 2023's Groceries and one of its Dining Out are marked, and of March 2025, under the plan, one
        // of Dining Out, which has no budget there, and one of no category: the list and the budget of the
        // first month, the budget of the second, and a marked transaction's own screen.
        List<String> ofMarch = List.of(f.dated("2023-03-12", -9000), f.dated("2023-03-24", -8818),
                f.dated("2023-03-01", -8679));
        JsonRpcDispatcher marked = marking(f, Stream.concat(ofMarch.stream(),
                Stream.of(f.dated("2025-03-26", -238245), f.dated("2025-03-05", -4675))).toList());
        add.sizes("screen.transactions.what-if", marked, "screen.transactions", Params.month("2023-03"));
        add.sizes("screen.budget.what-if", marked, "screen.budget", march);
        add.on("screen.budget.what-if.plan", marked, "screen.budget", planned);
        add.on("screen.transaction.what-if", marked, "screen.transaction", ref(ofMarch.getFirst()));
        // The two methods. A case that marks, unmarks or clears answers as it does only the first time, so
        // each has a core that no other case is sent to. Clearing where nothing is marked changes nothing.
        add.on("txn.whatif", marking(f, List.of()), "txn.whatif", ref(ofMarch.getFirst()));
        add.on("txn.whatif.again", marking(f, ofMarch), "txn.whatif", ref(ofMarch.getFirst()));
        add.on("txn.whatif.clear", marking(f, ofMarch), "txn.whatif.clear", Params.month("2023-03"));
        add.one("txn.whatif.clear.nothing", "txn.whatif.clear", Params.year(2023));
        // Refused: the card's credit of the invented month, which is a refund, and the charge hidden whole.
        add.on("refused.what-if-refund", kinds.dispatcher, "txn.whatif", ref(kinds.dated("2026-03-14", 3000)));
        add.one("refused.what-if-hidden", "txn.whatif", ref(f.august(5, "ROFUDACAF")));

        // Every screen of a period lets you choose it (03 §4.3, WP-33). The form of the budget of March 2023,
        // which says what another period shows, and the quarter that ends with that month chosen in it: the
        // spending table in the budget's place, where b comes back.
        add.one("budget.range.form", "budget.range.form", march);
        add.one("budget.range.form.quarter", "budget.range.form", march.with("values",
                Params.of("range", "custom", "from", "2023-01-01", "to", "2023-03-31")));
        // The dashboard of a period. Three months of the plan against what they were budgeted, as
        // screen.spending.three-months has them; the first quarter of 2023, before the plan; a week, which is
        // spending by category; and a month by name that is not the current one, which looks no further ahead.
        Params threeMonths = Params.of("from", "2025-02-01", "to", "2025-04-30");
        add.sizes("ui.home.three-months", "ui.home", threeMonths);
        add.one("ui.home.quarter", "ui.home", Params.of("from", "2023-01-01", "to", "2023-03-31"));
        add.one("ui.home.week", "ui.home", Params.of("from", "2024-08-12", "to", "2024-08-18"));
        add.one("ui.home.month", "ui.home", Params.month("2025-03"));
        // Its form, and the week chosen in it, which takes the dashboard's place.
        add.one("home.range.form", "home.range.form", threeMonths);
        add.one("home.range.form.week", "home.range.form", threeMonths.with("values",
                Params.of("range", "custom", "from", "2024-08-12", "to", "2024-08-18")));

        // A change that holds until a month (03 §4.2, WP-34), refused at that field: a last month before the
        // first, and a range of the total that no total follows, the plan beginning in January 2025.
        add.one("budget.set.until-before", "budget.set", groceries.with("values", Params.of("amount", "275.00",
                "per", "month", "month", "2023-04", "until", "2023-03", "keeps", "always", "end", false)));
        add.one("plan.set.until-nothing-follows", "plan.set", planned.with("values",
                Params.of("amount", "1000", "per", "month", "month", "2024-10", "until", "2024-11")));

        // A search (WP-37): the form refused, with what is wrong beside each field, and a list that one found.
        add.one("txn.search.form.refused", "txn.search.form", searched.with("values",
                typed.with("amount_from", "-10", "amount_to", "5", "from", "August", "to", "2024-07-01")));
        add.sizes("screen.transactions.search", "screen.transactions", inAugust.with(
                "account", ScreensFixture.CARD, "search", true, "kind", "spend", "amount_from", 2500, "sort", "date"));

        // A purchase spread over months (03 §3, WP-38). The form, empty and refused; then, over the fixture
        // that has four spread: the purchases that still have a part, the screen of one of them, a month's
        // list with a part of it, and that month's budget, the months ahead and the dashboard. And the screen
        // where nothing is spread, and a refund refused.
        add.one("txn.spread.form", "txn.spread.form", plain);
        add.one("txn.spread.form.refused", "txn.spread", plain.with("values", Params.of("months", "1")));
        add.sizes("screen.spread", spread.dispatcher, "screen.spread", none);
        add.sizes("screen.transaction.spread", spread.dispatcher, "screen.transaction",
                ref(spread.dated("2025-04-28", -556623)));
        add.sizes("screen.transactions.spread", spread.dispatcher, "screen.transactions", Params.month("2025-05"));
        add.on("screen.budget.spread", spread.dispatcher, "screen.budget", none);
        add.on("screen.ahead.spread", spread.dispatcher, "screen.ahead", none);
        add.on("ui.home.spread", spread.dispatcher, "ui.home", none);
        add.one("screen.spread.none", "screen.spread", none);
        add.on("refused.spread-refund", kinds.dispatcher, "txn.spread.form", ref(kinds.dated("2026-03-14", 3000)));

        // A case's request id is its place in this list, so a case that is added is added here, at the end.
        add.small("config.export", "config.export", none);
        add.one("refused.toggle-no-rule", "rule.toggle", rule(99));
        add.one("txn.merchant.unchanged", "txn.merchant",
                plain.with("values", Params.of("merchant", "Zebumus*Sohafotep Oko Ujoc Zuhi Mu")));

        // Several files as one import (02 §7): the one report over a file of each outcome.
        add.sizes("screen.imported", several.dispatcher, "screen.imported",
                Params.of("files", ScreensFixture.SEVERAL_FILES));
        add.one("refused.upload-no-name", "import.upload",
                upload(sent("diner.csv", ScreensFixture.NEEDS_ACCOUNT), Params.of("data_b64", "")));
        add.one("refused.imported-no-file", "screen.imported", Params.of("files", List.of(4, 99)));

        // What Claude suggested (03 §7.1): each core of these is in a state of its own.
        Params submitted = Params.of("values", none);
        add.sizes("screen.proposal", claude.ready().dispatcher, "screen.proposal", none);
        add.sizes("proposal.apply", claude.ready().dispatcher, "proposal.apply", none);
        add.sizes("proposal.dismiss", claude.ready().dispatcher, "proposal.dismiss", none);
        add.on("screen.proposal.declined", claude.declined().dispatcher, "screen.proposal", none);
        add.on("screen.proposal.nothing-left", claude.closed().dispatcher, "screen.proposal", none);
        add.on("screen.proposal.cannot-apply", claude.failing().dispatcher, "screen.proposal", none);
        add.one("screen.proposal.none", "screen.proposal", none);
        add.on("proposal.toggle", claude.toggling().dispatcher, "proposal.toggle", ref("line", Suggested.RENT));
        add.on("proposal.open.new-rule", claude.ready().dispatcher, "proposal.open", ref("line", Suggested.GROCER));
        add.on("proposal.open.in-place", claude.ready().dispatcher, "proposal.open",
                ref("line", Suggested.NARROWED));
        add.on("proposal.open.saved", claude.ready().dispatcher, "proposal.open", ref("line", Suggested.SAME));
        add.on("proposal.open.once", claude.ready().dispatcher, "proposal.open", ref("line", Suggested.TRIP));
        add.on("proposal.open.refused", claude.ready().dispatcher, "proposal.open",
                ref("line", Suggested.MARKED));
        add.on("proposal.apply.nothing-left", claude.closed().dispatcher, "proposal.apply", none);
        add.on("proposal.apply.applied", claude.applying().dispatcher, "proposal.apply", submitted);
        add.on("proposal.apply.failed", claude.failing().dispatcher, "proposal.apply", submitted);
        add.on("proposal.dismiss.dismissed", claude.dismissing().dispatcher, "proposal.dismiss", submitted);
        add.on("proposal.dismiss.failure", claude.failed().dispatcher, "proposal.dismiss", none);
        add.on("refused.proposal-refused-line", claude.ready().dispatcher, "proposal.toggle",
                ref("line", Suggested.NO_TXN));
        add.on("refused.proposal-no-line", claude.ready().dispatcher, "proposal.open", ref("line", 99));
        add.one("refused.proposal-none", "proposal.apply", none);

        // Claude's job where a screen shows it: the dashboard, and the reports of the imports it is about.
        Params citi = ref("file", Suggested.FILE);
        add.sizes("ui.home.claude-asking", claude.asking().dispatcher, "ui.home", none);
        add.on("ui.home.claude-failed", claude.failed().dispatcher, "ui.home", none);
        add.on("ui.home.claude-suggested", claude.ready().dispatcher, "ui.home", none);
        add.sizes("screen.import.claude-asking", claude.asking().dispatcher, "screen.import", citi);
        add.on("screen.import.claude-busy", claude.asking().dispatcher, "screen.import", appleLate);
        add.on("screen.import.claude-failed", claude.failed().dispatcher, "screen.import", citi);
        add.on("screen.import.claude-suggested", claude.ready().dispatcher, "screen.import", citi);
        add.on("screen.import.claude-not-set-up", claude.without().dispatcher, "screen.import", citi);
        add.on("screen.imported.claude-asking", claude.asking().dispatcher, "screen.imported",
                Params.of("files", List.of(Suggested.FILE, ScreensFixture.BOFA_EARLY)));
        add.on("assist.poll.asking", claude.asking().dispatcher, "assist.poll", none);
        add.on("assist.poll.ready", claude.unshown().dispatcher, "assist.poll", none);
        add.on("assist.poll.shown", claude.declined().dispatcher, "assist.poll", none);
        add.on("assist.poll.failed", claude.failed().dispatcher, "assist.poll", none);
        add.on("assist.cancel", claude.cancelling().dispatcher, "assist.cancel", none);
        add.on("assist.cancel.not-asking", claude.ready().dispatcher, "assist.cancel", none);

        // Claude's questions (WP-43): the proposal with one of each state, the form that answers one, that
        // form refused, each way of answering, and asking again with how the proposal's screen says it.
        Params unknown = ref("question", Suggested.UNKNOWN);
        Params housing = Params.of("category", Long.toString(claude.home().category("Housing")));
        add.sizes("screen.proposal.questions", claude.questions().dispatcher, "screen.proposal", none);
        add.sizes("proposal.answer.form", claude.questions().dispatcher, "proposal.answer.form", unknown);
        add.on("proposal.open.question", claude.questions().dispatcher, "proposal.open",
                ref("question", Suggested.GYM));
        add.on("proposal.answer.refused", claude.questions().dispatcher, "proposal.answer",
                unknown.with("values", housing.with("as", "twice", "answer", "It is the rent.")));
        add.on("proposal.answer.nothing", claude.questions().dispatcher, "proposal.answer",
                unknown.with("values", Params.of("category", "", "as", "once", "answer", " ")));
        add.on("proposal.answer.rule", claude.questions().dispatcher, "proposal.answer",
                unknown.with("values", housing.with("as", "rule", "answer", "")));
        add.on("proposal.answer.words", claude.answering().dispatcher, "proposal.answer",
                unknown.with("values", Params.of("category", "", "as", "once", "answer", "A plumber, 2 visits.")));
        add.on("proposal.answer.once", claude.answeringOnce().dispatcher, "proposal.answer",
                unknown.with("values", housing.with("as", "once", "answer", "")));
        add.on("proposal.apply.questions", claude.questions().dispatcher, "proposal.apply", none);
        add.on("proposal.ask", claude.againAsking().dispatcher, "proposal.ask", none);
        add.on("screen.proposal.asking-again", claude.askedAgain().dispatcher, "screen.proposal", none);
        add.on("refused.proposal-answer-busy", claude.askedAgain().dispatcher, "proposal.answer.form", unknown);
        add.on("refused.proposal-answer-done", claude.questions().dispatcher, "proposal.answer.form",
                ref("question", Suggested.REPAIRED));
        add.on("refused.proposal-answer-refused", claude.questions().dispatcher, "proposal.open",
                ref("question", Suggested.NO_SUCH));
        add.on("refused.proposal-toggle-question", claude.questions().dispatcher, "proposal.toggle", unknown);
        add.on("refused.proposal-ask-no-answer", claude.ready().dispatcher, "proposal.ask", none);
        add.sizes("import.form.claude", claude.ready().dispatcher, "import.form", none);
        add.on("import.upload.no-such-model", claude.ready().dispatcher, "import.upload",
                Params.of("values", Params.of("files", List.of(sent("again.csv", ScreensFixture.FAILING)),
                        "model", "another", "effort", "most")));
        add.on("proposal.ask.asked", claude.againAsking().dispatcher, "proposal.ask",
                Params.of("values", Params.of("model", "sonnet", "effort", "medium")));

        // The review of all rules (03 §7.1): its form, its job on the rules screen, its screen in each state.
        ReviewedRules.Cores reviews = claude.reviews();
        Params everything = Params.of("values", Params.of("months", "all", "model", "opus", "effort", "xhigh"));
        add.sizes("screen.rules.claude", claude.idle().dispatcher, "screen.rules", none);
        add.sizes("review.form", claude.idle().dispatcher, "review.form", none);
        add.on("review.ask", reviews.starting().dispatcher, "review.ask", everything);
        add.on("review.ask.no-such-period", claude.idle().dispatcher, "review.ask",
                Params.of("values", Params.of("months", "5", "model", "opus", "effort", "most")));
        add.sizes("screen.rules.reviewing", reviews.asking().dispatcher, "screen.rules", none);
        add.on("screen.rules.reviewed", reviews.waiting().dispatcher, "screen.rules", none);
        add.on("screen.rules.review-failed", reviews.failed().dispatcher, "screen.rules", none);
        add.on("ui.home.claude-reviewing", reviews.asking().dispatcher, "ui.home", none);
        add.on("assist.poll.reviewed", reviews.unshown().dispatcher, "assist.poll", none);
        add.sizes("screen.review", reviews.waiting().dispatcher, "screen.review", none);
        add.sizes("screen.review.accepted", reviews.accepted().dispatcher, "screen.review", none);
        add.on("screen.review.nothing", reviews.nothing().dispatcher, "screen.review", none);
        add.on("screen.review.none", claude.idle().dispatcher, "screen.review", none);
        add.on("review.toggle", reviews.toggling().dispatcher, "review.toggle",
                ref("suggestion", ReviewedRules.UNUSED));
        add.sizes("review.open", reviews.waiting().dispatcher, "review.open", ref("suggestion", ReviewedRules.RENT));
        JsonRpcDispatcher fewChanges = reviews.waiting().sending(PAGE);
        add.on("review.open.paged", fewChanges, "review.open", ref("suggestion", ReviewedRules.FOOD));
        add.more("review.open.more", fewChanges, "review.open", ref("suggestion", ReviewedRules.FOOD));
        add.on("review.open.nothing-changes", reviews.waiting().dispatcher, "review.open",
                ref("suggestion", ReviewedRules.UNUSED));
        add.on("review.open.refused", reviews.waiting().dispatcher, "review.open",
                ref("suggestion", ReviewedRules.NO_RULE));
        add.on("review.open.no-longer-fits", reviews.waiting().dispatcher, "review.open",
                ref("suggestion", ReviewedRules.BROAD));
        add.sizes("review.apply", reviews.accepted().dispatcher, "review.apply", none);
        add.on("review.apply.applied", reviews.applying().dispatcher, "review.apply", submitted);
        add.on("review.dismiss", reviews.waiting().dispatcher, "review.dismiss", none);
        add.on("review.dismiss.dismissed", reviews.dismissing().dispatcher, "review.dismiss", submitted);
        add.on("review.dismiss.failure", reviews.failed().dispatcher, "review.dismiss", none);
        add.on("refused.review-not-set-up", claude.without().dispatcher, "review.form", none);
        add.on("refused.review-busy", claude.asking().dispatcher, "review.form", none);
        add.on("refused.review-none-accepted", reviews.waiting().dispatcher, "review.apply", none);
        add.on("refused.review-refused-suggestion", reviews.waiting().dispatcher, "review.toggle",
                ref("suggestion", ReviewedRules.NO_CATEGORY));
        add.on("refused.review-no-longer-fits", reviews.waiting().dispatcher, "review.toggle",
                ref("suggestion", ReviewedRules.BROAD));
        add.on("refused.review-no-suggestion", reviews.waiting().dispatcher, "review.open", ref("suggestion", 99));
        add.on("refused.review-none-waits", claude.idle().dispatcher, "review.toggle",
                ref("suggestion", ReviewedRules.MERGE));

        // Asking by hand, and what would be sent (03 §7.1), from the patterns screen.
        Params chosen = Params.of("values", Params.of("model", "haiku", "effort", "low"));
        add.sizes("screen.patterns.claude", claude.questions().dispatcher, "screen.patterns", none);
        add.sizes("assist.ask", claude.questions().dispatcher, "assist.ask", none);
        add.on("assist.ask.nothing-waits", claude.idle().dispatcher, "assist.ask", none);
        add.on("assist.ask.asked", claude.byHand().dispatcher, "assist.ask", chosen);
        add.sizes("assist.shown", claude.idle().dispatcher, "assist.shown", none);
        add.on("refused.assist-ask-busy", claude.asking().dispatcher, "assist.ask", none);
        add.on("refused.assist-ask-not-set-up", claude.without().dispatcher, "assist.ask", none);

        // Every open question has an answer in words (WP-45): asking again leads, and the action that answers
        // a question opens the first of them.
        add.on("screen.proposal.answered", claude.inWords().dispatcher, "screen.proposal", none);
        // One transaction of a question is given a category by itself: the form a list of transactions has
        // for it, of the row's transaction. A rule line has no transaction to give one.
        String asked = claude.questions().assist.waiting().orElseThrow().questions().getFirst().txns().getFirst()
                .key();
        add.on("proposal.categorize.form", claude.questions().dispatcher, "proposal.categorize.form",
                Params.of("ref", Params.of("question", Suggested.UNKNOWN, "txn", asked)));
        add.on("refused.proposal-categorize-rule", claude.questions().dispatcher, "proposal.categorize.form",
                ref("line", Suggested.RENT));

        // What is ending leads the dashboard (WP-51), here at the line's longest: two digits of days and of
        // the day, which is what the terminal's snapshot shows to fit one line.
        Clock then = Clock.fixed(Instant.parse("2023-03-20T15:00:00Z"), ProtocolGoldenTest.CLOCK.getZone());
        add.sizes("ui.home.certificate-ending",
                f.at(then, Optional.of(certificate(Instant.parse("2023-05-18T15:00:00Z")))), "ui.home", none);

        // Claude's time limit and the most transactions, typed out of their ranges (WP-52). Last, so that the
        // ids of the requests above stay what they were.
        add.on("assist.ask.out-of-range", claude.idle().dispatcher, "assist.ask",
                Params.of("values", Params.of("timeout_seconds", "0", "max_transactions", "1001")));

        // The form that sorts the list, and a list in a column's order the other way round (WP-55).
        add.sizes("txn.sort.form", "txn.sort.form", Params.of("screen", month.with("sort", "category")));
        add.one("screen.transactions.sorted-reversed", "screen.transactions",
                month.with("sort", "category", "reversed", true));
        // A list of the uncategorised where Claude can be asked about them (WP-55).
        add.sizes("screen.transactions.uncategorized.claude", claude.idle().dispatcher, "screen.transactions",
                month.with("uncategorized", true));
        return cases;
    }

    /** The end of the server's certificate in the words of {@code budget.server.Core}, which says them. */
    static Ending certificate(Instant at) {
        return new Ending("Server certificate", at, 60,
                "Guide, \"Renewing the server's certificate\": scripts/pki issue-server on the core's Mac.");
    }

    /** The dispatcher of another core over the fixture's database, in which these transactions are marked. */
    private static JsonRpcDispatcher marking(ScreensFixture f, List<String> keys) {
        ScreensFixture.Core core = f.restarted();
        keys.forEach(core.whatIf::toggle);
        return core.dispatcher;
    }

    /** The ref of a budget's cell in March 2023. */
    private static Params budgetCell(long category) {
        return Params.of("month", "2023-03", "ref", Params.of("category", category));
    }

    /** What the budget form of a category sends. */
    private static Params budgetValues(String amount, String month, Keeps keeps, boolean end) {
        return Params.of("values",
                Params.of("amount", amount, "per", "month", "month", month, "keeps", word(keeps), "end", end));
    }

    /** What the form of the total sends. */
    private static Params totalValues(String amount, String per, String month) {
        return Params.of("values", Params.of("amount", amount, "per", per, "month", month));
    }

    /** What the budget form that chooses its category sends. */
    private static Params budgetChosen(String category, String amount, String month) {
        return Params.of("values",
                Params.of("category", category, "amount", amount, "per", "month", "month", month, "keeps", "month"));
    }
}
