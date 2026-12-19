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

package budget.tools.guard;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Enforces the package dependency rule of 09-build-deploy §2 by reading import statements. */
public final class ArchitectureCheck {
    /** Top to bottom: a package may import only packages listed above it. */
    public static final List<String> LAYERS =
            List.of("model", "csv", "ingest", "ledger", "classify", "budget", "assist", "store", "app", "view",
                    "rpc");

    private static final String CORE = "budget.core.";
    private static final Pattern PACKAGE = Pattern.compile("^\\s*package\\s+([\\w.]+)\\s*;");
    private static final Pattern IMPORT =
            Pattern.compile("^\\s*import\\s+(static\\s+|module\\s+)?([\\w.]+?)(\\.\\*)?\\s*;");

    private final Path sourceRoot;

    public ArchitectureCheck(Path sourceRoot) {
        this.sourceRoot = sourceRoot;
    }

    public List<String> violations() throws IOException {
        List<String> found = new ArrayList<>();
        try (Stream<Path> files = Files.walk(sourceRoot)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java")).sorted().toList()) {
                check(file, found);
            }
        }
        return found;
    }

    private void check(Path file, List<String> found) throws IOException {
        String where = sourceRoot.relativize(file).toString().replace('\\', '/') + ": ";
        String pkg = "";
        List<String> imports = new ArrayList<>();
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            Matcher p = PACKAGE.matcher(line);
            if (p.find()) {
                pkg = p.group(1);
            }
            Matcher i = IMPORT.matcher(line);
            if (i.find()) {
                imports.add(i.group(2));
            }
        }
        String layer = layer(pkg);
        if (layer != null && !LAYERS.contains(layer)) {
            found.add(where + "package " + pkg + " is not in the 09 §2 layer list");
            return;
        }
        for (String name : imports) {
            if ((name.equals("java.sql") || name.startsWith("java.sql.")) && !"store".equals(layer)) {
                found.add(where + "imports " + name + "; only budget.core.store may use java.sql");
            }
            String target = layer(name);
            if (target == null || layer == null || target.equals(layer)) {
                continue;
            }
            if (!LAYERS.contains(target)) {
                found.add(where + "imports " + name + ", which is not in the 09 §2 layer list");
            } else if (target.equals("store") && (layer.equals("view") || layer.equals("rpc"))) {
                found.add(where + layer + " imports " + name + "; view and rpc go through app, never store");
            } else if (LAYERS.indexOf(target) > LAYERS.indexOf(layer)) {
                found.add(where + layer + " imports " + name + ", which is below it in the 09 §2 layer list");
            }
        }
    }

    /** The layer a package or class name belongs to, or null if it is outside the budget.core sub-packages. */
    private static String layer(String name) {
        if (!name.startsWith(CORE)) {
            return null;
        }
        String rest = name.substring(CORE.length());
        int dot = rest.indexOf('.');
        String first = dot < 0 ? rest : rest.substring(0, dot);
        return first.isEmpty() || Character.isUpperCase(first.charAt(0)) ? null : first;
    }
}
