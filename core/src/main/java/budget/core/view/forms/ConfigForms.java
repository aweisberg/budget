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

package budget.core.view.forms;

import budget.core.app.ConfigPlan;
import budget.core.view.Call;
import budget.core.view.Cell;
import budget.core.view.Form;
import budget.core.view.Form.Field;
import budget.core.view.Formatters;
import java.util.List;

/** {@code config.apply.form}, and what {@code config.apply} says when it has applied a file. */
public final class ConfigForms {
    public static final String NO_FILE = "Choose a file to apply.";
    public static final String NOT_PLANNED = "This is not the file whose changes were shown. Nothing was applied.";

    private ConfigForms() {}

    /** {@code fileError} is set when the user sent no file. Submitting shows what the file would change. */
    public static Form apply(String fileError) {
        return new Form("Apply a file",
                List.of(Cell.of("Choose a file that Export wrote, as it is or edited by hand."),
                        Cell.of("Nothing changes yet: you are shown what the file would change first.")),
                List.of(new Field("file", "File", Field.Type.FILE, null, null, true, fileError)),
                Call.of("config.apply"), "Show the changes", false);
    }

    /** Short enough for a status line: the screen that was applied from had the counts by section. */
    public static String applied(ConfigPlan plan) {
        int changes = plan.changes();
        int changed = plan.effects().changed();
        return "Applied " + Formatters.counted(changes, "change", "changes") + "; "
                + Formatters.transactionsOrNo(changed) + " changed. A snapshot was taken first.";
    }
}
