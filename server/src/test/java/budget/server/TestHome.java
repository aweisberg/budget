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

import budget.core.store.Db;
import budget.core.store.Migrator;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

/** A home in a temporary folder: its {@code core.yaml}, invented rows for its database, what is in a folder. */
final class TestHome {
    /** An account of the example {@code core.yaml}, a file, two changes, two transactions, a budgeted category. */
    private static final List<String> ROWS = List.of(
            "INSERT INTO account (id, name, type, format_id) VALUES ('apple-card', 'Apple Card', 'credit_card', "
                    + "'apple-card-csv')",
            "INSERT INTO import_file (id, sha256, original_name, size_bytes, received_at, channel, archive_path) "
                    + "VALUES (1, 'aa', 'export.csv', 10, '2026-11-04T10:00:00Z', 'upload', "
                    + "'archive/2026-11/aa_export.csv')",
            "INSERT INTO change_log (id, at, kind, file_id) VALUES (1, '2026-11-04T10:00:00Z', 'import', 1)",
            "INSERT INTO change_log (id, at, kind) VALUES (2, '2026-11-05T10:00:00Z', 'budget')",
            "INSERT INTO txn (id, key, change_id, op, account_id, status, date, amount_cents, count, description, "
                    + "merchant_hint, attrs_json) VALUES "
                    + "(1, 'tA', 1, 'add', 'apple-card', 'posted', '2026-11-03', -500, 1, 'CORNER SHOP', "
                    + "'Corner Shop', '{}'), "
                    + "(2, 'tB', 1, 'add', 'apple-card', 'posted', '2026-11-03', -1250, 1, 'WILLOW KETTLE', "
                    + "'Willow Kettle', '{}')",
            "INSERT INTO category (id, name, grp, kind, archived, sort_order) VALUES "
                    + "(1, 'Groceries', 'Food', 'expense', 0, 0), "
                    + "(5, 'Account Transfers', 'Transfers', 'transfer', 0, 0)",
            "INSERT INTO budget (category_id, start_month, amount_cents, keeps) "
                    + "VALUES (1, '2026-11', 40000, 'always')");

    private TestHome() {}

    /** The example of 09 §4 on loopback and a free port. */
    static void writeConfig(Path home) throws IOException {
        writeConfig(home, ConfigLoaderTest.EXAMPLE);
    }

    /** {@code yaml}, which is that example with something changed, on loopback and a free port. */
    static void writeConfig(Path home, String yaml) throws IOException {
        Files.writeString(home.resolve("core.yaml"),
                yaml.replace("host: 0.0.0.0, port: 8443", "host: 127.0.0.1, port: 0"), StandardCharsets.UTF_8);
    }

    /** Gives the home a database of this build's schema, holding the invented rows. */
    static void database(Path home) {
        try (Db db = new Db(home.resolve(Core.DATABASE))) {
            new Migrator().migrate(db);
            addRows(db);
        }
    }

    static void addRows(Db db) {
        db.write(sql -> {
            ROWS.forEach(sql::update);
            return null;
        });
    }

    /** One more row in the log, made at {@code at}. */
    static void change(Db db, Instant at) {
        db.write(sql -> sql.update("INSERT INTO change_log (at, kind) VALUES (?, 'budget')", at.toString()));
    }

    /**
     * Every folder and file under the home by its path from there, a folder's ending with a slash, with its
     * mode as {@code ls -l} writes it.
     */
    static Map<String, String> modes(Path home) throws IOException {
        try (Stream<Path> paths = Files.walk(home)) {
            Map<String, String> modes = new TreeMap<>();
            for (Path path : paths.filter(p -> !p.equals(home)).toList()) {
                modes.put(home.relativize(path) + (Files.isDirectory(path) ? "/" : ""),
                        PosixFilePermissions.toString(Files.getPosixFilePermissions(path)));
            }
            return modes;
        }
    }

    /** The names in the home's {@code backups/}, sorted; none when the folder is not there. */
    static List<String> backups(Path home) throws IOException {
        Path folder = home.resolve("backups");
        if (!Files.exists(folder)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(folder)) {
            return files.map(f -> f.getFileName().toString()).sorted().toList();
        }
    }
}
