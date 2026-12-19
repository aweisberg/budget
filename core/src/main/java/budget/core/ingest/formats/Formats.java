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

package budget.core.ingest.formats;

import budget.core.ingest.FormatRegistry;
import budget.core.ingest.SourceFormat;
import budget.core.ingest.formats.apple.AppleCardCsv;
import budget.core.ingest.formats.bofa.BofaCheckingCsv;
import budget.core.ingest.formats.citi.CitiCardCsv;
import budget.core.ingest.formats.robinhood.RobinhoodCardCsv;
import java.util.List;

/** The formats the core reads: the one place that lists them. */
public final class Formats {
    private Formats() {}

    public static List<SourceFormat> all() {
        return List.of(new BofaCheckingCsv(), new CitiCardCsv(), new RobinhoodCardCsv(), new AppleCardCsv());
    }

    public static FormatRegistry registry() {
        return new FormatRegistry(all());
    }
}
