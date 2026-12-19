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

import java.time.Instant;
import java.util.Optional;

/**
 * The backups as a screen would show them: the newest snapshot, how many are kept, how many of those are
 * nightly ones (the others are never deleted by the core), and the failure of the most recent attempt since
 * the core started, if it failed. A later success clears the failure.
 *
 * <p>The age of the newest snapshot is not a reason to warn: the nightly run takes none while nothing changes,
 * so an old one can hold everything. What to warn about is {@link BackupService#unsavedSince}: changes that no
 * snapshot holds.
 */
public record BackupStatus(Optional<Snapshot> newest, int kept, int nightly, Optional<Failure> lastFailure) {
    public record Failure(Instant at, SnapshotReason reason, String message) {}
}
