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
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Arrays;

/**
 * The files that were applied, under {@code $BUDGET_HOME/applied} (04 §4), kept as imports keep theirs under
 * {@code archive}: each as {@code <sha256>.yaml}, the bytes as they were sent. An {@code apply} row of the log
 * names its file by this path, so the history says exactly what was applied. The folder is its owner's alone
 * and a file can only be read ({@link OwnerOnly}).
 */
public final class AppliedFiles {
    public static final String FOLDER = OwnerOnly.APPLIED;

    private final Path folder;

    public AppliedFiles(Path home) {
        this.folder = home.toAbsolutePath().normalize().resolve(FOLDER);
    }

    /** Where the file with that hash is kept, relative to the home: {@code applied/<sha256>.yaml}. */
    public static String path(String sha256) {
        return FOLDER + "/" + sha256 + ".yaml";
    }

    /**
     * Keeps the bytes and returns their path relative to the home. Bytes that are kept already are left as
     * they are.
     *
     * @throws IOException when they cannot be written, or other bytes are at their path
     */
    public String keep(byte[] bytes) throws IOException {
        String sha256 = Sha256.hex(bytes);
        OwnerOnly.folder(folder);
        OwnerOnly.clearParts(folder);
        Path target = folder.resolve(sha256 + ".yaml");
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)
                    || !Arrays.equals(Files.readAllBytes(target), bytes)) {
                throw new IOException("something else is kept at " + path(sha256));
            }
            return path(sha256);
        }
        OwnerOnly.write(target, bytes, OwnerOnly.Mode.KEPT);
        return path(sha256);
    }
}
