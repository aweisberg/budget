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

import budget.core.model.FileStatus;
import java.util.List;
import java.util.Optional;

/** {@code import_file} and {@code import_file_state}. */
public final class ImportFiles {
    private static final String FILE_COLUMNS =
            "id, sha256, original_name, size_bytes, received_at, channel, archive_path";
    private static final String STATE_COLUMNS = "file_id, change_id, status, account_id, format_id, parser_version, "
            + "min_date, max_date, min_posted_date, max_posted_date, report_json";

    public long insert(Sql sql, ArchivedFile f) {
        return sql.insert("INSERT INTO import_file (sha256, original_name, size_bytes, received_at, channel, "
                        + "archive_path) VALUES (?, ?, ?, ?, ?, ?)",
                f.sha256(), f.originalName(), f.sizeBytes(), f.receivedAt().toString(), Text.of(f.channel()), f.path());
    }

    public Optional<ImportFile> bySha256(Sql sql, String sha256) {
        return sql.one("SELECT " + FILE_COLUMNS + " FROM import_file WHERE sha256 = ?", ImportFiles::file, sha256);
    }

    public Optional<ImportFile> byId(Sql sql, long id) {
        return sql.one("SELECT " + FILE_COLUMNS + " FROM import_file WHERE id = ?", ImportFiles::file, id);
    }

    public long appendState(Sql sql, FileState s) {
        return sql.insert("INSERT INTO import_file_state (" + STATE_COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                s.fileId(), s.changeId(), Text.of(s.status()), s.accountId(), s.formatId(), s.parserVersion(),
                Text.of(s.minDate()), Text.of(s.maxDate()), Text.of(s.minPostedDate()), Text.of(s.maxPostedDate()),
                s.reportJson());
    }

    /** Oldest first. */
    public List<Stored<FileState>> states(Sql sql, long fileId) {
        return sql.query("SELECT id, " + STATE_COLUMNS + " FROM import_file_state WHERE file_id = ? ORDER BY id",
                r -> new Stored<>(r.lng("id"), state(r, r.lng("file_id"))), fileId);
    }

    public Optional<CurrentFile> current(Sql sql, long fileId) {
        return sql.one("SELECT * FROM import_file_current WHERE id = ?", ImportFiles::current, fileId);
    }

    /** In file id order. */
    public List<CurrentFile> currentAll(Sql sql) {
        return sql.query("SELECT * FROM import_file_current ORDER BY id", ImportFiles::current);
    }

    /** The account's files whose current status is {@code accepted}, in file id order. */
    public List<CurrentFile> accepted(Sql sql, String accountId) {
        return sql.query("SELECT * FROM import_file_current WHERE status = 'accepted' AND account_id = ? ORDER BY id",
                ImportFiles::current, accountId);
    }

    /**
     * The change under which the import pipeline last settled the file: that of its newest state that an
     * import or an assignment wrote. A reparse or a withdrawal after it does not count.
     */
    public Optional<Long> lastSettledBy(Sql sql, long fileId) {
        return sql.one("SELECT s.change_id FROM import_file_state s JOIN change_log c ON c.id = s.change_id "
                        + "WHERE s.file_id = ? AND c.kind IN ('import', 'assign') ORDER BY s.id DESC LIMIT 1",
                r -> r.lng("change_id"), fileId);
    }

    /** The account's files that were accepted just before the change {@code changeId}, in file id order. */
    public List<ImportFile> acceptedBefore(Sql sql, String accountId, long changeId) {
        return sql.query("SELECT f.id, f.sha256, f.original_name, f.size_bytes, f.received_at, f.channel, "
                        + "f.archive_path FROM import_file f JOIN import_file_state s ON s.file_id = f.id "
                        + "WHERE s.id = (SELECT MAX(id) FROM import_file_state WHERE file_id = f.id AND change_id < ?) "
                        + "AND s.status = 'accepted' AND s.account_id = ? ORDER BY f.id",
                ImportFiles::file, changeId, accountId);
    }

    private static CurrentFile current(Row r) {
        return new CurrentFile(file(r), new Stored<>(r.lng("state_id"), state(r, r.lng("id"))));
    }

    /** The view names the file {@code id}; the table names it {@code file_id}. */
    private static FileState state(Row r, long fileId) {
        return new FileState(fileId, r.lng("change_id"), Text.parse(FileStatus.class, r.str("status")),
                r.str("account_id"), r.str("format_id"), r.intOrNull("parser_version"), r.dateOrNull("min_date"),
                r.dateOrNull("max_date"), r.dateOrNull("min_posted_date"), r.dateOrNull("max_posted_date"),
                r.str("report_json"));
    }

    private static ImportFile file(Row r) {
        return new ImportFile(r.lng("id"), new ArchivedFile(r.str("sha256"), r.str("original_name"),
                r.lng("size_bytes"), r.instant("received_at"), Text.parse(Channel.class, r.str("channel")),
                r.str("archive_path")));
    }
}
