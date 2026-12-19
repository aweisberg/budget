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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ArchitectureCheckTest {
    @TempDir
    Path src;

    @Test
    void coreAsItStandsPasses() throws Exception {
        List<String> found = new ArchitectureCheck(Git.repoRoot().resolve("core/src/main/java")).violations();
        assertEquals(List.of(), found, String.join("\n", found));
    }

    private List<String> check(String pkg, String importLine) throws Exception {
        String file = pkg.replace('.', '/') + "/Probe.java";
        Git.write(src, file, "package " + pkg + ";\n\n" + importLine + "\n\nclass Probe {}\n");
        return new ArchitectureCheck(src).violations();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "budget.core.model         | import budget.core.ledger.Reconciler;",
        "budget.core.csv           | import static budget.core.ingest.FormatRegistry.lookup;",
        "budget.core.budget        | import budget.core.store.*;",
        "budget.core.ingest.formats.bofa | import budget.core.app.IngestService;",
        "budget.core.store         | import budget.core.app.ledger.LedgerService;",
        "budget.core.view          | import budget.core.store.Db;",
        "budget.core.view.screens  | import static budget.core.store.Db.open;",
        "budget.core.rpc           | import budget.core.store.*;",
        "budget.core.app           | import java.sql.Connection;",
        "budget.core.ledger        | import static java.sql.Types.INTEGER;",
        "budget.core.view          | import java.sql.*;",
        "budget.core.rpc           | import module java.sql;",
        "budget.core.view          | import budget.core.rpc.JsonRpcDispatcher;",
        "budget.core.app           | import budget.core.view.Screen;",
        "budget.server             | import java.sql.Connection;",
        "budget.core.model         | import budget.core.misc.Thing;",
        "budget.core.misc          | import java.util.List;"
    })
    void tripsRule(String pkg, String importLine) throws Exception {
        List<String> found = check(pkg, importLine);
        assertEquals(1, found.size(), found::toString);
        assertTrue(found.getFirst().startsWith(pkg.replace('.', '/') + "/Probe.java: "), found::toString);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "budget.core.ledger        | import budget.core.model.Money;",
        "budget.core.ingest.formats.citi | import static budget.core.csv.CsvReader.read;",
        "budget.core.ingest.formats.citi | import budget.core.ingest.SourceFormat;",
        "budget.core.store         | import java.sql.Connection;",
        "budget.core.store.repo    | import java.sql.*;",
        "budget.core.app           | import budget.core.store.Db;",
        "budget.core.rpc           | import budget.core.view.*;",
        "budget.core.view          | import budget.core.app.LedgerService;",
        "budget.core.view          | import budget.core.model.Money;",
        "budget.core.rpc           | import budget.core.model.DomainException;",
        "budget.core.rpc           | import budget.core.app.IngestService;",
        "budget.core               | import java.util.List;"
    })
    void allows(String pkg, String importLine) throws Exception {
        assertEquals(List.of(), check(pkg, importLine));
    }
}
