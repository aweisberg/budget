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

package budget.core.view;

import static budget.core.model.Words.word;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Records with fields (05 §5.2 {@code list}). {@code more} is the call that answers the rows after these, null
 * for a list that is whole (05 §12).
 */
public record ListBlock(List<Field> fields, List<Row> rows, Select select, String emptyText, Call more)
        implements Block {
    public enum Select { NONE, ROW, MULTI }

    /** A list that is whole. */
    public ListBlock(List<Field> fields, List<Row> rows, Select select, String emptyText) {
        this(fields, rows, select, emptyText, null);
    }

    public ListBlock {
        fields = Need.list(fields, "list fields");
        rows = Need.list(rows, "list rows");
        Need.present(select, "list select");
        Need.rule(count(fields, Field.Role.TITLE) == 1, "a list needs exactly one field with role title");
        for (Field.Role r : List.of(Field.Role.SUBTITLE, Field.Role.VALUE, Field.Role.STATUS)) {
            Need.rule(count(fields, r) <= 1, "a list has at most one field with role " + word(r));
        }
        Need.rule(fields.stream().filter(f -> f.sorted() != null).count() <= 1, "a list is sorted by one field");
        Set<String> names = new HashSet<>();
        for (Field f : fields) {
            Need.rule(names.add(f.name()), "list field names must be distinct");
        }
        for (int i = 0; i < rows.size(); i++) {
            Need.rule(rows.get(i).cells().size() == fields.size(),
                    "list row " + i + " has " + rows.get(i).cells().size() + " cells for " + fields.size() + " fields");
        }
    }

    private static long count(List<Field> fields, Field.Role role) {
        return fields.stream().filter(f -> f.role() == role).count();
    }

    /**
     * {@code elastic}: the column holds free text of any length, which a client may cut when room is short
     * (05 §5.2). Left out of what is sent when false. {@code sort} is what puts the list in the order of this
     * column, null for a column that cannot be asked for as an order; {@code sorted} is the way the list is
     * in its order, null on every field but the one the list is sorted by.
     */
    public record Field(String name, String title, Role role, int priority, Align align,
            @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean elastic, Sort sort, Sorted sorted) {
        public enum Role { TITLE, SUBTITLE, VALUE, STATUS, META }

        public enum Align { LEFT, RIGHT }

        /** Which way the values of a sorted column run down the list, as they are shown. */
        public enum Sorted { ASCENDING, DESCENDING }

        /**
         * The call that sorts the list by a column, the other way round when the list is in that column's
         * order already, and {@code hint}, which says what it does as an action's hint does (05 §5.4).
         */
        public record Sort(String hint, Call call) {
            public Sort {
                Need.hint(hint, "sort");
                Need.present(call, "sort call");
            }
        }

        /** A column that is shown whole or not at all. */
        public Field(String name, String title, Role role, int priority, Align align) {
            this(name, title, role, priority, align, false);
        }

        /** A column that no one can ask to have the list sorted by. */
        public Field(String name, String title, Role role, int priority, Align align, boolean elastic) {
            this(name, title, role, priority, align, elastic, null, null);
        }

        public Field {
            Need.present(name, "field name");
            Need.present(title, "field title");
            Need.present(role, "field role");
            Need.present(align, "field align");
            Need.rule(priority >= 1, "field priority starts at 1");
            Need.rule(sorted == null || sort != null, "a list is sorted by a field that has a sort");
        }
    }

    public record Row(String id, Kind kind, List<Cell> cells, Map<String, Object> ref) {
        public enum Kind { DATA, GROUP, TOTAL }

        public Row {
            Need.present(kind, "row kind");
            cells = Need.list(cells, "row cells");
            Need.rule(kind == Kind.DATA || ref == null, "group and total rows carry no ref");
            ref = ref == null ? null : Need.object(ref, "row ref");
        }

        public static Row data(String id, Map<String, Object> ref, List<Cell> cells) {
            return new Row(id, Kind.DATA, cells, ref);
        }

        public static Row group(List<Cell> cells) {
            return new Row(null, Kind.GROUP, cells, null);
        }

        public static Row total(List<Cell> cells) {
            return new Row(null, Kind.TOTAL, cells, null);
        }
    }
}
