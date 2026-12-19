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

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * Applies the numbered scripts under {@code db/} in order, one transaction each (04 §2). A script that leaves a
 * row referencing a missing one is rolled back, however it went about its foreign keys.
 */
public final class Migrator {
    /**
     * The schema files, oldest first; file {@code i} brings the database to version {@code i + 1}. A file here
     * is never edited: a change to the schema is a new file after the last.
     */
    static final List<String> FILES = List.of("db/V001__schema.sql");

    private static final String VERSION_KEY = "schema_version";

    private final List<String> scripts;

    public Migrator() {
        this(FILES.stream().map(Migrator::resource).toList());
    }

    private Migrator(List<String> scripts) {
        this.scripts = List.copyOf(scripts);
    }

    /** A migrator of this one's scripts and then {@code script}, as a later build's is: for tests of an upgrade. */
    public Migrator then(String script) {
        return new Migrator(Stream.concat(scripts.stream(), Stream.of(script)).toList());
    }

    /** The schema version this migrator brings a database to. */
    public int target() {
        return scripts.size();
    }

    /** The schema version the database holds: 0 for a new one with no schema yet. */
    public static int versionOf(Db db) {
        return db.read(Migrator::version);
    }

    /** Returns the version the database is at afterwards. */
    public int migrate(Db db) {
        int current = db.read(Migrator::version);
        if (current > scripts.size()) {
            throw new IllegalStateException(
                    "database is at schema version " + current + ", newer than this build's " + scripts.size());
        }
        for (int v = current + 1; v <= scripts.size(); v++) {
            int version = v;
            db.write(sql -> {
                sql.script(scripts.get(version - 1));
                requireReferencesIntact(sql, version);
                sql.update("INSERT INTO meta (key, value) VALUES (?, ?) "
                        + "ON CONFLICT (key) DO UPDATE SET value = excluded.value", VERSION_KEY, Integer.toString(version));
                return null;
            });
        }
        return scripts.size();
    }

    private static void requireReferencesIntact(Sql sql, int version) {
        List<String> broken = sql.query("SELECT DISTINCT \"table\" AS child FROM pragma_foreign_key_check ORDER BY 1",
                r -> r.str("child"));
        if (!broken.isEmpty()) {
            throw new IllegalStateException("migration to schema version " + version + " leaves rows of "
                    + String.join(", ", broken) + " referencing rows that are gone");
        }
    }

    static int version(Sql sql) {
        boolean hasMeta = sql.one("SELECT 1 AS x FROM sqlite_schema WHERE type = 'table' AND name = 'meta'",
                r -> true).isPresent();
        if (!hasMeta) {
            return 0;
        }
        return sql.one("SELECT value FROM meta WHERE key = ?", r -> Integer.parseInt(r.str("value")), VERSION_KEY)
                .orElse(0);
    }

    static String resource(String name) {
        try (InputStream in = Objects.requireNonNull(
                Migrator.class.getClassLoader().getResourceAsStream(name), name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
