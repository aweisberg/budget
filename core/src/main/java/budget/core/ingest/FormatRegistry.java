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

package budget.core.ingest;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** The known formats. Detection must be unambiguous: two formats claiming one file is a bug. */
public final class FormatRegistry {
    private final List<SourceFormat> formats;

    public FormatRegistry(List<SourceFormat> formats) {
        this.formats = List.copyOf(formats);
        Set<String> ids = new HashSet<>();
        for (SourceFormat f : this.formats) {
            if (!ids.add(f.id())) {
                throw new IllegalArgumentException("format id registered twice: " + f.id());
            }
        }
    }

    public List<SourceFormat> formats() {
        return formats;
    }

    public Optional<SourceFormat> detect(byte[] bytes) {
        FileProbe probe = FileProbe.of(bytes);
        List<SourceFormat> claiming = formats.stream().filter(f -> f.detect(probe)).toList();
        if (claiming.size() > 1) {
            throw new IllegalStateException("more than one format claims the file: "
                    + String.join(", ", claiming.stream().map(SourceFormat::id).toList()));
        }
        return claiming.stream().findFirst();
    }

    public Optional<SourceFormat> byId(String id) {
        return formats.stream().filter(f -> f.id().equals(id)).findFirst();
    }
}
