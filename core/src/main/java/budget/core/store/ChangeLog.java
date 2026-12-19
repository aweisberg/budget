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

import budget.core.model.ChangeKind;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import tools.jackson.databind.node.ObjectNode;

/**
 * The {@code change_log} table: one row per thing that happened, in order.
 *
 * <p>A change made of many, such as an applied file, is one row followed by a row for each of its parts, as
 * each part would be logged by itself, with {@code "parent": <id of the first row>} added to its detail. The
 * table has no column for it; {@link #under} writes the parts and {@link #parts} reads them back. A change
 * of a settings table that comes to several rows is its first row with the others as its parts
 * ({@link OneChange}).
 */
public final class ChangeLog {
    private static final String SELECT = "SELECT id, at, kind, file_id, detail_json FROM change_log";

    private final Clock clock;
    private final Long parent;

    public ChangeLog(Clock clock) {
        this(clock, null);
    }

    private ChangeLog(Clock clock, Long parent) {
        this.clock = clock;
        this.parent = parent;
    }

    /** This log, with every row it appends marked as a part of the change {@code parentId}. */
    public ChangeLog under(long parentId) {
        return new ChangeLog(clock, parentId);
    }

    /**
     * The log for the rows that follow the first row of a change made of several: they are its parts. A log
     * that writes the parts of a change already goes on doing so, the first row being one of them.
     */
    ChangeLog partsOf(long firstId) {
        return parent != null ? this : under(firstId);
    }

    /** Appends a change that is about no file. */
    public long append(Sql sql, ChangeDetail detail) {
        return append(sql, null, detail);
    }

    /** Appends a change: a row of the kind that holds {@code detail}, about the file {@code fileId} if any. */
    public long append(Sql sql, Long fileId, ChangeDetail detail) {
        return append(sql, detail.kind(), fileId, Json.write(detail));
    }

    /**
     * Appends a row with its detail as it is stored, a JSON object. The two above write through it. Called by
     * itself it writes a row as no service does, which is what tests of such rows need.
     */
    public long append(Sql sql, ChangeKind kind, Long fileId, String detailJson) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(detailJson, "detailJson");
        String detail = detailJson;
        if (parent != null) {
            ObjectNode object = (ObjectNode) Json.tree(detailJson);
            object.put(ChangeEntry.PARENT, parent.longValue());
            detail = Json.write(object);
        }
        return sql.insert("INSERT INTO change_log (at, kind, file_id, detail_json) VALUES (?, ?, ?, ?)",
                clock.instant().toString(), Text.of(kind), fileId, detail);
    }

    /** The rows that are parts of the change {@code parentId}, in order. */
    public List<ChangeEntry> parts(Sql sql, long parentId) {
        return sql.query(SELECT + " WHERE json_extract(detail_json, '$." + ChangeEntry.PARENT + "') = ? ORDER BY id",
                ChangeLog::map, parentId);
    }

    /** The time a change appended now carries. */
    public Instant now() {
        return clock.instant();
    }

    /** The id of the newest change, 0 when nothing is logged: nothing in the database is newer than it. */
    public long newest(Sql sql) {
        return sql.one("SELECT COALESCE(MAX(id), 0) AS n FROM change_log", r -> r.lng("n")).orElseThrow();
    }

    public Optional<ChangeEntry> byId(Sql sql, long id) {
        return sql.one(SELECT + " WHERE id = ?", ChangeLog::map, id);
    }

    /** The first row with a larger id than {@code id}, if the log has one: for 0, its first row. */
    public Optional<ChangeEntry> firstAfter(Sql sql, long id) {
        return sql.one(SELECT + " WHERE id > ? ORDER BY id LIMIT 1", ChangeLog::map, id);
    }

    public List<ChangeEntry> all(Sql sql) {
        return sql.query(SELECT + " ORDER BY id", ChangeLog::map);
    }

    /** The rows of one kind, in order. */
    public List<ChangeEntry> ofKind(Sql sql, ChangeKind kind) {
        return sql.query(SELECT + " WHERE kind = ? ORDER BY id", ChangeLog::map, Text.of(kind));
    }

    /** Each time one file was offered, in order: its {@code import} rows. */
    public List<ChangeEntry> offers(Sql sql, long fileId) {
        return sql.query(SELECT + " WHERE kind = 'import' AND file_id = ? ORDER BY id", ChangeLog::map, fileId);
    }

    private static ChangeEntry map(Row r) {
        return new ChangeEntry(r.lng("id"), r.instant("at"), Text.parse(ChangeKind.class, r.str("kind")),
                r.lngOrNull("file_id"), r.str("detail_json"));
    }
}
