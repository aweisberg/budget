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

package budget.server;

import budget.core.app.Assistant;
import budget.core.model.AccountConfig;
import budget.core.model.AccountType;
import budget.core.model.Words;
import budget.core.store.OwnerOnly;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * Reads {@code core.yaml} strictly: an unknown, missing or duplicate key, a wrong type or a bad value stops with
 * a message naming the key and the line. {@code allowed_networks} is optional (default {@link AddressFilter#DEFAULT}),
 * and so is {@code assistant}, of which {@code program} is required; every other key is required.
 */
public final class ConfigLoader {
    public static final String FILE = "core.yaml";

    private static final Pattern ACCOUNT_ID = Pattern.compile("[a-z0-9-]{1,40}");
    private final Set<String> formatIds;
    private final YAMLMapper yaml = YAMLMapper.builder().build();

    public ConfigLoader(Set<String> formatIds) {
        this.formatIds = Set.copyOf(formatIds);
    }

    /** The example of 09 §4. */
    public static String starter() {
        try (InputStream in = Objects.requireNonNull(ConfigLoader.class.getResourceAsStream(FILE), FILE)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Reads {@code home/core.yaml}, first writing the starter file there if there is none. */
    public CoreConfig load(Path home) throws StartupException, IOException {
        Path file = home.resolve(FILE);
        if (!Files.exists(file)) {
            OwnerOnly.folder(home);
            Files.writeString(file, starter(), StandardCharsets.UTF_8);
        }
        return parse(Files.readString(file, StandardCharsets.UTF_8));
    }

    private sealed interface Node permits MapNode, ListNode, Scalar {
        int line();
    }

    private record MapNode(int line, Map<String, Node> entries, Map<String, Integer> keyLines) implements Node {}

    private record ListNode(int line, List<Node> items) implements Node {}

    private record Scalar(int line, JsonToken token, String text) implements Node {}

    private static StartupException error(int line, String message) {
        return new StartupException(FILE + " line " + line + ": " + message);
    }

    public CoreConfig parse(String text) throws StartupException {
        Node root;
        try (JsonParser p = yaml.createParser(text)) {
            if (p.nextToken() == null) {
                throw error(1, "the file is empty");
            }
            root = read(p);
        } catch (JacksonException e) {
            int line = e.getLocation() == null ? 1 : Math.max(1, e.getLocation().getLineNr());
            throw error(line, "not valid YAML: " + e.getOriginalMessage());
        }
        Fields top = new Fields(root, "", "listen", "allowed_networks", "accounts", "backup", "assistant");

        Fields listen = new Fields(top.get("listen"), "listen", "host", "port");
        Scalar host = listen.scalar("host", JsonToken.VALUE_STRING);
        if (!AddressFilter.isIpv4(host.text())) {
            throw error(host.line(), "listen.host must be an IPv4 address such as 0.0.0.0, not '" + host.text() + "'");
        }
        int port = listen.integer("port", 0, 65535);

        List<String> cidrs = AddressFilter.DEFAULT;
        Node networks = top.entries.get("allowed_networks");
        if (networks != null) {
            cidrs = new ArrayList<>();
            List<Node> items = list(networks, "allowed_networks");
            for (int i = 0; i < items.size(); i++) {
                String key = "allowed_networks[" + i + "]";
                Scalar s = scalar(items.get(i), key, JsonToken.VALUE_STRING);
                try {
                    new AddressFilter(List.of(s.text()));
                } catch (IllegalArgumentException e) {
                    throw error(s.line(), key + ": " + e.getMessage());
                }
                cidrs.add(s.text());
            }
        }

        List<AccountConfig> accounts = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        List<Node> items = list(top.get("accounts"), "accounts");
        for (int i = 0; i < items.size(); i++) {
            String key = "accounts[" + i + "]";
            Fields a = new Fields(items.get(i), key, "id", "name", "type", "format");
            Scalar id = a.scalar("id", JsonToken.VALUE_STRING);
            if (!ACCOUNT_ID.matcher(id.text()).matches()) {
                throw error(id.line(), key + ".id '" + id.text() + "' must match [a-z0-9-]{1,40}");
            }
            if (!ids.add(id.text())) {
                throw error(id.line(), key + ".id: duplicate account id '" + id.text() + "'");
            }
            Scalar name = a.scalar("name", JsonToken.VALUE_STRING);
            Scalar type = a.scalar("type", JsonToken.VALUE_STRING);
            List<String> types = Arrays.stream(AccountType.values()).map(Words::word).toList();
            if (!types.contains(type.text())) {
                throw error(type.line(), key + ".type '" + type.text() + "' is not one of " + String.join(", ", types));
            }
            Scalar format = a.scalar("format", JsonToken.VALUE_STRING);
            if (!formatIds.contains(format.text())) {
                throw error(format.line(), key + ".format: unknown format id '" + format.text() + "'; known: "
                        + String.join(", ", formatIds.stream().sorted().toList()));
            }
            accounts.add(new AccountConfig(id.text(), name.text(),
                    AccountType.valueOf(type.text().toUpperCase(Locale.ROOT)), format.text()));
        }

        Fields backup = new Fields(top.get("backup"), "backup", "hour", "keep_daily", "keep_monthly");
        return new CoreConfig(new CoreConfig.Listen(host.text(), port), new AddressFilter(cidrs), accounts,
                new CoreConfig.Backup(backup.integer("hour", 0, 23), backup.integer("keep_daily", 0, 10_000),
                        backup.integer("keep_monthly", 0, 10_000)),
                top.entries.containsKey("assistant") ? assistant(top.get("assistant")) : null);
    }

    private static CoreConfig.Assistant assistant(Node node) throws StartupException {
        Fields a = new Fields(node, "assistant", "program", "model", "effort", "timeout_seconds",
                "max_transactions");
        Scalar program = a.scalar("program", JsonToken.VALUE_STRING);
        if (program.text().isBlank()) {
            throw error(program.line(), "assistant.program must name the program to run");
        }
        Scalar model = a.has("model") ? a.scalar("model", JsonToken.VALUE_STRING) : null;
        if (model != null && model.text().isBlank()) {
            throw error(model.line(), "assistant.model must name a model; leave the key out for "
                    + CoreConfig.Assistant.MODEL);
        }
        Scalar effort = a.has("effort") ? a.scalar("effort", JsonToken.VALUE_STRING) : null;
        if (effort != null && !Assistant.EFFORTS.contains(effort.text())) {
            throw error(effort.line(), "assistant.effort '" + effort.text() + "' is not one of "
                    + String.join(", ", Assistant.EFFORTS));
        }
        return new CoreConfig.Assistant(program.text(),
                model == null ? CoreConfig.Assistant.MODEL : model.text(),
                effort == null ? CoreConfig.Assistant.EFFORT : effort.text(),
                a.has("timeout_seconds") ? a.integer("timeout_seconds", Assistant.SECONDS)
                        : CoreConfig.Assistant.TIMEOUT_SECONDS,
                a.has("max_transactions") ? a.integer("max_transactions", Assistant.TRANSACTIONS)
                        : CoreConfig.Assistant.MAX_TRANSACTIONS);
    }

    /** A mapping with exactly the keys allowed: an unknown one is an error, a missing one when asked for. */
    private static final class Fields {
        final MapNode node;
        final String path;
        final Map<String, Node> entries;

        Fields(Node node, String path, String... allowed) throws StartupException {
            if (!(node instanceof MapNode m)) {
                throw error(node.line(), (path.isEmpty() ? "the file" : path) + " must be a mapping");
            }
            this.node = m;
            this.path = path;
            this.entries = m.entries();
            List<String> keys = List.of(allowed);
            for (String key : entries.keySet()) {
                if (!keys.contains(key)) {
                    throw error(m.keyLines().get(key), "unknown key '" + key + "'"
                            + (path.isEmpty() ? "" : " in " + path) + "; allowed: " + String.join(", ", keys));
                }
            }
        }

        String name(String key) {
            return path.isEmpty() ? key : path + "." + key;
        }

        boolean has(String key) {
            return entries.containsKey(key);
        }

        Node get(String key) throws StartupException {
            Node n = entries.get(key);
            if (n == null) {
                throw error(node.line(), "missing key '" + name(key) + "'");
            }
            return n;
        }

        Scalar scalar(String key, JsonToken kind) throws StartupException {
            return ConfigLoader.scalar(get(key), name(key), kind);
        }

        int integer(String key, Assistant.Bounds bounds) throws StartupException {
            return integer(key, bounds.least(), bounds.most());
        }

        int integer(String key, int min, int max) throws StartupException {
            Scalar s = scalar(key, JsonToken.VALUE_NUMBER_INT);
            long v;
            try {
                v = Long.parseLong(s.text());
            } catch (NumberFormatException e) {
                v = Long.MAX_VALUE;
            }
            if (v < min || v > max) {
                throw error(s.line(), name(key) + " " + s.text() + " is out of range " + min + " to " + max);
            }
            return (int) v;
        }
    }

    /** {@code kind} is the token wanted: text or a whole number. */
    private static Scalar scalar(Node node, String key, JsonToken kind) throws StartupException {
        if (!(node instanceof Scalar s) || s.token() != kind) {
            throw error(node.line(), key + " must be " + (kind == JsonToken.VALUE_STRING ? "text" : "a whole number"));
        }
        return s;
    }

    private static List<Node> list(Node node, String key) throws StartupException {
        if (!(node instanceof ListNode l)) {
            throw error(node.line(), key + " must be a list");
        }
        return l.items();
    }

    private static Node read(JsonParser p) throws StartupException {
        int line = p.currentTokenLocation().getLineNr();
        JsonToken token = p.currentToken();
        if (token == JsonToken.START_OBJECT) {
            Map<String, Node> entries = new LinkedHashMap<>();
            Map<String, Integer> keyLines = new LinkedHashMap<>();
            while (p.nextToken() == JsonToken.PROPERTY_NAME) {
                String key = p.currentName();
                int keyLine = p.currentTokenLocation().getLineNr();
                p.nextToken();
                if (entries.putIfAbsent(key, read(p)) != null) {
                    throw error(keyLine, "duplicate key '" + key + "'");
                }
                keyLines.put(key, keyLine);
            }
            return new MapNode(line, entries, keyLines);
        }
        if (token == JsonToken.START_ARRAY) {
            List<Node> items = new ArrayList<>();
            while (p.nextToken() != JsonToken.END_ARRAY) {
                items.add(read(p));
            }
            return new ListNode(line, items);
        }
        return new Scalar(line, token, p.getString());
    }
}
