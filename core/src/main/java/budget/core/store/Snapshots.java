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

import java.nio.file.Path;
import java.util.List;

/**
 * Whole copies of the database (04 §4): written with {@code VACUUM INTO}, then opened and checked before they
 * count as a backup.
 */
public final class Snapshots {
    /**
     * What a copy must share with the database it was taken from, and what tells whether a database has
     * changed since: the schema version, the rows of {@code change_log} and the id of the newest (0 when
     * there is none), and the rows of {@code txn}. Every write appends to {@code change_log} and a migration
     * changes the schema version, so a database with the tally of a snapshot is the database of the snapshot.
     */
    public record Tally(int schemaVersion, long changes, long newestChange, long txns) {
        @Override
        public String toString() {
            return "schema version " + schemaVersion + ", " + changes + " changes (the newest is number "
                    + newestChange + "), " + txns + " transactions";
        }
    }

    public Tally tally(Db db) {
        return db.read(Snapshots::tally);
    }

    /**
     * Writes a copy of {@code db} as of one moment to {@code file}, which must be absent or empty, checks it
     * and returns what it holds. The copy must open read-only, pass {@code PRAGMA integrity_check}, and hold
     * the schema version and the numbers of {@code change_log} and {@code txn} rows that the database had.
     * The caller syncs the file and removes it if this throws.
     *
     * <p>SQLite runs {@code VACUUM} only on a connection with no transaction open, so this is refused inside
     * {@link Db#write}: take the snapshot before the write begins.
     */
    public Tally write(Db db, Path file) {
        Around live = db.read(sql -> {
            if (sql.inTransaction()) {
                throw new IllegalStateException("a snapshot cannot be taken inside a write: SQLite runs VACUUM "
                        + "only with no transaction open. Take it before the write begins.");
            }
            Tally before = tally(sql);
            sql.vacuumInto(file);
            return new Around(before, tally(sql));
        });
        Tally copy = check(file);
        if (!live.admits(copy)) {
            throw new StoreException("the snapshot holds " + copy + ", and the database held " + live.before()
                    + (live.before().equals(live.after()) ? "" : " before it and " + live.after() + " after"));
        }
        return copy;
    }

    /**
     * What a snapshot file holds, as it says itself: the file is opened read-only and not checked again. For
     * a snapshot that passed {@link #check} when it was written.
     */
    public Tally tallyOf(Path file) {
        try (Db copy = Db.readOnly(file)) {
            return tally(copy);
        }
    }

    /** What a snapshot file holds, once it has opened read-only and passed SQLite's integrity check. */
    public Tally check(Path file) {
        try (Db copy = Db.readOnly(file)) {
            return copy.read(sql -> {
                List<String> findings = sql.query("PRAGMA integrity_check", r -> r.str("integrity_check"));
                if (!findings.equals(List.of("ok"))) {
                    throw new StoreException("the snapshot fails SQLite's integrity check with "
                            + findings.size() + " findings");
                }
                return tally(sql);
            });
        }
    }

    private static Tally tally(Sql sql) {
        int version = Migrator.version(sql);
        return version == 0 ? new Tally(0, 0, 0, 0)
                : new Tally(version, number(sql, "SELECT COUNT(*) AS n FROM change_log"),
                        number(sql, "SELECT COALESCE(MAX(id), 0) AS n FROM change_log"),
                        number(sql, "SELECT COUNT(*) AS n FROM txn"));
    }

    private static long number(Sql sql, String query) {
        return sql.one(query, r -> r.lng("n")).orElseThrow();
    }

    /**
     * The database just before and just after the copy was written. The one connection is held throughout,
     * so the two are equal unless another process wrote meanwhile; both tables and the ids only ever grow, so
     * the copy, which is of one moment between the two, then lies between them.
     */
    record Around(Tally before, Tally after) {
        boolean admits(Tally copy) {
            return within(before.schemaVersion(), copy.schemaVersion(), after.schemaVersion())
                    && within(before.changes(), copy.changes(), after.changes())
                    && within(before.newestChange(), copy.newestChange(), after.newestChange())
                    && within(before.txns(), copy.txns(), after.txns());
        }

        private static boolean within(long low, long value, long high) {
            return low <= value && value <= high;
        }
    }
}
