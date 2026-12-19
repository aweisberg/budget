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

package budget.core.app;

import static budget.core.model.LogParams.plain;

import budget.core.store.ArchiveStore;
import budget.core.store.ImportFile;
import java.io.IOException;
import java.util.Optional;

/** What the archive gives for a file that was imported: its bytes, or how they are lost. */
public sealed interface Archived {
    record Intact(byte[] bytes) implements Archived {}

    /** The file cannot be read, or what is at its path is not what was imported. */
    enum Lost implements Archived, CheckLines {
        UNREADABLE, CHANGED
    }

    /** Reads the file back. A loss is told to {@code log} in full (06 §5); what the user is told is the caller's. */
    static Archived read(ArchiveStore archive, ImportFile file, System.Logger log) {
        Optional<byte[]> bytes;
        try {
            bytes = archive.intact(file.file());
        } catch (IOException e) {
            log.log(System.Logger.Level.WARNING, "file " + file.id() + " could not be read from "
                    + file.file().path(), e);
            return Lost.UNREADABLE;
        }
        if (bytes.isEmpty()) {
            log.log(System.Logger.Level.WARNING, "file {0} at {1} is not the file that was "
                    + "imported, which had {2} bytes and sha256 {3}",
                    plain(file.id(), file.file().path(), file.file().sizeBytes(), file.file().sha256()));
            return Lost.CHANGED;
        }
        return new Intact(bytes.get());
    }
}
