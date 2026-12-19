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

import static budget.core.model.LogParams.plain;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import tools.jackson.databind.JsonNode;

/**
 * The original files under {@code $BUDGET_HOME/archive} (02 §1). Each file has a sidecar
 * {@code <name>.meta.json} that says what it is.
 */
public final class ArchiveStore {
    private static final System.Logger LOG = System.getLogger(ArchiveStore.class.getName());
    private static final String SIDECAR = ".meta.json";
    private static final int MAX_NAME = 80;

    private final Path home;
    private final Clock clock;

    public ArchiveStore(Path home, Clock clock) {
        this.home = home.toAbsolutePath().normalize();
        this.clock = clock;
    }

    /**
     * Stores a file that was received now. One that comes after another of the same import is received later
     * than {@code after}, the time of the one before it, by a millisecond where the clock has not moved past
     * it, so that the two rank in the order they came in (02 §4, §7); the first has none.
     */
    public ArchiveResult store(byte[] bytes, String originalName, Channel channel, Instant after)
            throws IOException {
        String sha = Sha256.hex(bytes);
        Optional<ArchivedFile> existing = find(sha);
        if (existing.isPresent()) {
            LOG.log(System.Logger.Level.INFO, "duplicate of sha256 {0}", plain(sha.substring(0, 16)));
            return new ArchiveResult(existing.get(), true);
        }
        Instant read = clock.instant();
        Instant now = after == null || read.isAfter(after) ? read : after.plusMillis(1);
        String relative = OwnerOnly.ARCHIVE + "/" + YearMonth.from(now.atOffset(ZoneOffset.UTC)) + "/"
                + sha.substring(0, 16) + "_" + sanitise(originalName);
        Path target = home.resolve(relative);
        OwnerOnly.folder(target.getParent());
        if (!Files.exists(target)) {
            OwnerOnly.write(target, bytes, OwnerOnly.Mode.KEPT);
        } else if (!sha.equals(Sha256.hex(Files.readAllBytes(target)))) {
            throw new IOException("a different file is archived at " + relative);
        }
        ArchivedFile file = new ArchivedFile(sha, originalName, bytes.length, now, channel, relative);
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("sha256", sha);
        meta.put("original_name", originalName);
        meta.put("size_bytes", bytes.length);
        meta.put("received_at", now.toString());
        meta.put("channel", Text.of(channel));
        OwnerOnly.write(sidecar(target), Json.bytes(meta), OwnerOnly.Mode.KEPT);
        LOG.log(System.Logger.Level.INFO, "archived sha256 {0}, {1} bytes, channel {2}",
                plain(sha.substring(0, 16), bytes.length, Text.of(channel)));
        return new ArchiveResult(file, false);
    }

    /** The bytes of an archived file, checked against the sha256 in its sidecar. */
    public byte[] read(String relativePath) throws IOException {
        Path file = home.resolve(relativePath).normalize();
        if (!file.startsWith(home.resolve(OwnerOnly.ARCHIVE))) {
            throw new IllegalArgumentException("not an archive path: " + relativePath);
        }
        ArchivedFile meta = parseSidecar(sidecar(file));
        byte[] bytes = Files.readAllBytes(file);
        if (bytes.length != meta.sizeBytes() || !Sha256.hex(bytes).equals(meta.sha256())) {
            throw new IOException("archived file does not match its sidecar: " + relativePath);
        }
        return bytes;
    }

    /**
     * The bytes archived for {@code file}, or empty when what is at its path is no longer what was archived,
     * by size or by SHA-256. The sidecar is not consulted: {@code file} says what the bytes must be.
     */
    public Optional<byte[]> intact(ArchivedFile file) throws IOException {
        Path path = home.resolve(file.path()).normalize();
        if (!path.startsWith(home.resolve(OwnerOnly.ARCHIVE))) {
            throw new IllegalArgumentException("not an archive path: " + file.path());
        }
        byte[] bytes = Files.readAllBytes(path);
        return bytes.length == file.sizeBytes() && Sha256.hex(bytes).equals(file.sha256()) ? Optional.of(bytes)
                : Optional.empty();
    }

    /**
     * ASCII letters, digits, {@code .}, {@code -} and {@code _} are kept; every other character becomes
     * {@code _}; leading dots become {@code _}; at most 80 characters.
     */
    static String sanitise(String name) {
        StringBuilder b = new StringBuilder();
        name.codePoints().forEach(cp -> b.append(
                cp < 128 && (Character.isLetterOrDigit(cp) || cp == '.' || cp == '-' || cp == '_') ? (char) cp : '_'));
        for (int i = 0; i < b.length() && b.charAt(i) == '.'; i++) {
            b.setCharAt(i, '_');
        }
        if (b.isEmpty()) {
            b.append('_');
        }
        return b.length() > MAX_NAME ? b.substring(0, MAX_NAME) : b.toString();
    }

    private Optional<ArchivedFile> find(String sha) throws IOException {
        String prefix = sha.substring(0, 16) + "_";
        for (Path s : sidecars()) {
            if (s.getFileName().toString().startsWith(prefix)) {
                ArchivedFile f = parseSidecar(s);
                if (f.sha256().equals(sha)) {
                    return Optional.of(f);
                }
            }
        }
        return Optional.empty();
    }

    /** A sidecar is a {@code .meta.json} file beside its data file; an archived file may itself end in it. */
    private List<Path> sidecars() throws IOException {
        Path archive = home.resolve(OwnerOnly.ARCHIVE);
        if (!Files.isDirectory(archive)) {
            return List.of();
        }
        try (Stream<Path> walk = Files.walk(archive)) {
            return walk.filter(p -> p.getFileName().toString().endsWith(SIDECAR))
                    .filter(p -> Files.isRegularFile(dataFile(p)))
                    .sorted()
                    .toList();
        }
    }

    private ArchivedFile parseSidecar(Path sidecar) throws IOException {
        JsonNode n = Json.tree(Files.readAllBytes(sidecar));
        String relative = home.relativize(dataFile(sidecar)).toString().replace('\\', '/');
        return new ArchivedFile(n.get("sha256").asString(), n.get("original_name").asString(),
                n.get("size_bytes").asLong(), Instant.parse(n.get("received_at").asString()),
                Text.parse(Channel.class, n.get("channel").asString()), relative);
    }

    private static Path sidecar(Path file) {
        return file.resolveSibling(file.getFileName() + SIDECAR);
    }

    private static Path dataFile(Path sidecar) {
        String name = sidecar.getFileName().toString();
        return sidecar.resolveSibling(name.substring(0, name.length() - SIDECAR.length()));
    }
}
