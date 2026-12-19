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

package budget.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BuiltHomeTest {
    private static final String ARCHIVED = "archive/2026-03/a.csv";

    @TempDir
    Path tmp;

    /** A database file, and an archived file only its owner may read, in a folder only its owner may open. */
    private static void fill(Path home) {
        try {
            Files.writeString(home.resolve("budget.sqlite3"), "invented");
            Path archived = home.resolve(ARCHIVED);
            Files.createDirectories(archived.getParent());
            Files.writeString(archived, "Status,Date\n");
            Modes.set(archived, "r--------");
            Modes.set(archived.getParent(), "rwx------");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void theHomeIsBuiltAtTheFirstCopyOnlyAndACopyIsNotChangedByWhatIsWrittenToAnother() throws IOException {
        List<Path> builds = new ArrayList<>();
        BuiltHome home = new BuiltHome("built-home-test", folder -> {
            builds.add(folder);
            fill(folder);
        });
        assertEquals(List.of(), builds);
        Path first = Files.createDirectory(tmp.resolve("first"));
        Path second = Files.createDirectory(tmp.resolve("second"));

        home.copyTo(first);
        Files.writeString(first.resolve("budget.sqlite3"), "written by a test");
        Files.writeString(first.resolve("more.txt"), "and more");
        home.copyTo(second);

        assertEquals(1, builds.size());
        Map<String, String> modes = Modes.under(second);
        assertEquals(Modes.under(builds.getFirst()), modes);
        assertEquals(List.of("rwx------", "r--------"), List.of(modes.get("archive/2026-03/"), modes.get(ARCHIVED)));
        assertEquals("invented", Files.readString(second.resolve("budget.sqlite3")));
        assertEquals("Status,Date\n", Files.readString(second.resolve(ARCHIVED)));
    }

    @Test
    void aFolderIsRemovedWithWhatOnlyItsOwnerMayRead() throws IOException {
        Path folder = Files.createDirectory(tmp.resolve("gone"));
        fill(folder);

        BuiltHome.remove(folder);

        assertFalse(Files.exists(folder));
    }
}
