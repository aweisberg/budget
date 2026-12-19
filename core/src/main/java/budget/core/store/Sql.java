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
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/**
 * The handle {@link Db#read} and {@link Db#write} pass in. Parameters may be {@code String}, {@code Long},
 * {@code Integer}, {@code Boolean} (stored as 0 or 1) or null.
 */
public final class Sql {
    private final Connection connection;

    Sql(Connection connection) {
        this.connection = connection;
    }

    /** Runs one statement and returns the number of rows it changed. */
    public int update(String sql, Object... args) {
        try (PreparedStatement ps = prepare(sql, args)) {
            return ps.executeUpdate();
        } catch (SQLException e) {
            throw new StoreException(e.getMessage(), e);
        }
    }

    /** Runs one {@code INSERT} and returns the new row's id. */
    public long insert(String sql, Object... args) {
        try (PreparedStatement ps = prepare(sql, args)) {
            ps.executeUpdate();
            try (Statement s = connection.createStatement();
                    ResultSet rs = s.executeQuery("SELECT last_insert_rowid()")) {
                rs.next();
                return rs.getLong(1);
            }
        } catch (SQLException e) {
            throw new StoreException(e.getMessage(), e);
        }
    }

    /** Runs every statement of a script; for migrations. */
    void script(String sql) {
        try (Statement s = connection.createStatement()) {
            s.executeUpdate(sql);
        } catch (SQLException e) {
            throw new StoreException(e.getMessage(), e);
        }
    }

    /**
     * {@code VACUUM INTO}: a compacted copy of the database as of one moment, written to {@code file}, which
     * must be absent or empty. SQLite runs it only with no transaction open on the connection and no other
     * statement in progress, and it does not sync the file.
     */
    void vacuumInto(Path file) {
        try (PreparedStatement ps = prepare("VACUUM INTO ?", file.toAbsolutePath().toString())) {
            ps.execute();
        } catch (SQLException e) {
            throw new StoreException(e.getMessage(), e);
        }
    }

    boolean inTransaction() {
        try {
            return !connection.getAutoCommit();
        } catch (SQLException e) {
            throw new StoreException(e.getMessage(), e);
        }
    }

    public <T> List<T> query(String sql, Function<Row, T> mapper, Object... args) {
        try (PreparedStatement ps = prepare(sql, args);
                ResultSet rs = ps.executeQuery()) {
            Row row = new Row(rs);
            List<T> out = new ArrayList<>();
            while (rs.next()) {
                out.add(mapper.apply(row));
            }
            return out;
        } catch (SQLException e) {
            throw new StoreException(e.getMessage(), e);
        }
    }

    public <T> Optional<T> one(String sql, Function<Row, T> mapper, Object... args) {
        List<T> rows = query(sql, mapper, args);
        if (rows.size() > 1) {
            throw new IllegalStateException("expected at most one row, got " + rows.size());
        }
        return rows.stream().findFirst();
    }

    private PreparedStatement prepare(String sql, Object... args) throws SQLException {
        PreparedStatement ps = connection.prepareStatement(sql);
        try {
            for (int i = 0; i < args.length; i++) {
                Object a = args[i] instanceof Boolean b ? (b ? 1 : 0) : args[i];
                if (a != null && !(a instanceof String || a instanceof Long || a instanceof Integer)) {
                    throw new IllegalArgumentException("unsupported parameter type " + a.getClass().getName());
                }
                ps.setObject(i + 1, a);
            }
            return ps;
        } catch (SQLException | RuntimeException e) {
            ps.close();
            throw e;
        }
    }
}
