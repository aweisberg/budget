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

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.core.JacksonException;

class ProtocolJsonTest {
    private final ProtocolJson json = new ProtocolJson();

    private <T> void roundTrip(T value, Class<T> type) {
        assertEquals(value, json.read(json.write(value), type), type.getSimpleName());
    }

    @Test
    void everyRecordRoundTrips() {
        Call call = Call.of("txn.hide", Map.of("ref", Map.of("txn", "t1"), "month", "2026-03"));
        ListBlock list = new ListBlock(List.of(
                new ListBlock.Field("a", "A", ListBlock.Field.Role.TITLE, 1, ListBlock.Field.Align.LEFT, true),
                new ListBlock.Field("b", "B", ListBlock.Field.Role.VALUE, 2, ListBlock.Field.Align.RIGHT)),
                List.of(ListBlock.Row.group(List.of(Cell.of("g"), Cell.of(""))),
                        ListBlock.Row.data("1", Map.of("txn", "t1"), List.of(Cell.of("x", Style.MUTED),
                                Cell.meter("50%", 0.5, null)))), ListBlock.Select.MULTI, "none");
        Screen screen = new Screen(call, "T", "S", List.of(list,
                new Detail(List.of(new Detail.Group("g", List.of(new Detail.Item("l", Cell.of("v")))))),
                new Stats(List.of(new Stats.Item("l", "Counts l.", Cell.of("v", Style.GOOD), "n"))),
                new Text(List.of(Cell.of("t")))),
                List.of(new Action("a", "A", "Does a.", Action.Role.DESTRUCTIVE, "d", Action.Scope.SELECTION, call)),
                "st");
        Form form = new Form("F", List.of(Cell.of("x")), List.of(
                new Form.Field("t", "T", Form.Field.Type.TOGGLE, false, null, true, null),
                new Form.Field("c", "C", Form.Field.Type.CHOICE, "a", List.of(new Form.Option("a", "A", "h")), false,
                        "e")), call, "OK", false);
        UiResult result = UiResult.replace(screen).withForm(form).withMessage(Message.error("no"))
                .withDownload(Download.of("a.txt", "text/plain", new byte[] {1, 2}));
        roundTrip(result, UiResult.class);
        roundTrip(new ClientContext(1, "tui", ClientContext.Size.COMPACT), ClientContext.class);
        roundTrip(Cell.meter("125%", 1.25, Style.BAD), Cell.class);
        roundTrip(list, Block.class);
    }

    @Test
    void wireShape() {
        assertEquals("\"plain\"", json.write(Cell.of("plain", Style.NORMAL)));
        assertEquals("{\"text\":\"x\",\"meter\":0.5}", json.write(Cell.meter("x", 0.5, null)));
        assertEquals(Cell.of("x"), json.read("{\"text\":\"x\",\"style\":\"normal\",\"later\":1}", Cell.class));
        assertEquals("{\"nav\":\"reload\"}", json.write(UiResult.reload()));
        assertEquals("{\"name\":\"a\",\"media_type\":\"b\",\"data_b64\":\"AQ==\"}",
                json.write(Download.of("a", "b", new byte[] {1})));
        assertEquals("{\"type\":\"text\",\"lines\":[]}", json.write(new Text(List.of())));
        ListBlock.Field whole = new ListBlock.Field("a", "A", ListBlock.Field.Role.TITLE, 1,
                ListBlock.Field.Align.LEFT);
        String sent = "{\"name\":\"a\",\"title\":\"A\",\"role\":\"title\",\"priority\":1,\"align\":\"left\"";
        assertEquals(sent + "}", json.write(whole));
        assertEquals(sent + ",\"elastic\":true}", json.write(new ListBlock.Field("a", "A",
                ListBlock.Field.Role.TITLE, 1, ListBlock.Field.Align.LEFT, true)));
        assertEquals(whole, json.read(sent + "}", ListBlock.Field.class));
        assertEquals("{\"title\":\"F\",\"fields\":[],\"submit\":{\"method\":\"m\",\"params\":{}},\"submit_label\":\"OK\"}",
                json.write(new Form("F", null, List.of(), Call.of("m"), "OK", false)));
    }

    @Test
    void unknownFieldsIgnoredUnknownBlocksRefused() {
        assertEquals(new ClientContext(1, "ios", ClientContext.Size.WIDE), json.read(
                "{\"protocol\":1,\"kind\":\"ios\",\"size\":\"wide\",\"theme\":\"dark\"}",
                ClientContext.class));
        assertThrows(JacksonException.class, () -> json.read("{\"type\":\"map\",\"lines\":[]}", Block.class));
        assertThrows(JacksonException.class, () -> json.read("{\"style\":\"bad\"}", Cell.class));
        assertThrows(JacksonException.class, () -> json.read("{\"text\":\"x\",\"style\":\"loud\"}", Cell.class));
        assertThrows(JacksonException.class, () -> json.read("{\"nav\":\"push\"}", UiResult.class));
    }
}
