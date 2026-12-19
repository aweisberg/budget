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

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;

/** The current row of a query, read by column name. Valid only inside the mapper it is passed to. */
public final class Row {
    private final ResultSet rs;

    Row(ResultSet rs) {
        this.rs = rs;
    }

    public String str(String column) {
        try {
            return rs.getString(column);
        } catch (SQLException e) {
            throw new StoreException(e.getMessage(), e);
        }
    }

    public long lng(String column) {
        Long v = lngOrNull(column);
        if (v == null) {
            throw new IllegalStateException(column + " is null");
        }
        return v;
    }

    public Long lngOrNull(String column) {
        try {
            long v = rs.getLong(column);
            return rs.wasNull() ? null : v;
        } catch (SQLException e) {
            throw new StoreException(e.getMessage(), e);
        }
    }

    public int integer(String column) {
        return Math.toIntExact(lng(column));
    }

    public Integer intOrNull(String column) {
        Long v = lngOrNull(column);
        return v == null ? null : Math.toIntExact(v);
    }

    public LocalDate dateOrNull(String column) {
        String v = str(column);
        return v == null ? null : LocalDate.parse(v);
    }

    public Instant instant(String column) {
        return Instant.parse(str(column));
    }
}
