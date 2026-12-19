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

import budget.core.Folders;
import budget.core.Modes;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AppliedFilesTest {
    private static final byte[] FILE = "version: 1\ncategories: []\n".getBytes(StandardCharsets.UTF_8);
    private static final String SHA = "9a2c4bbd7bdb6cb9e3a0d7fbf8ba2c0a4b0b9a0e9f0b6ed0e4ab33e2d0e7f1c5";

    @TempDir
    Path home;

    private Path folder() {
        return home.resolve("applied");
    }

    @Test
    void aFileIsKeptUnderItsHashReadOnlyInAFolderOfItsOwnersAlone() throws IOException {
        String sha = Sha256.hex(FILE);
        assertEquals(64, sha.length());
        assertEquals("applied/" + SHA + ".yaml", AppliedFiles.path(SHA));
        assertFalse(Files.exists(folder()), "nothing is made until a file is kept");

        String path = new AppliedFiles(home).keep(FILE);

        assertEquals("applied/" + sha + ".yaml", path);
        assertArrayEquals(FILE, Files.readAllBytes(home.resolve(path)));
        assertEquals(Map.of("applied/", "rwx------", path, "r--------"), Modes.under(home));
    }

    @Test
    void bytesThatAreKeptAlreadyAreLeftAsTheyAre() throws IOException {
        AppliedFiles files = new AppliedFiles(home);
        Path kept = home.resolve(files.keep(FILE));
        FileTime then = FileTime.fromMillis(1_000_000);
        Files.setLastModifiedTime(kept, then);
        Files.setPosixFilePermissions(folder(), PosixFilePermissions.fromString("rwxr-xr-x"));
        Files.writeString(folder().resolve(".part-left"), "cut short by a kill");

        assertEquals(home.relativize(kept).toString(), files.keep(FILE));

        assertEquals(then, Files.getLastModifiedTime(kept));
        assertEquals(List.of(kept.getFileName().toString()), Folders.names(folder()));
        assertEquals("rwx------", Modes.of(folder()));
        files.keep("version: 1\n".getBytes(StandardCharsets.UTF_8));
        assertEquals(2, Folders.names(folder()).size());
    }

    @Test
    void otherBytesAtThePathOrSomethingInTheWayOfTheFolderIsAFailureThatLeavesThingsAsTheyAre() throws IOException {
        AppliedFiles files = new AppliedFiles(home);
        Path kept = home.resolve(files.keep(FILE));
        Files.setPosixFilePermissions(kept, PosixFilePermissions.fromString("rw-------"));
        Files.writeString(kept, "tampered with");
        IOException other = assertThrows(IOException.class, () -> files.keep(FILE));
        assertEquals("something else is kept at applied/" + Sha256.hex(FILE) + ".yaml", other.getMessage());
        assertEquals("tampered with", Files.readString(kept));
        assertEquals(1, Folders.names(folder()).size());

        Path elsewhere = Files.createDirectory(home.resolve("elsewhere"));
        Files.writeString(elsewhere.resolve("applied"), "in the way");
        assertThrows(FileAlreadyExistsException.class, () -> new AppliedFiles(elsewhere).keep(FILE));
        assertEquals("in the way", Files.readString(elsewhere.resolve("applied")));
    }
}
