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

package budget.core.rpc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import budget.core.LogCapture;
import budget.core.view.ProtocolJson;
import budget.core.view.UiResult;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class JsonRpcDispatcherTest {
    private static final Params CLIENT = Params.of("client", Rpc.client("regular"));
    private final JsonRpcDispatcher dispatcher =
            new JsonRpcDispatcher(Demo.registry(), new ProtocolJson(), ProtocolGoldenTest.CLOCK, "1.0.0");

    private String handle(String request) {
        return dispatcher.handle(request);
    }

    private static String error(String id, int code, String message) {
        return "{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"error\":{\"code\":" + code + ",\"message\":\"" + message
                + "\"}}";
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"abc\"", "\"\"", "0", "-7", "12345678901234567890123", "null"})
    void idIsEchoed(String id) {
        assertEquals("{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"result\":{\"core_version\":\"1.0.0\",\"protocol\":[1],"
                + "\"server_time\":\"2026-03-09T17:04:05Z\"}}",
                handle("{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"method\":\"system.hello\"}"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "{\"jsonrpc\":\"2.0\",\"method\":\"system.hello\"}                    | null",
        "[{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"system.hello\"}]         | null",
        "[]                                                                    | null",
        "\"system.hello\"                                                      | null",
        "{\"jsonrpc\":\"2.0\",\"id\":{\"a\":1},\"method\":\"system.hello\"}    | null",
        "{\"jsonrpc\":\"2.0\",\"id\":true,\"method\":\"system.hello\"}         | null",
        "{\"jsonrpc\":\"1.0\",\"id\":1,\"method\":\"system.hello\"}            | 1",
        "{\"id\":1,\"method\":\"system.hello\"}                                | 1",
        "{\"jsonrpc\":\"2.0\",\"id\":\"x\"}                                    | \"x\"",
        "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"system.hello\",\"params\":3} | 1"
    })
    void invalidRequests(String request, String id) {
        assertEquals(error(id, -32600, "Invalid request"), handle(request));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "{", "{\"id\":1,}", "{\"id\":1} {\"id\":2}", "{\"id\":1,\"id\":2}", "nul"})
    void unparseable(String request) {
        assertEquals(error("null", -32700, "Parse error"), handle(request));
    }

    @Test
    void helloNeedsNoClientAndIgnoresParams() {
        String expected = handle("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"system.hello\"}");
        assertEquals(expected, handle(Rpc.request(1, "system.hello", Params.of())));
        assertEquals(expected, handle(Rpc.request(1, "system.hello", CLIENT)));
    }

    private String call(String method, Params params) {
        return handle(Rpc.request(5, method, params));
    }

    @Test
    void errorCodes() {
        assertEquals(error("5", -32601, "Method not found"), call("screen.none", CLIENT));
        assertEquals(error("5", -32602, "Invalid params: client"), call("demo.screen", Params.of()));
        assertEquals(error("5", -32602, "Invalid params: client"), call("demo.screen", Params.of("client", 7)));
        assertEquals(error("5", -32602, "Invalid params: client.size"), call("demo.screen",
                Params.of("client", Params.of("protocol", 1, "kind", "tui", "size", "huge"))));
        assertEquals(error("5", -32602, "Invalid params: client"), call("demo.screen",
                Params.of("client", Params.of("protocol", 1, "size", "wide"))));
        assertEquals(error("5", -32602, "Invalid params: count"),
                call("demo.echo", Params.of("count", "3").with(CLIENT)));
        assertEquals(error("5", -32602, "Invalid params: refs[0]"),
                call("demo.echo", Params.of("refs", List.of(7)).with(CLIENT)));
        assertEquals(error("5", -32602, "Invalid params: client"), handle(
                "{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"demo.screen\",\"params\":[1]}"));
        assertEquals(error("5", -32000, "March 2026 has no budget yet."),
                call("demo.fail", Params.of("kind", "domain").with(CLIENT)));
        assertEquals(error("5", -32001, "Unsupported protocol version"), call("demo.screen",
                Params.of("client", Params.of("protocol", 2, "size", "future"))));
        assertEquals(error("5", -32001, "Unsupported protocol version"), call("demo.screen",
                Params.of("client", Params.of("protocol", 0, "kind", "tui", "size", "wide"))));
    }

    @Test
    void internalErrorLeaksNothing() {
        String response = call("demo.fail", Params.of("kind", "crash").with(CLIENT));
        assertEquals(error("5", -32603, "Internal error"), response);
        assertFalse(response.contains("t4f2k") || response.contains("IllegalState"));
        assertEquals(error("5", -32603, "Internal error"), call("demo.fail", CLIENT));
    }

    /** The message is one an exception could well have: it quotes the cell it failed on. */
    @Test
    void anUnexpectedFailureIsLoggedWholeUnderItsMethodAndARefusalIsNot() {
        IllegalStateException thrown = new IllegalStateException("cannot total 1,234.56",
                new NumberFormatException("For input string: \"WILLOW KETTLE\""));
        RpcMethod<NoParams> broken = RpcMethod.of("demo.broken", NoParams.class, (p, c) -> {
            throw thrown;
        });
        JsonRpcDispatcher breaking = new JsonRpcDispatcher(new MethodRegistry(List.of(broken)), new ProtocolJson(),
                ProtocolGoldenTest.CLOCK, "1.0.0");
        String request = Rpc.request(5, "demo.broken", CLIENT);
        try (LogCapture logs = LogCapture.of(JsonRpcDispatcher.class)) {
            assertEquals(error("5", -32603, "Internal error"), breaking.handle(request));

            assertEquals(List.of("demo.broken failed"), logs.warnings());
            assertEquals(logs.lines(), logs.warnings());
            assertEquals(List.of(thrown), logs.thrown());

            // Answered with words of their own, these are not failures.
            call("demo.fail", Params.of("kind", "domain").with(CLIENT));
            call("screen.none", CLIENT);
            call("demo.echo", Params.of("count", "3").with(CLIENT));
            handle("{");
            assertEquals(1, logs.lines().size());
        }
    }

    @Test
    void refRefsAndValuesReachTheMethod() {
        String response = call("demo.echo", Params.of("ref", Params.of("txn", "t1"),
                "refs", List.of(Params.of("txn", "t1"), Params.of("txn", "t2")),
                "values", Params.of("note", "x", "all", true), "count", 3, "extra", List.of(1)).with(CLIENT));
        assertEquals("{\"jsonrpc\":\"2.0\",\"id\":5,\"result\":{\"nav\":\"reload\",\"message\":{\"level\":\"info\","
                + "\"text\":\"{txn=t1} [{txn=t1}, {txn=t2}] {note=x, all=true} 3\"}}}", response);
    }

    @Test
    void registryRefusesDuplicatesAndHello() {
        RpcMethod<NoParams> a = RpcMethod.of("x.y", NoParams.class, (p, c) -> UiResult.reload());
        assertEquals("method name registered twice: x.y",
                assertThrows(IllegalArgumentException.class, () -> new MethodRegistry(List.of(a, a))).getMessage());
        RpcMethod<NoParams> hello = RpcMethod.of("system.hello", NoParams.class, (p, c) -> UiResult.reload());
        assertThrows(IllegalArgumentException.class, () -> new MethodRegistry(List.of(hello)));
    }
}
