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

package budget.pki;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The inputs in {@code pki.yaml}. The module has no YAML library, so {@link #parse} reads exactly this
 * shape: nested block mappings, lists either as {@code [a, b]} or as {@code - a} lines, {@code #} comments.
 */
public record PkiConfig(List<String> names, List<InetAddress> ips, int port, List<String> clients) {
    public static final String FILE = "pki.yaml";

    private static final Pattern LABEL = Pattern.compile("[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?");
    private static final Pattern CLIENT = Pattern.compile("[a-z0-9-]{1,40}");
    private static final Pattern IPV4 = Pattern.compile("\\d{1,3}(\\.\\d{1,3}){3}");

    public PkiConfig {
        names = List.copyOf(names);
        ips = List.copyOf(ips);
        clients = List.copyOf(clients);
    }

    public static PkiConfig read(Path file) throws PkiException, IOException {
        try {
            return parse(Files.readString(file, StandardCharsets.UTF_8));
        } catch (NoSuchFileException e) {
            throw new PkiException("no " + FILE + " at " + file);
        }
    }

    public static PkiConfig parse(String text) throws PkiException {
        Map<String, Object> top = new Parser(text).document();
        only(top, "", Set.of("server", "clients"));
        if (!(top.get("server") instanceof Map<?, ?> rawServer)) {
            throw new PkiException(FILE + ": server must be a mapping with names");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> server = (Map<String, Object>) rawServer;
        only(server, "server.", Set.of("names", "ips", "port"));

        List<String> names = list(server, "server.names");
        if (names.isEmpty()) {
            throw new PkiException(FILE + ": server.names is missing or empty");
        }
        for (String name : names) {
            if (!isHostName(name)) {
                throw new PkiException(FILE + ": server.names: '" + name + "' is not a host name");
            }
        }
        List<InetAddress> ips = new ArrayList<>();
        for (String ip : list(server, "server.ips")) {
            ips.add(ipLiteral(ip));
        }
        int port = port(server.get("port"));
        List<String> clients = list(top, "clients");
        for (String client : clients) {
            if (!isClientName(client)) {
                throw new PkiException(FILE + ": clients: '" + client + "' is not a client name ([a-z0-9-]{1,40})");
            }
        }
        return new PkiConfig(names, ips, port, clients);
    }

    public static boolean isClientName(String name) {
        return CLIENT.matcher(name).matches();
    }

    static boolean isHostName(String name) {
        if (name.length() > 253 || name.endsWith(".")) {
            return false;
        }
        String[] labels = name.split("\\.", -1);
        for (String label : labels) {
            if (!LABEL.matcher(label).matches()) {
                return false;
            }
        }
        return !labels[labels.length - 1].chars().allMatch(Character::isDigit);
    }

    private static InetAddress ipLiteral(String ip) throws PkiException {
        try {
            if (ip.contains(":")) {
                return Inet6Address.ofLiteral(ip);
            }
            if (IPV4.matcher(ip).matches()) {
                return Inet4Address.ofLiteral(ip);
            }
        } catch (IllegalArgumentException e) {
            // falls through to the error below
        }
        throw new PkiException(FILE + ": server.ips: '" + ip + "' is not an IP address");
    }

    private static int port(Object value) throws PkiException {
        if (value == null) {
            return 8443;
        }
        if (value instanceof String s && s.matches("\\d{1,5}")) {
            int port = Integer.parseInt(s);
            if (port >= 1 && port <= 65535) {
                return port;
            }
        }
        throw new PkiException(FILE + ": server.port must be a number from 1 to 65535");
    }

    private static void only(Map<String, Object> map, String prefix, Set<String> keys) throws PkiException {
        for (String key : map.keySet()) {
            if (!keys.contains(key)) {
                throw new PkiException(FILE + ": unknown key " + prefix + key);
            }
        }
    }

    private static List<String> list(Map<String, Object> map, String path) throws PkiException {
        Object value = map.get(path.substring(path.lastIndexOf('.') + 1));
        if (value == null || "".equals(value)) {
            return List.of();
        }
        if (value instanceof List<?> items) {
            return items.stream().map(String.class::cast).toList();
        }
        throw new PkiException(FILE + ": " + path + " must be a list");
    }

    private record Line(int number, int indent, String text) {}

    private static final class Parser {
        private final List<Line> lines = new ArrayList<>();
        private int next;

        Parser(String text) throws PkiException {
            String[] raw = text.split("\r?\n", -1);
            for (int i = 0; i < raw.length; i++) {
                String line = raw[i].replaceFirst("(^|\\s)#.*$", "").stripTrailing();
                if (line.isBlank()) {
                    continue;
                }
                int indent = 0;
                while (line.charAt(indent) == ' ') {
                    indent++;
                }
                if (line.charAt(indent) == '\t') {
                    throw error(i + 1, "tab in indentation");
                }
                lines.add(new Line(i + 1, indent, line.substring(indent)));
            }
        }

        Map<String, Object> document() throws PkiException {
            Map<String, Object> map = mapping(0);
            if (next < lines.size()) {
                throw error(lines.get(next).number(), "unexpected indentation");
            }
            return map;
        }

        private Map<String, Object> mapping(int indent) throws PkiException {
            Map<String, Object> map = new LinkedHashMap<>();
            while (next < lines.size() && lines.get(next).indent() == indent) {
                Line line = lines.get(next++);
                int colon = line.text().indexOf(':');
                if (line.text().startsWith("-") || colon <= 0) {
                    throw error(line.number(), "expected 'key: value'");
                }
                String key = line.text().substring(0, colon).strip();
                String rest = line.text().substring(colon + 1).strip();
                if (map.containsKey(key)) {
                    throw error(line.number(), "duplicate key " + key);
                }
                if (!rest.isEmpty()) {
                    map.put(key, value(line.number(), rest));
                } else if (next < lines.size() && lines.get(next).indent() > indent) {
                    Line child = lines.get(next);
                    map.put(key, child.text().startsWith("-") ? sequence(child.indent()) : mapping(child.indent()));
                } else if (next < lines.size() && lines.get(next).indent() == indent
                        && lines.get(next).text().startsWith("-")) {
                    map.put(key, sequence(indent));
                } else {
                    map.put(key, "");
                }
            }
            if (next < lines.size() && lines.get(next).indent() > indent) {
                throw error(lines.get(next).number(), "unexpected indentation");
            }
            return map;
        }

        private List<String> sequence(int indent) throws PkiException {
            List<String> items = new ArrayList<>();
            while (next < lines.size() && lines.get(next).indent() == indent && lines.get(next).text().startsWith("-")) {
                Line line = lines.get(next++);
                items.add(scalar(line.number(), line.text().substring(1).strip()));
            }
            return items;
        }

        private Object value(int number, String text) throws PkiException {
            if (!text.startsWith("[")) {
                return scalar(number, text);
            }
            if (!text.endsWith("]")) {
                throw error(number, "a list must end with ]");
            }
            String inner = text.substring(1, text.length() - 1).strip();
            List<String> items = new ArrayList<>();
            if (!inner.isEmpty()) {
                for (String item : inner.split(",", -1)) {
                    items.add(scalar(number, item.strip()));
                }
            }
            return items;
        }

        private static String scalar(int number, String text) throws PkiException {
            if (text.length() >= 2
                    && (text.startsWith("\"") && text.endsWith("\"") || text.startsWith("'") && text.endsWith("'"))) {
                text = text.substring(1, text.length() - 1);
            }
            if (text.isEmpty() || text.matches(".*[\\[\\]{}\"',].*") || text.contains(" ")) {
                throw error(number, "unexpected value '" + text + "'");
            }
            return text;
        }

        private static PkiException error(int number, String message) {
            return new PkiException(FILE + " line " + number + ": " + message);
        }
    }
}
