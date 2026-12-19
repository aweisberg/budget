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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import budget.core.view.Action.Role;
import budget.core.view.Action.Scope;
import budget.core.view.ListBlock.Field;
import budget.core.view.ListBlock.Row;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ViewRulesTest {
    static final Call CALL = Call.of("demo.go");

    static void refused(String message, Executable e) {
        assertEquals(message, assertThrows(IllegalArgumentException.class, e).getMessage());
    }

    static Field field(String name, Field.Role role) {
        return new Field(name, name, role, 1, Field.Align.LEFT);
    }

    static Action action(String id, String key, Scope scope) {
        return new Action(id, id, "Does what the test names.", Role.NORMAL, key, scope, CALL);
    }

    static Screen screen(Action... actions) {
        return new Screen(CALL, "T", null, List.of(), List.of(actions), null);
    }

    @Test
    void listFieldRoles() {
        refused("a list needs exactly one field with role title", () -> new ListBlock(
                List.of(field("a", Field.Role.META)), List.of(), ListBlock.Select.NONE, null));
        refused("a list needs exactly one field with role title", () -> new ListBlock(
                List.of(field("a", Field.Role.TITLE), field("b", Field.Role.TITLE)), List.of(),
                ListBlock.Select.NONE, null));
        for (Field.Role r : List.of(Field.Role.SUBTITLE, Field.Role.VALUE, Field.Role.STATUS)) {
            refused("a list has at most one field with role " + r.name().toLowerCase(), () -> new ListBlock(
                    List.of(field("a", Field.Role.TITLE), field("b", r), field("c", r)), List.of(),
                    ListBlock.Select.NONE, null));
        }
        refused("list field names must be distinct", () -> new ListBlock(
                List.of(field("a", Field.Role.TITLE), field("a", Field.Role.META)), List.of(),
                ListBlock.Select.NONE, null));
        refused("field priority starts at 1", () -> new Field("a", "A", Field.Role.TITLE, 0, Field.Align.LEFT));
        Field.Sort sort = new Field.Sort("Sorts the list by what the test names.", CALL);
        refused("sort hint is one sentence of at most 90 characters", () -> new Field.Sort("x".repeat(91), CALL));
        refused("a list is sorted by a field that has a sort", () -> new Field("a", "A", Field.Role.TITLE, 1,
                Field.Align.LEFT, false, null, Field.Sorted.ASCENDING));
        refused("a list is sorted by one field", () -> new ListBlock(
                Stream.of("a", "b").map(name -> new Field(name, name, name.equals("a") ? Field.Role.TITLE
                        : Field.Role.META, 1, Field.Align.LEFT, false, sort, Field.Sorted.DESCENDING)).toList(),
                List.of(), ListBlock.Select.NONE, null));
        new ListBlock(List.of(field("a", Field.Role.TITLE), field("b", Field.Role.META), field("c", Field.Role.META)),
                List.of(), ListBlock.Select.NONE, null);
    }

    @Test
    void rows() {
        refused("list row 0 has 2 cells for 1 fields", () -> new ListBlock(List.of(field("a", Field.Role.TITLE)),
                List.of(Row.data(null, null, List.of(Cell.of("x"), Cell.of("y")))), ListBlock.Select.NONE, null));
        refused("group and total rows carry no ref",
                () -> new Row(null, Row.Kind.GROUP, List.of(), Map.of("txn", "t1")));
        refused("group and total rows carry no ref",
                () -> new Row(null, Row.Kind.TOTAL, List.of(), Map.of("txn", "t1")));
        refused("row ref contains a null key or value",
                () -> Row.data("1", new java.util.HashMap<>(java.util.Collections.singletonMap("txn", null)), List.of()));
    }

    @Test
    void listsAreCopied() {
        List<Cell> cells = new ArrayList<>(List.of(Cell.of("a")));
        Text text = new Text(cells);
        cells.add(Cell.of("b"));
        assertEquals(1, text.lines().size());
        assertThrows(UnsupportedOperationException.class, () -> text.lines().add(Cell.of("c")));
        refused("text lines contains null", () -> new Text(java.util.Arrays.asList(Cell.of("a"), null)));
        refused("text lines is required", () -> new Text(null));
    }

    @Test
    void navCarriesAScreenOnlyForPushAndReplace() {
        Screen s = screen();
        refused("nav push needs a screen", () -> new UiResult(UiResult.Nav.PUSH, null, null, null, null, null));
        refused("nav replace needs a screen", () -> new UiResult(UiResult.Nav.REPLACE, null, null, null, null, null));
        for (UiResult.Nav nav : List.of(UiResult.Nav.POP, UiResult.Nav.RELOAD, UiResult.Nav.NONE)) {
            refused("nav " + nav.name().toLowerCase() + " carries no screen", () -> new UiResult(nav, s, null, null,
                    null, null));
        }
    }

    @Test
    void formRules() {
        Form.Field.Type choice = Form.Field.Type.CHOICE;
        refused("options belong to choice fields, which need them",
                () -> new Form.Field("c", "C", choice, null, null, true, null));
        refused("options belong to choice fields, which need them", () -> new Form.Field("t", "T",
                Form.Field.Type.TEXT, null, List.of(new Form.Option("a", "A", null)), true, null));
        String values = "form field value must be a string, a boolean for toggle, and absent for file and files";
        refused(values, () -> new Form.Field("t", "T", Form.Field.Type.TOGGLE, "yes", null, true, null));
        refused(values, () -> new Form.Field("m", "M", Form.Field.Type.MONEY, 12.5, null, true, null));
        refused(values, () -> new Form.Field("f", "F", Form.Field.Type.FILE, "a.csv", null, true, null));
        Form.Field f = new Form.Field("n", "N", Form.Field.Type.TEXT, "x", null, false, null);
        refused("form field names must be distinct", () -> new Form("F", null, List.of(f, f), CALL, "OK", false));
        assertEquals(List.of(), new Form("Sure?", null, List.of(), CALL, "Delete", true).fields());
    }

    @Test
    void cellAndActionShapes() {
        assertEquals(Cell.of("x"), Cell.of("x", Style.NORMAL));
        refused("cell meter must be a finite number >= 0", () -> Cell.meter("x", -0.1, null));
        refused("cell meter must be a finite number >= 0", () -> Cell.meter("x", Double.NaN, null));
        refused("action key must be one character or \"enter\"", () -> action("a", "up", Scope.SCREEN));
        refused("action key must be one character or \"enter\"", () -> action("a", "", Scope.SCREEN));
        String hint = "action hint is one sentence of at most 90 characters";
        refused("action hint is required", () -> new Action("a", "A", null, Role.NORMAL, "a", Scope.SCREEN, CALL));
        refused(hint, () -> new Action("a", "A", " ", Role.NORMAL, "a", Scope.SCREEN, CALL));
        refused(hint, () -> new Action("a", "A", "x".repeat(91), Role.NORMAL, "a", Scope.SCREEN, CALL));
        assertEquals(90, new Action("a", "A", "x".repeat(90), Role.NORMAL, "a", Scope.SCREEN, CALL).hint().length());
        refused("client size is required", () -> new ClientContext(1, "tui", null));
    }

    // The key rules test (05 §5.4), with the keys the terminal client moves and pages with (07 §3).
    @ParameterizedTest
    @ValueSource(strings = {"j", "k", "g", "G", "J", "K", "q", "r", "?", " ", "\t", "\u001b"})
    void screenRefusesReservedKeys(String key) {
        Executable e = () -> screen(action("a", "n", Scope.SCREEN), action("b", key, Scope.ROW));
        String message = assertThrows(IllegalArgumentException.class, e).getMessage();
        assertEquals(true, message.startsWith("action b: key ") && message.endsWith(
                " is reserved by the terminal client (05 §5.4, 07 §3)"), message);
    }

    @Test
    void screenRefusesAKeyTwiceWhateverTheScope() {
        refused("action b: key c is used twice on one screen",
                () -> screen(action("a", "c", Scope.ROW), action("b", "c", Scope.ROW)));
        refused("action b: key c is used twice on one screen",
                () -> screen(action("a", "c", Scope.ROW), action("b", "c", Scope.SELECTION)));
        refused("action b: key enter is used twice on one screen",
                () -> screen(action("a", "enter", Scope.SCREEN), action("b", "enter", Scope.ROW)));
        refused("action b: key space is reserved by the terminal client (05 §5.4, 07 §3)",
                () -> screen(action("b", " ", Scope.ROW)));
        Screen ok = screen(action("a", "c", Scope.ROW), action("b", "a", Scope.SELECTION), action("c", "C",
                Scope.ROW), action("d", "enter", Scope.ROW), action("e", "R", Scope.SCREEN));
        assertEquals(5, ok.actions().size());
    }
}
