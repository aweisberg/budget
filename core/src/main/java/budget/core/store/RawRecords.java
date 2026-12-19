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

import budget.core.ingest.RecordKind;
import budget.core.ingest.Status;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** {@code raw_record}: every distinct parse of every file. */
public final class RawRecords {
    private static final String COLUMNS = "line_no, kind, fields_json, chrono_index, status, date, amount_cents, "
            + "description, merchant_hint, identity, attrs_json";

    /** Returns the new rows' ids in the order given. */
    public List<Long> appendParse(Sql sql, long fileId, long changeId, List<RawRow> records) {
        List<Long> ids = new ArrayList<>(records.size());
        for (RawRow r : records) {
            ids.add(sql.insert("INSERT INTO raw_record (file_id, change_id, " + COLUMNS
                            + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    fileId, changeId, r.lineNo(), Text.of(r.kind()), r.fieldsJson(), r.chronoIndex(),
                    Text.of(r.status()), Text.of(r.date()), r.amountCents(), r.description(), r.merchantHint(),
                    r.identity(), r.attrsJson()));
        }
        return ids;
    }

    /** The newest parse: the rows with the file's largest {@code change_id}. */
    public Optional<Parse> currentParse(Sql sql, long fileId) {
        List<Fetched> rows = sql.query("SELECT id, change_id, " + COLUMNS + " FROM raw_record WHERE file_id = ? "
                        + "AND change_id = (SELECT MAX(change_id) FROM raw_record WHERE file_id = ?) ORDER BY line_no, id",
                r -> new Fetched(r.lng("change_id"), new Stored<>(r.lng("id"), row(r))), fileId, fileId);
        return rows.isEmpty() ? Optional.empty()
                : Optional.of(new Parse(rows.getFirst().changeId(), rows.stream().map(Fetched::row).toList()));
    }

    /** Oldest first. */
    public List<Parse> parses(Sql sql, long fileId) {
        List<Parse> out = new ArrayList<>();
        List<Stored<RawRow>> rows = new ArrayList<>();
        long changeId = -1;
        for (Fetched f : sql.query("SELECT id, change_id, " + COLUMNS
                        + " FROM raw_record WHERE file_id = ? ORDER BY change_id, line_no, id",
                r -> new Fetched(r.lng("change_id"), new Stored<>(r.lng("id"), row(r))), fileId)) {
            if (f.changeId() != changeId && !rows.isEmpty()) {
                out.add(new Parse(changeId, rows));
                rows.clear();
            }
            changeId = f.changeId();
            rows.add(f.row());
        }
        if (!rows.isEmpty()) {
            out.add(new Parse(changeId, rows));
        }
        return out;
    }

    private record Fetched(long changeId, Stored<RawRow> row) {}

    private static RawRow row(Row r) {
        return new RawRow(r.integer("line_no"), Text.parse(RecordKind.class, r.str("kind")), r.str("fields_json"),
                r.intOrNull("chrono_index"), Text.parse(Status.class, r.str("status")), r.dateOrNull("date"),
                r.lngOrNull("amount_cents"), r.str("description"), r.str("merchant_hint"), r.str("identity"),
                r.str("attrs_json"));
    }
}
