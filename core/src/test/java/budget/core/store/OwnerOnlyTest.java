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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import budget.core.Modes;
import budget.core.store.OwnerOnly.Mode;
import budget.core.store.OwnerOnly.Tightened;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class OwnerOnlyTest {
    @TempDir
    Path tmp;

    private Path folder(Path path, String mode) throws IOException {
        Files.createDirectories(path);
        Modes.set(path, mode);
        return path;
    }

    private Path file(Path path, String mode) throws IOException {
        Files.writeString(path, "invented");
        Modes.set(path, mode);
        return path;
    }

    /** A home as a process with the usual umask would have left it; by path, the mode each thing must end with. */
    private Map<String, String> looseHome(Path home) throws IOException {
        Map<String, String> after = new TreeMap<>();
        folder(home, "rwxr-xr-x");
        for (String path : List.of("archive/", "archive/2026-11/", "backups/", "applied/", "logs/")) {
            folder(home.resolve(path), "rwxr-xr-x");
            after.put(path, "rwx------");
        }
        for (String path : List.of("archive/2026-11/aa_export.csv", "archive/2026-11/aa_export.csv.meta.json",
                "applied/ab.yaml")) {
            file(home.resolve(path), "r--r--r--");
            after.put(path, "r--------");
        }
        for (String path : List.of("budget.sqlite3", "budget.sqlite3-wal", "budget.sqlite3-shm",
                "backups/budget-20261207-0300-nightly.sqlite3", "backups/budget-20261207-0300-nightly.yaml",
                "backups/notes.txt")) {
            file(home.resolve(path), "rw-r--r--");
            after.put(path, "rw-------");
        }
        // Not the core's to change: the home's own mode closes them.
        folder(home.resolve("mine"), "rwxr-xr-x");
        after.put("mine/", "rwxr-xr-x");
        for (String path : List.of("core.yaml", "mine/list.csv", "logs/core.log", "notes.txt")) {
            file(home.resolve(path), "rw-r--r--");
            after.put(path, "rw-r--r--");
        }
        return after;
    }

    @Test
    void aHomeLeftOpenToOthersIsClosedAndWhatIsNotTheCoresIsLeft() throws IOException {
        Path home = tmp.resolve("home");
        Map<String, String> after = looseHome(home);

        Tightened tightened = OwnerOnly.tightenHome(home, home.resolve("budget.sqlite3"));

        assertEquals("rwx------", Modes.of(home));
        assertEquals(after, Modes.under(home));
        assertEquals(new Tightened(6, 9), tightened);
        assertTrue(tightened.any());

        Tightened again = OwnerOnly.tightenHome(home, home.resolve("budget.sqlite3"));
        assertEquals(new Tightened(0, 0), again);
        assertFalse(again.any());
    }

    @Test
    void nothingIsEverLoosenedAndAHomeThatIsNotThereIsNotMade() throws IOException {
        Path home = folder(tmp.resolve("home"), "rwx------");
        Path month = folder(folder(home.resolve("archive"), "rwx------").resolve("2026-11"), "rwx------");
        file(month.resolve("aa_export.csv"), "---------");
        file(home.resolve("budget.sqlite3"), "r--------");
        file(folder(home.resolve("backups"), "rwx------").resolve("budget-20261207-0300-manual.sqlite3"), "r--r-----");
        Modes.set(month, "r-x------");
        Modes.set(home, "r-xr-xr-x");

        assertEquals(new Tightened(1, 1), OwnerOnly.tightenHome(home, home.resolve("budget.sqlite3")));

        assertEquals("r-x------", Modes.of(home));
        assertEquals(Map.of("archive/", "rwx------", "archive/2026-11/", "r-x------",
                "archive/2026-11/aa_export.csv", "---------", "budget.sqlite3", "r--------", "backups/", "rwx------",
                "backups/budget-20261207-0300-manual.sqlite3", "r--------"), Modes.under(home));
        Modes.set(home, "rwx------");
        Modes.set(month, "rwx------");

        Path absent = tmp.resolve("absent");
        assertEquals(new Tightened(0, 0), OwnerOnly.tightenHome(absent, absent.resolve("budget.sqlite3")));
        assertFalse(Files.exists(absent));
    }

    @Test
    void aSymbolicLinkIsNeitherFollowedNorChanged() throws IOException {
        Path elsewhere = folder(tmp.resolve("elsewhere"), "rwxr-xr-x");
        Path theirs = file(elsewhere.resolve("theirs.csv"), "rw-r--r--");
        Path home = folder(tmp.resolve("home"), "rwx------");
        Path archive = folder(home.resolve("archive"), "rwx------");
        Files.createSymbolicLink(archive.resolve("to-a-file.csv"), theirs);
        Files.createSymbolicLink(archive.resolve("to-a-folder"), elsewhere);
        Files.createSymbolicLink(home.resolve("backups"), elsewhere);
        Files.createSymbolicLink(home.resolve("logs"), elsewhere);
        Files.createSymbolicLink(home.resolve("budget.sqlite3"), theirs);
        Map<String, String> before = Modes.under(home);

        assertEquals(new Tightened(0, 0), OwnerOnly.tightenHome(home, home.resolve("budget.sqlite3")));

        assertEquals(before, Modes.under(home));
        assertEquals("link", before.get("archive/to-a-file.csv"));
        assertEquals("rwxr-xr-x", Modes.of(elsewhere));
        assertEquals("rw-r--r--", Modes.of(theirs));
    }

    @Test
    void aFolderThatCannotBeLookedIntoIsAFailure() throws IOException {
        Path home = folder(tmp.resolve("home"), "rwx------");
        Path month = folder(home.resolve("archive/2026-11"), "---------");
        try {
            assertThrows(AccessDeniedException.class,
                    () -> OwnerOnly.tightenHome(home, home.resolve("budget.sqlite3")));
        } finally {
            Modes.set(month, "rwx------");
        }
    }

    @Test
    void aFolderIsMadeWithTheFoldersAboveItOrClosedAndItsOwnersPermissionsAreNeverAdded() throws IOException {
        Path deep = tmp.resolve("home/archive/2026-11");
        OwnerOnly.folder(deep);
        assertEquals(Map.of("home/", "rwx------", "home/archive/", "rwx------", "home/archive/2026-11/", "rwx------"),
                Modes.under(tmp));

        Modes.set(deep, "rwxrwxrwx");
        OwnerOnly.folder(deep);
        assertEquals("rwx------", Modes.of(deep));
        Modes.set(deep, "r-xr-x---");
        OwnerOnly.folder(deep);
        assertEquals("r-x------", Modes.of(deep));
        Modes.set(deep, "rwx------");
    }

    @Test
    void aFileIsWrittenWholeWithItsModeInPlaceOfTheOneThereAndNothingElseIsLeft() throws IOException {
        Path target = tmp.resolve("kept.yaml");
        byte[] first = "version: 1\n".getBytes(StandardCharsets.UTF_8);
        byte[] second = "version: 1\nrules: []\n".getBytes(StandardCharsets.UTF_8);

        OwnerOnly.write(target, first, Mode.KEPT);
        assertArrayEquals(first, Files.readAllBytes(target));
        OwnerOnly.write(target, second, Mode.WRITTEN);
        assertArrayEquals(second, Files.readAllBytes(target));
        OwnerOnly.write(tmp.resolve("read-only.csv"), first, Mode.KEPT);

        assertEquals(Map.of("kept.yaml", "rw-------", "read-only.csv", "r--------"), Modes.under(tmp));
    }

    @Test
    void whatAKillLeftIsClearedAndNothingElse() throws IOException {
        Path part = OwnerOnly.part(tmp);
        assertEquals("rw-------", Modes.of(part));
        assertEquals(0, Files.size(part));
        Files.writeString(tmp.resolve(part.getFileName() + "-journal"), "beside it");
        Files.writeString(tmp.resolve("notes.txt"), "mine");

        OwnerOnly.clearParts(tmp);

        assertEquals(Map.of("notes.txt", Modes.of(tmp.resolve("notes.txt"))), Modes.under(tmp));
    }

    @Test
    void aDatabaseFileIsMadeClosedAndOneThatIsThereIsClosedWithWhatIsBesideIt() throws IOException {
        Path database = tmp.resolve("budget.sqlite3");
        OwnerOnly.database(database);
        assertEquals(Map.of("budget.sqlite3", "rw-------"), Modes.under(tmp));
        assertEquals(0, Files.size(database));

        Files.writeString(database, "kept as it is");
        Modes.set(database, "rw-r--r--");
        file(tmp.resolve("budget.sqlite3-wal"), "rw-r--r--");
        file(tmp.resolve("budget.sqlite3-shm"), "rw-rw-rw-");
        OwnerOnly.database(database);
        assertEquals(Map.of("budget.sqlite3", "rw-------", "budget.sqlite3-wal", "rw-------", "budget.sqlite3-shm",
                "rw-------"), Modes.under(tmp));
        assertEquals("kept as it is", Files.readString(database));
    }
}
