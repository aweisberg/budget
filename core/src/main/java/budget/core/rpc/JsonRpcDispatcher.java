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

import budget.core.model.DomainException;
import budget.core.view.ClientContext;
import budget.core.view.ProtocolJson;
import budget.core.view.UiResult;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.NullNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Turns one JSON-RPC 2.0 request string into a method call and the result into a response string (05 §2, §11).
 * Every request needs an {@code id}: notifications and batches are invalid requests. An unexpected exception is
 * answered with a generic message and nothing of its text, and logged whole under the method's name (06 §5).
 * A refusal, which is answered with a message of its own, is not logged.
 */
public final class JsonRpcDispatcher {
    public static final String HELLO = "system.hello";
    public static final List<Integer> PROTOCOLS = List.of(1);

    private static final System.Logger LOG = System.getLogger(JsonRpcDispatcher.class.getName());

    private final MethodRegistry registry;
    private final ProtocolJson json;
    private final Clock clock;
    private final String coreVersion;

    public JsonRpcDispatcher(MethodRegistry registry, ProtocolJson json, Clock clock, String coreVersion) {
        this.registry = registry;
        this.json = json;
        this.clock = clock;
        this.coreVersion = coreVersion;
    }

    private static final class Failure extends RuntimeException {
        private static final long serialVersionUID = 1L;
        final RpcError error;
        final String text;

        Failure(RpcError error, String text) {
            super(null, null, false, false);
            this.error = error;
            this.text = text;
        }

        Failure(RpcError error) {
            this(error, error.message());
        }
    }

    public String handle(String requestJson) {
        JsonNode request;
        try {
            request = json.readTree(requestJson);
        } catch (JacksonException e) {
            return error(NullNode.getInstance(), new Failure(RpcError.PARSE_ERROR));
        }
        if (request == null || request.isMissingNode()) {
            return error(NullNode.getInstance(), new Failure(RpcError.PARSE_ERROR));
        }
        JsonNode id = request.isObject() ? request.get("id") : null;
        JsonNode echo = id != null && (id.isString() || id.isNumber() || id.isNull()) ? id : NullNode.getInstance();
        try {
            Object result = dispatch(request, id);
            return respond(echo, "result", json.toTree(result));
        } catch (Failure f) {
            return error(echo, f);
        } catch (RuntimeException e) {
            JsonNode method = request.path("method");
            LOG.log(System.Logger.Level.WARNING, (method.isString() ? method.stringValue() : "?") + " failed", e);
            return error(echo, new Failure(RpcError.INTERNAL_ERROR));
        }
    }

    private Object dispatch(JsonNode request, JsonNode id) {
        if (!request.isObject() || id == null || !(id.isString() || id.isNumber() || id.isNull())
                || !request.path("jsonrpc").isString() || !request.get("jsonrpc").stringValue().equals("2.0")
                || !request.path("method").isString()) {
            throw new Failure(RpcError.INVALID_REQUEST);
        }
        JsonNode params = request.get("params");
        if (params == null || params.isNull()) {
            params = JsonNodeFactory.instance.objectNode();
        } else if (!params.isContainer()) {
            throw new Failure(RpcError.INVALID_REQUEST);
        }
        String name = request.get("method").stringValue();
        if (name.equals(HELLO)) {
            return new Hello(coreVersion, PROTOCOLS,
                    clock.instant().truncatedTo(ChronoUnit.SECONDS).toString());
        }
        Optional<RpcMethod<?>> method = registry.find(name);
        if (method.isEmpty()) {
            throw new Failure(RpcError.METHOD_NOT_FOUND);
        }
        JsonNode client = params.get("client");
        if (client == null || !client.isObject()) {
            throw new Failure(RpcError.INVALID_PARAMS, RpcError.INVALID_PARAMS.message() + ": client");
        }
        JsonNode protocol = client.path("protocol");
        if (protocol.isIntegralNumber() && !PROTOCOLS.contains(protocol.asInt())) {
            throw new Failure(RpcError.UNSUPPORTED_PROTOCOL);
        }
        ClientContext context = bind(client, ClientContext.class, "client.");
        return call(method.get(), params, context);
    }

    private <P extends Record> UiResult call(RpcMethod<P> method, JsonNode params, ClientContext client) {
        P bound = bind(params, method.paramsType(), "");
        UiResult result;
        try {
            result = method.call(bound, client);
        } catch (DomainException e) {
            throw new Failure(RpcError.DOMAIN_ERROR, e.getMessage());
        } catch (InvalidParams e) {
            throw new Failure(RpcError.INVALID_PARAMS, RpcError.INVALID_PARAMS.message() + ": " + e.what());
        }
        if (result == null) {
            throw new IllegalStateException("method returned no result");
        }
        return result;
    }

    private <T> T bind(JsonNode node, Class<T> type, String prefix) {
        try {
            return json.fromTree(node, type);
        } catch (JacksonException e) {
            throw new Failure(RpcError.INVALID_PARAMS, RpcError.INVALID_PARAMS.message() + where(prefix, e));
        } catch (IllegalArgumentException e) {
            throw new Failure(RpcError.INVALID_PARAMS);
        }
    }

    /** The JSON path of a binding failure, built from property names and indexes only, never values. */
    private static String where(String prefix, JacksonException e) {
        StringBuilder sb = new StringBuilder(prefix);
        for (JacksonException.Reference r : e.getPath()) {
            if (r.getPropertyName() != null) {
                sb.append(sb.isEmpty() || sb.charAt(sb.length() - 1) == '.' ? "" : ".").append(r.getPropertyName());
            } else if (r.getIndex() >= 0) {
                sb.append('[').append(r.getIndex()).append(']');
            }
        }
        String path = sb.toString().replaceAll("\\.$", "");
        return path.isEmpty() ? "" : ": " + path;
    }

    private String error(JsonNode id, Failure f) {
        ObjectNode body = JsonNodeFactory.instance.objectNode();
        body.put("code", f.error.code());
        body.put("message", f.text);
        return respond(id, "error", body);
    }

    private String respond(JsonNode id, String kind, JsonNode payload) {
        ObjectNode response = JsonNodeFactory.instance.objectNode();
        response.put("jsonrpc", "2.0");
        response.set("id", id);
        response.set(kind, payload);
        return json.write(response);
    }
}
