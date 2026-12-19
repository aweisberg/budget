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

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class BankExportGuardTest {
    @Test
    void thisRepoHasNoBankExports() throws Exception {
        List<String> found = new BankExportGuard(Git.repoRoot()).violations();
        assertEquals(List.of(), found, String.join("\n", found));
    }

    @Nested
    class OnPlantedRepo {
        @TempDir
        Path dir;

        @ParameterizedTest
        @CsvSource({
            "export.csv, false", "export.csv, true",
            "export.ofx, false", "export.ofx, true",
            "export.qfx, false", "export.qfx, true",
            "export.qif, false", "export.qif, true",
            "deep/folder/EXPORT.CSV, true", "core/src/main/resources/export.Qfx, false"
        })
        void detectsExportOutsideAllowedFolders(String path, boolean ignored) throws Exception {
            Path repo = Git.init(dir);
            if (ignored) {
                Git.write(repo, ".gitignore", "*.csv\n*.CSV\n*.ofx\n*.qfx\n*.Qfx\n*.qif\n");
            }
            Git.write(repo, path, "a,b\n");

            List<String> found = new BankExportGuard(repo).violations();
            assertEquals(1, found.size(), found::toString);
            assertEquals(path + ": ", found.getFirst().substring(0, path.length() + 2));
        }

        @ParameterizedTest
        @ValueSource(strings = {
            "samples/bofa/checking.csv",
            "core/src/test/resources/formats/citi.csv",
            "tui/tests/fixtures/upload.csv",
            "target/out.csv",
            "core/target/surefire/x.csv",
            "dist/x.csv"
        })
        void allowsSamplesFixturesAndBuildOutput(String path) throws Exception {
            Path repo = Git.init(dir);
            Git.write(repo, path, "a,b\n");

            assertEquals(List.of(), new BankExportGuard(repo).violations());
        }
    }
}
