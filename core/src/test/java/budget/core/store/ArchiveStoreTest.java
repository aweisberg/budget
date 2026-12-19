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

import budget.core.Folders;
import budget.core.Modes;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class ArchiveStoreTest {
    static final byte[] CSV = "Date,Description,Amount\n11/03/2026,Corner Shop,-5.00\n".getBytes(StandardCharsets.UTF_8);

    @TempDir
    Path home;

    ArchiveStore at(String instant) {
        return new ArchiveStore(home, Clock.fixed(Instant.parse(instant), ZoneOffset.UTC));
    }

    /** A file stored when the clock stands at {@code instant}, the first of its import. */
    private ArchiveResult stored(String instant, byte[] bytes, String name) throws IOException {
        return at(instant).store(bytes, name, Channel.UPLOAD, null);
    }

    /** Everything the sidecar of the file at {@code path} says, by name, as text. */
    private Map<String, String> sidecar(String path) throws IOException {
        JsonNode meta = JsonMapper.builder().build().readTree(Files.readAllBytes(home.resolve(path + ".meta.json")));
        Map<String, String> said = new TreeMap<>();
        meta.properties().forEach(p -> said.put(p.getKey(), p.getValue().asString()));
        return said;
    }

    @Test
    void storesFileAndSidecarReadOnlyInFoldersOfTheirOwnersAlone() throws Exception {
        ArchiveResult r = stored("2026-12-07T15:30:00Z", CSV, "Checking Nov.csv");
        String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(CSV));
        String path = "archive/2026-12/" + sha.substring(0, 16) + "_Checking_Nov.csv";
        assertEquals(new ArchiveResult(new ArchivedFile(sha, "Checking Nov.csv", CSV.length,
                Instant.parse("2026-12-07T15:30:00Z"), Channel.UPLOAD, path), false), r);
        assertArrayEquals(CSV, Files.readAllBytes(home.resolve(path)));

        assertEquals(Map.of("sha256", sha, "original_name", "Checking Nov.csv", "size_bytes", "" + CSV.length,
                "received_at", "2026-12-07T15:30:00Z", "channel", "upload"), sidecar(path));

        assertEquals(Map.of("archive/", "rwx------", "archive/2026-12/", "rwx------", path, "r--------",
                path + ".meta.json", "r--------"), Modes.under(home));
        assertArrayEquals(CSV, at("2027-01-01T00:00:00Z").read(path));
    }

    @Test
    void aFileThatComesAfterAnotherIsReceivedLaterThanIt() throws Exception {
        Instant now = Instant.parse("2026-12-07T15:30:00Z");
        ArchiveStore store = at(now.toString());
        List<Instant> received = new ArrayList<>();
        for (Instant after : List.of(now.minusMillis(1), now, now.plusSeconds(5))) {
            received.add(store.store(bytes("after " + after), "a.csv", Channel.UPLOAD, after).file().receivedAt());
        }
        assertEquals(List.of(now, now.plusMillis(1), now.plusSeconds(5).plusMillis(1)), received);
    }

    @Test
    void duplicateWritesNothing() throws Exception {
        ArchivedFile first = stored("2026-12-07T15:30:00Z", CSV, "a.csv").file();
        List<String> before = Folders.files(home);
        ArchiveResult again = stored("2027-01-02T08:00:00Z", CSV, "b.csv");
        assertEquals(new ArchiveResult(first, true), again);
        assertEquals(before, Folders.files(home));
    }

    @Test
    void namesAreSanitised() {
        assertEquals("___.._x", ArchiveStore.sanitise("../../x"));
        assertEquals("_bashrc", ArchiveStore.sanitise(".bashrc"));
        assertEquals("a".repeat(80), ArchiveStore.sanitise("a".repeat(300)));
        assertEquals("_berweisung_M_rz_.csv", ArchiveStore.sanitise("Überweisung März💳.csv"));
        assertEquals("a_b_c", ArchiveStore.sanitise("a\\b/c"));
        assertEquals("_", ArchiveStore.sanitise(""));
    }

    @Test
    void hostileNamesStayInTheMonthFolderAndAreKeptInTheSidecar() throws Exception {
        List<String> names = List.of("../../x", ".hidden", "n".repeat(300), "Überweisung März.csv", "x.meta.json");
        List<String> kept = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) {
            byte[] bytes = ("row " + i + "\n").getBytes(StandardCharsets.UTF_8);
            ArchivedFile f = stored("2026-12-07T15:30:0" + i + "Z", bytes, names.get(i)).file();
            Path p = home.resolve(f.path()).normalize();
            assertEquals(home.resolve("archive/2026-12"), p.getParent());
            assertTrue(p.getFileName().toString().length() <= 17 + 80);
            assertFalse(p.getFileName().toString().substring(17).startsWith("."));
            kept.add(sidecar(f.path()).get("original_name"));
        }
        assertEquals(names, kept);
    }

    @Test
    void readDetectsAFlippedByte() throws Exception {
        ArchiveStore store = at("2026-12-07T15:30:00Z");
        String path = store.store(CSV, "a.csv", Channel.UPLOAD, null).file().path();
        Path file = home.resolve(path);
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));
        byte[] bytes = Files.readAllBytes(file);
        bytes[3] ^= 1;
        Files.write(file, bytes);
        assertThrows(IOException.class, () -> store.read(path));
        assertThrows(IllegalArgumentException.class, () -> store.read("archive/../budget.sqlite3"));
    }

    @Test
    void eachSidecarHoldsWhatItsFileWasStoredWith() throws Exception {
        ArchivedFile late = stored("2027-01-05T00:00:00Z", bytes("late"), "late.csv").file();
        ArchivedFile early = stored("2026-12-03T00:00:00Z", bytes("early"), "early.csv").file();
        ArchivedFile middle = stored("2026-12-20T00:00:00Z", bytes("middle"), "middle.csv").file();
        for (ArchivedFile f : List.of(early, middle, late)) {
            assertEquals(Map.of("sha256", f.sha256(), "original_name", f.originalName(), "size_bytes",
                    "" + f.sizeBytes(), "received_at", f.receivedAt().toString(), "channel",
                    f.channel().name().toLowerCase(Locale.ROOT)), sidecar(f.path()));
        }
    }

    @Test
    void failedWriteLeavesNoTemporaryFile() throws Exception {
        Path month = Files.createDirectories(home.resolve("archive/2026-12"));
        Files.setPosixFilePermissions(month, PosixFilePermissions.fromString("r-xr-xr-x"));
        try {
            assertThrows(IOException.class, () -> stored("2026-12-07T15:30:00Z", CSV, "a.csv"));
        } finally {
            Files.setPosixFilePermissions(month, PosixFilePermissions.fromString("rwxr-xr-x"));
        }
        assertEquals(List.of(), Folders.files(home));
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }
}
