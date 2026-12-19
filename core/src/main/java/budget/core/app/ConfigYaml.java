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

import static budget.core.model.Words.word;

import budget.core.app.ConfigDocument.BudgetEntry;
import budget.core.app.ConfigDocument.CategoryEntry;
import budget.core.app.ConfigDocument.DecisionEntry;
import budget.core.app.DecisionService.Setting;
import budget.core.app.ConfigDocument.RuleEntry;
import budget.core.budget.Keeps;
import budget.core.budget.PlanTotal;
import budget.core.classify.CategoryKind;
import budget.core.classify.CategorySpec;
import budget.core.classify.Condition;
import budget.core.classify.Condition.TextMatch;
import budget.core.classify.Field;
import budget.core.classify.InvalidRule;
import budget.core.classify.RuleSpec;
import budget.core.model.Money;
import budget.core.model.TxnKey;
import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * The one writer and reader of the authored-data file (04 §4): a {@link ConfigDocument} as YAML.
 *
 * <p>Writing is exact, so that the same document always gives the same bytes: keys in a fixed order, every
 * text in double quotes, one line for each category, budget row and condition, no anchors and no tags.
 * A key whose value is nothing (a rule's note, a decision's category) is left out.
 *
 * <p>Reading is strict and reports everything it finds wrong, each with its path in the document, such as
 * {@code rules[3].conditions[0].op}: an unknown or repeated key, a wrong type, a version other than 1, two
 * categories with one name (ignoring case), a name no category of the file has, a rule that could not be
 * saved, a budget for a category that is not an expense category, a bad month or amount, two budget rows for
 * one category and month, two totals for one month, two decisions for one transaction. {@code categories},
 * {@code rules}, {@code plan} and {@code budgets} must be there, since the file states the whole of each;
 * {@code decisions} may be left out.
 */
public final class ConfigYaml {
    /** The path of a problem with the file as a whole. */
    public static final String FILE = "";

    private static final DateTimeFormatter GENERATED = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm");
    private static final Pattern MONTH = Pattern.compile("\\d{4}-\\d{2}");
    private static final YAMLMapper YAML = YAMLMapper.builder().build();

    private static final String HEADER = """
            # Budget: everything you have authored. Generated %s.
            #
            # Categories, rules, the plan, budgets and the decisions made by hand, with categories referred to
            # by name.
            # To change things in bulk, edit this file and choose "Apply a file" in the client: it shows what
            # would change, and nothing is written until you confirm.
            """;

    private static final String MEANING = """
            #
            # What applying this file means:
            # - categories, rules, plan and budgets are whole lists. A category that is left out is archived,
            #   never deleted. To rename one, change its name wherever the file has it and leave its group,
            #   kind and order alone: a new name with the group, kind and order of a name that is gone is a
            #   rename.
            # - rules are tested in the order written. A rule that is left out is deleted.
            # - a row of the plan gives the total that may be spent in a month, from its month on until a
            #   later row. What the budgets do not take of it is discretionary. A row that is left out is
            #   removed, and a plan with no row is written "plan: []".
            # - a budget row gives the monthly amount from its start month on; amount: null ends the budget.
            #   keeps says what becomes of what a month leaves, or overspends: month, the budget keeps
            #   none of it; year, it stays in the budget until December; always, it stays for good.
            #   A category all of whose rows are left out has its budget ended from the current month, so past
            #   months keep their numbers. Where only some of its rows are left out, those rows are removed.
            # - decisions touch only the transactions listed; one listed with its key alone is cleared.
            #   excluded names the reason, a category of kind excluded, of a transaction that is left out of
            #   spending and budgets. It is beside the category, which the transaction keeps.
            # - a condition of a rule tests description, merchant or account, and its value is text.
            #
            # Amounts: a total and a budget amount are money, "400.00".
            """;

    private ConfigYaml() {}

    /** One thing wrong with a file: where, as a path in the document, and why, in words fit to show. */
    public record Problem(String path, String message) {}

    public sealed interface Read {
        record Valid(ConfigDocument document) implements Read {}

        /** At least one problem, in the order of the file's sections. */
        record Invalid(List<Problem> problems) implements Read {
            public Invalid {
                problems = List.copyOf(problems);
            }
        }
    }

    // Writing ----------------------------------------------------------------------------------------------

    /** The document as a file. {@code generated} is local time and only goes into the comment at the top. */
    public static String write(ConfigDocument doc, LocalDateTime generated) {
        StringBuilder out = new StringBuilder(HEADER.formatted(GENERATED.format(generated))).append(MEANING);
        out.append("version: ").append(ConfigDocument.VERSION).append('\n');
        section(out, "categories", doc.categories(), ConfigYaml::category);
        section(out, "rules", doc.rules(), ConfigYaml::rule);
        section(out, "plan", doc.plan(), ConfigYaml::total);
        section(out, "budgets", doc.budgets(), ConfigYaml::budget);
        section(out, "decisions", doc.decisions(), ConfigYaml::decision);
        return out.toString();
    }

    private static <T> void section(StringBuilder out, String name, List<T> entries, Function<T, String> entry) {
        out.append('\n').append(name).append(entries.isEmpty() ? ": []\n" : ":\n");
        entries.forEach(e -> out.append(entry.apply(e)));
    }

    private static String category(CategoryEntry c) {
        return "  - {name: " + quoted(c.name()) + ", group: " + quoted(c.spec().group()) + ", kind: "
                + quoted(word(c.spec().kind())) + ", order: " + c.spec().sortOrder() + ", archived: " + c.archived()
                + "}\n";
    }

    private static String rule(RuleEntry r) {
        StringBuilder out = new StringBuilder("  - conditions:\n");
        r.conditions().forEach(c -> out.append("      - ").append(condition(c)).append('\n'));
        optional(out, "category", r.category());
        optional(out, "merchant", r.merchantName());
        optional(out, "note", r.note());
        return out.append("    enabled: ").append(r.enabled()).append('\n').toString();
    }

    private static String condition(Condition c) {
        return "{field: " + quoted(c.field().tag()) + ", op: " + quoted(c.operator()) + ", value: "
                + quoted(c.value()) + "}";
    }

    private static String total(PlanTotal t) {
        return "  - {from: " + quoted(t.startMonth().toString()) + ", total: "
                + quoted(Money.toDecimal(t.amountCents())) + "}\n";
    }

    private static String budget(BudgetEntry b) {
        return "  - {category: " + quoted(b.category()) + ", start: " + quoted(b.startMonth().toString())
                + ", amount: " + (b.amountCents() == null ? "null"
                        : quoted(Money.toDecimal(b.amountCents())) + ", keeps: " + quoted(word(b.keeps()))) + "}\n";
    }

    private static String decision(DecisionEntry d) {
        StringBuilder out = new StringBuilder("  - key: ").append(quoted(d.txnKey())).append('\n');
        optional(out, "category", d.category());
        optional(out, "excluded", d.excluded());
        optional(out, "merchant", d.merchant());
        optional(out, "note", d.note());
        if (d.hiddenCount() != 0) {
            out.append("    hidden: ").append(d.hiddenCount()).append('\n');
        }
        if (d.spreadMonths() != null) {
            out.append("    spread: ").append(d.spreadMonths()).append('\n');
        }
        return out.toString();
    }

    private static void optional(StringBuilder out, String key, String value) {
        if (value != null) {
            out.append("    ").append(key).append(": ").append(quoted(value)).append('\n');
        }
    }

    private static final char LINE_SEPARATOR = '\u2028';
    private static final char PARAGRAPH_SEPARATOR = '\u2029';
    private static final char BYTE_ORDER_MARK = '\uFEFF';
    /** The first of the two code points at the end of the plane that are no character. */
    private static final char FIRST_NONCHARACTER = '\uFFFE';

    /** A YAML double-quoted scalar: whatever could end the line or the quotes, or does not print, is escaped. */
    private static String quoted(String s) {
        StringBuilder out = new StringBuilder(s.length() + 2).append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    boolean plain = c >= 0x20 && c < 0x7f || c > 0x9f && c != LINE_SEPARATOR
                            && c != PARAGRAPH_SEPARATOR && c != BYTE_ORDER_MARK && c < FIRST_NONCHARACTER;
                    out.append(plain ? String.valueOf(c) : "\\u%04x".formatted((int) c));
                }
            }
        }
        return out.append('"').toString();
    }

    // Reading ----------------------------------------------------------------------------------------------

    public static Read read(String text) {
        Node root;
        try (JsonParser p = YAML.createParser(text)) {
            if (p.nextToken() == null) {
                return new Read.Invalid(List.of(new Problem(FILE, "The file is empty.")));
            }
            root = node(p);
        } catch (JacksonException e) {
            int line = e.getLocation() == null ? 1 : Math.max(1, e.getLocation().getLineNr());
            return new Read.Invalid(List.of(new Problem("line " + line, "This is not valid YAML: "
                    + e.getOriginalMessage())));
        }
        Reader reader = new Reader();
        ConfigDocument document = reader.document(root);
        return reader.problems.isEmpty() ? new Read.Valid(document) : new Read.Invalid(reader.problems);
    }

    private sealed interface Node {}

    /** {@code repeated} are the keys written more than once; the first value of each is kept. */
    private record MapNode(Map<String, Node> entries, Set<String> repeated) implements Node {}

    private record ListNode(List<Node> items) implements Node {}

    /** A value as YAML reads it: what kind of value it is, and its text. */
    private record Scalar(JsonToken token, String text) implements Node {
        boolean isNull() {
            return token == JsonToken.VALUE_NULL;
        }
    }

    private static Node node(JsonParser p) {
        JsonToken token = p.currentToken();
        if (token == JsonToken.START_OBJECT) {
            Map<String, Node> entries = new LinkedHashMap<>();
            Set<String> repeated = new HashSet<>();
            while (p.nextToken() == JsonToken.PROPERTY_NAME) {
                String key = p.currentName();
                p.nextToken();
                if (entries.putIfAbsent(key, node(p)) != null) {
                    repeated.add(key);
                }
            }
            return new MapNode(entries, repeated);
        }
        if (token == JsonToken.START_ARRAY) {
            List<Node> items = new ArrayList<>();
            while (p.nextToken() != JsonToken.END_ARRAY) {
                items.add(node(p));
            }
            return new ListNode(items);
        }
        return new Scalar(token, p.getString());
    }

    /** Reads one file, noting every problem and going on, so that one reading reports them all. */
    private static final class Reader {
        /** Stands for a rule's conditions where only their number matters. */
        private static final List<Condition> SOME =
                List.of(new TextMatch(Field.DESCRIPTION, Condition.TextOp.CONTAINS, "some"));

        final List<Problem> problems = new ArrayList<>();
        /** The file's categories by name, ignoring case: the name as the file spells it, and its kind if readable. */
        private final Map<String, String> names = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        private final Map<String, CategoryKind> kinds = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        private final Set<YearMonth> totals = new HashSet<>();
        private final Set<String> budgetRows = new HashSet<>();
        private final Set<String> decided = new HashSet<>();

        ConfigDocument document(Node root) {
            MapNode top = mapping(root, FILE, "version", "categories", "rules", "plan", "budgets", "decisions");
            if (top == null) {
                return null;
            }
            version(top);
            // Categories first: the other sections refer to them.
            List<CategoryEntry> categories = section(top, "categories", true, this::category);
            List<RuleEntry> rules = section(top, "rules", true, this::rule);
            List<PlanTotal> plan = section(top, "plan", true, this::total);
            List<BudgetEntry> budgets = section(top, "budgets", true, this::budget);
            List<DecisionEntry> decisions = section(top, "decisions", false, this::decision);
            return new ConfigDocument(categories, rules, plan, budgets, decisions);
        }

        private void version(MapNode top) {
            Scalar version = scalar(top, "version", FILE);
            if (!has(top, "version")) {
                problem("version", "The file must say “version: " + ConfigDocument.VERSION + "”.");
            } else if (version != null && (version.token() != JsonToken.VALUE_NUMBER_INT
                    || !version.text().equals(Integer.toString(ConfigDocument.VERSION)))) {
                problem("version", "This core reads version " + ConfigDocument.VERSION + " of this file, and the "
                        + "file says version " + version.text() + ".");
            }
        }

        private interface EntryReader<T> {
            /** The entry, or anything at all once a problem with it is noted. */
            T read(Node node, String path);
        }

        /** The entries of a section that have no problem, in the order written. */
        private <T> List<T> section(MapNode top, String name, boolean required, EntryReader<T> reader) {
            if (required && !has(top, name)) {
                problem(name, "The file must have this list, since it states the whole of it. An empty one is "
                        + "written “" + name + ": []”.");
            }
            List<Node> items = items(top, name, FILE);
            List<T> out = new ArrayList<>();
            for (int i = 0; items != null && i < items.size(); i++) {
                int before = problems.size();
                T entry = reader.read(items.get(i), name + "[" + i + "]");
                if (problems.size() == before) {
                    out.add(entry);
                }
            }
            return out;
        }

        private CategoryEntry category(Node node, String path) {
            MapNode m = mapping(node, path, "name", "group", "kind", "order", "archived");
            if (m == null) {
                return null;
            }
            String name = text(m, "name", path);
            if (!has(m, "name") || name != null && name.isBlank()) {
                problem(path + ".name", "A category needs a name.");
            } else if (name != null && names.putIfAbsent(name.strip(), name.strip()) != null) {
                problem(path + ".name", "Two categories are named “" + names.get(name.strip())
                        + "”. Names must differ by more than capitals.");
            }
            String word = text(m, "kind", path);
            CategoryKind kind = Arrays.stream(CategoryKind.values()).filter(k -> word(k).equals(word)).findFirst()
                    .orElse(null);
            if (!has(m, "kind") || word != null && kind == null) {
                problem(path + ".kind", "A category's kind is expense, transfer or excluded.");
            } else if (name != null && kind != null) {
                kinds.putIfAbsent(name.strip(), kind);
            }
            String group = text(m, "group", path);
            Integer order = whole(m, "order", path);
            Boolean archived = bool(m, "archived", path);
            return name == null || name.isBlank() || kind == null ? null : new CategoryEntry(
                    new CategorySpec(name, group, kind, order == null ? 0 : order), Boolean.TRUE.equals(archived));
        }

        private RuleEntry rule(Node node, String path) {
            MapNode m = mapping(node, path, "conditions", "category", "merchant", "note", "enabled");
            if (m == null) {
                return null;
            }
            List<Node> items = items(m, "conditions", path);
            List<Condition> conditions = new ArrayList<>();
            for (int i = 0; items != null && i < items.size(); i++) {
                Condition c = condition(items.get(i), path + ".conditions[" + i + "]");
                if (c != null) {
                    conditions.add(c);
                }
            }
            String category = category(m, "category", path);
            String merchant = text(m, "merchant", path);
            String note = text(m, "note", path);
            Boolean enabled = bool(m, "enabled", path);
            boolean none = items != null && items.isEmpty();
            try {
                // What a rule itself refuses: no conditions, and setting neither a category nor a merchant name.
                RuleSpec spec = new RuleSpec(none ? List.of() : SOME, has(m, "category") ? 0L : null, merchant, note);
                return new RuleEntry(conditions, category, spec.merchantName(), spec.note(),
                        !Boolean.FALSE.equals(enabled));
            } catch (InvalidRule e) {
                problem(none ? path + ".conditions" : path, e.getMessage());
                return null;
            }
        }

        private Condition condition(Node node, String path) {
            if (!(node instanceof MapNode m)) {
                problem(path, "A condition is written {field: …, op: …, value: …}.");
                return null;
            }
            repeated(m, path);
            String tag = text(m, "field", path);
            String op = text(m, "op", path);
            if (tag == null || op == null) {
                if (!has(m, "field") || !has(m, "op")) {
                    problem(path, "Each condition needs a field and an op.");
                }
                return null;
            }
            Field field;
            try {
                field = Field.parse(tag);
            } catch (InvalidRule e) {
                problem(path + ".field", e.getMessage());
                return null;
            }
            try {
                field.requireOperator(op);
            } catch (InvalidRule e) {
                problem(path + ".op", e.getMessage());
                return null;
            }
            List<String> keys = List.of("field", "op", "value");
            String shape = "A condition is written with a field, an op and a value, and nothing else.";
            int before = problems.size();
            m.entries().keySet().stream().filter(key -> !keys.contains(key))
                    .forEach(key -> problem(path + "." + key, shape));
            keys.stream().filter(key -> !has(m, key)).forEach(key -> problem(path + "." + key, shape));
            if (problems.size() > before) {
                return null;
            }
            if (!(m.entries().get("value") instanceof Scalar s) || s.token() != JsonToken.VALUE_STRING) {
                problem(path + ".value", "The value of a condition on " + field.tag() + " is text. Put it in "
                        + "quotes if it reads as a number.");
                return null;
            }
            try {
                return Condition.text(field, op, s.text());
            } catch (InvalidRule e) {
                problem(path + ".value", e.getMessage());
                return null;
            }
        }

        private PlanTotal total(Node node, String path) {
            MapNode m = mapping(node, path, "from", "total");
            if (m == null) {
                return null;
            }
            YearMonth from = month(m, "from", path);
            Long total = money(m, "total", path);
            if (!has(m, "total")) {
                problem(path + ".total", "A row of the plan says its total for a month, such as \"6000.00\".");
            } else if (total != null && total < 0) {
                problem(path + ".total", PlanTotal.NEGATIVE);
            }
            if (from == null || total == null || total < 0) {
                return null;
            }
            if (!totals.add(from)) {
                problem(path + ".from", "Two rows of the plan start in " + from + ".");
            }
            return new PlanTotal(from, total);
        }

        /** The month under the key; null, with a problem, when the key is not there or holds no month. */
        private YearMonth month(MapNode m, String key, String path) {
            String written = text(m, key, path);
            YearMonth month = written == null ? null : month(written);
            if (!has(m, key) || written != null && month == null) {
                problem(join(path, key), "A month is written as a year and a month in quotes, such as \"2026-03\".");
            }
            return month;
        }

        private BudgetEntry budget(Node node, String path) {
            MapNode m = mapping(node, path, "category", "start", "amount", "keeps");
            if (m == null) {
                return null;
            }
            String category = category(m, "category", path);
            if (!has(m, "category")) {
                problem(path + ".category", "A budget row names its category.");
            } else if (category != null && kinds.getOrDefault(category, CategoryKind.EXPENSE) != CategoryKind.EXPENSE) {
                problem(path + ".category", "Only an expense category can have a budget, and “" + category
                        + "” is not one.");
            }
            YearMonth start = month(m, "start", path);
            Long amount = money(m, "amount", path);
            if (!m.entries().containsKey("amount")) {
                problem(path + ".amount", "A budget row says its amount, such as \"400.00\", or null to end the "
                        + "budget.");
            } else if (amount != null && amount < 0) {
                problem(path + ".amount", "A budget cannot be less than zero.");
            }
            Keeps keeps = keeps(m, path);
            if (category == null || start == null) {
                return null;
            }
            if (!budgetRows.add(category.toLowerCase(Locale.ROOT) + " " + start)) {
                problem(path + ".start", "“" + category + "” has two budget rows that start in " + start + ".");
            }
            return new BudgetEntry(category, start, amount, keeps);
        }

        /** What the row's budget keeps; a row that does not say keeps nothing past the month. */
        private Keeps keeps(MapNode m, String path) {
            String written = text(m, "keeps", path);
            for (Keeps k : Keeps.values()) {
                if (word(k).equals(written)) {
                    return k;
                }
            }
            if (written != null) {
                problem(path + ".keeps", "What a budget keeps is month, year or always.");
            }
            return Keeps.MONTH;
        }

        private static YearMonth month(String written) {
            try {
                return MONTH.matcher(written).matches() ? YearMonth.parse(written) : null;
            } catch (DateTimeException e) {
                return null;
            }
        }

        private DecisionEntry decision(Node node, String path) {
            MapNode m = mapping(node, path, "key", "category", "excluded", "merchant", "note", "hidden",
                    "spread");
            if (m == null) {
                return null;
            }
            String key = text(m, "key", path);
            if (!has(m, "key") || key != null && !isKey(key)) {
                problem(path + ".key", "A decision names its transaction by its key: the letter t, then 24 small "
                        + "letters and digits.");
            } else if (key != null && !decided.add(key)) {
                problem(path + ".key", "This transaction is listed twice.");
            }
            String category = category(m, "category", path);
            String excluded = category(m, "excluded", path);
            if (excluded != null && kinds.get(excluded) != CategoryKind.EXCLUDED) {
                problem(path + ".excluded", "The category “" + excluded + "” is not of kind excluded, so it is no "
                        + "reason to exclude a transaction.");
            }
            String merchant = text(m, "merchant", path);
            String note = text(m, "note", path);
            Integer hidden = whole(m, "hidden", path);
            if (hidden != null && hidden < 0) {
                problem(path + ".hidden", "The number of hidden copies cannot be less than zero.");
            }
            Integer spread = whole(m, "spread", path);
            if (spread != null && !Setting.Spread.allowed(spread)) {
                problem(path + ".spread", Setting.Spread.REFUSAL);
            }
            return key == null ? null : new DecisionEntry(key, category, excluded, blankToNull(merchant),
                    blankToNull(note), hidden == null ? 0 : hidden, spread);
        }

        private static boolean isKey(String key) {
            try {
                TxnKey.parse(key);
                return true;
            } catch (IllegalArgumentException e) {
                return false;
            }
        }

        // The pieces. Each returns null where the value is absent, null or wrong, and notes the problem when wrong.

        /** The mapping with only {@code keys}, each at most once; null when the node is not a mapping. */
        private MapNode mapping(Node node, String path, String... keys) {
            if (!(node instanceof MapNode m)) {
                problem(path, path.equals(FILE) ? "The file is a mapping that starts with “version: 1”."
                        : "This is a mapping with the keys " + String.join(", ", keys) + ".");
                return null;
            }
            List<String> allowed = List.of(keys);
            m.entries().keySet().stream().filter(key -> !allowed.contains(key)).forEach(key -> problem(
                    join(path, key), "There is no key “" + key + "” here. The keys are " + String.join(", ", keys)
                            + "."));
            repeated(m, path);
            return m;
        }

        private void repeated(MapNode m, String path) {
            m.repeated().stream().sorted().forEach(key -> problem(join(path, key), "This key is written twice."));
        }

        /** Whether the key is there with a value that is not null. */
        private static boolean has(MapNode m, String key) {
            Node node = m.entries().get(key);
            return node != null && !(node instanceof Scalar s && s.isNull());
        }

        /** The items of the list at {@code key}: none when it is absent, null when it is not a list. */
        private List<Node> items(MapNode m, String key, String path) {
            if (!has(m, key)) {
                return List.of();
            }
            if (m.entries().get(key) instanceof ListNode list) {
                return list.items();
            }
            problem(join(path, key), "This is a list.");
            return null;
        }

        private Scalar scalar(MapNode m, String key, String path) {
            if (!has(m, key)) {
                return null;
            }
            if (m.entries().get(key) instanceof Scalar s) {
                return s;
            }
            problem(join(path, key), "This is a single value, not a list or a mapping.");
            return null;
        }

        private String text(MapNode m, String key, String path) {
            Scalar s = scalar(m, key, path);
            if (s == null || s.token() == JsonToken.VALUE_STRING) {
                return s == null ? null : s.text();
            }
            problem(join(path, key), "This is text. Put it in quotes if it reads as a number, true, false or null.");
            return null;
        }

        private Integer whole(MapNode m, String key, String path) {
            Scalar s = scalar(m, key, path);
            if (s == null) {
                return null;
            }
            try {
                if (s.token() == JsonToken.VALUE_NUMBER_INT) {
                    return Integer.valueOf(s.text());
                }
            } catch (NumberFormatException e) {
                // too long: the problem below
            }
            problem(join(path, key), "This is a whole number.");
            return null;
        }

        private Boolean bool(MapNode m, String key, String path) {
            Scalar s = scalar(m, key, path);
            if (s == null || s.token() == JsonToken.VALUE_TRUE || s.token() == JsonToken.VALUE_FALSE) {
                return s == null ? null : s.token() == JsonToken.VALUE_TRUE;
            }
            problem(join(path, key), "This is true or false.");
            return null;
        }

        /** Money as text, {@code "400.00"}; a plain number with at most two decimals is taken too. */
        private Long money(MapNode m, String key, String path) {
            Scalar s = scalar(m, key, path);
            if (s == null) {
                return null;
            }
            try {
                if (s.token() == JsonToken.VALUE_STRING || s.token() == JsonToken.VALUE_NUMBER_INT
                        || s.token() == JsonToken.VALUE_NUMBER_FLOAT) {
                    return new BigDecimal(s.text().strip()).movePointRight(2).longValueExact();
                }
            } catch (ArithmeticException | NumberFormatException e) {
                // not money: the problem below
            }
            problem(join(path, key), "An amount is written with two decimals in quotes, such as \"400.00\".");
            return null;
        }

        /** The category a key names, spelled as the file's own category spells it; a problem if none has the name. */
        private String category(MapNode m, String key, String path) {
            String name = text(m, key, path);
            if (name == null) {
                return null;
            }
            String defined = names.get(name.strip());
            if (defined == null) {
                problem(join(path, key), "The file has no category “" + name.strip() + "”. Every category that is "
                        + "referred to is listed under categories.");
            }
            return defined;
        }

        private void problem(String path, String message) {
            problems.add(new Problem(path, message));
        }

        private static String join(String path, String key) {
            return path.isEmpty() ? key : path + "." + key;
        }

        private static String blankToNull(String s) {
            return s == null || s.isBlank() ? null : s.strip();
        }
    }
}
