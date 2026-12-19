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

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import budget.core.view.ProtocolJson;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * A client for tests: it sends a dispatcher what a client sends (05 §8) and reads what comes back. A call the
 * core wrote (an action's, a form's submit, a screen's source) is sent as it is, with a row's ref or a form's
 * values merged into its params as a client merges them.
 */
final class Rpc {
    private static final ProtocolJson JSON = new ProtocolJson();

    private final JsonRpcDispatcher dispatcher;
    private final JsonNode client;

    private Rpc(JsonRpcDispatcher dispatcher, JsonNode client) {
        this.dispatcher = dispatcher;
        this.client = client;
    }

    /** A client of regular size. */
    static Rpc of(JsonRpcDispatcher dispatcher) {
        return new Rpc(dispatcher, client("regular").node());
    }

    /** The same client at another size. */
    Rpc as(String size) {
        return as(client(size).node());
    }

    /** A client of the same dispatcher that sends {@code client} as its context. */
    Rpc as(JsonNode client) {
        return new Rpc(dispatcher, client);
    }

    /** The context a client sends with every call, as the terminal client sends it. */
    static Params client(String size) {
        return Params.of("protocol", 1, "kind", "tui", "size", size);
    }

    /** A request as it goes over the wire, with exactly these params. */
    static String request(int id, String method, Params params) {
        return Params.of("jsonrpc", "2.0", "id", id, "method", method, "params", params).toString();
    }

    /** The whole response to a call of {@code method}, an error or a result. */
    JsonNode response(String method, Params params) {
        return JSON.readTree(dispatcher.handle(request(1, method, params.with("client", client))));
    }

    /** The whole response to a call the core wrote, with {@code merged} added to its params. */
    JsonNode response(JsonNode call, Params merged) {
        return response(call.get("method").stringValue(), Params.from(call.get("params")).with(merged));
    }

    /** The error that refuses a call of {@code method}. */
    JsonNode error(String method, Params params) {
        JsonNode response = response(method, params);
        assertNotNull(response.get("error"), response::toString);
        return response.get("error");
    }

    /** What {@code method} answers; an error fails the test. */
    Shown ask(String method, Params params) {
        return shown(response(method, params));
    }

    Shown ask(String method) {
        return ask(method, Params.of());
    }

    /** What a call the core wrote answers, sent as it is. */
    Shown follow(JsonNode call) {
        return shown(response(call, Params.of()));
    }

    /** The screen as it is now, asked for as it says it is. */
    Shown.Screen again(Shown.Screen screen) {
        return follow(screen.source()).screen();
    }

    /**
     * The screen as a client has it that follows the {@code more} of each of its lists to the end (05 §12),
     * and how many calls that took.
     */
    Whole whole(Shown.Screen screen) {
        ObjectNode out = (ObjectNode) screen.node().deepCopy();
        ArrayNode blocks = (ArrayNode) out.get("blocks");
        int calls = 0;
        for (int i = 0; i < blocks.size(); i++) {
            Shown.ListView list = new Shown.ListView(blocks.get(i));
            for (; list.more() != null; calls++) {
                list = list.with(follow(list.more()).rows());
            }
            blocks.set(i, list.node());
        }
        return new Whole(new Shown.Screen(out), calls);
    }

    record Whole(Shown.Screen screen, int calls) {}

    /** The list of transactions that {@code params} name. */
    Shown.Screen transactions(Params params) {
        return ask("screen.transactions", params).screen();
    }

    /** The screen of one transaction. */
    Shown.Screen transaction(String key) {
        return ask("screen.transaction", ScreenCases.ref(key)).screen();
    }

    /** What a row's action answers: the call with the row's {@code ref}. */
    Shown follow(JsonNode call, JsonNode ref) {
        return shown(response(call, Params.of("ref", ref)));
    }

    /** What a form's submit answers: the call with the {@code values} typed into the form. */
    Shown submit(JsonNode call, Params values) {
        return shown(response(call, Params.of("values", values)));
    }

    /** What a form answers when it is sent as it is but for {@code changes}, field names and values in turn. */
    Shown submit(Shown.Form form, Object... changes) {
        return submit(form.submit(), Params.from(form.values()).with(changes));
    }

    /** What the search form of a list or the dashboard finds, filled in as it opens but for {@code changes}. */
    Shown search(Shown.Screen from, Object... changes) {
        return submit(follow(from.call("search")).form(), changes);
    }

    private static Shown shown(JsonNode response) {
        assertNull(response.get("error"), response::toString);
        return new Shown(response.get("result"));
    }
}
