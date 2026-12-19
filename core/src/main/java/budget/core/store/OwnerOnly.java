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
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Everything under {@code $BUDGET_HOME} is its owner's alone (06 §5): it holds bank data, so no other account
 * on the machine can read any of it. The modes are stated here and nowhere else. They are set when a file or a
 * folder is made, whatever the process umask is, and {@link #tightenHome} takes from a home that is there
 * already what it has beyond them.
 *
 * <p>A file that is written whole is written under a temporary name and moved into place, so a file of its
 * final name is never half-written.
 */
public final class OwnerOnly {
    public static final String ARCHIVE = "archive";
    public static final String BACKUPS = "backups";
    public static final String APPLIED = "applied";
    public static final String LOGS = "logs";

    /** What its owner may do with a thing in the home; nobody else may do anything. */
    public enum Mode {
        /** The home, {@code archive/} and every folder under it, {@code backups/}, {@code applied/}, {@code logs/}. */
        FOLDER("rwx------"),
        /** The database and what SQLite keeps beside it, snapshots and exports. */
        WRITTEN("rw-------"),
        /** Archived originals, their sidecars and applied files: kept as they came, never written again. */
        KEPT("r--------");

        private final Set<PosixFilePermission> permissions;

        Mode(String permissions) {
            this.permissions = PosixFilePermissions.fromString(permissions);
        }

        private FileAttribute<Set<PosixFilePermission>> attribute() {
            return PosixFilePermissions.asFileAttribute(permissions);
        }
    }

    /** How many folders and files {@link #tightenHome} took permissions from. */
    public record Tightened(int folders, int files) {
        public boolean any() {
            return folders + files > 0;
        }
    }

    private static final System.Logger LOG = System.getLogger(OwnerOnly.class.getName());
    private static final String PART_PREFIX = ".part-";
    /** SQLite gives these the mode of the database's own file when it makes them. */
    private static final List<String> BESIDE_DATABASE = List.of("-wal", "-shm");

    private OwnerOnly() {}

    /**
     * Makes the folder, and the folders above it that are missing, or takes from the one that is there what
     * others may do with it. A permission of its owner's is never added, so a folder made read-only stays so.
     */
    public static void folder(Path folder) throws IOException {
        if (Files.isDirectory(folder)) {
            tighten(folder, Mode.FOLDER);
            return;
        }
        Path parent = folder.getParent();
        if (parent != null && !Files.isDirectory(parent)) {
            folder(parent);
        }
        Files.createDirectory(folder, Mode.FOLDER.attribute());
    }

    /**
     * An empty file of a temporary name in {@code folder}, for what is filled in place and then moved to its
     * name. Whoever asks deletes it if it is not moved.
     */
    public static Path part(Path folder) throws IOException {
        return Files.createTempFile(folder, PART_PREFIX, "", Mode.WRITTEN.attribute());
    }

    /** Removes the temporary files that a kill left in {@code folder}. Not for a folder two threads write to. */
    public static void clearParts(Path folder) throws IOException {
        try (Stream<Path> files = Files.list(folder)) {
            for (Path left : files.filter(f -> f.getFileName().toString().startsWith(PART_PREFIX)).toList()) {
                Files.delete(left);
            }
        }
    }

    /**
     * Writes {@code target} whole or not at all: under a temporary name beside it, synced, given its mode and
     * moved into place, replacing a file that is there; then the folder is synced. The temporary file is gone
     * whatever happens.
     */
    public static void write(Path target, byte[] bytes, Mode mode) throws IOException {
        Path part = part(target.getParent());
        try {
            try (FileChannel ch = FileChannel.open(part, StandardOpenOption.WRITE)) {
                ByteBuffer buffer = ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) {
                    ch.write(buffer);
                }
                ch.force(true);
            }
            Files.setPosixFilePermissions(part, mode.permissions);
            Files.move(part, target, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(part);
        }
        syncFolder(target.getParent());
    }

    /** For a file something else filled, such as {@code VACUUM INTO}, which does not sync what it writes. */
    public static void sync(Path file) throws IOException {
        try (FileChannel ch = FileChannel.open(file, StandardOpenOption.WRITE)) {
            ch.force(true);
        }
    }

    /** Makes a file's new name last, where the file system can. */
    public static void syncFolder(Path folder) {
        try (FileChannel ch = FileChannel.open(folder, StandardOpenOption.READ)) {
            ch.force(true);
        } catch (IOException e) {
            LOG.log(System.Logger.Level.DEBUG, "directory fsync not supported for " + folder, e);
        }
    }

    /**
     * Before a database is opened: its file is made, empty, if it is not there, so that it has its mode before
     * SQLite writes the first byte and makes the files beside it; one that is there is tightened with them.
     */
    public static void database(Path file) throws IOException {
        try {
            Files.createFile(file, Mode.WRITTEN.attribute());
        } catch (FileAlreadyExistsException e) {
            tightenDatabase(file, new Sweep());
        }
    }

    /**
     * Takes from a home that is there what it has beyond the modes: the home itself, {@code archive/},
     * {@code backups/} and {@code applied/} with every folder and file in them, {@code logs/}, and the database
     * files. A permission is never added and a symbolic link is neither followed nor changed. Everything else
     * in the home ({@code core.yaml}, what the user put there) is left as it is: the home's own
     * mode closes it.
     *
     * @throws IOException when something cannot be read or changed; its message may name a file
     */
    public static Tightened tightenHome(Path home, Path database) throws IOException {
        Sweep sweep = new Sweep();
        if (!Files.isDirectory(home)) {
            return sweep.done();
        }
        sweep.folder(home.toRealPath());
        sweep.under(home.resolve(ARCHIVE), Mode.KEPT);
        sweep.under(home.resolve(BACKUPS), Mode.WRITTEN);
        sweep.under(home.resolve(APPLIED), Mode.KEPT);
        Path logs = home.resolve(LOGS);
        if (Files.isDirectory(logs, LinkOption.NOFOLLOW_LINKS)) {
            sweep.folder(logs);
        }
        tightenDatabase(database, sweep);
        return sweep.done();
    }

    private static void tightenDatabase(Path file, Sweep sweep) throws IOException {
        sweep.file(file, Mode.WRITTEN);
        for (String suffix : BESIDE_DATABASE) {
            sweep.file(file.resolveSibling(file.getFileName() + suffix), Mode.WRITTEN);
        }
    }

    /** Takes away every permission {@code mode} lacks; true when there was one. */
    private static boolean tighten(Path path, Mode mode) throws IOException {
        Set<PosixFilePermission> permissions = new HashSet<>(Files.getPosixFilePermissions(path));
        if (!permissions.retainAll(mode.permissions)) {
            return false;
        }
        Files.setPosixFilePermissions(path, permissions);
        return true;
    }

    /** Tightens what it is shown and counts what it changed. It is never shown a symbolic link. */
    private static final class Sweep {
        private int folders;
        private int files;

        Tightened done() {
            return new Tightened(folders, files);
        }

        void folder(Path folder) throws IOException {
            if (tighten(folder, Mode.FOLDER)) {
                folders++;
            }
        }

        /** Nothing when {@code file} is not a regular file. */
        void file(Path file, Mode mode) throws IOException {
            if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) && tighten(file, mode)) {
                files++;
            }
        }

        /** The folder, every folder in it at any depth, and every regular file in them as {@code mode} has it. */
        void under(Path top, Mode mode) throws IOException {
            if (!Files.isDirectory(top, LinkOption.NOFOLLOW_LINKS)) {
                return;
            }
            Files.walkFileTree(top, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                    folder(dir);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    file(file, mode);
                    return FileVisitResult.CONTINUE;
                }
            });
        }
    }
}
