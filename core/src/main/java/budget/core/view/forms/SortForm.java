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

import static budget.core.model.Words.word;

import budget.core.app.BrowseService.Sort;
import budget.core.app.BrowseService.TxnQuery;
import budget.core.view.Call;
import budget.core.view.Cell;
import budget.core.view.Form;
import budget.core.view.Form.Field;
import budget.core.view.Form.Option;
import budget.core.view.screens.TxnOrder;
import java.util.List;
import java.util.stream.Stream;

/**
 * The form that chooses the order of the transactions list (05 §12): one of its columns, and whether the
 * other way round from the column's first direction, which each choice says beside it. It is how a client
 * sorts that shows no header to click.
 */
public final class SortForm {
    public static final String COLUMN = "column";
    public static final String REVERSED = "reversed";

    private SortForm() {}

    /** The form of a list in the order of {@code shown}; {@code submit} answers the list in the order chosen. */
    public static Form build(TxnQuery shown, Call submit) {
        List<Option> columns = Stream.of(Sort.values()).map(sort -> new Option(word(sort),
                TxnOrder.title(sort, shown.statementText()), TxnOrder.way(sort, false))).toList();
        return new Form("Sort", List.of(Cell.of("Rows that are equal in the column are newest first.")), List.of(
                new Field(COLUMN, "Sort by", Field.Type.CHOICE, word(shown.sort()), columns, true, null),
                new Field(REVERSED, "The other way round", Field.Type.TOGGLE, shown.reversed(), null, false, null)),
                submit, "Sort", false);
    }
}
