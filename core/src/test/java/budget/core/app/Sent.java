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

import budget.core.app.IngestService.Upload;
import budget.core.app.IngestService.Uploaded;
import java.util.List;

/** One file sent to an {@link IngestService} as a client sends it, for the fixtures of every package. */
public final class Sent {
    private Sent() {}

    /** The file's report. A refusal is thrown, as {@link IngestService#assign} throws its own. */
    public static ImportReport one(IngestService ingest, String name, byte[] bytes) {
        return switch (ingest.upload(List.of(new Upload(name, bytes))).getFirst()) {
            case Uploaded.Reported(ImportReport report) -> report;
            case Uploaded.Refused(String refused, String why) -> throw new ImportRefused(why);
        };
    }

    /** A file whose format two accounts read: sent, then assigned to {@code accountId}. */
    public static ImportReport into(IngestService ingest, String name, byte[] bytes, String accountId) {
        return ingest.assign(one(ingest, name, bytes).file().id(), accountId);
    }
}
