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
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;

/**
 * The one connection to the database (04 §2). Reads and writes are serialised on one lock; a read
 * inside a write sees the write's transaction. The file is its owner's alone from its first byte
 * ({@link OwnerOnly#database}), however it came to be there.
 */
public final class Db implements AutoCloseable {
    private static final List<String> PRAGMAS =
            List.of("PRAGMA foreign_keys = ON", "PRAGMA journal_mode = WAL", "PRAGMA synchronous = FULL");
    /**
     * The SQL function {@code fold(text)}, on every connection: the text as comparisons that ignore case
     * read it, which is Java's lower case and so knows more letters than SQLite's {@code lower}.
     */
    static final String FOLD = "fold";

    /** Text folded as {@link #FOLD} folds it. */
    static String fold(String text) {
        return text.toLowerCase(Locale.ROOT);
    }

    private static final class Fold extends org.sqlite.Function {
        @Override
        protected void xFunc() throws SQLException {
            String text = value_text(0);
            if (text == null) {
                result();
            } else {
                result(fold(text));
            }
        }
    }

    private final ReentrantLock lock = new ReentrantLock();
    private final Connection connection;
    private final Sql sql;
    private boolean writing;

    public Db(Path file) {
        Path absolute = file.toAbsolutePath();
        try {
            OwnerOnly.database(absolute);
        } catch (IOException e) {
            throw new StoreException("cannot open database " + absolute, e);
        }
        this("jdbc:sqlite:" + absolute, PRAGMAS, absolute);
    }

    private Db(String url, List<String> pragmas, Path shown) {
        try {
            Connection opened = DriverManager.getConnection(url);
            try (Statement s = opened.createStatement()) {
                for (String pragma : pragmas) {
                    s.execute(pragma);
                }
                org.sqlite.Function.create(opened, FOLD, new Fold(), 1, org.sqlite.Function.FLAG_DETERMINISTIC);
            } catch (SQLException e) {
                opened.close();
                throw e;
            }
            connection = opened;
        } catch (SQLException e) {
            throw new StoreException("cannot open database " + shown, e);
        }
        sql = new Sql(connection);
    }

    /**
     * A finished database file, such as a snapshot, opened for reading only. SQLite is told the file cannot
     * change, so it takes no lock and leaves nothing beside it; a file that is still written to must not be
     * opened this way.
     */
    public static Db readOnly(Path file) {
        return new Db("jdbc:sqlite:file:" + file.toAbsolutePath().toUri().getRawPath() + "?mode=ro&immutable=1",
                List.of(), file);
    }

    public <T> T read(Function<Sql, T> fn) {
        lock.lock();
        try {
            return fn.apply(sql);
        } finally {
            lock.unlock();
        }
    }

    /** Runs {@code fn} in one transaction, committed if it returns and rolled back if it throws. */
    public <T> T write(Function<Sql, T> fn) {
        lock.lock();
        try {
            if (writing) {
                throw new IllegalStateException("nested write");
            }
            writing = true;
            try {
                connection.setAutoCommit(false);
                T result;
                try {
                    result = fn.apply(sql);
                } catch (RuntimeException | Error e) {
                    connection.rollback();
                    throw e;
                }
                connection.commit();
                return result;
            } catch (SQLException e) {
                throw new StoreException("transaction failed", e);
            } finally {
                writing = false;
                restoreAutoCommit();
            }
        } finally {
            lock.unlock();
        }
    }

    private void restoreAutoCommit() {
        try {
            if (!connection.getAutoCommit()) {
                connection.rollback();
                connection.setAutoCommit(true);
            }
        } catch (SQLException e) {
            throw new StoreException("cannot end transaction", e);
        }
    }

    @Override
    public void close() {
        lock.lock();
        try {
            connection.close();
        } catch (SQLException e) {
            throw new StoreException("cannot close database", e);
        } finally {
            lock.unlock();
        }
    }
}
