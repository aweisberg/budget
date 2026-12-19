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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

import budget.core.view.ProtocolJson;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

/**
 * Golden request and response pairs in {@code protocol/golden/}. With {@code -Dbudget.golden.update=true} the
 * files are rewritten instead of compared.
 */
final class Golden {
    static final String UPDATE = "budget.golden.update";
    private static final int WIDTH = 120;
    private static final ProtocolJson JSON = new ProtocolJson();

    private Golden() {}

    static Path dir() {
        return Path.of(System.getProperty("budget.repo.root", ".")).resolve("protocol/golden");
    }

    /** Runs the request through the dispatcher and compares both files of the pair. */
    static void check(JsonRpcDispatcher dispatcher, String name, String request) {
        compare(name + ".request.json", pretty(request));
        compare(name + ".response.json", pretty(dispatcher.handle(request)));
    }

    private static void compare(String file, String expected) {
        Path path = dir().resolve(file);
        try {
            if (Boolean.getBoolean(UPDATE)) {
                if (!Files.exists(path) || !Files.readString(path, StandardCharsets.UTF_8).equals(expected)) {
                    Files.createDirectories(path.getParent());
                    Files.writeString(path, expected, StandardCharsets.UTF_8);
                }
                return;
            }
            if (!Files.exists(path)) {
                fail("missing golden file protocol/golden/" + file + "; run scripts/dev/update-golden (sets -D"
                        + UPDATE + "=true) to write it");
            }
            assertEquals(expected, Files.readString(path, StandardCharsets.UTF_8), "protocol/golden/" + file
                    + " differs; if the change is intended run scripts/dev/update-golden (-D" + UPDATE + "=true)");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Pretty JSON with a final newline; text that is not JSON (the parse error case) is kept as is. */
    static String pretty(String json) {
        try {
            return pretty(JSON.readTree(json));
        } catch (JacksonException e) {
            return json + "\n";
        }
    }

    /** Two-space indent, keys in the order written, a container on one line when it fits in 120 columns. */
    static String pretty(JsonNode node) {
        StringBuilder sb = new StringBuilder();
        write(sb, node, 0, 0);
        return sb.append('\n').toString();
    }

    private static void write(StringBuilder sb, JsonNode node, int indent, int used) {
        String flat = flat(node);
        if (!node.isContainer() || node.isEmpty() || used + flat.length() + 1 <= WIDTH) {
            sb.append(flat);
            return;
        }
        String pad = " ".repeat(indent + 2);
        sb.append(node.isObject() ? "{\n" : "[\n");
        List<Map.Entry<String, JsonNode>> children = new ArrayList<>();
        if (node.isObject()) {
            children.addAll(node.properties());
        } else {
            node.forEach(c -> children.add(Map.entry("", c)));
        }
        for (int i = 0; i < children.size(); i++) {
            String key = node.isObject() ? JSON.write(children.get(i).getKey()) + ": " : "";
            sb.append(pad).append(key);
            write(sb, children.get(i).getValue(), indent + 2, indent + 2 + key.length());
            sb.append(i + 1 < children.size() ? ",\n" : "\n");
        }
        sb.append(" ".repeat(indent)).append(node.isObject() ? '}' : ']');
    }

    private static String flat(JsonNode node) {
        if (!node.isContainer()) {
            return JSON.write(node);
        }
        List<String> parts = new ArrayList<>();
        if (node.isObject()) {
            node.properties().forEach(e -> parts.add(JSON.write(e.getKey()) + ": " + flat(e.getValue())));
            return "{" + String.join(", ", parts) + "}";
        }
        node.forEach(c -> parts.add(flat(c)));
        return "[" + String.join(", ", parts) + "]";
    }
}
